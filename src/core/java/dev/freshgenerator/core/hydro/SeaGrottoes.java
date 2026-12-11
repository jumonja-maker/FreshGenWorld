package dev.freshgenerator.core.hydro;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReferenceArray;

/** Sea caves (user request 30.11, docs/underworld-ocean-1.0.md section 8): where a rock coast meets the sea in a cliff,
 * the waves cut a grotto at the sea level - an arched mouth in the foot of the cliff, a passage a few blocks wide
 * running 10-26 blocks into the rock, its floor under water at the mouth and rising to a little pebble beach at the
 * back, its roof lowering inward (Fingal's Cave, the Blue Grotto of Capri, the sea caves of the Algarve). The noise fill
 * cuts it (HydroAquifer): water up to the sea surface, air above, gravel on its floor. Only at the foot of a real cliff
 * (the ground climbs from the sea to CLIFF_TOP within CLIFF_RUN blocks), with at least ROOF blocks of rock over the
 * passage (else it ends there), never by river or lake water. A pure function of the seed and the ground. */
public final class SeaGrottoes {
    static final int CELL = 96;
    static final double CHANCE = 0.4;
    /** The cliff: the ground at least CLIFF_TOP within CLIFF_RUN blocks inland of the last sea column. */
    static final double CLIFF_TOP = 73, CLIFF_RUN = 9, ROOF = 4, MIN_LENGTH = 8, OPEN_MAX = 7;
    private static final double SEA = HydroModel.SEA_LEVEL;
    private static final double[] DIR_COS = new double[16], DIR_SIN = new double[16];
    static {
        for (int d = 0; d < 16; d++) {
            double ang = d * Math.PI / 8;
            DIR_COS[d] = Math.cos(ang);
            DIR_SIN[d] = Math.sin(ang);
        }
    }
    private static final int CELL_BITS = 6, CELL_MASK = (1 << CELL_BITS) - 1;
    private record CellEntry(int i, int j, Object value) { }
    private final BaseTerrain terrain;
    private final HydroField field;
    private final long seed;
    private final AtomicReferenceArray<CellEntry> cells = new AtomicReferenceArray<>(1 << (2 * CELL_BITS));
    private final AtomicReferenceArray<CellEntry> mouths = new AtomicReferenceArray<>(1 << (2 * CELL_BITS));
    private final java.util.concurrent.ConcurrentHashMap<Long, Object> cellMap = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentHashMap<Long, Object> mouthMap = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Object NONE = new Object();

    public SeaGrottoes(HydroField field, long seed) {
        this.field = field; this.terrain = field.model().terrain(); this.seed = seed ^ 0x6E07_70E5L;
    }

