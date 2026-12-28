package dev.freshgenerator.core.hydro;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Drainage network on a jittered 32-block lattice (docs/hydrology-1.0.md, section 3.2).
 * <p>Every value is a pure function of the seed and the input fields; caches only memoize, so the result does
 * not depend on the order or the threads in which chunks are generated. Dependencies run between lattice nodes
 * (never between tiles), and recursive values are computed with explicit stacks.
 * <p>Pipeline: samples -> steepest-descent receivers -> terminal pits -> depressions (Priority-Flood from the
 * pit, fill-spill-merge through mutual spills) -> flow graph (lake interiors drain through one virtual basin
 * node to the rim) -> runoff-weighted accumulation -> channel heads (area vs slope, climate) inherited
 * downstream -> node water levels (monotone, bank-limited, backwater from receiving lakes and the sea). */
public final class HydroModel {
    public static final int SPACING = 32, TILE = 32, JITTER = 9, NODES = TILE * TILE;
    public static final double SEA_LEVEL = 63;
    /** Top water block of the sea (native fluid level 63 fills y < 63). */
    public static final int SEA_WATER = 62;
    public static final double OCEAN_CONTINENTS = -0.16;
    public static final double CELL_KM2 = SPACING * (double) SPACING / 1e6;
    static final int MAX_FLOOD = 24_000;
    static final int[] DX = {1, 1, 0, -1, -1, -1, 0, 1}, DZ = {0, 1, 1, 1, 0, -1, -1, -1};
    static final byte UNKNOWN = -1, PIT = 8, OCEAN = 9;
    public static final long NONE = Long.MIN_VALUE, OCEAN_ID = Long.MIN_VALUE + 1, BASIN_FLAG = Long.MIN_VALUE + 2;
    static final long DOWN_UNKNOWN = Long.MIN_VALUE + 3;
    public static final int NO_WATER = Integer.MIN_VALUE;

    final BaseTerrain terrain;
    final HydroInputs inputs;
    final long seed;
    private final boolean dryOnly;
    private final Object dryTileLock;
    private static final int DRY_SETTING_SIZE = 4096, DRY_SETTING_MASK = DRY_SETTING_SIZE - 1;
    private record SettingSlot(long key, HydroClimate.Setting setting) { }
    private final java.util.concurrent.atomic.AtomicReferenceArray<SettingSlot> drySettings;
    private final ConcurrentHashMap<Long, Tile> tiles = new ConcurrentHashMap<>();
    /** Keys of the node maps are hashed(node): a packed pair hashes as i ^ j in a HashMap and its bins turn into trees
     * along the diagonals (AGENTS.md, audit 01.12 M-3). */
    private final ConcurrentHashMap<Long, Flood> raw = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Group> groups = new ConcurrentHashMap<>();
    final ConcurrentHashMap<Long, HydroReach> reaches = new ConcurrentHashMap<>();

    public HydroModel(HydroInputs inputs, long seed) {
        this(inputs, seed, false);
    }
    public HydroModel(HydroInputs inputs, long seed, boolean dryOnly) {
        this(Objects.requireNonNull(inputs), new BaseTerrain(inputs), seed, 0, dryOnly);
    }
    private HydroModel(HydroInputs inputs, BaseTerrain terrain, long seed, int generation, boolean dryOnly) {
        this.inputs = inputs; this.terrain = terrain; this.seed = seed; this.generation = generation;
        this.dryOnly = dryOnly;
        this.dryTileLock = dryOnly ? new Object() : null;
        this.drySettings = dryOnly ? new java.util.concurrent.atomic.AtomicReferenceArray<>(DRY_SETTING_SIZE) : null;
        this.canyons = new SeaCanyons(inputs, terrain, seed);
        this.guyots = new SeaGuyots(inputs, terrain, seed);
    }
    public boolean isDryOnly() { return dryOnly; }
    HydroModel asDryOnly() { return dryOnly ? this : new HydroModel(inputs, terrain, seed, generation, true); }
    /** Submarine canyons of the margin and guyots of the abyssal plain (pure functions of the inputs and the seed). */
    final SeaCanyons canyons;
    final SeaGuyots guyots;
    public SeaCanyons canyons() { return canyons; }
    public SeaGuyots guyots() { return guyots; }
    /** The sea floor with the canyons cut into it and the guyots on it, from the floor before them (h0, the sea floor -
     * the caller keeps to sea columns). A guyot only stands where it rises above h0: the guyot's floor is never below h0,
     * and a max over it put back every canyon cut deeper than Y40 (code review 30.11). Pure: the monuments read it too. */
    public double seaFloor(int x, int z, double h0) {
        double f = canyons.floor(x, z, h0);
        if (h0 < SeaGuyots.LEVEL + SeaGuyots.LEVEL_SPAN) {
            double g = guyots.floor(x, z, h0);
            if (g > h0) f = Math.max(f, g);
        }
        return f;
    }
    /** An empty model on the same inputs and seed, sharing the exact terrain cache (a pure function of the inputs).
     * Bounded memory replaces a full model by a fresh one: every derived value is recomputed from scratch, as in a new
     * session. Forgetting only part of the derived state is not possible - a depression whose pits lay on kept and
     * forgotten tiles stayed half registered (code audit 24.11 F-1). */
    HydroModel fresh() { return new HydroModel(inputs, terrain, seed, generation + 1, dryOnly); }
    /** Renewals before this model (HydroField.renew): a query tile is ready only when the current model built it - after
     * a renewal the old tiles stay valid for the columns, but the fresh model holds none of their nodes (audit 01.12). */
    final int generation;
    public BaseTerrain terrain() { return terrain; }

    // ---------------------------------------------------------------- lattice

    static long node(int i, int j) { return ((long) i << 32) | (j & 0xffffffffL); }
    static int ni(long key) { return (int) (key >> 32); }
    static int nj(long key) { return (int) key; }
    static long nb(long key, int d) { return node(ni(key) + DX[d], nj(key) + DZ[d]); }

    static final class Tile {
        /** Tile indices (the recent-tile table checks them). */
        final int ti, tj;
        final int[] x = new int[NODES], z = new int[NODES];
        final float[] h = new float[NODES], c = new float[NODES], t = new float[NODES], m = new float[NODES], e = new float[NODES];
        final byte[] setting = new byte[NODES], recv = new byte[NODES], chan = new byte[NODES], hollow = new byte[NODES];
        /** Big waterfall planned on the reach leaving a node (its height) and the candidate height before the spacing
         * rule (bigFall, bigCandidate); -1 unknown. */
        final byte[] big = new byte[NODES], bigCand = new byte[NODES];
        final long[] term = new long[NODES], down = new long[NODES];
        /** Bit d: neighbour d drains into this node; -1 unknown. */
        final short[] donorBits = new short[NODES];
        final Group[] group = new Group[NODES];
        final float[] area = new float[NODES], flow = new float[NODES], water = new float[NODES], recvLevel = new float[NODES], bed = new float[NODES];
        /** Continuous climate parameters every node needs (HydroClimate.params): runoff, channel-head area,
         * width/depth factors and the permanent-water factor. Basin parameters are computed on demand at the
         * deepest node (paramsAt). */
        final float[] runoff = new float[NODES], chanArea = new float[NODES], widthK = new float[NODES], depthK = new float[NODES],
                wetK = new float[NODES];
        Tile(int ti, int tj) {
            this.ti = ti; this.tj = tj;
            Arrays.fill(recv, UNKNOWN); Arrays.fill(chan, UNKNOWN); Arrays.fill(hollow, UNKNOWN); Arrays.fill(term, NONE); Arrays.fill(down, DOWN_UNKNOWN);
            Arrays.fill(big, UNKNOWN); Arrays.fill(bigCand, UNKNOWN);
            Arrays.fill(donorBits, (short) -1);
            Arrays.fill(area, Float.NaN); Arrays.fill(flow, Float.NaN); Arrays.fill(water, Float.NaN);
            Arrays.fill(recvLevel, Float.NaN); Arrays.fill(bed, Float.NaN);
        }
    }

    private final ConcurrentHashMap<Long, java.util.concurrent.CompletableFuture<Tile>> buildingTile = new ConcurrentHashMap<>();

    Tile tile(long key) {
        int ti = ni(key) >> 5, tj = nj(key) >> 5;
        // A direct-mapped table of the tiles read last in front of the map: every node value goes through here, and a
        // map lookup with a boxed key was 2-4% of the samples of a fresh area (bench 29.11). Tiles are never removed
        // from a model (a full model is replaced whole), so a table entry stays the tile of its indices.
        int slot = (ti & RECENT_MASK) | (tj & RECENT_MASK) << RECENT_BITS;
        Tile t = recent.get(slot);
        if (t != null && t.ti == ti && t.tj == tj) return t;
        long tk = hashed(node(ti, tj));
        t = tiles.get(tk);
        if (t == null) t = sampleOnce(tk, ti, tj);
        recent.set(slot, t);
        return t;
    }
    /** Deduplicates concurrent sampling of the same model tile without holding a ConcurrentHashMap bin monitor across
     * sample()/HydroParallel.run() (eliminates 106 ms worker stalls under parallel chunk generation). Strict leaf. */
    private Tile sampleOnce(long tk, int ti, int tj) {
        var mine = new java.util.concurrent.CompletableFuture<Tile>();
        var other = buildingTile.putIfAbsent(tk, mine);
        if (other != null) return dev.freshgenerator.core.Waits.await(other);
        try {
            Tile t = tiles.get(tk);
            if (t == null) {
                t = sample(ti, tj);
                if (dryOnly) {
                    synchronized (dryTileLock) {
                        Tile prior = tiles.get(tk);
                        if (prior != null) {
                            t = prior;
                        } else {
                            if (tiles.size() >= HydroField.MAX_MODEL_TILES) {
                                tiles.clear();
                            }
                            tiles.put(tk, t);
                        }
                    }
                } else {
                    Tile prior = tiles.putIfAbsent(tk, t);
                    if (prior != null) t = prior;
                }
            }
            mine.complete(t);
            return t;
        } catch (RuntimeException | Error e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            buildingTile.remove(tk, mine);
        }
    }
    private static final int RECENT_BITS = 5, RECENT_MASK = (1 << RECENT_BITS) - 1;
    private final java.util.concurrent.atomic.AtomicReferenceArray<Tile> recent = new java.util.concurrent.atomic.AtomicReferenceArray<>(1 << (2 * RECENT_BITS));
    /** Map key of a packed (i, j): mixed bijectively. Long.hashCode of a packed pair is i ^ j, so the tiles of a
     * region collide in a few bins (tree bins on the hottest lookup of the model). */
    static long hashed(long key) { key *= 0x9E3779B97F4A7C15L; return key ^ (key >>> 29); }
    static int idx(long key) { return (ni(key) & 31) + ((nj(key) & 31) << 5); }

    private static final int[] AVG_X = {0, 12, -12, 0, 0}, AVG_Z = {0, 0, 0, 12, -12};
    /** The samples of a model tile, row by row on free cores (HydroParallel): each node is a pure function of its
     * position written to its own slots, so the tile is the same whichever thread samples which row. */
    private Tile sample(int ti, int tj) {
        Tile tile = new Tile(ti, tj);
        HydroParallel.run(TILE, b -> { for (int a = 0; a < TILE; a++) sampleNode(tile, ti, tj, a, b); });
        return tile;
    }
    private void sampleNode(Tile tile, int ti, int tj, int a, int b) {
        {
            int i = ti * TILE + a, j = tj * TILE + b, k = a + TILE * b;
            int x = i * SPACING + SPACING / 2 + jitter(i, j, 0x51ED), z = j * SPACING + SPACING / 2 + jitter(i, j, 0x7A3B);
            // A rift crossing the cell takes its node onto its floor (inside the cell): the lattice sees rifts narrower
            // than its spacing as a chain of pits, and rivers end in them instead of being carried over a chasm.
            int[] sunk = inputs.snap(i * SPACING + SPACING / 2, j * SPACING + SPACING / 2, SPACING / 2);
            if (sunk != null) { x = sunk[0]; z = sunk[1]; }
            tile.x[k] = x; tile.z[k] = z;
            // Node elevation: a 5-point average (radius 12) - sub-lattice relief does not create false pits.
            // Sampled directly (5 field evaluations, not 20 grid corners): a lattice-level estimate needs no exact
            // block-scale interpolation (block-scale checks use BaseTerrain). A node on a rift floor takes the floor.
            // Beside a rift its floor is left out of the average: one sample on a floor 90 blocks down set the node 20
            // blocks under the ground and its river was incised that deep beside the rift.
            double h;
            if (sunk != null) h = inputs.height(x, z);
            else {
                double sum = 0; int n = 0;
                for (int s = 0; s < 5; s++) {
                    int sx = x + AVG_X[s], sz = z + AVG_Z[s];
                    if (s > 0 && inputs.sink(sx, sz)) continue;
                    sum += inputs.height(sx, sz); n++;
                }
                h = sum / n;
            }
            tile.h[k] = (float) h;
            tile.c[k] = (float) inputs.continents(x, z);
            tile.t[k] = (float) inputs.temperature(x, z);
            tile.m[k] = (float) inputs.moisture(x, z);
            double e = inputs.erosion(x, z);
            // Warm/hot flat lowlands away from the sea lose mangrove_swamp (LandBiomeRules.correct -> DRY_EROSION 0.30):
            // gate warm WETLAND inside HydroClimate.params too so the blend box stays continuous across e=0.55 / h=75 (iter51).
            boolean seaNear = !(tile.t[k] >= 0.2 - HydroClimate.BLEND_T && e > 0.55 - HydroClimate.BLEND_E && h < 75 + HydroClimate.BLEND_H)
                    || inputs.seaNear(x, z);
            tile.e[k] = (float) e;
            tile.setting[k] = (byte) (HydroClimate.setting(tile.t[k], tile.m[k], e, h, seaNear).ordinal() | (seaNear ? 0 : 0x80));
            HydroClimate.Params p = HydroClimate.params(tile.t[k], tile.m[k], e, h, seaNear);
            // Rain that soaks into a young volcanic cone does not run off (HydroInputs.infiltration).
            tile.runoff[k] = (float) (p.runoff() * (1 - inputs.infiltration(x, z)));
            tile.chanArea[k] = (float) p.channelArea(); tile.widthK[k] = (float) p.widthK();
            tile.depthK[k] = (float) p.depthK(); tile.wetK[k] = (float) p.wetK();
        }
    }
    private int jitter(int i, int j, int salt) {
        long v = hash(seed ^ salt, i, j);
        return (int) Math.round(((v >>> 11) * 0x1.0p-53 - 0.5) * 2 * JITTER);
    }
    static long hash(long seed, int x, int z) {
        long v = seed + x * 0x9E3779B97F4A7C15L + z * 0xD1B54A32D192ED03L;
        v = (v ^ (v >>> 30)) * 0xBF58476D1CE4E5B9L; v = (v ^ (v >>> 27)) * 0x94D049BB133111EBL;
        return v ^ (v >>> 31);
    }

    private HydroClimate.Setting sampleNodeSetting(int i, int j) {
        int x = i * SPACING + SPACING / 2 + jitter(i, j, 0x51ED), z = j * SPACING + SPACING / 2 + jitter(i, j, 0x7A3B);
        int[] sunk = inputs.snap(i * SPACING + SPACING / 2, j * SPACING + SPACING / 2, SPACING / 2);
        if (sunk != null) { x = sunk[0]; z = sunk[1]; }
        double h;
        if (sunk != null) h = inputs.height(x, z);
        else {
            double sum = 0; int n = 0;
            for (int s = 0; s < 5; s++) {
                int sx = x + AVG_X[s], sz = z + AVG_Z[s];
                if (s > 0 && inputs.sink(sx, sz)) continue;
                sum += inputs.height(sx, sz); n++;
            }
            h = sum / n;
        }
        float t = (float) inputs.temperature(x, z);
        float m = (float) inputs.moisture(x, z);
        double e = inputs.erosion(x, z);
        boolean seaNear = !(t >= 0.2 - HydroClimate.BLEND_T && e > 0.55 - HydroClimate.BLEND_E && h < 75 + HydroClimate.BLEND_H)
                || inputs.seaNear(x, z);
        return HydroClimate.setting(t, m, e, h, seaNear);
    }

    public double h(long key) { return tile(key).h[idx(key)]; }
    public int x(long key) { return tile(key).x[idx(key)]; }
    public int z(long key) { return tile(key).z[idx(key)]; }
    private static final HydroClimate.Setting[] SETTINGS = HydroClimate.Setting.values();

