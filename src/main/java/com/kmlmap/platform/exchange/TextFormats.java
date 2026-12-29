package com.kmlmap.platform.exchange;

import com.kmlmap.platform.core.GeoJson;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.io.ParseException;
import org.locationtech.jts.io.WKTReader;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** GeoJSON, GPX and CSV. */
final class TextFormats {

    private TextFormats() {
    }

    // ---- GeoJSON --------------------------------------------------------------------------------------

    static Imported geoJson(Path file, Integer epsg, JsonMapper json) throws IOException {
        JsonNode root;
        try (InputStream in = Files.newInputStream(file)) {
            root = json.readTree(in);
        } catch (JacksonException e) {
            throw ImportService.refused("INVALID_GEOJSON", "The file is not valid JSON" + (e.getLocation() == null ? "." : " (line " + e.getLocation().getLineNr() + ")."));
        }
        Imported out = new Imported("GEOJSON");
        Crs crs = Crs.of(epsg != null ? epsg : 4326);
        String named = root.path("crs").path("properties").path("name").asString("");
        if (epsg == null && !named.isBlank() && !named.contains("CRS84")) {
            Matcher m = Pattern.compile("EPSG:+(\\d{4,6})$").matcher(named);
            if (!m.find()) {
                throw ImportService.refused("CRS_UNKNOWN", "The coordinate system \"" + named + "\" is not known here. Enter its EPSG number and try again.");
            }
            crs = Crs.of(Integer.parseInt(m.group(1)));
        }
        out.coordinateSystem = crs.label();
        String type = root.path("type").asString("");
        List<JsonNode> features = new ArrayList<>();
        switch (type) {
            case "FeatureCollection" -> root.path("features").forEach(features::add);
            case "Feature" -> features.add(root);
            case "Point", "LineString", "Polygon", "MultiPoint", "MultiLineString", "MultiPolygon", "GeometryCollection" -> {
                out.add(new LinkedHashMap<>(), readable(root, crs));
                return out;
            }
            default -> throw ImportService.refused("INVALID_GEOJSON", "The file is JSON, but not GeoJSON: it has no features.");
        }
        boolean projected = !"WGS 84 (EPSG:4326)".equals(crs.label());
        for (JsonNode f : features) {
            Map<String, String> attributes = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> p : f.path("properties").properties()) {
                JsonNode v = p.getValue();
                if (!v.isNull()) {
                    attributes.put(p.getKey(), v.isValueNode() ? v.asString() : v.toString());
                }
            }
            if (f.has("id")) {
                attributes.putIfAbsent("id", f.get("id").asString(""));
            }
            JsonNode g = f.path("geometry");
            if (g.isNull() || g.isMissingNode()) {
                out.leftOut("Feature without a geometry");
                continue;
            }
            Geometry geometry = projected ? projected(g, crs) : GeoJson.read(g);
            if (geometry == null) {
                out.leftOut("Geometry that cannot be read (type \"" + g.path("type").asString("") + "\" or coordinates outside the world)");
                continue;
            }
            out.add(attributes, geometry);
        }
        return out;
    }

    private static Geometry readable(JsonNode g, Crs crs) {
        return crs.label().startsWith("WGS") ? GeoJson.read(g) : projected(g, crs);
    }

    /** GeoJson.read refuses numbers that are not degrees; projected files are read by JTS's own rules instead. */
    private static Geometry projected(JsonNode g, Crs crs) {
        return switch (g.path("type").asString("")) {
            case "Point" -> crs.toWgs84(GeoJson.FACTORY.createPoint(line(List.of(g.path("coordinates")))[0]));
            case "LineString" -> crs.toWgs84(GeoJson.FACTORY.createLineString(line(g.path("coordinates"))));
            case "Polygon" -> crs.toWgs84(polygon(g.path("coordinates")));
            case "MultiPolygon" -> {
                List<org.locationtech.jts.geom.Polygon> list = new ArrayList<>();
                g.path("coordinates").forEach(p -> list.add(polygon(p)));
                yield crs.toWgs84(GeoJson.FACTORY.createMultiPolygon(list.toArray(org.locationtech.jts.geom.Polygon[]::new)));
            }
            default -> null;
        };
    }

    private static org.locationtech.jts.geom.Polygon polygon(JsonNode rings) {
        org.locationtech.jts.geom.LinearRing[] all = new org.locationtech.jts.geom.LinearRing[rings.size()];
        for (int i = 0; i < all.length; i++) {
            all[i] = GeoJson.FACTORY.createLinearRing(line(rings.get(i)));
        }
        return GeoJson.FACTORY.createPolygon(all[0], java.util.Arrays.copyOfRange(all, 1, all.length));
    }

    private static Coordinate[] line(Iterable<JsonNode> positions) {
        List<Coordinate> c = new ArrayList<>();
        positions.forEach(p -> c.add(p.size() > 2 ? new Coordinate(p.get(0).asDouble(), p.get(1).asDouble(), p.get(2).asDouble())
                : new Coordinate(p.path(0).asDouble(), p.path(1).asDouble())));
        return c.toArray(Coordinate[]::new);
    }

    // ---- GPX --------------------------------------------------------------------------------------------

    /** {@code closed}: a track that was walked around a land becomes an area (the user chooses this). */
    static Imported gpx(Path file, boolean closed) throws IOException {
        Imported out = new Imported("GPX");
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_COALESCING, true);
        try (InputStream in = Files.newInputStream(file)) {
            XMLStreamReader x = factory.createXMLStreamReader(in);
            Map<String, String> attributes = new LinkedHashMap<>();
            List<LineString> parts = new ArrayList<>();
            List<Coordinate> points = new ArrayList<>();
            Coordinate point = null;
            boolean gpx = false;
            int extensions = 0;
            boolean waypoint = false;
            while (x.hasNext()) {
                int event = x.next();
                if (event == XMLStreamConstants.DTD) {
                    throw ImportService.refused("DTD_NOT_ALLOWED", "The file contains a document type definition (DTD), which is not accepted.");
                }
                if (event == XMLStreamConstants.START_ELEMENT) {
                    String name = x.getLocalName();
                    if (name.equals("extensions")) {
                        extensions++;
                        out.leftOut("Device data in <extensions>");
                    }
                    if (extensions > 0) {
                        continue;
                    }
                    switch (name) {
                        case "gpx" -> gpx = true;
                        case "wpt", "trkpt", "rtept" -> {
                            point = new Coordinate(degrees(x, "lon", 180), degrees(x, "lat", 90));
                            waypoint = name.equals("wpt");
                            if (waypoint) {
                                attributes = new LinkedHashMap<>();
                            }
                        }
                        case "trk", "rte" -> {
                            attributes = new LinkedHashMap<>(Map.of("gpxType", name.equals("trk") ? "track" : "route"));
                            parts.clear();
                            points.clear();
                        }
                        case "trkseg" -> points.clear();
                        case "ele" -> {
                            String text = x.getElementText().strip();
                            if (point != null && text.matches("-?\\d+(\\.\\d+)?")) {
                                point.setZ(Double.parseDouble(text));
                            }
                        }
                        case "name", "desc", "cmt", "sym", "type", "time" -> {
                            String text = x.getElementText().strip();
                            if ((point == null && gpx && attributes.containsKey("gpxType") || waypoint) && !text.isEmpty()) {
                                attributes.put(name.equals("desc") ? "description" : name, text);
                            } else if (point != null && name.equals("time")) {
                                attributes.putIfAbsent("start", text);
                                attributes.put("end", text);
                            }
                        }
                        default -> { }
                    }
                } else if (event == XMLStreamConstants.END_ELEMENT) {
                    String name = x.getLocalName();
                    if (name.equals("extensions")) {
                        extensions--;
                        continue;
                    }
                    switch (name) {
                        case "wpt" -> {
                            out.add(attributes, GeoJson.FACTORY.createPoint(point));
                            point = null;
                            waypoint = false;
                            attributes = new LinkedHashMap<>();
                        }
                        case "trkpt", "rtept" -> {
                            points.add(point);
                            point = null;
                        }
                        case "trkseg" -> addLine(parts, points);
                        case "trk", "rte" -> {
                            if (name.equals("rte")) {
                                addLine(parts, points);
                            }
                            for (LineString l : closed ? parts : List.<LineString>of()) {
                                Coordinate[] c = l.getCoordinates();
                                if (c.length >= 3) {
                                    List<Coordinate> ring = new ArrayList<>(List.of(c));
                                    if (!c[0].equals2D(c[c.length - 1])) {
                                        ring.add(c[0].copy());
                                    }
                                    if (ring.size() >= 4) {
                                        out.add(new LinkedHashMap<>(attributes), GeoJson.FACTORY.createPolygon(ring.toArray(Coordinate[]::new)));
                                    }
                                }
                            }
                            if (!closed) {
                                out.add(attributes, parts.size() == 1 ? parts.get(0) : GeoJson.FACTORY.createMultiLineString(parts.toArray(LineString[]::new)));
                            }
                            attributes = new LinkedHashMap<>();
                        }
                        default -> { }
                    }
                }
            }
            if (!gpx) {
                throw ImportService.refused("INVALID_GPX", "The file is XML, but not GPX.");
            }
        } catch (XMLStreamException e) {
            throw ImportService.refused("INVALID_GPX", "The file is not valid GPX" + (e.getLocation() == null ? "." : " (line " + e.getLocation().getLineNumber() + ")."));
        }
        if (closed) {
            out.notes.add("Tracks and routes were closed to areas, as you chose. A handheld GPS is usually several metres off.");
        }
        return out;
    }

    private static void addLine(List<LineString> parts, List<Coordinate> points) {
        if (points.size() > 1) {
            parts.add(GeoJson.FACTORY.createLineString(points.toArray(Coordinate[]::new)));
        }
        points.clear();
    }

    private static double degrees(XMLStreamReader x, String name, double limit) {
        try {
            double v = Double.parseDouble(x.getAttributeValue(null, name));
            if (Math.abs(v) <= limit) {
                return v;
            }
        } catch (NumberFormatException | NullPointerException e) {
            // handled below
        }
        throw ImportService.refused("INVALID_GPX", "A point near line " + x.getLocation().getLineNumber() + " has no usable position.");
    }

    // ---- CSV ---------------------------------------------------------------------------------------------

    private static final Set<String> LATITUDE = Set.of("lat", "latitude", "y", "northing", "north");
    private static final Set<String> LONGITUDE = Set.of("lon", "lng", "long", "longitude", "x", "easting", "east");
    private static final Set<String> ALTITUDE = Set.of("altitude", "alt", "elevation", "ele", "z", "height");
    private static final Set<String> SHAPE = Set.of("wkt", "geometry", "geom", "thegeom", "shape");
    private static final Set<String> GROUP = Set.of("land", "parcel", "polygon", "boundary", "lot", "plot", "landreference");

    static Imported csv(Path file, Integer epsg) throws IOException {
        byte[] bytes = Files.readAllBytes(file);
        String text = decode(bytes);
        List<String[]> rows = rows(text);
        if (rows.size() < 2) {
            throw ImportService.refused("INVALID_CSV", "The table needs a line with column names and at least one more line.");
        }
        String[] head = rows.get(0);
        int lat = column(head, LATITUDE);
        int lon = column(head, LONGITUDE);
        int alt = column(head, ALTITUDE);
        int wkt = column(head, SHAPE);
        int group = column(head, GROUP);
        if (wkt < 0 && (lat < 0 || lon < 0)) {
            throw ImportService.refused("NO_COORDINATES", "The table has no columns for the position. Name them \"latitude\" and \"longitude\" (or \"wkt\" for shapes).");
        }
        Imported out = new Imported("CSV");
        Crs crs = Crs.of(epsg == null ? 4326 : epsg);
        out.coordinateSystem = epsg == null ? "Assumed to be WGS 84 (EPSG:4326): the table does not say" : crs.label();
        Map<String, List<Coordinate>> rings = new LinkedHashMap<>();
        Map<String, Map<String, String>> first = new LinkedHashMap<>();
        List<Object[]> points = new ArrayList<>();
        for (int r = 1; r < rows.size(); r++) {
            String[] row = rows.get(r);
            Map<String, String> attributes = new LinkedHashMap<>();
            for (int i = 0; i < Math.min(row.length, head.length); i++) {
                if (i != wkt && !row[i].isBlank() && !(wkt < 0 && (i == lat || i == lon || i == alt))) {
                    attributes.put(head[i].isBlank() ? "column " + (i + 1) : head[i].strip(), row[i].strip());
                }
            }
            if (wkt >= 0) {
                try {
                    out.add(attributes, row.length > wkt && !row[wkt].isBlank() ? crs.toWgs84(new WKTReader(GeoJson.FACTORY).read(row[wkt])) : null);
                } catch (ParseException | IllegalArgumentException e) {
                    out.leftOut("Line with an unreadable shape");
                }
                continue;
            }
            Double y = number(row, lat);
            Double x = number(row, lon);
            Double z = number(row, alt);
            if (x == null || y == null) {
                out.leftOut("Line without a readable position");
                continue;
            }
            Coordinate c = z == null ? new Coordinate(x, y) : new Coordinate(x, y, z);
            points.add(new Object[] {attributes, c});
            if (group >= 0 && row.length > group && !row[group].isBlank()) {
                rings.computeIfAbsent(row[group].strip(), k -> new ArrayList<>()).add(c);
                first.putIfAbsent(row[group].strip(), new LinkedHashMap<>(Map.of(head[group].strip(), row[group].strip(), "name", row[group].strip())));
            }
        }
        boolean areas = !rings.isEmpty() && rings.values().stream().allMatch(l -> l.size() >= 3) && rings.values().stream().mapToInt(List::size).sum() == points.size();
        if (areas) {
            out.notes.add("The points were joined to areas in the order of the table, one area for each value of \"" + head[group].strip() + "\".");
            rings.forEach((key, list) -> {
                if (!list.get(0).equals2D(list.get(list.size() - 1))) {
                    list.add(list.get(0).copy());
                }
                if (list.size() >= 4) {
                    out.add(first.get(key), crs.toWgs84(GeoJson.FACTORY.createPolygon(list.toArray(Coordinate[]::new))));
                } else {
                    out.leftOut("Area with fewer than 3 points");
                }
            });
        } else {
            for (Object[] p : points) {
                @SuppressWarnings("unchecked") Map<String, String> attributes = (Map<String, String>) p[0];
                out.add(attributes, crs.toWgs84(GeoJson.FACTORY.createPoint((Coordinate) p[1])));
            }
        }
        return out;
    }

    private static String decode(byte[] b) {
        if (b.length > 2 && (b[0] & 0xff) == 0xEF && (b[1] & 0xff) == 0xBB) {
            return new String(b, 3, b.length - 3, StandardCharsets.UTF_8);
        }
        if (b.length > 1 && (b[0] & 0xff) == 0xFF && (b[1] & 0xff) == 0xFE) {
            return new String(b, 2, b.length - 2, StandardCharsets.UTF_16LE);
        }
        String s = new String(b, StandardCharsets.UTF_8);
        return s.contains("\uFFFD") ? new String(b, Charset.forName("windows-1252")) : s;
    }

    private static int column(String[] head, Set<String> names) {
        for (int i = 0; i < head.length; i++) {
            if (names.contains(head[i].toLowerCase(Locale.ROOT).replaceAll("[^a-z]", ""))) {
                return i;
            }
        }
        return -1;
    }

    private static Double number(String[] row, int i) {
        if (i < 0 || i >= row.length) {
            return null;
        }
        String s = row[i].strip();
        if (s.matches("-?\\d+,\\d+")) {
            s = s.replace(',', '.'); // decimal comma
        }
        return s.matches("[-+]?(\\d+\\.?\\d*|\\.\\d+)([eE][-+]?\\d+)?") ? Double.valueOf(s) : null;
    }

    /** Quoted fields, line breaks in fields, and comma, semicolon or tab as separator (the most frequent in line 1). */
    static List<String[]> rows(String text) {
        String line = text.lines().findFirst().orElse("");
        char separator = ',';
        for (char c : new char[] {';', '\t'}) {
            if (line.chars().filter(x -> x == c).count() > line.chars().filter(x -> x == ',').count()) {
                separator = c;
            }
        }
        List<String[]> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i <= text.length(); i++) {
            char c = i < text.length() ? text.charAt(i) : '\n';
            if (quoted && i < text.length()) {
                if (c == '"' && i + 1 < text.length() && text.charAt(i + 1) == '"') {
                    cell.append('"');
                    i++;
                } else if (c == '"') {
                    quoted = false;
                } else {
                    cell.append(c);
                }
            } else if (c == '"' && cell.isEmpty()) {
                quoted = true;
            } else if (c == separator || c == '\n') {
                row.add(cell.toString().replace("\r", ""));
                cell.setLength(0);
                if (c == '\n') {
                    if (row.stream().anyMatch(s -> !s.isBlank())) {
                        rows.add(row.toArray(String[]::new));
                    }
                    row.clear();
                    if (rows.size() > 200_001) {
                        throw ImportService.refused("TOO_MANY_FEATURES", "The table has more than 200,000 lines.");
                    }
                }
            } else {
                cell.append(c);
            }
        }
        return rows;
    }
}
