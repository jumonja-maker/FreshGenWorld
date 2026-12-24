package dev.freshgenerator.landform;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.hydro.BaseTerrain;
import dev.freshgenerator.core.hydro.HydroInputs;
import org.junit.jupiter.api.Test;

import static dev.freshgenerator.landform.BeachMargins.Cell.*;
import static dev.freshgenerator.landform.BeachMargins.Cover.*;
import static org.junit.jupiter.api.Assertions.*;

class BeachMarginsTest {
    private final GradientNoise noise = new GradientNoise(8101227400064713969L);

    @Test void narrowStripAcrossChunkEdgesNeedsPlainsOnBothSides() {
        BeachMargins.Samples strip = (x, z) -> Math.abs(z) <= 6 ? BEACH : PLAINS;
        BeachMargins.Samples beach = (x, z) -> z < -6 ? WATER : strip.at(x, z);
        for (int x = -17; x <= 16; x++) for (int z = -6; z <= 6; z++) {
            assertEquals(TURF, BeachMargins.cover(strip, noise, x, 63, z));
            assertEquals(SAND, BeachMargins.cover(strip, noise, x, 62, z));
            assertEquals(SAND, BeachMargins.cover(beach, noise, x, 63, z));
        }
        assertEquals(SAND, BeachMargins.cover((x, z) -> BEACH, noise, 0, 63, 0));
        assertEquals(SAND, BeachMargins.cover((x, z) -> OTHER, noise, 0, 63, 0));
    }

    @Test void dryWoodlandEntersInPatchesAndLeavesTheOuterBeachAlone() {
        BeachMargins.Samples edge = (x, z) -> x >= 0 ? WOODLAND : BEACH;
        int coarse = 0;
        for (int z = -128; z < 128; z++) {
            if (BeachMargins.cover(edge, noise, -1, 63, z) == COARSE) coarse++;
            assertEquals(SAND, BeachMargins.cover(edge, noise, -1, 62, z));
            assertEquals(SAND, BeachMargins.cover(edge, noise, -5, 63, z));
        }
        assertTrue(coarse > 64 && coarse < 256);
    }

    @Test void forestSoilFormsPatchesAcrossChunkBoundariesOnDrySeaLevelSand() {
        BeachMargins.Samples edge = (x, z) -> x >= 16 ? FOREST_EDGE : BEACH;
        int coarse = 0, turf = 0, outer = 0, changes = 0;
        BeachMargins.Cover last = null;
        for (int z = -256; z < 256; z++) {
            var inner = BeachMargins.cover(edge, noise, 15, 62, z);
            assertEquals(inner, BeachMargins.cover(edge, noise, 15, 63, z));
            if (inner == COARSE) coarse++;
            if (inner == TURF) turf++;
            if (inner != last) changes++;
            last = inner;
            if (BeachMargins.cover(edge, noise, 13, 62, z) != SAND) outer++;
            assertEquals(SAND, BeachMargins.cover(edge, noise, 11, 62, z));
        }
        assertTrue(coarse > 64 && turf > 32 && coarse + turf < 512);
        assertTrue(outer > 0 && outer < coarse + turf);
        assertTrue(changes < 256);
    }

    @Test void isolatedForestPointDoesNotPullSoilAcrossBeach() {
        BeachMargins.Samples spot = (x, z) -> x == 0 && z == 0 ? FOREST_EDGE : BEACH;
        for (int z = -4; z <= 4; z++) for (int x = -4; x <= 4; x++)
            assertEquals(SAND, BeachMargins.cover(spot, noise, x, 62, z));
    }

    private record Shelf(double low) implements HydroInputs {
        public double height(int x, int z) { return x == 8 && z == 4 ? low : 65; }
        public double continents(int x, int z) { return 0; }
        public double temperature(int x, int z) { return 0; }
        public double moisture(int x, int z) { return 0; }
        public double erosion(int x, int z) { return 0; }
    }

    @Test void shorelineBufferIncludesPartiallyIntersectedTerrainCells() {
        var sea = new BaseTerrain(new Shelf(60));
        assertTrue(BeachMargins.nearWater(sea, -1, 1)); // x=7 is wet, nearest grid point x=8 lies outside
        assertFalse(BeachMargins.nearWater(sea, -2, 1));
        assertFalse(BeachMargins.nearWater(new BaseTerrain(new Shelf(62.1)), 0, 0));
    }

    @Test void lowHillsCanScreenAnInlandPocketButNotAnExposedBeach() {
        var sea = new BaseTerrain(new Shelf(62));
        BeachMargins.Samples pocket = (x, z) -> x == 0 && z == 0 ? BEACH : WINDSWEPT;
        BeachMargins.Samples open = (x, z) -> z == 0 && x > 0 ? (x >= 4 ? WATER : BEACH) : pocket.at(x, z);
        BeachMargins.Samples forest = (x, z) -> x == 0 && z == 0 ? BEACH : FOREST_EDGE;
        assertTrue(BeachMargins.nearWater(sea, 0, 0));
        assertEquals(TURF, BeachMargins.cover(pocket, noise, 0, 62, 0, sea));
        assertEquals(SAND, BeachMargins.cover(open, noise, 0, 62, 0, sea));
        assertEquals(SAND, BeachMargins.cover(forest, noise, 0, 62, 0, sea));
        assertEquals(SAND, BeachMargins.cover(pocket, noise, 0, 63, 0, sea));
    }

    @Test void immediateShoreSurvivesBetweenBearings() {
        var sea = new BaseTerrain(new Shelf(62));
        assertTrue(BeachMargins.atWaterline(sea, 5, 4));
        assertTrue(BeachMargins.atWaterline(sea, 6, 2));
        assertFalse(BeachMargins.atWaterline(sea, 5, 3));
        assertEquals(SAND, BeachMargins.cover((x, z) -> WINDSWEPT, noise, 6, 62, 2, sea));
    }
}
