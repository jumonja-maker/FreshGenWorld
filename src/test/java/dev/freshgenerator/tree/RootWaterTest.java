package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeEcotype;
import dev.freshgenerator.core.tree.TreeSiteForces;
import dev.freshgenerator.core.tree.TreeSpecies;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RootWaterTest {
    private static final BlockPos SOIL = new BlockPos(-16, 77, 15);
    private static final TreeSiteSampler.Climate NORMAL = new TreeSiteSampler.Climate(0, 0);
    private static final long[] SEEDS = {
            3356895690568758300L, -345699908389620984L, -4299529296782228965L, 387190023412918913L,
            8548820138661043081L, -986762683125835576L, -8244486854634817874L, 5041080222041874507L,
            -1560946042152620291L, -4209107399276202611L
    };

    @BeforeAll static void init() { TreeTestFixture.initBlocks(); }

    private static TreeTestFixture.MiniWorld tree(TreeSpecies species) {
        var m = new TreeTestFixture.MiniWorld(SOIL.getY());
        m.blocks.put(SOIL, DynamicRootySoilBlock.stateFor(Blocks.GRASS_BLOCK.defaultBlockState(), species, 15));
        m.blocks.put(SOIL.above(), TreeBlocks.branch(WoodFamily.of(species),false).nodeState(4,false,1));
        return m;
    }

    @Test void generatedMantlesRemainConnectedAcrossCornersAndSlopeSteps() {
        var slope = TreeSiteForces.of(new TreeSiteForces.Site(7L, -16, 77, 15, "minecraft:forest",
                -.35, .23, 0, .2, .4, 110, 8, 2, 0, .4, .1, 0, 0, -.8, .4, .7));
        for (long seed : SEEDS) for (var sp : TreeSpecies.values()) {
            for (var site : new TreeSiteForces[] {TreeSiteForces.flat(), slope}) {
                var m = tree(sp);
                var morph = UndergroundRootSolver.classify(sp, TreeEcotype.STANDARD, site, false);
                UndergroundRootSolver.growSoilMantle(m.level, SOIL.above(), morph, site, 18, seed,
                        LocalTreeBuffer.Protection.ALLOW_ALL);
                var connected = new LinkedHashSet<BlockPos>();
                var sample = RootWater.inspect(m::get, SOIL, sp, NORMAL, connected);
                assertTrue(sample.complete());
                assertEquals(0, sample.contacts());
                assertTrue(connected.size() > 2);
                for (var e : m.blocks.entrySet()) if (e.getValue().is(Blocks.ROOTED_DIRT)) {
                    assertTrue(connected.contains(e.getKey()), seed + " " + sp + " " + e.getKey());
                }
            }
        }
    }

    @Test void allSpeciesReactToRealWaterSeveringAndRecovery() {
        for (var sp : TreeSpecies.values()) {
            var m = tree(sp);
            var dry = RootWater.inspect(m::get, SOIL, sp, new TreeSiteSampler.Climate(.8,-.9), null);
            assertTrue(dry.complete());
            assertTrue(dry.supply() <= .25);
            var q = SOIL.below(4);
            m.blocks.put(q, Blocks.WATER.defaultBlockState());
            m.blocks.put(q.east(), Blocks.WATER.defaultBlockState());
            m.blocks.put(q.west(), Blocks.WATER.defaultBlockState());
            var baseline = RootWater.inspect(m::get, SOIL, sp, NORMAL, null);
            assertEquals(.55, baseline.supply(), 1e-9);
            for (int i = 1; i <= 3; i++) {
                var starts = new LinkedHashSet<BlockPos>();
                assertEquals(baseline, RootWater.inspect(m::get, SOIL, sp, NORMAL, starts));
                var next = RootWater.nextTip(m::get, SOIL, sp, starts, i);
                assertEquals(SOIL.below(i), next);
                m.blocks.put(next, Blocks.ROOTED_DIRT.defaultBlockState());
            }
            var watered = RootWater.inspect(m::get, SOIL, sp, NORMAL, null);
            assertEquals(1, watered.contacts());
            assertTrue(watered.supply() >= .85);
            assertTrue(m.get(q).is(Blocks.WATER));
            m.blocks.put(SOIL.below(2), Blocks.AIR.defaultBlockState());
            assertEquals(baseline, RootWater.inspect(m::get, SOIL, sp, NORMAL, null));
            m.blocks.put(SOIL.below(2), Blocks.ROOTED_DIRT.defaultBlockState());
            assertEquals(watered, RootWater.inspect(m::get, SOIL, sp, NORMAL, null));
            m.blocks.remove(q);
            assertEquals(baseline, RootWater.inspect(m::get, SOIL, sp, NORMAL, null));
        }
    }

    @Test void stiltAndCaveRootsNeedCorrectWoodAndRealConnection() {
        var m = tree(TreeSpecies.MANGROVE);
        var stem = SOIL.above();
        int up = 1 << Direction.UP.ordinal(), east = 1 << Direction.EAST.ordinal();
        int west = 1 << Direction.WEST.ordinal();
        m.blocks.put(stem, TreeBlocks.branch(WoodFamily.MANGROVE,false).nodeState(4,false,1|east));
        var root = TreeBlocks.root(WoodFamily.MANGROVE);
        m.blocks.put(stem.east(), root.nodeState(2,true,west));
        assertEquals(1, RootWater.inspect(m::get, SOIL, TreeSpecies.MANGROVE, NORMAL, null).contacts());
        m.blocks.put(stem.east(), root.nodeState(2,true,east));
        assertEquals(0, RootWater.inspect(m::get, SOIL, TreeSpecies.MANGROVE, NORMAL, null).contacts());
        m.blocks.put(stem.east(), TreeBlocks.root(WoodFamily.OAK).nodeState(2,true,west));
        assertEquals(0, RootWater.inspect(m::get, SOIL, TreeSpecies.MANGROVE, NORMAL, null).contacts());
        m.blocks.put(SOIL.below(), Blocks.ROOTED_DIRT.defaultBlockState());
        m.blocks.put(SOIL.below(2), root.nodeState(1,false,up));
        m.blocks.put(SOIL.below(3), Blocks.HANGING_ROOTS.defaultBlockState());
        m.blocks.put(SOIL.below(4), Blocks.WATER.defaultBlockState());
        assertEquals(1, RootWater.inspect(m::get, SOIL, TreeSpecies.MANGROVE, NORMAL, null).contacts());
        m.blocks.remove(SOIL.below(2));
        assertEquals(0, RootWater.inspect(m::get, SOIL, TreeSpecies.MANGROVE, NORMAL, null).contacts());
    }

    @Test void noDrillingOrLeakingThroughSolidRockProtectedFloorsAndAir() {
        var m = tree(TreeSpecies.OAK);
        var origin = SOIL.below();
        m.blocks.put(origin.below(2), Blocks.WATER.defaultBlockState());
        for (var barrier : new net.minecraft.world.level.block.Block[] {
                Blocks.STONE, Blocks.GLASS, Blocks.AIR, Blocks.LAVA, Blocks.OAK_PLANKS, Blocks.BEDROCK }) {
            m.blocks.put(origin, barrier.defaultBlockState());
            assertNull(RootWater.nextTip(m::get, SOIL, TreeSpecies.OAK, Set.of(SOIL), 7));
        }
        UndergroundRootSolver.growSoilMantle(m.level, SOIL.above(), UndergroundRootSolver.Morphotype.HEART_TAPROOT,
                TreeSiteForces.flat(), 18, 42L, LocalTreeBuffer.Protection.ALLOW_ALL);
        assertTrue(m.get(origin).is(Blocks.BEDROCK));
        assertEquals(0, m.blocks.values().stream().filter(s -> s.is(Blocks.ROOTED_DIRT)).count());
    }

    @Test void unloadedOrExcessiveGraphIsDeferredInsteadOfPretendingDrought() {
        var m = tree(TreeSpecies.OAK);
        RootWater.Cells missing = p -> p.getX() < SOIL.getX() ? null : m.get(p);
        assertFalse(RootWater.inspect(missing, SOIL, TreeSpecies.OAK, NORMAL, null).complete());
        assertNull(RootWater.nextTip(missing, SOIL, TreeSpecies.OAK, Set.of(SOIL), 2));
        var runaway = RootWater.inspect(p -> p.getY() < SOIL.getY()
                ? Blocks.ROOTED_DIRT.defaultBlockState() : m.get(p), SOIL, TreeSpecies.OAK, NORMAL, null);
        assertFalse(runaway.complete());
    }
}
