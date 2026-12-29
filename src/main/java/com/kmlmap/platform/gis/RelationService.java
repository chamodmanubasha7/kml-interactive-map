package com.kmlmap.platform.gis;

import com.kmlmap.exception.ApiException;
import com.kmlmap.platform.core.GeoJson;
import net.sf.geographiclib.Geodesic;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.LineSegment;
import org.locationtech.jts.index.strtree.STRtree;
import org.locationtech.jts.operation.distance.DistanceOp;
import org.locationtech.jts.operation.overlayng.OverlayNG;
import org.locationtech.jts.operation.overlayng.OverlayNGRobust;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * How lands lie to each other: neighbours, shared boundaries, overlaps and gaps. Only lands the account can see are
 * compared, so a missing neighbour means "not uploaded here", never "no neighbour".
 */
@Service
public class RelationService {

    /** Cosine of 25 degrees. */
    private static final double SAME_DIRECTION = 0.906;
    private static final double MIN_OVERLAP = 0.5;
    private static final double MAX_GAP = 10;
    private static final int MAX_NEIGHBOURS = 200;

    private final LandShapes lands;

    public RelationService(LandShapes lands) {
        this.lands = lands;
    }

    /** OVERLAPS, ADJACENT (boundaries within the tolerance) or NEAR. Lengths in metres, areas in square metres. */
    public record Relation(LandShapes.Entry land, String reference, String label, String relation, double distance, String direction, double sharedLength,
                           double sharedShare, double overlapArea, double overlapShare, boolean duplicate, double gapArea, Map<String, Object> boundary,
                           Map<String, Object> shared, Map<String, Object> overlap, Map<String, Object> gap) {
    }

    public record Neighbours(long landId, double radius, double tolerance, int compared, List<Relation> neighbours, List<String> notes) {
    }

    public Neighbours neighbours(long landId, double radius, double tolerance) {
        if (!(radius >= 0 && radius <= 5000) || !(tolerance >= 0.05 && tolerance <= 10)) {
            throw ApiException.badRequest("INVALID_PARAMETER", "radius must be 0 to 5000 m and tolerance 0.05 to 10 m.");
        }
        Geometry subject = lands.boundary(landId);
        Plane plane = Plane.around(subject);
        Geometry flat = plane.flat(subject);
        List<LandShapes.Entry> near = lands.within(LandShapes.expand(subject.getEnvelopeInternal(), radius + tolerance), MAX_NEIGHBOURS + 1);
        List<Relation> found = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        if (!flat.isValid()) {
            notes.add("The boundary of this land crosses itself; overlaps with it cannot be calculated reliably.");
        }
        int compared = 0;
        for (LandShapes.Entry other : near) {
            if (other.id() == landId) {
                continue;
            }
            compared++;
            Relation r = relate(flat, plane, other, tolerance);
            if (r.distance() <= Math.max(radius, tolerance)) {
                found.add(r);
            }
        }
        if (near.size() > MAX_NEIGHBOURS) {
            notes.add("More than " + MAX_NEIGHBOURS + " lands lie in this area; only the first ones were compared.");
        }
        found.sort(Comparator.comparingInt((Relation r) -> List.of("OVERLAPS", "ADJACENT", "NEAR").indexOf(r.relation()))
                .thenComparing(Comparator.comparingDouble(Relation::sharedLength).reversed()).thenComparingDouble(Relation::distance));
        return new Neighbours(landId, radius, tolerance, compared, found, notes);
    }

    /** Two lands, whatever their distance. */
    public Relation compare(long landId, long otherId, double tolerance) {
        Geometry subject = lands.boundary(landId);
        Plane plane = Plane.around(subject);
        return relate(plane.flat(subject), plane, lands.entry(otherId), Math.clamp(tolerance, 0.05, 10));
    }

