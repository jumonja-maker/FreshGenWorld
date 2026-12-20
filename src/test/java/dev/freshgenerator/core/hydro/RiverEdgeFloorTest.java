package dev.freshgenerator.core.hydro;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RiverEdgeFloorTest {
    @Test void diagonalRiffleKeepsItsConnectingCell() {
        double wall = 31.94925308227539 - 4 * 2.9550815445894605;
        double bed = 19.01397287820485;
        assertTrue(Math.max(bed, wall) > 20);
        double cut = HydroField.riverEdgeFloor(wall, 20, .16684834347755104);
        assertTrue(Math.max(bed, cut) < 20);
        assertEquals(1, Math.floor(wall) - Math.floor(cut));
        assertEquals(wall, HydroField.riverEdgeFloor(wall, 20, 1.453));
    }

    @Test void noExtraWallCutOrChannelDeepening() {
        for (int y : new int[]{-80, 0, 20, 63, 180}) {
            for (double delta : new double[]{-5, -.5, 0, 1, 1.01, 22})
                assertEquals(y + delta, HydroField.riverEdgeFloor(y + delta, y, .1));
            for (double delta : new double[]{.01, .5, .99}) {
                double limit = y + delta;
                double cut = HydroField.riverEdgeFloor(limit, y, .707);
                assertTrue(cut < y && cut >= limit - 1);
                assertEquals(limit, HydroField.riverEdgeFloor(limit, y, .708));
            }
        }
    }
}
