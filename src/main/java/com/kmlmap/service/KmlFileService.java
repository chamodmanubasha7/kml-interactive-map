package com.kmlmap.service;

import com.kmlmap.dto.Bounds;
import com.kmlmap.dto.FeaturePageResponse;
import com.kmlmap.dto.FeatureResponse;
import com.kmlmap.dto.KmlFileResponse;
import com.kmlmap.dto.SearchResultResponse;
import com.kmlmap.dto.StatsResponse;
import com.kmlmap.entity.KmlFeature;
import com.kmlmap.entity.KmlFile;
import com.kmlmap.exception.ApiException;
import com.kmlmap.repository.KmlFeatureRepository;
import com.kmlmap.repository.KmlFileRepository;
import com.kmlmap.repository.LandVersionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The uploaded files: their database records (MySQL) together with the stored
 * files (upload folder). The two are kept in step:
 * <ul>
 *   <li>upload: the file is stored first, then its record is saved; if saving
 *       fails, the stored file is deleted again ({@link KmlUploadService});</li>
 *   <li>delete: the record (with its placemarks) is deleted first, then the file.
 *       A file that cannot be deleted is reported in the log and by the check at
 *       startup ({@link StorageConsistencyCheck}); it is never shown again.</li>
 * </ul>
 */
@Service
public class KmlFileService implements KmlFileRecords {

    private static final Logger log = LoggerFactory.getLogger(KmlFileService.class);
    private static final String INSERT_FEATURE = """
            INSERT INTO kml_features (file_id, feature_index, name, description, geometry_type, part_count,
                coordinate_count, latitude, longitude, west, south, east, north)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""";
    private static final int BATCH_SIZE = 1000;

    private final KmlFileRepository files;
    private final KmlFeatureRepository features;
    private final KmlStorageService storage;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final LandVersionRepository versions;

    public KmlFileService(KmlFileRepository files, KmlFeatureRepository features, KmlStorageService storage,
                          JdbcTemplate jdbc, TransactionTemplate transaction, LandVersionRepository versions) {
        this.versions = versions;
        this.files = files;
        this.features = features;
        this.storage = storage;
        this.jdbc = jdbc;
        this.transaction = transaction;
    }

    @Override
    public Optional<KmlFileResponse> findBySha256(long ownerId, String sha256) {
        return files.findByOwnerIdAndSha256(ownerId, sha256).map(this::toResponse);
    }

    @Override
    public KmlFileResponse create(long ownerId, String id, String originalFileName, long sizeBytes, String sha256,
                                  KmlSummary summary) {
        // MySQL stores microseconds; truncating here makes the answer equal to what a later read returns.
        KmlFile file = new KmlFile(id, ownerId, originalFileName, summary.documentName(), sizeBytes, sha256,
                Instant.now().truncatedTo(ChronoUnit.MICROS));
        file.setCounts(summary.featureCount(), summary.pointCount(), summary.lineCount(), summary.polygonCount(),
                summary.mixedCount(), summary.noLocationCount());
        file.setBounds(summary.bounds());
        file.setWarnings(summary.warnings());
        transaction.executeWithoutResult(status -> {
            files.saveAndFlush(file);
            // Thousands of placemarks: written in batches with plain SQL, much faster than one entity at a time.
            jdbc.batchUpdate(INSERT_FEATURE, summary.features(), BATCH_SIZE, (ps, f) -> bindFeature(ps, id, f));
        });
        return KmlFileResponse.from(file, true, 0);
    }

    private static void bindFeature(PreparedStatement ps, String fileId, KmlFeatureSummary f) throws SQLException {
        Bounds b = f.bounds();
        ps.setString(1, fileId);
        ps.setInt(2, f.index());
        ps.setString(3, f.name());
        ps.setString(4, f.description());
        ps.setString(5, f.geometryType().name());
        ps.setInt(6, f.partCount());
        ps.setInt(7, f.coordinateCount());
        setDouble(ps, 8, f.latitude());
        setDouble(ps, 9, f.longitude());
        setDouble(ps, 10, b == null ? null : b.west());
        setDouble(ps, 11, b == null ? null : b.south());
        setDouble(ps, 12, b == null ? null : b.east());
        setDouble(ps, 13, b == null ? null : b.north());
    }

