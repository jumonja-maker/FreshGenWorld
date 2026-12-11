package dev.freshgenerator.village;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VillageWaterContainTest {
    @Test void eligibleTemplatesCoverAllVillageSetsExceptFountain() {
        assertTrue(VillageWaterContain.eligibleTemplate("minecraft:village/savanna/streets/straight_06"));
        assertTrue(VillageWaterContain.eligibleTemplate("minecraft:village/savanna/houses/savanna_large_farm_2"));
        assertTrue(VillageWaterContain.eligibleTemplate("minecraft:village/common/well_bottom"));
        assertTrue(VillageWaterContain.eligibleTemplate("minecraft:village/desert/houses/desert_farm_1"));
        assertTrue(VillageWaterContain.eligibleTemplate("minecraft:village/plains/houses/plains_large_farm_1"));
        assertTrue(VillageWaterContain.eligibleTemplate("minecraft:village/taiga/houses/taiga_small_farm_1"));
        assertTrue(VillageWaterContain.eligibleTemplate("minecraft:village/snowy/houses/snowy_farm_1"));
        assertFalse(VillageWaterContain.eligibleTemplate("minecraft:village/plains/town_centers/plains_fountain_01"));
        assertFalse(VillageWaterContain.eligibleTemplate("minecraft:village/plains/zombie/town_centers/plains_fountain_01"));
        assertFalse(VillageWaterContain.eligibleTemplate("minecraft:pillager_outpost/watchtower"));
        assertFalse(VillageWaterContain.eligibleTemplate(null));
    }

    @Test void hillsideFarmWaterSinksIntoEnclosedPocketOrPlugsWhenSteep() {
        // Enclosed source stays untouched.
        assertEquals(0, VillageWaterContain.planAction(false, false, 2, d -> true, d -> true, d -> true));
        // Seed -489308935095465807 X-818 Y94 Z-860: west farmland is 1 block lower -> sink 1 into dirt pocket.
        assertEquals(1, VillageWaterContain.planAction(true, false, 2, d -> true, d -> d == 1, d -> true));
        // Two-block hillside drop: d=1 still open, d=2 enclosed -> sink 2.
        assertEquals(2, VillageWaterContain.planAction(true, false, 2, d -> true, d -> d == 2, d -> true));
        // Steep 3+ block drop: neither d=1 nor d=2 enclosed -> plug with retaining block (-1).
        assertEquals(-1, VillageWaterContain.planAction(true, false, 2, d -> true, d -> false, d -> true));
        // Non-sinkable block below (e.g. wood floor / chest) stops sinking -> plug (-1).
        assertEquals(-1, VillageWaterContain.planAction(true, false, 2, d -> false, d -> true, d -> true));
        // Multi-block deep well column with water above never sinks mid-column -> plug exposed side cell (-1).
        assertEquals(-1, VillageWaterContain.planAction(true, true, 2, d -> true, d -> true, d -> true));
        // Unanchorable floor below target pocket refuses sinking -> plug (-1).
        assertEquals(-1, VillageWaterContain.planAction(true, false, 2, d -> true, d -> true, d -> false));
    }

    @Test void floorAnchorSealsOverhangsAndRefusesBottomlessOrLavaVoids() {
        // Already solid immediately below -> 0 blocks to fill.
        assertEquals(0, VillageWaterContain.floorAnchorDepth(64, d -> d == 1, d -> true));
        // 3 blocks of air over solid rock -> fill 3 blocks.
        assertEquals(3, VillageWaterContain.floorAnchorDepth(64, d -> d == 4, d -> d < 4));
        // Lava at depth 2 -> unanchorable (-1), water column will be sealed instead of pouring into lava.
        assertEquals(-1, VillageWaterContain.floorAnchorDepth(64, d -> d == 5, d -> d != 2));
        // Bottomless cave deeper than MAX_ANCHOR_DEPTH -> unanchorable (-1).
        assertEquals(-1, VillageWaterContain.floorAnchorDepth(64, d -> false, d -> true));
    }
}
