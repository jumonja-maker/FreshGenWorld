package dev.freshgenerator.tree;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiConsumer;

/** A destructive hit must snapshot the reciprocal links before vanilla clears them.
 * No world or in-flight operation is stored beyond the call. */
public final class TreeDestruction {
    private TreeDestruction() {}

    static boolean canDestroy(Explosion.BlockInteraction interaction) {
        return interaction == Explosion.BlockInteraction.DESTROY
                || interaction == Explosion.BlockInteraction.DESTROY_WITH_DECAY;
    }

    public static TreeFeller.Cut plan(ServerLevel level, BlockPos hit, BlockState state) {
        if (!level.getServer().isSameThread() || !level.hasChunkAt(hit) || level.getBlockState(hit) != state) return null;
        return plan(TreeFeller.read(level), hit, state);
    }

    static TreeFeller.Cut plan(TreeFeller.ReadView view, BlockPos hit, BlockState state) {
        if (state.getBlock() instanceof DynamicRootySoilBlock) {
            BlockPos stem = hit.above();
            var node = view.loaded(stem) ? view.wood(stem) : null;
            if (node == null || node.surfaceRoot() || node.heart()
                    || (node.timber() != WoodFamily.of(DynamicRootySoilBlock.species(state))
                        && !view.rooted(stem, node.timber()))) return null;
            hit = stem;
        }
        return TreeFeller.plan(view, hit);
    }

    static void afterExplosion(ServerLevel level, BlockPos hit, TreeFeller.Cut plan, Explosion explosion,
                               BiConsumer<ItemStack, BlockPos> drops) {
        float radius = explosion.getBlockInteraction() == Explosion.BlockInteraction.DESTROY_WITH_DECAY
                ? explosion.radius() : 0;
        finish(level, hit, plan, drops, radius);
    }

    public static void afterDestroy(ServerLevel level, BlockPos hit, TreeFeller.Cut plan, boolean drop) {
        finish(level, hit, plan, drop ? (stack, pos) -> Block.popResource(level, pos, stack) : null, 0);
    }

    private static void finish(ServerLevel level, BlockPos hit, TreeFeller.Cut plan,
                               BiConsumer<ItemStack, BlockPos> drops, float radius) {
        if (plan == null || plan.wood().isEmpty()) return;
        var block = level.getBlockState(hit).getBlock();
        if (block instanceof DynamicBranchBlock || block instanceof DynamicRootySoilBlock) return;
        Map<BlockPos, TreeFeller.Node> removed = new LinkedHashMap<>();
        for (var entry : plan.wood().entrySet()) {
            var p = entry.getKey();
            var node = entry.getValue();
            // A natural heart can carry the graph across the trunk. Its destruction belongs
            // exclusively to a direct vanilla hit, not the secondary branch collapse.
            if (node.heart() || !level.hasChunkAt(p)) continue;
            if (!p.equals(hit)) {
                var state = level.getBlockState(p);
                if (!(state.getBlock() instanceof DynamicBranchBlock b) || b.family() != node.family()
                        || b.stripped() != node.stripped() || DynamicBranchBlock.radius(state) != node.radius()
                        || (b instanceof DynamicSurfaceRootBlock) != node.surfaceRoot()
                        || !level.removeBlock(p, false)) continue;
            }
            removed.put(p, node);
        }
        TreeFeller.clearCache();
        if (removed.isEmpty()) return;
        // Let vanilla recompute distances using the actual surviving supports, including
        // neighbouring crowns and any heart. Never harvest shared or player-placed leaves.
        plan.foliage().forEach((p, distance) -> {
            if ((distance != 0 && distance != 7) || !level.hasChunkAt(p)) return;
            var s = level.getBlockState(p);
            if (s.getBlock() instanceof LeavesBlock && !s.getValue(LeavesBlock.PERSISTENT))
                level.scheduleTick(p, s.getBlock(), 1);
        });
        TreeCrownDecor.releaseNests(level, removed.keySet(), plan.foliage(), null);
        if (drops != null && level.getGameRules().get(GameRules.BLOCK_DROPS))
            loot(removed, level.getRandom(), radius, hit,
                    (item, count, at) -> drops.accept(new ItemStack(item, count), at));
    }

    @FunctionalInterface
    interface Loot {
        void add(ItemLike item, int count, BlockPos pos);
    }

    /** Round volume once for the entire cut. Use cumulative shares to apportion that
     * count among stripped, scorched and normal wood without a minimum per variant. */
    static void loot(Map<BlockPos, TreeFeller.Node> removed, RandomSource random, float radius,
                     BlockPos hit, Loot drops) {
        var volumes = new LinkedHashMap<Block, Integer>();
        int total = 0, twigs = 0;
        boolean trunk = false;
        for (var node : removed.values()) {
            if (node.heart()) continue;
            int units = node.radius() * node.radius();
            volumes.merge(node.timber().log(node.stripped()), units, Integer::sum);
            total += units;
            if (node.radius() <= 2) twigs++;
            if (!node.surfaceRoot() && node.radius() >= 4) trunk = true;
        }
        int count = TreeFeller.logs(total / 64.0, trunk, random.nextDouble());
        int cumulative = 0, assigned = 0;
        double offset = random.nextDouble();
        for (var entry : volumes.entrySet()) {
            cumulative += entry.getValue();
            int end = (int) (count * (double) cumulative / total + offset);
            int kept = survivors(end - assigned, radius, random);
            for (int left = kept; left > 0; left -= 64)
                drops.add(entry.getKey(), Math.min(64, left), hit);
            assigned = end;
        }
        int sticks = survivors(Math.min(3, (twigs + 7) / 8), radius, random);
        if (sticks > 0) drops.add(Items.STICK, sticks, hit);
    }

    static int survivors(int count, float radius, RandomSource random) {
        if (radius <= 1) return count;
        int kept = 0;
        for (int i = 0; i < count; i++) if (random.nextFloat() <= 1f / radius) kept++;
        return kept;
    }
}
