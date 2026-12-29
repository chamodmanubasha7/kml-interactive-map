package com.kmlmap.land;

import com.kmlmap.dto.Bounds;
import com.kmlmap.dto.SurroundingsResponse.AdministrativeArea;
import com.kmlmap.land.LandMeasurer.RingResult;
import net.sf.geographiclib.Geodesic;
import org.locationtech.jts.algorithm.locate.IndexedPointInAreaLocator;
import org.locationtech.jts.algorithm.locate.SimplePointInAreaLocator;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.Location;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.Polygonal;
import org.locationtech.jts.operation.distance.IndexedFacetDistance;
import org.locationtech.jts.operation.polygonize.Polygonizer;
import org.locationtech.jts.simplify.DouglasPeuckerSimplifier;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Turns an Overpass answer into a list of features with their distance from the land boundary. */
final class NearbyAnalyzer {

    /** The nearest features kept per category; all features in range are still counted. */
    static final int MAX_PER_CATEGORY = 300;
    /** Closer than this (5 cm) counts as touching the boundary. */
    private static final double TOUCHING = 0.05;
    private static final String[] DIRECTIONS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
    private static final GeometryFactory GEOMETRY = new GeometryFactory();

    record Feature(Category category, String name, String kind, String osmType, long osmId, double distance,
                   String direction, String relation, double latitude, double longitude, Map<String, String> tags,
                   String geometry) {
    }

    record Result(List<Feature> features, Map<Category, Integer> found, List<AdministrativeArea> administrative) {
    }

    private final LocalProjection projection;
    private final Geometry land;
    private final IndexedFacetDistance distances;
    private final IndexedPointInAreaLocator landArea;
    private final double radius;

    NearbyAnalyzer(List<RingResult> rings, double centroidLatitude, double centroidLongitude, double radius) {
        this.projection = new LocalProjection(centroidLatitude, centroidLongitude);
        this.land = LandMeasurer.toPlane(rings, projection);
        this.distances = new IndexedFacetDistance(land);
        this.landArea = new IndexedPointInAreaLocator(land);
        this.radius = radius;
    }

