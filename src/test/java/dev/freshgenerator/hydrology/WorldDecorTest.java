package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.LandBiomeRules;
import dev.freshgenerator.core.hydro.HydroClimate;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroInputs;
import dev.freshgenerator.core.hydro.HydroModel;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Contract and determinism tests for world micro-decorations (WaterCoastDecor, BiomeMicroDecor,
 * DecorClearance) and their HydroField query helpers. */
final class WorldDecorTest {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void leafLitterSkipsBiomesWithNativeLitterAndCoversMissingDeciduousBiomes() {
        // Biomes that already have dense native MC 26.4 leaf_litter must not be doubled up.
        assertFalse(BiomeMicroDecor.isDeciduousLitterForest("minecraft:forest"));
        assertFalse(BiomeMicroDecor.isDeciduousLitterForest("minecraft:dark_forest"));
        assertFalse(BiomeMicroDecor.isDeciduousLitterForest("minecraft:dappled_forest"));
        assertFalse(BiomeMicroDecor.isDeciduousLitterForest(LandBiomeRules.MONSOON_FOREST));
        assertFalse(BiomeMicroDecor.isDeciduousLitterForest(LandBiomeRules.DRY_WOODLAND));
        assertFalse(BiomeMicroDecor.isDeciduousLitterForest(LandBiomeRules.CLOUD_FOREST));
        assertFalse(BiomeMicroDecor.isDeciduousLitterForest("minecraft:taiga"));
        // Deciduous biomes without native leaf_litter receive canopy-driven litter.
        assertTrue(BiomeMicroDecor.isDeciduousLitterForest("minecraft:birch_forest"));
        assertTrue(BiomeMicroDecor.isDeciduousLitterForest("minecraft:old_growth_birch_forest"));
        assertTrue(BiomeMicroDecor.isDeciduousLitterForest("minecraft:flower_forest"));
        assertTrue(BiomeMicroDecor.isDeciduousLitterForest("minecraft:cherry_grove"));
        // Damp/old-growth forests receive shaded shelf_mushroom.
        assertTrue(BiomeMicroDecor.isDampMushroomForest("minecraft:dark_forest"));
        assertTrue(BiomeMicroDecor.isDampMushroomForest("minecraft:old_growth_spruce_taiga"));
        assertTrue(BiomeMicroDecor.isDampMushroomForest(LandBiomeRules.CLOUD_FOREST));
        assertFalse(BiomeMicroDecor.isDampMushroomForest("minecraft:desert"));
    }

    @Test void clearanceBlockClassifiersKeepNaturalAndArtificialDisjoint() {
        assertTrue(DecorClearance.isNaturalGround(Blocks.GRASS_BLOCK.defaultBlockState()));
        assertTrue(DecorClearance.isNaturalGround(Blocks.SAND.defaultBlockState()));
        assertTrue(DecorClearance.isNaturalGround(Blocks.STONE.defaultBlockState()));
        assertFalse(DecorClearance.isNaturalGround(Blocks.OAK_PLANKS.defaultBlockState()));
        assertFalse(DecorClearance.isNaturalGround(Blocks.DIRT_PATH.defaultBlockState()));

        assertTrue(DecorClearance.isArtificial(Blocks.DIRT_PATH.defaultBlockState()));
        assertTrue(DecorClearance.isArtificial(Blocks.FARMLAND.defaultBlockState()));
        assertTrue(DecorClearance.isArtificial(Blocks.SMOOTH_SANDSTONE.defaultBlockState()));
        assertTrue(DecorClearance.isArtificial(Blocks.CHEST.defaultBlockState()));
        assertTrue(DecorClearance.isArtificial(Blocks.TORCH.defaultBlockState()));
        assertFalse(DecorClearance.isArtificial(Blocks.GRASS_BLOCK.defaultBlockState()));
        assertFalse(DecorClearance.isArtificial(Blocks.STONE.defaultBlockState()));

        for (double u : new double[]{0.0, 0.25, 0.5, 0.75, 0.999}) {
            Direction d = DecorClearance.horizontalDir(u);
            assertTrue(d.getAxis().isHorizontal());
        }
    }

