package com.kmlmap.land;

import com.kmlmap.dto.Bounds;
import com.kmlmap.dto.SurroundingsResponse.AdministrativeArea;
import com.kmlmap.land.LandMeasurer.Result;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class NearbyAnalyzerTest {

    private static final JsonMapper JSON = new JsonMapper();

    private static String way(int id, String tags, double... lonLat) {
        StringBuilder g = new StringBuilder();
        for (int i = 0; i < lonLat.length; i += 2) {
            g.append(i > 0 ? "," : "").append("{\"lon\":").append(lonLat[i]).append(",\"lat\":").append(lonLat[i + 1]).append('}');
        }
        return "{\"type\":\"way\",\"id\":" + id + ",\"tags\":{" + tags + "},\"geometry\":[" + g + "]}";
    }

    /** The land is the sample with holes: 79.8640..79.8668 E, 6.9100..6.9125 N. */
    private static NearbyAnalyzer.Result analyze(double radius, String... elements) throws Exception {
        Result land = LandMeasurer.measure(LandMeasurerTest.lands("land-parcels.kml").get(1));
        return new NearbyAnalyzer(land.rings(), land.centroidLatitude(), land.centroidLongitude(), radius)
                .analyze(JSON.readTree("[" + String.join(",", elements) + "]"));
    }

    @Test
    void findsRelationDistanceAndDirection() throws Exception {
        NearbyAnalyzer.Result result = analyze(250,
                way(1, "\"highway\":\"residential\",\"name\":\"East Road\"", 79.8677, 6.9090, 79.8677, 6.9130),
                way(2, "\"landuse\":\"residential\"", 79.80, 6.85, 79.90, 6.85, 79.90, 6.95, 79.80, 6.95, 79.80, 6.85),
                way(3, "\"building\":\"yes\"", 79.8652, 6.9106, 79.8653, 6.9106, 79.8653, 6.9107, 79.8652, 6.9106),
                way(4, "\"waterway\":\"stream\"", 79.8630, 6.9110, 79.8680, 6.9111),
                way(5, "\"highway\":\"primary\"", 79.8700, 6.9090, 79.8700, 6.9130),
                "{\"type\":\"node\",\"id\":6,\"lat\":6.9135,\"lon\":79.8655,\"tags\":{\"amenity\":\"school\"}}",
                "{\"type\":\"node\",\"id\":7,\"lat\":6.9135,\"lon\":79.8655,\"tags\":{\"amenity\":\"bench\"}}",
                "{\"type\":\"area\",\"id\":8,\"tags\":{\"admin_level\":\"2\",\"name\":\"Sri Lanka\"}}");
        Map<Long, NearbyAnalyzer.Feature> byId = result.features().stream()
                .collect(Collectors.toMap(NearbyAnalyzer.Feature::osmId, Function.identity()));

        NearbyAnalyzer.Feature road = byId.get(1L);
        assertThat(road.category()).isEqualTo(Category.ROAD);
        assertThat(road.relation()).isEqualTo("NEARBY");
        assertThat(road.direction()).isEqualTo("NE"); // the nearest corner of the land is its north-east corner
        assertThat(road.distance()).isCloseTo(LandMeasurer.distance(6.9125, 79.8668, 6.9125, 79.8677), within(0.1));
        assertThat(byId.get(2L).relation()).isEqualTo("SURROUNDS");
        assertThat(byId.get(3L).relation()).isEqualTo("INSIDE");
        assertThat(byId.get(4L).relation()).isEqualTo("CROSSES");
        assertThat(byId.get(4L).category()).isEqualTo(Category.RIVER);
        assertThat(byId).doesNotContainKeys(5L, 7L); // out of range; street furniture
        assertThat(byId.get(6L).category()).isEqualTo(Category.SCHOOL);
        assertThat(result.administrative()).containsExactly(new AdministrativeArea(2, "Sri Lanka"));
        assertThat(JSON.readTree(road.geometry()).path("type").asString("")).isEqualTo("LineString");
    }

    @Test
    void aBuildingInsideAHoleIsNotInsideTheLand() throws Exception {
        NearbyAnalyzer.Result result = analyze(250,
                way(1, "\"building\":\"yes\"", 79.8647, 6.9107, 79.8648, 6.9107, 79.8648, 6.9108, 79.8647, 6.9107));
        assertThat(result.features().get(0).relation()).isEqualTo("NEARBY");
        assertThat(result.features().get(0).distance()).isBetween(15.0, 30.0);
    }

    @Test
    void assemblesRelationsFromSeveralWays() throws Exception {
        NearbyAnalyzer.Result result = analyze(250, """
                {"type":"relation","id":9,"tags":{"landuse":"forest"},"members":[
                  {"type":"way","role":"outer","geometry":[{"lon":79.80,"lat":6.85},{"lon":79.90,"lat":6.85},{"lon":79.90,"lat":6.95}]},
                  {"type":"way","role":"outer","geometry":[{"lon":79.90,"lat":6.95},{"lon":79.80,"lat":6.95},{"lon":79.80,"lat":6.85}]}]}""");
        assertThat(result.features()).singleElement().satisfies(f -> {
            assertThat(f.relation()).isEqualTo("SURROUNDS");
            assertThat(f.category()).isEqualTo(Category.FOREST);
        });
    }

    @Test
    void searchBoxReachesTheRadius() {
        Bounds box = NearbyAnalyzer.expand(new Bounds(79.864, 6.91, 79.8668, 6.9125), 500);
        assertThat(LandMeasurer.distance(6.91, 79.864, box.south(), 79.864)).isCloseTo(500, within(0.01));
        assertThat(LandMeasurer.distance(6.91, 79.864, 6.91, box.west())).isGreaterThanOrEqualTo(499.9);
        assertThat(List.of(box.west() < 79.864, box.east() > 79.8668)).containsOnly(true);
    }
}
