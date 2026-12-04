package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.hydro.BaseTerrain;
import dev.freshgenerator.core.hydro.HydroModel;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.world.level.levelgen.RandomState;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Map;
import java.util.WeakHashMap;

/** Whether the sea-level water at a place is the sea or a pocket cut off from it (CoastBiomes). Ground below the sea
 * holds sea-level water in the current world; on a CELL-block grid of the ground before the rivers (BaseTerrain, the
 * ground the game builds) the water cells form regions, and a region of at least OCEAN_CELLS cells (about 1 km2) is the
 * sea's. Distance rings could not tell them apart (the pond of seed 31337 X-580 Z-4100 lies 770 blocks from the arms of
 * an inland sea on both sides of its isthmus), nor could continentalness (a strait below the sea where it already reads
 * as land cut a 1 km2 bay of seed 42 X-2660 Z-1150 off the ocean). The verdict is a property of the region (any start
 * reaches the threshold of a large region, exhausts a small one), so it does not depend on the order chunks are
 * generated in; each region is explored once and remembered per world in a direct-mapped table (tag + verdict, written
 * atomically). */
public final class SeaReach {
    public static final int CELL = 32, OCEAN_CELLS = 1024;
    private static final double WATER = HydroModel.SEA_LEVEL - 0.5;
    private static final int SLOT_BITS = 9, SLOT_MASK = (1 << SLOT_BITS) - 1;
    private static final long VALID = 1L << 40, OPEN = 1L << 41;
    private static final VarHandle SLOT = MethodHandles.arrayElementVarHandle(long[].class);
    private static final Map<RandomState, SeaReach> WORLDS = new WeakHashMap<>();

    private final BaseTerrain terrain;
    private final long[] memo = new long[1 << (2 * SLOT_BITS)];

    private SeaReach(BaseTerrain terrain) { this.terrain = terrain; }
    /** A sea reach on a given ground, not shared (tests). */
    static SeaReach forTerrain(BaseTerrain terrain) { return new SeaReach(terrain); }

    /** The sea reach of a world (one per RandomState, on its drainage model's ground). */
    public static SeaReach of(RandomState state, BaseTerrain terrain) {
        synchronized (WORLDS) {
            return WORLDS.computeIfAbsent(state, s -> new SeaReach(terrain));
        }
    }

    /** The cell centre lies on the ground grid (a multiple of 4): its height is that grid corner, one evaluation instead
     * of the four corners of an interpolation (code review 29.11 #4; the same value). */
    private boolean water(int ci, int cj) { return terrain.corner(ci * CELL + CELL / 2, cj * CELL + CELL / 2) < WATER; }

    /** Whether the sea-level water at or next to the column (x, z) belongs to the sea; true (no change) without any.
     * The column's own cell, else the nearest ring of cells round it that holds water (biomes and shores are finer than
     * the grid): sea if any water cell of that ring is the sea's. The first water cell of the ring decided before (code
     * review 29.11 #6): a pocket north or west of a sea beach took the beach off the sea. */
    public boolean open(int x, int z) { return reach(x, z) != POCKET; }

    /** Answers of reach and known: the sea-level water next to the column is the sea's, a pocket's, or there is none. */
    public static final int SEA = 1, POCKET = 0, NO_WATER = 2;
    /** Like open, but tells "no sea-level water within two cells" (NO_WATER: about 64-96 blocks) from the sea: a beach
     * there lies on dry land far from any shore (seed 3826903492542346437 X-1250 Z-262: patches of beach sand in a birch
     * forest at Y64, the sea 150-250 blocks away; user screenshots 04.12). */
    public int reach(int x, int z) {
        int ci = Math.floorDiv(x, CELL), cj = Math.floorDiv(z, CELL);
        for (int r = 0; r <= 2; r++) {
            boolean any = false;
            for (int dj = -r; dj <= r; dj++) for (int di = -r; di <= r; di++) {
                if (Math.max(Math.abs(di), Math.abs(dj)) != r || !water(ci + di, cj + dj)) continue;
                if (region(ci + di, cj + dj)) return SEA;
                any = true;
            }
            if (any) return POCKET;
        }
        return NO_WATER;
    }

