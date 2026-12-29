package com.kmlmap.land;

import com.kmlmap.service.LandShape;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** The server's own checks of edited boundaries, independent of the page. */
class LandGeometryTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static LandGeometry.Check check(String geojson) {
        return LandGeometry.check(JSON.readTree(geojson));
    }

    private static final String SQUARE = "[[79.86,6.91],[79.861,6.91],[79.861,6.911],[79.86,6.911],[79.86,6.91]]";
    private static final String HOLE = "[[79.8603,6.9103],[79.8603,6.9106],[79.8606,6.9106],[79.8606,6.9103],[79.8603,6.9103]]";

    @Test
    void acceptsPolygonWithHoleAndMeasuresIt() {
        LandGeometry.Check c = check("{\"type\":\"Polygon\",\"coordinates\":[" + SQUARE + "," + HOLE + "]}");
        assertThat(c.valid()).isTrue();
        assertThat(c.shape().pointCount()).isEqualTo(8);
        assertThat(c.shape().holeCount()).isEqualTo(1);
        LandShape shape = LandGeometry.toLandShape(c.shape(), 0, "x", null, null, Map.of());
        LandMeasurer.Result r = LandMeasurer.measure(shape);
        // About 110.6 m x 110.6 m minus a 33 m x 33 m hole, on the ellipsoid (not in degrees).
        assertThat(r.outerArea()).isCloseTo(12_236, within(30.0));
        assertThat(r.holeArea()).isCloseTo(1_101, within(5.0));
        assertThat(r.netArea()).isCloseTo(r.outerArea() - r.holeArea(), within(1e-6));
    }

    @Test
    void acceptsMultiPolygon() {
        String second = "[[79.87,6.91],[79.871,6.91],[79.871,6.911],[79.87,6.91]]";
        LandGeometry.Check c = check("{\"type\":\"MultiPolygon\",\"coordinates\":[[" + SQUARE + "],[" + second + "]]}");
        assertThat(c.valid()).isTrue();
        assertThat(c.shape().polygons()).hasSize(2);
    }

    @Test
    void refusesUnsupportedTypesAndEmptyGeometry() {
        assertThat(check("{\"type\":\"LineString\",\"coordinates\":[[1,2],[3,4]]}").problems())
                .anyMatch(p -> p.code().equals("UNSUPPORTED_GEOMETRY"));
        assertThat(check("{\"type\":\"Polygon\",\"coordinates\":[]}").problems())
                .anyMatch(p -> p.code().equals("EMPTY_GEOMETRY"));
        assertThat(LandGeometry.check(null).valid()).isFalse();
    }

    @Test
    void refusesOpenRingsTooFewPointsAndBadCoordinates() {
        assertThat(check("{\"type\":\"Polygon\",\"coordinates\":[[[79.86,6.91],[79.861,6.91],[79.861,6.911],[79.86,6.911]]]}")
                .problems()).anyMatch(p -> p.code().equals("RING_NOT_CLOSED"));
        assertThat(check("{\"type\":\"Polygon\",\"coordinates\":[[[79.86,6.91],[79.861,6.91],[79.86,6.91]]]}")
                .problems()).anyMatch(p -> p.code().equals("TOO_FEW_POINTS"));
        assertThat(check("{\"type\":\"Polygon\",\"coordinates\":[[[79.86,96.91],[79.861,6.91],[79.861,6.911],[79.86,96.91]]]}")
                .problems()).anyMatch(p -> p.code().equals("INVALID_COORDINATE"));
        assertThat(check("{\"type\":\"Polygon\",\"coordinates\":[[[\"a\",6.91],[79.861,6.91],[79.861,6.911],[\"a\",6.91]]]}")
                .problems()).anyMatch(p -> p.code().equals("INVALID_COORDINATE"));
        assertThat(check("{\"type\":\"Polygon\",\"coordinates\":[[[79.86,6.91],[79.86,6.91],[79.861,6.911],[79.86,6.911],[79.86,6.91]]]}")
                .problems()).anyMatch(p -> p.code().equals("DUPLICATE_POINT"));
    }

    @Test
    void refusesSelfIntersectionsAndHolesOutside() {
        LandGeometry.Check bowtie = check("{\"type\":\"Polygon\",\"coordinates\":[[[79.86,6.91],[79.861,6.911],"
                + "[79.861,6.91],[79.86,6.911],[79.86,6.91]]]}");
        assertThat(bowtie.valid()).isFalse();
        assertThat(bowtie.shape()).isNotNull(); // still measurable for the preview
        assertThat(bowtie.firstError()).contains("crosses or touches itself");
        String outside = "[[79.87,6.91],[79.8705,6.91],[79.8705,6.9105],[79.87,6.91]]";
        LandGeometry.Check hole = check("{\"type\":\"Polygon\",\"coordinates\":[" + SQUARE + "," + outside + "]}");
        assertThat(hole.valid()).isFalse();
        assertThat(hole.problems()).anyMatch(p -> p.code().equals("TOPOLOGY_INVALID_HOLE"));
        // Points on one geodesic line (a meridian) enclose nothing. (Points on a parallel of latitude would not:
        // the shortest lines between them form a real, very thin triangle.)
        LandGeometry.Check line = check("{\"type\":\"Polygon\",\"coordinates\":[[[79.86,6.91],[79.86,6.911],[79.86,6.912],[79.86,6.91]]]}");
        assertThat(line.valid()).isFalse();
        assertThat(line.problems()).anyMatch(p -> p.code().startsWith("TOPOLOGY_"));
    }

    @Test
    void writesRfc7946WindingAndKeepsAltitudes() {
        // Drawn clockwise, with altitudes.
        LandGeometry.Check c = check("{\"type\":\"Polygon\",\"coordinates\":[[[79.86,6.91,5],[79.86,6.911,6],"
                + "[79.861,6.911,7],[79.861,6.91,8],[79.86,6.91,5]]]}");
        assertThat(c.valid()).isTrue();
        Map<String, Object> geo = LandGeometry.toGeoJson(c.shape());
        JsonNode ring = JSON.valueToTree(geo).path("coordinates").get(0);
        assertThat(ring.size()).isEqualTo(5);
        assertThat(ring.get(0)).isEqualTo(ring.get(4));
        double twice = 0;
        for (int i = 0; i < 4; i++) {
            twice += ring.get(i).get(0).doubleValue() * ring.get(i + 1).get(1).doubleValue()
                    - ring.get(i + 1).get(0).doubleValue() * ring.get(i).get(1).doubleValue();
        }
        assertThat(twice).isPositive(); // counterclockwise
        assertThat(ring.get(0).size()).isEqualTo(3);
        assertThat(LandEditService.sameShape(c.shape(), LandGeometry.check(JSON.valueToTree(geo)).shape())).isTrue();
    }

    @Test
    void sameShapeIgnoresStartAndDirectionButNotMovedPoints() {
        LandGeometry.Shape a = check("{\"type\":\"Polygon\",\"coordinates\":[" + SQUARE + "]}").shape();
        LandGeometry.Shape b = check("{\"type\":\"Polygon\",\"coordinates\":[[[79.861,6.911],[79.861,6.91],"
                + "[79.86,6.91],[79.86,6.911],[79.861,6.911]]]}").shape();
        LandGeometry.Shape moved = check("{\"type\":\"Polygon\",\"coordinates\":[[[79.86,6.91],[79.861,6.91],"
                + "[79.8611,6.911],[79.86,6.911],[79.86,6.91]]]}").shape();
        assertThat(LandEditService.sameShape(a, b)).isTrue();
        assertThat(LandEditService.sameShape(a, moved)).isFalse();
        assertThat(List.of(a.polygons().get(0).get(0).size())).containsExactly(4);
    }
}
