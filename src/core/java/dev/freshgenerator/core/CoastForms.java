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
        if (st == 2) out = towers.apply(x, z, out, inputs);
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
    public double towerRise(int x, int z) {
        int ci = x >> 8, cj = z >> 8, ti = ci >> MASK_BITS, tj = cj >> MASK_BITS;
        if (ti >= TAG_MIN && ti <= TAG_MAX && tj >= TAG_MIN && tj <= TAG_MAX) {
            int tag = VALID | (ti & TAG_MASK) << TAG_BITS | (tj & TAG_MASK);
            int st = (readFlags(ci, cj, tag) >>> S_TOWER) & 3;
            if (st == 0) st = storeState(ci, cj, tag, S_TOWER, hasTower(ci, cj));
            if (st == 1) return 0;
        }
        return towers.rise(x, z, inputs);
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
}
