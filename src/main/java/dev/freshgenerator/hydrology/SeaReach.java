package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.hydro.BaseTerrain;
import dev.freshgenerator.core.hydro.HydroModel;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.world.level.levelgen.RandomState;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.ref.WeakReference;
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
    /** Enclosed sea-level basins that are both large (~0.4+ km2) and abyssal (floor < DEEP_FLOOR_Y) are inland seas,
     * not terrestrial-biome ponds (prevents 80-block-deep 0.7 km2 inland seas from receiving savanna/plains biome). */
    public static final int DEEP_SEA_CELLS = 384, DEEP_FLOOR_CELLS = 64;
    private static final double WATER = HydroModel.SEA_LEVEL - 0.5, DEEP_FLOOR_Y = 25.0;
    private static final int SLOT_BITS = 9, SLOT_MASK = (1 << SLOT_BITS) - 1;
    private static final long VALID = 1L << 40, OPEN = 1L << 41;
    private static final VarHandle SLOT = MethodHandles.arrayElementVarHandle(long[].class);
    // The live hydrology inputs own the reach. Neither index may own it: reach -> terrain would
    // otherwise keep the weak terrain key (and both memo tables) alive after closing a world.
    private static final Map<RandomState, WeakReference<SeaReach>> WORLDS = new WeakHashMap<>();
    private static final Map<BaseTerrain, WeakReference<SeaReach>> BY_TERRAIN = new WeakHashMap<>();
    private record Last(WeakReference<RandomState> state, WeakReference<SeaReach> reach) { }
    private static final java.util.concurrent.atomic.AtomicReferenceArray<Last> LAST = new java.util.concurrent.atomic.AtomicReferenceArray<>(4);

    private final BaseTerrain terrain;
    private final long[] memo = new long[1 << (2 * SLOT_BITS)];

    private SeaReach(BaseTerrain terrain) { this.terrain = terrain; }
    /** Shared sea reach for a BaseTerrain (reused by HydroModel.sampleNode and CoastBiomes/IslandBiomes). */
    static SeaReach forTerrain(BaseTerrain terrain) {
        synchronized (WORLDS) {
            WeakReference<SeaReach> ref = BY_TERRAIN.get(terrain);
            SeaReach reach = ref == null ? null : ref.get();
            if (reach == null) {
                reach = new SeaReach(terrain);
                BY_TERRAIN.put(terrain, new WeakReference<>(reach));
            }
            return reach;
        }
    }

    /** The sea reach of a world (one per RandomState, sharing its drainage model's BaseTerrain instance). */
    public static SeaReach of(RandomState state, BaseTerrain terrain) {
        int slot = System.identityHashCode(state) & 3;
        Last l = LAST.getAcquire(slot);
        if (l != null && l.state.get() == state) {
            SeaReach r = l.reach.get();
            if (r != null) return r;
        }
        SeaReach reach;
        synchronized (WORLDS) {
            WeakReference<SeaReach> ref = WORLDS.get(state);
            reach = ref == null ? null : ref.get();
            if (reach == null) {
                reach = forTerrain(terrain);
                WORLDS.put(state, new WeakReference<>(reach));
            }
        }
        LAST.setRelease(slot, new Last(new WeakReference<>(state), new WeakReference<>(reach)));
        return reach;
    }

    /** Drops the last-world shortcut when a server stops. */
    public static void clearLast() { for (int i = 0; i < 4; i++) LAST.setRelease(i, null); }


    /** The cell centre lies on the ground grid (a multiple of 4): its height is that grid corner, one evaluation instead
     * of the four corners of an interpolation (code review 29.11 #4; the same value). */
    private boolean water(int ci, int cj) { return terrain.corner(ci * CELL + CELL / 2, cj * CELL + CELL / 2) < WATER; }

    /** Whether the sea-level water at or next to the column (x, z) belongs to the open sea (false for enclosed inland
     * pockets and dry land far from any sea-level water, matching {@code CoastForms.OpenSea.open}). */
    public boolean open(int x, int z) { return reach(x, z) == SEA; }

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
        int head = 0, tail = 0, waveEnd = 0, deepCells = 0;
        long start = pack(ci, cj);
        seen.add(start); queue[tail++] = start;
        if (terrain.corner(ci * CELL + CELL / 2, cj * CELL + CELL / 2) < DEEP_FLOOR_Y) deepCells++;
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
            if (seen.size() >= OCEAN_CELLS || (seen.size() >= DEEP_SEA_CELLS && deepCells >= DEEP_FLOOR_CELLS)) { open = true; break; }
            for (int d = 0; d < 4; d++) {
                int ni = i + (d == 0 ? 1 : d == 1 ? -1 : 0), nj = j + (d == 2 ? 1 : d == 3 ? -1 : 0);
                long n = pack(ni, nj);
                if (seen.contains(n)) continue;
                double nh = terrain.corner(ni * CELL + CELL / 2, nj * CELL + CELL / 2);
                if (nh >= WATER) continue;
                seen.add(n);
                if (nh < DEEP_FLOOR_Y) deepCells++;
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

    /** Fine walk of narrow inlets (fjords, core/Fjords): a fjord 40-90 blocks wide and winding falls between the centres
     * of the CELL grid, so its water read as a pocket and kept the forest of the coast over it (seed 5551234 X-1915
     * Z6450). The water nodes of a FINE grid (4-connected) from the column are walked until a node lies in a CELL of the
     * sea's region or the walk passes FINE_CAP nodes (a large water body is the sea's, as in region). The verdict is a
     * property of the fine component (any start exhausts a small one or passes the cap of a large one), so it does not
     * depend on the order chunks are generated in; it is remembered for every node walked. Only for deep water read as
     * a pocket (CoastBiomes.drowned): rare. The cap is the area of OCEAN_CELLS (the same "large water is the sea's" as the
     * coarse walk: a smaller cap let an inland lake of 0.4-1 km2 deeper than Y57 read as sea, audit of ef0fbd02); the
     * verdicts live in a direct-mapped table like the coarse ones (no map with a packed key, no unbounded growth). */
    public static final int FINE = 8, FINE_CAP = OCEAN_CELLS * (CELL / FINE) * (CELL / FINE);
    private static final int FINE_BITS = 8, FINE_MASK = (1 << FINE_BITS) - 1;
    private final long[] fineMemo = new long[1 << (2 * FINE_BITS)];
    private long fineLookup(int i, int j) {
        int slot = (i & FINE_MASK) | (j & FINE_MASK) << FINE_BITS;
        long e = (long) SLOT.getOpaque(fineMemo, slot);
        return (e & VALID) != 0 && (e & 0xFFFFFFFFFFL) == fineTag(i, j) ? e : 0;
    }
    /** A verdict of a fine node, and for a pocket the offset of its anchor from the node (ANCHOR_BITS bits each, signed;
     * ANCHOR_NONE when it is not known or too far). */
    private void fineStore(int i, int j, boolean open, long anchor) {
        int slot = (i & FINE_MASK) | (j & FINE_MASK) << FINE_BITS;
        long a = ANCHOR_NONE;
        if (!open && anchor != Long.MIN_VALUE) {
            long di = (int) (anchor >> 32) - (long) i, dj = (int) anchor - (long) j;
            if (Math.abs(di) < ANCHOR_RANGE && Math.abs(dj) < ANCHOR_RANGE)
                a = (di & ANCHOR_MASK) | (dj & ANCHOR_MASK) << ANCHOR_BITS;
        }
        SLOT.setOpaque(fineMemo, slot, VALID | (open ? OPEN : 0) | fineTag(i, j) | a << ANCHOR_SHIFT);
    }
    private static final int ANCHOR_BITS = 11, ANCHOR_SHIFT = 42;
    private static final long ANCHOR_MASK = (1L << ANCHOR_BITS) - 1, ANCHOR_RANGE = 1L << (ANCHOR_BITS - 1),
            ANCHOR_NONE = ANCHOR_RANGE | ANCHOR_RANGE << ANCHOR_BITS;
    private static boolean anchorKnown(long m) { return (m >>> ANCHOR_SHIFT) != ANCHOR_NONE; }
    private static int anchorDi(long m) { return (int) (((m >>> ANCHOR_SHIFT) & ANCHOR_MASK) << (64 - ANCHOR_BITS) >> (64 - ANCHOR_BITS)); }
    private static int anchorDj(long m) { return (int) (((m >>> (ANCHOR_SHIFT + ANCHOR_BITS)) & ANCHOR_MASK) << (64 - ANCHOR_BITS) >> (64 - ANCHOR_BITS)); }
    private static long fineTag(int i, int j) { return ((long) ((i >> FINE_BITS) & 0xFFFFF) << 20) | ((j >> FINE_BITS) & 0xFFFFF); }
    private boolean fineWater(int i, int j) { return terrain.corner(i * FINE, j * FINE) < WATER; }
    public boolean fineSea(int x, int z) {
        int si = Math.floorDiv(x + FINE / 2, FINE), sj = Math.floorDiv(z + FINE / 2, FINE);
        if (!fineWater(si, sj)) return false;
        long start = pack(si, sj);
        long known = fineLookup(si, sj);
        if (known != 0) return (known & OPEN) != 0;
        LongOpenHashSet seen = new LongOpenHashSet();
        long[] queue = new long[256];
        int head = 0, tail = 0;
        seen.add(start); queue[tail++] = start;
        boolean open = false, exhausted = false;
        long anchor = Long.MIN_VALUE;
        while (true) {
            if (head == tail) { exhausted = true; break; }
            long k = queue[head++];
            int i = (int) (k >> 32), j = (int) k;
            long m = k == start ? 0 : fineLookup(i, j);
            if (m != 0) {
                open = (m & OPEN) != 0;
                // A node of the same component already walked: its anchor is the component's.
                if (!open && anchorKnown(m)) anchor = pack(i + anchorDi(m), j + anchorDj(m));
                break;
            }
            // The sea is reached at the centre of a CELL of its region in open water (its eight neighbour cells water too):
            // any node of such a cell, or a centre by the shore, took a lake 30 blocks behind the shore for the sea - the
            // coarse cells step over a strip of land narrower than CELL (audit of d1251369 item 10, seed 4417733 X562
            // Z1764: an ocean biome and the sea's partial ice on a closed lake).
            int ci = Math.floorDiv(i * FINE, CELL), cj = Math.floorDiv(j * FINE, CELL);
            if (i * FINE == ci * CELL + CELL / 2 && j * FINE == cj * CELL + CELL / 2 && openWater(ci, cj) && region(ci, cj)) { open = true; break; }
            if (seen.size() >= FINE_CAP) { open = true; break; }
            for (int d = 0; d < 4; d++) {
                int ni = i + (d == 0 ? 1 : d == 1 ? -1 : 0), nj = j + (d == 2 ? 1 : d == 3 ? -1 : 0);
                long n = pack(ni, nj);
                if (seen.contains(n) || !fineWater(ni, nj)) continue;
                seen.add(n);
                if (tail == queue.length) queue = java.util.Arrays.copyOf(queue, queue.length * 2);
                queue[tail++] = n;
            }
        }
        if (exhausted && !open) {
            // The whole pocket was walked: its least node is its anchor (the same from any start).
            anchor = Long.MAX_VALUE;
            for (long k : seen) anchor = Math.min(anchor, k);
        }
        for (long k : seen) fineStore((int) (k >> 32), (int) k, open, anchor);
        return open;
    }

    /** The anchor of the pocket that holds the water at (x, z) - the least node of its fine component, the same whatever
     * column asks - or Long.MIN_VALUE when that water is the sea's, there is none at its node or the anchor lies too far
     * off to be kept with the node. The coast biomes give the water of one pocket one biome by it (audit of 4970713a: a
     * sea-level lake of 1 km lay under taiga, tundra, cold steppe and forest in 4-block cells, seed 4417733 X700 Z4450). */
    public long fineAnchor(int x, int z) {
        int si = Math.floorDiv(x + FINE / 2, FINE), sj = Math.floorDiv(z + FINE / 2, FINE);
        if (!fineWater(si, sj)) return Long.MIN_VALUE;
        long m = fineLookup(si, sj);
        if (m == 0) { fineSea(x, z); m = fineLookup(si, sj); }
        if (m == 0 || (m & OPEN) != 0 || !anchorKnown(m)) return Long.MIN_VALUE;
        return pack(si + anchorDi(m), sj + anchorDj(m));
    }
    /** Points of the land round the pocket of an anchor (block coordinates packed x << 32 | z): from each land node beside
     * its water, two nodes farther in (the land itself, past its shore), at most max of them spread evenly over the shore
     * in a fixed order. Walks the whole pocket once (the coast biomes keep the answer per pocket). */
    public long[] fineShore(long anchor, int max) {
        int ai = (int) (anchor >> 32), aj = (int) anchor;
        if (!fineWater(ai, aj)) return new long[0];
        LongOpenHashSet seen = new LongOpenHashSet(), land = new LongOpenHashSet();
        it.unimi.dsi.fastutil.longs.LongArrayList points = new it.unimi.dsi.fastutil.longs.LongArrayList();
        long[] queue = new long[256];
        int head = 0, tail = 0;
        seen.add(anchor); queue[tail++] = anchor;
        while (head < tail && seen.size() < FINE_CAP) {
            long k = queue[head++];
            int i = (int) (k >> 32), j = (int) k;
            for (int d = 0; d < 4; d++) {
                int di = d == 0 ? 1 : d == 1 ? -1 : 0, dj = d == 2 ? 1 : d == 3 ? -1 : 0, ni = i + di, nj = j + dj;
                long n = pack(ni, nj);
                if (seen.contains(n)) continue;
                if (!fineWater(ni, nj)) {
                    if (land.add(n)) points.add((long) ((ni + 2 * di) * FINE) << 32 | (((nj + 2 * dj) * FINE) & 0xffffffffL));
                    continue;
                }
                seen.add(n);
                if (tail == queue.length) queue = java.util.Arrays.copyOf(queue, queue.length * 2);
                queue[tail++] = n;
            }
        }
        long[] all = points.toLongArray();
        java.util.Arrays.sort(all);
        if (all.length <= max) return all;
        long[] out = new long[max];
        for (int q = 0; q < max; q++) out[q] = all[(int) ((long) q * all.length / max)];
        return out;
    }

    /** Values kept per pocket by its anchor (the coast biomes' biome of its water): a direct-mapped table; a value pushed
     * out by another pocket is only made again (the same, it is a pure function of the anchor). */
    private record Kept(long anchor, int variant, Object value) { }
    private static final int KEPT_BITS = 12;
    private final java.util.concurrent.atomic.AtomicReferenceArray<Kept> kept = new java.util.concurrent.atomic.AtomicReferenceArray<>(1 << KEPT_BITS);
    public Object kept(long anchor, int variant, java.util.function.LongFunction<Object> make) {
        int slot = (int) (((anchor + variant) * 0x9E3779B97F4A7C15L) >>> (64 - KEPT_BITS));
        Kept k = kept.getAcquire(slot);
        if (k != null && k.anchor == anchor && k.variant == variant) return k.value;
        Object v = make.apply(anchor);
        kept.setRelease(slot, new Kept(anchor, variant, v));
        return v;
    }

    private boolean openWater(int ci, int cj) {
        for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) if (!water(ci + di, cj + dj)) return false;
        return true;
    }
    /** Whether the water at (x, z) is cut off from the sea by the fine walk: its node is water and never reaches the sea. */
    public boolean finePocket(int x, int z) {
        return fineWater(Math.floorDiv(x + FINE / 2, FINE), Math.floorDiv(z + FINE / 2, FINE)) && !fineSea(x, z);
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
