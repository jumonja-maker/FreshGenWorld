package dev.freshgenerator.forest;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.tree.TreeVoxelGraph;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.TreeFeature;

/**
 * One round of stem recruitment, then one round of support claims. A seed is
 * suppressed by any stronger nearby seed, even if the latter also loses. This
 * avoids priority chains extending through the whole stand. The two skeletons
 * can touch at most 2 * REACH + 1 blocks apart on either horizontal axis.
 * Add the seed contest margin to obtain the complete input halo. All of these
 * are predictions. The actual solver still sees water, terrain and buildings.
 */
public final class CrownCompetition {
    static final int CONTEST = 4;
    static final int CONTACT = 2 * TreeVoxelGraph.REACH + 1;
    static final int HALO = CONTACT + CONTEST;
    private static final ScopedValue<CrownCompetition> ACTIVE = ScopedValue.newInstance();
    private final WorldGenLevel region;
    private final Anchor own;
    private final Guide predicted;
    private final List<Rival> rivals = new ArrayList<>();

    public record Anchor(int x, int z, long rank, int y, int separationSq, String biome, TreeFeature feature) {
        public Anchor {
            // The threshold is exclusive. A separation of 5 on either axis never conflicts.
            if (separationSq <= 0 || separationSq > (CONTEST + 1) * (CONTEST + 1))
                throw new IllegalArgumentException("Unbounded canopy contest");
        }

        public static Anchor of(int x, int z, long seed, int y, int spacing, String biome, TreeFeature feature) {
            long rank = GradientNoise.mix(seed ^ ((long)x << 32) ^ (z & 0xffffffffL));
            return new Anchor(x, z, rank, y, spacing, biome, feature);
        }

        boolean precedes(Anchor other) {
            if (rank != other.rank) return rank < other.rank;
            return x < other.x || x == other.x && z < other.z;
        }
    }

    /** Sorted absolute block addresses. Drop the solver, leaves and site inputs immediately. */
    public record Guide(long[] blocks, int radius, int low, int high) {
        public static Guide forecast(TreeVoxelGraph g, int x, int y, int z) {
            long[] blocks = new long[g == null ? 0 : g.size()];
            int radius = 0, low = y, high = y;
            for (int i = 0; i < blocks.length; i++) {
                int dx = g.x(i), dy = g.y(i), dz = g.z(i);
                blocks[i] = BlockPos.asLong(x + dx, y + dy, z + dz);
                radius = Math.max(radius, Math.max(Math.abs(dx), Math.abs(dz)));
                low = Math.min(low, y + dy);
                high = Math.max(high, y + dy);
            }
            Arrays.sort(blocks);
            return new Guide(blocks, radius, low, high);
        }

        boolean contains(int x, int y, int z) {
            return y >= low && y <= high && Arrays.binarySearch(blocks, BlockPos.asLong(x, y, z)) >= 0;
        }

        boolean touches(int x, int y, int z) {
            return contains(x, y, z) || contains(x + 1, y, z) || contains(x - 1, y, z)
                    || contains(x, y, z + 1) || contains(x, y, z - 1)
                    || contains(x, y + 1, z) || contains(x, y - 1, z);
        }
    }

    private record Rival(Anchor candidate, Guide shape) {}

    static boolean accepted(List<Anchor> all, Anchor origin) {
        for (var a : all) {
            int dx = a.x - origin.x, dz = a.z - origin.z;
            if (dx * dx + dz * dz < Math.max(a.separationSq, origin.separationSq)
                    && a.precedes(origin)) return false;
        }
        return true;
    }

    public static boolean accepted(Anchor origin, BiFunction<Integer, Integer, List<Anchor>> source) {
        return accepted(collect(origin, CONTEST, source), origin);
    }

    private static List<Anchor> collect(Anchor root, int radius,
                                        BiFunction<Integer, Integer, List<Anchor>> source) {
        var all = new ArrayList<Anchor>();
        for (int cz = (root.z - radius) >> 4; cz <= ((root.z + radius) >> 4); cz++)
            for (int cx = (root.x - radius) >> 4; cx <= ((root.x + radius) >> 4); cx++)
                all.addAll(source.apply(cx, cz));
        return all;
    }

