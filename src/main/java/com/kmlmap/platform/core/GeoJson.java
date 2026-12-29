package com.kmlmap.platform.core;

import com.kmlmap.land.LandGeometry;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryCollection;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.MultiLineString;
import org.locationtech.jts.geom.MultiPoint;
import org.locationtech.jts.geom.MultiPolygon;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.Polygon;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** GeoJSON geometry (longitude, latitude, optional altitude) to and from JTS. Coordinates are copied, never changed. */
public final class GeoJson {

    public static final GeometryFactory FACTORY = new GeometryFactory();

    private GeoJson() {
    }

    /** Null when the geometry is missing or cannot be read. */
    public static Geometry read(JsonNode g) {
        if (g == null || !g.isObject()) {
            return null;
        }
        try {
            JsonNode c = g.path("coordinates");
            return switch (g.path("type").asString("")) {
                case "Point" -> FACTORY.createPoint(position(c));
                case "LineString" -> FACTORY.createLineString(line(c));
                case "Polygon" -> polygon(c);
                case "MultiPoint" -> FACTORY.createMultiPointFromCoords(line(c));
                case "MultiLineString" -> {
                    List<LineString> lines = new ArrayList<>();
                    c.forEach(l -> lines.add(FACTORY.createLineString(line(l))));
                    yield FACTORY.createMultiLineString(lines.toArray(LineString[]::new));
                }
                case "MultiPolygon" -> {
                    List<Polygon> polygons = new ArrayList<>();
                    c.forEach(p -> polygons.add(polygon(p)));
                    yield FACTORY.createMultiPolygon(polygons.toArray(Polygon[]::new));
                }
                case "GeometryCollection" -> {
                    List<Geometry> parts = new ArrayList<>();
                    g.path("geometries").forEach(p -> {
                        Geometry part = read(p);
                        if (part != null) {
                            parts.add(part);
                        }
                    });
                    yield FACTORY.createGeometryCollection(parts.toArray(Geometry[]::new));
                }
                default -> null;
            };
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Coordinate position(JsonNode p) {
        if (!p.isArray() || p.size() < 2 || !p.get(0).isNumber() || !p.get(1).isNumber()) {
            throw new IllegalArgumentException("not a position");
        }
        double x = p.get(0).doubleValue();
        double y = p.get(1).doubleValue();
        if (!(Math.abs(x) <= 180) || !(Math.abs(y) <= 90)) {
            throw new IllegalArgumentException("outside the world");
        }
        return p.size() > 2 && p.get(2).isNumber() ? new Coordinate(x, y, p.get(2).doubleValue()) : new Coordinate(x, y);
    }

    private static Coordinate[] line(JsonNode l) {
        Coordinate[] c = new Coordinate[l.size()];
        for (int i = 0; i < c.length; i++) {
            c[i] = position(l.get(i));
        }
        return c;
    }

    private static LinearRing ring(JsonNode r) {
        Coordinate[] c = line(r);
        if (c.length > 0 && !c[0].equals2D(c[c.length - 1])) {
            c = java.util.Arrays.copyOf(c, c.length + 1);
            c[c.length - 1] = c[0].copy();
        }
        return FACTORY.createLinearRing(c);
    }

    private static Polygon polygon(JsonNode p) {
        LinearRing[] holes = new LinearRing[Math.max(0, p.size() - 1)];
        for (int i = 0; i < holes.length; i++) {
            holes[i] = ring(p.get(i + 1));
        }
        return FACTORY.createPolygon(ring(p.get(0)), holes);
    }

    public static Map<String, Object> write(Geometry g) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("type", g.getGeometryType().equals("LinearRing") ? "LineString" : g.getGeometryType());
        if (g instanceof GeometryCollection c && !(g instanceof MultiPoint) && !(g instanceof MultiLineString) && !(g instanceof MultiPolygon)) {
            List<Object> parts = new ArrayList<>();
            for (int i = 0; i < c.getNumGeometries(); i++) {
                parts.add(write(c.getGeometryN(i)));
            }
            out.put("geometries", parts);
        } else {
            out.put("coordinates", coordinates(g));
        }
        return out;
    }

    private static Object coordinates(Geometry g) {
        return switch (g) {
            case Point p -> p.isEmpty() ? List.of() : position(p.getCoordinate());
            case LineString l -> positions(l);
            case Polygon p -> {
                List<Object> rings = new ArrayList<>();
                rings.add(positions(p.getExteriorRing()));
                for (int i = 0; i < p.getNumInteriorRing(); i++) {
                    rings.add(positions(p.getInteriorRingN(i)));
                }
                yield rings;
            }
            default -> {
                List<Object> parts = new ArrayList<>();
                for (int i = 0; i < g.getNumGeometries(); i++) {
                    parts.add(coordinates(g.getGeometryN(i)));
                }
                yield parts;
            }
        };
    }

    private static List<Object> positions(LineString l) {
        List<Object> list = new ArrayList<>(l.getNumPoints());
        for (Coordinate c : l.getCoordinates()) {
            list.add(position(c));
        }
        return list;
    }

    private static List<Double> position(Coordinate c) {
        return Double.isFinite(c.getZ()) ? List.of(c.x, c.y, c.getZ()) : List.of(c.x, c.y);
    }

    // ---- Land boundaries ----------------------------------------------------------------------------

    public static Geometry of(LandGeometry.Shape shape) {
        List<Polygon> polygons = new ArrayList<>();
        for (List<List<double[]>> rings : shape.polygons()) {
            LinearRing[] all = new LinearRing[rings.size()];
            for (int r = 0; r < all.length; r++) {
                List<double[]> points = rings.get(r);
                Coordinate[] c = new Coordinate[points.size() + 1];
                for (int i = 0; i < points.size(); i++) {
                    double[] p = points.get(i);
                    c[i] = p.length > 2 ? new Coordinate(p[0], p[1], p[2]) : new Coordinate(p[0], p[1]);
                }
                c[points.size()] = c[0].copy();
                all[r] = FACTORY.createLinearRing(c);
            }
            polygons.add(FACTORY.createPolygon(all[0], java.util.Arrays.copyOfRange(all, 1, all.length)));
        }
        return polygons.size() == 1 ? polygons.get(0) : FACTORY.createMultiPolygon(polygons.toArray(Polygon[]::new));
    }

    /** The polygons of a geometry as a land boundary (other parts are left out), or null when it has none. */
    public static LandGeometry.Shape toShape(Geometry g) {
        List<List<List<double[]>>> polygons = new ArrayList<>();
        for (Polygon p : polygons(g)) {
            List<List<double[]>> rings = new ArrayList<>();
            rings.add(points(p.getExteriorRing()));
            for (int i = 0; i < p.getNumInteriorRing(); i++) {
                rings.add(points(p.getInteriorRingN(i)));
            }
            polygons.add(rings);
        }
        return polygons.isEmpty() ? null : new LandGeometry.Shape(polygons);
    }

    public static List<Polygon> polygons(Geometry g) {
        List<Polygon> out = new ArrayList<>();
        if (g instanceof Polygon p) {
            if (!p.isEmpty()) {
                out.add(p);
            }
        } else if (g instanceof GeometryCollection) {
            for (int i = 0; i < g.getNumGeometries(); i++) {
                out.addAll(polygons(g.getGeometryN(i)));
            }
        }
        return out;
    }

    private static List<double[]> points(LineString ring) {
        Coordinate[] c = ring.getCoordinates();
        List<double[]> points = new ArrayList<>(c.length);
        for (int i = 0; i < c.length - 1; i++) {
            points.add(Double.isFinite(c[i].getZ()) ? new double[] {c[i].x, c[i].y, c[i].getZ()} : new double[] {c[i].x, c[i].y});
        }
        return points;
    }
}
