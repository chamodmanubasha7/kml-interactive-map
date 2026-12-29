package com.kmlmap.platform.exchange;

import com.kmlmap.auth.CurrentUser;
import com.kmlmap.dto.LandDetails;
import com.kmlmap.dto.LandResponse;
import com.kmlmap.exception.ApiException;
import com.kmlmap.land.LandService;
import com.kmlmap.platform.core.Db;
import com.kmlmap.platform.core.GeoJson;
import com.kmlmap.platform.core.Text;
import com.kmlmap.platform.gis.LandShapes;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.io.WKTWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Several lands in one file of another format, with their current boundaries. */
@Service
public class ExportService {

    public enum Format {
        KML("kml", "application/vnd.google-earth.kml+xml"), KMZ("kmz", "application/vnd.google-earth.kmz"), GEOJSON("geojson", "application/geo+json"),
        GPX("gpx", "application/gpx+xml"), CSV("csv", "text/csv;charset=UTF-8"), CSV_POINTS("csv", "text/csv;charset=UTF-8"), SHAPEFILE("zip", "application/zip"),
        GEOPACKAGE("gpkg", "application/geopackage+sqlite3");

        final String extension;
        final String mediaType;

        Format(String extension, String mediaType) {
            this.extension = extension;
            this.mediaType = mediaType;
        }
    }

    private static final Logger log = LoggerFactory.getLogger(ExportService.class);
    private static final int MAX_LANDS = 2000;
    private static final String NOTICE = "Exported from KML Interactive Map. Areas and lengths are calculated on the WGS 84 ellipsoid; boundaries are not an official survey "
            + "or a registered legal boundary. Recorded ownership is not part of exports.";
    /** At most 10 characters each, the limit of shapefiles. */
    private static final List<String> COLUMNS = List.of("reference", "name", "user_ref", "category", "location", "status", "plan_ref", "plan_date", "area_m2", "area_ha",
            "area_acre", "area_perch", "perim_m", "centre_lat", "centre_lon", "version", "boundary", "source");

    private final LandService lands;
    private final LandShapes shapes;
    private final Db db;

    public ExportService(LandService lands, LandShapes shapes, Db db) {
        this.lands = lands;
        this.shapes = shapes;
        this.db = db;
    }

    public record Request(List<Long> landIds, String format, String name) {
    }

    public record Export(byte[] content, String fileName, String mediaType) {
    }

    public record Entry(long id, String format, int landCount, String fileName, Instant createdAt) {
    }

    public List<Entry> history() {
        return db.list(Entry.class, "SELECT id, format, land_count, file_name, created_at FROM export_records WHERE user_id = ? ORDER BY created_at DESC LIMIT 100", CurrentUser.id());
    }

