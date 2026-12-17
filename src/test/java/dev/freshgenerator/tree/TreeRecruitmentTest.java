package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeGrowthSolver;
import dev.freshgenerator.core.tree.TreeSiteForces;
import dev.freshgenerator.core.tree.TreeSpecies;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TreeRecruitmentTest {
    // Random seeds retained so changes to the growth rules can be compared on the same sites.
    private static final long[] SEEDS = {
            3356895690568758300L, -345699908389620984L, -4299529296782228965L, 387190023412918913L,
            8548820138661043081L, -986762683125835576L, -8244486854634817874L, 5041080222041874507L,
            -1560946042152620291L, -4209107399276202611L
    };

    @Test void noJuvenileCanBePermanentlyBlockedByWaterAlone() {
        for (var species : TreeSpecies.values()) {
            double dry = LiveTreeGrowthRuntime.growthChance(species, 0);
            double normal = LiveTreeGrowthRuntime.growthChance(species, .55);
            double wet = LiveTreeGrowthRuntime.growthChance(species, 1);
            assertEquals(1.0 / 3, normal, 1e-12);
            assertTrue(dry > 0 && dry < normal && wet > normal && wet <= .5);
        }
        assertTrue(LiveTreeGrowthRuntime.growthChance(TreeSpecies.ACACIA, .1)
                > LiveTreeGrowthRuntime.growthChance(TreeSpecies.MANGROVE, .1));
    }

    @Test void speciesHaveDistinctLightDistanceAndWaterRequirements() {
        for (var species : TreeSpecies.values()) {
            var p = TreeRecruitment.pattern(species);
            assertTrue(p.sky() >= 9 && p.sky() <= 15 && p.near() > p.clearance());
            assertTrue(p.far() >= p.near() && p.far() <= 16 && p.clearance() <= 6);
            assertTrue(TreeRecruitment.affinity(species, .28, .2, true) > 0);
        }
        assertTrue(TreeRecruitment.pattern(TreeSpecies.BIRCH).far() > TreeRecruitment.pattern(TreeSpecies.OAK).far());
        assertTrue(TreeRecruitment.pattern(TreeSpecies.SPRUCE).sky() < TreeRecruitment.pattern(TreeSpecies.PINE).sky());
        assertEquals(0, TreeRecruitment.affinity(TreeSpecies.MANGROVE, .6, .7, false));
        assertEquals(0, TreeRecruitment.affinity(TreeSpecies.MANGROVE, -.6, .7, true));
        assertEquals(0, TreeRecruitment.affinity(TreeSpecies.JUNGLE, -.5, .7, true));
        assertTrue(TreeRecruitment.affinity(TreeSpecies.POPLAR, .2, 0, true)
                > TreeRecruitment.affinity(TreeSpecies.POPLAR, .2, 0, false));
    }

    @Test void realBankWaterRequiredAndNearbyRoadOrBuildDisqualifiesAGap() {
        TreeTestFixture.initBlocks();
        var w = new TreeTestFixture.MiniWorld(64);
        var at = new BlockPos(15,65,-16);
        assertTrue(TreeRecruitment.clear(w.level,at,4));
        assertFalse(TreeRecruitment.nearWater(w.level,at));
        w.blocks.put(at.east(), Blocks.OAK_LEAVES.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true));
        assertFalse(TreeRecruitment.nearWater(w.level,at));
        w.blocks.put(at.below(4), Blocks.WATER.defaultBlockState());
        assertFalse(TreeRecruitment.nearWater(w.level,at));
        w.blocks.put(at.west(3).below(), Blocks.WATER.defaultBlockState());
        assertTrue(TreeRecruitment.nearWater(w.level,at));
        for (var block : java.util.List.of(Blocks.DIRT_PATH, Blocks.GRAVEL, Blocks.CHEST, Blocks.OAK_PLANKS,
                Blocks.FARMLAND, Blocks.BIRCH_FENCE)) {
            w.blocks.put(at.east(6).below(), block.defaultBlockState());
            assertFalse(TreeRecruitment.clear(w.level,at,4), block.toString());
        }
        w.blocks.clear();
        w.blocks.put(at.north(4).below(), TreeBlocks.ROOTY_SOIL.defaultBlockState());
        assertFalse(TreeRecruitment.clear(w.level,at,4));
    }

    @Test void bankFollowsRootWaterEvenWhenVegetationFillsThePool() {
        TreeTestFixture.initBlocks();
        var w = new TreeTestFixture.MiniWorld(64);
        var at = new BlockPos(-16,65,15);
        var edge = at.west(3).below(2);
        for (var plant : java.util.List.of(Blocks.SEAGRASS, Blocks.TALL_SEAGRASS, Blocks.KELP,
                Blocks.KELP_PLANT, Blocks.BUBBLE_COLUMN)) {
            w.blocks.put(edge, plant.defaultBlockState());
            assertTrue(TreeRecruitment.nearWater(w.level, at), plant.toString());
            assertFalse(TreeRecruitment.nearWater(w.level, at.east()));
            assertFalse(TreeRecruitment.nearWater(w.level, at.above()));
        }
        for (var solid : java.util.List.of(Blocks.OAK_LEAVES, Blocks.BIRCH_FENCE, Blocks.MANGROVE_ROOTS)) {
            w.blocks.put(edge, solid.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED,true));
            assertFalse(TreeRecruitment.nearWater(w.level, at), solid.toString());
        }
    }

    @Test void permanentNichesStaySparseInOpenBiomesEvenWithUnlimitedRetries() {
        double meadow = TreeRecruitment.capacity("minecraft:meadow");
        double forest = TreeRecruitment.capacity("minecraft:forest");
        for (String biome : new String[]{"minecraft:desert", "minecraft:ice_caves", "minecraft:beach",
                "minecraft:deep_ocean", "freshgenerator:salt_flat", "freshgenerator:volcanic_field",
                "mod:unknown"}) {
            assertEquals(0, TreeRecruitment.capacity(biome));
            assertFalse(TreeRecruitment.suitable(0, 0, 0, 0, forest, 1));
        }
        for (long seed : SEEDS) {
            int open = 0, margin = 0, interior = 0;
            for (int x = -64; x < 64; x++) for (int z = -64; z < 64; z++) {
                boolean core = TreeRecruitment.suitable(seed, x, z, forest, forest, 1);
                boolean edge = TreeRecruitment.suitable(seed, x, z, meadow, forest, 1);
                boolean field = TreeRecruitment.suitable(seed, x, z, meadow, meadow, 1);
                if (field) open++;
                if (core) interior++;
                if (edge) margin++;
                assertTrue(!field || edge);
                assertTrue(!edge || core);
                assertEquals(field, TreeRecruitment.suitable(seed, x, z, meadow, meadow, 1));
            }
            assertTrue(open > 0 && open < 100 && margin > open && interior > 6000, "seed " + seed);
        }
    }

    @Test void juvenilesKeepAttachedWoodAndLeavesThroughAllFifteenStages() {
        assertEquals(0, LiveTreeGrowthRuntime.stageAt(0));
        for (long seed : SEEDS) for (var species : TreeSpecies.values()) {
            var solver = new TreeGrowthSolver(species, TreeSiteForces.flat(), seed);
            for (int stage = 1; stage <= 15; stage++) {
                var tree = solver.growToStage(stage);
                assertEquals(stage, LiveTreeGrowthRuntime.stageAt(solver.age()));
                assertTrue(tree.size() > 0 && tree.leafCount() > 0,
                        species + " seed " + seed + " stage " + stage);
                for (int i = 1; i < tree.size(); i++) {
                    int p = tree.parent(i);
                    assertTrue(p >= 0 && p < i);
                    assertEquals(1, Math.abs(tree.x(p) - tree.x(i)) + Math.abs(tree.y(p) - tree.y(i))
                            + Math.abs(tree.z(p) - tree.z(i)));
                }
                for (int i = 0; i < tree.leafCount(); i++) {
                    assertTrue(tree.leafDistance(i) >= 1 && tree.leafDistance(i) <= 6);
                }
            }
            assertEquals(TreeGrowthSolver.MAX_AGE, solver.age());
        }
    }
}
