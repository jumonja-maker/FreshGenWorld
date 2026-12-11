package dev.freshgenerator.underground;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IceLavaCratersTest {
    @Test void independentRareSitesHaveASealedThermalMarginAcrossCellEdges() {
        int count = 0;
        for (int i = -50; i < 50; i++) for (int j = -50; j < 50; j++) {
            var c = IceLavaCraters.candidate(42L, i, j);
            assertEquals(c, IceLavaCraters.candidate(42L, i, j));
            if (c == null) continue;
            count++;
            assertEquals(i, Math.floorDiv(c.x(), IceLavaCraters.CELL));
            assertEquals(j, Math.floorDiv(c.z(), IceLavaCraters.CELL));
            assertTrue(c.rPool() >= 3.5 && c.rPool() <= 6.5);
            assertTrue(c.y() >= 3 && c.y() <= 9);
            assertTrue(c.rThermal() - c.rPool() >= 13 && c.rThermal() <= 20);
            assertTrue(IceLavaCraters.possibleThermal(42L, c.x() + (int)c.rThermal(), -56, c.z()));
            assertFalse(c.containsThermal(c.x(), c.y()+16, c.z()));
        }
        assertTrue(count > 1450 && count < 1750, "Eligible grid cells: " + count);
    }
}
