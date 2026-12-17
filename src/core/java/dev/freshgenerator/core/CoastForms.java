package dev.freshgenerator.core;

/** The forms of the coasts and the karst cut into or raised on the ground before the drainage model reads it (user
 * request 04.12): {@link Fjords} (lowered), then {@link TowerKarst}, {@link Skerries} and {@link CoralReefs} (raised). The
 * drainage model, the sea reach of the biomes, the island biomes and the search all read the same ground. Each form is a
 * pure function of the seed and of its inputs, decided on sites (cells) whose inputs are read once; a column away from
 * every site costs a few table lookups. */
public final class CoastForms {
    /** The fields the forms are placed by: those of the fjords, the regional moisture and the karst field. */
    public interface Inputs extends Fjords.Inputs {
        double moisture(int x, int z);
        /** Landforms.karst (karst above Landforms.KARST), or -1 where there is no landform model. */
        double karst(int x, int z);
    }
    /** Kinds of land a form makes over the sea (islands), for the biomes: none, a skerry, a karst tower, a motu of an atoll. */
    public static final int NONE = 0, SKERRY = 1, TOWER = 2, MOTU = 3, STACK = 4;

    public final Fjords fjords;
    public final TowerKarst towers;
    public final Skerries skerries;
    public final CoralReefs reefs;
    /** Wave-cut benches and sea stacks of cliffed coasts (user request 08.12). */
    public final SeaCliffs cliffs;
    private final Inputs inputs;
    /** Lock-free 64x64 direct-mapped presence bitmask per 256x256-block cell (16x16 km conflict-free, 32 KB in L1):
     * six independent 2-bit states (0 unknown, 1 absent, 2 present) in the low 12 bits, tag in high 32 bits. Each form
     * is evaluated lazily only when a column reaches it (so sea forms are never built on highland cells). */
    private static final int MASK_BITS = 6, MASK_AND = (1 << MASK_BITS) - 1, TAG_BITS = 15, TAG_MASK = (1 << TAG_BITS) - 1;
    private static final int TAG_MIN = -(1 << (TAG_BITS - 1)), TAG_MAX = (1 << (TAG_BITS - 1)) - 1, VALID = 1 << 30;
    private static final int S_FJORD = 0, S_TOWER = 2, S_CLIFF = 4, S_SKERRY = 6, S_REEF = 8, S_ATOLL = 10;
    private static final int LAND_ABSENT = (1 << S_FJORD) | (1 << S_TOWER) | (1 << S_CLIFF);
    private static final int ALL_ABSENT = LAND_ABSENT | (1 << S_SKERRY) | (1 << S_REEF) | (1 << S_ATOLL);
    private static final int ISLAND_MASK = (3 << S_TOWER) | (3 << S_SKERRY) | (3 << S_ATOLL) | (3 << S_CLIFF);
    private static final int ISLAND_ABSENT = (1 << S_TOWER) | (1 << S_SKERRY) | (1 << S_ATOLL) | (1 << S_CLIFF);
    private static final java.lang.invoke.VarHandle MASK_SLOT = java.lang.invoke.MethodHandles.arrayElementVarHandle(long[].class);
    private final long[] cellMask = new long[1 << (2 * MASK_BITS)];

    public CoastForms(long seed, Inputs inputs) {
        this.fjords = new Fjords(seed);
        this.towers = new TowerKarst(seed);
        this.skerries = new Skerries(seed);
        this.reefs = new CoralReefs(seed);
        this.cliffs = new SeaCliffs(seed);
        this.inputs = inputs;
    }
    public Inputs inputs() { return inputs; }

