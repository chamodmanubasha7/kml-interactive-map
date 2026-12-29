package com.kmlmap.platform.gis;

import com.kmlmap.exception.ApiException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Operations on a boundary from the editor, which need no database. */
class GeometryOperationsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final JsonNode SQUARE = JSON.readTree("""
            {"type":"Polygon","coordinates":[[[80.6,7.2,512.25],[80.601,7.2],[80.601,7.201],[80.6,7.201],[80.6,7.2,512.25]]]}""");
    private final GeometryOperations operations = new GeometryOperations(null);

    private GeometryOperations.Result run(String operation, JsonNode geometry, Double distance, String line) {
        return operations.run(new GeometryOperations.Request(operation, null, geometry, List.of(), distance, line == null ? null : JSON.readTree(line)));
    }

    @Test
    void splitKeepsTheAreaAndTheOriginalPoints() {
        GeometryOperations.Result r = run("SPLIT", SQUARE, null, "{\"type\":\"LineString\",\"coordinates\":[[80.5995,7.2003],[80.6015,7.2006]]}");
        assertEquals(2, r.parts().size());
        assertEquals(r.areaBefore(), r.parts().stream().mapToDouble(GeometryOperations.Part::area).sum(), r.areaBefore() * 1e-6);
        assertEquals(4, r.keptPoints());
        assertTrue(r.parts().toString().contains("[80.6, 7.2, 512.25]"), r.parts().toString());
    }

    @Test
    void splitLineMustCrossTheLand() {
        assertThrows(ApiException.class, () -> run("SPLIT", SQUARE, null, "{\"type\":\"LineString\",\"coordinates\":[[80.6002,7.2003],[80.6006,7.2006]]}"));
    }

    @Test
    void bufferInwardsCannotEatTheLand() {
        assertTrue(run("BUFFER", SQUARE, 5.0, null).areaAfter() > run("BUFFER", SQUARE, -5.0, null).areaAfter());
        assertThrows(ApiException.class, () -> run("BUFFER", SQUARE, -100.0, null));
    }

    @Test
    void repairSplitsACrossedBoundary() {
        JsonNode bow = JSON.readTree("{\"type\":\"Polygon\",\"coordinates\":[[[80.6,7.2],[80.601,7.201],[80.601,7.2],[80.6,7.201],[80.6,7.2]]]}");
        assertThrows(ApiException.class, () -> run("BUFFER", bow, 5.0, null));
        assertEquals(run("SIMPLIFY", SQUARE, 0.1, null).areaBefore() / 2, run("REPAIR", bow, null, null).areaAfter(), 5);
    }
}
