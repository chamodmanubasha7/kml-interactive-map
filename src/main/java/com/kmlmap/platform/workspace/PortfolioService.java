package com.kmlmap.platform.workspace;

import com.kmlmap.auth.CurrentUser;
import com.kmlmap.exception.ApiException;
import com.kmlmap.platform.core.Db;
import com.kmlmap.platform.team.Access;
import com.kmlmap.platform.team.AccessService;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Figures, search and history over all lands an account can see. Every number is counted in MySQL when it is asked for. */
@Service
public class PortfolioService {

    private static final Map<String, String> ORDER = Map.of("name", "name IS NULL, name", "area", "area", "area_desc", "area DESC", "modified", "modified_at DESC", "inspected",
            "last_inspected IS NULL, last_inspected DESC", "inspection_due", "last_inspected IS NOT NULL, last_inspected", "uploaded", "uploaded_at DESC", "category", "category IS NULL, category, name");

    /** One row per visible land. Parameters: user, user (bookmark), user, user, user, now. */
    private static final String BASE = """
            SELECT l.id, l.file_id, f.original_file_name AS file_name, f.owner_id = ? AS own, f.uploaded_at,
                COALESCE(JSON_UNQUOTE(NULLIF(JSON_EXTRACT(e.details, '$.name'), CAST('null' AS JSON))), l.name) AS name,
                JSON_UNQUOTE(NULLIF(JSON_EXTRACT(e.details, '$.category'), CAST('null' AS JSON))) AS category,
                JSON_UNQUOTE(NULLIF(JSON_EXTRACT(e.details, '$.status'), CAST('null' AS JSON))) AS status,
                JSON_UNQUOTE(NULLIF(JSON_EXTRACT(e.details, '$.location'), CAST('null' AS JSON))) AS location,
                JSON_UNQUOTE(NULLIF(JSON_EXTRACT(e.details, '$.referenceNumber'), CAST('null' AS JSON))) AS user_reference,
                COALESCE(l.description, '') AS description,
                m.net_area_m2 AS area, m.outer_perimeter_m AS perimeter, m.centroid_latitude AS latitude, m.centroid_longitude AS longitude,
                m.west, m.south, m.east, m.north, COALESCE(e.current_version, 1) AS version, COALESCE(e.geometry_edited, 0) AS geometry_edited,
                COALESCE(e.updated_at, f.uploaded_at) AS modified_at, l.warnings IS NOT NULL AND l.warnings <> '' AS has_warnings,
                (SELECT MAX(i.inspected_at) FROM land_inspections i WHERE i.file_id = l.file_id AND i.feature_index = l.feature_index) AS last_inspected,
                (SELECT COUNT(*) FROM land_inspections i WHERE i.file_id = l.file_id AND i.feature_index = l.feature_index) AS inspections,
                (SELECT COUNT(*) FROM land_documents d WHERE d.file_id = l.file_id AND d.feature_index = l.feature_index) AS documents,
                (SELECT COUNT(*) FROM edit_proposals p WHERE p.file_id = l.file_id AND p.feature_index = l.feature_index AND p.status = 'PENDING') AS pending,
                EXISTS (SELECT 1 FROM land_bookmarks b WHERE b.user_id = ? AND b.file_id = l.file_id AND b.feature_index = l.feature_index) AS bookmarked,
                l.feature_index
            FROM land_records l JOIN kml_files f ON f.id = l.file_id JOIN land_measurements m ON m.land_id = l.id
                LEFT JOIN land_edits e ON e.file_id = l.file_id AND e.feature_index = l.feature_index
            WHERE (l.file_id, l.feature_index) IN (""" + AccessService.VISIBLE + ")";

    private final Db db;
    private final AccessService access;

    public PortfolioService(Db db, AccessService access) {
        this.db = db;
        this.access = access;
    }

    public record Land(long id, String fileId, String fileName, boolean own, Instant uploadedAt, String name, String category, String status, String location, String userReference,
                       double area, double perimeter, double latitude, double longitude, double west, double south, double east, double north, int version, boolean geometryEdited,
                       Instant modifiedAt, boolean hasWarnings, Instant lastInspected, int inspections, int documents, int pending, boolean bookmarked) {
        public String reference() {
            return String.format("LAND-%06d", id);
        }
    }

    public record Group(String name, long lands, double area) {
    }

    public record Page(long total, double area, int page, int size, List<Land> lands, List<Group> categories, List<Group> statuses) {
    }

