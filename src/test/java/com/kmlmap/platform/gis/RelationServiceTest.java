package com.kmlmap.platform.gis;

import com.kmlmap.platform.core.GeoJson;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RelationServiceTest {

    private static Geometry ring(double... xy) {
        Coordinate[] c = new Coordinate[xy.length / 2];
        for (int i = 0; i < c.length; i++) {
            c[i] = new Coordinate(xy[2 * i], xy[2 * i + 1]);
        }
        return GeoJson.FACTORY.createPolygon(c).getBoundary();
    }

    private static final Geometry LAND = ring(0, 0, 100, 0, 100, 80, 0, 80, 0, 0);

    @Test
    void sharedBoundaryEndsAtTheCorners() {
        assertEquals(80, RelationService.alongside(LAND, ring(100, 0, 180, 0, 180, 80, 100, 80, 100, 0), 0.5).getLength(), 1e-9);
    }

    @Test
    void neighbourWithOtherPointsAndASmallGapStillShares() {
        assertEquals(40, RelationService.alongside(LAND, ring(100.3, 20, 180, 20, 180, 60, 100.3, 60, 100.2, 45, 100.3, 20), 0.5).getLength(), 0.01);
    }

    @Test
    void crossingAndTouchingInACornerShareNothing() {
        assertTrue(RelationService.alongside(LAND, ring(60, 60, 140, 60, 140, 140, 60, 140, 60, 60), 0.5).isEmpty());
        assertTrue(RelationService.alongside(LAND, ring(100, 80, 180, 80, 180, 160, 100, 160, 100, 80), 0.5).getLength() < 0.5);
    }

    @Test
    void directionIsACompassPoint() {
        assertEquals("NE", RelationService.direction(new Coordinate(0, 0), new Coordinate(5, 5)));
        assertEquals("N", RelationService.direction(new Coordinate(0, 0), new Coordinate(-0.1, 5)));
        assertEquals("W", RelationService.direction(new Coordinate(0, 0), new Coordinate(-5, 0)));
    }
}
