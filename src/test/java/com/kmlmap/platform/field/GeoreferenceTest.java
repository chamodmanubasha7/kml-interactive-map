package com.kmlmap.platform.field;

import com.kmlmap.exception.ApiException;
import com.kmlmap.platform.field.Georeference.ControlPoint;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GeoreferenceTest {

    /** A page of 1000 x 1000 pixels that covers 0.001 degrees at the equator, north up. */
    private static ControlPoint at(double x, double y) {
        return new ControlPoint(x, y, 0.001 * (1 - y), 80 + 0.001 * x);
    }

    @Test
    void twoPointsGiveAPlacementButNoErrorEstimate() {
        Georeference.Fit fit = Georeference.fit(List.of(at(0.1, 0.1), at(0.9, 0.8)), 1000, 1000);
        assertNull(fit.rmsError());
        assertEquals(0.1113, fit.placement().metresPerPixel(), 0.0005);
        assertArrayEquals(new double[] {0.001, 80}, fit.placement().corners().get(0), 1e-7);
    }

    @Test
    void oneWrongPointShowsInTheError() {
        assertTrue(Georeference.fit(List.of(at(0, 0), at(1, 0), at(1, 1), at(0, 1)), 1000, 1000).rmsError() < 0.01);
        assertTrue(Georeference.fit(List.of(at(0, 0), at(1, 0), at(1, 1), new ControlPoint(0, 1, 0.0002, 80)), 1000, 1000).rmsError() > 3);
    }

    @Test
    void pointsOnTheSamePlaceOrOneLineAreRefused() {
        assertThrows(ApiException.class, () -> Georeference.fit(List.of(at(0.5, 0.5)), 1000, 1000));
        assertThrows(ApiException.class, () -> Georeference.fit(List.of(at(0.5, 0.5), at(0.5, 0.5)), 1000, 1000));
        assertThrows(ApiException.class, () -> Georeference.fit(List.of(at(0.1, 0.1), at(0.5, 0.5), at(0.9, 0.9)), 1000, 1000));
    }
}
