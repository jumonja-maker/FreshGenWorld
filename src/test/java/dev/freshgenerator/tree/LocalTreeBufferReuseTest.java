package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeGrowthSolver;
import dev.freshgenerator.core.tree.TreeSiteForces;
import dev.freshgenerator.core.tree.TreeSpecies;
import dev.freshgenerator.core.tree.TreeVoxelGraph;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class LocalTreeBufferReuseTest {
    private static final BlockPos BASE = new BlockPos(-16, 65, 15);
    private static final TreeSiteForces SITE = TreeSiteForces.flat();

    @BeforeAll
    static void bootstrap() { TreeTestFixture.initBlocks(); }

    private static LocalTreeBuffer buffer(TreeTestFixture.MiniWorld world, BlockPos origin,
                                         LocalTreeBuffer.Protection guard) {
        return new LocalTreeBuffer(world.level, origin, TreeSpecies.OAK, SITE, guard, false, Set.of(), Set.of());
    }

    @Test
    void positionsPassedToAnArbitraryGuardRemainStable() {
        List<BlockPos> retained = new ArrayList<>();
        var buffer = buffer(new TreeTestFixture.MiniWorld(64), BASE, retained::add);
        assertTrue(buffer.canGrow(1, 2, 3));
        assertTrue(buffer.canGrow(-3, 7, 0));
        assertEquals(List.of(BASE.offset(1, 2, 3), BASE.offset(-3, 7, 0)), retained);
        assertFalse(buffer.flush());
    }

    @Test
    void columnEdgesAndNegativeHeightsHaveSeparateSnapshotKeys() {
        var world = new TreeTestFixture.MiniWorld(-64);
        var base = new BlockPos(-29_999_950, 0, 29_999_950);
        int r = TreeVoxelGraph.REACH;
        var buffer = buffer(world, base, LocalTreeBuffer.Protection.ALLOW_ALL);
        // Last cell below zero and first cell at zero are adjacent across the layer boundary.
        world.blocks.put(base.offset(r, -1, r), Blocks.STONE.defaultBlockState());
        world.blocks.put(base.offset(-r, 1, -r), Blocks.BEDROCK.defaultBlockState());
        assertFalse(buffer.canGrow(r, -1, r));
        assertTrue(buffer.canGrow(-r, 0, -r));
        assertFalse(buffer.canGrow(-r, 1, -r));
        assertFalse(buffer.canGrow(-r - 1, 0, -r));
        assertEquals(1, buffer.foreignBranchDistance(r + 1, 0, -r));
        assertEquals(1, buffer.foreignBranchDistance(-r, 0, -r));
        // Exercise the zero key after the tables have grown and the live world has changed.
        for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) {
            assertTrue(buffer.canGrow(x, 2, z));
            buffer.light(x, 2, z);
            buffer.foreignBranchDistance(x, 2, z);
        }
        world.blocks.put(base.offset(-r, 0, -r), Blocks.STONE.defaultBlockState());
        assertTrue(buffer.canGrow(-r, 0, -r));
        assertFalse(buffer(world, base, LocalTreeBuffer.Protection.ALLOW_ALL).canGrow(-r, 0, -r));
    }

    private record Write(BlockPos pos, BlockState state) {}

    private static List<Write> tree(TreeSpecies species, LocalTreeBuffer.Protection guard) {
        var world = new TreeTestFixture.MiniWorld(64);
        List<Write> writes = new ArrayList<>();
        world.allowWrite = (p, state) -> writes.add(new Write(p, state));
        var buffer = new LocalTreeBuffer(world.level, BASE, species, SITE, guard, false, Set.of(), Set.of());
        var graph = new TreeGrowthSolver(species, SITE, 0x243F6A8885A308D3L ^ species.ordinal(), buffer)
                .growToStage(15);
        assertTrue(buffer.stage(graph, 15, false) && buffer.flush(), species.toString());
        return writes;
    }

    @Test
    void orderedWritesIncludeTheSameLeafDistancesForEverySpecies() {
        for (var species : TreeSpecies.values()) {
            var reference = tree(species, p -> true);
            assertEquals(reference, tree(species, LocalTreeBuffer.Protection.ALLOW_ALL), species.toString());
        }
    }

    @Test
    void interruptedCommitRestoresEarlierPositionsWithoutTouchingOtherBlocks() {
        var world = new TreeTestFixture.MiniWorld(64);
        var buffer = buffer(world, BASE, LocalTreeBuffer.Protection.ALLOW_ALL);
        var graph = new TreeGrowthSolver(TreeSpecies.OAK, SITE, 47L, buffer).growToStage(15);
        assertTrue(buffer.stage(graph, 15, false));
        var other = BASE.offset(50, 0, 0);
        int[] calls = {0};
        world.allowWrite = (p, state) -> {
            if (++calls[0] != 4) return true;
            world.blocks.put(other, Blocks.STONE.defaultBlockState());
            return false;
        };
        assertFalse(buffer.flush());
        assertTrue(calls[0] > 4);
        assertSame(Blocks.GRASS_BLOCK.defaultBlockState(), world.get(BASE.below()));
        assertSame(Blocks.STONE.defaultBlockState(), world.get(other));
        for (var p : world.blocks.keySet()) assertTrue(p.equals(other) || p.equals(BASE.below()));
    }

    @Test
    void nestedPlacementAndFailedGrowthCannotLeakLookupsToAnotherTree() {
        var world = new TreeTestFixture.MiniWorld(64);
        var guard = LocalTreeBuffer.Protection.ALLOW_ALL;
        var first = LocalTreeBuffer.Lookups.acquire();
        try (first) {
            var a = new LocalTreeBuffer(world.level, BASE, TreeSpecies.OAK, SITE, guard, false, Set.of(), Set.of(), first);
            assertTrue(a.canGrow(0, 3, 0));
            a.foreignBranchDistance(0, 3, 0);
            a.light(0, 3, 0);
            world.blocks.put(BASE.above(3), Blocks.STONE.defaultBlockState());
            try (var nested = LocalTreeBuffer.Lookups.acquire()) {
                assertNotSame(first, nested);
                var b = new LocalTreeBuffer(world.level, BASE, TreeSpecies.OAK, SITE, guard, false, Set.of(), Set.of(), nested);
                assertFalse(b.canGrow(0, 3, 0));
            }
            assertTrue(a.canGrow(0, 3, 0));
        }
        try (var recycled = LocalTreeBuffer.Lookups.acquire()) {
            assertSame(first, recycled);
            assertTrue(recycled.observed.isEmpty() && recycled.sunlight.isEmpty() && recycled.foreign.isEmpty());
            var c = new LocalTreeBuffer(world.level, BASE, TreeSpecies.OAK, SITE, guard, false, Set.of(), Set.of(), recycled);
            assertFalse(c.canGrow(0, 3, 0));
        }
    }
}