    /** All optional. {@code bbox}: west,south,east,north. {@code inspected}: never, 30, 90, 365 (days without an inspection). */
    public record Filter(String q, String category, String status, Double minArea, Double maxArea, String owner, String inspected, Boolean edited, Boolean bookmarked, Boolean warnings,
                         Boolean pending, Long project, String fileId, String bbox, Integer modifiedDays, String sort, Integer page, Integer size) {
    }

    private Object[] base() {
        long user = CurrentUser.id();
        return new Object[] {user, user, user, user, user, Db.now()};
    }

    public Page search(Filter f) {
        List<Object> args = new ArrayList<>(List.of(base()));
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        if (f.q() != null && !f.q().isBlank()) {
            String like = "%" + f.q().strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            where.append(" AND (name LIKE ? OR user_reference LIKE ? OR location LIKE ? OR category LIKE ? OR file_name LIKE ? OR description LIKE ? OR CONCAT('LAND-', LPAD(id, 6, '0')) LIKE ?)");
            for (int i = 0; i < 7; i++) {
                args.add(like);
            }
        }
        text(where, args, "category", f.category());
        text(where, args, "status", f.status());
        if (f.minArea() != null) {
            where.append(" AND area >= ?");
            args.add(f.minArea());
        }
        if (f.maxArea() != null) {
            where.append(" AND area <= ?");
            args.add(f.maxArea());
        }
        if ("own".equals(f.owner())) {
            where.append(" AND own = 1");
        } else if ("shared".equals(f.owner())) {
            where.append(" AND own = 0");
        }
        if ("never".equals(f.inspected())) {
            where.append(" AND last_inspected IS NULL");
        } else if (f.inspected() != null && f.inspected().matches("\\d{1,4}")) {
            where.append(" AND (last_inspected IS NULL OR last_inspected < ?)");
            args.add(Instant.now().minus(Duration.ofDays(Long.parseLong(f.inspected()))));
        }
        if (f.modifiedDays() != null) {
            where.append(" AND modified_at >= ?");
            args.add(Instant.now().minus(Duration.ofDays(Math.clamp(f.modifiedDays(), 0, 36500))));
        }
        flag(where, "geometry_edited", f.edited());
        flag(where, "bookmarked", f.bookmarked());
        flag(where, "has_warnings", f.warnings());
        flag(where, "pending", f.pending());
        if (f.project() != null) {
            // Only projects the account belongs to: the visible lands stay the limit in any case.
            where.append(" AND (file_id, feature_index) IN (SELECT pl.file_id, pl.feature_index FROM project_lands pl JOIN project_members pm ON pm.project_id = pl.project_id "
                    + "WHERE pl.project_id = ? AND pm.user_id = ?)");
            args.add(f.project());
            args.add(CurrentUser.id());
        }
        if (f.fileId() != null && !f.fileId().isBlank()) {
            where.append(" AND file_id = ?");
            args.add(f.fileId());
        }
        if (f.bbox() != null && !f.bbox().isBlank()) {
            double[] b;
            try {
                b = java.util.Arrays.stream(f.bbox().split(",")).mapToDouble(Double::parseDouble).toArray();
            } catch (NumberFormatException e) {
                b = new double[0];
            }
            if (b.length != 4) {
                throw ApiException.badRequest("INVALID_PARAMETER", "bbox must be west,south,east,north.");
            }
            where.append(" AND west <= ? AND east >= ? AND south <= ? AND north >= ?");
            args.addAll(List.of(b[2], b[0], b[3], b[1]));
        }
        Object[] values = args.toArray();
        String from = " FROM (" + BASE + ") x" + where;
        Total total = db.one(Total.class, "SELECT COUNT(*) AS lands, COALESCE(SUM(area), 0) AS area" + from, values).orElseThrow();
        int size = Math.clamp(f.size() == null ? 50 : f.size(), 1, 2000);
        int page = Math.max(0, f.page() == null ? 0 : f.page());
        List<Object> paged = new ArrayList<>(args);
        paged.add(size);
        paged.add((long) page * size);
        List<Land> lands = db.list(Land.class, "SELECT *" + from + " ORDER BY " + ORDER.getOrDefault(f.sort() == null ? "modified" : f.sort(), "modified_at DESC") + ", id LIMIT ? OFFSET ?", paged.toArray());
        return new Page(total.lands(), total.area(), page, size, lands, groups("category", "", base()), groups("status", "", base()));
    }

    private record Total(long lands, double area) {
    }

    private static void text(StringBuilder where, List<Object> args, String column, String value) {
        if ("-".equals(value)) {
            where.append(" AND ").append(column).append(" IS NULL");
        } else if (value != null && !value.isBlank()) {
            where.append(" AND ").append(column).append(" = ?");
            args.add(value);
        }
    }