    private static void setDouble(PreparedStatement ps, int index, Double value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.DOUBLE);
        } else {
            ps.setDouble(index, value);
        }
    }

    /** The account's files, oldest first. */
    public List<KmlFileResponse> list(long ownerId) {
        Map<String, Long> revisions = new HashMap<>();
        for (Object[] row : versions.revisions(ownerId)) {
            revisions.put((String) row[0], ((Number) row[1]).longValue());
        }
        return files.findByOwnerIdOrderByUploadedAtAscIdAsc(ownerId).stream()
                .map(f -> KmlFileResponse.from(f, storage.exists(f.getId() + ".kml"), revisions.getOrDefault(f.getId(), 0L)))
                .toList();
    }

    public KmlFileResponse get(long ownerId, String id) {
        return toResponse(find(ownerId, id));
    }

    /** The stored KML file of a record, with the name to show for it. */
    public StoredContent content(long ownerId, String id) {
        KmlFile file = find(ownerId, id);
        String storedName = id + ".kml";
        if (!storage.exists(storedName)) {
            log.error("The stored file {} of \"{}\" is missing from the upload folder.", storedName,
                    file.getOriginalFileName());
            throw new ApiException(HttpStatus.NOT_FOUND, "CONTENT_MISSING", "The file \""
                    + file.getOriginalFileName() + "\" is listed, but its stored copy is missing on the server. "
                    + "Delete it from the list and upload it again.");
        }
        return new StoredContent(storage.resolve(storedName), file.getOriginalFileName(), file.getSha256());
    }

    public record StoredContent(Path path, String fileName, String sha256) {
    }

    public KmlFileResponse setVisible(long ownerId, String id, boolean visible) {
        KmlFile file = transaction.execute(status -> {
            KmlFile found = find(ownerId, id);
            found.setVisible(visible);
            return files.save(found);
        });
        return toResponse(file);
    }

    /** Deletes the record, its placemarks (ON DELETE CASCADE) and then the stored file. */
    public void delete(long ownerId, String id) {
        KmlFile file = find(ownerId, id);
        transaction.executeWithoutResult(status -> files.deleteById(id));
        try {
            if (!storage.delete(id + ".kml")) {
                log.warn("Deleted the record of \"{}\" ({}); its stored file was already missing.",
                        file.getOriginalFileName(), id);
                return;
            }
        } catch (IOException e) {
            log.error("Deleted the record of \"{}\" ({}), but its stored file could not be deleted; it is no longer "
                    + "shown and is reported at the next start.", file.getOriginalFileName(), id, e);
            return;
        }
        log.info("Deleted \"{}\" ({}, {} placemarks).", file.getOriginalFileName(), id, file.getFeatureCount());
    }

    public FeaturePageResponse features(long ownerId, String id, int page, int size) {
        find(ownerId, id);
        Page<KmlFeature> result = features.findByFileIdOrderByFeatureIndexAsc(id, PageRequest.of(page, size));
        return new FeaturePageResponse(result.map(FeatureResponse::from).getContent(), page, size,
                result.getTotalElements(), result.getTotalPages());
    }

    public List<SearchResultResponse> search(long ownerId, String text, int limit) {
        String escaped = text.replace("!", "!!").replace("%", "!%").replace("_", "!_");
        return features.search(ownerId, "%" + escaped + "%", escaped + "%", PageRequest.of(0, limit)).stream()
                .map(SearchResultResponse::from).toList();
    }

    public StatsResponse statistics(long ownerId) {
        return files.statistics(ownerId);
    }

    /**
     * A file of the account. A file of another account answers 404, exactly like a file that does not exist,
     * so nobody can learn which ids exist.
     */
    private KmlFile find(long ownerId, String id) {
        if (id == null || !KmlStorageService.isStoredName(id + ".kml")) {
            throw ApiException.notFound("There is no KML file with the id \"" + shorten(id) + "\".");
        }
        return files.findByIdAndOwnerId(id, ownerId)
                .orElseThrow(() -> ApiException.notFound("There is no KML file with the id \"" + id + "\". "
                        + "It may have been deleted."));
    }

    private static String shorten(String text) {
        return text == null ? "" : text.length() > 40 ? text.substring(0, 40) + "…" : text;
    }

    private KmlFileResponse toResponse(KmlFile file) {
        return KmlFileResponse.from(file, storage.exists(file.getId() + ".kml"), versions.revision(file.getId()));
    }
}