    /** One grotto: its axis from the mouth (in the sea) inward, and the section along it. */
    public static final class Grotto {
        /** length: the planned passage its section is shaped on (bend, roof, width); end: where it really ends (the roof
         * thinned there) - the section is never rescaled to the shorter passage, so the roof checked on it is the roof cut. */
        public final double mx, mz, dx, dz, length, width, height, bend, end;
        /** First arc with two blocks of rock over the passage (the lip of the arch). */
        public final double open;
        final double minX, minZ, maxX, maxZ;
        Grotto(double mx, double mz, double dx, double dz, double length, double width, double height, double bend, double open, double end) {
            this.mx = mx; this.mz = mz; this.dx = dx; this.dz = dz; this.length = length; this.width = width; this.height = height; this.bend = bend;
            this.open = open; this.end = end;
            double ex = mx + dx * end, ez = mz + dz * end, r = width + Math.abs(bend) + 6;
            minX = Math.min(mx - dx * 4, ex) - r; maxX = Math.max(mx - dx * 4, ex) + r;
            minZ = Math.min(mz - dz * 4, ez) - r; maxZ = Math.max(mz - dz * 4, ez) + r;
        }
        /** Axis point offset across at arc s (the passage bends gently). */
        double lateral(double s) { return bend * Math.sin(Math.PI * Math.max(0, s) / Math.max(1, length)); }
        /** The floor rises to the little beach at the real end. */
        public double floor(double s) { return SEA - 5 + 5.5 * smooth(0.45 * end, end, s); }
        public double ceiling(double s) { return SEA + height * (1 - 0.55 * smooth(0, length, s)); }
        public double half(double s) { return width * (1 - 0.45 * smooth(0.3 * length, length, s)); }
        /** {arc, across} of a point in the grotto's frame. */
        double[] frame(double x, double z) {
            double px = x - mx, pz = z - mz, s = px * dx + pz * dz, q = -px * dz + pz * dx;
            return new double[]{s, q - lateral(s)};
        }
        public boolean inBox(int x, int z) { return x >= minX && x <= maxX && z >= minZ && z <= maxZ; }
        /** 0 rock, 1 water, 2 air, 3 the gravel of the floor; ground: the carved ground of the column. Where less than two
         * blocks of rock would stay over the arch (the foot of the cliff) the passage is open to the sky in that column -
         * a notch that follows the face of the cliff, never a thin slab over the water. */
        public int at(int x, int y, int z, double ground) {
            double[] c = column(x, z, ground);
            return c == null ? 0 : at(c, y);
        }
        /** The section of the passage over column (x, z), computed once per column (the noise fill asks every height):
         * {floor, arch top (400: open to the sky), across (-1..1), gravel lane (1: the floor's gravel reaches here)}, or
         * null outside the passage. */
        public double[] column(int x, int z, double ground) {
            double[] f = frame(x + 0.5, z + 0.5);
            double s = f[0], q = f[1];
            if (s < -4 || s > end) return null;
            double hw = half(s);
            if (Math.abs(q) >= hw) return null;
            double arch = ceiling(s);
            return new double[]{floor(s), ground < arch + 2 ? 400 : arch, q / hw, Math.abs(q) < hw - 0.5 ? 1 : 0};
        }
        /** The block at height y of a column section (column): 0 rock, 1 water, 2 air, 3 the gravel of the floor. */
        public static int at(double[] c, int y) {
            double fl = c[0], ce = c[1], u = c[2], mid = (fl + ce) / 2, hh = (ce - fl) / 2, v = (y + 0.5 - mid) / hh;
            // An arched section with a flat floor: the lower half is cut square to the floor.
            if (y + 0.5 < fl) return y + 0.5 >= fl - 1 && c[3] > 0 ? 3 : 0;
            if (v > 0 && u * u + v * v >= 1) return 0;
            if (v <= 0 && Math.abs(u) >= 1) return 0;
            return y <= SEA - 1 ? 1 : 2;
        }
    }

    /** The grottoes reaching into a chunk, memoized by chunk (a direct-mapped table): every noise fill and every height
     * query of a column of the chunk asks. A pure memo. */
    public List<Grotto> nearChunk(int cx0, int cz0) {
        int slot = ((cx0 >> 4) & 31) | ((cz0 >> 4) & 31) << 5;
        ChunkGrottoes e = chunkTable.getAcquire(slot);
        if (e != null && e.cx == cx0 && e.cz == cz0) return e.list;
        List<Grotto> list = List.copyOf(in(cx0, cz0, cx0 + 15, cz0 + 15));
        chunkTable.setRelease(slot, new ChunkGrottoes(cx0, cz0, list));
        return list;
    }
    private record ChunkGrottoes(int cx, int cz, List<Grotto> list) { }
    private final java.util.concurrent.atomic.AtomicReferenceArray<ChunkGrottoes> chunkTable = new java.util.concurrent.atomic.AtomicReferenceArray<>(1 << 10);
    /** Grottoes whose box meets the block box. */
    public List<Grotto> in(int x0, int z0, int x1, int z1) {
        List<Grotto> out = new ArrayList<>();
        // A mouth lies up to 56 blocks from its cell's candidate point and the passage runs 26 blocks on.
        for (int j = Math.floorDiv(z0 - 100, CELL); j <= Math.floorDiv(z1 + 100, CELL); j++)
            for (int i = Math.floorDiv(x0 - 100, CELL); i <= Math.floorDiv(x1 + 100, CELL); i++) {
                Grotto g = grotto(i, j);
                if (g != null && g.maxX >= x0 && g.minX <= x1 && g.maxZ >= z0 && g.minZ <= z1) out.add(g);
            }
        return out;
    }

