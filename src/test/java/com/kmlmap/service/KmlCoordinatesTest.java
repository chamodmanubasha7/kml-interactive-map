package com.kmlmap.service;

import org.junit.jupiter.api.Test;

import static com.kmlmap.service.KmlCoordinates.isUsable;
import static com.kmlmap.service.KmlCoordinates.parseFloat;
import static com.kmlmap.service.KmlCoordinates.parseTrackCoordinate;
import static org.assertj.core.api.Assertions.assertThat;

/** The server must read numbers exactly like JavaScript's Number.parseFloat (used by toGeoJSON). */
class KmlCoordinatesTest {

    @Test
    void parsesNumbersLikeJavaScript() {
        assertThat(parseFloat("81.1148728")).isEqualTo(81.1148728);
        assertThat(parseFloat("-0.5e2")).isEqualTo(-50.0);
        assertThat(parseFloat("1.5.3")).isEqualTo(1.5);
        assertThat(parseFloat("8.181.2")).isEqualTo(8.181);
        assertThat(parseFloat(".5")).isEqualTo(0.5);
        assertThat(parseFloat("5.")).isEqualTo(5.0);
        assertThat(parseFloat("+3")).isEqualTo(3.0);
        assertThat(parseFloat("1e")).isEqualTo(1.0);
        assertThat(parseFloat("1e+")).isEqualTo(1.0);
        assertThat(parseFloat("2E3x")).isEqualTo(2000.0);
        assertThat(parseFloat("  7")).isEqualTo(7.0);
        assertThat(parseFloat("\u00A07")).isEqualTo(7.0);
        assertThat(parseFloat("0x10")).isEqualTo(0.0);
        assertThat(parseFloat("1_000")).isEqualTo(1.0);
        assertThat(parseFloat("Infinity")).isEqualTo(Double.POSITIVE_INFINITY);
        assertThat(parseFloat("-Infinity")).isEqualTo(Double.NEGATIVE_INFINITY);
    }

    @Test
    void returnsNaNWhenThereIsNoNumber() {
        assertThat(parseFloat("")).isNaN();
        assertThat(parseFloat("abc")).isNaN();
        assertThat(parseFloat("-")).isNaN();
        assertThat(parseFloat(".")).isNaN();
        assertThat(parseFloat("infinity")).isNaN();
        assertThat(parseFloat("NaN")).isNaN();
    }

    @Test
    void acceptsOnlyCoordinatesInsideTheValidRange() {
        assertThat(isUsable(180, 90)).isTrue();
        assertThat(isUsable(-180, -90)).isTrue();
        assertThat(isUsable(81.1148728, 8.1165728)).isTrue();
        assertThat(isUsable(180.0001, 0)).isFalse();
        assertThat(isUsable(0, -90.0001)).isFalse();
        assertThat(isUsable(Double.NaN, 0)).isFalse();
        assertThat(isUsable(0, Double.POSITIVE_INFINITY)).isFalse();
    }

    @Test
    void readsTrackCoordinatesLikeToGeoJson() {
        assertThat(parseTrackCoordinate("-0.1246 51.5007 5")).containsExactly(-0.1246, 51.5007, 5.0);
        double[] withLeadingSpaces = parseTrackCoordinate("  -0.1246 51.5007");
        assertThat(withLeadingSpaces).hasSize(4);
        assertThat(withLeadingSpaces[0]).isNaN();
        assertThat(parseTrackCoordinate("")).hasSize(1);
    }
}
