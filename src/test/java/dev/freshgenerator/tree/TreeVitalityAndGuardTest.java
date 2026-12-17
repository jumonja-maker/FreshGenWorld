package dev.freshgenerator.tree;

import dev.freshgenerator.tree.TreeDynamicsScheduler.Trigger;
import dev.freshgenerator.tree.TreeDynamicsScheduler.WorkQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CreakingHeartBlock;
import net.minecraft.world.level.block.LeavesBlock;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TreeVitalityAndGuardTest {
    @BeforeAll static void bootstrap() { TreeTestFixture.initBlocks(); }

    @Test void protectsStructuresPathsStorageAndPlacedLeavesOnly() {
        Block whiteGlazed = BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace("white_glazed_terracotta"));
        Block orangeTerracotta = BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace("orange_terracotta"));
        assertNotSame(Blocks.AIR, whiteGlazed);
        assertNotSame(Blocks.AIR, orangeTerracotta);
        for (Block b : List.of(Blocks.OAK_PLANKS, Blocks.BIRCH_FENCE, Blocks.SPRUCE_FENCE_GATE, Blocks.GLASS,
                Blocks.GLASS_PANE, Blocks.TORCH, Blocks.DIRT_PATH, Blocks.FARMLAND, Blocks.CHEST, Blocks.BARREL,
                Blocks.OAK_STAIRS, Blocks.STONE_BRICKS, Blocks.LANTERN, Blocks.IRON_CHAIN, Blocks.OBSERVER,
                Blocks.REDSTONE_WIRE, Blocks.OAK_DOOR, Blocks.COPPER_BLOCK.asList().getFirst(), Blocks.COBBLESTONE,
                Blocks.POLISHED_DEEPSLATE, Blocks.DEEPSLATE_BRICKS, Blocks.SMITHING_TABLE, Blocks.LOOM,
                Blocks.SEA_LANTERN, Blocks.GLOWSTONE, Blocks.SHROOMLIGHT, Blocks.LIGHTNING_ROD.asList().getFirst(),
                whiteGlazed)) {
            assertTrue(PlayerBuildGuard.isArtificial(b.defaultBlockState()), b.toString());
            assertTrue(LiveTreeGrowthRuntime.isArtificialOrPath(b.defaultBlockState()));
        }
        for (Block b : List.of(Blocks.DIRT, Blocks.STONE, Blocks.GRASS_BLOCK, Blocks.PODZOL,
                Blocks.WATER, Blocks.ROOTED_DIRT, Blocks.OAK_LOG, Blocks.AIR,
                Blocks.TERRACOTTA, orangeTerracotta, Blocks.MOSSY_COBBLESTONE))
            assertFalse(PlayerBuildGuard.isArtificial(b.defaultBlockState()), b.toString());
        assertFalse(PlayerBuildGuard.isArtificial(Blocks.CREAKING_HEART.defaultBlockState()
                .setValue(CreakingHeartBlock.NATURAL, true)));
        assertTrue(PlayerBuildGuard.isArtificial(Blocks.CREAKING_HEART.defaultBlockState()
                .setValue(CreakingHeartBlock.NATURAL, false)));
        var leaf = Blocks.OAK_LEAVES.defaultBlockState();
        assertFalse(PlayerBuildGuard.isArtificial(leaf.setValue(LeavesBlock.PERSISTENT, false)));
        assertTrue(PlayerBuildGuard.isArtificial(leaf.setValue(LeavesBlock.PERSISTENT, true)));
    }

    @Test void schedulerCoalescesBurstsAndChargesAtMostThreeTreesPerTick() {
        var q = new WorkQueue();
        for (int i = 0; i < 8; i++) {
            long key = new BlockPos(i, 62, -41).asLong();
            for (Trigger kind : Trigger.values()) q.offer(key, kind, kind == Trigger.FIRE ? 2 : 0, 103);
            q.offer(key, Trigger.FIRE, 3, 103);
        }
        assertEquals(8, q.size());
        assertNull(q.poll(102));
        for (int i = 0; i < 3; i++) {
            var w = q.poll(103);
            assertEquals(Trigger.FIRE, w.trigger());
            assertEquals(5, w.damage());
        }
        assertNull(q.poll(103));
        assertNull(q.poll(103));
        assertEquals(5, q.size());
        assertNotNull(q.poll(104));
    }

    @Test void temporarilyMissingChunksPreserveFireAndRecheckWithoutChargingTheTreeBudget() {
        var q = new WorkQueue();
        q.offer(1, Trigger.SUBSTRATE_OR_WATER_CHANGE, 0, 500);
        q.offer(1, Trigger.FIRE, 6, 500);
        for (int i = 2; i <= 4; i++) q.offer(i, Trigger.NEIGHBOR_GROWTH, 0, 500);
        for (int i = 2; i <= 4; i++) assertEquals(i, q.poll(500, key -> key != 1).pos());
        assertEquals(1, q.size());
        assertNull(q.poll(501));
        var w = q.poll(500 + TreeDynamicsScheduler.RETRY_TICKS);
        assertTrue(w.recheck());
        assertEquals(6, w.damage());
        assertEquals(Trigger.FIRE, w.trigger());
        assertNull(q.poll(1000));
    }

    @Test void unavailablePositionsHaveABoundedProbeBudgetAndCanBeCancelled() {
        var q = new WorkQueue();
        for (int i = 0; i < 50; i++) q.offer(i, Trigger.STORM, 0, 100);
        int[] checks = {0};
        for (int i = 0; i < 5; i++)
            assertNull(q.poll(100, key -> { checks[0]++; return false; }));
        assertEquals(TreeDynamicsScheduler.PROBE_BUDGET, checks[0]);
        assertEquals(50, q.size());
        for (int i = 0; i < 50; i++) q.forget(i);
        assertTrue(q.idle(101));
    }

    @Test void overflowDropsOldestLowPriorityWorkAndSaturatesFire() {
        var q = new WorkQueue();
        for (int i = 0; i < 512; i++) q.offer(i, Trigger.VITALITY_RECHECK, 0, 80);
        q.offer(512, Trigger.FIRE, 12, 80);
        q.offer(512, Trigger.FIRE, 8, 80);
        assertEquals(512, q.size());
        assertEquals(15, q.poll(80).damage());
        assertEquals(1L, q.poll(80).pos());
        for (int i = 0; i < 512; i++) q.offer(i, Trigger.FIRE, 1, 80);
        q.offer(1000, Trigger.NEIGHBOR_GROWTH, 0, 80);
        assertEquals(512, q.size());
        for (int i = 0; i < 512; i++) assertEquals(Trigger.FIRE, q.poll(81 + i).trigger());
        assertTrue(q.idle(600));
    }

    @Test void cooldownNeverBlocksFireAndLaterEventsDoNotDuplicateEarlierOnes() {
        var q = new WorkQueue();
        q.mark(1, 400);
        q.offer(1, Trigger.NEIGHBOR_GROWTH, 0, 401);
        q.offer(1, Trigger.SUBSTRATE_OR_WATER_CHANGE, 0, 615);
        assertEquals(1, q.size());
        assertNull(q.poll(1200));
        q.offer(1, Trigger.FIRE, 3, 1201);
        var burn = q.poll(1201);
        assertEquals(3, burn.damage());
        assertTrue(burn.recheck());
        q.offer(1, Trigger.VITALITY_RECHECK, 0, 1250);
        assertNull(q.poll(1599));
        assertEquals(1, q.poll(1600).pos());
        assertTrue(q.idle(1600));
        q.offer(2, Trigger.STORM, 0, 1700);
        q.forget(2);
        assertTrue(q.idle(1700));
    }

    @Test void cooldownProtectsEvenTheFirstHealthyTreeAcrossAFullWorkload() {
        var q = new WorkQueue();
        int capacity = TreeDynamicsScheduler.BUDGET * TreeDynamicsScheduler.COOLDOWN;
        for (int i = 0; i < capacity; i++) q.mark(i, i / TreeDynamicsScheduler.BUDGET);
        q.offer(0, Trigger.SUBSTRATE_OR_WATER_CHANGE, 0, 1199);
        assertNull(q.poll(1199));
        assertEquals(0, q.poll(1200).pos());
        assertFalse(q.idle(1200));
        assertTrue(q.idle(2400));
    }

    @Test void stoppingDropsRealPendingAndCooldownQueues() throws Exception {
        var q = new WorkQueue();
        q.mark(1, 7);
        q.offer(1, Trigger.STORM, 0, 7);
        var field = TreeDynamicsScheduler.class.getDeclaredField("QUEUES");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        var queues = (Map<Object, WorkQueue>) field.get(null);
        queues.put(null, q);
        assertEquals(1, TreeDynamicsScheduler.pending(null));
        assertNull(q.poll(7, key -> false));
        assertEquals(1, TreeDynamicsScheduler.stats(null).deferred());
        for (long i = 2; i <= TreeDynamicsScheduler.CAPACITY + 1; i++) q.offer(i, Trigger.STORM, 0, 7);
        assertEquals(1, TreeDynamicsScheduler.stats(null).overflow());
        TreeDynamicsScheduler.clearOnStop();
        assertTrue(queues.isEmpty());
        assertEquals(0, TreeDynamicsScheduler.pending(null));
    }

    @Test void charredScarRequiresBothLinkBitsAndSurvivesStripping() {
        int up = 1 << Direction.UP.ordinal(), down = 1 << Direction.DOWN.ordinal();
        var trunk = TreeBlocks.branch(WoodFamily.BIRCH, false).nodeState(4, false, up);
        var scar = TreeBlocks.branch(WoodFamily.DARK_OAK, false).nodeState(3, false, down);
        assertTrue(DynamicBranchBlock.canConnect(trunk, Direction.UP, scar));
        assertTrue(DynamicBranchBlock.canConnect(scar, Direction.DOWN, trunk));
        assertFalse(DynamicBranchBlock.canConnect(trunk, Direction.UP, scar.setValue(DynamicBranchBlock.connection(Direction.DOWN), false)));
        assertFalse(DynamicBranchBlock.canConnect(trunk.setValue(DynamicBranchBlock.connection(Direction.UP), false), Direction.UP, scar));
        var stripped = TreeBlocks.branch(WoodFamily.DARK_OAK, true).nodeState(3, false, down);
        assertTrue(DynamicBranchBlock.canConnect(trunk, Direction.UP, stripped));
        assertTrue(DynamicBranchBlock.canConnect(stripped, Direction.DOWN, trunk));
        assertFalse(DynamicBranchBlock.canConnect(trunk, Direction.UP, stripped.setValue(DynamicBranchBlock.connection(Direction.DOWN), false)));
    }
}
