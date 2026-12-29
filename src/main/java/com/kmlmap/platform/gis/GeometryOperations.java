package com.kmlmap.platform.gis;

import com.kmlmap.exception.ApiException;
import com.kmlmap.land.LandGeometry;
import com.kmlmap.land.LandMeasurer;
import com.kmlmap.platform.core.GeoJson;
import com.kmlmap.platform.core.Text;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.TopologyException;
import org.locationtech.jts.geom.util.GeometryFixer;
import org.locationtech.jts.operation.buffer.BufferOp;
import org.locationtech.jts.operation.buffer.BufferParameters;
import org.locationtech.jts.operation.overlayng.OverlayNG;
import org.locationtech.jts.operation.overlayng.OverlayNGRobust;
import org.locationtech.jts.operation.overlay.snap.GeometrySnapper;
import org.locationtech.jts.operation.polygonize.Polygonizer;
import org.locationtech.jts.simplify.TopologyPreservingSimplifier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Calculations with land boundaries. Every operation only returns a result: nothing is saved here, and no land is
 * changed. The user decides whether the result becomes a new version of a land or a new KML file.
 */
@Service
public class GeometryOperations {

    public enum Operation { UNION, INTERSECTION, DIFFERENCE, SYMMETRIC_DIFFERENCE, BUFFER, SIMPLIFY, SPLIT, SNAP, REPAIR }

    private static final double MIN_AREA = 0.01;
    private static final int MAX_LANDS = 50;

    private final LandShapes lands;

    public GeometryOperations(LandShapes lands) {
        this.lands = lands;
    }

    /**
     * {@code geometry}: the boundary in the editor; without it the saved boundary of {@code landId} is used.
     * {@code distance}: metres (buffer: negative = inwards; simplify and snap: the tolerance).
     */
    public record Request(String operation, Long landId, JsonNode geometry, List<Long> withLandIds, Double distance, JsonNode line) {
    }

    public record Part(Map<String, Object> geometry, double area, double perimeter, int points, int sections, int holes) {
    }

    public record Result(String operation, List<Part> parts, int keptPoints, int newPoints, double areaBefore, double areaAfter, List<String> notes) {
    }

    public Result run(Request r) {
        Operation operation = Text.choice(Operation.class, r.operation(), "operation");
        Geometry subject = subject(r, operation == Operation.REPAIR);
        List<Geometry> others = new ArrayList<>();
        List<Long> ids = r.withLandIds() == null ? List.of() : r.withLandIds().stream().distinct().toList();
        if (ids.size() > MAX_LANDS) {
            throw ApiException.badRequest("TOO_MANY", "At most " + MAX_LANDS + " lands can be combined at once.");
        }
        Plane plane = Plane.around(subject);
        Geometry flat = plane.flat(subject);
        for (Long id : ids) {
            Geometry other = lands.boundary(id);
            if (other.getEnvelopeInternal().distance(subject.getEnvelopeInternal()) > 1) {
                throw refused("These lands are too far apart to be combined.");
            }
            Geometry f = plane.flat(other);
            if (!f.isValid()) {
                throw refused("The boundary of " + lands.entry(id).label() + " crosses itself. Repair it first.");
            }
            others.add(f);
        }
        boolean needsOthers = switch (operation) {
            case UNION, INTERSECTION, DIFFERENCE, SYMMETRIC_DIFFERENCE, SNAP -> true;
            default -> false;
        };
        if (needsOthers && others.isEmpty()) {
            throw ApiException.badRequest("NO_OTHER_LAND", "Choose at least one other land for this.");
        }
        List<String> notes = new ArrayList<>();
        List<Geometry> results;
        try {
            results = switch (operation) {
                case UNION -> List.of(fold(flat, others, OverlayNG.UNION));
                case INTERSECTION -> List.of(fold(flat, others, OverlayNG.INTERSECTION));
                case DIFFERENCE -> List.of(fold(flat, others, OverlayNG.DIFFERENCE));
                case SYMMETRIC_DIFFERENCE -> List.of(fold(flat, others, OverlayNG.SYMDIFFERENCE));
                case BUFFER -> List.of(buffer(flat, limited(r.distance(), -10_000, 10_000, "distance")));
                case SIMPLIFY -> List.of(TopologyPreservingSimplifier.simplify(flat, limited(r.distance(), 0.01, 1000, "tolerance")));
                case SNAP -> List.of(snap(flat, others, limited(r.distance(), 0.01, 20, "tolerance")));
                case SPLIT -> split(flat, r.line(), plane);
                case REPAIR -> List.of(GeometryFixer.fix(flat));
            };
        } catch (TopologyException e) {
            throw refused("The boundaries could not be combined: they cross each other in too many almost identical places.");
        }
        if (operation == Operation.REPAIR && flat.isValid()) {
            notes.add("The boundary was already valid; nothing had to be repaired.");
        } else if (operation == Operation.REPAIR) {
            notes.add("A boundary that crosses itself has no single correct shape. This is one possible reading: compare it with the plan before you save it.");
        }
        if (operation == Operation.BUFFER) {
            notes.add("Rounded corners are drawn with short straight lines; all points of the result are new.");
        }

        List<Part> parts = new ArrayList<>();
        int kept = 0;
        int created = 0;
        double after = 0;
        int slivers = 0;
        for (Geometry result : results) {
            List<Polygon> polygons = new ArrayList<>();
            for (Polygon p : GeoJson.polygons(result)) {
                if (p.getArea() >= MIN_AREA) {
                    polygons.add(p);
                } else {
                    slivers++;
                }
            }
            if (polygons.isEmpty()) {
                continue;
            }
            Geometry whole = polygons.size() == 1 ? polygons.get(0) : GeoJson.FACTORY.createMultiPolygon(polygons.toArray(Polygon[]::new));
            LandGeometry.Shape shape = GeoJson.toShape(plane.geographic(whole));
            kept += plane.kept();
            created += plane.created();
            LandMeasurer.Result m = LandShapes.measure(shape);
            after += m.netArea();
            parts.add(new Part(LandGeometry.toGeoJson(shape), m.netArea(), m.outerPerimeter(), m.pointCount(), shape.polygons().size(), shape.holeCount()));
        }
        if (parts.isEmpty()) {
            throw refused(switch (operation) {
                case INTERSECTION -> "These lands do not overlap, so there is no shared area.";
                case DIFFERENCE -> "Nothing is left: the other lands cover this land completely.";
                case SYMMETRIC_DIFFERENCE -> "The lands are the same, so no area belongs to only one of them.";
                case BUFFER -> "Nothing is left: the land is narrower than twice this distance.";
                default -> "The result has no area.";
            });
        }
        if (slivers > 0) {
            notes.add(slivers + " piece(s) smaller than " + MIN_AREA + " m² were left out.");
        }
        parts.sort(Comparator.comparingDouble(Part::area).reversed());
        if (parts.stream().mapToInt(Part::points).sum() > LandGeometry.MAX_POINTS) {
            throw refused("The result has more than " + String.format(Locale.ROOT, "%,d", LandGeometry.MAX_POINTS) + " points, which cannot be saved as a land.");
        }
        double before = LandShapes.measure(GeoJson.toShape(subject)).netArea();
        return new Result(operation.name(), parts, kept, created, before, after, notes);
    }

