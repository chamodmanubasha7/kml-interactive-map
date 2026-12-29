package com.kmlmap.land;

import com.kmlmap.auth.CurrentUser;
import com.kmlmap.dto.ActivityResponse;
import com.kmlmap.dto.LandDetails;
import com.kmlmap.dto.LandOutlineResponse;
import com.kmlmap.dto.LandSummaryResponse;
import com.kmlmap.entity.LandVersion;
import jakarta.persistence.EntityManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** Read-only views over all land records of the signed-in account: their shapes and what happened recently. */
@Service
@Transactional(readOnly = true)
public class LandOverviewService {

    /** About this many points per ring are enough for a preview; longer rings are thinned out in the query. */
    static final int PREVIEW_POINTS = 200;
    static final int MAX_ACTIVITY = 50;

    private final LandService lands;
    private final JdbcTemplate jdbc;
    private final EntityManager entities;
    private final JsonMapper json;

    public LandOverviewService(LandService lands, JdbcTemplate jdbc, EntityManager entities, JsonMapper json) {
        this.lands = lands;
        this.jdbc = jdbc;
        this.entities = entities;
        this.json = json;
    }

    /** The current boundary of every land record, in the order of the land list. */
    public List<LandOutlineResponse> outlines() {
        Map<Long, Map<Integer, List<List<double[]>>>> shapes = new HashMap<>();
        Map<Long, Boolean> simplified = new HashMap<>();
        Map<String, List<double[]>> rings = new HashMap<>();
        RowCallbackHandler collect = rs -> {
            long id = rs.getLong(1);
            int section = rs.getInt(2);
            List<double[]> ring = rings.computeIfAbsent(id + "/" + section + "/" + rs.getInt(3), key -> {
                List<double[]> created = new ArrayList<>();
                shapes.computeIfAbsent(id, k -> new java.util.TreeMap<>())
                        .computeIfAbsent(section, k -> new ArrayList<>()).add(created);
                return created;
            });
            ring.add(new double[] {rs.getDouble(4), rs.getDouble(5)});
            simplified.merge(id, rs.getInt(6) > PREVIEW_POINTS, Boolean::logicalOr);
        };
        jdbc.query("SELECT p.land_id, p.section_no, p.ring_no, p.longitude, p.latitude, r.point_count "
                + "FROM land_boundary_points p "
                + "JOIN land_features r ON r.land_id = p.land_id AND r.section_no = p.section_no AND r.ring_no = p.ring_no "
                + "JOIN land_records l ON l.id = p.land_id JOIN kml_files f ON f.id = l.file_id "
                + "WHERE f.owner_id = ? AND MOD(p.point_no - 1, CEIL(r.point_count / " + PREVIEW_POINTS + ")) = 0 "
                + "ORDER BY p.land_id, p.section_no, p.ring_no, p.point_no", collect, CurrentUser.id());
        rings.values().forEach(ring -> ring.add(ring.get(0))); // GeoJSON rings are closed
        List<LandOutlineResponse> result = new ArrayList<>();
        for (LandSummaryResponse land : lands.list(null)) {
            Map<Integer, List<List<double[]>>> sections = shapes.get(land.id());
            result.add(new LandOutlineResponse(land.id(), land.reference(), land.fileId(), land.name(), land.netArea(),
                    simplified.getOrDefault(land.id(), false), sections == null ? null : List.copyOf(sections.values())));
        }
        return result;
    }

    /** Uploads and saved land changes, newest first. Only what is stored: exports, for example, are not recorded. */
    public List<ActivityResponse> activity(int limit) {
        int count = Math.max(1, Math.min(MAX_ACTIVITY, limit));
        long owner = CurrentUser.id();
        Stream<ActivityResponse> uploads = entities.createQuery("select f.uploadedAt, f.id, f.originalFileName from KmlFile f "
                        + "where f.ownerId = :owner order by f.uploadedAt desc", Object[].class)
                .setParameter("owner", owner).setMaxResults(count).getResultList().stream()
                .map(r -> new ActivityResponse("UPLOAD", (Instant) r[0], (String) r[1], (String) r[2], null, null, null,
                        null, null, null));
        Stream<ActivityResponse> changes = entities.createQuery("select v.changeType, v.createdAt, v.file.id, "
                        + "v.file.originalFileName, l.id, v.details, v.versionNo, v.restoredFrom, v.changeDescription, v.netArea "
                        + "from LandVersion v left join LandRecord l on l.file = v.file and l.featureIndex = v.featureIndex "
                        + "where v.file.ownerId = :owner and v.changeType <> :original order by v.createdAt desc", Object[].class)
                .setParameter("owner", owner).setParameter("original", LandVersion.ChangeType.ORIGINAL.name())
                .setMaxResults(count).getResultList().stream()
                .map(r -> new ActivityResponse((String) r[0], (Instant) r[1], (String) r[2], (String) r[3], (Long) r[4],
                        json.readValue((String) r[5], LandDetails.class).name(), (Integer) r[6], (Integer) r[7],
                        (String) r[8], (Double) r[9]));
        return Stream.concat(uploads, changes).sorted(Comparator.comparing(ActivityResponse::at).reversed())
                .limit(count).toList();
    }
}