    public HydroClimate.Setting setting(long key) {
        if (dryOnly) {
            int slot = (int) (hashed(key) & DRY_SETTING_MASK);
            SettingSlot cached = drySettings.getAcquire(slot);
            if (cached != null && cached.key == key) return cached.setting;
            HydroClimate.Setting computed = sampleNodeSetting(ni(key), nj(key));
            drySettings.setRelease(slot, new SettingSlot(key, computed));
            return computed;
        }
        return SETTINGS[tile(key).setting[idx(key)] & 0x7F];
    }
    /** Continuous channel width and depth factors of a node. */
    double widthK(long key) { return tile(key).widthK[idx(key)]; }
    double depthK(long key) { return tile(key).depthK[idx(key)]; }
    /** Full climate parameters of a node (basin rules: aridity, lake depths). */
    HydroClimate.Params paramsAt(long key) { Tile t = tile(key); int k = idx(key); return HydroClimate.params(t.t[k], t.m[k], t.e[k], t.h[k], (t.setting[k] & 0x80) == 0); }
    double moisture(long key) { return tile(key).m[idx(key)]; }
    double dist(long a, long b) { return Math.hypot(x(a) - x(b), z(a) - z(b)); }
    boolean ocean(long key) { Tile t = tile(key); int k = idx(key); return t.h[k] < SEA_LEVEL - 0.5 && t.c[k] < OCEAN_CONTINENTS; }

    /** Lattice node whose cell contains a block position (cells are centred on the unjittered points). */
    public static long nodeAt(int x, int z) { return node(x >> 5, z >> 5); }

    // ---------------------------------------------------------------- routing

    byte receiver(long key) {
        Tile t = tile(key); int k = idx(key);
        byte r = (byte) BYTES.getOpaque(t.recv, k);
        if (r != UNKNOWN) return r;
        if (ocean(key)) r = OCEAN;
        else {
            double hk = t.h[k], best = 0; int bd = -1, flat = -1; long flatKey = key;
            for (int d = 0; d < 8; d++) {
                long m = nb(key, d);
                double dh = hk - h(m);
                if (dh == 0 && m < flatKey) { flatKey = m; flat = d; }
                if (dh <= 0) continue;
                double s = dh / dist(key, m);
                if (s > best) { best = s; bd = d; }
            }
            // Exactly level ground drains toward the smaller key: one pit per flat, never two touching pits.
            r = bd >= 0 ? (byte) bd : flat >= 0 ? (byte) flat : PIT;
        }
        BYTES.setOpaque(t.recv, k, r);
        return r;
    }

    /** Pit reached by steepest descent, or OCEAN_ID. */
    long terminal(long key) {
        long p0 = 0, p1 = 0, p2 = 0, p3 = 0;
        long[] path = null;
        int pathLen = 0;
        long cur = key, result;
        while (true) {
            Tile t = tile(cur); int k = idx(cur);
            long known = (long) LONGS.getOpaque(t.term, k);
            if (known != NONE) { result = known; break; }
            byte r = receiver(cur);
            if (r == OCEAN) { result = OCEAN_ID; LONGS.setOpaque(t.term, k, OCEAN_ID); break; }
            if (r == PIT) { result = cur; LONGS.setOpaque(t.term, k, cur); break; }
            if (path == null) {
                if (pathLen == 0) p0 = cur;
                else if (pathLen == 1) p1 = cur;
                else if (pathLen == 2) p2 = cur;
                else if (pathLen == 3) p3 = cur;
                else {
                    path = new long[32];
                    path[0] = p0; path[1] = p1; path[2] = p2; path[3] = p3;
                    path[4] = cur;
                }
                pathLen++;
            } else {
                if (pathLen == path.length) path = Arrays.copyOf(path, path.length << 1);
                path[pathLen++] = cur;
            }
            cur = nb(cur, r);
            if (pathLen > 100_000) {
                // A flow cycle (code audit 24.11 K-4): never stop the server for it - the water goes to the sea.
                dev.freshgenerator.core.Diagnostics.broken("hydro-descent", "FreshGenerator drainage: descent from node " + ni(key) + "," + nj(key) + " does not terminate");
                result = OCEAN_ID; break;
            }
        }
        if (path != null) {
            for (int i = 0; i < pathLen; i++) { long p = path[i]; LONGS.setOpaque(tile(p).term, idx(p), result); }
        } else {
            if (pathLen > 0) LONGS.setOpaque(tile(p0).term, idx(p0), result);
            if (pathLen > 1) LONGS.setOpaque(tile(p1).term, idx(p1), result);
            if (pathLen > 2) LONGS.setOpaque(tile(p2).term, idx(p2), result);
            if (pathLen > 3) LONGS.setOpaque(tile(p3).term, idx(p3), result);
        }
        return result;
    }

    // ---------------------------------------------------------------- depressions

    /** Result of a Priority-Flood from a seed region: visited region (all nodes up to the spill level), the
     * rim (last visited node, at the spill level) and the node beyond the rim (lower), OCEAN_ID or NONE. */
    static final class Flood {
        final long[] region, pits, path;
        final double level;
        final long rim, beyond;
        Flood(long[] region, long[] pits, double level, long rim, long beyond, long[] path) {
            this.region = region; this.pits = pits; this.level = level; this.rim = rim; this.beyond = beyond; this.path = path;
        }
        boolean contains(long k) { return Arrays.binarySearch(region, k) >= 0; }
        boolean hasPit(long k) { return Arrays.binarySearch(pits, k) >= 0; }
    }
    /** Primitive open-addressed set of packed lattice node keys (avoids Long boxing and HashMap TreeNode diagonal collisions
     * where Long.hashCode = i ^ j). Sentinel: NONE (Long.MIN_VALUE), never a valid packed lattice key. */
    private static final class LongSet {
        long[] table;
        int mask, size, threshold;
        LongSet(int expected) {
            int cap = 16;
            while (cap < expected * 2) cap <<= 1;
            table = new long[cap];
            Arrays.fill(table, NONE);
            mask = cap - 1;
            threshold = (cap * 3) >>> 2;
        }
        private static int slot(long k, int mask) {
            long h = k * 0x9E3779B97F4A7C15L;
            return (int) (h ^ (h >>> 32)) & mask;
        }
        boolean contains(long k) {
            int i = slot(k, mask);
            while (true) {
                long v = table[i];
                if (v == k) return true;
                if (v == NONE) return false;
                i = (i + 1) & mask;
            }
        }
        boolean add(long k) {
            if (size >= threshold) rehash();
            int i = slot(k, mask);
            while (true) {
                long v = table[i];
                if (v == k) return false;
                if (v == NONE) { table[i] = k; size++; return true; }
                i = (i + 1) & mask;
            }
        }
        private void rehash() {
            long[] old = table;
            int cap = old.length << 1;
            long[] next = new long[cap];
            Arrays.fill(next, NONE);
            int m = cap - 1;
            for (long k : old) {
                if (k == NONE) continue;
                int i = slot(k, m);
                while (next[i] != NONE) i = (i + 1) & m;
                next[i] = k;
            }
            table = next; mask = m; threshold = (cap * 3) >>> 2;
        }
        void remove(long k) {
            int i = slot(k, mask);
            while (true) {
                long v = table[i];
                if (v == NONE) return;
                if (v == k) break;
                i = (i + 1) & mask;
            }
            size--;
            int hole = i;
            for (int j = (hole + 1) & mask; ; j = (j + 1) & mask) {
                long v = table[j];
                if (v == NONE) { table[hole] = NONE; return; }
                int ideal = slot(v, mask);
                if (((hole - ideal) & mask) < ((j - ideal) & mask)) {
                    table[hole] = v;
                    hole = j;
                }
            }
        }
        void clear() {
            if (size == 0) return;
            if (table.length > 8192) {
                table = new long[128];
                mask = 127;
                threshold = 96;
            }
            Arrays.fill(table, NONE);
            size = 0;
        }
        long[] toSortedArray() {
            long[] out = new long[size];
            int n = 0;
            for (long k : table) if (k != NONE) out[n++] = k;
            Arrays.sort(out);
            return out;
        }
    }

    /** Primitive open-addressed map of packed lattice node keys to packed parent keys (sentinel: NONE). */
    static final class LongLongMap {
        private long[] keys, vals;
        private int mask, size, threshold;
        LongLongMap(int expected) {
            int cap = 16;
            while (cap < expected * 2) cap <<= 1;
            keys = new long[cap];
            vals = new long[cap];
            Arrays.fill(keys, NONE);
            mask = cap - 1;
            threshold = (cap * 3) >>> 2;
        }
        private static int slot(long k, int mask) {
            long h = k * 0x9E3779B97F4A7C15L;
            return (int) (h ^ (h >>> 32)) & mask;
        }
        long get(long k) {
            int i = slot(k, mask);
            while (true) {
                long v = keys[i];
                if (v == k) return vals[i];
                if (v == NONE) return NONE;
                i = (i + 1) & mask;
            }
        }
        void put(long k, long val) {
            if (size >= threshold) rehash();
            int i = slot(k, mask);
            while (true) {
                long v = keys[i];
                if (v == k) { vals[i] = val; return; }
                if (v == NONE) { keys[i] = k; vals[i] = val; size++; return; }
                i = (i + 1) & mask;
            }
        }
        private void rehash() {
            long[] ok = keys, ov = vals;
            int cap = ok.length << 1;
            long[] nk = new long[cap], nv = new long[cap];
            Arrays.fill(nk, NONE);
            int m = cap - 1;
            for (int j = 0; j < ok.length; j++) {
                long k = ok[j];
                if (k == NONE) continue;
                int i = slot(k, m);
                while (nk[i] != NONE) i = (i + 1) & m;
                nk[i] = k; nv[i] = ov[j];
            }
            keys = nk; vals = nv; mask = m; threshold = (cap * 3) >>> 2;
        }
    }

    /** Primitive binary min-heap matching Entry.compareTo (Double.compare on h, then Long.compare on key). */
    private static final class FloodHeap {
        double[] h = new double[64];
        long[] key = new long[64], parent = new long[64];
        int size;
        double topH;
        long topKey, topParent;
        private static boolean less(double h1, long k1, double h2, long k2) {
            int c = Double.compare(h1, h2);
            return c < 0 || (c == 0 && k1 < k2);
        }
        void push(double hv, long kv, long pv) {
            int i = size++;
            if (i == h.length) {
                int cap = h.length << 1;
                h = Arrays.copyOf(h, cap); key = Arrays.copyOf(key, cap); parent = Arrays.copyOf(parent, cap);
            }
            while (i > 0) {
                int p = (i - 1) >>> 1;
                if (!less(hv, kv, h[p], key[p])) break;
                h[i] = h[p]; key[i] = key[p]; parent[i] = parent[p]; i = p;
            }
            h[i] = hv; key[i] = kv; parent[i] = pv;
        }
        void pop() {
            topH = h[0]; topKey = key[0]; topParent = parent[0];
            int n = --size;
            if (n == 0) return;
            double hv = h[n]; long kv = key[n], pv = parent[n];
            int i = 0, half = n >>> 1;
            while (i < half) {
                int c = (i << 1) + 1, r = c + 1;
                if (r < n && less(h[r], key[r], h[c], key[c])) c = r;
                if (!less(h[c], key[c], hv, kv)) break;
                h[i] = h[c]; key[i] = key[c]; parent[i] = parent[c]; i = c;
            }
            h[i] = hv; key[i] = kv; parent[i] = pv;
        }
    }

    /** Reusable scratch buffers for consecutive Priority-Flood merges inside group() (eliminates per-merge LongSet/FloodHeap/seed allocations). */
    private static final class FloodScratch {
        final LongSet visited = new LongSet(64);
        final FloodHeap heap = new FloodHeap();
        long[] seedBuf = new long[64];
        int seedLen;
        void reset() {
            visited.clear();
            heap.size = 0;
        }
    }

    /** Primitive sorted union of sorted long[] slices from chain[at..chain.size()) into scratch.seedBuf (zero per-merge allocation). */
    private static void mergeRegionsIntoScratch(ArrayList<Flood> chain, int at, FloodScratch scratch) {
        int total = 0;
        for (int i = at; i < chain.size(); i++) total += chain.get(i).region.length;
        long[] buf = scratch.seedBuf;
        if (buf.length < total) scratch.seedBuf = buf = new long[Math.max(total, buf.length << 1)];
        int pos = 0;
        for (int i = at; i < chain.size(); i++) {
            long[] src = chain.get(i).region;
            System.arraycopy(src, 0, buf, pos, src.length);
            pos += src.length;
        }
        Arrays.sort(buf, 0, total);
        if (total <= 1) { scratch.seedLen = total; return; }
        int u = 1;
        for (int i = 1; i < total; i++) if (buf[i] != buf[u - 1]) buf[u++] = buf[i];
        scratch.seedLen = u;
    }

    /** Primitive sorted union of sorted pits slices from chain[at..chain.size()). */
    private static long[] mergePits(ArrayList<Flood> chain, int at) {
        int total = 0;
        for (int i = at; i < chain.size(); i++) total += chain.get(i).pits.length;
        long[] buf = new long[total];
        int pos = 0;
        for (int i = at; i < chain.size(); i++) {
            long[] src = chain.get(i).pits;
            System.arraycopy(src, 0, buf, pos, src.length);
            pos += src.length;
        }
        Arrays.sort(buf);
        if (total <= 1) return buf;
        int u = 1;
        for (int i = 1; i < total; i++) if (buf[i] != buf[u - 1]) buf[u++] = buf[i];
        return u == total ? buf : Arrays.copyOf(buf, u);
    }

    private Flood flood(long[] seeds, long[] pits, double startLevel, boolean recordPath) {
        return flood(seeds, seeds.length, pits, startLevel, recordPath, null, true);
    }
    private Flood flood(long[] seeds, int seedLen, long[] pits, double startLevel, boolean recordPath, FloodScratch scratch, boolean clonePits) {
        LongSet visited;
        FloodHeap heap;
        if (scratch != null) {
            scratch.reset();
            visited = scratch.visited;
            heap = scratch.heap;
        } else {
            visited = new LongSet(Math.max(16, seedLen * 2));
            heap = new FloodHeap();
        }
        LongLongMap parent = recordPath ? new LongLongMap(Math.max(16, seedLen * 2)) : null;
        int lastTi = Integer.MIN_VALUE, lastTj = Integer.MIN_VALUE;
        Tile lastTile = null;
        for (int si0 = 0; si0 < seedLen; si0++) visited.add(seeds[si0]);
        for (int si0 = 0; si0 < seedLen; si0++) {
            long s = seeds[si0];
            int si = ni(s), sj = nj(s);
            for (int d = 0; d < 8; d++) {
                int mi = si + DX[d], mj = sj + DZ[d];
                long m = node(mi, mj);
                if (!visited.contains(m)) {
                    int ti = mi >> 5, tj = mj >> 5;
                    if (ti != lastTi || tj != lastTj) { lastTile = tile(m); lastTi = ti; lastTj = tj; }
                    heap.push(lastTile.h[(mi & 31) + ((mj & 31) << 5)], m, s);
                }
            }
        }
        double level = startLevel;
        long rim = seeds[0], beyond = NONE;
        double rimH = h(rim);
        for (int si0 = 0; si0 < seedLen; si0++) {
            long s = seeds[si0];
            int ti = ni(s) >> 5, tj = nj(s) >> 5;
            if (ti != lastTi || tj != lastTj) { lastTile = tile(s); lastTi = ti; lastTj = tj; }
            double hs = lastTile.h[idx(s)];
            if (hs >= rimH) { rim = s; rimH = hs; }
        }
        while (heap.size > 0) {
            heap.pop();
            long ek = heap.topKey;
            if (visited.contains(ek)) continue;
            double eh = heap.topH;
            long ep = heap.topParent;
            int ei = ni(ek), ej = nj(ek), eti = ei >> 5, etj = ej >> 5;
            if (eti != lastTi || etj != lastTj) { lastTile = tile(ek); lastTi = eti; lastTj = etj; }
            int eIdx = (ei & 31) + ((ej & 31) << 5);
            boolean isOcean = lastTile.h[eIdx] < SEA_LEVEL - 0.5 && lastTile.c[eIdx] < OCEAN_CONTINENTS;
            if (isOcean || eh < level) { beyond = isOcean ? OCEAN_ID : ek; rim = ep; break; }
            visited.add(ek);
            if (parent != null) parent.put(ek, ep);
            if (eh > level) level = eh;
            rim = ek;
            if (visited.size > MAX_FLOOD) { beyond = NONE; break; }
            for (int d = 0; d < 8; d++) {
                int mi = ei + DX[d], mj = ej + DZ[d];
                long m = node(mi, mj);
                if (!visited.contains(m)) {
                    int ti = mi >> 5, tj = mj >> 5;
                    if (ti != lastTi || tj != lastTj) { lastTile = tile(m); lastTi = ti; lastTj = tj; }
                    heap.push(lastTile.h[(mi & 31) + ((mj & 31) << 5)], m, ek);
                }
            }
        }
        long[] region = visited.toSortedArray();
        long[] path = null;
        if (parent != null && beyond != NONE) {
            long[] rev = new long[32];
            int len = 0;
            for (long c = rim; ; ) {
                if (len == rev.length) rev = Arrays.copyOf(rev, rev.length * 2);
                rev[len++] = c;
                long p = parent.get(c);
                if (p == NONE) break;
                c = p;
            }
            path = new long[len];
            for (int i = 0; i < len; i++) path[i] = rev[len - 1 - i];
        }
        return new Flood(region, clonePits ? pits.clone() : pits, level, rim, beyond, path);
    }
    private final ConcurrentHashMap<Long, java.util.concurrent.CompletableFuture<Flood>> buildingRaw = new ConcurrentHashMap<>();
    private Flood rawFlood(long pit) {
        long hk = hashed(pit);
        Flood f = raw.get(hk);
        if (f != null) return f;
        // Deduplicate concurrent raw floods of the same pit without ForkJoinPool helping (strict leaf: flood never asks group/rawFlood).
        var mine = new java.util.concurrent.CompletableFuture<Flood>();
        var other = buildingRaw.putIfAbsent(hk, mine);
        if (other != null) return dev.freshgenerator.core.Waits.await(other);
        try {
            f = raw.get(hk);
            if (f == null) {
                f = flood(new long[]{pit}, new long[]{pit}, h(pit), true);
                Flood prior = raw.putIfAbsent(hk, f);
                if (prior != null) f = prior;
            }
            mine.complete(f);
            return f;
        } catch (RuntimeException | Error e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            buildingRaw.remove(hk, mine);
        }
    }

