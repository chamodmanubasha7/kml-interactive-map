package com.kmlmap.land;

import com.kmlmap.land.LandMeasurer.BoundaryPoint;
import com.kmlmap.land.LandMeasurer.RingResult;
import com.kmlmap.service.LandShape;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.operation.valid.IsValidOp;
import org.locationtech.jts.operation.valid.TopologyValidationError;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Edited land boundaries as GeoJSON (RFC 7946) Polygon or MultiPolygon objects: reading and checking what a
 * browser sends, and writing boundaries in that form.
 *
 * <p>Everything the browser sends is checked again here, independently of the checks in the page: geometry
 * type, structure, coordinate ranges, closed rings, minimum number of points, repeated points, rings without
 * area, self-intersections, inner boundaries outside or across their outer boundary, and size limits.</p>
 */
public final class LandGeometry {

    public static final int MAX_POINTS = 20_000;
    public static final int MAX_POLYGONS = 500;
    public static final int MAX_RINGS_PER_POLYGON = 500;
    private static final double MIN_ALTITUDE = -12_000;
    private static final double MAX_ALTITUDE = 100_000;
    /** A ring must enclose at least this much (square metres) to be a usable boundary. */
    private static final double MIN_RING_AREA = 0.01;
    private static final GeometryFactory GEOMETRY = new GeometryFactory();

    private LandGeometry() {
    }

    /** One problem; {@code polygon}, {@code ring} and {@code point} count from 0 (null when not known). */
    public record Problem(String severity, String code, String message, Integer polygon, Integer ring, Integer point) {
        static Problem error(String code, String message, Integer polygon, Integer ring, Integer point) {
            return new Problem("error", code, message, polygon, ring, point);
        }

        static Problem warning(String code, String message, Integer polygon, Integer ring, Integer point) {
            return new Problem("warning", code, message, polygon, ring, point);
        }

        public boolean isError() {
            return "error".equals(severity);
        }
    }

    /**
     * A boundary: polygons, each a list of rings (outer boundary first, then holes), each a list of points
     * {longitude, latitude[, altitude]} without the repeated closing point.
     */
    public record Shape(List<List<List<double[]>>> polygons) {
        public int pointCount() {
            return polygons.stream().flatMap(List::stream).mapToInt(List::size).sum();
        }

        public int holeCount() {
            return polygons.stream().mapToInt(p -> p.size() - 1).sum();
        }
    }

    /** The result of a check: {@code shape} is null when the structure itself could not be read. */
    public record Check(Shape shape, List<Problem> problems) {
        public boolean valid() {
            return shape != null && problems.stream().noneMatch(Problem::isError);
        }

        public String firstError() {
            return problems.stream().filter(Problem::isError).map(Problem::message).findFirst().orElse(null);
        }
    }

    // ---- Reading and checking --------------------------------------------------------------------

    public static Check check(JsonNode geometry) {
        List<Problem> problems = new ArrayList<>();
        Shape shape = read(geometry, problems);
        if (shape != null) {
            checkTopology(shape, problems); // the shape can still be measured when it has topology errors
        }
        return new Check(shape, problems);
    }

