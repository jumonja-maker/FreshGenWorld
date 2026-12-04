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
        assertEquals(REREAD, correct("minecraft:swamp", -.4, 64, true), "swamp in a cold zone");
        assertNull(correct("minecraft:swamp", 0, 64, true));
        assertEquals("minecraft:windswept_hills", correct("minecraft:windswept_savanna", .1, 120, true));
        assertNull(correct("minecraft:windswept_savanna", .4, 120, true));
        assertEquals("minecraft:snowy_plains", correct("minecraft:meadow", -.4, 95, true));
        assertNull(correct("minecraft:meadow", -.4, 200, true), "the alpine belt keeps its meadow");
        assertNull(classify("minecraft:desert", false, 120, 120, .7, 0, 1), "no volcanic field in the desert zone");
        assertNull(classify("minecraft:savanna", false, 120, 120, .3, -.3, 1), "nor in a dry zone");
    }
}