    CrownCompetition(WorldGenLevel region, Anchor root,
                     BiFunction<Integer, Integer, List<Anchor>> source, Function<Anchor, Guide> guides) {
        this.region = region;
        own = root;
        if (!accepted(root, source)) {
            predicted = null;
            return;
        }
        predicted = guides.apply(root);
        var all = collect(root, HALO, source);
        for (var other : all) {
            int dx = other.x - root.x, dz = other.z - root.z;
            if (dx == 0 && dz == 0 || Math.max(Math.abs(dx), Math.abs(dz)) > CONTACT) continue;
            if (accepted(all, other)) rivals.add(new Rival(other, guides.apply(other)));
        }
    }

    boolean place(BooleanSupplier placement) {
        return predicted != null && ScopedValue.where(ACTIVE, this).call(placement::getAsBoolean);
    }

    public static boolean run(WorldGenLevel region, Anchor root,
                              BiFunction<Integer, Integer, List<Anchor>> source,
                              Function<Anchor, Guide> guides, BooleanSupplier placement) {
        return new CrownCompetition(region, root, source, guides).place(placement);
    }

    public static CrownCompetition current(WorldGenLevel level, BlockPos origin) {
        var c = ACTIVE.isBound() ? ACTIVE.get() : null;
        return c != null && c.region == level && origin.getX() == c.own.x && origin.getZ() == c.own.z ? c : null;
    }

    public static boolean ignoresCover(WorldGenLevel level, BlockState s) {
        var c = ACTIVE.isBound() ? ACTIVE.get() : null;
        return c != null && c.region == level && (terrainCover(s) || s.is(Blocks.BAMBOO) || s.is(Blocks.BAMBOO_SAPLING)
                || s.getBlock() instanceof dev.freshgenerator.tree.DynamicBranchBlock);
    }

    /** A neighbouring decoration pass may already have planted flowers. A non-replaceable
     * peony hid the soil below it, turning a one-block rise into a nine-block drop.
     * Ignoring a plant for relief and shade does not grant permission to overwrite it. */
    public static boolean terrainCover(BlockState s) {
        return cover(s) || s.getBlock() instanceof VegetationBlock && s.getFluidState().isEmpty();
    }

    /** Dry ground cover that a wild tree can displace. */
    public static boolean cover(BlockState s) {
        return s.getFluidState().isEmpty() && (s.is(Blocks.WILDFLOWERS) || s.is(Blocks.PINK_PETALS)
                || s.is(Blocks.MOSS_CARPET) || s.is(Blocks.LEAF_LITTER) || s.is(Blocks.VINE) || s.is(Blocks.SHORT_GRASS)
                || s.is(Blocks.TALL_GRASS) || s.is(Blocks.FERN) || s.is(Blocks.LARGE_FERN) || s.is(Blocks.MELON)
                || s.is(Blocks.CAVE_VINES) || s.is(Blocks.CAVE_VINES_PLANT) || s.is(Blocks.PALE_HANGING_MOSS)
                || s.is(Blocks.SPORE_BLOSSOM)
                || s.is(Blocks.GLOW_LICHEN) || s.is(Blocks.FIREFLY_BUSH) || s.is(Blocks.BROWN_MUSHROOM)
                || s.is(Blocks.RED_MUSHROOM) || s.is(Blocks.SMALL_DRIPLEAF)
                || s.is(Blocks.BIG_DRIPLEAF) || s.is(Blocks.BIG_DRIPLEAF_STEM));
    }

    /** Both planned branches compete by rank. An unplanned deflection yields to any
     * planned branch. Two deflections use distance with a one-face safety margin.
     * Leaves are free to overlap and don't block another tree's skeleton. */
    public boolean ownsWood(int x, int y, int z) {
        int wx = x + own.x, wz = z + own.z;
        boolean proposed = predicted.contains(wx, y, wz);
        for (var rival : rivals) {
            Anchor q = rival.candidate;
            Guide shape = rival.shape;
            int horizontal = Math.max(Math.abs(q.x - wx), Math.abs(q.z - wz));
            if (horizontal <= shape.radius + 1 && y >= shape.low - 1 && y <= shape.high + 1
                    && (!proposed || q.precedes(own)) && shape.touches(wx, y, wz)) return false;
            if (proposed) continue;
            int dx = q.x - own.x, dz = q.z - own.z;
            int their = (dx - x) * (dx - x) + (dz - z) * (dz - z);
            if (their - (x * x + z * z) <= Math.max(Math.abs(dx), Math.abs(dz))) return false;
        }
        return true;
    }
}
