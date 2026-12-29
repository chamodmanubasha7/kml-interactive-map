package com.kmlmap.land;

import com.kmlmap.land.LandMeasurer.BoundaryPoint;
import com.kmlmap.land.LandMeasurer.Result;
import com.kmlmap.service.KmlParser;
import com.kmlmap.service.LandShape;
import org.junit.jupiter.api.Test;

import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Measurements compared with values from an independent method: pyproj/PROJ and Shapely, with the polygon
 * projected to an equal-area projection centred on the land (areas) and Vincenty's formula (lengths).
 */
class LandMeasurerTest {

    static List<LandShape> lands(String file) throws Exception {
        return new KmlParser().parseLands(path(file), 1000);
    }

    private static Path path(String file) throws URISyntaxException {
        return Path.of(LandMeasurerTest.class.getResource("/kml/" + file).toURI());
    }

    private static LandShape shape(double[]... points) {
        return new LandShape(0, null, null, null, Map.of(),
                List.of(new LandShape.Section(List.of(new LandShape.Ring(List.of(points), true)))), 0);
    }

    @Test
    void measuresIrregularPolygon() throws Exception {
        LandShape land = lands("land-parcels.kml").get(0);
        Result r = LandMeasurer.measure(land);
        assertThat(land.name()).isEqualTo("Sample irregular land");
        assertThat(land.attributes()).containsEntry("property_name", "Example Garden");
        assertThat(land.altitudeMode()).isEqualTo("clampToGround");
        assertThat(r.pointCount()).isEqualTo(10);
        assertThat(r.netArea()).isCloseTo(45649.0075, within(0.01));
        assertThat(r.outerPerimeter()).isCloseTo(1057.0298, within(0.001));
        assertThat(r.centroidLatitude()).isCloseTo(6.912983802, within(1e-7));
        assertThat(r.centroidLongitude()).isCloseTo(79.861075189, within(1e-7));
        assertThat(r.centroidInside()).isTrue();
        assertThat(r.altitudeMin()).isEqualTo(5);
        assertThat(r.altitudeMax()).isEqualTo(7);
        assertThat(r.warnings()).isEmpty();
        double sum = r.rings().get(0).points().stream().mapToDouble(BoundaryPoint::distanceToNext).sum();
        assertThat(sum).isCloseTo(r.outerPerimeter(), within(1e-6));
    }

    @Test
    void subtractsHoles() throws Exception {
        Result r = LandMeasurer.measure(lands("land-parcels.kml").get(1));
        assertThat(r.holeCount()).isEqualTo(2);
        assertThat(r.netArea()).isCloseTo(65448.8152, within(0.01));
        assertThat(r.outerArea() - r.holeArea()).isEqualTo(r.netArea());
        assertThat(r.holeArea()).isCloseTo(5438.793, within(0.01));
        assertThat(r.outerPerimeter() + r.holePerimeter()).isCloseTo(1524.1874, within(0.001));
    }

    @Test
    void addsSectionsOfMultiGeometry() throws Exception {
        Result r = LandMeasurer.measure(lands("land-parcels.kml").get(2));
        assertThat(r.rings()).hasSize(2);
        assertThat(r.netArea()).isCloseTo(14177.4011, within(0.01));
        assertThat(r.outerPerimeter()).isCloseTo(707.1112, within(0.001));
    }

    @Test
    void warnsAboutSelfCrossingAndUnclosedBoundary() throws Exception {
        List<LandShape> lands = lands("self-crossing.kml");
        assertThat(lands).hasSize(1);
        assertThat(lands.get(0).featureIndex()).isEqualTo(1);
        assertThat(LandMeasurer.measure(lands.get(0)).warnings())
                .anyMatch(w -> w.contains("crosses or touches itself"))
                .anyMatch(w -> w.contains("does not repeat the first"));
    }

    @Test
    void drawingDirectionDoesNotMatter() {
        double[] a = {10, 50};
        double[] b = {10.01, 50};
        double[] c = {10.01, 50.01};
        assertThat(LandMeasurer.measure(shape(a, b, c)).netArea())
                .isCloseTo(LandMeasurer.measure(shape(c, b, a)).netArea(), within(1e-6));
    }

    @Test
    void acceptsRepeatedPoints() {
        double[] a = {10, 50};
        Result r = LandMeasurer.measure(shape(a, a, new double[] {10.01, 50}, new double[] {10.01, 50.01}));
        assertThat(r.rings().get(0).points().get(0).distanceToNext()).isZero();
        assertThat(r.rings().get(0).points().get(0).bearingToNext()).isNull();
        assertThat(r.netArea()).isPositive();
    }

    @Test
    void convertsUnits() {
        assertThat(AreaUnits.acres(4046.8564224)).isEqualTo(1);
        assertThat(AreaUnits.perches(4046.8564224)).isEqualTo(160);
        assertThat(AreaUnits.squareFeet(4046.8564224)).isCloseTo(43560, within(1e-6));
        assertThat(AreaUnits.hectares(10_000)).isEqualTo(1);
    }

    @Test
    void exportsKeepTheCoordinatesOfTheFile() throws Exception {
        Result r = LandMeasurer.measure(lands("land-parcels.kml").get(1));
        assertThat(LandExportService.csv(r.rings()).lines()).hasSize(1 + 4 + 4 + 3)
                .anyMatch(l -> l.startsWith("1,0,outer,1,6.91,79.864,,"));
        assertThat(LandExportService.geometry(r.rings())).containsEntry("type", "Polygon");
        assertThat((List<?>) LandExportService.geometry(r.rings()).get("coordinates")).hasSize(3);
        assertThat(LandExportService.plain(0.00001)).isEqualTo("0.000010");
    }
}