    /** Depression around a pit after fill-spill-merge, with its kind and (lazily) its state and water. */
    public static final class Group {
        public static final int SEA = 0, BASIN = 1, BREACH = 2;
        public static final int UNDECIDED = 0, LAKE = 1, POND = 2, DRY = 3;
        final Flood flood;
        final long[] interior, pits;
        final int kind;
        final long deepest;
        /** Breach routing: deepest pit to rim, and (merged depressions) next hops toward the deepest pit. */
        long[] path;
        LongLongMap toward;
        /** A basin whose bottom lies in a sink (rift, active lava crater): its interior drains along toward to the sink. */
        boolean sink;
        /** A ponor's basin (HydroInputs.ponor): it never fills, so its rim is no spill point - the rim drains down its own
         * slope like any node (two ponors sharing a saddle sent each other's water round in a cycle). */
        boolean ponor;
        /** Highest level at which the basin holds water on the block scale (ignoring channels), or NO_WATER. */
        int preLevel = NO_WATER;
        /** Aridity and semi-aridity of the depression (its deepest node or its interior, the drier: makeGroup). */
        double aridShare, semiShare;
        volatile int state = UNDECIDED;
        volatile double area = Double.NaN, flow = Double.NaN;
        volatile int water = NO_WATER - 1;
        volatile HydroLakes.Mask mask;
        /** A dry basin of an arid or hot semi-desert climate with a proven level (a pan between the rains, decide): its
         * floor is a salt flat. */
        boolean pan;
        /** The salt flat of a pan (playa), lazy: undecided until asked, then the mask or null. */
        volatile HydroLakes.Mask playa;
        volatile boolean playaDone;
        /** Outlet channel from the shore to the outlet river (lazy; NO_OUTLET when none is needed). */
        volatile HydroOutlet outlet;
        volatile HydroOutlet[] inlets;
        Group(Flood flood, long[] interior, long[] pits, int kind, long deepest) {
            this.flood = flood; this.interior = interior; this.pits = pits; this.kind = kind; this.deepest = deepest;
        }
        boolean isInterior(long k) { return Arrays.binarySearch(interior, k) >= 0; }
        int pathIndex(long k) {
            if (path == null) return -1;
            for (int i = 0; i < path.length; i++) if (path[i] == k) return i;
            return -1;
        }
        /** Ice of the whole lake (0 undecided, ICE_OPEN, ICE_FROZEN), decided once by the game side from the climate
         * of its surface: lake ice is a property of the water body, not of the biome of each column (audit 23.11 B-2:
         * a lake frozen along a straight 400-block biome border). */
        public volatile int ice;
        public static final int ICE_OPEN = 1, ICE_FROZEN = 2;
        /** Lake surface level (top water block), or NO_WATER without a block-scale lake. */
        public int lakeLevel() { HydroLakes.Mask m = mask; return m == null ? NO_WATER : m.level; }
        /** Up to max lake columns spread over the whole lake (packed x << 32 | z, mask order: deterministic). */
        public long[] lakeSamples(int max) { HydroLakes.Mask m = mask; return m == null ? new long[0] : m.samples(max); }
        public int kind() { return kind; }
        public int state() { return state; }
        public double level() { return flood.level; }
        public long rim() { return flood.rim; }
    }

    private static final java.lang.invoke.VarHandle GROUPS = java.lang.invoke.MethodHandles.arrayElementVarHandle(Group[].class);
    private static final java.lang.invoke.VarHandle LONGS = java.lang.invoke.MethodHandles.arrayElementVarHandle(long[].class);
    private static final java.lang.invoke.VarHandle BYTES = java.lang.invoke.MethodHandles.arrayElementVarHandle(byte[].class);
    private static final java.lang.invoke.VarHandle SHORTS = java.lang.invoke.MethodHandles.arrayElementVarHandle(short[].class);
    private final ConcurrentHashMap<Long, java.util.concurrent.CompletableFuture<Group>> buildingGroupPit = new ConcurrentHashMap<>();

    private Group cachedGroup(long pit) {
        Tile t = tile(pit); int k = idx(pit);
        Group g = (Group) GROUPS.getAcquire(t.group, k);
        if (g != null) return g;
        g = groups.get(hashed(pit));
        if (g != null) GROUPS.setRelease(t.group, k, g);
        return g;
    }
    private Group publishGroup(long pit, Group g) {
        Group kept = groups.compute(hashed(pit), (k, prior) ->
                prior != null && (prior.flood.level > g.flood.level
                        || (prior.flood.level == g.flood.level && prior.pits.length >= g.pits.length)) ? prior : g);
        Tile t = tile(pit);
        GROUPS.setRelease(t.group, idx(pit), kept);
        return kept;
    }

    Group group(long pit) {
        Tile pt = tile(pit); int pk = idx(pit);
        Group g = (Group) GROUPS.getAcquire(pt.group, pk);
        if (g != null) return g;
        long hk = hashed(pit);
        g = groups.get(hk);
        if (g != null) { GROUPS.setRelease(pt.group, pk, g); return g; }
        // Deduplicate concurrent fill-spill-merge chains on the same pit (strict leaf: group() never calls group()).
        var mine = new java.util.concurrent.CompletableFuture<Group>();
        var other = buildingGroupPit.putIfAbsent(hk, mine);
        if (other != null) return dev.freshgenerator.core.Waits.await(other);
        try {
            g = groups.get(hk);
            if (g != null) {
                GROUPS.setRelease(pt.group, pk, g);
                mine.complete(g);
                return g;
            }
            g = computeGroup(pit);
            mine.complete(g);
            return g;
        } catch (RuntimeException | Error e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            buildingGroupPit.remove(hk, mine);
        }
    }

    private Group computeGroup(long pit) {
        ArrayList<Flood> chain = new ArrayList<>();
        chain.add(rawFlood(pit));
        FloodScratch scratch = null;
        Group stopAt = null;
        while (chain.size() < 4096) {
            Flood f = chain.get(chain.size() - 1);
            if (f.beyond == OCEAN_ID || f.beyond == NONE) break;
            // A ponor never fills: its doline drains through the swallow hole, so its depression ends the chain - no spill
            // over its rim into the next one, no merge with a neighbour spilling back (seed 42: two dolines 500 blocks
            // apart merged and the water of one climbed out of it to the other). A depression spilling into it ends there.
            if (ponorPit(f)) break;
            long q = terminal(f.beyond);
            if (q == OCEAN_ID) break;
            int at = -1;
            // Spilling back into any depression of the chain (its pit or a hollow nested in it) is a mutual spill.
            for (int i = 0; i < chain.size(); i++) if (chain.get(i).hasPit(q) || chain.get(i).contains(q)) { at = i; break; }
            if (at >= 0) {
                // Mutual spill (shared saddle): fill the union until the next exit.
                double level = Double.NEGATIVE_INFINITY;
                for (int i = at; i < chain.size(); i++) level = Math.max(level, chain.get(i).level);
                if (scratch == null) scratch = new FloodScratch();
                mergeRegionsIntoScratch(chain, at, scratch);
                Flood merged = flood(scratch.seedBuf, scratch.seedLen, mergePits(chain, at), level, false, scratch, false);
                while (chain.size() > at) chain.remove(chain.size() - 1);
                chain.add(merged);
                continue;
            }
            Group known = cachedGroup(q);
            if (known != null) { stopAt = known; break; }
            chain.add(rawFlood(q));
        }
        // Fill-spill nesting: a depression whose pit lies inside ANY later depression's flood in the chain (or stopAt)
        // is submerged by it and belongs to it (multi-step nesting pitA -> pitX -> pitB must not leave pitA at pitA's lower level).
        for (int i = 0; i < chain.size(); i++) {
            Flood f = chain.get(i);
            boolean nested = false;
            for (int j = i + 1; j < chain.size() && !nested; j++) {
                Flood later = chain.get(j);
                for (long p : f.pits) if (later.contains(p)) { nested = true; break; }
            }
            if (!nested && stopAt != null) {
                for (long p : f.pits) if (stopAt.flood.contains(p)) { nested = true; break; }
            }
            if (nested) continue; // its pits are registered with the outer depression
            long[] pits = pitsIn(f);
            PitSet id = new PitSet(pits);
            Group made = makeGroupOnce(id, f, pits);
            for (long p : made.pits) publishGroup(p, made);
        }
        Group result = cachedGroup(pit);
        if (result == null && stopAt != null) result = publishGroup(pit, stopAt);
        if (result == null) {
            // Defensive: never leave a pit without a depression (its own flood).
            Flood f = rawFlood(pit);
            long[] pits = pitsIn(f);
            PitSet id = new PitSet(pits);
            Group made = makeGroupOnce(id, f, pits);
            result = publishGroup(pit, made);
        }
        return result;
    }
    private final ConcurrentHashMap<PitSet, java.util.concurrent.CompletableFuture<Group>> buildingGroup = new ConcurrentHashMap<>();
    /** Deduplicates concurrent makeGroup (including block-scale HydroLakes.preCheck) without ForkJoinPool helping
     * (core.Waits): makeGroup is a strict leaf of group() (only reads terrain, climate, floods and preCheck, never group). */
    private Group makeGroupOnce(PitSet id, Flood f, long[] pits) {
        Group made = byPits.get(id);
        if (made != null) return made;
        var mine = new java.util.concurrent.CompletableFuture<Group>();
        var other = buildingGroup.putIfAbsent(id, mine);
        if (other != null) return dev.freshgenerator.core.Waits.await(other);
        try {
            made = byPits.get(id);
            if (made == null) {
                made = makeGroup(f, pits);
                Group prior = byPits.putIfAbsent(id, made);
                if (prior != null) made = prior;
            }
            mine.complete(made);
            return made;
        } catch (RuntimeException | Error e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            buildingGroup.remove(id, mine);
        }
    }
    /** Whether a flood's pits hold the swallow hole of a ponor that takes its water (HydroInputs.ponor, ponorTakes). */
    private boolean ponorPit(Flood f) {
        for (long p : f.pits) if (inputs.ponor(x(p), z(p))) return ponorTakes(f);
        return false;
    }