    private int readFlags(int ci, int cj, int tag) {
        int slot = (ci & MASK_AND) | (cj & MASK_AND) << MASK_BITS;
        long e = (long) MASK_SLOT.getOpaque(cellMask, slot);
        return (int) (e >>> 32) == tag ? (int) e : 0;
    }
    private int storeState(int ci, int cj, int tag, int shift, boolean present) {
        int state = present ? 2 : 1;
        int slot = (ci & MASK_AND) | (cj & MASK_AND) << MASK_BITS;
        long bits = (long) state << shift;
        long clear = ~(3L << shift);
        while (true) {
            long cur = (long) MASK_SLOT.getVolatile(cellMask, slot);
            long next = (int) (cur >>> 32) == tag ? (cur & clear) | bits : ((long) tag << 32) | bits;
            if (MASK_SLOT.compareAndSet(cellMask, slot, cur, next)) return state;
        }
    }
    private boolean hasFjord(int ci, int cj) {
        int x0 = ci << 8, z0 = cj << 8, x1 = x0 + 255, z1 = z0 + 255;
        int a0 = Math.floorDiv(x0, Fjords.CELL) - 1, a1 = Math.floorDiv(x1, Fjords.CELL) + 1;
        int b0 = Math.floorDiv(z0, Fjords.CELL) - 1, b1 = Math.floorDiv(z1, Fjords.CELL) + 1;
        for (int a = a0; a <= a1; a++) for (int b = b0; b <= b1; b++) {
            Fjords.Fjord f = fjords.fjord(a, b, inputs);
            if (f != null && f.maxX() >= x0 && f.minX() <= x1 && f.maxZ() >= z0 && f.minZ() <= z1) return true;
        }
        return false;
    }
    private boolean hasTower(int ci, int cj) {
        int x0 = ci << 8, z0 = cj << 8;
        int cx = Math.floorDiv(x0, TowerKarst.CELL), cz = Math.floorDiv(z0, TowerKarst.CELL);
        int a0 = (ci & 1) == 0 ? cx - 1 : cx, a1 = (ci & 1) == 0 ? cx : cx + 1;
        int b0 = (cj & 1) == 0 ? cz - 1 : cz, b1 = (cj & 1) == 0 ? cz : cz + 1;
        double ax = x0 + 0.5, bx = x0 + 255.5, az = z0 + 0.5, bz = z0 + 255.5;
        for (int a = a0; a <= a1; a++) for (int b = b0; b <= b1; b++) {
            TowerKarst.Province p = towers.province(a, b, inputs);
            if (p != null && p.maxX >= ax && p.minX <= bx && p.maxZ >= az && p.minZ <= bz) return true;
        }
        return false;
    }
    private boolean hasCliff(int ci, int cj) {
        int x0 = ci << 8, z0 = cj << 8, x1 = x0 + 255, z1 = z0 + 255;
        int a0 = Math.floorDiv(x0, SeaCliffs.CELL) - 1, a1 = Math.floorDiv(x1, SeaCliffs.CELL) + 1;
        int b0 = Math.floorDiv(z0, SeaCliffs.CELL) - 1, b1 = Math.floorDiv(z1, SeaCliffs.CELL) + 1;
        double ax = x0 + 0.5, bx = x0 + 255.5, az = z0 + 0.5, bz = z0 + 255.5;
        for (int a = a0; a <= a1; a++) for (int b = b0; b <= b1; b++) {
            SeaCliffs.Site st = cliffs.site(a, b, inputs);
            if (st != null && st.maxX() >= ax && st.minX() <= bx && st.maxZ() >= az && st.minZ() <= bz) return true;
        }
        return false;
    }
    private boolean hasSkerry(int ci, int cj) {
        int x0 = ci << 8, z0 = cj << 8, x1 = x0 + 255, z1 = z0 + 255;
        int a0 = Math.floorDiv(x0, Skerries.CELL) - 1, a1 = Math.floorDiv(x1, Skerries.CELL) + 1;
        int b0 = Math.floorDiv(z0, Skerries.CELL) - 1, b1 = Math.floorDiv(z1, Skerries.CELL) + 1;
        double ax = x0 + 0.5, bx = x0 + 255.5, az = z0 + 0.5, bz = z0 + 255.5;
        for (int a = a0; a <= a1; a++) for (int b = b0; b <= b1; b++) {
            Skerries.Site s = skerries.site(a, b, inputs);
            if (s != null && s.maxX >= ax && s.minX <= bx && s.maxZ >= az && s.minZ <= bz) return true;
        }
        return false;
    }
    private boolean hasReef(int ci, int cj) {
        int x0 = ci << 8, z0 = cj << 8, x1 = x0 + 255, z1 = z0 + 255;
        int a0 = Math.floorDiv(x0, CoralReefs.REEF_CELL) - 1, a1 = Math.floorDiv(x1, CoralReefs.REEF_CELL) + 1;
        int b0 = Math.floorDiv(z0, CoralReefs.REEF_CELL) - 1, b1 = Math.floorDiv(z1, CoralReefs.REEF_CELL) + 1;
        double ax = x0 + 0.5, bx = x0 + 255.5, az = z0 + 0.5, bz = z0 + 255.5;
        for (int a = a0; a <= a1; a++) for (int b = b0; b <= b1; b++) {
            CoralReefs.Reef r = reefs.reef(a, b, inputs);
            if (r != null && r.maxX() >= ax && r.minX() <= bx && r.maxZ() >= az && r.minZ() <= bz) return true;
        }
        return false;
    }
    private boolean hasAtoll(int ci, int cj) {
        int x0 = ci << 8, z0 = cj << 8;
        CoralReefs.Atoll a = reefs.atoll(Math.floorDiv(x0, CoralReefs.ATOLL_CELL), Math.floorDiv(z0, CoralReefs.ATOLL_CELL), inputs);
        if (a == null) return false;
        double r = a.reach();
        return a.x() + r > x0 + 0.5 && a.x() - r < x0 + 255.5 && a.z() + r > z0 + 0.5 && a.z() - r < z0 + 255.5;
    }