    public Export run(Request r) {
        Format format = Text.choice(Format.class, r.format(), "format");
        List<Long> ids = r.landIds() == null ? List.of() : r.landIds().stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty() || ids.size() > MAX_LANDS) {
            throw ApiException.badRequest("NO_LANDS", ids.isEmpty() ? "Choose at least one land to export." : "At most " + MAX_LANDS + " lands can be exported at once.");
        }
        List<Map<String, String>> rows = new ArrayList<>();
        List<Geometry> geometries = new ArrayList<>();
        for (Long id : ids) {
            LandResponse land = lands.get(id); // checks the right to see it
            rows.add(row(land));
            geometries.add(shapes.boundary(id));
        }
        String name = Text.optional(r.name(), "name", 120);
        String base = (name == null ? ids.size() == 1 ? rows.get(0).get("reference") : "lands" : name).replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ").strip();
        String fileName = (base.isEmpty() ? "lands" : base) + (format == Format.CSV_POINTS ? "-points." : ".") + format.extension;
        try {
            byte[] content = switch (format) {
                case KML -> kml(base, rows, geometries);
                case KMZ -> zip(Map.of("doc.kml", kml(base, rows, geometries)));
                case GEOJSON -> geoJson(base, rows, geometries);
                case GPX -> gpx(rows, geometries);
                case CSV -> table(rows, geometries);
                case CSV_POINTS -> points(rows, geometries);
                case SHAPEFILE -> shapefile(rows, geometries);
                case GEOPACKAGE -> geoPackage(rows, geometries);
            };
            db.run("INSERT INTO export_records (user_id, format, land_count, file_name, created_at) VALUES (?, ?, ?, ?, ?)", CurrentUser.id(), format, ids.size(), fileName, Db.now());
            return new Export(content, fileName, format.mediaType);
        } catch (IOException e) {
            log.error("An export as {} failed.", format, e);
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "EXPORT_FAILED", "The file could not be created. The details are in the server log.");
        }
    }

    private static Map<String, String> row(LandResponse land) {
        LandDetails d = land.edit().details();
        LandResponse.Measurements m = land.measurements();
        Map<String, String> r = new LinkedHashMap<>();
        r.put("reference", land.reference());
        r.put("name", d.name() == null ? land.kml().name() : d.name());
        r.put("user_ref", d.referenceNumber());
        r.put("category", d.category());
        r.put("location", d.location());
        r.put("status", d.status());
        r.put("plan_ref", d.surveyPlanReference());
        r.put("plan_date", d.surveyDate());
        r.put("area_m2", number(m.netArea().squareMetres(), 3));
        r.put("area_ha", number(m.netArea().hectares(), 6));
        r.put("area_acre", number(m.netArea().acres(), 6));
        r.put("area_perch", number(m.netArea().perches(), 4));
        r.put("perim_m", number(m.outerPerimeter(), 3));
        r.put("centre_lat", number(m.centroidLatitude(), 8));
        r.put("centre_lon", number(m.centroidLongitude(), 8));
        r.put("version", String.valueOf(land.edit().version()));
        r.put("boundary", land.edit().geometryEdited() ? "edited" : "as in the KML file");
        r.put("source", land.kml().fileName());
        return r;
    }

    private static String number(double v, int digits) {
        return String.format(java.util.Locale.ROOT, "%." + digits + "f", v);
    }

    private static byte[] kml(String name, List<Map<String, String>> rows, List<Geometry> geometries) {
        List<Imported.Feature> features = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            Map<String, String> r = rows.get(i);
            features.add(new Imported.Feature(r.get("name") == null ? r.get("reference") : r.get("name"), null, r, geometries.get(i)));
        }
        return KmlBuilder.write(name, NOTICE, features);
    }

    private byte[] geoJson(String name, List<Map<String, String>> rows, List<Geometry> geometries) {
        List<Object> features = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> properties = new LinkedHashMap<>();
            rows.get(i).forEach((k, v) -> properties.put(k, v != null && (k.startsWith("area_") || k.equals("perim_m") || k.startsWith("centre_")) ? (Object) Double.valueOf(v) : v));
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("type", "Feature");
            f.put("geometry", com.kmlmap.land.LandGeometry.toGeoJson(GeoJson.toShape(geometries.get(i))));
            f.put("properties", properties);
            features.add(f);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("type", "FeatureCollection");
        out.put("name", name);
        out.put("notice", NOTICE);
        out.put("features", features);
        return db.json().writeValueAsBytes(out);
    }

    /** GPX has no areas: every boundary becomes a closed track. */
    private static byte[] gpx(List<Map<String, String>> rows, List<Geometry> geometries) {
        StringBuilder s = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"KML Interactive Map\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n"
                + "<metadata><desc>" + xml(NOTICE) + "</desc><time>" + Instant.now().truncatedTo(ChronoUnit.SECONDS) + "</time></metadata>\n");
        for (int i = 0; i < rows.size(); i++) {
            Map<String, String> r = rows.get(i);
            s.append("<trk><name>").append(xml(r.get("name") == null ? r.get("reference") : r.get("name"))).append("</name><desc>").append(r.get("reference")).append(", ")
                    .append(r.get("area_ha")).append(" ha</desc>\n");
            for (Polygon p : GeoJson.polygons(geometries.get(i))) {
                segment(s, p.getExteriorRing());
                for (int h = 0; h < p.getNumInteriorRing(); h++) {
                    segment(s, p.getInteriorRingN(h));
                }
            }
            s.append("</trk>\n");
        }
        return s.append("</gpx>\n").toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void segment(StringBuilder s, LineString ring) {
        s.append("<trkseg>");
        for (Coordinate c : ring.getCoordinates()) {
            s.append("<trkpt lat=\"").append(KmlBuilder.number(c.y)).append("\" lon=\"").append(KmlBuilder.number(c.x)).append("\">");
            if (Double.isFinite(c.getZ())) {
                s.append("<ele>").append(KmlBuilder.number(c.getZ())).append("</ele>");
            }
            s.append("</trkpt>");
        }
        s.append("</trkseg>\n");
    }

    private static String xml(String s) {
        return KmlBuilder.clean(s).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static byte[] table(List<Map<String, String>> rows, List<Geometry> geometries) {
        StringBuilder s = new StringBuilder("\uFEFF").append(String.join(",", COLUMNS)).append(",wkt\r\n");
        for (int i = 0; i < rows.size(); i++) {
            Map<String, String> r = rows.get(i);
            for (String c : COLUMNS) {
                s.append(cell(r.get(c), c.startsWith("area_") || c.equals("perim_m") || c.startsWith("centre_"))).append(',');
            }
            s.append(cell(new WKTWriter(2).write(geometries.get(i)), true)).append("\r\n");
        }
        return s.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] points(List<Map<String, String>> rows, List<Geometry> geometries) {
        StringBuilder s = new StringBuilder("\uFEFFreference,name,section,ring,point,latitude,longitude,altitude\r\n");
        for (int i = 0; i < rows.size(); i++) {
            int section = 0;
            for (Polygon p : GeoJson.polygons(geometries.get(i))) {
                section++;
                for (int ring = 0; ring <= p.getNumInteriorRing(); ring++) {
                    Coordinate[] c = (ring == 0 ? p.getExteriorRing() : p.getInteriorRingN(ring - 1)).getCoordinates();
                    for (int k = 0; k < c.length - 1; k++) {
                        s.append(rows.get(i).get("reference")).append(',').append(cell(rows.get(i).get("name"), false)).append(',').append(section).append(',').append(ring).append(',')
                                .append(k + 1).append(',').append(KmlBuilder.number(c[k].y)).append(',').append(KmlBuilder.number(c[k].x)).append(',')
                                .append(Double.isFinite(c[k].getZ()) ? KmlBuilder.number(c[k].getZ()) : "").append("\r\n");
                    }
                }
            }
        }
        return s.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** Text that a spreadsheet would run as a formula gets an apostrophe in front. */
    private static String cell(String v, boolean trusted) {
        if (v == null) {
            return "";
        }
        String s = !trusted && !v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0 ? "'" + v : v;
        return s.matches("(?s).*[\",\\r\\n].*") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }

    private static byte[] shapefile(List<Map<String, String>> rows, List<Geometry> geometries) throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>(Shapefiles.write("lands", COLUMNS, rows, geometries));
        boolean altitude = geometries.stream().anyMatch(g -> Double.isFinite(g.getCoordinate().getZ()));
        files.put("README.txt", (NOTICE + "\r\n\r\nLeft out or changed because of the format:\r\n- texts are cut after 254 bytes\r\n"
                + (altitude ? "- altitudes of the boundary points are left out (use KML, GeoJSON or GeoPackage to keep them)\r\n" : "")
                + "- numbers are stored as text\r\n").getBytes(StandardCharsets.UTF_8));
        return zip(files);
    }

    private static byte[] geoPackage(List<Map<String, String>> rows, List<Geometry> geometries) throws IOException {
        Path temp = Files.createTempFile("export-", ".gpkg");
        try {
            Files.delete(temp); // SQLite makes the file itself
            GeoPackages.write(temp, "lands", COLUMNS, rows, geometries);
            return Files.readAllBytes(temp);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static byte[] zip(Map<String, byte[]> files) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Map.Entry<String, byte[]> f : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(f.getKey()));
                zip.write(f.getValue());
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }
}
