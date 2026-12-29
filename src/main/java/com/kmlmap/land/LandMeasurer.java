package com.kmlmap.land;

import com.kmlmap.dto.Bounds;
import com.kmlmap.service.LandShape;
import net.sf.geographiclib.Geodesic;
import net.sf.geographiclib.GeodesicData;
import net.sf.geographiclib.PolygonArea;
import net.sf.geographiclib.PolygonResult;
import org.locationtech.jts.algorithm.locate.SimplePointInAreaLocator;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.Location;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.operation.valid.IsValidOp;
import org.locationtech.jts.operation.valid.TopologyValidationError;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Measures land polygons on the WGS 84 ellipsoid, the reference surface of KML and GPS coordinates.
 *
 * <ul>
 *   <li><b>Lengths</b>: the shortest line along the ellipsoid (geodesic) between neighbouring points;</li>
 *   <li><b>Areas</b>: the area enclosed by those geodesics (Karney's algorithm, GeographicLib);</li>
 *   <li><b>Net area</b>: outer boundaries minus holes, summed over all polygon sections;</li>
 *   <li><b>Centroid</b>: the centre of gravity of the net area, on a flat map centred at the land.</li>
 * </ul>
 * The results are horizontal measurements: slopes and altitudes are not considered.
 */
public final class LandMeasurer {

    /** Stored with every result. Change it when the calculation changes: files are then analysed again. */
    public static final String METHOD = "Geodesic area and length on the WGS 84 ellipsoid (GeographicLib 2.1, "
            + "Karney 2013); net area = outer boundaries minus holes; horizontal, without slope [v1]";

    /** More sections than this are not compared with each other (the check grows with the square). */
    private static final int MAX_OVERLAP_CHECK = 60;
    private static final GeometryFactory GEOMETRY = new GeometryFactory();

    private LandMeasurer() {
    }

    /** A boundary point; distance and bearing (degrees clockwise from north) lead to the next point of the ring. */
    public record BoundaryPoint(int number, double latitude, double longitude, Double altitude,
                                double distanceToNext, Double bearingToNext) {
    }

    /** {@code ring} 0 = outer boundary, 1, 2, ... = holes. */
    public record RingResult(int section, int ring, double area, double perimeter, List<BoundaryPoint> points) {
        boolean isInner() {
            return ring > 0;
        }
    }

    public record Result(List<RingResult> rings, double outerArea, double holeArea, double netArea,
                         double outerPerimeter, double holePerimeter, double centroidLatitude,
                         double centroidLongitude, boolean centroidInside, Bounds bounds, double width, double height,
                         Double altitudeMin, Double altitudeMax, List<String> warnings) {
        public int pointCount() {
            return rings.stream().mapToInt(r -> r.points().size()).sum();
        }

        public int holeCount() {
            return (int) rings.stream().filter(RingResult::isInner).count();
        }
    }

    public static Result measure(LandShape land) {
        List<RingResult> rings = new ArrayList<>();
        double outerArea = 0;
        double holeArea = 0;
        double outerPerimeter = 0;
        double holePerimeter = 0;
        boolean allClosed = true;
        Double altitudeMin = null;
        Double altitudeMax = null;
        Bounds bounds = null;
        for (int s = 0; s < land.sections().size(); s++) {
            List<LandShape.Ring> source = land.sections().get(s).rings();
            for (int r = 0; r < source.size(); r++) {
                RingResult ring = measureRing(s + 1, r, source.get(r).points());
                rings.add(ring);
                allClosed &= source.get(r).closedInFile();
                if (r == 0) {
                    outerArea += ring.area();
                    outerPerimeter += ring.perimeter();
                } else {
                    holeArea += ring.area();
                    holePerimeter += ring.perimeter();
                }
                for (BoundaryPoint p : ring.points()) {
                    Bounds at = new Bounds(p.longitude(), p.latitude(), p.longitude(), p.latitude());
                    bounds = bounds == null ? at : bounds.union(at);
                    if (p.altitude() != null) {
                        altitudeMin = altitudeMin == null ? p.altitude() : (Double) Math.min(altitudeMin, p.altitude());
                        altitudeMax = altitudeMax == null ? p.altitude() : (Double) Math.max(altitudeMax, p.altitude());
                    }
                }
            }
        }

        double[] centroid = centroid(rings, bounds);
        LocalProjection projection = new LocalProjection(centroid[1], centroid[0]);
        Geometry flat = toPlane(rings, projection);
        boolean inside = SimplePointInAreaLocator.locate(new Coordinate(0, 0), flat) != Location.EXTERIOR;

        List<String> warnings = new ArrayList<>();
        if (land.skippedCoordinates() > 0) {
            warnings.add(land.skippedCoordinates() + " unusable coordinate(s) of this land were left out, so the "
                    + "measurements may not describe the intended boundary.");
        }
        if (!allClosed) {
            warnings.add("The file does not repeat the first boundary point at the end, as KML requires. The boundary "
                    + "was closed with a straight line to the first point.");
        }
        checkGeometry(flat, projection, warnings);
        if (bounds.east() - bounds.west() > 180) {
            warnings.add("The boundary crosses the 180 degree meridian: the west and east extents cover the whole "
                    + "range between the lowest and the highest longitude.");
        }
        double midLat = (bounds.south() + bounds.north()) / 2;
        double midLon = (bounds.west() + bounds.east()) / 2;
        return new Result(rings, outerArea, holeArea, outerArea - holeArea, outerPerimeter, holePerimeter,
                centroid[1], centroid[0], inside, bounds,
                distance(midLat, bounds.west(), midLat, bounds.east()),
                distance(bounds.south(), midLon, bounds.north(), midLon),
                altitudeMin, altitudeMax, warnings);
    }

    private static RingResult measureRing(int section, int ringNumber, List<double[]> source) {
        PolygonArea polygon = new PolygonArea(Geodesic.WGS84, false);
        List<BoundaryPoint> points = new ArrayList<>(source.size());
        for (int i = 0; i < source.size(); i++) {
            double[] p = source.get(i);
            double[] next = source.get((i + 1) % source.size());
            polygon.AddPoint(p[1], p[0]);
            GeodesicData g = Geodesic.WGS84.Inverse(p[1], p[0], next[1], next[0]);
            Double bearing = g.s12 == 0 ? null : (Double) ((g.azi1 + 360) % 360);
            Double altitude = p.length > 2 && Double.isFinite(p[2]) ? (Double) p[2] : null;
            points.add(new BoundaryPoint(i + 1, p[1], p[0], altitude, g.s12, bearing));
        }
        PolygonResult result = polygon.Compute(false, true); // signed, so the drawing direction does not matter
        return new RingResult(section, ringNumber, Math.abs(result.area), result.perimeter, points);
    }

    static double distance(double lat1, double lon1, double lat2, double lon2) {
        return Geodesic.WGS84.Inverse(lat1, lon1, lat2, lon2).s12;
    }

    /** Repeated with the flat map centred on the previous result, which makes it accurate also for large areas. */
    private static double[] centroid(List<RingResult> rings, Bounds bounds) {
        BoundaryPoint first = rings.get(0).points().get(0);
        double[] center = {first.longitude(), first.latitude()};
        for (int i = 0; i < 4; i++) {
            LocalProjection projection = new LocalProjection(center[1], center[0]);
            Point c = toPlane(rings, projection).getCentroid();
            if (c.isEmpty() || !Double.isFinite(c.getX()) || !Double.isFinite(c.getY())) {
                return new double[] {bounds.centerLongitude(), bounds.centerLatitude()};
            }
            center = projection.toGeographic(c.getX(), c.getY());
        }
        return center;
    }

    /** The land as a flat shape in metres. */
    static Geometry toPlane(List<RingResult> rings, LocalProjection projection) {
        List<Polygon> polygons = new ArrayList<>();
        LinearRing shell = null;
        List<LinearRing> holes = new ArrayList<>();
        for (RingResult ring : rings) {
            Coordinate[] c = new Coordinate[ring.points().size() + 1];
            for (int i = 0; i < c.length - 1; i++) {
                c[i] = projection.toPlane(ring.points().get(i).longitude(), ring.points().get(i).latitude());
            }
            c[c.length - 1] = c[0].copy();
            if (ring.isInner()) {
                holes.add(GEOMETRY.createLinearRing(c));
            } else {
                if (shell != null) {
                    polygons.add(GEOMETRY.createPolygon(shell, holes.toArray(LinearRing[]::new)));
                    holes.clear();
                }
                shell = GEOMETRY.createLinearRing(c);
            }
        }
        polygons.add(GEOMETRY.createPolygon(shell, holes.toArray(LinearRing[]::new)));
        return polygons.size() == 1 ? polygons.get(0) : GEOMETRY.createMultiPolygon(polygons.toArray(Polygon[]::new));
    }

    private static void checkGeometry(Geometry land, LocalProjection projection, List<String> warnings) {
        for (int i = 0; i < land.getNumGeometries(); i++) {
            TopologyValidationError error = new IsValidOp(land.getGeometryN(i)).getValidationError();
            if (error == null) {
                continue;
            }
            String where = "";
            if (error.getCoordinate() != null) {
                double[] at = projection.toGeographic(error.getCoordinate().x, error.getCoordinate().y);
                where = String.format(Locale.ROOT, " near %.6f, %.6f", at[1], at[0]);
            }
            String problem = switch (error.getErrorType()) {
                case TopologyValidationError.SELF_INTERSECTION, TopologyValidationError.RING_SELF_INTERSECTION ->
                        "The boundary crosses or touches itself";
                case TopologyValidationError.HOLE_OUTSIDE_SHELL -> "An inner boundary lies outside the outer boundary";
                case TopologyValidationError.NESTED_HOLES -> "Inner boundaries overlap each other";
                default -> "The boundary is not a simple shape (" + error.getMessage() + ")";
            };
            warnings.add(problem + where + ". The calculated area is not reliable until the KML file is corrected.");
            return; // one message is enough; it names a place to look at
        }
        int n = land.getNumGeometries();
        if (n > MAX_OVERLAP_CHECK) {
            return;
        }
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                Geometry a = land.getGeometryN(i);
                Geometry b = land.getGeometryN(j);
                if (a.getEnvelopeInternal().intersects(b.getEnvelopeInternal()) && a.intersection(b).getArea() > 0.01) {
                    warnings.add("Polygon sections " + (i + 1) + " and " + (j + 1) + " overlap: the shared part is "
                            + "counted in both, so the total area is too large.");
                    return;
                }
            }
        }
    }
}