    private static Shape read(JsonNode node, List<Problem> problems) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            problems.add(Problem.error("EMPTY_GEOMETRY", "No boundary was sent.", null, null, null));
            return null;
        }
        if (!node.isObject()) {
            problems.add(Problem.error("INVALID_GEOMETRY", "The boundary must be a GeoJSON geometry object.", null, null, null));
            return null;
        }
        String type = node.path("type").asString("");
        JsonNode coordinates = node.path("coordinates");
        if (!"Polygon".equals(type) && !"MultiPolygon".equals(type)) {
            problems.add(Problem.error("UNSUPPORTED_GEOMETRY", "Only Polygon and MultiPolygon boundaries can be "
                    + "saved for a land (this one is \"" + shorten(type) + "\").", null, null, null));
            return null;
        }
        if (!coordinates.isArray() || coordinates.isEmpty()) {
            problems.add(Problem.error("EMPTY_GEOMETRY", "The boundary has no coordinates.", null, null, null));
            return null;
        }
        List<JsonNode> polygonNodes = new ArrayList<>();
        if ("Polygon".equals(type)) {
            polygonNodes.add(coordinates);
        } else {
            coordinates.forEach(polygonNodes::add);
        }
        if (polygonNodes.size() > MAX_POLYGONS) {
            problems.add(Problem.error("TOO_LARGE", "A land can have at most " + MAX_POLYGONS + " polygon sections.",
                    null, null, null));
            return null;
        }
        List<List<List<double[]>>> polygons = new ArrayList<>();
        int total = 0;
        for (int p = 0; p < polygonNodes.size(); p++) {
            JsonNode rings = polygonNodes.get(p);
            if (!rings.isArray() || rings.isEmpty()) {
                problems.add(Problem.error("EMPTY_GEOMETRY", where(p, null, null) + "has no boundary.", p, null, null));
                continue;
            }
            if (rings.size() > MAX_RINGS_PER_POLYGON) {
                problems.add(Problem.error("TOO_LARGE", where(p, null, null) + "has more than " + MAX_RINGS_PER_POLYGON
                        + " inner boundaries.", p, null, null));
                continue;
            }
            List<List<double[]>> polygon = new ArrayList<>();
            for (int r = 0; r < rings.size(); r++) {
                List<double[]> ring = readRing(rings.get(r), p, r, problems);
                if (ring != null) {
                    total += ring.size();
                    polygon.add(ring);
                }
            }
            polygons.add(polygon);
            if (total > MAX_POINTS) {
                problems.add(Problem.error("TOO_LARGE", "A land can have at most " + String.format(Locale.ROOT, "%,d",
                        MAX_POINTS) + " boundary points when it is edited.", null, null, null));
                return null;
            }
        }
        if (problems.stream().anyMatch(Problem::isError)) {
            return null;
        }
        Shape shape = new Shape(polygons);
        double west = Double.MAX_VALUE;
        double east = -Double.MAX_VALUE;
        for (List<List<double[]>> polygon : polygons) {
            for (List<double[]> ring : polygon) {
                for (double[] point : ring) {
                    west = Math.min(west, point[0]);
                    east = Math.max(east, point[0]);
                }
            }
        }
        if (east - west > 180) {
            problems.add(Problem.error("UNSUPPORTED_GEOMETRY", "Boundaries that cross the 180° meridian cannot be "
                    + "edited.", null, null, null));
            return null;
        }
        return shape;
    }

    /** A ring: positions, closed, at least three different points, no point repeated directly. */
    private static List<double[]> readRing(JsonNode node, int p, int r, List<Problem> problems) {
        String where = where(p, r, null);
        if (!node.isArray()) {
            problems.add(Problem.error("INVALID_GEOMETRY", where + "is not a list of points.", p, r, null));
            return null;
        }
        if (node.size() < 4) {
            problems.add(Problem.error("TOO_FEW_POINTS", where + "needs at least 3 points (it has "
                    + Math.max(0, node.size() - 1) + ").", p, r, null));
            return null;
        }
        if (node.size() > MAX_POINTS + 1) {
            problems.add(Problem.error("TOO_LARGE", where + "has too many points.", p, r, null));
            return null;
        }
        List<double[]> points = new ArrayList<>(node.size());
        for (int i = 0; i < node.size(); i++) {
            double[] position = readPosition(node.get(i), p, r, i, problems);
            if (position == null) {
                return null;
            }
            points.add(position);
        }
        double[] first = points.get(0);
        double[] last = points.get(points.size() - 1);
        if (first[0] != last[0] || first[1] != last[1]) {
            problems.add(Problem.error("RING_NOT_CLOSED", where + "is not closed: the last position must repeat the "
                    + "first one.", p, r, null));
            return null;
        }
        points.remove(points.size() - 1);
        for (int i = 0; i < points.size(); i++) {
            double[] a = points.get(i);
            double[] b = points.get((i + 1) % points.size());
            if (a[0] == b[0] && a[1] == b[1]) {
                problems.add(Problem.error("DUPLICATE_POINT", where + "points " + (i + 1) + " and "
                        + ((i + 1) % points.size() + 1) + " are at the same place. Delete one of them.", p, r, i));
                return null;
            }
        }
        if (points.size() < 3) {
            problems.add(Problem.error("TOO_FEW_POINTS", where + "needs at least 3 different points.", p, r, null));
            return null;
        }
        return points;
    }

    private static double[] readPosition(JsonNode node, int p, int r, int i, List<Problem> problems) {
        String where = where(p, r, i);
        if (!node.isArray() || node.size() < 2 || node.size() > 3) {
            problems.add(Problem.error("INVALID_COORDINATE", where + "must be [longitude, latitude] or "
                    + "[longitude, latitude, altitude].", p, r, i));
            return null;
        }
        double[] values = new double[node.size()];
        for (int k = 0; k < node.size(); k++) {
            JsonNode n = node.get(k);
            if (!n.isNumber() || !Double.isFinite(n.doubleValue())) {
                problems.add(Problem.error("INVALID_COORDINATE", where + "contains a value that is not a number.", p, r, i));
                return null;
            }
            values[k] = n.doubleValue();
        }
        if (values[0] < -180 || values[0] > 180) {
            problems.add(Problem.error("INVALID_COORDINATE", where + "has the longitude " + values[0]
                    + ", outside -180 to 180.", p, r, i));
            return null;
        }
        if (values[1] < -90 || values[1] > 90) {
            problems.add(Problem.error("INVALID_COORDINATE", where + "has the latitude " + values[1]
                    + ", outside -90 to 90.", p, r, i));
            return null;
        }
        if (values.length == 3 && (values[2] < MIN_ALTITUDE || values[2] > MAX_ALTITUDE)) {
            problems.add(Problem.error("INVALID_COORDINATE", where + "has an impossible altitude (" + values[2]
                    + " m).", p, r, i));
            return null;
        }
        return values;
    }

    /** Self-intersections, holes outside or across their outer boundary, rings without area, overlaps. */
    private static void checkTopology(Shape shape, List<Problem> problems) {
        double[] centre = centre(shape);
        LocalProjection projection = new LocalProjection(centre[1], centre[0]);
        List<Polygon> flat = new ArrayList<>();
        for (int p = 0; p < shape.polygons().size(); p++) {
            List<List<double[]>> rings = shape.polygons().get(p);
            LinearRing shell = null;
            List<LinearRing> holes = new ArrayList<>();
            for (int r = 0; r < rings.size(); r++) {
                LinearRing ring = GEOMETRY.createLinearRing(plane(rings.get(r), projection));
                if (r == 0) {
                    shell = ring;
                } else {
                    holes.add(ring);
                }
            }
            Polygon polygon = GEOMETRY.createPolygon(shell, holes.toArray(LinearRing[]::new));
            flat.add(polygon);
            TopologyValidationError error = new IsValidOp(polygon).getValidationError();
            if (error != null) {
                problems.add(topologyProblem(error, p, rings, projection));
                continue; // a ring that crosses itself can enclose "no area" too: that message would mislead
            }
            for (int r = 0; r < rings.size(); r++) {
                LinearRing ring = r == 0 ? shell : holes.get(r - 1);
                if (GEOMETRY.createPolygon(ring).getArea() < MIN_RING_AREA) {
                    problems.add(Problem.error("TOPOLOGY_NO_AREA", where(p, r, null) + "encloses no area (its points "
                            + "lie on one line or on top of each other).", p, r, null));
                }
            }
        }
        if (problems.stream().anyMatch(Problem::isError) || flat.size() < 2 || flat.size() > 60) {
            return;
        }
        for (int i = 0; i < flat.size(); i++) {
            for (int j = i + 1; j < flat.size(); j++) {
                Geometry a = flat.get(i);
                Geometry b = flat.get(j);
                if (a.getEnvelopeInternal().intersects(b.getEnvelopeInternal()) && a.intersection(b).getArea() > 0.01) {
                    problems.add(Problem.warning("SECTIONS_OVERLAP", "Sections " + (i + 1) + " and " + (j + 1)
                            + " overlap: the shared part is counted in both, so the total area is too large.", j, 0, null));
                    return;
                }
            }
        }
    }

    private static Problem topologyProblem(TopologyValidationError error, int p, List<List<double[]>> rings,
                                           LocalProjection projection) {
        String problem = switch (error.getErrorType()) {
            case TopologyValidationError.SELF_INTERSECTION, TopologyValidationError.RING_SELF_INTERSECTION ->
                    "the boundary crosses or touches itself";
            case TopologyValidationError.HOLE_OUTSIDE_SHELL -> "an inner boundary lies outside the outer boundary";
            case TopologyValidationError.NESTED_HOLES -> "an inner boundary lies inside another inner boundary";
            case TopologyValidationError.DISCONNECTED_INTERIOR -> "the inner boundaries cut the land into pieces";
            case TopologyValidationError.TOO_FEW_POINTS -> "a ring has too few points";
            default -> "the boundary is not a simple shape (" + error.getMessage() + ")";
        };
        Integer ring = null;
        Integer point = null;
        String near = "";
        Coordinate at = error.getCoordinate();
        if (at != null) {
            double best = Double.MAX_VALUE;
            for (int r = 0; r < rings.size(); r++) {
                for (int i = 0; i < rings.get(r).size(); i++) {
                    double[] v = rings.get(r).get(i);
                    double d = projection.toPlane(v[0], v[1]).distance(at);
                    if (d < best) {
                        best = d;
                        ring = r;
                        point = i;
                    }
                }
            }
            double[] geo = projection.toGeographic(at.x, at.y);
            near = String.format(Locale.ROOT, " near %.6f, %.6f", geo[1], geo[0]);
            if (ring != null) {
                near += " (close to point " + (point + 1) + (ring == 0 ? " of the outer boundary" : " of inner boundary " + ring) + ")";
            }
        }
        String code = error.getErrorType() == TopologyValidationError.HOLE_OUTSIDE_SHELL
                || error.getErrorType() == TopologyValidationError.NESTED_HOLES
                || error.getErrorType() == TopologyValidationError.DISCONNECTED_INTERIOR
                ? "TOPOLOGY_INVALID_HOLE" : "TOPOLOGY_SELF_INTERSECTION";
        return Problem.error(code, "Section " + (p + 1) + ": " + problem + near + ".", p, ring, point);
    }

    private static Coordinate[] plane(List<double[]> ring, LocalProjection projection) {
        Coordinate[] c = new Coordinate[ring.size() + 1];
        for (int i = 0; i < ring.size(); i++) {
            c[i] = projection.toPlane(ring.get(i)[0], ring.get(i)[1]);
        }
        c[ring.size()] = c[0].copy();
        return c;
    }

    private static double[] centre(Shape shape) {
        double west = Double.MAX_VALUE;
        double east = -Double.MAX_VALUE;
        double south = Double.MAX_VALUE;
        double north = -Double.MAX_VALUE;
        for (List<List<double[]>> polygon : shape.polygons()) {
            for (double[] v : polygon.get(0)) {
                west = Math.min(west, v[0]);
                east = Math.max(east, v[0]);
                south = Math.min(south, v[1]);
                north = Math.max(north, v[1]);
            }
        }
        return new double[] {(west + east) / 2, (south + north) / 2};
    }

    private static String where(Integer p, Integer r, Integer i) {
        StringBuilder s = new StringBuilder("Section ").append(p + 1);
        if (r != null) {
            s.append(r == 0 ? ", outer boundary" : ", inner boundary " + r);
        }
        if (i != null) {
            s.append(", position ").append(i + 1);
        }
        return s.append(": ").toString();
    }

    private static String shorten(String text) {
        return text.length() > 40 ? text.substring(0, 40) + "…" : text;
    }

    // ---- Conversions -----------------------------------------------------------------------------

    /** The boundary as the measurer and the KML writer read it. */
    public static LandShape toLandShape(Shape shape, int featureIndex, String name, String description,
                                        String altitudeMode, Map<String, String> attributes) {
        List<LandShape.Section> sections = new ArrayList<>();
        for (List<List<double[]>> polygon : shape.polygons()) {
            List<LandShape.Ring> rings = new ArrayList<>();
            for (List<double[]> ring : polygon) {
                rings.add(new LandShape.Ring(ring, true));
            }
            sections.add(new LandShape.Section(rings));
        }
        return new LandShape(featureIndex, name, description, altitudeMode, attributes, sections, 0);
    }

    /** The boundary of measured rings (as stored for a land) as a {@link Shape}. */
    public static Shape fromRings(List<RingResult> rings) {
        List<List<List<double[]>>> polygons = new ArrayList<>();
        for (RingResult ring : rings) {
            if (ring.ring() == 0 || polygons.isEmpty()) {
                polygons.add(new ArrayList<>());
            }
            List<double[]> points = new ArrayList<>(ring.points().size());
            for (BoundaryPoint p : ring.points()) {
                points.add(p.altitude() == null ? new double[] {p.longitude(), p.latitude()}
                        : new double[] {p.longitude(), p.latitude(), p.altitude()});
            }
            polygons.get(polygons.size() - 1).add(points);
        }
        return new Shape(polygons);
    }

    /**
     * GeoJSON geometry: Polygon for one section, otherwise MultiPolygon; rings closed, outer boundaries
     * counterclockwise and holes clockwise (RFC 7946), altitudes kept where they are known.
     */
    public static Map<String, Object> toGeoJson(Shape shape) {
        List<List<List<List<Double>>>> polygons = new ArrayList<>();
        for (List<List<double[]>> polygon : shape.polygons()) {
            List<List<List<Double>>> rings = new ArrayList<>();
            for (int r = 0; r < polygon.size(); r++) {
                rings.add(closedRing(polygon.get(r), r > 0));
            }
            polygons.add(rings);
        }
        Map<String, Object> geometry = new LinkedHashMap<>();
        geometry.put("type", polygons.size() == 1 ? "Polygon" : "MultiPolygon");
        geometry.put("coordinates", polygons.size() == 1 ? polygons.get(0) : polygons);
        return geometry;
    }

    /** Outer rings counterclockwise and inner rings clockwise; the first point is repeated at the end. */
    static List<List<Double>> closedRing(List<double[]> ring, boolean inner) {
        List<List<Double>> line = new ArrayList<>(ring.size() + 1);
        double[] origin = ring.get(0);
        double twiceArea = 0;
        for (int i = 0; i < ring.size(); i++) {
            double[] p = ring.get(i);
            double[] next = ring.get((i + 1) % ring.size());
            twiceArea += (p[0] - origin[0]) * (next[1] - origin[1]) - (next[0] - origin[0]) * (p[1] - origin[1]);
            line.add(p.length > 2 ? List.of(p[0], p[1], p[2]) : List.of(p[0], p[1]));
        }
        line.add(line.get(0));
        if (twiceArea > 0 == inner) {
            Collections.reverse(line);
        }
        return line;
    }
}
