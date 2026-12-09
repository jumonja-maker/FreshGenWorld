package dev.freshgenerator.core;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;

/** Tower karst (user request 04.12): fenglin and fengcong - the limestone towers of Guilin, Yangshuo and Ha Long Bay.
 * In the humid tropics the rain dissolves a thick limestone faster than anywhere: the plain between the joints is lowered
 * and the blocks between them stay as steep towers 30-80 m high with rounded tops, alone on a flat floor (fenglin) or in
 * clusters on a common base (fengcong); where the sea drowned the plain they stand as islands.
 * <p>Provinces: the karst field of the landforms (Landforms.karst above KARST) in a hot humid zone (zone temperature from
 * HOT, moisture from HUMID). Towers stand on a jittered grid of GRID blocks, clustered by a slow noise, each on the ground
 * at its centre (low plains and shallow coastal sea only: not on mountains, not in deep water, not on steep ground). A
 * tower: an irregular outline, a rounded top, walls that steepen to near vertical, a short foot. Pure functions of the
 * seed and of the inputs (read when a cell is built); only raises the ground. */
public final class TowerKarst {
    public static final int CELL = 512, GRID = 46;
    /** The humid tropics of the world's climate: the zone temperature of its jungles (0.24-0.46; deserts and badlands from
     * 0.55) and their regional moisture (0.12-0.35; a hot desert coast at 0.02 had towers). */
    public static final double HOT = 0.24, HOT_END = 0.50, HUMID = 0.12, KARST = 0.22;
    /** Ground where towers stand: a plain from SEA - SEA_DEPTH (a drowned plain: islands) up to HIGHEST. */
    public static final double SEA = 63, SEA_DEPTH = 16, HIGHEST = 112, RELIEF = 12;
    public static final double RADIUS_MIN = 7, RADIUS_SPREAD = 9, HEIGHT_MIN = 26, HEIGHT_SPREAD = 46;
    /** The highest a tower may raise the ground (the density range). */
    public static final double MAX_RISE = HEIGHT_MIN + HEIGHT_SPREAD + 4;
    /** The outline radius share where the top ends and the wall begins, and the foot beyond the outline. */
    static final double TOP = 0.55, FOOT = 1.22, FOOT_HIGH = 3.5;

    public record Tower(double x, double z, double r, double base, double height, double p1, double p2, double p3) {
        double reach() { return r * 1.25 * FOOT + 1; }
        double outline(double theta) { return 1 + 0.16 * Math.cos(2 * theta + p1) + 0.09 * Math.cos(3 * theta + p2) + 0.05 * Math.cos(5 * theta + p3); }
    }
    public static final class Province {
        final Tower[] towers;
        public final double minX, minZ, maxX, maxZ;
        Province(List<Tower> list) {
            towers = list.toArray(new Tower[0]);
            double ax = Double.MAX_VALUE, az = Double.MAX_VALUE, bx = -Double.MAX_VALUE, bz = -Double.MAX_VALUE;
            for (Tower t : towers) { double e = t.reach(); ax = Math.min(ax, t.x - e); az = Math.min(az, t.z - e); bx = Math.max(bx, t.x + e); bz = Math.max(bz, t.z + e); }
            minX = ax; minZ = az; maxX = bx; maxZ = bz;
        }
        public Tower[] towers() { return towers; }
    }

    private final long seed;
    private final GradientNoise cluster, rough;
    private final ConcurrentHashMap<Long, Object> cells = new ConcurrentHashMap<>();
    private static final Object NONE = new Object();
    private record Slot(int ci, int cj, Province p) { }
    private static final int SLOT_BITS = 6, SLOT_MASK = (1 << SLOT_BITS) - 1;
    private final AtomicReferenceArray<Slot> table = new AtomicReferenceArray<>(1 << (2 * SLOT_BITS));

    public TowerKarst(long seed) {
        this.seed = seed ^ 0x746f776572L;
        cluster = new GradientNoise(this.seed ^ 0x3L);
        rough = new GradientNoise(this.seed ^ 0x4L);
    }

    public Province province(int ci, int cj, CoastForms.Inputs in) {
        int idx = (ci & SLOT_MASK) << SLOT_BITS | (cj & SLOT_MASK);
        Slot s = table.getAcquire(idx);
        if (s != null && s.ci == ci && s.cj == cj) return s.p;
        long key = (long) ci << 32 ^ (cj & 0xffffffffL);
        Object o = cells.get(key);
        if (o == null) {
            Province f = build(ci, cj, in);
            o = f == null ? NONE : f;
            cells.putIfAbsent(key, o);
            if (cells.size() > 4096) cells.clear();
        }
        Province p = o == NONE ? null : (Province) o;
        table.setRelease(idx, new Slot(ci, cj, p));
        return p;
    }

