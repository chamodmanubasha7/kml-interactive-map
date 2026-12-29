package com.kmlmap.platform.gis;

import com.kmlmap.platform.core.Db;
import com.kmlmap.platform.team.AccessService;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.Map;

/** Results from outside services, kept in MySQL so the same question is not asked again. */
@Component
public class ExternalStore {

    /** {@code outdated}: the boundary was changed after the result was calculated. */
    public record Stored(boolean loaded, boolean outdated, Instant retrievedAt, JsonNode result) {
        static final Stored NONE = new Stored(false, false, null, null);
    }

    private record Row(int versionNo, JsonNode result, Instant retrievedAt) {
    }

    private final Db db;

    public ExternalStore(Db db) {
        this.db = db;
    }

    public Stored read(AccessService.Land land, String kind) {
        return db.one(Row.class, "SELECT version_no, result, retrieved_at FROM land_external_data WHERE file_id = ? AND feature_index = ? AND kind = ?",
                land.fileId(), land.featureIndex(), kind)
                .map(r -> new Stored(true, r.versionNo() != version(land), r.retrievedAt(), r.result())).orElse(Stored.NONE);
    }

    public void write(AccessService.Land land, String kind, Object result) {
        db.run("INSERT INTO land_external_data (file_id, feature_index, kind, version_no, result, retrieved_at) VALUES (?, ?, ?, ?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE version_no = VALUES(version_no), result = VALUES(result), retrieved_at = VALUES(retrieved_at)", land.fileId(),
                land.featureIndex(), kind, version(land), result instanceof Map<?, ?> m ? m : db.json().valueToTree(result), Db.now());
    }

    private int version(AccessService.Land land) {
        return db.one(Integer.class, "SELECT current_version FROM land_edits WHERE file_id = ? AND feature_index = ?", land.fileId(), land.featureIndex()).orElse(1);
    }
}