    /** The ground h (the landforms) with the forms applied. */
    public double apply(int x, int z, double h) {
        int ci = x >> 8, cj = z >> 8, ti = ci >> MASK_BITS, tj = cj >> MASK_BITS;
        if (ti < TAG_MIN || ti > TAG_MAX || tj < TAG_MIN || tj > TAG_MAX) {
            double out = fjords.apply(x, z, h, inputs);
            out = towers.apply(x, z, out, inputs);
            out = skerries.apply(x, z, out, inputs);
            out = reefs.apply(x, z, out, inputs);
            return cliffs.apply(x, z, out, inputs);
        }
        int tag = VALID | (ti & TAG_MASK) << TAG_BITS | (tj & TAG_MASK);
        int flags = readFlags(ci, cj, tag);
        if (flags == ALL_ABSENT || ((flags & 0x3F) == LAND_ABSENT && h >= Skerries.SEA + 9)) return h;
        double out = h;
        int st = (flags >>> S_FJORD) & 3;
        if (st == 0) st = storeState(ci, cj, tag, S_FJORD, hasFjord(ci, cj));
        if (st == 2) out = fjords.apply(x, z, out, inputs);
        st = (flags >>> S_TOWER) & 3;
        if (st == 0) st = storeState(ci, cj, tag, S_TOWER, hasTower(ci, cj));
        if (st == 2) {
            double before = out;
            out = towers.apply(x, z, out, inputs);
            if (out > before && ((x | z) & 3) == 0) storeUplift(x, z, out - before);
        }
        if (out < Skerries.SEA + 9) {
            st = (flags >>> S_SKERRY) & 3;
            if (st == 0) st = storeState(ci, cj, tag, S_SKERRY, hasSkerry(ci, cj));
            if (st == 2) out = skerries.apply(x, z, out, inputs);
        }
        if (out < CoralReefs.SEA) {
            int rs = (flags >>> S_REEF) & 3, as = (flags >>> S_ATOLL) & 3;
            if (rs == 0) rs = storeState(ci, cj, tag, S_REEF, hasReef(ci, cj));
            if (as == 0) as = storeState(ci, cj, tag, S_ATOLL, hasAtoll(ci, cj));
            if (rs == 2 || as == 2) out = reefs.apply(x, z, out, inputs);
        }
        st = (flags >>> S_CLIFF) & 3;
        if (st == 0) st = storeState(ci, cj, tag, S_CLIFF, hasCliff(ci, cj));
        if (st == 2) out = cliffs.apply(x, z, out, inputs);
        return out;
    }
    /** Lowest and highest change of the ground by the forms (the density range). */
    public static final double MAX_CUT = Fjords.SEA - Fjords.DEPTH_MIN - Fjords.DEPTH_SPREAD - 1, MAX_RISE = TowerKarst.MAX_RISE;

