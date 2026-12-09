package dev.freshgenerator.core;

import org.junit.jupiter.api.Test;

import static dev.freshgenerator.core.LandBiomeRules.*;
import static org.junit.jupiter.api.Assertions.*;

/** The transitional land biomes (user request 03.12): each where its climate and ground say, never on water, shores or
 * caves, and never under the ground. */
class LandBiomeRulesTest {
    @Test void eachBiomeTakesItsPlace() {
        // A dry plain of a cool zone is a cold steppe, of the warm margin of a desert a semi-desert.
        assertEquals(COLD_STEPPE, classify("minecraft:plains", false, 70, 70, -.2, -.3, 0));
        assertEquals(SEMI_DESERT, classify("minecraft:savanna", false, 70, 70, .5, -.3, 0));
        // The alpine belt of a dry mountain is the arid highlands, of a humid tropical one the paramo.
        assertEquals(ARID_HIGHLANDS, classify("minecraft:meadow", false, 230, 230, .3, -.3, 0));
        assertEquals(PARAMO, classify("minecraft:meadow", false, 230, 230, .5, .3, 0));
        // The montane forest of a humid tropical mountain is a cloud forest, the lowland rainforest stays.
        assertEquals(CLOUD_FOREST, classify("minecraft:jungle", false, 150, 150, .5, .3, 0));
        assertNull(classify("minecraft:jungle", false, 90, 90, .5, .3, 0));
        // A volcano of a temperate zone is a volcanic field; of a cold zone it keeps its snowy biome; at sea it stays sea.
        assertEquals(VOLCANIC_FIELD, classify("minecraft:taiga", false, 120, 120, .1, 0, 1));
        assertNull(classify("minecraft:snowy_taiga", false, 120, 120, -.4, 0, 1));
        assertNull(classify("minecraft:ocean", true, 40, 40, .1, 0, 1));
    }

    /** Audits of c3dd6c0b: islands of dappled forest in the mountain tundra. Broadleaf forests of the temperate column on high
     * ground of the cold column take the cold column's row (the snow line then decides tundra or taiga); low or warm they stay. */
    @Test void broadleafForestsKeepOffHighColdGround() {
        assertEquals("minecraft:snowy_plains", classify("minecraft:dappled_forest", false, 172, 172, -.3, -.2, 0));
        assertEquals("minecraft:snowy_taiga", classify("minecraft:forest", false, 172, 172, -.3, .1, 0));
        assertEquals("minecraft:taiga", classify("minecraft:dark_forest", false, 172, 172, -.3, .3, 0));
        assertNull(classify("minecraft:dappled_forest", false, 120, 120, -.3, -.2, 0), "low ground keeps its forest");
        assertNull(classify("minecraft:dappled_forest", false, 172, 172, .2, -.2, 0), "a warm zone keeps its montane forest");
        assertEquals(TUNDRA, snowLine("minecraft:snowy_plains", 172, false));
        assertTrue(climateSensitive("minecraft:dappled_forest"));
    }

    @Test void waterShoresCavesAndTheUndergroundKeepTheirBiome() {
        for (String keep : new String[]{"minecraft:river", "minecraft:beach", "minecraft:stony_shore", "minecraft:lush_caves", "freshgenerator:ice_caves"})
            assertNull(classify(keep, false, 70, 70, -.2, -.3, 1), keep);
        // Deep under the ground the cave layer answers.
        assertNull(classify("minecraft:plains", false, 20, 70, -.2, -.3, 0));
        // A humid plain and a temperate meadow stay native.
        assertNull(classify("minecraft:plains", false, 70, 70, -.2, .2, 0));
        assertNull(classify("minecraft:meadow", false, 230, 230, .1, 0, 0));
        // A meadow of low hills is no alpine belt; a dry plateau of a desert zone grows no cloud forest (review of 03.12).
        assertNull(classify("minecraft:meadow", false, 110, 110, .3, -.3, 0));
        assertNull(classify("minecraft:savanna_plateau", false, 150, 150, .6, .3, 0));
        assertNull(classify("minecraft:forest", false, 150, 150, .6, .3, 0));
        // The dither of the borders stays small.
        for (int i = 0; i < 1000; i++) {
            assertTrue(Math.abs(ditherM(i * 37, i * 91)) <= 2 * DITHER_M);
            assertTrue(Math.abs(ditherT(i * 53, -i * 17)) <= 2 * DITHER_T);
        }
        // The rules never replace a biome of their own (the layer may run twice on one cell).
        for (String id : BIOMES) assertNull(classify(id, false, 70, 70, .5, -.3, 1), id);
    }