    @Test void headwaterAndPlungePoolQueriesArePureAndValidOnBoundedIsland() {
        // Bounded humid highland island with a sharp mid-slope escarpment so rivers start as headwaters and drop in waterfalls.
        HydroInputs inputs = new HydroInputs() {
            @Override public double height(int x, int z) {
                double r = Math.hypot(x, z);
                double base = 63.0 + 115.0 * Math.pow(Math.max(0.0, 1.0 - r / 1400.0), 1.15) - 25.0 * Math.max(0.0, r / 1400.0 - 1.0);
                // Crisp circular cliff step around radius 520..540 creates real waterfall plunge pools.
                if (r > 520.0) base -= 16.0 * Math.min(1.0, (r - 520.0) / 14.0);
                return base + 4.0 * Math.sin(x * 0.015) * Math.cos(z * 0.015);
            }
            @Override public double continents(int x, int z) { return 0.40 - 0.65 * Math.hypot(x, z) / 1400.0; }
            @Override public double temperature(int x, int z) { return 0.25; }
            @Override public double moisture(int x, int z) { return 0.60; }
            @Override public double erosion(int x, int z) { return 0.0; }
        };
        HydroField field = new HydroField(new HydroModel(inputs, 20261211L));
        int foundHeads = 0, foundPools = 0;
        for (int cz = -640; cz <= 640; cz += 32) for (int cx = -640; cx <= 640; cx += 32) {
            List<double[]> heads = field.headwatersNearChunk(cx, cz);
            List<double[]> headsAgain = field.headwatersNearChunk(cx, cz);
            assertEquals(heads.size(), headsAgain.size());
            for (double[] h : heads) {
                assertEquals(6, h.length);
                assertEquals(1.0, Math.hypot(h[3], h[4]), 1e-6, "headwater uphill direction must be unit length");
                assertTrue(Double.isFinite(h[5]) && h[5] >= 0.0);
                foundHeads++;
            }
            List<double[]> pools = field.plungePoolsNearChunk(cx, cz);
            for (double[] p : pools) {
                assertEquals(5, p.length);
                assertTrue(p[2] > 0, "plunge pool radius must be positive");
                assertTrue(p[4] > p[3], "fall lip must stand above plunge pool water");
                foundPools++;
            }
        }
        assertTrue(foundHeads > 0, "expected wet headwaters on humid bounded island");
        assertTrue(foundPools > 0, "expected waterfall plunge pools at escarpment");
    }

    @Test void playaRimDistanceIsContinuousAcrossQueryTileBorder() {
        // Bounded arid island with a closed endorheic depression straddling x = 128 (the 128-block HydroField tile border).
        HydroInputs aridIsland = new HydroInputs() {
            @Override public double height(int x, int z) {
                double r = Math.hypot(x - 128.0, z - 64.0);
                double island = 63.0 + 70.0 * Math.pow(Math.max(0.0, 1.0 - r / 1600.0), 1.1) - 25.0 * Math.max(0.0, r / 1600.0 - 1.0);
                double pit = 28.0 * Math.exp(-(r * r) / (2.0 * 110.0 * 110.0));
                return island - pit;
            }
            @Override public double continents(int x, int z) { return 0.45 - 0.70 * Math.hypot(x - 128.0, z - 64.0) / 1600.0; }
            @Override public double temperature(int x, int z) { return 0.85; }
            @Override public double moisture(int x, int z) { return -0.75; }
            @Override public double erosion(int x, int z) { return 0.2; }
        };
        HydroField field = new HydroField(new HydroModel(aridIsland, 424242L));
        HydroField.Column c = new HydroField.Column();
        field.column(128, 64, c);
        assertEquals(HydroClimate.Setting.DESERT, field.model().setting(HydroModel.nodeAt(128, 64)));
        assertTrue(c.playa != HydroModel.NO_WATER, "arid closed pit should form a salt-flat playa");
        assertTrue(field.playaNearChunk(112, 64));
        assertTrue(field.playaNearChunk(128, 64));
        // Crossing the 128-block tile border x=127 <-> x=128 must keep playaDistance continuous (no tile-edge jump).
        for (int x = 60; x <= 196; x++) {
            double d0 = field.playaDistance(x, 64);
            double d1 = field.playaDistance(x + 1, 64);
            if (Double.isFinite(d0) && Double.isFinite(d1)) {
                assertTrue(Math.abs(d1 - d0) <= 1.25, "playaDistance jumped across x=" + x + ": " + d0 + " -> " + d1);
            }
        }
    }
}
