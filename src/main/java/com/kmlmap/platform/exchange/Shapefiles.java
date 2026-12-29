package com.kmlmap.platform.exchange;

import com.kmlmap.platform.core.GeoJson;
import org.locationtech.jts.algorithm.Orientation;
import org.locationtech.jts.algorithm.PointLocation;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.Polygon;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** ESRI Shapefiles (in a ZIP archive), after the published technical description. */
final class Shapefiles {

    static final String WGS84 = "GEOGCS[\"GCS_WGS_1984\",DATUM[\"D_WGS_1984\",SPHEROID[\"WGS_1984\",6378137.0,298.257223563]],PRIMEM[\"Greenwich\",0.0],"
            + "UNIT[\"Degree\",0.0174532925199433]]";

    private Shapefiles() {
    }

    // ---- Reading ------------------------------------------------------------------------------------

    static Imported read(Path zip, Integer epsg) throws IOException {
        Map<String, byte[]> files = Archive.read(zip, n -> n.toLowerCase(Locale.ROOT).matches(".*\\.(shp|dbf|prj|cpg)"));
        Imported out = new Imported("SHAPEFILE");
        List<String> layers = files.keySet().stream().filter(n -> n.toLowerCase(Locale.ROOT).endsWith(".shp")).toList();
        if (layers.isEmpty()) {
            throw ImportService.refused("NO_SHAPEFILE", "The ZIP archive has no .shp file. Pack the .shp, .shx, .dbf and .prj files together.");
        }
        List<String> systems = new ArrayList<>();
        for (String shp : layers) {
            String base = shp.substring(0, shp.length() - 4);
            byte[] prj = other(files, base, ".prj");
            Integer code = epsg != null ? epsg : prj == null ? null : Crs.fromWkt(new String(prj, StandardCharsets.UTF_8));
            if (code == null) {
                throw ImportService.refused("CRS_UNKNOWN", (prj == null ? "The shapefile has no .prj file, so its coordinate system is not known."
                        : "The coordinate system in the .prj file is not known here.") + " Enter its EPSG number (for example 5235 for the Sri Lanka Grid 1999) and try again.");
            }
            Crs crs = Crs.of(code);
            systems.add(crs.label());
            byte[] cpg = other(files, base, ".cpg");
            List<Map<String, String>> rows = table(other(files, base, ".dbf"), cpg == null ? null : new String(cpg, StandardCharsets.US_ASCII).strip(), out);
            if (rows == null) {
                out.notes.add("The shapefile has no .dbf file, so its features have no attributes.");
            }
            String layer = base.substring(base.lastIndexOf('/') + 1);
            int number = 0;
            for (Geometry g : shapes(files.get(shp), out)) {
                Map<String, String> row = rows != null && number < rows.size() ? rows.get(number) : new LinkedHashMap<>();
                number++;
                if (row == null) {
                    continue; // marked as deleted
                }
                if (layers.size() > 1) {
                    row.put("layer", layer);
                }
                out.add(row, g == null ? null : crs.toWgs84(g));
            }
        }
        out.coordinateSystem = String.join("; ", systems.stream().distinct().toList());
        files.forEach((name, content) -> {
            if (content == null && !name.toLowerCase(Locale.ROOT).matches(".*\\.(shx|sbn|sbx|qix|qpj|shp\\.xml|fix|ain|aih|atx)")) {
                out.leftOut("Other file in the archive: " + name);
            }
        });
        return out;
    }

