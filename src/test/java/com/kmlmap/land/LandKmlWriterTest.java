package com.kmlmap.land;

import com.kmlmap.service.KmlParser;
import com.kmlmap.service.LandShape;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The updated KML file: edited placemarks rewritten in place, everything else unchanged. */
class LandKmlWriterTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static Path fixture() throws Exception {
        return Path.of(LandKmlWriterTest.class.getResource("/kml/land-parcels.kml").toURI());
    }

    private static LandGeometry.Shape shape(String geojson) {
        LandGeometry.Check c = LandGeometry.check(JSON.readTree(geojson));
        assertThat(c.valid()).as(String.valueOf(c.problems())).isTrue();
        return c.shape();
    }

    @Test
    void rewritesOnlyTheEditedPlacemark(@TempDir Path dir) throws Exception {
        Path original = fixture();
        byte[] before = Files.readAllBytes(original);
        // Placemark 2 (index 1) had two holes; the edit moves a corner, keeps one hole and becomes two sections.
        LandGeometry.Shape edited = shape("{\"type\":\"MultiPolygon\",\"coordinates\":["
                + "[[[79.8640,6.9100],[79.8670,6.9102],[79.8668,6.9125],[79.8641,6.9122],[79.8640,6.9100]],"
                + "[[79.8645,6.9105],[79.8645,6.9110],[79.8650,6.9110],[79.8650,6.9105],[79.8645,6.9105]]],"
                + "[[[79.8700,6.9100],[79.8710,6.9100],[79.8710,6.9110],[79.8700,6.9100]]]]}");
        byte[] out = new LandKmlWriter().write(original, Map.of(1, new LandKmlWriter.PlacemarkEdit(edited,
                "Edited land & <name>", null, Map.of("Land reference", "REF-1"))), "Updated in a test");
        assertThat(Files.readAllBytes(original)).isEqualTo(before); // the original is never changed

        Path written = dir.resolve("updated.kml");
        Files.write(written, out);
        String text = new String(out, StandardCharsets.UTF_8);
        assertThat(text).contains("<!-- Updated in a test -->", "Edited land &amp; &lt;name&gt;", "REF-1",
                "<MultiGeometry>", "79.867");

        List<LandShape> lands = new KmlParser().parseLands(written, 1000);
        List<LandShape> originals = new KmlParser().parseLands(original, 1000);
        assertThat(lands).hasSize(3);
        // Untouched placemarks: identical name, attributes and coordinates.
        for (int i : new int[] {0, 2}) {
            assertThat(lands.get(i).name()).isEqualTo(originals.get(i).name());
            assertThat(lands.get(i).attributes()).isEqualTo(originals.get(i).attributes());
            assertThat(LandEditService.sameShape(LandGeometry.fromRings(LandMeasurer.measure(lands.get(i)).rings()),
                    LandGeometry.fromRings(LandMeasurer.measure(originals.get(i)).rings()))).isTrue();
        }
        LandShape changed = lands.get(1);
        assertThat(changed.featureIndex()).isEqualTo(1);
        assertThat(changed.name()).isEqualTo("Edited land & <name>");
        assertThat(changed.attributes()).containsEntry("Land reference", "REF-1");
        assertThat(changed.sections()).hasSize(2);
        assertThat(changed.sections().get(0).rings()).hasSize(2); // outer boundary and the kept hole
        assertThat(LandEditService.sameShape(LandGeometry.fromRings(LandMeasurer.measure(changed).rings()), edited)).isTrue();
    }

    @Test
    void keepsAltitudesAndAltitudeMode(@TempDir Path dir) throws Exception {
        LandGeometry.Shape edited = shape("{\"type\":\"Polygon\",\"coordinates\":[[[79.8601,6.9120,5],"
                + "[79.8612,6.9118,5],[79.8621,6.9123,6],[79.8603,6.9128,5],[79.8601,6.9120,5]]]}");
        byte[] out = new LandKmlWriter().write(fixture(), Map.of(0, new LandKmlWriter.PlacemarkEdit(edited, null,
                null, Map.of())), null);
        String text = new String(out, StandardCharsets.UTF_8);
        assertThat(text).contains("<altitudeMode>clampToGround</altitudeMode>", "79.8601,6.912,5");
        Path written = dir.resolve("u.kml");
        Files.write(written, out);
        LandShape land = new KmlParser().parseLands(written, 1000).get(0);
        assertThat(land.name()).isEqualTo("Sample irregular land");
        assertThat(land.altitudeMode()).isEqualTo("clampToGround");
        assertThat(land.pointCount()).isEqualTo(4);
        assertThat(land.sections().get(0).rings().get(0).points().get(0)).containsExactly(79.8601, 6.912, 5.0);
    }
}