    private Relation relate(Geometry flat, Plane plane, LandShapes.Entry entry, double tolerance) {
        Geometry geographic = lands.boundary(entry.id());
        Geometry other = plane.flat(geographic);
        Geometry a = flat.isValid() ? flat : flat.buffer(0);
        Geometry b = other.isValid() ? other : other.buffer(0);
        double distance = a.distance(b);
        double overlapArea = 0;
        Map<String, Object> overlapShape = null;
        double sharedLength = 0;
        Map<String, Object> sharedShape = null;
        double gapArea = 0;
        Map<String, Object> gapShape = null;
        if (distance <= tolerance) {
            Geometry overlap = OverlayNGRobust.overlay(a, b, OverlayNG.INTERSECTION);
            overlapArea = overlap.getArea();
            if (overlapArea >= MIN_OVERLAP) {
                overlapShape = polygons(overlap, plane);
            }
            Geometry shared = alongside(a.getBoundary(), b.getBoundary(), tolerance);
            if (shared.getLength() > tolerance) {
                sharedLength = shared.getLength();
                sharedShape = GeoJson.write(plane.geographic(shared));
            }
        }
        if (distance <= MAX_GAP && overlapArea < MIN_OVERLAP) {
            // The narrow strip that closing both shapes by half the largest gap would fill.
            Geometry both = OverlayNGRobust.overlay(a, b, OverlayNG.UNION);
            Geometry closed = both.buffer(MAX_GAP / 2, 16).buffer(-MAX_GAP / 2, 16);
            Geometry between = OverlayNGRobust.overlay(closed, both, OverlayNG.DIFFERENCE);
            List<Geometry> strips = new ArrayList<>();
            for (var p : GeoJson.polygons(between)) {
                if (p.getArea() >= MIN_OVERLAP && p.distance(a) < 0.01 && p.distance(b) < 0.01) {
                    strips.add(p);
                    gapArea += p.getArea();
                }
            }
            if (!strips.isEmpty()) {
                gapShape = polygons(GeoJson.FACTORY.buildGeometry(strips), plane);
            }
        }
        double smaller = Math.min(a.getArea(), b.getArea());
        double larger = Math.max(a.getArea(), b.getArea());
        boolean duplicate = larger > 0 && overlapArea / larger > 0.995;
        String relation = overlapArea >= MIN_OVERLAP ? "OVERLAPS" : distance <= tolerance ? "ADJACENT" : "NEAR";
        double perimeter = a.getBoundary().getLength();
        Coordinate from = a.getCentroid().getCoordinate();
        Coordinate to = b.getCentroid().getCoordinate();
        return new Relation(entry, entry.reference(), entry.label(), relation, distance, direction(from, to), sharedLength,
                perimeter == 0 ? 0 : sharedLength / perimeter, overlapArea >= MIN_OVERLAP ? overlapArea : 0,
                smaller == 0 ? 0 : overlapArea / smaller, duplicate, gapArea, GeoJson.write(geographic), sharedShape, overlapShape, gapShape);
    }

    /**
     * The pieces of {@code line} that run beside {@code other}: at most {@code tolerance} away and in nearly the same
     * direction. A boundary that only crosses the other one, or touches it in a corner, has no such piece.
     */
    static Geometry alongside(Geometry line, Geometry other, double tolerance) {
        STRtree tree = new STRtree();
        segments(other).forEach(t -> {
            Envelope e = new Envelope(t.p0, t.p1);
            e.expandBy(tolerance);
            tree.insert(e, t);
        });
        List<LineString> pieces = new ArrayList<>();
        if (tree.isEmpty()) {
            return GeoJson.FACTORY.createMultiLineString();
        }
        for (LineSegment s : segments(line)) {
            double length = s.getLength();
            double sx = (s.p1.x - s.p0.x) / length;
            double sy = (s.p1.y - s.p0.y) / length;
            List<double[]> spans = new ArrayList<>();
            for (Object found : tree.query(new Envelope(s.p0, s.p1))) {
                LineSegment t = (LineSegment) found;
                double tl = t.getLength();
                double tx = (t.p1.x - t.p0.x) / tl;
                double ty = (t.p1.y - t.p0.y) / tl;
                double along = sx * tx + sy * ty;
                if (Math.abs(along) < SAME_DIRECTION) {
                    continue;
                }
                double rx = s.p0.x - t.p0.x;
                double ry = s.p0.y - t.p0.y;
                double[] span = {0, length};
                clip(span, rx * tx + ry * ty, along, 0, tl);
                clip(span, rx * -ty + ry * tx, sx * -ty + sy * tx, -tolerance, tolerance);
                if (span[1] > span[0]) {
                    spans.add(span);
                }
            }
            spans.sort(Comparator.comparingDouble(x -> x[0]));
            double[] open = null;
            for (double[] span : spans) {
                if (open != null && span[0] <= open[1] + tolerance) {
                    open[1] = Math.max(open[1], span[1]);
                } else {
                    piece(pieces, s, open, sx, sy);
                    open = span;
                }
            }
            piece(pieces, s, open, sx, sy);
        }
        return GeoJson.FACTORY.createMultiLineString(pieces.toArray(LineString[]::new));
    }