    private static void flag(StringBuilder where, String column, Boolean value) {
        if (value != null) {
            where.append(" AND ").append(column).append(value ? " > 0" : " = 0");
        }
    }

    private List<Group> groups(String column, String where, Object... args) {
        return db.list(Group.class, "SELECT " + column + " AS name, COUNT(*) AS lands, SUM(area) AS area FROM (" + BASE + ") x " + where + " GROUP BY " + column + " ORDER BY lands DESC, name LIMIT 60", args);
    }

    // ---- Overview ------------------------------------------------------------------------------------

    public record Totals(long lands, long own, long shared, double area, double perimeter, long edited, long warnings, long bookmarked, long inspected, long documents, long inspections) {
    }

    public record Files(long files, long features, long bytes, long imported) {
    }

    public record Month(String month, long uploads, long edits, long inspections) {
    }

    public record Activity(String kind, String summary, String userName, Instant createdAt, Long landId) {
    }

    public record Overview(Totals totals, Files files, long projects, long pendingApprovals, List<Group> categories, List<Group> statuses, List<Group> sizes, List<Month> months,
                           List<Land> recentlyModified, List<Land> recentlyInspected, List<Activity> activity) {
    }

    private record Count(String month, long n) {
    }

    public Overview overview() {
        long user = CurrentUser.id();
        Totals totals = db.one(Totals.class, "SELECT COUNT(*) AS lands, COALESCE(SUM(own), 0) AS own, COALESCE(SUM(NOT own), 0) AS shared, COALESCE(SUM(area), 0) AS area, COALESCE(SUM(perimeter), 0) AS perimeter, "
                + "COALESCE(SUM(geometry_edited), 0) AS edited, COALESCE(SUM(has_warnings), 0) AS warnings, COALESCE(SUM(bookmarked), 0) AS bookmarked, COALESCE(SUM(last_inspected IS NOT NULL), 0) AS inspected, "
                + "COALESCE(SUM(documents), 0) AS documents, COALESCE(SUM(inspections), 0) AS inspections FROM (" + BASE + ") x", base()).orElseThrow();
        Files files = db.one(Files.class, "SELECT COUNT(*) AS files, COALESCE(SUM(f.feature_count), 0) AS features, COALESCE(SUM(f.size_bytes), 0) AS bytes, "
                + "(SELECT COUNT(*) FROM import_sources s JOIN kml_files k ON k.id = s.file_id WHERE k.owner_id = ?) AS imported FROM kml_files f WHERE f.owner_id = ?", user, user).orElseThrow();
        long pending = db.count("SELECT COUNT(DISTINCT p.id) FROM edit_proposals p JOIN kml_files f ON f.id = p.file_id LEFT JOIN project_lands pl ON pl.file_id = p.file_id AND pl.feature_index = p.feature_index "
                + "LEFT JOIN project_members m ON m.project_id = pl.project_id AND m.role = 'ADMIN' AND m.user_id = ? WHERE p.status = 'PENDING' AND (f.owner_id = ? OR m.user_id IS NOT NULL)", user, user);
        List<Group> sizes = db.list(Group.class, "SELECT CASE WHEN area < 1000 THEN '1' WHEN area < 4046.8564224 THEN '2' WHEN area < 10000 THEN '3' WHEN area < 100000 THEN '4' WHEN area < 1000000 THEN '5' ELSE '6' END AS name, "
                + "COUNT(*) AS lands, SUM(area) AS area FROM (" + BASE + ") x GROUP BY 1 ORDER BY 1", base());
        String latest = "SELECT * FROM (" + BASE + ") x ";
        List<Activity> activity = db.list(Activity.class, "SELECT a.kind, a.summary, a.user_name, a.created_at, l.id AS land_id FROM activity_log a LEFT JOIN land_records l ON l.file_id = a.file_id "
                + "AND l.feature_index = a.feature_index WHERE a.owner_id = ? OR a.user_id = ? OR a.project_id IN (SELECT project_id FROM project_members WHERE user_id = ?) "
                + "ORDER BY a.created_at DESC, a.id DESC LIMIT 12", user, user, user);
        return new Overview(totals, files, db.count("SELECT COUNT(*) FROM project_members WHERE user_id = ?", user), pending, groups("category", "", base()), groups("status", "", base()), sizes,
                months(user), db.list(Land.class, latest + "ORDER BY modified_at DESC, id DESC LIMIT 6", base()),
                db.list(Land.class, latest + "WHERE last_inspected IS NOT NULL ORDER BY last_inspected DESC LIMIT 6", base()), activity);
    }

