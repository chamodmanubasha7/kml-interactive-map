package com.kmlmap.land;

import com.kmlmap.config.LandProperties;
import com.kmlmap.dto.Bounds;
import com.kmlmap.dto.SurroundingsResponse;
import com.kmlmap.dto.SurroundingsResponse.AdministrativeArea;
import com.kmlmap.dto.SurroundingsResponse.CategoryCount;
import com.kmlmap.dto.SurroundingsResponse.NearbyFeature;
import com.kmlmap.entity.LandDataSource;
import com.kmlmap.entity.LandMeasurement;
import com.kmlmap.entity.LandRecord;
import com.kmlmap.exception.ApiException;
import com.kmlmap.repository.LandDataSourceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Mapped features around a land polygon. They are read from OpenStreetMap only when a user asks for them and
 * are then kept in MySQL with their source and date, so the same question is not asked twice.
 */
@Service
public class SurroundingsService {

    public static final List<Integer> RADII = List.of(100, 250, 500, 1000, 2000);
    /** A repeated lookup within this time returns the stored answer instead of asking OpenStreetMap again. */
    private static final Duration MIN_REFRESH_AGE = Duration.ofMinutes(10);
    private static final double MAX_BOX_METRES = 25_000;
    private static final Logger log = LoggerFactory.getLogger(SurroundingsService.class);
    private static final TypeReference<LinkedHashMap<String, String>> STRING_MAP = new TypeReference<>() { };

    private final LandService lands;
    private final LandDataSourceRepository sources;
    private final OverpassClient overpass;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final JsonMapper json;
    private final boolean enabled;
    private final ConcurrentHashMap<Long, Object> locks = new ConcurrentHashMap<>();

    public SurroundingsService(LandService lands, LandDataSourceRepository sources, OverpassClient overpass,
                               JdbcTemplate jdbc, TransactionTemplate transaction, JsonMapper json,
                               LandProperties settings) {
        this.lands = lands;
        this.sources = sources;
        this.overpass = overpass;
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.json = json;
        this.enabled = settings.surroundingsEnabled();
    }

    private record Details(boolean incomplete, Map<String, Integer> found, List<AdministrativeArea> administrative) {
    }

    /** The stored answer; nothing is requested from other servers. */
    public SurroundingsResponse get(long landId, int radius) {
        checkRadius(radius);
        lands.find(landId);
        return stored(landId, radius);
    }

    /** The stored answer for the largest distance that was looked up, or null. */
    public SurroundingsResponse largestStored(long landId) {
        lands.find(landId);
        List<Integer> radii = radii(landId);
        return radii.isEmpty() ? null : stored(landId, radii.get(radii.size() - 1));
    }

