package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeGrowthSolver;
import dev.freshgenerator.core.tree.TreeSiteForces;
import dev.freshgenerator.core.tree.TreeSpecies;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CherryEcologyTest {
    @Test void smallDispersalTailDoesNotRaiseTheOldOakLikeSuitabilityCeiling() {
        var bins = new int[17];
        for (int draw = 0; draw < 80; draw++) bins[TreeRecruitment.cherryDistance(draw)]++;
        for (int i = 0; i < bins.length; i++) {
            int count = i >= 12 ? 1 : i >= 6 && i <= 10 ? 15 : 0;
            assertEquals(count, bins[i], "distance " + i);
        }
        var cherry = TreeSpecies.CHERRY;
        assertEquals(16, TreeRecruitment.pattern(cherry).far());
        assertEquals(10, TreeRecruitment.pattern(TreeSpecies.OAK).far());
        assertEquals(1, TreeRecruitment.affinity(cherry, .1, .2, false), 1e-12);
        assertEquals(0, TreeRecruitment.affinity(cherry, -.6, .2, false));
        assertEquals(0, TreeRecruitment.affinity(cherry, .7, .4, true));
        assertEquals(0, TreeRecruitment.affinity(cherry, .1, -.6, false));
        assertTrue(TreeRecruitment.affinity(cherry, .1, -.6, true) > 0);
        assertTrue(TreeRecruitment.affinity(cherry, .1, .2, true) < 1);
        for (int t = -10; t <= 10; t++) for (int m = -10; m <= 10; m++) {
            for (boolean bank : new boolean[]{false, true}) {
                double cherryRate = TreeRecruitment.affinity(cherry, t / 10., m / 10., bank);
                assertTrue(cherryRate >= 0 && cherryRate <=
                        TreeRecruitment.affinity(TreeSpecies.OAK, t / 10., m / 10., bank));
            }
        }
    }

    @Test void onlyEstablishedCherriesRequestProtectedGroundAndUseTheSamePositionsOnReplay() {
        TreeTestFixture.initBlocks();
        var world = new TreeTestFixture.MiniWorld(64);
        var base = new BlockPos(15, 65, -16);
        var site = TreeSiteForces.flat();
        var tree = new TreeGrowthSolver(TreeSpecies.CHERRY, site, 44).growToStage(15);
        for (int i = 0; i < tree.leafCount(); i++) {
            world.blocks.put(base.offset(tree.leafX(i), tree.leafY(i), tree.leafZ(i)),
                    Blocks.CHERRY_LEAVES.defaultBlockState());
        }
        var soil = DynamicRootySoilBlock.stateFor(Blocks.GRASS_BLOCK.defaultBlockState(), TreeSpecies.CHERRY, 5);
        world.blocks.put(base.below(), soil);
        var requests = new java.util.HashSet<BlockPos>();
        LocalTreeBuffer.Protection guard = p -> {
            if (p.getY() == 65) requests.add(p.immutable());
            return false;
        };
        TreeCrownDecor.decorate(world.level, base, TreeSpecies.CHERRY, site, tree, 44, guard);
        assertTrue(requests.isEmpty());
        world.blocks.put(base.below(), soil.setValue(DynamicRootySoilBlock.STAGE, 15));
        TreeCrownDecor.decorate(world.level, base, TreeSpecies.CHERRY, site, tree, 44, guard);
        assertFalse(requests.isEmpty());
        var first = java.util.Set.copyOf(requests);
        requests.clear();
        TreeCrownDecor.decorate(world.level, base, TreeSpecies.CHERRY, site, tree, 44, guard);
        assertEquals(first, requests);
        assertTrue(world.blocks.values().stream().noneMatch(s -> s.is(Blocks.PINK_PETALS)));
    }

    @Test void petalsFollowRealFoliageAndStopAtRoofsRootsWaterRoadsAndOtherPlants() {
        TreeTestFixture.initBlocks();
        var world = new TreeTestFixture.MiniWorld(64);
        var tree = new TreeGrowthSolver(TreeSpecies.CHERRY, TreeSiteForces.flat(), 44).growToStage(15);
        var base = new BlockPos(15, 65, -16);
        int i = 0;
        while (i < tree.leafCount() && tree.leafY(i) < 4) i++;
        assertTrue(i < tree.leafCount());
        var top = base.offset(tree.leafX(i), tree.leafY(i), tree.leafZ(i));
        var spot = new BlockPos(top.getX(), base.getY(), top.getZ());
        assertNull(TreeCrownDecor.petalLanding(world.level, base, tree, top));
        var leaf = Blocks.CHERRY_LEAVES.defaultBlockState();
        world.blocks.put(top, leaf.setValue(BlockStateProperties.WATERLOGGED, true));
        assertNull(TreeCrownDecor.petalLanding(world.level, base, tree, top));
        world.blocks.put(top, leaf);
        assertEquals(spot, TreeCrownDecor.petalLanding(world.level, base, tree, top));
        world.blocks.put(top.above(2), Blocks.OAK_LEAVES.defaultBlockState());
        assertNull(TreeCrownDecor.petalLanding(world.level, base, tree, top));
        world.blocks.remove(top.above(2));
        world.blocks.put(top.below(), Blocks.CHERRY_LOG.defaultBlockState());
        assertNull(TreeCrownDecor.petalLanding(world.level, base, tree, top));
        world.blocks.remove(top.below());
        for (var obstacle : new net.minecraft.world.level.block.Block[]{
                Blocks.WATER, Blocks.PINK_PETALS, Blocks.SHORT_GRASS, Blocks.CHERRY_SAPLING, Blocks.SNOW,
                Blocks.DIRT_PATH, Blocks.GRAVEL, Blocks.MANGROVE_ROOTS, TreeBlocks.root(WoodFamily.CHERRY)}) {
            world.blocks.put(spot, obstacle.defaultBlockState());
            assertNull(TreeCrownDecor.petalLanding(world.level, base, tree, top), obstacle.toString());
        }
        world.blocks.put(spot, Blocks.GRASS_BLOCK.defaultBlockState());
        assertEquals(spot.above(), TreeCrownDecor.petalLanding(world.level, base, tree, top));
    }
}
