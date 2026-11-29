package dev.freshgenerator.ocean;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MonumentFloorTest {
    @Test void aFlatFloorTakesTheBuildingOneBlockIn() {
        assertEquals(-21 - MonumentFloor.NATIVE_BASE, MonumentFloor.offset(new int[]{-20, -20, -20, -20, -20, -20, -20, -20, -20}, -112));
    }

    @Test void aSlopeIsCutAtMostAFewBlocksTheRestStandsOnAPlinth() {
        int[] slope = {-20, -20, -20, -20, -20, -10, -5, 0, 2};
        int base = MonumentFloor.offset(slope, -112) + MonumentFloor.NATIVE_BASE;
        assertEquals(2 - 1 - MonumentFloor.MAX_CUT, base, "highest floor cut by MAX_CUT at most");
        for (int f : slope) assertTrue(f - 1 - base <= MonumentFloor.MAX_CUT);
    }

    @Test void neverRaisedAndNeverBelowTheWorld() {
        assertEquals(0, MonumentFloor.offset(new int[]{50, 50, 50, 50, 50, 50, 50, 50, 50}, -64));
        assertEquals(-64 + 16 - MonumentFloor.NATIVE_BASE, MonumentFloor.offset(new int[]{-90, -90, -90, -90, -90, -90, -90, -90, -90}, -64));
    }
}
