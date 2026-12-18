package dev.freshgenerator.landform;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.landform.SurfaceDebris.Context;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static net.minecraft.world.level.block.Blocks.*;
import static org.junit.jupiter.api.Assertions.*;

class MirePoolsTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @Test void onlyFaceConnectedCellsAtTheLevelOfACoreSurvive() {
        int[] height = new int[256];
        Arrays.fill(height, 65);
        boolean[] mask = new boolean[256];
        int a = 2 * 16 + 3;
        int b = 11 * 16 + 12;
        for (int i : new int[]{a, a + 1, a + 16, a + 17, a + 18, a + 19, b, b + 1, b + 16, b + 17}) {
            mask[i] = true;
            if (i >= b) height[i] = 68;
        }
        boolean[] expected = mask.clone();
        mask[a + 20] = true;
        height[a + 20] = 66; // adjacent but too high
        mask[a + 36] = true; // diagonal only, cannot join through the higher cell
        mask[a + 70] = true;
        for (int x = 1; x <= 14; x++) mask[8 * 16 + x] = true;
        assertArrayEquals(expected, Context.connectedPools(mask, height));
        height[a + 17] = 64;
        for (int i = 0; i < b; i++) expected[i] = false;
        assertArrayEquals(expected, Context.connectedPools(mask, height));
    }

    @Test void largePoolKeepsItsWholeOutlineAndDryRim() {
        boolean[] mask = new boolean[256];
        for (int x = 1; x < 15; x++) for (int z = 1; z < 15; z++) mask[z * 16 + x] = true;
        assertArrayEquals(mask, Context.connectedPools(mask, new int[256]));
    }

    @Test void stablePeatAndRockAreRequiredAtTheBedAndSides() {
        for (Block block : new Block[]{WATER, LAVA, ROOTED_DIRT, GRAVEL, SAND, AIR, SPRUCE_LOG,
                SPRUCE_LEAVES, SNOW_BLOCK, SHORT_GRASS, STONE_SLAB, OAK_PLANKS, DIRT_PATH}) {
            assertFalse(Context.bogBank(block.defaultBlockState()), block::toString);
        }
        for (Block block : new Block[]{MUD, PALE_MOSS_BLOCK, MOSS_BLOCK, GRASS_BLOCK, CLAY, STONE, DIRT})
            assertTrue(Context.bogBank(block.defaultBlockState()), block::toString);
    }

    @Test void existingWaterAndItsBankAreReservedForDrainage() {
        HydroField.Column c = new HydroField.Column();
        c.terrain = 63;
        assertTrue(Context.outsideDrainage(c));
        for (int kind : new int[]{HydroField.LAKE, HydroField.RIVER, HydroField.POOL}) {
            c.kind = kind;
            c.water = 63;
            c.wetDistance = Double.POSITIVE_INFINITY;
            assertFalse(Context.outsideDrainage(c));
            c.water = 62;
            c.wetDistance = 2;
            assertFalse(Context.outsideDrainage(c));
        }
    }

    @Test void floodedMaskIsExactlyTheUnionOfCompleteTwoByTwoPatchesEvenAcrossChunkEdges() {
        int retained = 0, removed = 0, crossing = 0;
        for (long seed : new long[]{42L, 8392047162519L, 6029184735128L, 8605871460711074316L}) {
            GradientNoise noise = new GradientNoise(seed ^ 0x7461_6c75_73L);
            boolean[][] wet = new boolean[98][98], core = new boolean[98][98];
            for (int i = 0; i < 98; i++) for (int j = 0; j < 98; j++)
                wet[i][j] = noise.fractal(i - 49 + 2000, j - 49 - 700, 9, 2) > Context.FLOODED_POOL;
            for (int i = 1; i < 98; i++) for (int j = 1; j < 98; j++) {
                if (wet[i][j] && wet[i - 1][j] && wet[i][j - 1] && wet[i - 1][j - 1]) {
                    core[i][j] = core[i - 1][j] = core[i][j - 1] = core[i - 1][j - 1] = true;
                    if ((i - 49) % 16 == 0 || (j - 49) % 16 == 0) crossing++;
                }
            }
            for (int i = 1; i < 97; i++) for (int j = 1; j < 97; j++) {
                assertEquals(core[i][j], Context.keepFloodedWater(noise, i - 49, j - 49));
                if (core[i][j]) retained++;
                else if (wet[i][j]) removed++;
            }
        }
        assertTrue(crossing > 0 && removed > 0 && retained > removed);
    }
}
