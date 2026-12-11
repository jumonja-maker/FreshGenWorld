package dev.freshgenerator.core;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.concurrent.ConcurrentHashMap;

/** Island climate (user request 23.11): a small island takes the dominant climate of its land as a whole instead of
 * being cut in two by a climate border running across it - a mostly wintry island is wintry from shore to shore.
 * <p>Land is found on a 32-block cell grid from a climate-independent ground height (the native height, so there
 * is no feedback through climate-driven relief). Connectivity runs over the <i>core</i> of the land (land cells whose
 * four neighbours are land too): a beach or an isthmus narrower than about two cells does not join an island to the
 * mainland. A core component of at most MAX_CELLS cells (about 4 km²) is an island; the coastal fringe (land that is
 * not core) belongs to the island of an adjacent core cell. Every island cell gets the offset that brings the local
 * zone temperature and moisture to the island's median over its core (fully up to FULL_CELLS, fading out toward
 * MAX_CELLS, so island size has no threshold). Offsets are 0 at sea, on islets without a core and on large land; the
 * field interpolates them bilinearly between cell centres, so the coast has no step and local detail is kept.
 * <p>Pure function of the inputs: the island median is taken over sorted values, so every cell of an island sees the
 * same value whatever cell or thread found it first; caches only memoize. */
public final class IslandClimate {
    public interface Inputs {
        double height(int x, int z);
        double temperature(int x, int z);
        double moisture(int x, int z);
    }
    public static final int CELL = 32, MAX_CELLS = 4096, FULL_CELLS = 1536;
    public static final double SEA = 62.5;
    /** Entries of all three memo tables together before they are cleared (about 70 MB). The limit counted only the
     * cell offsets, while the land flags and island records grew several hundred times faster under scattered queries
     * (code audit 24.11: 64 cells against 102 000 other entries on three seeds). Clearing all three is consistent: every
     * value is recomputed identically (an island marked mainland is larger than MAX_CELLS from any of its cells). */
    static final int CACHE_LIMIT = 1 << 20;
    private static final int[] DX = {1, -1, 0, 0}, DZ = {0, 0, 1, -1};

    private record Offset(float temperature, float moisture) { }
    private static final Offset ZERO = new Offset(0, 0);
    /** Island of a core component: median climate over its core and the weight of the island climate. */
    private record Island(double temperature, double moisture, double weight) { }
    private static final Island MAINLAND = new Island(0, 0, 0);

    private final Inputs inputs;
    private final ConcurrentHashMap<Long, Offset> cells = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Island> islands = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Boolean> landCells = new ConcurrentHashMap<>();

    public IslandClimate(Inputs inputs) { this.inputs = inputs; }

    /** Island temperature and moisture of a column (the density function adds offset() to its own sample of the
     * local field instead: same value, through the caches of the caller). */
    public double temperature(int x, int z) { return apply(inputs.temperature(x, z), offset(x, z, true), -1, 1); }
    public double moisture(int x, int z) { return apply(inputs.moisture(x, z), offset(x, z, false), -1, 1); }
    /** Local value with the island offset, kept inside the bounds of the local field (unchanged without offset). */
    public static double apply(double local, double offset, double min, double max) {
        if (offset == 0) return local;
        double v = local + offset;
        return v < min ? min : v > max ? max : v;
    }