    Grotto grotto(int i, int j) {
        int slot = (i & CELL_MASK) | (j & CELL_MASK) << CELL_BITS;
        CellEntry e = cells.getAcquire(slot);
        if (e != null && e.i == i && e.j == j) return e.value == NONE ? null : (Grotto) e.value;
        long key = mix(i, j, 0);
        Object o = cellMap.get(key);
        if (o == null) {
            if (cellMap.size() > 16384) cellMap.clear();
            Grotto g = build(i, j);
            Object next = g == null ? NONE : g;
            Object prior = cellMap.putIfAbsent(key, next);
            o = prior != null ? prior : next;
        }
        cells.setRelease(slot, new CellEntry(i, j, o));
        return o == NONE ? null : (Grotto) o;
    }

    /** The mouth a cell's candidate finds {x, z, direction x, z, priority} before the spacing rule, or null. */
    double[] mouth(int i, int j) {
        int slot = (i & CELL_MASK) | (j & CELL_MASK) << CELL_BITS;
        CellEntry e = mouths.getAcquire(slot);
        if (e != null && e.i == i && e.j == j) return e.value == NONE ? null : (double[]) e.value;
        long key = mix(i, j, 1);
        Object o = mouthMap.get(key);
        if (o == null) {
            if (mouthMap.size() > 16384) mouthMap.clear();
            double[] m = findMouth(i, j);
            Object next = m == null ? NONE : m;
            Object prior = mouthMap.putIfAbsent(key, next);
            o = prior != null ? prior : next;
        }
        mouths.setRelease(slot, new CellEntry(i, j, o));
        return o == NONE ? null : (double[]) o;
    }

    private double[] findMouth(int i, int j) {
        long h = HydroModel.hash(seed, i, j);
        if (unit(h, 1) >= CHANCE) return null;
        int cx = (int) Math.floor((i + 0.2 + 0.6 * unit(h, 2)) * CELL), cz = (int) Math.floor((j + 0.2 + 0.6 * unit(h, 3)) * CELL);
        // The steepest piece of coast near the point: a sea column (ground below Y60) with the ground climbing to the cliff
        // top within CLIFF_RUN blocks inland, along one of 16 directions.
        // 1-slot 4x4 cell corner cache keeps exact BaseTerrain.at(double,double) math while cutting corner lookups ~3-4x along each ray.
        int lx0 = Integer.MIN_VALUE, lz0 = Integer.MIN_VALUE;
        double c00 = 0, c10 = 0, c01 = 0, c11 = 0;
        double best = Double.NEGATIVE_INFINITY, bmx = 0, bmz = 0, bdx = 0, bdz = 0;
        for (int b = -4; b <= 4; b++) for (int a = -4; a <= 4; a++) {
            int sx = cx + a * 10, sz = cz + b * 10;
            if (terrain.at(sx, sz) >= SEA - 3) continue;
            for (int d = 0; d < 16; d++) {
                double ux = DIR_COS[d], uz = DIR_SIN[d];
                // Walk inland to the last column below the sea surface (the mouth), then measure the cliff.
                double mx = sx, mz = sz; int k = 0;
                while (k < 16) {
                    double nx = mx + ux, nz = mz + uz;
                    int x0 = (int) Math.floor(nx * 0.25) << 2, z0 = (int) Math.floor(nz * 0.25) << 2;
                    if (x0 != lx0 || z0 != lz0) {
                        lx0 = x0; lz0 = z0;
                        c00 = terrain.corner(x0, z0); c10 = terrain.corner(x0 + 4, z0);
                        c01 = terrain.corner(x0, z0 + 4); c11 = terrain.corner(x0 + 4, z0 + 4);
                    }
                    double tx = (nx - x0) * 0.25, tz = (nz - z0) * 0.25;
                    double ht = (c00 + (c10 - c00) * tx) * (1 - tz) + (c01 + (c11 - c01) * tx) * tz;
                    if (ht >= SEA - 1) break;
                    mx = nx; mz = nz; k++;
                }
                if (k >= 16) continue;
                double top = terrain.at(mx + ux * CLIFF_RUN, mz + uz * CLIFF_RUN);
                if (top < CLIFF_TOP) continue;
                double score = top - 0.3 * k + 0.5 * unit(h, 10 + d);
                if (score > best) { best = score; bmx = mx; bmz = mz; bdx = ux; bdz = uz; }
            }
        }
        return best == Double.NEGATIVE_INFINITY ? null : new double[]{bmx, bmz, bdx, bdz, unit(h, 8)};
    }