    /** Largest catchment of a ponor (km²) and the most lattice nodes of its depression. */
    static final double PONOR_AREA = 0.6;
    static final int PONOR_NODES = (int) (PONOR_AREA / CELL_KM2), PONOR_REGION = 24;
    /** Steps of natural descent after the first within which a neighbour's water still reaches the doline's node (no
     * capture: five steps in all), and the most a lattice neighbour draining into it stands above the doline's natural
     * floor (gentle ground). */
    static final int PONOR_PATH = 4;
    static final double PONOR_RISE = 6;
    private final ConcurrentHashMap<Long, Boolean> ponorTakes = new ConcurrentHashMap<>();
    /** Whether the ponor at the bottom of a depression takes its water (audits of 30.11 on six seeds; otherwise the doline
     * is an ordinary hollow of its valley: a pond, a lake or a breach by the rules of the climate):
     * <ul><li>in a wet climate - not the frozen or the dry lands, where the karst holds no water either (HydroReach.resurgence,
     * HydroAquifer): in badlands the ponors lengthened the streams that used to end in their dry basins by 200-400 blocks;</li>
     * <li>a simple depression - one pit and a few nodes: the streams run down to the hole without climbing a saddle;</li>
     * <li>gentle ground round it and no stream pulled into it off its own valley (graded down to the dry bottom, such
     * streams cut gorges with walls of 24-31 blocks);</li>
     * <li>a stream's catchment - at most PONOR_AREA with the shallow hollows the stream passes through, and no depression
     * deep enough for a lake or a pond spilling into it (a doline on the rim of a lake basin became its lower outlet: the
     * lake 500-800 blocks across ran dry through it, and the rivers below changed for kilometres - seed 31415926 X-2231
     * Z3476).</li></ul>
     * Steepest descent and floods only: no group is asked (this runs while the groups are made). One answer per pit. */
    private boolean ponorTakes(Flood f) {
        if (f.pits.length != 1) return false;
        long pit = f.pits[0];
        Boolean known = ponorTakes.get(hashed(pit));
        if (known != null) return known;
        boolean takes = ponorTakesOnce(f, pit);
        ponorTakes.putIfAbsent(hashed(pit), takes);
        return takes;
    }
    private boolean ponorTakesOnce(Flood f, long pit) {
        if (f.beyond == NONE || f.region.length > PONOR_REGION || pitsIn(f).length != 1) return false;
        HydroClimate.Setting s = setting(pit);
        if (s == HydroClimate.Setting.ARCTIC || s == HydroClimate.Setting.DESERT || s == HydroClimate.Setting.BADLANDS) return false;
        // The ground round the doline and the streams entering it: the doline lowers the node on its bottom by its depth,
        // and the reaches into a dry bottom are graded down to it (seed 777 X1253 Z2568: three streams turned into it
        // through walls of 24-31 blocks). For each neighbour draining into the bottom node:
        double depth = inputs.ponorDepth(x(pit), z(pit));
        for (int d = 0; d < 8; d++) {
            long u = nb(pit, d);
            byte r = receiver(u);
            if (r >= 8 || nb(u, r) != pit) continue;
            // Gentle ground: water coming down more than PONOR_RISE above the doline's natural floor, graded to the dry
            // bottom, put its drop into a fall at the head of its reach and ran in a gorge below (X1277 Z2526: a wall of 24
            // blocks over a slope of half a block). Ponors take the streams of gentle karst valleys and plateaus.
            if (h(u) - h(pit) - depth > PONOR_RISE) return false;
            // No captured channel: where its water went without the doline - a few steps of steepest descent over the
            // ground without the bowls - leads to the bottom node all the same (a stream on the valley floor beside it), or
            // it gathers too little for a channel; else it is a stream pulled off its own valley. A lake or a pond in the
            // doline takes it at its level instead.
            long to = naturalSteepest(u), v = to;
            for (int k = 0; k < PONOR_PATH && v != NONE && v != pit; k++) v = naturalSteepest(v);
            if (v == pit) continue;
            double slope = to == NONE ? 0.01 : (h(u) - h(to)) / dist(u, to);
            int need = (int) Math.ceil(HydroClimate.channelArea(tile(u).chanArea[idx(u)], slope, h(u)) / CELL_KM2);
            if (upstream(u, need) >= need) return false;
        }
        HashSet<Long> catchment = new HashSet<>(), followed = new HashSet<>();
        ArrayDeque<Long> queue = new ArrayDeque<>();
        for (long k : f.region) if (catchment.add(k)) queue.add(k);
        while (true) {
            // Upstream by steepest descent.
            while (!queue.isEmpty()) {
                long n = queue.poll();
                for (int d = 0; d < 8; d++) {
                    long u = nb(n, d);
                    if (catchment.contains(u)) continue;
                    byte r = receiver(u);
                    if (r < 8 && nb(u, r) == n) {
                        catchment.add(u); queue.add(u);
                        if (catchment.size() > PONOR_NODES) return false;
                    }
                }
            }
            // The depressions beside it whose spills end in it. One deep enough to hold a lake or a pond denies the ponor:
            // its water would sink with it (the lake of seed 31415926 X-2231 Z3476 spilled through a sub-basin into the
            // doline on its rim, which had become its lower outlet - a raw flood is not enough, hollows filling one another
            // merge and spill on together). A shallow hollow the river passes through comes in with its own catchment.
            boolean grew = false;
            for (long n : catchment.toArray(new Long[0])) for (int d = 0; d < 8; d++) {
                long u = nb(n, d);
                if (catchment.contains(u)) continue;
                long t = terminal(u);
                if (t == OCEAN_ID || t == pit || !followed.add(t)) continue;
                List<Flood> chain = spillsInto(t, catchment, pit);
                if (chain == null) continue;
                // Its depth as if the doline were no outlet: the chain filled together with the doline's own flood (a
                // doline that became the outlet of a lake basin leaves it a shallow raw flood).
                TreeSet<Long> region = new TreeSet<>(), pits = new TreeSet<>();
                double level = f.level;
                long low = NONE;
                for (long k : f.region) region.add(k);
                pits.add(pit);
                for (Flood c : chain) {
                    if (c.beyond == NONE) return false;
                    for (long k : c.region) region.add(k);
                    for (long p : c.pits) { pits.add(p); if (low == NONE || h(p) < h(low)) low = p; }
                    level = Math.max(level, c.level);
                }
                Flood together = flood(region.stream().mapToLong(Long::longValue).toArray(), pits.stream().mapToLong(Long::longValue).toArray(), level, false);
                if (together.beyond == NONE || together.level - h(low) >= paramsAt(low).lakeDepth()) return false;
                for (Flood c : chain) for (long k : c.region) if (catchment.add(k)) { queue.add(k); grew = true; }
                if (catchment.size() > PONOR_NODES) return false;
            }
            if (!grew) return true;
        }
    }
    /** Steepest-descent receiver of node u over the ground without the dolines of ponors (receiver's rule without the
     * flats), or NONE without a lower neighbour. */
    private long naturalSteepest(long u) {
        double hu = naturalH(u), best = 0;
        long to = NONE;
        for (int d = 0; d < 8; d++) {
            long m = nb(u, d);
            double dh = hu - naturalH(m);
            if (dh <= 0) continue;
            double s = dh / dist(u, m);
            if (s > best) { best = s; to = m; }
        }
        return to;
    }
    private double naturalH(long k) { return h(k) + inputs.ponorDepth(x(k), z(k)); }
    /** Nodes draining into u by steepest descent, u included, counted up to max. */
    private int upstream(long u, int max) {
        HashSet<Long> seen = new HashSet<>();
        ArrayDeque<Long> queue = new ArrayDeque<>();
        seen.add(u); queue.add(u);
        while (!queue.isEmpty() && seen.size() < max) {
            long n = queue.poll();
            for (int d = 0; d < 8 && seen.size() < max; d++) {
                long v = nb(n, d);
                if (seen.contains(v)) continue;
                byte r = receiver(v);
                if (r < 8 && nb(v, r) == n) { seen.add(v); queue.add(v); }
            }
        }
        return seen.size();
    }
    /** The chain of floods from pit t - fill, spill, merge on a mutual spill, as group() builds it - when it ends in the
     * catchment or at the ponor, else null (undecided within its budget: a flood without an outlet, which denies). */
    private List<Flood> spillsInto(long t, Set<Long> catchment, long ponor) {
        ArrayList<Flood> chain = new ArrayList<>();
        chain.add(rawFlood(t));
        for (int step = 0; step < 64; step++) {
            Flood c = chain.get(chain.size() - 1);
            if (c.beyond == OCEAN_ID || c.beyond == NONE) return null;
            if (catchment.contains(c.beyond)) return chain;
            long q = terminal(c.beyond);
            if (q == OCEAN_ID) return null;
            if (q == ponor) return chain;
            int at = -1;
            for (int i = 0; i < chain.size(); i++) if (chain.get(i).hasPit(q) || chain.get(i).contains(q)) { at = i; break; }
            if (at < 0) { chain.add(rawFlood(q)); continue; }
            TreeSet<Long> region = new TreeSet<>(), pits = new TreeSet<>();
            double level = Double.NEGATIVE_INFINITY;
            for (int i = at; i < chain.size(); i++) {
                Flood m = chain.get(i);
                for (long r : m.region) region.add(r);
                for (long p : m.pits) pits.add(p);
                level = Math.max(level, m.level);
            }
            Flood merged = flood(region.stream().mapToLong(Long::longValue).toArray(), pits.stream().mapToLong(Long::longValue).toArray(), level, false);
            while (chain.size() > at) chain.remove(chain.size() - 1);
            chain.add(merged);
        }
        // Undecided: a chain that never ends is no shallow hollow beside a stream.
        Flood last = chain.get(chain.size() - 1);
        return List.of(new Flood(last.region, last.pits, last.level, last.rim, NONE, null));
    }
    /** One group object per depression, identified by its set of pits. */
    private record PitSet(long[] pits) {
        @Override public boolean equals(Object o) { return o instanceof PitSet p && Arrays.equals(pits, p.pits); }
        @Override public int hashCode() { return Arrays.hashCode(pits); }
    }
    private final ConcurrentHashMap<PitSet, Group> byPits = new ConcurrentHashMap<>();
    /** Extra coarse depth a semi-arid hollow needs to hold a lake (blocks). */
    static final double SEMI_ARID_DEPTH = 2.0;
    /** Every pit inside a flood region (nested hollows included), sorted and deduplicated without Long boxing. */
    private long[] pitsIn(Flood f) {
        long[] buf = Arrays.copyOf(f.pits, Math.max(f.pits.length + 4, 8));
        int n = f.pits.length;
        for (long k : f.region) {
            if (receiver(k) == PIT) {
                if (n == buf.length) buf = Arrays.copyOf(buf, buf.length << 1);
                buf[n++] = k;
            }
        }
        Arrays.sort(buf, 0, n);
        if (n <= 1) return n == buf.length ? buf : Arrays.copyOf(buf, n);
        int u = 1;
        for (int i = 1; i < n; i++) if (buf[i] != buf[u - 1]) buf[u++] = buf[i];
        return u == buf.length ? buf : Arrays.copyOf(buf, u);
    }
    private Group makeGroup(Flood f, long[] pits) {
        long deepest = pits[0];
        for (long p : pits) if (h(p) < h(deepest) || (h(p) == h(deepest) && p < deepest)) deepest = p;
        long[] region = f.region;
        double fLevel = f.level;
        long[] tmp = new long[region.length];
        int nInt = 0;
        for (long k : region) if (h(k) < fLevel) tmp[nInt++] = k;
        long[] interior = nInt == tmp.length ? tmp : Arrays.copyOf(tmp, nInt);
        HydroClimate.Params cp = paramsAt(deepest);
        // The climate of a depression is that of its floor, not of its deepest node alone: a flood region of 2 x 2.3 km in a
        // desert (126 pits, 77% of its interior arid) took the humid climate of one pit at its edge, became a lake at Y65 and
        // drowned every hollow of the desert under it - some 45 ponds a km2 with reeds and grass (audit of c3dd6c0b, W-08,
        // seed -482910531 X-2500 Z500). The aridity of the interior counts as much as the deepest node's (the drier wins).
        double aridShare = cp.arid(), semiShare = cp.semiArid();
        if (interior.length > 1) {
            double a = 0, s = 0;
            for (long k : interior) { HydroClimate.Params p = paramsAt(k); a += p.arid(); s += p.semiArid(); }
            aridShare = Math.max(aridShare, a / interior.length);
            semiShare = Math.max(semiShare, s / interior.length);
        }
        boolean arid = aridShare >= 0.5;
        // A ponor that takes the water of its depression (ponorTakes); the same answer ended the chain of spills at it.
        boolean ponor = pits.length == 1 && inputs.ponor(x(deepest), z(deepest)) && ponorTakes(f);
        int kind, pre = NO_WATER;
        if (f.beyond == OCEAN_ID && f.level <= SEA_LEVEL) kind = Group.SEA;
        // Search budget exhausted: the outlet is unknown. The basin stays without a water body (DRY, see decide)
        // instead of a lake whose level and outlet were never found.
        else if (f.beyond == NONE) kind = Group.BASIN;
        // A rift or an active lava crater: the water that reaches it ends there - a dry basin with no lake level (no
        // block-scale fill either), whatever the climate.
        else if (inputs.sink(x(deepest), z(deepest))) kind = Group.BASIN;
        // A ponor (karst doline with a swallow hole, Landforms.Ponor): the water that reaches its bottom sinks into the
        // karst - a dry basin; its streams run down into it and end there (user request 30.11).
        else if (ponor) kind = Group.BASIN;
        // Flash floods pass shallow desert hollows; only deep closed basins end in playas - and only when the hollow
        // is closed on the block scale too (otherwise the floods pass through it).
        else if (arid) {
            if (f.level - h(deepest) < 4) kind = Group.BREACH;
            else {
                HydroLakes.Mask pm = HydroLakes.preCheck(this, f, interior, deepest, (int) Math.ceil(f.level) - 1);
                pre = pm == null ? NO_WATER : pm.level;
                kind = pre != NO_WATER && pre >= Math.floor(h(deepest)) + 1 ? Group.BASIN : Group.BREACH;
            }
        }
        // A semi-arid hollow holds water only when deep: savannas took hollows shallower than the temperate land (3 against
        // 4 blocks) and a hot seed counted 44 lakes per 100 km2 of land, the density of a glacial lake district (audit
        // 01.12) - seasonal pans there, permanent lakes only in deep basins with a river.
        else if (f.level - h(deepest) < cp.lakeDepth() + SEMI_ARID_DEPTH * semiShare) kind = Group.BREACH;
        else {
            // Does the hollow hold water on the block scale? A lattice pit between sub-lattice outlets does not:
            // the water passes through as a river instead of ending in a lake without water.
            HydroLakes.Mask pm = HydroLakes.preCheck(this, f, interior, deepest, (int) Math.ceil(f.level) - 1);
            pre = pm == null ? NO_WATER : pm.level;
            // An open lake needs real depth on the block scale: a hollow whose watertight water would be a sheet a
            // block or less deep (flat ground, Y64-66) is passed by its river instead of drowned into a "lake" of
            // islands and lily pads. Lake districts (tundra, taiga, wetlands) accept shallower lakes (audit 23.11
            // water B-2/B-3).
            boolean deep = pm != null && pm.depthMax >= cp.lakeMax() && pm.depthMean >= cp.lakeMean() && pm.deepShare() >= cp.lakeShare();
            kind = deep && pre >= Math.floor(h(deepest)) + 1 ? Group.BASIN : Group.BREACH;
        }
        Group g = new Group(f, interior, pits, kind, deepest);
        g.preLevel = pre;
        g.aridShare = aridShare; g.semiShare = semiShare;
        if (kind == Group.BREACH) route(g, false);
        // A basin whose bottom lies in a sink: its water runs on to the sink (river into the rift) instead of ending at
        // the first node below the basin level (audit 29.11: a river of seed 31337 ended on flat forest at X-4600
        // Z-7470, 130 blocks before the rift its basin drains to).
        else if (kind == Group.BASIN && inputs.sink(x(deepest), z(deepest))) { g.sink = true; route(g, true); }
        // So does a ponor's: its streams run on through the basin down to the swallow hole instead of ending where they
        // enter it (each interior node of a lake basin drains into the lake itself).
        else if (kind == Group.BASIN && ponor) { g.sink = true; g.ponor = true; route(g, true); }
        return g;
    }

    /** Breach routing: a Priority-Flood from the deepest pit over the depression gives every node a next hop toward
     * it; the river climbs from the pit along the reverse chain from the rim (and carves through). */
    private void route(Group g, boolean always) {
        LongSet region = new LongSet(Math.max(16, g.flood.region.length));
        for (long k : g.flood.region) region.add(k);
        LongLongMap parent = new LongLongMap(Math.max(16, g.flood.region.length));
        FloodHeap heap = new FloodHeap();
        heap.push(h(g.deepest), g.deepest, NONE);
        LongSet seen = new LongSet(Math.max(16, g.flood.region.length));
        while (heap.size > 0) {
            heap.pop();
            long ek = heap.topKey;
            if (!seen.add(ek)) continue;
            if (heap.topParent != NONE) parent.put(ek, heap.topParent);
            for (int d = 0; d < 8; d++) {
                long m = nb(ek, d);
                if (region.contains(m) && !seen.contains(m)) heap.push(h(m), m, ek);
            }
        }
        long[] rev = new long[32];
        int len = 0;
        for (long c = g.flood.rim; ; ) {
            if (len == rev.length) rev = Arrays.copyOf(rev, rev.length * 2);
            rev[len++] = c;
            long p = parent.get(c);
            if (p == NONE) break;
            c = p;
        }
        long[] path = new long[len];
        for (int i = 0; i < len; i++) path[i] = rev[len - 1 - i];
        g.path = path;
        if (always || g.pits.length > 1) g.toward = parent;
    }

    // ---------------------------------------------------------------- flow graph

    /** Downstream target: a lattice node, OCEAN_ID, NONE, or BASIN_FLAG (into the basin of terminal(key)). */
    long down(long key) {
        Tile tile = tile(key); int k = idx(key);
        long known = (long) LONGS.getOpaque(tile.down, k);
        if (known != DOWN_UNKNOWN) return known;
        long d = computeDown(key);
        LONGS.setOpaque(tile.down, k, d);
        return d;
    }
    private long computeDown(long key) {
        byte r = receiver(key);
        if (r == OCEAN) return OCEAN_ID;
        long t = terminal(key);
        if (t != OCEAN_ID) {
            Group g = group(t);
            if (g == null) return r < 8 ? nb(key, r) : NONE;
            switch (g.kind) {
                case Group.SEA -> { if (g.flood.contains(key)) return OCEAN_ID; }
                case Group.BASIN -> {
                    if (g.isInterior(key)) {
                        // Sink basin: on along the flood tree to the sink, inside the basin only (no cycle through the rim).
                        if (g.sink && g.toward != null) {
                            long next = g.toward.get(key);
                            if (next != NONE && g.isInterior(next)) {
                                // The first node inside a rift may be halfway down
                                // the wall. Keep its discharge in the same drainage
                                // tree until the bed actually levels out. A ponor,
                                // in contrast, is an underground intake.
                                if (!inputs.sink(x(key), z(key))
                                        || !g.ponor && h(next) <= h(key)
                                        && inputs.sink(x(next), z(next))) return next;
                            }
                        }
                        return BASIN_FLAG;
                    }
                    if (key == g.flood.rim && r != PIT && !g.ponor) return g.flood.beyond;
                }
                case Group.BREACH -> {
                    int i = g.pathIndex(key);
                    if (i >= 0) return i + 1 < g.path.length ? g.path[i + 1] : g.flood.beyond;
                    if (g.toward != null && g.flood.contains(key)) { long next = g.toward.get(key); if (next != NONE) return next; }
                }
                default -> { }
            }
        }
        if (r == PIT) return NONE;
        return nb(key, r);
    }
    /** Basin a node drains into (for BASIN_FLAG), else null. */
    Group basinOf(long key) {
        long t = terminal(key);
        return t == OCEAN_ID ? null : group(t);
    }

    private final ConcurrentHashMap<Long, Group[]> rimDonors = new ConcurrentHashMap<>();
    private static final Group[] NO_GROUPS = new Group[0];