    private Geometry subject(Request r, boolean mayBeInvalid) {
        LandGeometry.Shape shape;
        if (r.geometry() != null && !r.geometry().isNull()) {
            LandGeometry.Check check = LandGeometry.check(r.geometry());
            if (check.shape() == null || !mayBeInvalid && !check.valid()) {
                throw refused("The boundary cannot be used yet: " + check.firstError());
            }
            shape = check.shape();
        } else if (r.landId() != null) {
            shape = GeoJson.toShape(lands.boundary(r.landId()));
        } else {
            throw ApiException.badRequest("NO_LAND", "Choose a land first.");
        }
        Geometry g = GeoJson.of(shape);
        if (!mayBeInvalid && !Plane.around(g).flat(g).isValid()) {
            throw refused("The boundary crosses itself. Use Repair first.");
        }
        return g;
    }

    private static Geometry fold(Geometry first, List<Geometry> others, int operation) {
        Geometry result = first;
        for (Geometry other : others) {
            result = OverlayNGRobust.overlay(result, other, operation);
        }
        return result;
    }

    private static Geometry buffer(Geometry flat, double distance) {
        if (Math.abs(distance) < 0.01) {
            throw ApiException.badRequest("INVALID_DISTANCE", "Enter a distance of at least 0.01 m.");
        }
        return BufferOp.bufferOp(flat, distance, new BufferParameters(12));
    }

    private static Geometry snap(Geometry flat, List<Geometry> others, double tolerance) {
        Geometry target = GeoJson.FACTORY.createGeometryCollection(others.toArray(Geometry[]::new));
        Geometry snapped = new GeometrySnapper(flat).snapTo(target, tolerance);
        if (!snapped.isValid()) {
            throw refused("With this tolerance the boundary would cross itself. Use a smaller one.");
        }
        if (snapped.equalsExact(flat)) {
            throw refused("No point lies within " + tolerance + " m of the other lands, so nothing would move.");
        }
        return snapped;
    }

    /** Cuts along a line. Pieces of a land with several sections that the line does not touch stay one part each. */
    private static List<Geometry> split(Geometry flat, JsonNode lineNode, Plane plane) {
        Geometry line = GeoJson.read(lineNode);
        if (!(line instanceof LineString) || line.getNumPoints() < 2 || line.getNumPoints() > 1000) {
            throw ApiException.badRequest("INVALID_LINE", "Draw the cutting line with at least two points.");
        }
        Geometry cut = plane.flat(line);
        List<Geometry> pieces = new ArrayList<>();
        boolean divided = false;
        for (Polygon p : GeoJson.polygons(flat)) {
            Polygonizer polygonizer = new Polygonizer();
            polygonizer.add(OverlayNGRobust.overlay(p.getBoundary(), cut, OverlayNG.UNION));
            List<Geometry> found = new ArrayList<>();
            for (Object o : polygonizer.getPolygons()) {
                Geometry piece = (Geometry) o;
                if (piece.getArea() >= MIN_AREA && p.contains(piece.getInteriorPoint())) {
                    found.add(piece);
                }
            }
            divided |= found.size() > 1;
            pieces.addAll(found.size() > 1 ? found : List.of(p));
        }
        if (!divided) {
            throw refused("The line does not divide the land. It must enter and leave the land, so start and end it outside.");
        }
        return pieces;
    }

    private static double limited(Double value, double min, double max, String name) {
        if (value == null || !(value >= min && value <= max)) {
            throw ApiException.badRequest("INVALID_DISTANCE", "The " + name + " must be between " + min + " and " + max + " metres.");
        }
        return value;
    }

    private static ApiException refused(String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "OPERATION_FAILED", message);
    }
}