    /** Biome-neighbourhood audit of 379a0822: corrections of the native table and volcanic fields out of deserts. */
    @org.junit.jupiter.api.Test void nativeTableCorrections() {
        assertNull(correct("minecraft:mangrove_swamp", .6, 64, true), "mangroves by the sea stay");
        assertEquals(REREAD, correct("minecraft:mangrove_swamp", .6, 64, false), "mangroves away from the sea");
        assertEquals(MIRE, correct("minecraft:swamp", -.4, 64, true), "swamp in a cold zone: a mire");
        assertEquals(REREAD, correct("minecraft:swamp", -.8, 64, true), "and in the frozen core no bog at all");
        assertEquals(TUNDRA, classify("minecraft:plains", false, 70, 70, -.4, 0, 0), "humid plains at the cold edge");
        assertEquals(COLD_STEPPE, classify("minecraft:plains", false, 70, 70, -.4, -.3, 0), "dry ones stay steppe");
        assertNull(classify("minecraft:plains", false, 70, 70, -.1, 0, 0), "warmer plains stay plains");
        assertNull(classify("minecraft:plains", false, 110, 110, -.34, 0, 0), "the cool zone is no tundra (user 05.12)");
        assertNull(correct("minecraft:swamp", 0, 64, true));
        assertEquals("minecraft:windswept_hills", correct("minecraft:windswept_savanna", .1, 120, true));
        assertNull(correct("minecraft:windswept_savanna", .4, 120, true));
        assertEquals("minecraft:snowy_plains", correct("minecraft:meadow", -.5, 95, true));
        assertNull(correct("minecraft:meadow", -.36, 95, true), "a cool-zone meadow stays (user 05.12: snowy plains beside a cherry grove)");
        assertNull(correct("minecraft:meadow", -.4, 200, true), "the alpine belt keeps its meadow");
        assertNull(classify("minecraft:desert", false, 120, 120, .7, 0, 1), "no volcanic field in the desert zone");
        assertNull(classify("minecraft:savanna", false, 120, 120, .3, -.3, 1), "nor in a dry zone");
    }

    /** Cold steppe against tundra (audit of ef0fbd02): in the cool zone the moisture limit decides as before; at the polar
     * edge a shallow dip under it stays tundra, only a much drier plain is steppe. */
    @Test void coldSteppeNeedsAWarmSummerOrRealDryness() {
        assertEquals(COLD_STEPPE, classify("minecraft:plains", false, 70, 70, -.2, -.20, 0));
        assertEquals(TUNDRA, classify("minecraft:plains", false, 70, 70, -.43, -.18, 0));
        assertEquals(TUNDRA, classify("minecraft:plains", false, 70, 70, -.43, -.24, 0));
        assertEquals(COLD_STEPPE, classify("minecraft:plains", false, 70, 70, -.43, -.35, 0));
        // The limit is continuous in temperature (no seam at TUNDRA_T1).
        assertEquals(STEPPE_M, steppeDry(TUNDRA_T1), 1e-12);
        assertTrue(steppeDry(TUNDRA_T1 - .01) < STEPPE_M && steppeDry(TUNDRA_T1 - .01) > STEPPE_M - .02);
    }

    /** Snowy biomes only where snow lies (audit of d1251369 items 1, 2, 5, 9): the same land without snow under the snow
     * line, ice spikes only on frozen lowland, nothing else touched. */
    @Test void snowyBiomesStandOnlyWhereSnowLies() {
        for (String id : SNOWY) {
            assertTrue(snowy(id), id);
            if (!id.equals("minecraft:ice_spikes")) assertNull(snowLine(id, 180, true), "the cold side keeps " + id);
            String warm = snowLine(id, 180, false);
            assertNotNull(warm, "no snow, no " + id);
            assertFalse(SNOWY.contains(warm), id + " -> " + warm + " is snowless");
        }
        assertEquals("minecraft:taiga", snowLine("minecraft:grove", 175, false));
        assertEquals(TUNDRA, snowLine("minecraft:snowy_slopes", 190, false));
        assertEquals(TUNDRA, snowLine("minecraft:snowy_plains", 140, false));
        assertEquals("minecraft:stony_peaks", snowLine("minecraft:frozen_peaks", 240, false));
        assertNull(snowLine("minecraft:ice_spikes", 70, true), "ice spikes on a frozen plain");
        assertEquals("minecraft:snowy_slopes", snowLine("minecraft:ice_spikes", 180, true), "no ice spikes on a mountain flank");
        assertNull(snowLine("minecraft:taiga", 180, true), "snow on a taiga is weather");
        assertNull(snowLine("minecraft:meadow", 180, false));
    }
}