    private short donorMask(long key) {
        Tile tile = tile(key); int k = idx(key);
        short bits = (short) SHORTS.getAcquire(tile.donorBits, k);
        if (bits < 0) {
            bits = 0;
            for (int d = 0; d < 8; d++) if (down(nb(key, d)) == key) bits |= (short) (1 << d);
            Group[] lakes = rimLakes(key);
            if (lakes.length > 0) { rimDonors.put(hashed(key), lakes); bits |= 0x100; }
            SHORTS.setRelease(tile.donorBits, k, bits);
        }
        return bits;
    }
    private Group[] rimDonorLakes(long key, short bits) {
        if ((bits & 0x100) == 0) return NO_GROUPS;
        Group[] lakes = rimDonors.get(hashed(key));
        return lakes != null ? lakes : rimLakes(key);
    }
    /** Upstream neighbours draining into a lattice node: lattice donors, then lakes whose rim it is. */
    Object[] donors(long key) {
        short bits = donorMask(key);
        Group[] lakes = rimDonorLakes(key, bits);
        Object[] out = new Object[Integer.bitCount(bits & 0xFF) + lakes.length];
        int n = 0;
        for (int d = 0; d < 8; d++) if ((bits & (1 << d)) != 0) out[n++] = nb(key, d);
        for (Group g : lakes) out[n++] = g;
        return out;
    }
    /** Lakes whose rim is this node (deterministic order). */
    private Group[] rimLakes(long key) {
        ArrayList<Group> lakes = null;
        for (int d = -1; d < 8; d++) {
            long m = d < 0 ? key : nb(key, d);
            long t = terminal(m);
            if (t == OCEAN_ID) continue;
            Group g = group(t);
            // A ponor's basin never overflows: its rim gets none of its water (Group.ponor).
            if (g.kind == Group.BASIN && g.flood.rim == key && !g.ponor) {
                if (lakes == null) lakes = new ArrayList<>(1);
                if (!lakes.contains(g)) lakes.add(g);
            }
        }
        return lakes == null ? NO_GROUPS : lakes.toArray(NO_GROUPS);
    }
    private static final long[] NO_LONGS = new long[0];
    private long[] groupDonors(Group g) {
        long[] out = null;
        int n = 0;
        for (long u : g.interior) for (int d = 0; d < 8; d++) {
            long v = nb(u, d);
            if (!g.isInterior(v) && down(v) == u) {
                if (out == null) out = new long[16];
                else if (n == out.length) out = Arrays.copyOf(out, out.length << 1);
                out[n++] = v;
            }
        }
        return out == null ? NO_LONGS : (n == out.length ? out : Arrays.copyOf(out, n));
    }

    // ---------------------------------------------------------------- accumulation

    /** Acquire/release access to the flow of a node: the flow publishes the pair area-flow of the node. With plain reads a
     * thread could see the flow of a node another thread just computed and still its old NaN area, and add NaN to the
     * area of everything downstream for good (audit 01.12 B-1). */
    private static final java.lang.invoke.VarHandle FLOATS = java.lang.invoke.MethodHandles.arrayElementVarHandle(float[].class);
    private boolean computedNode(long k) {
        return !Float.isNaN((float) FLOATS.getAcquire(tile(k).flow, idx(k)));
    }
    /** Catchment area (km²) of a node. */
    public double area(long key) {
        // A lazily computed value is read again until it is there: a concurrent trim can drop the tile between
        // the computation and the read (the new tile starts empty) - audit 22.11 FG3-01.
        for (int attempt = 0; ; attempt++) {
            accumulate(key);
            Tile t = tile(key); int k = idx(key);
            if (!Float.isNaN((float) FLOATS.getAcquire(t.flow, k))) {
                float v = (float) FLOATS.getOpaque(t.area, k);
                if (!Float.isNaN(v)) return v;
            }
            if (attempt >= RETRIES) { retriesExhausted(key); return (float) FLOATS.getOpaque(t.area, k); }
        }
    }
    static final int RETRIES = 16;
    /** A lazy value still missing after RETRIES reads (code audit 24.11 K-10: it used to come back silently as NaN or
     * "no channel"). With whole-model renewal nothing drops a tile under a running computation any more. */
    private static void retriesExhausted(long key) {
        dev.freshgenerator.core.Diagnostics.broken("hydro-retries", "FreshGenerator drainage: a lazy value of node " + ni(key) + "," + nj(key) + " is missing after " + RETRIES + " reads");
    }
    /** Runoff-weighted catchment ("effective area", km²) of a node. */
    public double flow(long key) {
        for (int attempt = 0; ; attempt++) {
            accumulate(key);
            float v = (float) FLOATS.getAcquire(tile(key).flow, idx(key));
            if (!Float.isNaN(v)) return v;
            if (attempt >= RETRIES) { retriesExhausted(key); return v; }
        }
    }

    private void accumulate(long start) {
        if (computedNode(start)) return;
        int cap = 32, sp = 0;
        long[] sKey = new long[cap];
        Group[] sGroup = new Group[cap];
        short[] sMask = new short[cap];
        Group[][] sLakes = new Group[cap][];
        long[][] sGDonors = new long[cap][];
        int[] sNext = new int[cap];
        double[] sArea = new double[cap], sFlow = new double[cap];
        LongSet onNodes = null;
        sKey[0] = start; sMask[0] = -1;
        while (sp >= 0) {
            Group fg = sGroup[sp];
            if (fg != null) {
                long[] gd = sGDonors[sp];
                if (gd == null) {
                    sGDonors[sp] = gd = groupDonors(fg);
                    double a = 0, fl = 0;
                    for (long u : fg.interior) { a += CELL_KM2; fl += CELL_KM2 * runoff(u); }
                    sArea[sp] = a; sFlow[sp] = fl;
                }
                int nxt = sNext[sp];
                boolean pushed = false;
                while (nxt < gd.length) {
                    long dk = gd[nxt];
                    if (computedNode(dk)) {
                        Tile t = tile(dk); int idx = idx(dk);
                        sArea[sp] += (float) FLOATS.getOpaque(t.area, idx);
                        sFlow[sp] += (float) FLOATS.getAcquire(t.flow, idx);
                        nxt++;
                        continue;
                    }
                    boolean on;
                    if (onNodes != null) on = onNodes.contains(dk);
                    else { on = false; for (int i = 0; i <= sp; i++) if (sGroup[i] == null && sKey[i] == dk) { on = true; break; } }
                    if (on) {
                        dev.freshgenerator.core.Diagnostics.broken("hydro-accumulate-cycle", "FreshGenerator water: a cycle of flow in the drainage model; its area is not counted twice");
                        nxt++;
                        continue;
                    }
                    sNext[sp] = nxt;
                    int nextSp = sp + 1;
                    if (nextSp == cap) {
                        cap <<= 1;
                        sKey = Arrays.copyOf(sKey, cap); sGroup = Arrays.copyOf(sGroup, cap);
                        sMask = Arrays.copyOf(sMask, cap); sLakes = Arrays.copyOf(sLakes, cap);
                        sGDonors = Arrays.copyOf(sGDonors, cap); sNext = Arrays.copyOf(sNext, cap);
                        sArea = Arrays.copyOf(sArea, cap); sFlow = Arrays.copyOf(sFlow, cap);
                    }
                    sp = nextSp;
                    sKey[sp] = dk; sGroup[sp] = null; sMask[sp] = -1; sLakes[sp] = null; sGDonors[sp] = null; sNext[sp] = 0;
                    if (onNodes != null) onNodes.add(dk);
                    else if (sp >= 24) {
                        onNodes = new LongSet(64);
                        for (int i = 0; i <= sp; i++) if (sGroup[i] == null) onNodes.add(sKey[i]);
                    }
                    pushed = true;
                    break;
                }
                if (pushed) continue;
                double area = sArea[sp], flow = sFlow[sp];
                sGroup[sp] = null; sGDonors[sp] = null;
                sp--;
                decide(fg, area, flow);
            } else {
                long fk = sKey[sp];
                short mask = sMask[sp];
                Group[] lakes;
                if (mask < 0) {
                    sMask[sp] = mask = donorMask(fk);
                    sLakes[sp] = lakes = rimDonorLakes(fk, mask);
                    sArea[sp] = CELL_KM2; sFlow[sp] = CELL_KM2 * runoff(fk);
                } else lakes = sLakes[sp];
                int nxt = sNext[sp];
                boolean pushed = false;
                while (nxt < 8) {
                    if ((mask & (1 << nxt)) == 0) { nxt++; continue; }
                    long dk = nb(fk, nxt);
                    if (computedNode(dk)) {
                        Tile t = tile(dk); int idx = idx(dk);
                        sArea[sp] += (float) FLOATS.getOpaque(t.area, idx);
                        // Transmission losses of dry land (the donor's own aridity over the link to this node).
                        sFlow[sp] += (float) FLOATS.getAcquire(t.flow, idx) * HydroClimate.transmission(t.runoff[idx], dist(dk, fk));
                        nxt++;
                        continue;
                    }
                    boolean on;
                    if (onNodes != null) on = onNodes.contains(dk);
                    else { on = false; for (int i = 0; i <= sp; i++) if (sGroup[i] == null && sKey[i] == dk) { on = true; break; } }
                    if (on) {
                        dev.freshgenerator.core.Diagnostics.broken("hydro-accumulate-cycle", "FreshGenerator water: a cycle of flow in the drainage model; its area is not counted twice");
                        nxt++;
                        continue;
                    }
                    sNext[sp] = nxt;
                    int nextSp = sp + 1;
                    if (nextSp == cap) {
                        cap <<= 1;
                        sKey = Arrays.copyOf(sKey, cap); sGroup = Arrays.copyOf(sGroup, cap);
                        sMask = Arrays.copyOf(sMask, cap); sLakes = Arrays.copyOf(sLakes, cap);
                        sGDonors = Arrays.copyOf(sGDonors, cap); sNext = Arrays.copyOf(sNext, cap);
                        sArea = Arrays.copyOf(sArea, cap); sFlow = Arrays.copyOf(sFlow, cap);
                    }
                    sp = nextSp;
                    sKey[sp] = dk; sGroup[sp] = null; sMask[sp] = -1; sLakes[sp] = null; sGDonors[sp] = null; sNext[sp] = 0;
                    if (onNodes != null) onNodes.add(dk);
                    else if (sp >= 24) {
                        onNodes = new LongSet(64);
                        for (int i = 0; i <= sp; i++) if (sGroup[i] == null) onNodes.add(sKey[i]);
                    }
                    pushed = true;
                    break;
                }
                if (pushed) continue;
                while (nxt < 8 + lakes.length) {
                    Group g = lakes[nxt - 8];
                    if (!Double.isNaN(g.flow)) {
                        if (g.state == Group.LAKE) { sArea[sp] += g.area; sFlow[sp] += g.flow; }
                        nxt++;
                        continue;
                    }
                    boolean on = isDeciding(g);
                    for (int i = 0; !on && i <= sp; i++) if (sGroup[i] == g) { on = true; break; }
                    if (on) {
                        dev.freshgenerator.core.Diagnostics.broken("hydro-accumulate-cycle", "FreshGenerator water: a cycle of flow in the drainage model; its area is not counted twice");
                        nxt++;
                        continue;
                    }
                    sNext[sp] = nxt;
                    int nextSp = sp + 1;
                    if (nextSp == cap) {
                        cap <<= 1;
                        sKey = Arrays.copyOf(sKey, cap); sGroup = Arrays.copyOf(sGroup, cap);
                        sMask = Arrays.copyOf(sMask, cap); sLakes = Arrays.copyOf(sLakes, cap);
                        sGDonors = Arrays.copyOf(sGDonors, cap); sNext = Arrays.copyOf(sNext, cap);
                        sArea = Arrays.copyOf(sArea, cap); sFlow = Arrays.copyOf(sFlow, cap);
                    }
                    sp = nextSp;
                    sKey[sp] = 0; sGroup[sp] = g; sMask[sp] = 0; sLakes[sp] = null; sGDonors[sp] = null; sNext[sp] = 0;
                    pushed = true;
                    break;
                }
                if (pushed) continue;
                double area = sArea[sp], flow = sFlow[sp];
                sLakes[sp] = null;
                if (onNodes != null) onNodes.remove(fk);
                sp--;
                Tile t = tile(fk); int k = idx(fk);
                FLOATS.setOpaque(t.area, k, (float) area);
                FLOATS.setRelease(t.flow, k, (float) flow);
            }
        }
    }
    /** Per-thread stack of basins currently inside decide(): prevents re-entry if a degenerate cycle ever reached them. */
    private static final ThreadLocal<ArrayList<Group>> DECIDING = ThreadLocal.withInitial(() -> new ArrayList<>(2));
    private static boolean isDeciding(Group g) {
        ArrayList<Group> stack = DECIDING.get();
        for (int i = 0; i < stack.size(); i++) if (stack.get(i) == g) return true;
        return false;
    }
    /** True when at least one perennial wet channel (baseChannel == 2) enters this basin's interior. */
    private boolean hasWetInflow(Group g) {
        ArrayList<Group> stack = DECIDING.get();
        for (int i = 0; i < stack.size(); i++) if (stack.get(i) == g) return false;
        stack.add(g);
        try {
            for (long u : g.interior) {
                // Interior cells without any outside donor or overflowing rim lake have area = CELL_KM2 < MIN_CHANNEL_AREA.
                if (donorMask(u) == 0) continue;
                if (baseChannel(u) == 2) return true;
            }
            return false;
        } finally {
            stack.remove(stack.size() - 1);
        }
    }
    private void decide(Group g, double area, double flow) {
        HydroClimate.Params cp = paramsAt(g.deepest);
        // Continuous lake rules: the inflow a basin needs to hold a through-flow lake grows with aridity (3.0 in
        // deserts, 1.5 in savannas, 0 in humid land); below it, unfed arid/semi-arid basins stay dry, while a
        // watertight basin receiving a live perennial river forms a terminal endorheic lake (Group.POND, iter52).
        double arid = Math.max(cp.arid(), g.aridShare), semi = Math.max(cp.semiArid(), g.semiShare);
        double need = 3.0 * arid + 1.5 * semi;
        int state;
        // A water body needs a level proven watertight on the block scale before any river reads its state:
        // without one the basin is dry (no lake without water that still feeds a river).
        if (g.flood.beyond == NONE || g.preLevel == NO_WATER) state = Group.DRY;
        else if (flow >= need) state = Group.LAKE;
        // Below through-flow need in arid/semi-arid climates: keep unfed hollows dry (no savanna lake explosion),
        // but turn basins fed by a perennial wet river into terminal endorheic ponds so rivers never dead-end on dry ground.
        else if (arid >= 0.5 || semi >= 0.5) {
            state = g.kind == Group.BASIN && !g.sink && !g.ponor && area >= HydroClimate.MIN_CHANNEL_AREA && hasWetInflow(g)
                    ? Group.POND : Group.DRY;
        } else {
            state = Group.POND;
        }
        Tile dt = tile(g.deepest); int dk = idx(g.deepest);
        boolean aboveSea = dt.h[dk] >= SEA_LEVEL || inputs.seaFree(dt.x[dk], dt.z[dk]);
        g.pan = state == Group.DRY && g.kind == Group.BASIN && g.preLevel != NO_WATER && g.flood.beyond != NONE
                && aboveSea
                && dev.freshgenerator.core.LandBiomeRules.playaClimate(arid, semi, dt.t[dk], dt.m[dk], Math.max(dt.h[dk], g.preLevel));
        g.area = area;
        g.state = state;
        g.flow = flow; // published last: computed() reads flow
    }
    double runoff(long key) {
        Tile t = tile(key); int k = idx(key);
        return t.runoff[k];
    }

    /** Basin accumulation and state (forces the computation through any rim node's donors). */
    Group decided(Group g) {
        if (Double.isNaN(g.flow)) {
            accumulate(g.flood.rim);
            if (Double.isNaN(g.flow)) accumulateGroup(g);
        }
        return g;
    }
    private void accumulateGroup(Group g) {
        // The rim may drain elsewhere; compute the basin directly through its own donors.
        double area = 0, flow = 0;
        for (long u : g.interior) { area += CELL_KM2; flow += CELL_KM2 * runoff(u); }
        for (long k : groupDonors(g)) { area += area(k); flow += flow(k); }
        if (Double.isNaN(g.flow)) decide(g, area, flow);
    }

    // ---------------------------------------------------------------- channels

    /** Slope from a node to its downstream lattice node (0.02 into basins or the sea). */
    double slope(long key) {
        long d = down(key);
        if (d == OCEAN_ID || d == NONE || d == BASIN_FLAG) return 0.02;
        return Math.max(0, h(key) - h(d)) / Math.max(1, dist(key, d));
    }

    /** 0 none, 1 dry channel, 2 wet channel. A node without a channel of its own that is the hollow above a spring
     * (hollow) is a dry channel: the dry swale leading down to the first water. */
    public int channel(long key) {
        int c = baseChannel(key);
        return c == 0 && hollow(key) ? 1 : c;
    }
    /** Channel state by catchment and flow alone (no hollows). */
    private int baseChannel(long key) {
        for (int attempt = 0; ; attempt++) {
            int c = channelOnce(key);
            if (c != UNKNOWN) return Math.max(0, c);
            if (attempt >= RETRIES) { retriesExhausted(key); return 0; }
        }
    }