    /** Bilinear offset between the four surrounding cell centres (0 on large land and at sea). */
    public double offset(int x, int z, boolean temperature) {
        int rx = x - (CELL >> 1), rz = z - (CELL >> 1);
        int cx = rx >> 5, cz = rz >> 5;
        NodeTable table = temperature ? fastT : fastM;
        float a = fast(table, cx, cz, temperature), b = fast(table, cx + 1, cz, temperature);
        float c = fast(table, cx, cz + 1, temperature), d = fast(table, cx + 1, cz + 1, temperature);
        if (a == 0 && b == 0 && c == 0 && d == 0) return 0;
        double tx = (rx & 31) * 0.03125, tz = (rz & 31) * 0.03125;
        return (a + (b - a) * tx) * (1 - tz) + (c + (d - c) * tx) * tz;
    }
    /** Cell offsets through lock-free direct-mapped tables in front of the cell memo: the climate is read by every
     * height sample of a lake fill, a ThreadLocal or a map lookup per sample cost generation several percent. */
    private final NodeTable fastT = new NodeTable(), fastM = new NodeTable();
    /** Lock-free direct-mapped 256x256 (8192x8192 blocks conflict-free, 512 KB) land & mainland state table: eliminates
     * boxed Long allocations in land()/island() BFS and prevents MAINLAND entries from bloating ConcurrentHashMaps past
     * CACHE_LIMIT and triggering full cache wipes mid-generation. */
    private static final int ST_BITS = 8, ST_MASK = (1 << ST_BITS) - 1, ST_TAG_BITS = 13, ST_TAG_MASK = (1 << ST_TAG_BITS) - 1;
    private static final int ST_TAG_MIN = -(1 << (ST_TAG_BITS - 1)), ST_TAG_MAX = (1 << (ST_TAG_BITS - 1)) - 1, ST_VALID = 1 << 30;
    private static final int ST_LAND_KNOWN = 1, ST_IS_LAND = 2, ST_MAINLAND = 4;
    private static final java.lang.invoke.VarHandle ST_SLOT = java.lang.invoke.MethodHandles.arrayElementVarHandle(long[].class);
    private final long[] cellState = new long[1 << (2 * ST_BITS)];

    private int readState(int cx, int cz) {
        int ti = cx >> ST_BITS, tj = cz >> ST_BITS;
        if (ti < ST_TAG_MIN || ti > ST_TAG_MAX || tj < ST_TAG_MIN || tj > ST_TAG_MAX) return 0;
        int slot = (cx & ST_MASK) | (cz & ST_MASK) << ST_BITS;
        int tag = ST_VALID | (ti & ST_TAG_MASK) << ST_TAG_BITS | (tj & ST_TAG_MASK);
        long e = (long) ST_SLOT.getOpaque(cellState, slot);
        return (int) (e >>> 32) == tag ? (int) e : 0;
    }
    private boolean setState(int cx, int cz, int addBits) {
        int ti = cx >> ST_BITS, tj = cz >> ST_BITS;
        if (ti < ST_TAG_MIN || ti > ST_TAG_MAX || tj < ST_TAG_MIN || tj > ST_TAG_MAX) return false;
        int slot = (cx & ST_MASK) | (cz & ST_MASK) << ST_BITS;
        int tag = ST_VALID | (ti & ST_TAG_MASK) << ST_TAG_BITS | (tj & ST_TAG_MASK);
        while (true) {
            long cur = (long) ST_SLOT.getVolatile(cellState, slot);
            long next = (int) (cur >>> 32) == tag ? (cur | addBits) : ((long) tag << 32) | addBits;
            if (cur == next || ST_SLOT.compareAndSet(cellState, slot, cur, next)) return true;
        }
    }
    private void markMainland(long cellKey) {
        int x = cx(cellKey), z = cz(cellKey);
        if (!setState(x, z, ST_LAND_KNOWN | ST_IS_LAND | ST_MAINLAND)) islands.putIfAbsent(hashed(cellKey), MAINLAND);
    }
    private float fast(NodeTable table, int cx, int cz, boolean temperature) {
        float v = table.get(cx, cz);
        if (v == v) return v;
        Offset o = cell(cx, cz);
        fastT.put(cx, cz, o.temperature); fastM.put(cx, cz, o.moisture);
        return temperature ? o.temperature : o.moisture;
    }

    private static long key(int cx, int cz) { return ((long) cx << 32) | (cz & 0xffffffffL); }
    private static int cx(long key) { return (int) (key >> 32); }
    private static int cz(long key) { return (int) key; }
    /** Map key: the cell key mixed bijectively. Long.hashCode of a packed (cx, cz) is cx ^ cz - every diagonal of
     * cells collides into one bin (tree bins, slow lookups on every climate sample). */
    private static long hashed(long key) { key *= 0x9E3779B97F4A7C15L; return key ^ (key >>> 29); }

    private static int centre(int c) { return c * CELL + CELL / 2; }

    Offset cell(int cx, int cz) {
        long h = hashed(key(cx, cz));
        Offset o = cells.get(h);
        if (o == null) {
            if ((long) cells.size() + islands.size() + landCells.size() > CACHE_LIMIT) { cells.clear(); islands.clear(); landCells.clear(); }
            o = compute(cx, cz);
            Offset prior = cells.putIfAbsent(h, o);
            if (prior != null) o = prior;
        }
        return o;
    }

