package dev.freshgenerator.core;

import dev.freshgenerator.pack.ClimateShapeCompiler;
import dev.freshgenerator.pack.LandscapeBiomeCompiler;
import dev.freshgenerator.pack.SnowMassifCompiler;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The snow line (user request 05.12): the climate graph's altitude cooling and belts, snow by zone temperature and
 * height, not by biome. */
class SnowLineTest {
    /** The snow line reads the same cooling and belts as the biome choice: a change there must reach it too. */
    @Test void constantsFollowTheClimateGraph() {
        assertEquals(LandscapeBiomeCompiler.COOLING_START, SnowLine.COOLING_START);
        assertEquals(LandscapeBiomeCompiler.COOLING_END, SnowLine.COOLING_END);
        assertEquals(LandscapeBiomeCompiler.MAX_COOLING, SnowLine.MAX_COOLING);
        assertEquals(ClimateShapeCompiler.HOT_T0, SnowLine.HOT_T0);
        assertEquals(ClimateShapeCompiler.HOT_T1, SnowLine.HOT_T1);
        assertEquals(ClimateShapeCompiler.HOT_RELIEF, SnowLine.HOT_RELIEF);
        assertArrayEquals(SnowMassifCompiler.BELT_OFFSET, SnowLine.BELT_OFFSET);
        assertEquals(SnowMassifCompiler.T_FROZEN, SnowLine.T_FROZEN);
        assertEquals(SnowMassifCompiler.T_COLD, SnowLine.T_COLD);
        assertEquals(SnowMassifCompiler.BELT_SLOPE, SnowLine.RISE_LOW);
    }

    /** Places of every zone, on every column of a 64-block square (the band of patches is narrow in temperature). */
    @Test void snowByZoneAndHeight() {
        for (int x = 0; x < 64; x += 3) for (int z = 0; z < 64; z += 5) {
            assertTrue(SnowLine.cold(-.60, x, 70, z), "polar lowland");
            assertFalse(SnowLine.cold(-.34, x, 120, z), "cool zone, the user's tundra strip at Y119 (05.12)");
            assertFalse(SnowLine.cold(-.36, x, 100, z), "cool zone, the meadow by the cherry grove at Y100");
            assertTrue(SnowLine.cold(-.30, x, 185, z), "cool zone summit: the snowy conifer belt");
            assertFalse(SnowLine.cold(-.37, x, 140, z), "cool zone hills (audit of 971f0377: caps at Y135-162)");
            assertFalse(SnowLine.cold(0, x, 195, z), "temperate treeline");
            assertFalse(SnowLine.cold(0, x, 150, z), "temperate hills");
            assertTrue(SnowLine.cold(0, x, 230, z), "temperate peaks");
            assertFalse(SnowLine.cold(.40, x, 319, z), "warm mountains: bare stony peaks");
            assertFalse(SnowLine.cold(Double.NaN, x, 300, z), "unknown climate: not decided here");
        }
    }

    /** Snow never stops higher up a column: the cooling grows with height and the threshold rises with it. */
    @Test void snowLiesAboveItsLine() {
        for (double t = -.7; t <= .8; t += .01) for (int x = 0; x < 48; x += 7) {
            boolean seen = false;
            for (int y = -64; y <= 320; y++) {
                boolean c = SnowLine.cold(t, x, y, 3 * x);
                if (seen) assertTrue(c, "t " + t + " y " + y);
                seen |= c;
            }
        }
    }

    /** The cell value at its corners and halfway; the band noise stays in [-1, 1]. */
    @Test void cornersAndPatches() {
        assertEquals(1, SnowLine.bilinear(1, 2, 3, 4, 32, -16), 1e-12);
        assertEquals(2.5, SnowLine.bilinear(1, 2, 3, 4, 8, 8), 1e-12);
        for (int x = -500; x < 500; x += 7) for (int z = -500; z < 500; z += 11) {
            double p = SnowLine.patch(x, z);
            assertTrue(p >= -1 && p <= 1);
        }
    }
}