    /** A spring: a wet channel node fed by no wet channel and no lake (its water starts here by the flow threshold). */
    public boolean springHead(long key) {
        if (channel(key) != 2) return false;
        short mask = donorMask(key);
        for (int d = 0; d < 8; d++) if ((mask & (1 << d)) != 0 && channel(nb(key, d)) == 2) return false;
        for (Group g : rimDonorLakes(key, mask)) if (decided(g).state == Group.LAKE) return false;
        return true;
    }

    /** The hollow above a spring (audit 28.11 water: 10 of 22 stream heads began as a band of water 3-4 blocks wide on
     * flat dry ground, no swale above them - seed -869037079925913110 X429 Y63 Z-239: 49 dry samples up the donor, no
     * bank above the centre on 14 sections). A channel head sits at the foot of a hollow that gathers the water of its
     * slope (Montgomery and Dietrich 1988): the largest donor of a spring that no channel enters carries a dry swale
     * down to it. A pure function of the base channel states of the spring and its donors (any query order). */
    private boolean hollow(long key) {
        Tile t = tile(key); int k = idx(key);
        byte v = (byte) BYTES.getOpaque(t.hollow, k);
        if (v == UNKNOWN) { v = (byte) (hollowOf(key) ? 1 : 0); BYTES.setOpaque(t.hollow, k, v); }
        return v == 1;
    }
    private boolean hollowOf(long key) {
        if (ocean(key)) return false;
        long dn = down(key);
        if (dn == NONE || dn == OCEAN_ID || dn == BASIN_FLAG || ocean(dn) || area(dn) < HydroClimate.MIN_CHANNEL_AREA) return false;
        // Cheapest tests first (most nodes are not the largest donor of anything): the lake decision of a basin donor
        // builds the lake's block-level fill (audit bench 28.11: 15% of a lowland chunk when it came first).
        short mask = donorMask(dn);
        long best = NONE; double ba = -1;
        for (int d = 0; d < 8; d++) if ((mask & (1 << d)) != 0) {
            long dk = nb(dn, d);
            double a = area(dk);
            if (a > ba || (a == ba && dk < best)) { ba = a; best = dk; }
        }
        if (best != key || baseChannel(dn) != 2) return false;
        for (int d = 0; d < 8; d++) if ((mask & (1 << d)) != 0 && baseChannel(nb(dn, d)) > 0) return false;
        for (Group g : rimDonorLakes(dn, mask)) if (decided(g).state == Group.LAKE) return false;
        return true;
    }
    private int channelOnce(long key) {
        Tile t = tile(key); int k = idx(key);
        byte c = (byte) BYTES.getOpaque(t.chan, k);
        if (c != UNKNOWN) return c;
        long[] stack = new long[32];
        int sp = 0;
        LongSet onStack = null;
        stack[0] = key;
        while (sp >= 0) {
            long n = stack[sp];
            Tile tn = tile(n); int kn = idx(n);
            if ((byte) BYTES.getOpaque(tn.chan, kn) != UNKNOWN) { if (onStack != null) onStack.remove(n); sp--; continue; }
            double a = area(n);
            if (a < HydroClimate.MIN_CHANNEL_AREA) { BYTES.setOpaque(tn.chan, kn, (byte) 0); if (onStack != null) onStack.remove(n); sp--; continue; }
            short mask = donorMask(n);
            boolean pending = false;
            for (int d = 0; d < 8; d++) {
                if ((mask & (1 << d)) == 0) continue;
                long dk = nb(n, d);
                if ((byte) BYTES.getOpaque(tile(dk).chan, idx(dk)) != UNKNOWN) continue;
                boolean on;
                if (onStack != null) on = onStack.contains(dk);
                else { on = false; for (int i = 0; i <= sp; i++) if (stack[i] == dk) { on = true; break; } }
                if (!on && area(dk) >= HydroClimate.MIN_CHANNEL_AREA) {
                    if (++sp == stack.length) stack = Arrays.copyOf(stack, stack.length << 1);
                    stack[sp] = dk;
                    if (onStack != null) onStack.add(dk);
                    else if (sp >= 24) { onStack = new LongSet(64); for (int i = 0; i <= sp; i++) onStack.add(stack[i]); }
                    pending = true; break;
                }
            }
            if (pending) continue;
            if (onStack != null) onStack.remove(n);
            sp--;
            boolean channel = a >= HydroClimate.channelArea(tn.chanArea[kn], slope(n), h(n)), wetDonor = false, chanDonor = false;
            for (int d = 0; d < 8; d++) {
                if ((mask & (1 << d)) == 0) continue;
                long dk = nb(n, d);
                byte dc = (byte) BYTES.getOpaque(tile(dk).chan, idx(dk));
                if (dc > 0) { channel = true; chanDonor = true; }
                if (dc == 2) wetDonor = true;
            }
            for (Group g : rimDonorLakes(n, mask)) {
                // State only: the lake's block-level fill needs channel geometry (no recursion).
                if (isDeciding(g)) continue;
                decided(g);
                if (g.state == Group.LAKE) { channel = true; wetDonor = true; chanDonor = true; }
            }
            // Suppress tiny 1-step coastal ditches that start on flat ground right next to the ocean with no upstream channel.
            if (channel && !chanDonor && down(n) == OCEAN_ID && h(n) <= SEA_LEVEL + 3.0 && slope(n) < 0.04) {
                channel = a >= 2.2 * HydroClimate.channelArea(tn.chanArea[kn], slope(n), h(n));
            }
            byte r = 0;
            // Permanent water: from WET_FLOW scaled by the climate (savannas need far more catchment than forests,
            // mountains far less - audit 23.11 water B-6/B-7).
            if (channel) r = (byte) (wetDonor || flow(n) >= HydroClimate.wetFlow(tn.wetK[kn], slope(n), h(n)) ? 2 : 1);
            BYTES.setOpaque(tn.chan, kn, r);
        }
        return (byte) BYTES.getOpaque(tile(key).chan, idx(key));
    }

    /** Main (largest) channel donor of a node, or NONE. */
    long mainDonor(long key) {
        long best = NONE; double ba = -1;
        short mask = donorMask(key);
        for (int d = 0; d < 8; d++) if ((mask & (1 << d)) != 0) {
            long dk = nb(key, d);
            if (channel(dk) > 0) {
                double a = area(dk);
                if (a > ba || (a == ba && dk < best)) { ba = a; best = dk; }
            }
        }
        return best;
    }

    /** Channel path point of a node: the node position pulled toward its main donor and downstream node
     * (1-2-1 smoothing), shared by every reach that touches the node. */
    double[] pathPoint(long key) {
        double x = x(key), z = z(key);
        if (channel(key) == 0) return new double[]{x, z};
        // A node in a sink (a rift, moved onto its axis) stays there: averaged with its donor the path point left the
        // rift, and the drop into it came before its wall.
        if (inputs.sink((int) x, (int) z)) return new double[]{x, z};
        long md = mainDonor(key), dn = down(key);
        if (dn == OCEAN_ID || dn == BASIN_FLAG) { byte r = receiver(key); dn = r >= 0 && r < 8 ? nb(key, r) : NONE; }
        if (md == NONE || dn == NONE) return offForms(x, z, x, z);
        return offForms((x(md) + 2 * x + x(dn)) / 4, (z(md) + 2 * z + z(dn)) / 4, x, z);
    }
    /** A path point on a karst tower (HydroInputs.formRise) moves off it: to the node itself if that is clear, else to
     * the nearest clear point on rings round it (every reach through the node then bends round the tower instead of
     * cutting a slot through it - seed 8675309 X-908 Z11948, a node 2 blocks from the axis of a tower 60 high). */
    private double[] offForms(double px, double pz, double x, double z) {
        if (formFree(px, pz, PATH_MARGIN)) return new double[]{px, pz};
        if (formFree(x, z, PATH_MARGIN)) return new double[]{x, z};
        for (int r = PATH_RING; r <= PATH_OFF_MAX; r += PATH_RING) {
            int k = Math.max(8, (int) Math.ceil(2 * Math.PI * r / PATH_RING));
            for (int i = 0; i < k; i++) {
                double a = 2 * Math.PI * i / k, qx = px + r * Math.cos(a), qz = pz + r * Math.sin(a);
                if (formFree(qx, qz, PATH_MARGIN)) return new double[]{qx, qz};
            }
        }
        return new double[]{px, pz};
    }
    /** No form at (x, z) nor at the four points margin blocks away along the axes. */
    private boolean formFree(double x, double z, double margin) {
        if (inputs.formRise((int) Math.floor(x), (int) Math.floor(z)) > 0.5) return false;
        if (margin <= 0) return true;
        return inputs.formRise((int) Math.floor(x + margin), (int) Math.floor(z)) <= 0.5
                && inputs.formRise((int) Math.floor(x - margin), (int) Math.floor(z)) <= 0.5
                && inputs.formRise((int) Math.floor(x), (int) Math.floor(z + margin)) <= 0.5
                && inputs.formRise((int) Math.floor(x), (int) Math.floor(z - margin)) <= 0.5;
    }
    static final int PATH_RING = 3, PATH_OFF_MAX = 45;
    static final double PATH_MARGIN = 6;

    /** Wet channel donors of a node other than the given one (siblings at a confluence). */
    long[] wetSiblings(long key, long except) {
        short mask = donorMask(key);
        long[] tmp = new long[8];
        int n = 0;
        for (int d = 0; d < 8; d++) if ((mask & (1 << d)) != 0) {
            long dk = nb(key, d);
            if (dk != except && channel(dk) == 2) tmp[n++] = dk;
        }
        return n == 0 ? NO_LONGS : Arrays.copyOf(tmp, n);
    }

    // ---------------------------------------------------------------- big waterfalls

    /** Big waterfalls (user request 02.12, audit 01.12: every fall of 12 blocks and more was on a creek 2-4 wide, "no
     * natural big waterfalls that form lakes and rivers"). Rivers wide enough to fall as a curtain run only on the coastal
     * lowland near the sea level, where they have nothing to fall over: seed 656023301501852, 24 x 24 km - all 820 reaches
     * wider than 8 blocks at water levels below Y70, 1300 of the 1338 losing less than a block; the larger rivers of the
     * uplands (4.4-7.5 wide) lose their height gradually, a block or two per reach, and cross a step of the ground (an
     * escarpment) only 29 times, at the sea level 22 of them. A knickpoint on a resistant rock band concentrates that
     * descent: the river runs at its level on the cap rock, spreads over it and falls at its edge into a plunge pool, and
     * below the fall it runs in the gorge the fall cut while it retreated, until the valley floor comes down to its level
     * (Niagara, the Rhine Falls, Gullfoss; Lamb and Dietrich 2009).
     * <p>The decision reads the lattice only (heights, flows, routing; never a water level - HydroReach.build reads it): a
     * wet node whose river is at least BIG_WIDTH wide, the main stem of a wet channel node below it at least BIG_REACH_MIN
     * blocks away, and a channel chain below that loses at least BIG_MIN + BIG_MARGIN blocks within BIG_CHAIN nodes
     * without entering a lake basin, a sink or the sea level; then a seeded draw (BIG_CHANCE by the landscape) that is the
     * lowest among the drawn candidates within BIG_SPACING nodes up and down the main stem (one fall per gorge). Height:
     * the descent of the chain less BIG_MARGIN, at most bigMax(width). 0 for none. */
    int bigFall(long key) {
        Tile t = tile(key); int k = idx(key);
        byte v = (byte) BYTES.getOpaque(t.big, k);
        if (v != UNKNOWN) return v;
        int h = bigFallOnce(key);
        BYTES.setOpaque(t.big, k, (byte) h);
        return h;
    }
    private int bigFallOnce(long key) {
        int h = bigCandidate(key);
        if (h == 0) return 0;
        double u = bigDraw(key);
        if (u >= BIG_CHANCE * bigFactor(setting(key))) return 0;
        long c = key;
        for (int i = 0; i < BIG_SPACING; i++) {
            c = mainDonor(c);
            if (c == NONE || channel(c) != 2) break;
            if (bigBeats(c, key, u)) return 0;
        }
        c = key;
        for (int i = 0; i < BIG_SPACING; i++) {
            long d = down(c);
            if (d == NONE || d == OCEAN_ID || d == BASIN_FLAG || channel(d) != 2) break;
            c = d;
            if (bigBeats(c, key, u)) return 0;
        }
        return h;
    }
    /** Whether a drawn candidate other than key comes first (lower draw, then the smaller key). */
    private boolean bigBeats(long other, long key, double u) {
        if (bigCandidate(other) == 0) return false;
        double v = bigDraw(other);
        if (v >= BIG_CHANCE * bigFactor(setting(other))) return false;
        return v < u || (v == u && other < key);
    }
    private double bigDraw(long key) { return (hash(seed ^ BIG_SALT, ni(key), nj(key)) >>> 11) * 0x1.0p-53; }
    /** Height of a big waterfall a node could carry (BIG rules without the draw), 0 when it cannot. */
    int bigCandidate(long key) {
        Tile t = tile(key); int k = idx(key);
        byte v = (byte) BYTES.getOpaque(t.bigCand, k);
        if (v != UNKNOWN) return v;
        int h = bigCandidateOnce(key);
        BYTES.setOpaque(t.bigCand, k, (byte) h);
        return h;
    }
    private int bigCandidateOnce(long key) {
        // The width first: most channels are creeks, and the landform lookups of the sink and the setting cost more (audit
        // 03.12: bigCandidate held 13% of the samples of a window without a fall).
        if (channel(key) != 2 || ocean(key)) return 0;
        double width = HydroClimate.width(widthK(key), flow(key));
        if (width < BIG_WIDTH) return 0;
        if (bigFactor(setting(key)) <= 0 || inputs.sink(x(key), z(key))) return 0;
        long n = down(key);
        if (n == NONE || n == OCEAN_ID || n == BASIN_FLAG || channel(n) != 2 || mainDonor(n) != key) return 0;
        if (springHead(key)) return 0;
        double[] a = pathPoint(key), b = pathPoint(n);
        if (Math.hypot(a[0] - b[0], a[1] - b[1]) < BIG_REACH_MIN) return 0;
        double low = bigLow(key);
        if (Double.isNaN(low)) return 0;
        double height = Math.min(bigMax(width), h(key) - low - BIG_MARGIN);
        return height >= BIG_MIN ? (int) Math.floor(height) : 0;
    }
    /** Lowest lattice height of the channel chain below a node within BIG_CHAIN nodes: wet channel nodes that are no lake
     * interior, no sink and stand above the sea (the gorge comes back to the valley floor there); NaN when the first node
     * below is none of these. */
    double bigLow(long key) {
        double low = Double.NaN;
        long c = key;
        for (int i = 0; i < BIG_CHAIN; i++) {
            long d = down(c);
            if (d == NONE || d == OCEAN_ID || d == BASIN_FLAG || ocean(d) || channel(d) != 2) break;
            long dd = down(d);
            if (dd == BASIN_FLAG || dd == OCEAN_ID || inputs.sink(x(d), z(d)) || h(d) < SEA_LEVEL + 1) break;
            c = d;
            low = Double.isNaN(low) ? h(d) : Math.min(low, h(d));
        }
        return low;
    }
    /** Highest big waterfall of a river of a given width: 8 + 3 blocks per block of width, BIG_TOP at most. */
    static double bigMax(double width) { return Math.min(BIG_TOP, 8 + 3 * width); }
    /** Share of the candidates that fall, by landscape: hard rock and plateau edges of the mountains, the tropics and the
     * shields of the north more often; never in wetlands. */
    static double bigFactor(HydroClimate.Setting s) {
        return switch (s) {
            case ALPINE, TROPICAL -> 1.0; case BOREAL -> 0.9; case SAVANNA -> 0.8; case ARCTIC, TEMPERATE -> 0.75;
            case DESERT, BADLANDS -> 0.6; case WETLAND -> 0.0;
        };
    }
    /** How far (blocks) the river at a node runs below the natural lattice level because of a big waterfall upstream on
     * its main stem (its gorge), 0 outside a gorge. Lattice only: the valley form of the reaches reads it. */
    double gorgeDepth(long key) {
        double depth = 0;
        long c = key;
        for (int i = 0; i < BIG_CHAIN; i++) {
            c = mainDonor(c);
            if (c == NONE || channel(c) != 2) break;
            int h = bigFall(c);
            if (h > 0) depth = Math.max(depth, h(key) - (h(c) - h));
        }
        return depth;
    }
    /** Water level below a big waterfall of node key with water at level: the fall's height lower, but never below the
     * natural water of the lowest node of the chain below (the gorge ends there), +infinity when less than BIG_APPLY
     * blocks are left (a river already running deep below its node: no fall). */
    double gorgeLevel(long key, double level, int height) {
        double low = bigLow(key);
        if (Double.isNaN(low)) return Double.POSITIVE_INFINITY;
        double drop = Math.min(height, level - (low - 1));
        return drop >= BIG_APPLY ? level - drop : Double.POSITIVE_INFINITY;
    }
    static final double BIG_APPLY = 6;
    /** A river of BIG_WIDTH blocks (above the creeks' soft floor of 3-3.5: a stream that gathers a square kilometre or
     * more of runoff), a fall of BIG_MIN blocks at least, the descent BIG_MARGIN short of the chain's (the gorge comes
     * back to the valley floor before the chain ends), at least BIG_REACH_MIN blocks between the nodes (room for the
     * pool), BIG_TOP blocks at most. */
    static final double BIG_WIDTH = 3.6, BIG_MIN = 8, BIG_MARGIN = 2, BIG_REACH_MIN = 26, BIG_TOP = 40, BIG_CHANCE = 0.7;
    static final int BIG_CHAIN = 10, BIG_SPACING = 10;
    static final long BIG_SALT = 0x6B19FA11L;