    /** Weight of the province climate at a point (0 none, 1 full): hot, humid and karst. */
    static double weight(double t, double m, double k) {
        return smooth(HOT, HOT + 0.06, t) * (1 - smooth(HOT_END - 0.04, HOT_END + 0.04, t)) * smooth(HUMID, HUMID + 0.08, m) * smooth(KARST, KARST + 0.1, k);
    }

    private Province build(int ci, int cj, CoastForms.Inputs in) {
        // The climate and the karst on a 3 x 3 grid of the cell (bilinear inside): a cell with none of it builds nothing.
        double[] w = new double[9];
        boolean any = false;
        for (int a = 0; a < 3; a++) for (int b = 0; b < 3; b++) {
            int x = ci * CELL + a * CELL / 2, z = cj * CELL + b * CELL / 2;
            double k = in.karst(x, z);
            w[b * 3 + a] = k < KARST ? 0 : weight(in.zone(x, z), in.moisture(x, z), k);
            any |= w[b * 3 + a] > 0;
        }
        if (!any) return null;
        List<Tower> list = new ArrayList<>();
        int n = CELL / GRID;
        for (int a = 0; a < n; a++) for (int b = 0; b < n; b++) {
            long h = GradientNoise.mix(seed ^ ((ci * n + a) * 0x9E3779B97F4A7C15L + (cj * n + b) * 0xC2B2AE3D27D4EB4FL));
            double x = ci * CELL + (a + 0.2 + 0.6 * GradientNoise.unit(h, 1, 0)) * GRID, z = cj * CELL + (b + 0.2 + 0.6 * GradientNoise.unit(h, 2, 0)) * GRID;
            double fx = (x - ci * CELL) / (CELL / 2.0), fz = (z - cj * CELL) / (CELL / 2.0);
            int ia = Math.min(1, (int) fx), ib = Math.min(1, (int) fz);
            double u = fx - ia, v = fz - ib;
            double wt = (w[ib * 3 + ia] * (1 - u) + w[ib * 3 + ia + 1] * u) * (1 - v) + (w[(ib + 1) * 3 + ia] * (1 - u) + w[(ib + 1) * 3 + ia + 1] * u) * v;
            if (wt <= 0) continue;
            // Clusters (fengcong) and open plains with lone towers (fenglin).
            double c = 0.5 + 0.5 * cluster.value(x / 170.0, z / 170.0);
            if (GradientNoise.unit(h, 3, 0) >= wt * (0.15 + 0.8 * c)) continue;
            int ix = (int) Math.round(x), iz = (int) Math.round(z);
            double g = in.ground(ix, iz);
            if (g < SEA - SEA_DEPTH || g > HIGHEST) continue;
            double r = RADIUS_MIN + RADIUS_SPREAD * GradientNoise.unit(h, 4, 0);
            // A plain: no mountain flank, no gorge (the ground round the foot within RELIEF).
            double lo = g, hi = g;
            for (int k = 0; k < 4; k++) {
                double gg = in.ground((int) Math.round(x + Math.cos(k * Math.PI / 2) * r * 1.6), (int) Math.round(z + Math.sin(k * Math.PI / 2) * r * 1.6));
                lo = Math.min(lo, gg); hi = Math.max(hi, gg);
            }
            if (hi - lo > RELIEF) continue;
            double height = HEIGHT_MIN + HEIGHT_SPREAD * Math.pow(GradientNoise.unit(h, 5, 0), 0.8) * (0.6 + 0.4 * c);
            list.add(new Tower(x, z, r, lo, height, GradientNoise.unit(h, 6, 0) * 6.283, GradientNoise.unit(h, 7, 0) * 6.283, GradientNoise.unit(h, 8, 0) * 6.283));
        }
        return list.isEmpty() ? null : new Province(list);
    }

    /** Normalized radial distance from a tower's centre (1 at its outline). */
    static double norm(Tower t, double x, double z) {
        double dx = x - t.x, dz = z - t.z, d = Math.sqrt(dx * dx + dz * dz);
        // Far beyond the widest outline (1.3 r) and the foot: no angle needed.
        if (d > t.r * 1.31 * FOOT) return d / t.r;
        return d / (t.r * t.outline(Math.atan2(dz, dx)));
    }
    /** The surface of a tower at (x, z), NEGATIVE_INFINITY beyond its foot. */
    double surface(Tower t, double x, double z) {
        double e = norm(t, x, z);
        if (e >= FOOT) return Double.NEGATIVE_INFINITY;
        double top = t.base + t.height;
        if (e <= TOP) {
            double q = e / TOP;
            return top - 0.10 * t.height * q * q + 1.2 * rough.value(x / 6.0, z / 6.0);
        }
        if (e <= 1) {
            // The wall: from 0.9 of the height at the top's edge, steepening to vertical at the outline.
            double q = (e - TOP) / (1 - TOP);
            return t.base + FOOT_HIGH + (0.9 * t.height - FOOT_HIGH) * (1 - Math.pow(q, 3.2)) + 2.0 * rough.value(x / 4.0, z / 4.0) * (1 - q);
        }
        // The foot: a short apron of fallen blocks.
        double q = (e - 1) / (FOOT - 1);
        return t.base + FOOT_HIGH * (1 - q) * (1 - q);
    }

