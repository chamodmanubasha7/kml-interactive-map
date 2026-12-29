package com.kmlmap.land;

import com.kmlmap.auth.CurrentUser;
import com.kmlmap.config.KmlProperties;
import com.kmlmap.config.LandProperties;
import com.kmlmap.dto.LandResponse;
import com.kmlmap.dto.LandSummaryResponse;
import com.kmlmap.dto.LandDetails;
import com.kmlmap.entity.KmlFile;
import com.kmlmap.entity.LandEdit;
import com.kmlmap.entity.LandDataSource;
import com.kmlmap.entity.LandMeasurement;
import com.kmlmap.entity.LandRecord;
import com.kmlmap.exception.ApiException;
import com.kmlmap.land.LandMeasurer.BoundaryPoint;
import com.kmlmap.land.LandMeasurer.RingResult;
import com.kmlmap.repository.KmlFileRepository;
import com.kmlmap.repository.LandDataSourceRepository;
import com.kmlmap.repository.LandEditRepository;
import com.kmlmap.platform.team.Access;
import com.kmlmap.platform.team.AccessService;
import com.kmlmap.repository.LandRecordRepository;
import com.kmlmap.service.KmlParser;
import com.kmlmap.service.KmlStorageService;
import com.kmlmap.service.LandAnalyzer;
import com.kmlmap.service.LandShape;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.sql.Types;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Land records: finds the polygons of a KML file, measures them, and keeps the results in MySQL. Runs after
 * every upload, and at startup for files that were uploaded before this feature (or this method) existed.
 */