    private static byte[] other(Map<String, byte[]> files, String base, String extension) {
        return files.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(base + extension)).map(Map.Entry::getValue).findFirst().orElse(null);
    }

    private static List<Geometry> shapes(byte[] data, Imported out) {
        List<Geometry> list = new ArrayList<>();
        ByteBuffer b = ByteBuffer.wrap(data);
        try {
            if (b.getInt(0) != 9994) {
                throw ImportService.refused("DAMAGED_SHAPEFILE", "The .shp file is not a shapefile.");
            }
            int at = 100;
            while (at + 12 <= data.length) {
                int length = b.order(ByteOrder.BIG_ENDIAN).getInt(at + 4) * 2;
                if (length < 4 || at + 8 + (long) length > data.length) {
                    throw new BufferUnderflowException();
                }
                list.add(shape(b.slice(at + 8, length).order(ByteOrder.LITTLE_ENDIAN), out));
                at += 8 + length;
            }
        } catch (BufferUnderflowException | IndexOutOfBoundsException | IllegalArgumentException e) {
            throw ImportService.refused("DAMAGED_SHAPEFILE", "The .shp file is damaged: record " + (list.size() + 1) + " cannot be read.");
        }
        return list;
    }

    private static Geometry shape(ByteBuffer b, Imported out) {
        int type = b.getInt(0);
        boolean z = type > 10 && type < 20;
        switch (type) {
            case 0:
                return null;
            case 1, 11, 21:
                return GeoJson.FACTORY.createPoint(z ? new Coordinate(b.getDouble(4), b.getDouble(12), b.getDouble(20)) : new Coordinate(b.getDouble(4), b.getDouble(12)));
            case 8, 18, 28: {
                int n = b.getInt(36);
                return GeoJson.FACTORY.createMultiPointFromCoords(points(b, 40, n, z ? 40 + 16 * n + 16 : -1));
            }
            case 3, 13, 23, 5, 15, 25: {
                int parts = b.getInt(36);
                int n = b.getInt(40);
                if (parts < 1 || parts > n || n > b.capacity() / 16) {
                    throw new IllegalArgumentException();
                }
                int start = 44 + 4 * parts;
                Coordinate[] all = points(b, start, n, z ? start + 16 * n + 16 : -1);
                List<Coordinate[]> lines = new ArrayList<>();
                for (int i = 0; i < parts; i++) {
                    lines.add(java.util.Arrays.copyOfRange(all, b.getInt(44 + 4 * i), i + 1 < parts ? b.getInt(44 + 4 * (i + 1)) : n));
                }
                return type % 10 == 3 ? GeoJson.FACTORY.createMultiLineString(lines.stream().filter(l -> l.length > 1).map(GeoJson.FACTORY::createLineString)
                        .toArray(LineString[]::new)) : polygon(lines, out);
            }
            default:
                out.leftOut("Shape type " + type + " (3D surfaces cannot be shown)");
                return null;
        }
    }

    private static Coordinate[] points(ByteBuffer b, int at, int n, int zAt) {
        if (n < 0 || n > b.capacity() / 16) {
            throw new IllegalArgumentException();
        }
        Coordinate[] c = new Coordinate[n];
        for (int i = 0; i < n; i++) {
            double x = b.getDouble(at + 16 * i);
            double y = b.getDouble(at + 16 * i + 8);
            c[i] = zAt < 0 ? new Coordinate(x, y) : new Coordinate(x, y, b.getDouble(zAt + 8 * i));
        }
        return c;
    }

    /** Clockwise rings are outer boundaries, the others are holes of the outer boundary around them. */
    private static Geometry polygon(List<Coordinate[]> rings, Imported out) {
        List<Coordinate[]> shells = new ArrayList<>();
        List<Coordinate[]> holes = new ArrayList<>();
        for (Coordinate[] r : rings) {
            if (r.length < 4 || !r[0].equals2D(r[r.length - 1])) {
                out.leftOut("Ring with fewer than 3 points or without an end");
            } else if (Orientation.isCCW(r) && rings.size() > 1) {
                holes.add(r);
            } else {
                shells.add(r);
            }
        }
        List<List<LinearRing>> inner = new ArrayList<>();
        shells.forEach(s -> inner.add(new ArrayList<>()));
        for (Coordinate[] h : holes) {
            int best = -1;
            for (int i = 0; i < shells.size(); i++) {
                Coordinate[] ring = shells.get(i);
                if (java.util.Arrays.stream(h).filter(p -> PointLocation.isInRing(p, ring)).count() * 2 > h.length) {
                    best = i;
                    break;
                }
            }
            if (best < 0) { // drawn in the wrong direction
                shells.add(h);
                inner.add(new ArrayList<>());
            } else {
                inner.get(best).add(GeoJson.FACTORY.createLinearRing(h));
            }
        }
        List<Polygon> polygons = new ArrayList<>();
        for (int i = 0; i < shells.size(); i++) {
            polygons.add(GeoJson.FACTORY.createPolygon(GeoJson.FACTORY.createLinearRing(shells.get(i)), inner.get(i).toArray(LinearRing[]::new)));
        }
        return polygons.isEmpty() ? null : polygons.size() == 1 ? polygons.get(0) : GeoJson.FACTORY.createMultiPolygon(polygons.toArray(Polygon[]::new));
    }

    /** The attribute table; deleted rows are null so that the row numbers stay right. */
    private static List<Map<String, String>> table(byte[] data, String charsetName, Imported out) {
        if (data == null) {
            return null;
        }
        Charset charset = StandardCharsets.UTF_8;
        try {
            charset = charsetName != null && !charsetName.isEmpty() ? Charset.forName(charsetName.matches("\\d+") ? "windows-" + charsetName : charsetName)
                    : Charset.forName("windows-1252");
        } catch (IllegalArgumentException e) {
            out.notes.add("The text encoding \"" + charsetName + "\" is not known; UTF-8 was used.");
        }
        try {
            ByteBuffer b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
            int count = b.getInt(4);
            int start = b.getShort(8) & 0xffff;
            int size = b.getShort(10) & 0xffff;
            record Field(String name, char type, int length) {
            }
            List<Field> fields = new ArrayList<>();
            for (int at = 32; at + 32 <= start && data[at] != 0x0D; at += 32) {
                int end = at;
                while (end < at + 11 && data[end] != 0) {
                    end++;
                }
                fields.add(new Field(new String(data, at, end - at, charset).strip(), (char) data[at + 11], data[at + 16] & 0xff));
            }
            List<Map<String, String>> rows = new ArrayList<>();
            for (int r = 0; r < count && start + (long) (r + 1) * size <= data.length; r++) {
                int at = start + r * size;
                if (data[at] == '*') {
                    rows.add(null);
                    continue;
                }
                at++;
                Map<String, String> row = new LinkedHashMap<>();
                for (Field f : fields) {
                    String v = new String(data, at, f.length(), charset).replace("\0", "").strip();
                    at += f.length();
                    if (f.type() == 'M' || f.type() == 'B' || f.type() == 'G') {
                        if (r == 0) {
                            out.leftOut("Memo column \"" + f.name() + "\"");
                        }
                    } else if (!v.isEmpty()) {
                        row.put(f.name(), f.type() == 'D' && v.matches("\\d{8}") ? v.substring(0, 4) + "-" + v.substring(4, 6) + "-" + v.substring(6) : v);
                    }
                }
                rows.add(row);
            }
            return rows;
        } catch (IndexOutOfBoundsException e) {
            throw ImportService.refused("DAMAGED_SHAPEFILE", "The .dbf file of the shapefile is damaged.");
        }
    }

    // ---- Writing (polygons in WGS 84) -----------------------------------------------------------------

    /** .shp, .shx, .dbf, .prj and .cpg under one base name. Altitudes are not part of this shape type. */
    static Map<String, byte[]> write(String base, List<String> columns, List<Map<String, String>> rows, List<Geometry> shapes) {
        ByteArrayOutputStream shp = new ByteArrayOutputStream();
        ByteArrayOutputStream shx = new ByteArrayOutputStream();
        double[] all = {Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        int offset = 50;
        for (int i = 0; i < shapes.size(); i++) {
            byte[] record = polygonRecord(shapes.get(i), all);
            ByteBuffer head = ByteBuffer.allocate(8).putInt(i + 1).putInt(record.length / 2);
            shp.writeBytes(head.array());
            shp.writeBytes(record);
            shx.writeBytes(ByteBuffer.allocate(8).putInt(offset).putInt(record.length / 2).array());
            offset += 4 + record.length / 2;
        }
        Map<String, byte[]> out = new LinkedHashMap<>();
        out.put(base + ".shp", joined(header(shp.size(), all), shp));
        out.put(base + ".shx", joined(header(shx.size(), all), shx));
        out.put(base + ".dbf", dbf(columns, rows));
        out.put(base + ".prj", WGS84.getBytes(StandardCharsets.US_ASCII));
        out.put(base + ".cpg", "UTF-8".getBytes(StandardCharsets.US_ASCII));
        return out;
    }

    private static byte[] joined(byte[] head, ByteArrayOutputStream rest) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(head);
        out.writeBytes(rest.toByteArray());
        return out.toByteArray();
    }

    private static byte[] header(int contentBytes, double[] box) {
        ByteBuffer b = ByteBuffer.allocate(100);
        b.putInt(0, 9994).putInt(24, (100 + contentBytes) / 2);
        b.order(ByteOrder.LITTLE_ENDIAN).putInt(28, 1000).putInt(32, 5);
        for (int i = 0; i < 4; i++) {
            b.putDouble(36 + 8 * i, box[i]);
        }
        return b.array();
    }

    private static byte[] polygonRecord(Geometry g, double[] all) {
        List<Coordinate[]> rings = new ArrayList<>();
        for (Polygon p : GeoJson.polygons(g)) {
            rings.add(directed(p.getExteriorRing().getCoordinates(), false));
            for (int i = 0; i < p.getNumInteriorRing(); i++) {
                rings.add(directed(p.getInteriorRingN(i).getCoordinates(), true));
            }
        }
        int points = rings.stream().mapToInt(r -> r.length).sum();
        ByteBuffer b = ByteBuffer.allocate(44 + 4 * rings.size() + 16 * points).order(ByteOrder.LITTLE_ENDIAN);
        var e = g.getEnvelopeInternal();
        b.putInt(5).putDouble(e.getMinX()).putDouble(e.getMinY()).putDouble(e.getMaxX()).putDouble(e.getMaxY()).putInt(rings.size()).putInt(points);
        int start = 0;
        for (Coordinate[] r : rings) {
            b.putInt(start);
            start += r.length;
        }
        for (Coordinate[] r : rings) {
            for (Coordinate c : r) {
                b.putDouble(c.x).putDouble(c.y);
            }
        }
        all[0] = Math.min(all[0], e.getMinX());
        all[1] = Math.min(all[1], e.getMinY());
        all[2] = Math.max(all[2], e.getMaxX());
        all[3] = Math.max(all[3], e.getMaxY());
        return b.array();
    }

    private static Coordinate[] directed(Coordinate[] ring, boolean counterclockwise) {
        if (Orientation.isCCW(ring) == counterclockwise) {
            return ring;
        }
        Coordinate[] turned = new Coordinate[ring.length];
        for (int i = 0; i < ring.length; i++) {
            turned[i] = ring[ring.length - 1 - i];
        }
        return turned;
    }

    private static byte[] dbf(List<String> columns, List<Map<String, String>> rows) {
        int[] widths = new int[columns.size()];
        List<byte[][]> cells = new ArrayList<>();
        for (Map<String, String> row : rows) {
            byte[][] line = new byte[columns.size()][];
            for (int i = 0; i < line.length; i++) {
                String v = row.get(columns.get(i));
                line[i] = shortened(v == null ? "" : v.replaceAll("\\s+", " "), 254);
                widths[i] = Math.max(widths[i], Math.max(1, line[i].length));
            }
            cells.add(line);
        }
        int size = 1 + java.util.Arrays.stream(widths).sum();
        int start = 32 + 32 * columns.size() + 1;
        ByteBuffer b = ByteBuffer.allocate(start + size * rows.size() + 1).order(ByteOrder.LITTLE_ENDIAN);
        java.time.LocalDate today = java.time.LocalDate.now();
        b.put((byte) 3).put((byte) (today.getYear() - 1900)).put((byte) today.getMonthValue()).put((byte) today.getDayOfMonth()).putInt(rows.size())
                .putShort((short) start).putShort((short) size);
        for (int i = 0; i < columns.size(); i++) {
            b.position(32 + 32 * i);
            b.put(columns.get(i).getBytes(StandardCharsets.US_ASCII));
            b.put(32 + 32 * i + 11, (byte) 'C').put(32 + 32 * i + 16, (byte) widths[i]);
        }
        b.position(start - 1);
        b.put((byte) 0x0D);
        for (byte[][] line : cells) {
            b.put((byte) ' ');
            for (int i = 0; i < line.length; i++) {
                b.put(line[i]);
                for (int k = line[i].length; k < widths[i]; k++) {
                    b.put((byte) ' ');
                }
            }
        }
        b.put((byte) 0x1A);
        return b.array();
    }

    private static byte[] shortened(String s, int max) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        while (b.length > max) {
            s = s.substring(0, s.offsetByCodePoints(s.length(), -1));
            b = s.getBytes(StandardCharsets.UTF_8);
        }
        return b;
    }
}