    // ---------------------------------------------------------------- water levels

    /** Level of the first water body downstream (sea, lake, pond), or -infinity. */
    double receivingLevel(long key) {
        Tile t = tile(key); int k = idx(key);
        float known0 = (float) FLOATS.getOpaque(t.recvLevel, k);
        if (!Float.isNaN(known0)) return known0;
        long[] path = new long[32];
        int pathLen = 0;
        LongSet seen = null;
        long cur = key; double result;
        while (true) {
            Tile tc = tile(cur); int kc = idx(cur);
            float known = (float) FLOATS.getOpaque(tc.recvLevel, kc);
            if (!Float.isNaN(known)) { result = known; break; }
            boolean dup;
            if (seen != null) dup = !seen.add(cur);
            else {
                dup = false;
                for (int i = 0; i < pathLen; i++) if (path[i] == cur) { dup = true; break; }
                if (!dup && pathLen == 24) {
                    seen = new LongSet(64);
                    for (int i = 0; i < pathLen; i++) seen.add(path[i]);
                    seen.add(cur);
                }
            }
            if (dup) { result = Double.NEGATIVE_INFINITY; break; } // defensive: cyclic routing
            if (pathLen == path.length) path = Arrays.copyOf(path, path.length << 1);
            path[pathLen++] = cur;
            long d = down(cur);
            if (d == OCEAN_ID) { result = SEA_WATER; break; }
            if (d == NONE) { result = Double.NEGATIVE_INFINITY; break; }
            if (d == BASIN_FLAG) {
                Group g = basinOf(cur);
                int w = g == null ? NO_WATER : water(g);
                result = w == NO_WATER ? Double.NEGATIVE_INFINITY : w;
                break;
            }
            cur = d;
            if (pathLen > 200_000) {
                dev.freshgenerator.core.Diagnostics.broken("hydro-flowpath", "FreshGenerator drainage: flow path from node " + ni(key) + "," + nj(key) + " does not terminate");
                result = Double.NEGATIVE_INFINITY; break;
            }
        }
        float fr = (float) result;
        for (int i = 0; i < pathLen; i++) { long p = path[i]; FLOATS.setOpaque(tile(p).recvLevel, idx(p), fr); }
        return result;
    }

    private final ConcurrentHashMap<Group, java.util.concurrent.CompletableFuture<Integer>> buildingWater = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Group, java.util.concurrent.CompletableFuture<HydroOutlet>> buildingOutlet = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Group, java.util.concurrent.CompletableFuture<HydroLakes.Mask>> buildingPlaya = new ConcurrentHashMap<>();

    /** Integer top water block of a lake or pond, or NO_WATER (dry basins, sea groups, breaches). */
    public int water(Group g) {
        int w = g.water;
        if (w != NO_WATER - 1) return w;
        decided(g);
        // Deduplicate per lake via ManagedBlocker (core.Waits) instead of synchronized(g): lets ForkJoinPool compensate
        // waiting workers without helping unrelated chunk tasks (eliminates 1.54 s monitor stalls on massif).
        var mine = new java.util.concurrent.CompletableFuture<Integer>();
        var other = buildingWater.putIfAbsent(g, mine);
        if (other != null) return dev.freshgenerator.core.Waits.await(other);
        try {
            w = g.water;
            if (w != NO_WATER - 1) { mine.complete(w); return w; }
            int result = NO_WATER;
            HydroLakes.Mask mask = null;
            if (g.kind == Group.BASIN && (g.state == Group.LAKE || g.state == Group.POND)) {
                double bottom = h(g.deepest);
                int target = g.state == Group.LAKE ? (int) Math.ceil(g.flood.level) - 1
                        : (int) Math.floor(bottom + 0.55 * (g.flood.level - bottom));
                if (g.preLevel != NO_WATER) target = Math.min(target, g.preLevel);
                mask = HydroLakes.contain(this, g, target);
                if (mask != null) result = mask.level();
            }
            g.mask = mask;
            g.water = result;
            mine.complete(result);
            return result;
        } catch (RuntimeException | Error e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            buildingWater.remove(g, mine);
        }
    }

    /** Two tributaries can end at the same dry pit: one enters the basin on
     * its last edge, the other already belongs to the basin and is marked
     * INTO_LAKE. They meet at the pit's level, not at the distant shore.
     * Read node levels only: a reach profile may itself be asking for this. */
    int sharedPitLevel(HydroReach incoming) {
        long pit = incoming.to;
        if (incoming.end != HydroReach.INTO_LAKE || receiver(pit) != PIT
                || channel(pit) != 2 || down(pit) != BASIN_FLAG) return NO_WATER;
        Group basin = basinOf(incoming.from);
        if (basin == null || !basin.isInterior(pit) || basinOf(pit) != basin
                || water(basin) == NO_WATER || basin.mask.distance(x(pit), z(pit)) <= 1) return NO_WATER;
        HydroReach donor = wetPitDonor(pit);
        if (donor == null || donor.intoSink(this)) return NO_WATER;
        int stage = (int) Math.floor(water(pit));
        int last = donor.px.length - 1;
        if (stage <= basin.mask.level || water(incoming.from) < stage
                || Math.hypot(incoming.px[incoming.px.length - 1] - donor.px[last],
                              incoming.pz[incoming.pz.length - 1] - donor.pz[last]) > 2) return NO_WATER;
        return stage;
    }

    /** Built only after the basin's water mask is final. Never request a tile from here.
     * A reach with a basin receiver starts at an interior node with an incoming donor. */
    HydroOutlet[] inlets(Group g) {
        var cached = g.inlets;
        if (cached != null) return cached;
        if (water(g) == NO_WATER || g.mask == null) return new HydroOutlet[0];
        ArrayList<HydroOutlet> list = new ArrayList<>();
        for (long u : g.interior) {
            if (donorMask(u) == 0 || channel(u) != 2 || down(u) != BASIN_FLAG || basinOf(u) != g) continue;
            // A lattice pit has no outgoing edge. Its last wet reach ends at the pit as
            // INTO_CHANNEL even when the lake's actual shoreline is still a valley away.
            boolean pit = receiver(u) == PIT;
            HydroReach r = pit ? wetPitDonor(u) : reach(u);
            if (r == null || !pit && r.end != HydroReach.INTO_LAKE) continue;
            // The pit donor already continues from this junction to the shore.
            if (!pit && sharedPitLevel(r) != NO_WATER) continue;
            HydroOutlet inlet = HydroOutlet.inlet(this, g, r);
            if (inlet != null) list.add(inlet);
        }
        HydroOutlet.joinInflows(list);
        // Pure, immutable plans. Concurrent first readers may duplicate the calculation rather
        // than wait on a basin lock while resolving another basin upstream.
        return g.inlets = list.toArray(HydroOutlet[]::new);
    }

    /** All tributaries share the pit's path point. Continue once, on the largest wet
     * tributary's tangent (the overall main donor can be a dry wash). */
    private HydroReach wetPitDonor(long pit) {
        short mask = donorMask(pit);
        long best = NONE;
        double largest = -1;
        for (int d = 0; d < 8; d++) {
            if ((mask & (1 << d)) == 0) continue;
            long key = nb(pit, d);
            if (channel(key) != 2) continue;
            double a = area(key);
            if (a > largest || a == largest && key < best) { best = key; largest = a; }
        }
        HydroReach r = best == NONE ? null : reach(best);
        return r != null && r.end == HydroReach.INTO_CHANNEL && r.to == pit ? r : null;
    }

    /** Outlet channel of a lake whose block-scale shore lies away from the start of its outlet river, or null. */
    public HydroOutlet outlet(Group g) {
        HydroOutlet o = g.outlet;
        if (o == null) {
            int w = water(g);
            var mine = new java.util.concurrent.CompletableFuture<HydroOutlet>();
            var other = buildingOutlet.putIfAbsent(g, mine);
            if (other != null) {
                o = dev.freshgenerator.core.Waits.await(other);
            } else {
                try {
                    o = g.outlet;
                    if (o == null) {
                        o = w == NO_WATER || g.state != Group.LAKE ? null : HydroOutlet.build(this, g);
                        g.outlet = o = o == null ? HydroOutlet.NONE : o;
                    }
                    mine.complete(o);
                } catch (RuntimeException | Error e) {
                    mine.completeExceptionally(e);
                    throw e;
                } finally {
                    buildingOutlet.remove(g, mine);
                }
            }
        }
        return o == HydroOutlet.NONE ? null : o;
    }

    /** Outlet channel of a lake whose rim is this node (the lake that overflows into the river starting here). */
    HydroOutlet outletInto(long key) {
        short mask = donorMask(key);
        for (Group g : rimDonorLakes(key, mask)) if (decided(g).state == Group.LAKE) { HydroOutlet o = outlet(g); if (o != null) return o; }
        return null;
    }

    /** Float water level of a wet channel node: not above the ground minus a block, not above any upstream
     * level or bank ceiling, not below the receiving water body. */
    public double water(long key) {
        for (int attempt = 0; ; attempt++) {
            double v = waterOnce(key);
            if (!Double.isNaN(v)) return v;
            if (attempt >= RETRIES) { retriesExhausted(key); return v; }
        }
    }
    private double waterOnce(long key) {
        Tile t = tile(key); int k = idx(key);
        float w0 = (float) FLOATS.getOpaque(t.water, k);
        if (!Float.isNaN(w0)) return w0;
        long[] stack = new long[32];
        int sp = 0;
        LongSet onStack = null;
        stack[0] = key;
        while (sp >= 0) {
            long n = stack[sp];
            Tile tn = tile(n); int kn = idx(n);
            if (!Float.isNaN((float) FLOATS.getOpaque(tn.water, kn))) { if (onStack != null) onStack.remove(n); sp--; continue; }
            short mask = donorMask(n);
            boolean pending = false;
            for (int d = 0; d < 8; d++) {
                if ((mask & (1 << d)) == 0) continue;
                long dk = nb(n, d);
                if (channel(dk) != 2 || !Float.isNaN((float) FLOATS.getOpaque(tile(dk).water, idx(dk)))) continue;
                boolean on;
                if (onStack != null) on = onStack.contains(dk);
                else { on = false; for (int i = 0; i <= sp; i++) if (stack[i] == dk) { on = true; break; } }
                if (!on) {
                    if (++sp == stack.length) stack = Arrays.copyOf(stack, stack.length << 1);
                    stack[sp] = dk;
                    if (onStack != null) onStack.add(dk);
                    else if (sp >= 24) { onStack = new LongSet(64); for (int i = 0; i <= sp; i++) onStack.add(stack[i]); }
                    pending = true; break;
                }
            }
            if (pending) continue;
            if (onStack != null) onStack.remove(n);
            sp--;
            double w = h(n) - 1;
            for (int d = 0; d < 8; d++) {
                if ((mask & (1 << d)) == 0) continue;
                long dk = nb(n, d);
                float dwf;
                if (channel(dk) != 2 || Float.isNaN(dwf = (float) FLOATS.getOpaque(tile(dk).water, idx(dk)))) continue;
                HydroReach rr = reach(dk);
                double dw = dwf;
                w = Math.min(w, Math.min(dw, rr == null ? Double.POSITIVE_INFINITY : rr.bankCeiling()));
                // Below a big waterfall on the main stem the river runs in its gorge, the fall's height lower, until
                // the valley floor comes down to it (bigFall): the minimum carries it on downstream.
                int big = bigFall(dk);
                if (big > 0) w = Math.min(w, gorgeLevel(dk, dw, big));
            }
            for (Group g : rimDonorLakes(n, mask)) {
                int lw = water(g);
                if (g.state == Group.LAKE && lw != NO_WATER) w = Math.min(w, lw);
            }
            // The outgoing reach starts at this level: its own first bank is a ceiling too, so the reaches above
            // end exactly where it begins (no unplanned step at the node).
            HydroReach own = reach(n);
            if (own != null && own.wet) w = Math.min(w, own.startCeiling());
            w = Math.max(w, receivingLevel(n));
            FLOATS.setOpaque(tn.water, kn, (float) w);
        }
        return (float) FLOATS.getOpaque(tile(key).water, idx(key));
    }

    /** Bed of a dry channel node (monotone downstream). */
    public double dryBed(long key) {
        for (int attempt = 0; ; attempt++) {
            double v = dryBedOnce(key);
            if (!Double.isNaN(v)) return v;
            if (attempt >= RETRIES) { retriesExhausted(key); return v; }
        }
    }
    private double dryBedOnce(long key) {
        Tile t = tile(key); int k = idx(key);
        float b0 = (float) FLOATS.getOpaque(t.bed, k);
        if (!Float.isNaN(b0)) return b0;
        long[] stack = new long[32];
        int sp = 0;
        LongSet onStack = null;
        stack[0] = key;
        while (sp >= 0) {
            long n = stack[sp];
            Tile tn = tile(n); int kn = idx(n);
            if (!Float.isNaN((float) FLOATS.getOpaque(tn.bed, kn))) { if (onStack != null) onStack.remove(n); sp--; continue; }
            short mask = donorMask(n);
            boolean pending = false;
            for (int d = 0; d < 8; d++) {
                if ((mask & (1 << d)) == 0) continue;
                long dk = nb(n, d);
                if (channel(dk) != 1 || !Float.isNaN((float) FLOATS.getOpaque(tile(dk).bed, idx(dk)))) continue;
                boolean on;
                if (onStack != null) on = onStack.contains(dk);
                else { on = false; for (int i = 0; i <= sp; i++) if (stack[i] == dk) { on = true; break; } }
                if (!on) {
                    if (++sp == stack.length) stack = Arrays.copyOf(stack, stack.length << 1);
                    stack[sp] = dk;
                    if (onStack != null) onStack.add(dk);
                    else if (sp >= 24) { onStack = new LongSet(64); for (int i = 0; i <= sp; i++) onStack.add(stack[i]); }
                    pending = true; break;
                }
            }
            if (pending) continue;
            if (onStack != null) onStack.remove(n);
            sp--;
            double b = h(n) - HydroClimate.dryDepth(area(n));
            for (int d = 0; d < 8; d++) if ((mask & (1 << d)) != 0) {
                long dk = nb(n, d);
                float dbf;
                if (channel(dk) == 1 && !Float.isNaN(dbf = (float) FLOATS.getOpaque(tile(dk).bed, idx(dk)))) b = Math.min(b, dbf);
            }
            FLOATS.setOpaque(tn.bed, kn, (float) b);
        }
        return (float) FLOATS.getOpaque(tile(key).bed, idx(key));
    }

    // ---------------------------------------------------------------- geometry

    /** Reach from a channel node to its downstream node (null when it has none). */
    public HydroReach reach(long key) {
        HydroReach r = reaches.get(hashed(key));
        if (r != null) return r == HydroReach.ABSENT ? null : r;
        HydroReach made = HydroReach.build(this, key);
        HydroReach prior = reaches.putIfAbsent(hashed(key), made == null ? HydroReach.ABSENT : made);
        HydroReach result = prior != null ? prior : made == null ? HydroReach.ABSENT : made;
        return result == HydroReach.ABSENT ? null : result;
    }

