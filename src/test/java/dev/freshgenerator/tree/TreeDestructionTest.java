package dev.freshgenerator.tree;

import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.Explosion.BlockInteraction;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class TreeDestructionTest {
    private static final BlockPos BASE = new BlockPos(8, 242, 8);

    @BeforeAll static void init() { TreeTestFixture.initBlocks(); }

    private TreeTestFixture.MiniWorld oak() {
        var world = new TreeTestFixture.MiniWorld(241);
        world.blocks.put(BASE.below(), TreeBlocks.ROOTY_SOIL.defaultBlockState());
        var trunk = TreeBlocks.branch(WoodFamily.OAK, false);
        world.blocks.put(BASE, trunk.nodeState(8, false, 3));
        world.blocks.put(BASE.above(), TreeBlocks.branch(WoodFamily.OAK, true).nodeState(8, false, 3));
        world.blocks.put(BASE.above(2), trunk.nodeState(8, false, 1));
        world.blocks.put(BASE.east(), trunk.nodeState(8, false, 3)); // Touching but not linked.
        world.blocks.put(BASE.above().east(), Blocks.OAK_LOG.defaultBlockState());
        return world;
    }

    @Test void barkCannotConvertOriginalTimberOnEitherCutOrExplosion() {
        var nodes = new LinkedHashMap<BlockPos, TreeFeller.Node>();
        nodes.put(BASE, new TreeFeller.Node(WoodFamily.DARK_OAK, 8, 3, false, true, false, WoodFamily.BIRCH));
        nodes.put(BASE.above(), new TreeFeller.Node(WoodFamily.DARK_OAK, 8, 3, false, false, false, WoodFamily.SPRUCE));
        nodes.put(BASE.above(2), new TreeFeller.Node(WoodFamily.OAK, 8, 1, true, false, false));
        for (var hit : nodes.keySet()) {
            var loot = new LinkedHashMap<ItemLike, Integer>();
            TreeDestruction.loot(nodes, RandomSource.create(42), 0, hit,
                    (item, count, pos) -> loot.merge(item, count, Integer::sum));
            assertEquals(Map.of(Blocks.BIRCH_LOG, 1, Blocks.SPRUCE_LOG, 1, Blocks.STRIPPED_OAK_LOG, 1), loot);
        }
    }

    @Test void matureThickeningFollowsTheSupportingLeaderWithinItsRadiusBudget() {
        assertEquals(0, LivingCrown.taperIndex(new int[]{4,3,2},3));
        assertEquals(1, LivingCrown.taperIndex(new int[]{5,3,2},3));
        assertEquals(2, LivingCrown.taperIndex(new int[]{8,6,4,3},4));
        assertEquals(-1, LivingCrown.taperIndex(new int[]{8,8,8},3));
        assertEquals(-1, LivingCrown.taperIndex(new int[]{},0));
    }

    @Test void rootedSoilAndBaseHitsSelectOneTreeAndMidStemLeavesTheStump() {
        var w = oak();
        var view = TreeFeller.read(w.level);
        var all = Set.of(BASE, BASE.above(), BASE.above(2));
        for (var hit : Set.of(BASE, BASE.below()))
            assertEquals(all, TreeDestruction.plan(view, hit, w.get(hit)).wood().keySet());
        var mid = BASE.above();
        assertEquals(Set.of(mid, mid.above()), TreeDestruction.plan(view, mid, w.get(mid)).wood().keySet());
        w.blocks.put(BASE, TreeBlocks.branch(WoodFamily.BIRCH, false).nodeState(8, false, 3));
        assertNull(TreeDestruction.plan(view, BASE.below(), w.get(BASE.below())));
        w.blocks.put(BASE, TreeBlocks.root(WoodFamily.OAK).nodeState(3, false, 3));
        assertNull(TreeDestruction.plan(view, BASE.below(), w.get(BASE.below())));
    }

    @Test void blastReturnsOnlyRemovedVolumeAndPreservesStrippedMaterial() {
        var w = oak();
        var cut = TreeDestruction.plan(TreeFeller.read(w.level), BASE, w.get(BASE));
        var loot = new LinkedHashMap<ItemLike, Integer>();
        TreeDestruction.loot(cut.wood(), RandomSource.create(21), 0, BASE, (item, count, p) -> {
            assertEquals(BASE, p);
            loot.merge(item, count, Integer::sum);
        });
        assertEquals(Map.of(Blocks.OAK_LOG, 2, Blocks.STRIPPED_OAK_LOG, 1), loot);
    }

    @Test void fractionalVolumesHaveOneTrunkMinimumAndHeartsDoNotBecomeLogs() {
        var nodes = new LinkedHashMap<BlockPos, TreeFeller.Node>();
        nodes.put(BASE, new TreeFeller.Node(WoodFamily.PALE_OAK, 4, 3, false, false, false));
        nodes.put(BASE.above(), new TreeFeller.Node(WoodFamily.PALE_OAK, 0, 3, false, false, true));
        nodes.put(BASE.above(2), new TreeFeller.Node(WoodFamily.PALE_OAK, 4, 1, true, false, false));
        var loot = new LinkedHashMap<ItemLike, Integer>();
        TreeDestruction.loot(nodes, RandomSource.create(42), 0, BASE,
                (item, count, pos) -> loot.merge(item, count, Integer::sum));
        assertEquals(1, loot.size());
        assertEquals(1, loot.values().iterator().next().intValue());
    }

    @Test void nonDestructiveBlastsAreInertAndDecayIsPerItem() {
        assertFalse(TreeDestruction.canDestroy(BlockInteraction.KEEP));
        assertFalse(TreeDestruction.canDestroy(BlockInteraction.TRIGGER_BLOCK));
        assertTrue(TreeDestruction.canDestroy(BlockInteraction.DESTROY));
        assertTrue(TreeDestruction.canDestroy(BlockInteraction.DESTROY_WITH_DECAY));
        var random = RandomSource.create(55);
        assertEquals(100, TreeDestruction.survivors(100, 0, random));
        assertEquals(100, TreeDestruction.survivors(100, 1, random));
        var reference = RandomSource.create(55);
        int expected = 0;
        for (int i = 0; i < 100; i++) if (reference.nextFloat() <= 0.25f) expected++;
        assertEquals(expected, TreeDestruction.survivors(100, 4, random));
    }
}