    /** Narrows {@code span} to the distances d with min <= start + d * step <= max. */
    private static void clip(double[] span, double start, double step, double min, double max) {
        if (Math.abs(step) < 1e-12) {
            if (start < min || start > max) {
                span[1] = span[0];
            }
            return;
        }
        double one = (min - start) / step;
        double two = (max - start) / step;
        span[0] = Math.max(span[0], Math.min(one, two));
        span[1] = Math.min(span[1], Math.max(one, two));
    }

    private static void piece(List<LineString> pieces, LineSegment s, double[] span, double x, double y) {
        if (span != null) {
            double length = s.getLength();
            pieces.add(GeoJson.FACTORY.createLineString(new Coordinate[] {
                span[0] <= 0 ? s.p0.copy() : new Coordinate(s.p0.x + x * span[0], s.p0.y + y * span[0]),
                span[1] >= length ? s.p1.copy() : new Coordinate(s.p0.x + x * span[1], s.p0.y + y * span[1])}));
        }
    }

    private static List<LineSegment> segments(Geometry lines) {
        List<LineSegment> out = new ArrayList<>();
        for (int i = 0; i < lines.getNumGeometries(); i++) {
            Coordinate[] c = lines.getGeometryN(i).getCoordinates();
            for (int k = 1; k < c.length; k++) {
                if (c[k].distance(c[k - 1]) > 0) {
                    out.add(new LineSegment(c[k - 1], c[k]));
                }
            }
        }
        return out;
    }

    private static Map<String, Object> polygons(Geometry g, Plane plane) {
        return GeoJson.write(plane.geographic(GeoJson.FACTORY.createMultiPolygon(GeoJson.polygons(g).toArray(org.locationtech.jts.geom.Polygon[]::new))));
    }

    static String direction(Coordinate from, Coordinate to) {
        double angle = Math.toDegrees(Math.atan2(to.x - from.x, to.y - from.y));
        return List.of("N", "NE", "E", "SE", "S", "SW", "W", "NW").get((int) Math.round(((angle + 360) % 360) / 45) % 8);
    }

    // ---- All lands -----------------------------------------------------------------------------------

    /** OVERLAP, DUPLICATE or INVALID. */
    public record Issue(String type, long landId, String land, Long otherId, String other, double area, String message) {
    }

    public record Check(int lands, int pairs, boolean complete, List<Issue> issues) {
    }

    /** Overlaps, duplicates and invalid boundaries among every land the account can see. */
    public Check checkAll() {
        List<LandShapes.Entry> all = lands.visible();
        List<Issue> issues = new ArrayList<>();
        STRtree index = new STRtree();
        Map<Long, Geometry> shapes = new HashMap<>();
        for (LandShapes.Entry e : all) {
            if (e.warnings() != null && !e.warnings().isBlank()) {
                issues.add(new Issue("INVALID", e.id(), e.label(), null, null, 0, e.warnings().strip()));
            }
            index.insert(new Envelope(e.west(), e.east(), e.south(), e.north()), e);
        }
        index.build();
        int pairs = 0;
        boolean complete = all.size() < 5000;
        for (LandShapes.Entry e : all) {
            for (Object o : index.query(new Envelope(e.west(), e.east(), e.south(), e.north()))) {
                LandShapes.Entry other = (LandShapes.Entry) o;
                if (other.id() <= e.id()) {
                    continue;
                }
                if (++pairs > 5000) {
                    complete = false;
                    break;
                }
                Geometry ga = shapes.computeIfAbsent(e.id(), lands::boundary);
                Geometry gb = shapes.computeIfAbsent(other.id(), lands::boundary);
                Plane plane = Plane.around(ga);
                Geometry a = plane.flat(ga);
                Geometry b = plane.flat(gb);
                if (!a.isValid() || !b.isValid()) {
                    continue; // reported above
                }
                double shared = OverlayNGRobust.overlay(a, b, OverlayNG.INTERSECTION).getArea();
                double larger = Math.max(a.getArea(), b.getArea());
                if (shared / larger > 0.995) {
                    issues.add(new Issue("DUPLICATE", e.id(), e.label(), other.id(), other.label(), shared, "Both records describe the same area."));
                } else if (shared >= MIN_OVERLAP) {
                    issues.add(new Issue("OVERLAP", e.id(), e.label(), other.id(), other.label(), shared, "The two boundaries overlap."));
                }
            }
        }
        return new Check(all.size(), pairs, complete, issues);
    }

    static double metres(double lat1, double lon1, double lat2, double lon2) {
        return Geodesic.WGS84.Inverse(lat1, lon1, lat2, lon2).s12;
    }

    /** The shortest connection between two flat shapes. */
    static Coordinate[] nearest(Geometry a, Geometry b) {
        return DistanceOp.nearestPoints(a, b);
    }
}
