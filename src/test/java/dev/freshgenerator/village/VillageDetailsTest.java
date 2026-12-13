package dev.freshgenerator.village;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VillageDetailsTest {
    @Test void onlyApprovedUpgradesReceiveGuardsAndNativeTemplatesCountOnce() {
        for (int nativeCount : new int[]{0, 1}) {
            assertEquals(0, VillageDetails.additionalGuards(0, nativeCount));
            assertEquals(2, nativeCount + VillageDetails.additionalGuards(1, nativeCount));
            assertEquals(3, nativeCount + VillageDetails.additionalGuards(2, nativeCount));
            assertEquals(0, VillageDetails.additionalGuards(3, nativeCount));
        }
        assertEquals(0, VillageDetails.additionalGuards(1, 2));
        assertEquals(0, VillageDetails.additionalGuards(2, 4));
    }

    @Test void ordinaryLightsAreUnchangedAndOnlySomeMediumHousesAreConverted() {
        String house = "village/plains/houses/plains_small_house_1";
        String square = "village/plains/town_centers/plains_meeting_point_1";
        String lamp = "village/taiga/taiga_lamp_post_1";
        assertFalse(VillageDetails.relight(1, "village/savanna/streets/straight_02", 0, 0));
        assertFalse(VillageDetails.relight(2, "village/plains/villagers/baby", 0, 0));
        int medium = 0;
        for (int x = -160; x <= 160; x++) {
            int z = 0;
            assertFalse(VillageDetails.relight(0, house, x, z));
            assertFalse(VillageDetails.relight(0, square, x, z));
            assertFalse(VillageDetails.relight(0, lamp, x, z));
            assertTrue(VillageDetails.relight(1, square, x, z));
            assertTrue(VillageDetails.relight(1, lamp, x, z));
            assertTrue(VillageDetails.relight(2, house, x, z));
            assertTrue(VillageDetails.relight(2, square, x, z));
            assertTrue(VillageDetails.relight(2, lamp, x, z));
            boolean converted = VillageDetails.relight(1, house, x, z);
            if (converted) medium++;
            assertEquals(converted, VillageDetails.relight(1, house, x, z));
        }
        assertEquals(55, medium);
        assertFalse(VillageDetails.relight(1, house, -20, -20));
        assertTrue(VillageDetails.relight(1, house, 12, 16));
    }
}
