package dev.freshgenerator.ice;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.blockpredicates.BlockPredicate;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.state.BlockState;

/** Ice spikes of the current world (user request 28.11: "raise the spikes"). The native spike (SpikeFeature, configured
 * as minecraft:ice_spike: packed ice on snow blocks) is
 * 7-10 blocks, and one wide spike in 60 stands on a pillar 10-39 blocks high. Here the spike body is MIN_HEIGHT to
 * MIN_HEIGHT + SPREAD - 1 blocks (wider with height, as natively: height / 4 + 0..1), and one wide spike in GIANT_ONE_IN
 * stands on a pillar GIANT_MIN to GIANT_MIN + GIANT_SPREAD - 1 blocks high. Same shape and placement rules as the native
 * feature (the configured ground, block and replaceable blocks; the pillar down to the first block it may not replace). */
public final class TallIceSpikes {
    public static final int MIN_HEIGHT = 9, SPREAD = 9, GIANT_ONE_IN = 18, GIANT_MIN = 14, GIANT_SPREAD = 40;
    /** Lowest Y the pillar under a spike reaches (native 50; the world bottom is deeper, the ground is above it). */
    static final int PILLAR_FLOOR = 50;
    private TallIceSpikes() { }

    public static boolean place(WorldGenLevel level, RandomSource random, BlockPos origin, BlockState ice,
                                BlockPredicate canPlaceOn, BlockPredicate canReplace) {
        BlockPos pos = origin;
        while (level.isEmptyBlock(pos) && pos.getY() > level.getMinY() + 2) pos = pos.below();
        if (!canPlaceOn.test(level, pos)) return false;
        pos = pos.above(random.nextInt(4));
        int height = MIN_HEIGHT + random.nextInt(SPREAD);
        int width = height / 4 + random.nextInt(2);
        if (width > 1 && random.nextInt(GIANT_ONE_IN) == 0) pos = pos.above(GIANT_MIN + random.nextInt(GIANT_SPREAD));
        // A spike placed by a neighbouring chunk may arrive *after* the
        // street owner's feature pass. Reserve the intersecting columns before
        // writing either half of the cone, so its crown cannot hang over a hole.
        int span = width * 2 + 1;
        boolean[] keep = new boolean[span * span];
        for (int a = -width; a <= width; a++) for (int b = -width; b <= width; b++) {
            double radius = Math.hypot(Math.abs(a) - .25, Math.abs(b) - .25);
            if (radius > width) continue;
            int rise = (int) Math.ceil(height * (1 - radius / width));
            int low = Math.abs(a) <= 1 && Math.abs(b) <= 1 ? PILLAR_FLOOR + 1 : pos.getY() - rise;
            keep[(a + width) * span + b + width] = passage(level, pos.getX() + a, pos.getZ() + b,
                    low, pos.getY() + rise);
        }
        if (keep[width * span + width]) return false;
        for (int k = 0; k < height; k++) {
            float f = (1.0F - (float) k / height) * width;
            int l = Mth.ceil(f);
            for (int m = -l; m <= l; m++) {
                float g = Mth.abs(m) - 0.25F;
                for (int n = -l; n <= l; n++) {
                    float h = Mth.abs(n) - 0.25F;
                    if ((m == 0 && n == 0 || !(g * g + h * h > f * f)) && (m != -l && m != l && n != -l && n != l || !(random.nextFloat() > 0.75F))) {
                        if (keep[(m + width) * span + n + width]) continue;
                        BlockPos up = pos.offset(m, k, n);
                        if (free(level, up, canReplace)) level.setBlock(up, ice, 3);
                        if (k != 0 && l > 1) {
                            BlockPos down = pos.offset(m, -k, n);
                            if (free(level, down, canReplace)) level.setBlock(down, ice, 3);
                        }
                    }
                }
            }
        }
        int r = Math.max(0, Math.min(1, width - 1));
        for (int a = -r; a <= r; a++) for (int b = -r; b <= r; b++) {
            if (keep[(a + width) * span + b + width]) continue;
            BlockPos p = pos.offset(a, -1, b);
            // The corner columns break into pieces (native); the others reach the ground unbroken. The native run of 50
            // blocks never ended under the native pillar (10-39 + 0-3); the pillar here is up to 56 blocks, and its last
            // gap left a giant spike hanging over the snow (audit 29.11, seed 55555 X-605 Z-1107: 4 blocks of air under a
            // 66-block spike).
            boolean corner = Math.abs(a) == 1 && Math.abs(b) == 1;
            int run = corner ? random.nextInt(5) : Integer.MAX_VALUE;
            while (p.getY() > PILLAR_FLOOR) {
                BlockState s = level.getBlockState(p);
                if (!free(level, p, canReplace) && !s.is(ice.getBlock())) break;
                level.setBlock(p, ice, 3);
                p = p.below();
                if (--run <= 0) { p = p.below(random.nextInt(5) + 1); run = random.nextInt(5); }
            }
        }
        return true;
    }
    static boolean passage(net.minecraft.world.level.BlockGetter level, int x, int z, int low, int high) {
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        for (int y = high; y >= low - 2; --y) {
            BlockState s = level.getBlockState(at.set(x, y, z));
            if (s.is(net.minecraft.world.level.block.Blocks.DIRT_PATH)
                    || s.is(net.minecraft.tags.BlockTags.DOORS)) return true;
        }
        return false;
    }

    /** Whether the spike may take a block: air, the configured replaceable blocks, or a snow layer - the top layer of a
     * neighbouring chunk decorated earlier (audit 29.11: layers left inside the spikes of seed 55555 X-609 Z-1068). */
    private static boolean free(WorldGenLevel level, BlockPos p, BlockPredicate canReplace) {
        BlockState s = level.getBlockState(p);
        return s.isAir() || s.is(net.minecraft.world.level.block.Blocks.SNOW) || canReplace.test(level, p);
    }
}