    /** Groups (lakes/ponds with water) whose region touches the lattice nodes in a box. */
    /** The salt flat of a dry basin, or null (the basin is no pan, or its floor is too small or not watertight): the lowest
     * flat of the basin, the cells under PLAYA_DEPTH blocks of a flood over its deepest point - where the water of a rain
     * spreads and dries to a crust (Badwater, Uyuni: a playa is flat to a metre over its whole floor). At least PLAYA_MIN
     * cells. Once per basin via ManagedBlocker. */
    public HydroLakes.Mask playa(Group g) {
        if (g.playaDone) return g.playa;
        decided(g);
        var mine = new java.util.concurrent.CompletableFuture<HydroLakes.Mask>();
        var other = buildingPlaya.putIfAbsent(g, mine);
        if (other != null) return dev.freshgenerator.core.Waits.await(other);
        try {
            if (g.playaDone) { mine.complete(g.playa); return g.playa; }
            HydroLakes.Mask mask = null;
            if (g.pan && !g.sink && !g.ponor) {
                int target = Math.min((int) Math.floor(h(g.deepest)) + PLAYA_DEPTH, g.preLevel);
                mask = HydroLakes.flood(this, g, target);
                if (mask != null && mask.count < PLAYA_MIN) mask = null;
            }
            g.playa = mask;
            g.playaDone = true;
            mine.complete(mask);
            return mask;
        } catch (RuntimeException | Error e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            buildingPlaya.remove(g, mine);
        }
    }
    /** Flood depth over the deepest point of a dry basin that makes its salt flat, and the least flat (cells). */
    static final int PLAYA_DEPTH = 2, PLAYA_MIN = 400;

    /** All BASIN groups touching a node rectangle, scanned once (shared by pansNear and lakesNear in HydroField.build). */
    LinkedHashSet<Group> basinsNear(int i0, int j0, int i1, int j1) {
        LinkedHashSet<Group> out = new LinkedHashSet<>();
        for (int j = j0; j <= j1; j++) for (int i = i0; i <= i1; i++) {
            long n = node(i, j);
            if (ocean(n)) continue;
            long t = terminal(n);
            if (t == OCEAN_ID) continue;
            Group g = group(t);
            if (g.kind != Group.BASIN || !g.flood.contains(n)) continue;
            out.add(g);
        }
        return out;
    }

    /** Fast cold-tile salt flat (playa) check for one column (x, z), mathematically identical to scanning
     * {@code HydroField.Tile.pans} over {@code basinsNear(i0, j0, i1, j1)}. Aborts any downstream walk once elevation
     * drops below {@code ceil(hXZ - 1e-6) - PLAYA_DEPTH} (since {@code h(deepest) <= h(cur)} along steepest descent, no
     * basin below that height can flood (x, z) at {@code floor(h(deepest)) + PLAYA_DEPTH}), and skips {@code decided(g)}
     * whenever the basin's elevation, box, or climate cannot cover (x, z). */
    int playaAtCold(int x, int z, int i0, int j0, int i1, int j1) {
        double hXZ = terrain.at(x, z);
        double minPitH = Math.ceil(hXZ - 1e-6) - PLAYA_DEPTH;
        java.util.HashSet<Group> seen = null;
        for (int j = j0; j <= j1; j++) for (int i = i0; i <= i1; i++) {
            long n = node(i, j);
            if (ocean(n)) continue;
            long cur = n;
            boolean aborted = false;
            int steps = 0;
            while (true) {
                Tile t = tile(cur);
                int k = idx(cur);
                long known = (long) LONGS.getOpaque(t.term, k);
                if (known != NONE) {
                    if (known == OCEAN_ID || h(known) < minPitH) { aborted = true; break; }
                    cur = known;
                    break;
                }
                if (ocean(cur) || t.h[k] < minPitH) { aborted = true; break; }
                byte r = receiver(cur);
                if (r == PIT) break;
                if (r == OCEAN || ++steps > 100_000) { aborted = true; break; }
                cur = nb(cur, r);
            }
            if (aborted) continue;
            Group g = group(cur);
            if (g.kind != Group.BASIN || !g.flood.contains(n)) continue;
            if (seen == null) seen = new java.util.HashSet<>(4);
            if (!seen.add(g)) continue;
            if (!canCoverPlaya(g, x, z, hXZ)) continue;
            decided(g);
            if (g.pan) {
                HydroLakes.Mask p = playa(g);
                if (p != null && p.contains(x, z)) return p.level;
            }
        }
        return NO_WATER;
    }

    private boolean canCoverPlaya(Group g, int x, int z, double hXZ) {
        if (g.sink || g.ponor || g.preLevel == NO_WATER || g.flood.beyond == NONE) return false;
        int maxTarget = Math.min((int) Math.floor(h(g.deepest)) + PLAYA_DEPTH, g.preLevel);
        if (hXZ > maxTarget + 1e-6) return false;
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (long k : g.flood.region) {
            int kx = x(k), kz = z(k);
            if (kx < minX) minX = kx;
            if (kx > maxX) maxX = kx;
            if (kz < minZ) minZ = kz;
            if (kz > maxZ) maxZ = kz;
        }
        if (x < minX - HydroLakes.MARGIN || x > maxX + HydroLakes.MARGIN
                || z < minZ - HydroLakes.MARGIN || z > maxZ + HydroLakes.MARGIN) return false;
        if ((long) (maxX - minX + 2 * HydroLakes.MARGIN + 1) * (maxZ - minZ + 2 * HydroLakes.MARGIN + 1) > HydroLakes.BOX_MAX) {
            return false;
        }
        Tile dt = tile(g.deepest);
        int dk = idx(g.deepest);
        boolean aboveSea = dt.h[dk] >= SEA_LEVEL || inputs.seaFree(dt.x[dk], dt.z[dk]);
        if (!aboveSea) return false;
        HydroClimate.Params cp = paramsAt(g.deepest);
        double arid = Math.max(cp.arid(), g.aridShare), semi = Math.max(cp.semiArid(), g.semiShare);
        return dev.freshgenerator.core.LandBiomeRules.playaClimate(arid, semi, dt.t[dk], dt.m[dk], Math.max(dt.h[dk], g.preLevel));
    }

    /** Dry basins with a salt flat among the basins of a node rectangle (as lakesNear). */
    List<Group> pansNear(int i0, int j0, int i1, int j1) {
        ArrayList<Group> pans = new ArrayList<>();
        for (Group g : basinsNear(i0, j0, i1, j1)) { decided(g); if (g.pan && playa(g) != null) pans.add(g); }
        return pans;
    }

    List<Group> lakesNear(int i0, int j0, int i1, int j1) {
        ArrayList<Group> withWater = new ArrayList<>();
        for (Group g : basinsNear(i0, j0, i1, j1)) if (water(g) != NO_WATER) withWater.add(g);
        return withWater;
    }

    /** Debug description of the lattice node containing a block position. */
    public String describe(int bx, int bz) {
        long k = nodeAt(bx, bz);
        StringBuilder sb = new StringBuilder();
        sb.append("node ").append(ni(k)).append(',').append(nj(k)).append(" at ").append(x(k)).append(',').append(z(k))
          .append(" h=").append(String.format("%.2f", h(k))).append(" setting=").append(setting(k)).append(" ocean=").append(ocean(k));
        byte r = receiver(k);
        sb.append(" recv=").append(r);
        long t = terminal(k);
        if (t == OCEAN_ID) sb.append(" terminal=OCEAN");
        else {
            Group g = group(t);
            decided(g);
            sb.append(" terminal=").append(ni(t)).append(',').append(nj(t)).append(" group kind=").append(g.kind).append(" state=").append(g.state)
              .append(" level=").append(String.format("%.2f", g.flood.level)).append(" region=").append(g.flood.region.length)
              .append(" interior=").append(g.interior.length).append(" pre=").append(g.preLevel).append(" inGroup=").append(g.flood.contains(k));
        }
        long d = down(k);
        sb.append(" down=").append(d == OCEAN_ID ? "OCEAN" : d == NONE ? "NONE" : d == BASIN_FLAG ? "BASIN" : (ni(d) + "," + nj(d)));
        sb.append(String.format(" area=%.3f flow=%.3f slope=%.4f channel=%d", area(k), flow(k), slope(k), channel(k)));
        if (channel(k) == 2) sb.append(String.format(" water=%.2f recv=%.2f", water(k), receivingLevel(k)));
        sb.append(" chain:");
        long c = k;
        for (int i = 0; i < 24; i++) {
            long dn = down(c);
            if (dn == OCEAN_ID || dn == NONE || dn == BASIN_FLAG) { sb.append(" -> ").append(dn == OCEAN_ID ? "OCEAN" : dn == NONE ? "NONE" : "BASIN"); break; }
            c = dn;
            sb.append(String.format(" -> %d,%d(h%.1f c%d a%.2f%s)", ni(c), nj(c), h(c), channel(c), area(c), reach(c) == null ? " noreach" : ""));
        }
        return sb.toString();
    }

    /** Audit: flow cycles among the lattice nodes of a box (each reported once, with a description). */
    public List<String> cycles(int i0, int j0, int i1, int j1, int limit) {
        ArrayList<String> out = new ArrayList<>();
        HashSet<Long> reported = new HashSet<>();
        for (int j = j0; j <= j1 && out.size() < limit; j++) for (int i = i0; i <= i1 && out.size() < limit; i++) {
            LinkedHashMap<Long, Integer> walk = new LinkedHashMap<>();
            long c = node(i, j);
            for (int step = 0; step < 20_000; step++) {
                if (walk.containsKey(c)) {
                    if (reported.add(c)) {
                        StringBuilder sb = new StringBuilder("CYCLE");
                        boolean in = false;
                        for (long n : walk.keySet()) {
                            if (n == c) in = true;
                            if (!in) continue;
                            reported.add(n);
                            long t = terminal(n);
                            sb.append(String.format(" [%d,%d h%.2f r%d t%s", ni(n), nj(n), h(n), receiver(n), t == OCEAN_ID ? "OCEAN" : ni(t) + "," + nj(t)));
                            if (t != OCEAN_ID) { Group g = group(t); sb.append(String.format(" g%d/%d rim%d,%d lvl%.2f pits%d reg%d", g.kind, g.state, ni(g.flood.rim), nj(g.flood.rim), g.flood.level, g.flood.pits.length, g.flood.region.length)); }
                            sb.append("]");
                        }
                        out.add(sb.toString());
                    }
                    break;
                }
                walk.put(c, step);
                long d = down(c);
                if (d == OCEAN_ID || d == NONE || d == BASIN_FLAG) break;
                c = d;
            }
        }
        return out;
    }

    /** Audit: consistency counters over the lattice nodes of a block box (junction levels, waterfall drops,
     * lakes without water, lake outlets away from the water, longest wet chain upstream). */
    public Map<String, Number> integrity(int x0, int z0, int x1, int z1) {
        TreeMap<String, Number> out = new TreeMap<>();
        int junctions = 0, step1 = 0, step3 = 0, maxStep = 0, falls = 0, flatFalls = 0, chain = 0, nan = 0, knickOver = 0;
        int bigFalls = 0, bigHigh = 0, bigPlanned = 0;
        LinkedHashSet<Group> basins = new LinkedHashSet<>();
        for (int j = Math.floorDiv(z0, SPACING); j <= Math.floorDiv(z1, SPACING); j++)
            for (int i = Math.floorDiv(x0, SPACING); i <= Math.floorDiv(x1, SPACING); i++) {
                long n = node(i, j);
                if (!ocean(n)) { long t = terminal(n); if (t != OCEAN_ID) { Group g = group(t); if (g.kind == Group.BASIN) basins.add(g); } }
                if (channel(n) != 2) continue;
                HydroReach r = reach(n);
                if (r == null || !r.wet) continue;
                HydroReach.Profile p = r.profile(this);
                for (int b = 0; b < p.water.length; b++) if (Double.isNaN(p.bed[b])) nan++;
                if (r.end == HydroReach.INTO_CHANNEL && channel(r.to) == 2) {
                    HydroReach dn = reach(r.to);
                    if (dn != null && dn.wet) {
                        int d = p.water[p.water.length - 1] - dn.profile(this).water[0];
                        junctions++;
                        if (d != 0) step1++;
                        if (Math.abs(d) >= 3) step3++;
                        if (Math.abs(d) > maxStep) {
                            out.put("junction_max_x", x(r.to)); out.put("junction_max_z", z(r.to));
                            out.put("junction_max_node_water", water(r.to)); out.put("junction_max_start_ceiling", dn.startCeiling());
                            out.put("junction_max_receiving", receivingLevel(r.to)); out.put("junction_max_down_end", dn.end);
                            out.put("junction_max_up_last", p.water[p.water.length - 1]); out.put("junction_max_down_first", dn.profile(this).water[0]);
                        }
                        maxStep = Math.max(maxStep, Math.abs(d));
                    }
                }
                for (int fi = 0; fi < p.fallArcs.length; fi++) {
                    double arc = p.fallArcs[fi];
                    falls++;
                    int a = Math.max(0, Math.min(p.water.length - 1, (int) Math.ceil(arc) - 1)), b = Math.min(p.water.length - 1, (int) Math.ceil(arc) + 1);
                    if (p.water[a] - p.water[b] < HydroReach.MIN_FALL) flatFalls++;
                    // A knickpoint keeps its capped height (bank ceilings below the lip may add a block or two).
                    if (fi < p.knick.length && p.knick[fi]
                            && p.fallTop[fi] - p.poolLevel[fi] > HydroReach.KNICK_BASE + HydroReach.KNICK_WIDTH * Math.max(r.w0, r.w1) + 2) knickOver++;
                    if (fi < p.big.length && p.big[fi]) {
                        bigFalls++;
                        if (p.fallTop[fi] - p.poolLevel[fi] >= BIG_MIN) bigHigh++;
                    }
                }
                if (r.big > 0) bigPlanned++;
                int len = 0;
                for (long c = n; len < 100_000; len++) { long md = mainDonor(c); if (md == NONE || channel(md) != 2) break; c = md; }
                chain = Math.max(chain, len);
            }
        int lakes = 0, ghosts = 0, ghostOutlets = 0, detached = 0, outlets = 0, budget = 0, backwater = 0;
        for (Group g : basins) {
            decided(g);
            if (g.flood.beyond == NONE) budget++;
            if (g.state != Group.LAKE && g.state != Group.POND) continue;
            int w = water(g);
            if (w == NO_WATER) {
                ghosts++;
                if (g.state == Group.LAKE && channel(g.flood.rim) == 2) ghostOutlets++;
                continue;
            }
            lakes++;
            if (g.state == Group.LAKE && channel(g.flood.rim) == 2) {
                HydroOutlet o = outlet(g);
                if (o != null) {
                    if (outlets < 4) {
                        out.put("outlet" + outlets + "_x", (int) ((o.ax + o.bx) / 2)); out.put("outlet" + outlets + "_z", (int) ((o.az + o.bz) / 2));
                        out.put("outlet" + outlets + "_length", (int) o.length);
                    }
                    outlets++;
                }
                HydroReach outReach = reach(g.flood.rim);
                // The real start of the outlet river (bends move it off the node), where the outlet channel joins it.
                double[] p = outReach != null ? new double[]{outReach.px[0], outReach.pz[0]} : pathPoint(g.flood.rim);
                boolean held = outReach != null && outReach.wet && outReach.core(this).water[0] > g.mask.level();
                if (o == null && held) backwater++;
                else if (o == null && nearestMask(g.mask, p[0], p[1], 24) > 24) detached++;
            }
        }
        out.put("lake_outlet_channels", outlets); out.put("budget_basins", budget); out.put("lake_outlets_backwater", backwater);
        out.put("junctions", junctions); out.put("junction_steps", step1); out.put("junction_steps_3plus", step3); out.put("junction_max_step", maxStep);
        out.put("falls", falls); out.put("falls_without_drop", flatFalls); out.put("longest_wet_chain", chain); out.put("nan_bed", nan);
        out.put("knick_falls_over_cap", knickOver);
        out.put("big_falls_planned", bigPlanned); out.put("big_falls", bigFalls); out.put("big_falls_8plus", bigHigh);
        out.put("lakes", lakes); out.put("lakes_without_water", ghosts); out.put("dry_lakes_feeding_rivers", ghostOutlets);
        out.put("lake_outlets_detached", detached);
        return out;
    }
    private static double nearestMask(HydroLakes.Mask mask, double x, double z, int radius) {
        double best = Double.POSITIVE_INFINITY;
        int cx = (int) Math.floor(x), cz = (int) Math.floor(z);
        for (int dz = -radius; dz <= radius; dz++) for (int dx = -radius; dx <= radius; dx++)
            if (mask.contains(cx + dx, cz + dz)) best = Math.min(best, Math.hypot(dx, dz));
        return best;
    }

    public int tilesCached() { return tiles.size(); }
    /** Ground of a column before the drainage carving (the terrain the model starts from; cheap, no model tiles). */
    public double groundAt(int x, int z) { return terrain.at(x, z); }
}