    /** How far karst towers raise the ground at (x, z) over their foot (0 away from every tower). */
    private boolean towerPossible(int x, int z) {
        int ci = x >> 8, cj = z >> 8, ti = ci >> MASK_BITS, tj = cj >> MASK_BITS;
        if (ti >= TAG_MIN && ti <= TAG_MAX && tj >= TAG_MIN && tj <= TAG_MAX) {
            int tag = VALID | (ti & TAG_MASK) << TAG_BITS | (tj & TAG_MASK);
            int st = (readFlags(ci, cj, tag) >>> S_TOWER) & 3;
            if (st == 0) st = storeState(ci, cj, tag, S_TOWER, hasTower(ci, cj));
            return st == 2;
        }
        return true;
    }

    public double towerRise(int x, int z) {
        return towerPossible(x, z) ? towers.rise(x, z, inputs) : 0;
    }

    // Lazy cache of positive 4-block corner uplifts populated for free during apply(). Outside karst provinces
    // (and on flat ground between towers) this allocates nothing; on tower corners it skips hf.sample() entirely.
    private static final int UPLIFT_BITS = 6, UPLIFT_MASK = (1 << UPLIFT_BITS) - 1;
    private record UpliftCorner(int x, int z, double uplift) { }
    private volatile java.util.concurrent.atomic.AtomicReferenceArray<UpliftCorner> upliftCache;

    private java.util.concurrent.atomic.AtomicReferenceArray<UpliftCorner> ensureUpliftCache() {
        var c = upliftCache;
        if (c == null) {
            synchronized (this) {
                c = upliftCache;
                if (c == null) upliftCache = c = new java.util.concurrent.atomic.AtomicReferenceArray<>(1 << (2 * UPLIFT_BITS));
            }
        }
        return c;
    }

    private void storeUplift(int x, int z, double value) {
        int slot = ((x >> 2) & UPLIFT_MASK) | (((z >> 2) & UPLIFT_MASK) << UPLIFT_BITS);
        ensureUpliftCache().setRelease(slot, new UpliftCorner(x, z, value));
    }

    private double upliftAtCorner(int x, int z) {
        var c = upliftCache;
        if (c != null) {
            int slot = ((x >> 2) & UPLIFT_MASK) | (((z >> 2) & UPLIFT_MASK) << UPLIFT_BITS);
            UpliftCorner hit = c.getAcquire(slot);
            if (hit != null && hit.x == x && hit.z == z) return hit.uplift;
        }
        double u = towers.uplift(x, z, inputs, fjords);
        if (u > 0) storeUplift(x, z, u);
        return u;
    }

    /** BaseTerrain averages four grid nodes at the quart centre. Check adjacent mask cells only at a seam. */
    public double towerUpliftQuart(int x0, int z0) {
        boolean east = ((x0 ^ (x0 + 4)) & ~255) != 0, south = ((z0 ^ (z0 + 4)) & ~255) != 0;
        if (!towerPossible(x0, z0) && !(east && towerPossible(x0 + 4, z0))
                && !(south && towerPossible(x0, z0 + 4)) && !(east && south && towerPossible(x0 + 4, z0 + 4))) return 0;
        return 0.25 * (upliftAtCorner(x0, z0) + upliftAtCorner(x0 + 4, z0)
                + upliftAtCorner(x0, z0 + 4) + upliftAtCorner(x0 + 4, z0 + 4));
    }