    private boolean land(int cx, int cz) {
        int st = readState(cx, cz);
        if ((st & ST_LAND_KNOWN) != 0) return (st & ST_IS_LAND) != 0;
        int ti = cx >> ST_BITS, tj = cz >> ST_BITS;
        if (ti >= ST_TAG_MIN && ti <= ST_TAG_MAX && tj >= ST_TAG_MIN && tj <= ST_TAG_MAX) {
            boolean isLand = inputs.height(centre(cx), centre(cz)) >= SEA;
            setState(cx, cz, isLand ? (ST_LAND_KNOWN | ST_IS_LAND) : ST_LAND_KNOWN);
            return isLand;
        }
        long k = hashed(key(cx, cz));
        Boolean b = landCells.get(k);
        if (b != null) return b;
        b = inputs.height(centre(cx), centre(cz)) >= SEA;
        landCells.putIfAbsent(k, b);
        return b;
    }
    private boolean core(int cx, int cz) {
        if (!land(cx, cz)) return false;
        for (int d = 0; d < 4; d++) if (!land(cx + DX[d], cz + DZ[d])) return false;
        return true;
    }

    private Offset compute(int cx, int cz) {
        if (!land(cx, cz)) return ZERO;
        Island island = null;
        if (core(cx, cz)) island = island(cx, cz);
        else {
            // Coastal fringe: the island of an adjacent core cell (the lowest key, deterministic).
            long best = Long.MAX_VALUE;
            for (int d = 0; d < 4; d++) { int nx = cx + DX[d], nz = cz + DZ[d]; if (core(nx, nz)) best = Math.min(best, key(nx, nz)); }
            if (best != Long.MAX_VALUE) island = island(cx(best), cz(best));
        }
        if (island == null || island.weight == 0) return ZERO;
        int x = centre(cx), z = centre(cz);
        return new Offset((float) (island.weight * (island.temperature - inputs.temperature(x, z))),
                (float) (island.weight * (island.moisture - inputs.moisture(x, z))));
    }

    /** Island of a core cell (memoized for every core cell of the component). */
    private Island island(int cx, int cz) {
        if ((readState(cx, cz) & ST_MAINLAND) != 0) return MAINLAND;
        long start = key(cx, cz);
        // O(1) mainland frontier fast path: any neighbor already tagged ST_MAINLAND is a core cell of the mainland
        // component, so this core cell joins it immediately without allocating BFS arrays (cuts 1.78 GB on massif).
        for (int d = 0; d < 4; d++) {
            if ((readState(cx + DX[d], cz + DZ[d]) & ST_MAINLAND) != 0) {
                markMainland(start);
                return MAINLAND;
            }
        }
        Island known = islands.get(hashed(start));
        if (known != null) return known;
        // The cells seen in a primitive set with a mixed hash and the queue in an array (a HashSet<Long> of packed cell
        // keys hashed to cx ^ cz: its bins turned into trees, bench 29.11). Same walk, same order.
        CellSet seen = new CellSet();
        long[] queue = new long[64];
        int head = 0, tail = 0;
        seen.add(start); queue[tail++] = start;
        while (head < tail) {
            long c = queue[head++];
            for (int d = 0; d < 4; d++) {
                int nx = cx(c) + DX[d], nz = cz(c) + DZ[d];
                long n = key(nx, nz);
                if (seen.contains(n) || !core(nx, nz)) continue;
                if ((readState(nx, nz) & ST_MAINLAND) != 0 || (!islands.isEmpty() && islands.get(hashed(n)) == MAINLAND)) {
                    for (int i = 0; i < tail; i++) markMainland(queue[i]);
                    return MAINLAND;
                }
                seen.add(n);
                if (tail == queue.length) queue = java.util.Arrays.copyOf(queue, queue.length * 2);
                queue[tail++] = n;
                if (seen.size() > MAX_CELLS) {
                    for (int i = 0; i < tail; i++) markMainland(queue[i]);
                    return MAINLAND;
                }
            }
        }
        // Dominant climate over the core: the median of every axis, so the climate of more than half of the island
        // wins at any biome threshold (the mean of a mostly wintry island could land on the warm side of the frost
        // line: 77 of 121 cells below -0.45, mean -0.437 - audit 23.11). Order-independent: values are sorted.
        long[] sorted = java.util.Arrays.copyOf(queue, tail);
        java.util.Arrays.sort(sorted);
        double[] ts = new double[sorted.length], ms = new double[sorted.length];
        int n = 0;
        for (long c : sorted) { int x = centre(cx(c)), z = centre(cz(c)); ts[n] = inputs.temperature(x, z); ms[n] = inputs.moisture(x, z); n++; }
        Island island = new Island(medianInPlace(ts), medianInPlace(ms), 1 - smooth(FULL_CELLS, MAX_CELLS, sorted.length));
        for (long c : sorted) islands.putIfAbsent(hashed(c), island);
        // The local result, never a re-read: a cache clear by another thread between the stores and a re-read gave
        // null, cached as "no island" for good (audit 23.11).
        Island known2 = islands.get(hashed(start));
        return known2 != null ? known2 : island;
    }