    /** The answer of reach(x, z) if it is already known (SEA, POCKET, NO_WATER, -1 unknown): never explores, never samples
     * beyond the memo and the cached ground - for the level's fallback resolver on the server thread. */
    public int known(int x, int z) {
        int ci = Math.floorDiv(x, CELL), cj = Math.floorDiv(z, CELL);
        for (int r = 0; r <= 2; r++) {
            boolean any = false, unknown = false;
            for (int dj = -r; dj <= r; dj++) for (int di = -r; di <= r; di++) {
                if (Math.max(Math.abs(di), Math.abs(dj)) != r) continue;
                long m = lookup(ci + di, cj + dj);
                if (m != 0) {
                    if ((m & OPEN) != 0) return 1;
                    any = true;
                    continue;
                }
                int cx = (ci + di) * CELL + CELL / 2, cz = (cj + dj) * CELL + CELL / 2;
                // Ground not computed yet, or water whose region is not explored yet: the answer is not known.
                if (!terrain.cached(cx, cz) || terrain.corner(cx, cz) < WATER) unknown = true;
            }
            if (unknown) return -1;
            if (any) return 0;
        }
        return NO_WATER;
    }

    private boolean region(int ci, int cj) {
        long known = lookup(ci, cj);
        if (known != 0) return (known & OPEN) != 0;
        LongOpenHashSet seen = new LongOpenHashSet();
        long[] queue = new long[64];
        int head = 0, tail = 0, waveEnd = 0;
        long start = pack(ci, cj);
        seen.add(start); queue[tail++] = start;
        boolean open = false;
        while (head < tail) {
            // The FIFO visits the region wave by wave; the ground of the next wave is computed first on free cores
            // (code review 29.11 #2: the walk runs on the server thread for /locate, explorer maps and dolphins, 30 ms
            // per fresh region on average and up to 160 ms on one core). The walk, its order and its verdict are unchanged.
            if (head == waveEnd) { prefetchWave(queue, head, tail, seen); waveEnd = tail; }
            long k = queue[head++];
            int i = (int) (k >> 32), j = (int) k;
            // A cell already decided belongs to the same region (a connected component): its verdict is the region's.
            long m = lookup(i, j);
            if (m != 0) { open = (m & OPEN) != 0; break; }
            if (seen.size() >= OCEAN_CELLS) { open = true; break; }
            for (int d = 0; d < 4; d++) {
                int ni = i + (d == 0 ? 1 : d == 1 ? -1 : 0), nj = j + (d == 2 ? 1 : d == 3 ? -1 : 0);
                long n = pack(ni, nj);
                if (seen.contains(n) || !water(ni, nj)) continue;
                seen.add(n);
                if (tail == queue.length) queue = java.util.Arrays.copyOf(queue, queue.length * 2);
                queue[tail++] = n;
            }
        }
        for (long k : seen) store((int) (k >> 32), (int) k, open);
        return open;
    }

    /** The cell centres the walk reads next (unseen neighbours of the queued cells [from, to)), computed on free cores:
     * only the ground cache is filled. */
    private void prefetchWave(long[] queue, int from, int to, LongOpenHashSet seen) {
        long[] want = new long[4 * (to - from)];
        int n = 0;
        for (int q = from; q < to; q++) {
            int i = (int) (queue[q] >> 32), j = (int) queue[q];
            for (int d = 0; d < 4; d++) {
                int ni = i + (d == 0 ? 1 : d == 1 ? -1 : 0), nj = j + (d == 2 ? 1 : d == 3 ? -1 : 0);
                if (seen.contains(pack(ni, nj))) continue;
                want[n++] = (long) (ni * CELL + CELL / 2) << 32 | ((nj * CELL + CELL / 2) & 0xffffffffL);
            }
        }
        terrain.prefetch(want, n);
    }

    private static long pack(int i, int j) { return (long) i << 32 | (j & 0xffffffffL); }
    private long lookup(int i, int j) {
        int slot = (i & SLOT_MASK) | (j & SLOT_MASK) << SLOT_BITS;
        long e = (long) SLOT.getOpaque(memo, slot);
        return (e & VALID) != 0 && (e & 0xFFFFFFFFFFL) == tag(i, j) ? e : 0;
    }
    private void store(int i, int j, boolean open) {
        int slot = (i & SLOT_MASK) | (j & SLOT_MASK) << SLOT_BITS;
        SLOT.setOpaque(memo, slot, VALID | (open ? OPEN : 0) | tag(i, j));
    }
    /** High bits of both indices (20 bits each; the low SLOT_BITS choose the slot). */
    private static long tag(int i, int j) { return ((long) ((i >> SLOT_BITS) & 0xFFFFF) << 20) | ((j >> SLOT_BITS) & 0xFFFFF); }
}