    private Grotto build(int i, int j) {
        double[] m = mouth(i, j);
        if (m == null) return null;
        // Spacing: no stronger mouth within SPACING (neighbouring candidates find the same cliff). A mouth lies up to 56
        // blocks off its candidate point: cells two apart can still hold mouths 48 blocks apart.
        for (int dj = -2; dj <= 2; dj++) for (int di = -2; di <= 2; di++) {
            if (di == 0 && dj == 0) continue;
            double[] o = mouth(i + di, j + dj);
            if (o == null || Math.hypot(o[0] - m[0], o[1] - m[1]) >= SPACING) continue;
            if (o[4] > m[4] || (o[4] == m[4] && (di < 0 || (di == 0 && dj < 0)))) return null;
        }
        long h = HydroModel.hash(seed, i, j);
        double bmx = m[0], bmz = m[1], bdx = m[2], bdz = m[3];
        double width = 2.4 + 1.6 * unit(h, 4), height = 4 + 3 * unit(h, 5), planned = 10 + 16 * unit(h, 6), bend = (unit(h, 7) - 0.5) * 6;
        Grotto probe = new Grotto(bmx, bmz, bdx, bdz, planned, width, height, bend, 0, planned);
        // Never by river or lake water, and with a roof: the passage ends where the rock over it gets thin.
        HydroField.Column c = new HydroField.Column();
        field.column((int) Math.floor(bmx), (int) Math.floor(bmz), c);
        if (c.seaFree) return null;
        field.column((int) Math.floor(bmx + bdx * 4), (int) Math.floor(bmz + bdz * 4), c);
        // No river or lake within 12 blocks of the mouth, a river mouth at the sea level included (a grotto opened 15 blocks
        // from the mouth of a stream with a waterfall: audit 30.11, seed 1618033988 X4619 Z-5772).
        if (c.wetDistance < 12 && c.nearWater != HydroModel.NO_WATER && c.nearWater >= HydroModel.SEA_WATER) return null;
        // The foot of the cliff is a notch open to the sky up to the first arc with two blocks of rock over the passage (the
        // lip of the arch); the full roof must come within OPEN_MAX blocks, and the passage ends where it thins again.
        double length = planned, open = -1, roofed = -1;
        for (double s = 0; s <= planned; s += 1) {
            double ax = bmx + bdx * s - bdz * probe.lateral(s), az = bmz + bdz * s + bdx * probe.lateral(s);
            double roof = Double.POSITIVE_INFINITY;
            for (int side = -1; side <= 1; side++) {
                double hw = probe.half(s) * side;
                roof = Math.min(roof, field.terrainAt((int) Math.floor(ax - bdz * hw), (int) Math.floor(az + bdx * hw)));
            }
            field.column((int) Math.floor(ax), (int) Math.floor(az), c);
            boolean water = c.wet() || (c.wetDistance < 6 && c.nearWater >= HydroModel.SEA_WATER);
            double ceiling = probe.ceiling(s);
            if (open < 0 && roof >= ceiling + 2) open = s;
            if (roofed < 0) {
                // Past the lip the rock may not thin again before the full roof (a slab or a window over the water).
                if (water || s > OPEN_MAX || open >= 0 && roof < ceiling + 2) return null;
                if (roof >= ceiling + ROOF) roofed = s;
            } else if (roof < ceiling + ROOF || water) { length = s - 1; break; }
        }
        if (roofed < 0 || length - roofed < MIN_LENGTH - 2) return null;
        return new Grotto(bmx, bmz, bdx, bdz, planned, width, height, bend, open, length);
    }
    static final double SPACING = 48;
    private static long mix(int i, int j, int salt) {
        long v = ((long) i << 32) | (j & 0xffffffffL);
        v = (v ^ (v >>> 30)) * 0xBF58476D1CE4E5B9L; v = (v ^ (v >>> 27)) * 0x94D049BB133111EBL; v ^= v >>> 31;
        return v * 31 + salt;
    }

    private static double unit(long h, int k) { return (HydroModel.hash(h, k, 0x6F) >>> 11) * 0x1.0p-53; }
    static double smooth(double a, double b, double v) {
        double t = (v - a) / (b - a);
        t = t < 0 ? 0 : t > 1 ? 1 : t;
        return t * t * (3 - 2 * t);
    }
}
