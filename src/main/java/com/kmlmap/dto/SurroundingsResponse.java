package com.kmlmap.dto;

import com.fasterxml.jackson.annotation.JsonRawValue;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Mapped features around a land polygon, from OpenStreetMap. {@code loaded} is false when this distance has
 * not been looked up yet; nothing is known then, which is different from "nothing is mapped here".
 *
 * @param availableRadii distances that have already been looked up for this land
 */
public record SurroundingsResponse(long landId, int radius, boolean loaded, List<Integer> availableRadii,
                                   Source source, List<AdministrativeArea> administrativeAreas,
                                   List<CategoryCount> categories, List<NearbyFeature> features) {

    /** {@code incomplete}: the area has more features than could be read. */
    public record Source(String name, String server, String licence, Instant dataDate, Instant retrievedAt,
                         boolean incomplete) {
    }

    public record AdministrativeArea(int level, String name) {
    }

    /** {@code found}: all features in range; {@code listed}: how many of them (the nearest) are in the list. */
    public record CategoryCount(String id, String label, int found, int listed) {
    }

    /**
     * {@code relation}: CROSSES (touches or crosses the boundary), INSIDE (within the land), SURROUNDS (the land
     * lies inside this feature) or NEARBY. {@code geometry}: GeoJSON.
     */
    public record NearbyFeature(String category, String name, String kind, String osmType, long osmId,
                                double distance, String direction, String relation, double latitude,
                                double longitude, Map<String, String> tags, @JsonRawValue String geometry) {
    }

    public static SurroundingsResponse notLoaded(long landId, int radius, List<Integer> availableRadii) {
        return new SurroundingsResponse(landId, radius, false, availableRadii, null, List.of(), List.of(), List.of());
    }
}
