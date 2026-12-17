package dev.freshgenerator.village;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VillageDetailsTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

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

    @Test void passableAllowsCarpetsAtFeetAndNonHazardousFloraOnly() {
        var pos = BlockPos.ZERO;
        var level = EmptyBlockGetter.INSTANCE;
        Block redCarpet = BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace("red_carpet"));
        assertNotSame(Blocks.AIR, redCarpet);
        assertTrue(VillageDetails.passable(level, pos, Blocks.AIR.defaultBlockState(), true));
        assertTrue(VillageDetails.passable(level, pos, redCarpet.defaultBlockState(), true));
        assertFalse(VillageDetails.passable(level, pos, redCarpet.defaultBlockState(), false));
        assertTrue(VillageDetails.passable(level, pos, Blocks.SHORT_GRASS.defaultBlockState(), true));
        assertTrue(VillageDetails.passable(level, pos, Blocks.FERN.defaultBlockState(), true));
        assertTrue(VillageDetails.passable(level, pos, Blocks.WILDFLOWERS.defaultBlockState(), true));
        assertTrue(VillageDetails.passable(level, pos, Blocks.LEAF_LITTER.defaultBlockState(), true));
        assertFalse(VillageDetails.passable(level, pos, Blocks.COBWEB.defaultBlockState(), true));
        assertFalse(VillageDetails.passable(level, pos, Blocks.SWEET_BERRY_BUSH.defaultBlockState(), true));
        assertFalse(VillageDetails.passable(level, pos, Blocks.WATER.defaultBlockState(), true));
        assertFalse(VillageDetails.passable(level, pos, Blocks.FIRE.defaultBlockState(), true));
        assertFalse(VillageDetails.passable(level, pos, Blocks.OAK_FENCE.defaultBlockState(), true));
    }
}
