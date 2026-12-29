package com.kmlmap.platform.gis;

import com.kmlmap.auth.CurrentUser;
import com.kmlmap.land.LandGeometry;
import com.kmlmap.land.LandMeasurer;
import com.kmlmap.land.LandService;
import com.kmlmap.platform.core.Db;
import com.kmlmap.platform.core.GeoJson;
import com.kmlmap.platform.team.AccessService;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/** Current boundaries of lands the signed-in account may see. */
@Component
public class LandShapes {

    /** Everything needed to name a land. {@code name}: the user's, or the one of the KML file. */
    public record Entry(long id, String fileId, int featureIndex, String fileName, String name, String category, boolean own, double area,
                        double perimeter, int points, double west, double south, double east, double north, int version, String warnings) {
        public String reference() {
            return "LAND-" + String.format("%06d", id);
        }

        public String label() {
            return name == null || name.isBlank() ? reference() : name;
        }
    }

    private static final String ENTRY = """
            SELECT l.id, l.file_id, l.feature_index, f.original_file_name AS file_name,
                COALESCE(JSON_UNQUOTE(NULLIF(JSON_EXTRACT(e.details, '$.name'), CAST('null' AS JSON))), l.name) AS name,
                JSON_UNQUOTE(NULLIF(JSON_EXTRACT(e.details, '$.category'), CAST('null' AS JSON))) AS category,
                f.owner_id = ? AS own, m.net_area_m2 AS area, m.outer_perimeter_m AS perimeter, l.point_count AS points,
                m.west, m.south, m.east, m.north, COALESCE(e.current_version, 1) AS version, l.warnings
            FROM land_records l JOIN kml_files f ON f.id = l.file_id JOIN land_measurements m ON m.land_id = l.id
                LEFT JOIN land_edits e ON e.file_id = l.file_id AND e.feature_index = l.feature_index
            WHERE (l.file_id, l.feature_index) IN (""" + AccessService.VISIBLE + ") ";

    private final Db db;
    private final LandService lands;

    public LandShapes(Db db, LandService lands) {
        this.db = db;
        this.lands = lands;
    }

    public List<Entry> visible() {
        long user = CurrentUser.id();
        return db.list(Entry.class, ENTRY + "ORDER BY l.id LIMIT 5000", user, user, user, user, Db.now());
    }

    public Entry entry(long landId) {
        lands.find(landId);
        long user = CurrentUser.id();
        return db.one(Entry.class, ENTRY + "AND l.id = ?", user, user, user, user, Db.now(), landId).orElseThrow(() -> AccessService.missing(landId));
    }

    /** Visible lands whose extent comes within the envelope (degrees). */
    public List<Entry> within(Envelope box, int limit) {
        long user = CurrentUser.id();
        return db.list(Entry.class, ENTRY + "AND m.west <= ? AND m.east >= ? AND m.south <= ? AND m.north >= ? ORDER BY l.id LIMIT ?", user, user, user,
                user, Db.now(), box.getMaxX(), box.getMinX(), box.getMaxY(), box.getMinY(), limit);
    }

    /** The current boundary in longitude and latitude; checks the right to see the land. */
    public Geometry boundary(long landId) {
        return GeoJson.of(LandGeometry.fromRings(lands.boundary(landId)));
    }

    public static LandMeasurer.Result measure(LandGeometry.Shape shape) {
        return LandMeasurer.measure(LandGeometry.toLandShape(shape, 0, null, null, null, Map.of()));
    }

    /** An envelope in degrees grown by some metres. */
    public static Envelope expand(Envelope e, double metres) {
        double lat = metres / 110_540;
        double lon = metres / (111_320 * Math.max(0.01, Math.cos(Math.toRadians(e.getMaxY()))));
        return new Envelope(e.getMinX() - lon, e.getMaxX() + lon, e.getMinY() - lat, e.getMaxY() + lat);
    }
}