    /** Asks OpenStreetMap, unless a recent answer is stored (or any answer, when {@code refresh} is false). */
    public SurroundingsResponse lookUp(long landId, int radius, boolean refresh) {
        checkRadius(radius);
        LandRecord land = lands.find(landId, com.kmlmap.platform.team.Access.EDIT);
        synchronized (locks.computeIfAbsent(landId, k -> new Object())) {
            SurroundingsResponse known = stored(landId, radius);
            if (known.loaded() && (!refresh
                    || known.source().retrievedAt().isAfter(Instant.now().minus(MIN_REFRESH_AGE)))) {
                return known;
            }
            if (!enabled) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SURROUNDINGS_DISABLED",
                        "Looking up surrounding features is switched off on this server (SURROUNDINGS_ENABLED).");
            }
            fetch(land, radius);
            return stored(landId, radius);
        }
    }

    private void fetch(LandRecord land, int radius) {
        LandMeasurement m = land.getMeasurement();
        if (m.getWidth() + 2.0 * radius > MAX_BOX_METRES || m.getHeight() + 2.0 * radius > MAX_BOX_METRES) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "AREA_TOO_LARGE", "This land is too large to look "
                    + "up its surroundings (the area searched may be at most 25 km wide and high).");
        }
        Bounds box = NearbyAnalyzer.expand(m.getBounds(), radius);
        List<LandMeasurer.RingResult> rings = lands.boundary(land.getId());
        double latitude = m.getCentroidLatitude();
        double longitude = m.getCentroidLongitude();
        if (!m.isCentroidInside()) {
            latitude = rings.get(0).points().get(0).latitude();
            longitude = rings.get(0).points().get(0).longitude();
        }
        OverpassClient.Answer answer;
        try {
            answer = overpass.read(box, latitude, longitude);
        } catch (IOException e) {
            log.warn("Surroundings of land {} ({} m) could not be read: {}", land.getId(), radius, e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SURROUNDINGS_UNAVAILABLE",
                    "The OpenStreetMap data servers are busy or cannot be reached. Please try again in a minute. "
                            + "The measurements of the land are not affected.");
        }
        JsonNode elements = answer.root().path("elements");
        NearbyAnalyzer.Result result = new NearbyAnalyzer(rings, m.getCentroidLatitude(), m.getCentroidLongitude(),
                radius).analyze(elements);
        save(land, radius, answer, result, isCut(elements));
    }

    /** True when one of the two parts of the answer reached its size limit. */
    private static boolean isCut(JsonNode elements) {
        int buildings = 0;
        int others = 0;
        for (JsonNode e : elements) {
            if (e.path("tags").has("building")) {
                buildings++;
            } else {
                others++;
            }
        }
        return buildings >= OverpassClient.MAX_ELEMENTS || others >= OverpassClient.MAX_ELEMENTS;
    }

    private void save(LandRecord land, int radius, OverpassClient.Answer answer, NearbyAnalyzer.Result result,
                      boolean incomplete) {
        Instant dataDate = null;
        try {
            dataDate = Instant.parse(answer.root().path("osm3s").path("timestamp_osm_base").asString(""));
        } catch (DateTimeParseException e) {
            log.debug("The Overpass answer has no usable date.");
        }
        Map<String, Integer> found = new LinkedHashMap<>();
        result.found().forEach((category, count) -> found.put(category.name(), count));
        LandDataSource source = LandDataSource.openStreetMap(land.getFile().getId(), land.getId(), radius,
                found.values().stream().mapToInt(Integer::intValue).sum(), answer.server(), dataDate,
                Instant.now().truncatedTo(ChronoUnit.MICROS),
                json.writeValueAsString(new Details(incomplete, found, result.administrative())));
        transaction.executeWithoutResult(status -> {
            sources.deleteSurroundings(land.getId(), radius);
            long sourceId = sources.saveAndFlush(source).getId();
            jdbc.batchUpdate("INSERT INTO land_nearby_features (land_id, source_id, category, name, kind, osm_type, "
                    + "osm_id, distance_m, direction, relation, latitude, longitude, tags, geometry) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", result.features(), 500, (ps, f) -> {
                ps.setLong(1, land.getId());
                ps.setLong(2, sourceId);
                ps.setString(3, f.category().name());
                ps.setString(4, f.name());
                ps.setString(5, f.kind());
                ps.setString(6, f.osmType());
                ps.setLong(7, f.osmId());
                ps.setDouble(8, f.distance());
                ps.setString(9, f.direction());
                ps.setString(10, f.relation());
                ps.setDouble(11, f.latitude());
                ps.setDouble(12, f.longitude());
                ps.setString(13, json.writeValueAsString(f.tags()));
                ps.setString(14, f.geometry());
            });
        });
        log.info("Stored {} surrounding features ({} in range) of land {} within {} m from {}.",
                result.features().size(), source.getRecordCount(), land.getId(), radius, answer.server());
    }

    private SurroundingsResponse stored(long landId, int radius) {
        List<Integer> available = radii(landId);
        LandDataSource source = sources.findByLandIdAndSourceTypeAndRadius(landId, LandDataSource.OPENSTREETMAP, radius)
                .orElse(null);
        if (source == null) {
            return SurroundingsResponse.notLoaded(landId, radius, available);
        }
        Details details = json.readValue(source.getDetails(), Details.class);
        List<NearbyFeature> features = jdbc.query("SELECT category, name, kind, osm_type, osm_id, distance_m, "
                + "direction, relation, latitude, longitude, tags, geometry FROM land_nearby_features "
                + "WHERE source_id = ? ORDER BY distance_m, id", (rs, i) -> new NearbyFeature(rs.getString(1),
                rs.getString(2), rs.getString(3), rs.getString(4), rs.getLong(5), rs.getDouble(6), rs.getString(7),
                rs.getString(8), rs.getDouble(9), rs.getDouble(10), json.readValue(rs.getString(11), STRING_MAP),
                rs.getString(12)), source.getId());
        List<CategoryCount> categories = new ArrayList<>();
        for (Category c : Category.values()) {
            int listed = (int) features.stream().filter(f -> f.category().equals(c.name())).count();
            categories.add(new CategoryCount(c.name(), c.label(), details.found().getOrDefault(c.name(), 0), listed));
        }
        return new SurroundingsResponse(landId, radius, true, available,
                new SurroundingsResponse.Source(source.getSourceName(), source.getSourceUrl(), source.getLicence(),
                        source.getDataDate(), source.getRetrievedAt(), details.incomplete()),
                details.administrative(), categories, features);
    }

    private List<Integer> radii(long landId) {
        return sources.findByLandIdAndSourceTypeOrderByRadius(landId, LandDataSource.OPENSTREETMAP).stream()
                .map(LandDataSource::getRadius).toList();
    }

    private static void checkRadius(int radius) {
        if (!RADII.contains(radius)) {
            throw ApiException.badRequest("INVALID_PARAMETER", "radius must be one of " + RADII + " metres.");
        }
    }
}