    /** Debug: core cells of the island a block position belongs to, 0 at sea or on an islet without core, -1 on large
     * land. */
    public int islandCells(int x, int z) {
        int cx = Math.floorDiv(x, CELL), cz = Math.floorDiv(z, CELL);
        if (!land(cx, cz)) return 0;
        long k = key(cx, cz);
        if (!core(cx, cz)) {
            long best = Long.MAX_VALUE;
            for (int d = 0; d < 4; d++) { int nx = cx + DX[d], nz = cz + DZ[d]; if (core(nx, nz)) best = Math.min(best, key(nx, nz)); }
            if (best == Long.MAX_VALUE) return 0;
            k = best;
        }
        if (island(cx(k), cz(k)) == MAINLAND) return -1;
        HashSet<Long> seen = new HashSet<>();
        ArrayDeque<Long> queue = new ArrayDeque<>();
        seen.add(k); queue.add(k);
        while (!queue.isEmpty()) {
            long c = queue.poll();
            for (int d = 0; d < 4; d++) {
                int nx = cx(c) + DX[d], nz = cz(c) + DZ[d];
                long n = key(nx, nz);
                if (!seen.contains(n) && core(nx, nz)) { seen.add(n); queue.add(n); }
            }
        }
        return seen.size();
    }

    /** Open-addressing set of cell keys (linear probing, hashed() as the hash, at most half full, Long.MIN_VALUE sentinel). */
    private static final class CellSet {
        private static final long EMPTY = Long.MIN_VALUE;
        private long[] slots = new long[128];
        private int size;
        CellSet() { java.util.Arrays.fill(slots, EMPTY); }
        int size() { return size; }
        boolean contains(long k) {
            int mask = slots.length - 1;
            for (int i = (int) hashed(k) & mask; ; i = (i + 1) & mask) {
                long v = slots[i];
                if (v == k) return true;
                if (v == EMPTY) return false;
            }
        }
        void add(long k) {
            if (2 * (size + 1) > slots.length) grow();
            int mask = slots.length - 1;
            for (int i = (int) hashed(k) & mask; ; i = (i + 1) & mask) {
                long v = slots[i];
                if (v == k) return;
                if (v == EMPTY) { slots[i] = k; size++; return; }
            }
        }
        private void grow() {
            long[] old = slots;
            slots = new long[old.length * 2];
            java.util.Arrays.fill(slots, EMPTY);
            int mask = slots.length - 1;
            for (long v : old) {
                if (v == EMPTY) continue;
                int i = (int) hashed(v) & mask;
                while (slots[i] != EMPTY) i = (i + 1) & mask;
                slots[i] = v;
            }
        }
    }

    static double median(double[] v) { return medianInPlace(v.clone()); }
    private static double medianInPlace(double[] s) {
        java.util.Arrays.sort(s);
        int n = s.length;
        return n % 2 == 1 ? s[n / 2] : (s[n / 2 - 1] + s[n / 2]) / 2;
    }

    private static double smooth(double a, double b, double v) {
        double t = Math.max(0, Math.min(1, (v - a) / (b - a)));
        return t * t * (3 - 2 * t);
    }
}