@Service
public class LandService implements LandAnalyzer, ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(LandService.class);
    private static final int BATCH = 1000;
    private static final int MAX_LISTED = 2000;
    private static final TypeReference<LinkedHashMap<String, String>> STRING_MAP = new TypeReference<>() { };
    /** Attribute names that state a property name; nothing is guessed from other attributes. */
    private static final Set<String> PROPERTY_NAME_KEYS = Set.of("propertyname", "property", "landname", "estatename");

    private final KmlFileRepository files;
    private final LandRecordRepository lands;
    private final LandDataSourceRepository sources;
    private final KmlStorageService storage;
    private final KmlParser parser;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final JsonMapper json;
    private final LandProperties settings;
    private final int maxPlacemarks;
    private final LandEditRepository edits;
    private final AccessService access;

    public LandService(KmlFileRepository files, LandRecordRepository lands, LandDataSourceRepository sources,
                       KmlStorageService storage, KmlParser parser, JdbcTemplate jdbc, TransactionTemplate transaction,
                       JsonMapper json, LandProperties settings, KmlProperties kml, LandEditRepository edits,
                       AccessService access) {
        this.access = access;
        this.edits = edits;
        this.files = files;
        this.lands = lands;
        this.sources = sources;
        this.storage = storage;
        this.parser = parser;
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.json = json;
        this.settings = settings;
        this.maxPlacemarks = kml.maxPlacemarks();
    }

    // ---- Analysis ------------------------------------------------------------------------------

    @Override
    public void run(ApplicationArguments args) {
        try {
            List<String> ids = sources.findFilesToAnalyze(LandMeasurer.METHOD);
            if (!ids.isEmpty()) {
                log.info("Analysing the land polygons of {} file(s) uploaded earlier.", ids.size());
                ids.forEach(this::analyzeUploaded);
            }
        } catch (RuntimeException e) {
            log.error("The land analysis of earlier files could not be completed; it is tried again at the next start.", e);
        }
    }

    @Override
    public void analyzeUploaded(String fileId) {
        try {
            analyze(fileId);
        } catch (IOException | RuntimeException e) {
            log.error("The land polygons of the file {} could not be analysed; it is tried again at the next start.",
                    fileId, e);
        }
    }

    private void analyze(String fileId) throws IOException {
        KmlFile file = files.findById(fileId).orElse(null);
        if (file == null || file.getPolygonCount() + file.getMixedCount() == 0) {
            return;
        }
        if (!storage.exists(fileId + ".kml")) {
            log.warn("The land polygons of {} cannot be analysed: the stored file is missing.", fileId);
            return;
        }
        List<LandShape> found = parser.parseLands(storage.resolve(fileId + ".kml"), maxPlacemarks);
        List<LandShape> shapes = new ArrayList<>(found.size() > settings.maxLandsPerFile()
                ? found.subList(0, settings.maxLandsPerFile()) : found);
        // An edited boundary replaces the one of the file: the analysis never undoes a saved edit.
        Map<Integer, LandEdit> edited = new HashMap<>();
        edits.findByFile(fileId).stream().filter(LandEdit::isGeometryEdited).forEach(e -> edited.put(e.getFeatureIndex(), e));
        for (int i = 0; i < shapes.size(); i++) {
            LandShape shape = shapes.get(i);
            LandEdit edit = edited.get(shape.featureIndex());
            LandGeometry.Shape saved = edit == null ? null : LandGeometry.check(json.readTree(edit.getGeometry())).shape();
            if (saved != null) {
                shapes.set(i, LandGeometry.toLandShape(saved, shape.featureIndex(), shape.name(), shape.description(),
                        shape.altitudeMode(), shape.attributes()));
            }
        }
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        transaction.executeWithoutResult(status -> {
            lands.deleteOfFile(fileId);
            sources.deleteFileSource(fileId);
            int storedPoints = 0;
            for (LandShape shape : shapes) {
                LandMeasurer.Result result = LandMeasurer.measure(shape);
                boolean store = storedPoints + result.pointCount() <= settings.maxStoredPointsPerFile();
                storedPoints += store ? result.pointCount() : 0;
                save(files.getReferenceById(fileId), shape, result, store, now);
            }
            sources.save(LandDataSource.kmlFile(fileId, file.getOriginalFileName(), shapes.size(), LandMeasurer.METHOD,
                    now, json.writeValueAsString(Map.of("polygonPlacemarks", found.size()))));
        });
        log.info("Analysed {} land polygon placemark(s) of the file {}{}.", shapes.size(), fileId,
                shapes.size() < found.size() ? " (the file has " + found.size() + "; the limit was reached)" : "");
    }

    private void save(KmlFile file, LandShape shape, LandMeasurer.Result result, boolean storeBoundary, Instant now) {
        LandRecord land = new LandRecord(file, shape.featureIndex(), shape.name(), propertyName(shape.attributes()),
                shape.description(), now);
        land.setShape(shape.sections().size(), result.holeCount(), result.pointCount(), storeBoundary);
        land.setAltitude(result.altitudeMin(), result.altitudeMax(), shape.altitudeMode());
        land.setAttributes(shape.attributes().isEmpty() ? null : json.writeValueAsString(shape.attributes()));
        land.setWarnings(result.warnings());
        land.setMeasurement(new LandMeasurement(land, result, now));
        long id = lands.saveAndFlush(land).getId();
        writeRings(id, result, storeBoundary);
    }

    /** The parts (rings) of a land and, when {@code storeBoundary}, every boundary point. */
    private void writeRings(long id, LandMeasurer.Result result, boolean storeBoundary) {
        jdbc.batchUpdate("INSERT INTO land_features (land_id, section_no, ring_no, feature_type, point_count, area_m2, "
                + "perimeter_m) VALUES (?, ?, ?, ?, ?, ?, ?)", result.rings(), BATCH, (ps, r) -> {
            ps.setLong(1, id);
            ps.setInt(2, r.section());
            ps.setInt(3, r.ring());
            ps.setString(4, r.isInner() ? "INNER_BOUNDARY" : "OUTER_BOUNDARY");
            ps.setInt(5, r.points().size());
            ps.setDouble(6, r.area());
            ps.setDouble(7, r.perimeter());
        });
        if (!storeBoundary) {
            return;
        }
        for (RingResult ring : result.rings()) {
            jdbc.batchUpdate("INSERT INTO land_boundary_points (land_id, section_no, ring_no, point_no, latitude, "
                    + "longitude, altitude, distance_to_next_m, bearing_to_next) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    ring.points(), BATCH, (ps, p) -> {
                ps.setLong(1, id);
                ps.setInt(2, ring.section());
                ps.setInt(3, ring.ring());
                ps.setInt(4, p.number());
                ps.setDouble(5, p.latitude());
                ps.setDouble(6, p.longitude());
                ps.setObject(7, p.altitude(), Types.DOUBLE);
                ps.setDouble(8, p.distanceToNext());
                ps.setObject(9, p.bearingToNext(), Types.DOUBLE);
            });
        }
    }

    private static String propertyName(Map<String, String> attributes) {
        for (Map.Entry<String, String> e : attributes.entrySet()) {
            String key = e.getKey().toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
            if (PROPERTY_NAME_KEYS.contains(key) && !e.getValue().isBlank()) {
                return e.getValue().length() > 255 ? e.getValue().substring(0, 255) : e.getValue();
            }
        }
        return null;
    }

    // ---- Reading -------------------------------------------------------------------------------

    /** The land records of the signed-in account's files (or of one of them). */
    public List<LandSummaryResponse> list(String fileId) {
        long owner = CurrentUser.id();
        Map<String, LandEdit> edited = new HashMap<>();
        edits.findByOwner(owner).forEach(e -> edited.put(e.getFile().getId() + "/" + e.getFeatureIndex(), e));
        return lands.list(owner, fileId, PageRequest.of(0, MAX_LISTED)).stream().map(l -> {
            LandEdit e = edited.get(l.getFile().getId() + "/" + l.getFeatureIndex());
            return e == null ? LandSummaryResponse.from(l, null, false, 1)
                    : LandSummaryResponse.from(l, details(e).name(), e.isGeometryEdited(), e.getCurrentVersion());
        }).toList();
    }

    LandDetails details(LandEdit edit) {
        return json.readValue(edit.getDetails(), LandDetails.class);
    }

    /** The editing state of a land: its saved details, or the name and description of the KML file. */
    LandResponse.EditInformation editInformation(LandRecord land) {
        return edits.find(land.getFile().getId(), land.getFeatureIndex())
                .map(e -> new LandResponse.EditInformation(e.getCurrentVersion() > 1, e.isGeometryEdited(),
                        e.getCurrentVersion(), e.getUpdatedAt(), e.getUpdatedByName(), details(e)))
                .orElseGet(() -> LandResponse.EditInformation.unedited(land.getName(), land.getDescription()));
    }

    /**
     * Replaces the boundary of a land by an edited one, in the same transaction as the version that records it:
     * shape counts, measurements, parts and boundary points are calculated again. Stored surroundings are
     * deleted, because their distances were measured from the old boundary.
     */
    LandMeasurer.Result applyGeometry(LandRecord land, LandShape shape, Instant now) {
        LandMeasurer.Result result = LandMeasurer.measure(shape);
        land.setShape(shape.sections().size(), result.holeCount(), result.pointCount(), true);
        land.setAltitude(result.altitudeMin(), result.altitudeMax(), land.getAltitudeMode());
        land.setWarnings(result.warnings());
        land.getMeasurement().update(result, now);
        lands.saveAndFlush(land);
        long id = land.getId();
        jdbc.update("DELETE FROM land_boundary_points WHERE land_id = ?", id);
        jdbc.update("DELETE FROM land_features WHERE land_id = ?", id);
        writeRings(id, result, true);
        jdbc.update("DELETE FROM land_data_sources WHERE land_id = ? AND source_type = 'OPENSTREETMAP'", id);
        // The placemark's location in the file list and search, and the area covered by the file.
        var b = result.bounds();
        jdbc.update("UPDATE kml_features SET west = ?, south = ?, east = ?, north = ?, latitude = ?, longitude = ? "
                + "WHERE file_id = ? AND feature_index = ? AND geometry_type = 'POLYGON'", b.west(), b.south(), b.east(),
                b.north(), b.centerLatitude(), b.centerLongitude(), land.getFile().getId(), land.getFeatureIndex());
        jdbc.update("UPDATE kml_files f JOIN (SELECT MIN(west) w, MIN(south) s, MAX(east) e, MAX(north) n "
                + "FROM kml_features WHERE file_id = ?) x SET f.west = x.w, f.south = x.s, f.east = x.e, f.north = x.n "
                + "WHERE f.id = ? AND x.w IS NOT NULL", land.getFile().getId(), land.getFile().getId());
        return result;
    }

    public LandResponse get(long id) {
        LandRecord land = find(id);
        List<LandResponse.Part> parts = jdbc.query("SELECT section_no, ring_no, feature_type, point_count, area_m2, "
                        + "perimeter_m FROM land_features WHERE land_id = ? ORDER BY section_no, ring_no",
                (rs, i) -> new LandResponse.Part(rs.getInt(1), rs.getInt(2), rs.getString(3), rs.getInt(4),
                        rs.getDouble(5), rs.getDouble(6)), id);
        Map<String, String> attributes = land.getAttributes() == null ? Map.of()
                : json.readValue(land.getAttributes(), STRING_MAP);
        return LandResponse.from(land, attributes, parts, editInformation(land));
    }

    /** All boundary points, ring by ring. Very large boundaries are read from the KML file instead of the database. */
    public List<RingResult> boundary(long id) {
        LandRecord land = find(id);
        if (!land.isBoundaryStored()) {
            return boundaryFromFile(land);
        }
        Map<String, List<BoundaryPoint>> points = new LinkedHashMap<>();
        RowCallbackHandler collect = rs -> points
                .computeIfAbsent(rs.getInt(1) + "/" + rs.getInt(2), k -> new ArrayList<>())
                .add(new BoundaryPoint(rs.getInt(3), rs.getDouble(4), rs.getDouble(5), rs.getObject(6, Double.class),
                        rs.getDouble(7), rs.getObject(8, Double.class)));
        jdbc.query("SELECT section_no, ring_no, point_no, latitude, longitude, altitude, distance_to_next_m, "
                + "bearing_to_next FROM land_boundary_points WHERE land_id = ? ORDER BY section_no, ring_no, point_no",
                collect, id);
        return jdbc.query("SELECT section_no, ring_no, area_m2, perimeter_m FROM land_features WHERE land_id = ? "
                + "ORDER BY section_no, ring_no", (rs, i) -> new RingResult(rs.getInt(1), rs.getInt(2), rs.getDouble(3),
                rs.getDouble(4), points.getOrDefault(rs.getInt(1) + "/" + rs.getInt(2), List.of())), id);
    }

    private List<RingResult> boundaryFromFile(LandRecord land) {
        String stored = land.getFile().getId() + ".kml";
        try {
            return parser.parseLands(storage.resolve(stored), maxPlacemarks).stream()
                    .filter(s -> s.featureIndex() == land.getFeatureIndex()).findFirst()
                    .map(s -> LandMeasurer.measure(s).rings())
                    .orElseThrow(() -> ApiException.notFound("The land is no longer in its KML file."));
        } catch (IOException e) {
            log.error("The stored file {} could not be read.", stored, e);
            throw new ApiException(HttpStatus.NOT_FOUND, "CONTENT_MISSING",
                    "The stored KML file of this land could not be read on the server.");
        }
    }

    /**
     * A land the signed-in account may read: its own, one of a project it is a member of, or one it opened with
     * a private link. Every reading method starts here, so any other land answers 404 exactly like a land that
     * does not exist.
     */
    public LandRecord find(long id) {
        return find(id, Access.VIEW);
    }

    /** The same for changes: the account needs the right {@code needed}. */
    public LandRecord find(long id, Access needed) {
        LandRecord land = lands.findDetailed(id).orElseThrow(() -> AccessService.missing(id));
        access.check(land.getFile().getId(), land.getFeatureIndex(), id, needed);
        return land;
    }
}