    /** The kind of island land a form makes at (x, z) (NONE where it makes none). */
    public int island(int x, int z) {
        int ci = x >> 8, cj = z >> 8, ti = ci >> MASK_BITS, tj = cj >> MASK_BITS;
        if (ti < TAG_MIN || ti > TAG_MAX || tj < TAG_MIN || tj > TAG_MAX) {
            if (towers.tower(x, z, inputs) != null) return TOWER;
            if (skerries.islet(x, z, inputs, 1.15) != null) return SKERRY;
            if (reefs.atollZone(x, z, inputs) == 1) return MOTU;
            if (cliffs.stackAt(x, z, inputs) != null) return STACK;
            return NONE;
        }
        int tag = VALID | (ti & TAG_MASK) << TAG_BITS | (tj & TAG_MASK);
        int flags = readFlags(ci, cj, tag);
        if ((flags & ISLAND_MASK) == ISLAND_ABSENT) return NONE;
        int st = (flags >>> S_TOWER) & 3;
        if (st == 0) st = storeState(ci, cj, tag, S_TOWER, hasTower(ci, cj));
        if (st == 2 && towers.tower(x, z, inputs) != null) return TOWER;
        st = (flags >>> S_SKERRY) & 3;
        if (st == 0) st = storeState(ci, cj, tag, S_SKERRY, hasSkerry(ci, cj));
        if (st == 2 && skerries.islet(x, z, inputs, 1.15) != null) return SKERRY;
        st = (flags >>> S_ATOLL) & 3;
        if (st == 0) st = storeState(ci, cj, tag, S_ATOLL, hasAtoll(ci, cj));
        if (st == 2 && reefs.atollZone(x, z, inputs) == 1) return MOTU;
        st = (flags >>> S_CLIFF) & 3;
        if (st == 0) st = storeState(ci, cj, tag, S_CLIFF, hasCliff(ci, cj));
        if (st == 2 && cliffs.stackAt(x, z, inputs) != null) return STACK;
        return NONE;
    }

    /** Whether (x, z) lies on an atoll's emerged motu (zone 1) or shallow coral reef ring (zone 2, Y60..62.4). */
    public boolean atollRing(int x, int z) {
        int ci = x >> 8, cj = z >> 8, ti = ci >> MASK_BITS, tj = cj >> MASK_BITS;
        if (ti < TAG_MIN || ti > TAG_MAX || tj < TAG_MIN || tj > TAG_MAX) {
            int z0 = reefs.atollZone(x, z, inputs);
            return z0 == 1 || z0 == 2;
        }
        int tag = VALID | (ti & TAG_MASK) << TAG_BITS | (tj & TAG_MASK);
        int flags = readFlags(ci, cj, tag);
        int st = (flags >>> S_ATOLL) & 3;
        if (st == 0) st = storeState(ci, cj, tag, S_ATOLL, hasAtoll(ci, cj));
        if (st != 2) return false;
        int z0 = reefs.atollZone(x, z, inputs);
        return z0 == 1 || z0 == 2;
    }

    /** Lock-free coarse open-sea test over the pre-coastform ground (32-block grid matching {@code SeaReach}, with a +6%
     * cell margin so marine forms that raise islets or reefs never drop a bay below SeaReach's 1024-cell cutoff).
     * Rejects marine coast forms (fjords, skerries, reefs, atolls, sea cliffs) on enclosed inland sea-level pockets whose
     * biomes CoastBiomes turns into land (audit of a36794bd, seed 8392047162519). Deterministic (component property) and
     * bounded (128 KB direct-mapped VarHandle cache). */
    public static final class OpenSea {
        public static final int CELL = 32, OCEAN_CELLS = 1088;
        private static final double WATER = 62.5;
        private static final int BITS = 7, MASK = (1 << BITS) - 1;
        private static final long VALID = 1L << 40, OPEN = 1L << 41;
        private static final java.lang.invoke.VarHandle SLOT =
                java.lang.invoke.MethodHandles.arrayElementVarHandle(long[].class);