    /** The ground h at (x, z) with the towers around raised in (never lower than h). */
    public double apply(int x, int z, double h, CoastForms.Inputs in) {
        int ci = Math.floorDiv(x, CELL), cj = Math.floorDiv(z, CELL);
        double out = h, px = x + 0.5, pz = z + 0.5;
        for (int a = ci - 1; a <= ci + 1; a++) for (int b = cj - 1; b <= cj + 1; b++) {
            // Only the neighbour cells a tower can reach from (its reach is under GRID).
            if ((a != ci && Math.abs(px - (a < ci ? ci * CELL : (ci + 1) * CELL)) > GRID) || (b != cj && Math.abs(pz - (b < cj ? cj * CELL : (cj + 1) * CELL)) > GRID)) continue;
            Province p = province(a, b, in);
            if (p == null || px < p.minX || px > p.maxX || pz < p.minZ || pz > p.maxZ) continue;
            for (Tower t : p.towers) {
                if (Math.abs(px - t.x) > t.reach() || Math.abs(pz - t.z) > t.reach()) continue;
                out = Math.max(out, surface(t, px, pz));
            }
        }
        return out;
    }
    /** How far the towers raise the ground at (x, z) over their own foot (0 away from them): the drainage model carves its
     * valleys into the ground under a tower and keeps the tower standing on it (a valley side within 100 blocks of every
     * stream cut the towers of a lowland down to a stump of 6 blocks, seed 8675309 X-5510 Z3558). */
    public double rise(int x, int z, CoastForms.Inputs in) {
        int ci = Math.floorDiv(x, CELL), cj = Math.floorDiv(z, CELL);
        double out = 0, px = x + 0.5, pz = z + 0.5;
        for (int a = ci - 1; a <= ci + 1; a++) for (int b = cj - 1; b <= cj + 1; b++) {
            if ((a != ci && Math.abs(px - (a < ci ? ci * CELL : (ci + 1) * CELL)) > GRID) || (b != cj && Math.abs(pz - (b < cj ? cj * CELL : (cj + 1) * CELL)) > GRID)) continue;
            Province p = province(a, b, in);
            if (p == null || px < p.minX || px > p.maxX || pz < p.minZ || pz > p.maxZ) continue;
            for (Tower t : p.towers) {
                if (Math.abs(px - t.x) > t.reach() || Math.abs(pz - t.z) > t.reach()) continue;
                out = Math.max(out, surface(t, px, pz) - t.base);
            }
        }
        return out;
    }
    /** Towers whose reach meets the block box (the dressing of a chunk). */
    public List<Tower> near(int x0, int z0, int x1, int z1, CoastForms.Inputs in) {
        List<Tower> out = new ArrayList<>();
        for (int ci = Math.floorDiv(x0 - GRID, CELL); ci <= Math.floorDiv(x1 + GRID, CELL); ci++)
            for (int cj = Math.floorDiv(z0 - GRID, CELL); cj <= Math.floorDiv(z1 + GRID, CELL); cj++) {
                Province p = province(ci, cj, in);
                if (p == null || x1 < p.minX || x0 > p.maxX || z1 < p.minZ || z0 > p.maxZ) continue;
                for (Tower t : p.towers) {
                    double e = t.reach();
                    if (t.x + e >= x0 && t.x - e <= x1 && t.z + e >= z0 && t.z - e <= z1) out.add(t);
                }
            }
        return out;
    }
    /** Normalized radial distance of a point from a tower's centre (1 at its outline). */
    public static double normOf(Tower t, double x, double z) { return norm(t, x, z); }
    /** The tower (or its foot) at (x, z) with its normalized distance, or null. */
    public Tower tower(int x, int z, CoastForms.Inputs in) {
        int ci = Math.floorDiv(x, CELL), cj = Math.floorDiv(z, CELL);
        double px = x + 0.5, pz = z + 0.5;
        for (int a = ci - 1; a <= ci + 1; a++) for (int b = cj - 1; b <= cj + 1; b++) {
            Province p = province(a, b, in);
            if (p == null || px < p.minX || px > p.maxX || pz < p.minZ || pz > p.maxZ) continue;
            for (Tower t : p.towers) if (norm(t, px, pz) < FOOT) return t;
        }
        return null;
    }

    static double smooth(double a, double b, double v) {
        double t = Math.clamp((v - a) / (b - a), 0, 1);
        return t * t * (3 - 2 * t);
    }
}