    Result analyze(JsonNode elements) {
        Map<Category, List<Feature>> byCategory = new EnumMap<>(Category.class);
        List<AdministrativeArea> administrative = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JsonNode element : elements) {
            String type = element.path("type").asString("");
            Map<String, String> tags = tags(element.path("tags"));
            if ("area".equals(type)) {
                String level = tags.getOrDefault("admin_level", "");
                if (level.matches("\\d{1,2}")) {
                    administrative.add(new AdministrativeArea(Integer.parseInt(level), name(tags)));
                }
                continue;
            }
            long id = element.path("id").asLong();
            if (tags.isEmpty() || !seen.add(type + id)) {
                continue;
            }
            Category.Match match = Category.of(tags, "node".equals(type));
            if (match == null) {
                continue;
            }
            Geometry shape = shape(element, type, tags, match);
            Feature feature = shape == null || shape.isEmpty() ? null : describe(shape, match, tags, type, id);
            if (feature != null) {
                byCategory.computeIfAbsent(match.category(), k -> new ArrayList<>()).add(feature);
            }
        }
        administrative.sort(Comparator.comparingInt(AdministrativeArea::level));
        List<Feature> nearest = new ArrayList<>();
        Map<Category, Integer> found = new EnumMap<>(Category.class);
        byCategory.forEach((category, list) -> {
            found.put(category, list.size());
            list.stream().sorted(Comparator.comparingDouble(Feature::distance)).limit(MAX_PER_CATEGORY)
                    .forEach(nearest::add);
        });
        return new Result(nearest, found, administrative);
    }

    private Feature describe(Geometry shape, Category.Match match, Map<String, String> tags, String type, long id) {
        Coordinate[] near = distances.nearestPoints(shape); // on the land boundary, on the feature
        double distance = near[0].distance(near[1]);
        int featureParts = shape.getNumGeometries();
        int partsInLand = 0;
        for (int i = 0; i < featureParts; i++) {
            if (landArea.locate(shape.getGeometryN(i).getCoordinate()) != Location.EXTERIOR) {
                partsInLand++;
            }
        }
        int landParts = land.getNumGeometries();
        int landPartsInFeature = 0;
        if (shape instanceof Polygonal) {
            for (int i = 0; i < landParts; i++) {
                if (SimplePointInAreaLocator.locate(land.getGeometryN(i).getCoordinate(), shape) != Location.EXTERIOR) {
                    landPartsInFeature++;
                }
            }
        }
        String relation;
        if (distance < TOUCHING) {
            relation = "CROSSES";
        } else if (partsInLand == featureParts) {
            relation = "INSIDE";
        } else if (landPartsInFeature == landParts) {
            relation = "SURROUNDS";
        } else {
            relation = partsInLand > 0 || landPartsInFeature > 0 ? "CROSSES" : "NEARBY";
        }
        boolean nearby = "NEARBY".equals(relation);
        if (nearby && distance > radius) {
            return null;
        }
        double[] at = projection.toGeographic(near[1].x, near[1].y);
        String direction = null;
        if (nearby) {
            double bearing = (Math.toDegrees(Math.atan2(near[1].x, near[1].y)) + 360) % 360;
            direction = DIRECTIONS[(int) Math.round(bearing / 45) % 8];
        }
        String value = tags.get(match.key()).replace('_', ' ');
        String kind = "yes".equals(value) ? match.key() : match.key() + ": " + value;
        return new Feature(match.category(), name(tags), kind.length() > 120 ? kind.substring(0, 120) : kind, type, id,
                nearby ? distance : 0, direction, relation, at[1], at[0], tags, geoJson(shape));
    }

    // ---- Shapes --------------------------------------------------------------------------------

    private Geometry shape(JsonNode element, String type, Map<String, String> tags, Category.Match match) {
        switch (type) {
            case "node" -> {
                return GEOMETRY.createPoint(projection.toPlane(element.path("lon").asDouble(),
                        element.path("lat").asDouble()));
            }
            case "way" -> {
                Coordinate[] line = line(element.path("geometry"));
                if (line.length < 2) {
                    return null;
                }
                return isArea(line, tags, match) ? GEOMETRY.createPolygon(line) : GEOMETRY.createLineString(line);
            }
            case "relation" -> {
                List<Geometry> outer = new ArrayList<>();
                List<Geometry> inner = new ArrayList<>();
                for (JsonNode member : element.path("members")) {
                    Coordinate[] line = line(member.path("geometry"));
                    if (line.length >= 2) {
                        ("inner".equals(member.path("role").asString("")) ? inner : outer)
                                .add(GEOMETRY.createLineString(line));
                    }
                }
                return multipolygon(outer, inner);
            }
            default -> {
                return null;
            }
        }
    }

    /** Closed roads and streams are loops, not areas, unless the map data says so. */
    private static boolean isArea(Coordinate[] line, Map<String, String> tags, Category.Match match) {
        if (line.length < 4 || !line[0].equals2D(line[line.length - 1]) || "no".equals(tags.get("area"))) {
            return false;
        }
        boolean lineLike = match.category() == Category.ROAD
                || "waterway".equals(match.key()) && !"riverbank".equals(tags.get("waterway"));
        return !lineLike || "yes".equals(tags.get("area"));
    }

    private static Geometry multipolygon(List<Geometry> outer, List<Geometry> inner) {
        if (outer.isEmpty()) {
            return null;
        }
        List<Polygon> shells = polygonize(outer);
        if (shells.isEmpty()) {
            return GEOMETRY.createMultiLineString(outer.toArray(LineString[]::new));
        }
        Geometry area = shells.size() == 1 ? shells.get(0) : GEOMETRY.createMultiPolygon(shells.toArray(Polygon[]::new));
        List<Polygon> holes = polygonize(inner);
        if (!holes.isEmpty()) {
            try {
                Geometry cut = area.difference(GEOMETRY.createGeometryCollection(holes.toArray(Geometry[]::new)).union());
                return cut instanceof Polygonal && !cut.isEmpty() ? cut : area;
            } catch (RuntimeException e) {
                return area; // damaged map data: the outline alone is still right
            }
        }
        return area;
    }

    @SuppressWarnings("unchecked")
    private static List<Polygon> polygonize(List<Geometry> lines) {
        Polygonizer polygonizer = new Polygonizer();
        polygonizer.add(lines);
        return new ArrayList<>((Collection<Polygon>) polygonizer.getPolygons());
    }

    private Coordinate[] line(JsonNode geometry) {
        List<Coordinate> line = new ArrayList<>(geometry.size());
        for (JsonNode p : geometry) {
            if (p.has("lat")) {
                line.add(projection.toPlane(p.path("lon").asDouble(), p.path("lat").asDouble()));
            }
        }
        return line.toArray(Coordinate[]::new);
    }

    /** Back to longitude and latitude (7 decimals = 1 cm); very detailed shapes are simplified to 2 m. */
    private String geoJson(Geometry shape) {
        Geometry g = shape.getNumPoints() > 1500 ? DouglasPeuckerSimplifier.simplify(shape, 2) : shape;
        boolean multi = g.getNumGeometries() > 1;
        Geometry first = g.getGeometryN(0);
        String type = first instanceof Point ? "Point" : first instanceof Polygon ? "Polygon" : "LineString";
        StringBuilder out = new StringBuilder("{\"type\":\"").append(multi ? "Multi" : "").append(type)
                .append("\",\"coordinates\":").append(multi ? "[" : "");
        for (int i = 0; i < g.getNumGeometries(); i++) {
            out.append(i > 0 ? "," : "");
            Geometry part = g.getGeometryN(i);
            if (part instanceof Polygon p) {
                out.append('[');
                append(out, p.getExteriorRing().getCoordinates());
                for (int h = 0; h < p.getNumInteriorRing(); h++) {
                    out.append(',');
                    append(out, p.getInteriorRingN(h).getCoordinates());
                }
                out.append(']');
            } else if (part instanceof Point p) {
                appendPosition(out, p.getCoordinate());
            } else {
                append(out, part.getCoordinates());
            }
        }
        return out.append(multi ? "]}" : "}").toString();
    }

    private void append(StringBuilder out, Coordinate[] line) {
        out.append('[');
        for (int i = 0; i < line.length; i++) {
            out.append(i > 0 ? "," : "");
            appendPosition(out, line[i]);
        }
        out.append(']');
    }

    private void appendPosition(StringBuilder out, Coordinate c) {
        double[] p = projection.toGeographic(c.x, c.y);
        out.append(String.format(Locale.ROOT, "[%.7f,%.7f]", p[0], p[1]));
    }

    private static Map<String, String> tags(JsonNode node) {
        Map<String, String> tags = new LinkedHashMap<>();
        node.properties().forEach(e -> tags.put(e.getKey(), e.getValue().asString("")));
        return tags;
    }

    private static String name(Map<String, String> tags) {
        for (String key : new String[] {"name:en", "name", "ref", "brand", "operator"}) {
            String name = tags.get(key);
            if (name != null && !name.isBlank()) {
                return name.length() > 255 ? name.substring(0, 255) : name;
            }
        }
        return null;
    }

    /** The box around the land that contains everything within {@code radius} metres. */
    static Bounds expand(Bounds b, double radius) {
        double south = Geodesic.WGS84.Direct(b.south(), b.west(), 180, radius).lat2;
        double north = Geodesic.WGS84.Direct(b.north(), b.west(), 0, radius).lat2;
        double farthest = Math.abs(south) > Math.abs(north) ? south : north;
        double west = Geodesic.WGS84.Direct(farthest, b.west(), 270, radius).lon2;
        double east = Geodesic.WGS84.Direct(farthest, b.east(), 90, radius).lon2;
        return new Bounds(Math.min(west, b.west()), south, Math.max(east, b.east()), north);
    }
}
