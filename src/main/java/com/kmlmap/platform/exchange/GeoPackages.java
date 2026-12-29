package com.kmlmap.platform.exchange;

import com.kmlmap.platform.core.GeoJson;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.io.ByteOrderValues;
import org.locationtech.jts.io.ParseException;
import org.locationtech.jts.io.WKBReader;
import org.locationtech.jts.io.WKBWriter;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/** OGC GeoPackage files (SQLite databases with vector layers). */
final class GeoPackages {

    private GeoPackages() {
    }

    // ---- Reading ------------------------------------------------------------------------------------

    static Imported read(Path file, Integer epsg) {
        Imported out = new Imported("GEOPACKAGE");
        Properties options = new Properties();
        options.setProperty("open_mode", "1"); // read only
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath(), options); Statement s = c.createStatement()) {
            s.execute("PRAGMA trusted_schema = OFF");
            s.execute("PRAGMA query_only = ON");
            record Layer(String table, String column, int srs, String organisation, int code) {
            }
            List<Layer> layers = new ArrayList<>();
            try (ResultSet rs = s.executeQuery("SELECT t.table_name, t.data_type, g.column_name, g.srs_id, r.organization, r.organization_coordsys_id FROM gpkg_contents t "
                    + "LEFT JOIN gpkg_geometry_columns g ON g.table_name = t.table_name LEFT JOIN gpkg_spatial_ref_sys r ON r.srs_id = g.srs_id")) {
                while (rs.next()) {
                    if ("features".equals(rs.getString(2)) && rs.getString(3) != null) {
                        layers.add(new Layer(rs.getString(1), rs.getString(3), rs.getInt(4), rs.getString(5), rs.getInt(6)));
                    } else {
                        out.leftOut("Table \"" + rs.getString(1) + "\" (" + rs.getString(2) + ")");
                    }
                }
            }
            List<String> systems = new ArrayList<>();
            for (Layer l : layers) {
                if (epsg == null && (!"EPSG".equalsIgnoreCase(l.organisation()) || l.code() <= 0)) {
                    throw ImportService.refused("CRS_UNKNOWN", "The layer \"" + l.table() + "\" does not name its coordinate system. Enter its EPSG number and try again.");
                }
                Crs crs = Crs.of(epsg != null ? epsg : l.code());
                systems.add(crs.label());
                try (ResultSet rs = s.executeQuery("SELECT * FROM " + quoted(l.table()))) {
                    int columns = rs.getMetaData().getColumnCount();
                    while (rs.next()) {
                        Map<String, String> row = new LinkedHashMap<>();
                        Geometry g = null;
                        for (int i = 1; i <= columns; i++) {
                            String name = rs.getMetaData().getColumnName(i);
                            Object v = rs.getObject(i);
                            if (name.equalsIgnoreCase(l.column())) {
                                g = v instanceof byte[] blob ? geometry(blob, out) : null;
                            } else if (v instanceof byte[]) {
                                out.leftOut("Binary value in the column \"" + name + "\"");
                            } else if (v != null) {
                                row.put(name, v.toString());
                            }
                        }
                        if (layers.size() > 1) {
                            row.put("layer", l.table());
                        }
                        out.add(row, g == null ? null : crs.toWgs84(g));
                    }
                }
            }
            out.coordinateSystem = String.join("; ", systems.stream().distinct().toList());
            return out;
        } catch (SQLException e) {
            throw ImportService.refused("DAMAGED_GEOPACKAGE", "The file is not a readable GeoPackage.");
        }
    }

    private static Geometry geometry(byte[] blob, Imported out) {
        if (blob.length < 8 || blob[0] != 'G' || blob[1] != 'P') {
            return null;
        }
        int flags = blob[3];
        int envelope = switch (flags >> 1 & 7) {
            case 0 -> 0;
            case 1 -> 32;
            case 2, 3 -> 48;
            case 4 -> 64;
            default -> -1;
        };
        if (envelope < 0 || (flags & 0x20) != 0) {
            out.leftOut("Geometry of an extended type");
            return null;
        }
        try {
            Geometry g = new WKBReader(GeoJson.FACTORY).read(java.util.Arrays.copyOfRange(blob, 8 + envelope, blob.length));
            return g;
        } catch (ParseException | RuntimeException e) {
            out.leftOut("Geometry that cannot be read (for example curves)");
            return null;
        }
    }

    private static String quoted(String name) {
        return "\"" + name.replace("\"", "\"\"") + "\"";
    }

    // ---- Writing --------------------------------------------------------------------------------------

    static void write(Path file, String table, List<String> columns, List<Map<String, String>> rows, List<Geometry> shapes) throws IOException {
        boolean z = shapes.stream().anyMatch(g -> Double.isFinite(g.getCoordinate().getZ()));
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath()); Statement s = c.createStatement()) {
            s.execute("PRAGMA application_id = 0x47504B47");
            s.execute("PRAGMA user_version = 10300");
            c.setAutoCommit(false);
            s.execute("CREATE TABLE gpkg_spatial_ref_sys (srs_name TEXT NOT NULL, srs_id INTEGER NOT NULL PRIMARY KEY, organization TEXT NOT NULL, "
                    + "organization_coordsys_id INTEGER NOT NULL, definition TEXT NOT NULL, description TEXT)");
            s.execute("INSERT INTO gpkg_spatial_ref_sys VALUES ('Undefined cartesian SRS', -1, 'NONE', -1, 'undefined', NULL), "
                    + "('Undefined geographic SRS', 0, 'NONE', 0, 'undefined', NULL), ('WGS 84', 4326, 'EPSG', 4326, 'GEOGCS[\"WGS 84\",DATUM[\"WGS_1984\",SPHEROID[\"WGS 84\","
                    + "6378137,298.257223563,AUTHORITY[\"EPSG\",\"7030\"]],AUTHORITY[\"EPSG\",\"6326\"]],PRIMEM[\"Greenwich\",0],UNIT[\"degree\",0.0174532925199433],"
                    + "AUTHORITY[\"EPSG\",\"4326\"]]', 'longitude/latitude')");
            s.execute("CREATE TABLE gpkg_contents (table_name TEXT NOT NULL PRIMARY KEY, data_type TEXT NOT NULL, identifier TEXT UNIQUE, description TEXT DEFAULT '', "
                    + "last_change DATETIME NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')), min_x DOUBLE, min_y DOUBLE, max_x DOUBLE, max_y DOUBLE, srs_id INTEGER, "
                    + "CONSTRAINT fk_gc_r_srs_id FOREIGN KEY (srs_id) REFERENCES gpkg_spatial_ref_sys(srs_id))");
            s.execute("CREATE TABLE gpkg_geometry_columns (table_name TEXT NOT NULL, column_name TEXT NOT NULL, geometry_type_name TEXT NOT NULL, srs_id INTEGER NOT NULL, "
                    + "z TINYINT NOT NULL, m TINYINT NOT NULL, CONSTRAINT pk_geom_cols PRIMARY KEY (table_name, column_name), CONSTRAINT uk_gc_table_name UNIQUE (table_name), "
                    + "CONSTRAINT fk_gc_tn FOREIGN KEY (table_name) REFERENCES gpkg_contents(table_name), CONSTRAINT fk_gc_srs FOREIGN KEY (srs_id) REFERENCES gpkg_spatial_ref_sys (srs_id))");
            StringBuilder create = new StringBuilder("CREATE TABLE ").append(quoted(table)).append(" (fid INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, geom GEOMETRY");
            columns.forEach(name -> create.append(", ").append(quoted(name)).append(" TEXT"));
            s.execute(create + ")");
            Envelope all = new Envelope();
            shapes.forEach(g -> all.expandToInclude(g.getEnvelopeInternal()));
            try (PreparedStatement p = c.prepareStatement("INSERT INTO gpkg_contents (table_name, data_type, identifier, last_change, min_x, min_y, max_x, max_y, srs_id) VALUES (?, 'features', ?, ?, ?, ?, ?, ?, 4326)")) {
                p.setString(1, table);
                p.setString(2, table);
                p.setString(3, Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS).toString());
                p.setDouble(4, all.getMinX());
                p.setDouble(5, all.getMinY());
                p.setDouble(6, all.getMaxX());
                p.setDouble(7, all.getMaxY());
                p.executeUpdate();
            }
            s.execute("INSERT INTO gpkg_geometry_columns VALUES ('" + table.replace("'", "''") + "', 'geom', 'MULTIPOLYGON', 4326, " + (z ? 2 : 0) + ", 0)");
            String marks = ", ?".repeat(columns.size());
            try (PreparedStatement p = c.prepareStatement("INSERT INTO " + quoted(table) + " (geom" + columns.stream().map(n -> ", " + quoted(n)).reduce("", String::concat) + ") VALUES (?" + marks + ")")) {
                for (int i = 0; i < shapes.size(); i++) {
                    p.setBytes(1, blob(shapes.get(i)));
                    for (int k = 0; k < columns.size(); k++) {
                        p.setString(k + 2, rows.get(i).get(columns.get(k)));
                    }
                    p.executeUpdate();
                }
            }
            c.commit();
        } catch (SQLException e) {
            throw new IOException("The GeoPackage could not be written", e);
        }
    }

    private static byte[] blob(Geometry g) {
        Geometry multi = GeoJson.FACTORY.createMultiPolygon(GeoJson.polygons(g).toArray(org.locationtech.jts.geom.Polygon[]::new));
        boolean z = Double.isFinite(g.getCoordinate().getZ());
        byte[] wkb = iso(new WKBWriter(z ? 3 : 2, ByteOrderValues.LITTLE_ENDIAN).write(multi), z);
        Envelope e = g.getEnvelopeInternal();
        return ByteBuffer.allocate(40 + wkb.length).order(ByteOrder.LITTLE_ENDIAN).put((byte) 'G').put((byte) 'P').put((byte) 0).put((byte) 3).putInt(4326)
                .putDouble(e.getMinX()).putDouble(e.getMaxX()).putDouble(e.getMinY()).putDouble(e.getMaxY()).put(wkb).array();
    }

    /** JTS marks heights with a flag bit (EWKB); GeoPackage wants the type number plus 1000 (ISO). */
    private static byte[] iso(byte[] wkb, boolean z) {
        if (!z) {
            return wkb;
        }
        ByteBuffer b = ByteBuffer.wrap(wkb).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(1, 1006);
        int polygons = b.getInt(5);
        int at = 9;
        for (int p = 0; p < polygons; p++) {
            b.putInt(at + 1, 1003);
            int rings = b.getInt(at + 5);
            at += 9;
            for (int r = 0; r < rings; r++) {
                at += 4 + b.getInt(at) * 24;
            }
        }
        return wkb;
    }
}