    /** The last twelve months, months without anything included. */
    private List<Month> months(long user) {
        String month = "SELECT DATE_FORMAT(t, '%Y-%m') AS month, COUNT(*) AS n FROM (";
        Map<String, Long> uploads = counts(month + "SELECT uploaded_at t FROM kml_files WHERE owner_id = ?) x GROUP BY 1", user);
        Map<String, Long> edits = counts(month + "SELECT v.created_at t FROM land_versions v WHERE v.version_no > 1 AND (v.file_id, v.feature_index) IN (" + AccessService.VISIBLE + ")) x GROUP BY 1", user, user, user, Db.now());
        Map<String, Long> inspections = counts(month + "SELECT i.inspected_at t FROM land_inspections i WHERE (i.file_id, i.feature_index) IN (" + AccessService.VISIBLE + ")) x GROUP BY 1", user, user, user, Db.now());
        List<Month> out = new ArrayList<>();
        java.time.YearMonth now = java.time.YearMonth.now(java.time.ZoneOffset.UTC);
        for (int i = 11; i >= 0; i--) {
            String key = now.minusMonths(i).toString();
            out.add(new Month(key, uploads.getOrDefault(key, 0L), edits.getOrDefault(key, 0L), inspections.getOrDefault(key, 0L)));
        }
        return out;
    }

    private Map<String, Long> counts(String sql, Object... args) {
        Map<String, Long> out = new java.util.HashMap<>();
        db.list(Count.class, sql, args).forEach(c -> out.put(c.month(), c.n()));
        return out;
    }

    // ---- History of one land ---------------------------------------------------------------------------

    /** {@code type}: UPLOAD, VERSION, INSPECTION, DOCUMENT, OVERLAY, COMMENT or PROPOSAL; {@code number}: version number or id. */
    public record Event(String type, Instant at, String title, String detail, String userName, Long number, Double area, Double perimeter) {
    }

    public List<Event> timeline(long landId) {
        AccessService.Land l = access.require(landId, Access.VIEW);
        String f = l.fileId();
        int i = l.featureIndex();
        return db.list(Event.class, """
                SELECT 'UPLOAD' AS type, f.uploaded_at AS at, 'KML file uploaded' AS title, f.original_file_name AS detail, NULL AS user_name, NULL AS number, NULL AS area, NULL AS perimeter
                    FROM kml_files f WHERE f.id = ?
                UNION ALL SELECT 'VERSION', created_at, CONCAT('Version ', version_no, CASE change_type WHEN 'RESTORE' THEN CONCAT(': restored from version ', restored_from) WHEN 'DETAILS' THEN ': details changed'
                    ELSE ': boundary changed' END), change_description, modified_by_name, version_no, net_area_m2, perimeter_m FROM land_versions WHERE file_id = ? AND feature_index = ? AND version_no > 1
                UNION ALL SELECT 'INSPECTION', inspected_at, title, notes, created_by_name, id, NULL, NULL FROM land_inspections WHERE file_id = ? AND feature_index = ?
                UNION ALL SELECT 'DOCUMENT', created_at, CASE kind WHEN 'SURVEY_PLAN' THEN 'Survey plan added' WHEN 'HISTORICAL_MAP' THEN 'Historical map added' WHEN 'PHOTO' THEN 'Photograph added' ELSE 'Document added' END,
                    original_name, uploaded_by_name, id, NULL, NULL FROM land_documents WHERE file_id = ? AND feature_index = ? AND inspection_id IS NULL
                UNION ALL SELECT 'OVERLAY', o.updated_at, 'Plan placed on the map (estimated alignment)', o.title, o.created_by_name, o.id, NULL, NULL FROM survey_overlays o JOIN land_documents d ON d.id = o.document_id
                    WHERE d.file_id = ? AND d.feature_index = ?
                UNION ALL SELECT 'COMMENT', created_at, 'Comment', body, user_name, id, NULL, NULL FROM land_comments WHERE file_id = ? AND feature_index = ?
                UNION ALL SELECT 'PROPOSAL', created_at, CONCAT('Boundary change proposed (', LOWER(status), ')'), message, proposed_by_name, id, net_area_m2, NULL FROM edit_proposals WHERE file_id = ? AND feature_index = ?
                ORDER BY at DESC, type LIMIT 500""", f, f, i, f, i, f, i, f, i, f, i, f, i);
    }
}