        @FunctionalInterface public interface Ground { double at(int x, int z); }
        private final Ground ground;
        private final long[] memo = new long[1 << (2 * BITS)];

        public OpenSea(Ground ground) { this.ground = ground; }

        private boolean water(int ci, int cj) { return ground.at(ci * CELL + CELL / 2, cj * CELL + CELL / 2) < WATER; }
        private static long pack(int i, int j) { return ((long) i << 32) | (j & 0xffffffffL); }
        private static long tag(int i, int j) { return ((long) ((i >> BITS) & 0xFFFFF) << 20) | ((j >> BITS) & 0xFFFFF); }
        private long lookup(int i, int j) {
            int slot = (i & MASK) | ((j & MASK) << BITS);
            long e = (long) SLOT.getOpaque(memo, slot);
            return (e & VALID) != 0 && (e & 0xFFFFFFFFFFL) == tag(i, j) ? e : 0;
        }
        private void store(int i, int j, boolean open) {
            int slot = (i & MASK) | ((j & MASK) << BITS);
            SLOT.setOpaque(memo, slot, VALID | (open ? OPEN : 0) | tag(i, j));
        }

        public boolean open(int x, int z) {
            int ci = Math.floorDiv(x, CELL), cj = Math.floorDiv(z, CELL);
            if (water(ci, cj)) return region(ci, cj);
            for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                if ((di == 0 && dj == 0) || !water(ci + di, cj + dj)) continue;
                if (region(ci + di, cj + dj)) return true;
            }
            return false;
        }

        private boolean region(int ci, int cj) {
            long known = lookup(ci, cj);
            if (known != 0) return (known & OPEN) != 0;
            final int cap = 4096, mask = cap - 1;
            long[] set = new long[cap];
            boolean[] used = new boolean[cap];
            long[] queue = new long[OCEAN_CELLS + 4];
            int head = 0, tail = 0;
            long start = pack(ci, cj);
            addSet(set, used, mask, start);
            queue[tail++] = start;
            boolean open = false;
            while (head < tail) {
                long k = queue[head++];
                int i = (int) (k >> 32), j = (int) k;
                long m = k == start ? 0 : lookup(i, j);
                if (m != 0) { open = (m & OPEN) != 0; break; }
                if (tail >= OCEAN_CELLS) { open = true; break; }
                for (int d = 0; d < 4; d++) {
                    int ni = i + (d == 0 ? 1 : d == 1 ? -1 : 0);
                    int nj = j + (d == 2 ? 1 : d == 3 ? -1 : 0);
                    long n = pack(ni, nj);
                    if (containsSet(set, used, mask, n) || !water(ni, nj)) continue;
                    addSet(set, used, mask, n);
                    queue[tail++] = n;
                    if (tail >= OCEAN_CELLS) { open = true; break; }
                }
                if (open) break;
            }
            for (int q = 0; q < tail; q++) {
                long k = queue[q];
                store((int) (k >> 32), (int) k, open);
            }
            return open;
        }

        private static int hash(long k, int mask) {
            long h = k ^ (k >>> 33);
            h *= 0xff51afd7ed558ccdL;
            h ^= h >>> 33;
            return (int) h & mask;
        }
        private static boolean containsSet(long[] set, boolean[] used, int mask, long k) {
            for (int p = hash(k, mask); used[p]; p = (p + 1) & mask) if (set[p] == k) return true;
            return false;
        }
        private static void addSet(long[] set, boolean[] used, int mask, long k) {
            int p = hash(k, mask);
            while (used[p]) p = (p + 1) & mask;
            used[p] = true;
            set[p] = k;
        }
    }
}
