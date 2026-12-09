package dev.freshgenerator.core.hydro;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/** Submarine canyons (user request 30.11, docs/underworld-ocean-1.0.md section 8). A canyon heads at the edge of the
 * continental shelf, cuts down the continental slope along the fall of the sea floor and opens onto the continental
 * rise, where it fades out (its fan). About three quarters of the canyons of the world are of this kind, confined to the
 * slope; a third of the rest cut back across the outer shelf (Harris and Whiteway 2011: 9477 canyons, 153 with a clear
 * river connection). The river-linked kind is left out: the drainage model is built on the sea floor, a canyon read
 * from its river mouths would be a cycle.
 * <p>Heads: one candidate per CELL, moved onto its own continentalness level near the shelf break (Newton steps on the
 * continentalness field, which sets the floor of the margin - OceanFloor.ABYSS), kept when no stronger head lies within
 * SPACING and with CHANCE. Path: down the smoothed gradient of the continentalness (the fall line of the margin) with
 * gentle meanders, to END (the foot of the slope) or MAX_LENGTH. Floor: DEPTH below the slope (by the fall of the
 * slope it crosses), a thalweg that never rises, a steep amphitheatre head and a fading mouth; flat floor widening
 * downstream (V above, U below), walls rising WALL blocks per block with a ragged face. Only below the sea: the cut
 * fades out over the sea floor from 12 to 6 blocks under the surface, so no column of the coast is touched.
 * <p>A pure function of the seed and the inputs; the caches only memoize (cleared whole when large). */
public final class SeaCanyons {
    static final int CELL = 288;
    static final double SPACING = 200, CHANCE = 0.8;
    /** Head continentalness (the break of the shelf lies near -0.275) and the cut back of shelf-incising canyons. */
    static final double HEAD_HIGH = -0.245, HEAD_LOW = -0.30, INCISE_LOW = -0.235, INCISE_HIGH = -0.215, INCISE_SHARE = 0.3;
    /** The canyon opens onto the rise here. */
    static final double END = -0.50;
    static final double STEP = 6, MAX_LENGTH = 720, MIN_LENGTH = 100, INCISE_MAX = 220;
    /** Thalweg depth below the slope and its share of the fall of the slope; walls; flat floor half width. */
    static final double DEPTH_MIN = 9, DEPTH_MAX = 22, DEPTH_SHARE = 0.3, WALL = 1.3, FLOOR_HALF = 2.5, HEAD_RUN = 40;
    /** Extra cut the never-rising thalweg may take over the depth, and the share of the length the mouth fades over. */
    static final double EXTRA = 8, MOUTH = 0.3;
    /** The cut fades out between these depths of the sea floor under the surface (blocks). */
    public static final double FADE_FULL = 12, FADE_NONE = 6;
    /** Blocks beyond the axis that a canyon can reach (deepest cut over the wall slope, its floor and its wobble). */
    static final double REACH = 48;
    /** Weakest fall of the continentalness that counts as a margin (per block). */
    static final double GRADIENT_MIN = 1.2e-4;
    private static final double SEA = HydroModel.SEA_LEVEL;

    private final HydroInputs inputs;
    private final BaseTerrain terrain;
    private final long seed;
    private final ConcurrentHashMap<Long, Object> heads = new ConcurrentHashMap<>(), canyons = new ConcurrentHashMap<>(),
            index = new ConcurrentHashMap<>();
    private static final Object NONE = new Object();
    private static final Canyon[] EMPTY = new Canyon[0];

    public SeaCanyons(HydroInputs inputs, BaseTerrain terrain, long seed) {
        this.inputs = inputs; this.terrain = terrain; this.seed = seed ^ 0x5EA_CA4_0F_5L;
    }

    /** One canyon: centreline points, arc length, floor height and floor half width / wall slope at each point. */
    public static final class Canyon {
        final double[] px, pz, s, floor;
        final double length, minX, minZ, maxX, maxZ;
        final long id;
        Canyon(double[] px, double[] pz, double[] floor, long id) {
            this.px = px; this.pz = pz; this.floor = floor; this.id = id;
            int n = px.length;
            s = new double[n];
            double x0 = px[0], x1 = px[0], z0 = pz[0], z1 = pz[0];
            for (int i = 1; i < n; i++) {
                s[i] = s[i - 1] + Math.hypot(px[i] - px[i - 1], pz[i] - pz[i - 1]);
                x0 = Math.min(x0, px[i]); x1 = Math.max(x1, px[i]); z0 = Math.min(z0, pz[i]); z1 = Math.max(z1, pz[i]);
            }
            length = s[n - 1];
            minX = x0 - REACH; maxX = x1 + REACH; minZ = z0 - REACH; maxZ = z1 + REACH;
        }
        public double length() { return length; }
        public double[] xs() { return px.clone(); }
        public double[] zs() { return pz.clone(); }
        public double[] floors() { return floor.clone(); }
        /** Floor half width at a share of the length: a V-notch at the head, a flat floor below. */
        static double floorHalf(double t) { return FLOOR_HALF * (0.6 + 1.6 * t); }
        /** Wall rise per block: steeper in the upper canyon. */
        static double wall(double t) { return WALL * (1.15 - 0.3 * t); }
    }

    /** The sea floor of a column with the canyons cut into it (h0: the floor before them), or h0. */
    public double floor(int x, int z, double h0) {
        if (h0 >= SEA - FADE_NONE) return h0;
        Canyon[] near = near(Math.floorDiv(x, CELL), Math.floorDiv(z, CELL));
        if (near.length == 0) return h0;
        double best = h0;
        for (Canyon c : near) {
            if (x < c.minX || x > c.maxX || z < c.minZ || z > c.maxZ) continue;
            double v = surface(c, x + 0.5, z + 0.5);
            if (v < best) best = v;
        }
        if (best >= h0) return h0;
        double fade = 1 - smooth(SEA - FADE_FULL, SEA - FADE_NONE, h0);
        return h0 - (h0 - best) * fade;
    }

    /** Canyon surface at a point, +inf when out of reach. Every stretch of the centreline passing near the column gives
     * the floor of its nearest point plus the wall rise; the lowest of them is the surface. A canyon whose lower course
     * curls back near itself has two stretches near one column, and the nearest coarse point alone picked the faded mouth
     * 5 blocks away over the floor of the canyon 1 block away: a wall of 14 blocks on the flat sea floor (audit Neo D-2,
     * seed 42 X638/639 Z548; seed 8675309 X95 Z-1385/-1386, 12.6 blocks). A stretch is a run of segments down to a local
     * minimum of the distance: a canyon passing once gives one, the same point as before. */
    double surface(Canyon c, double x, double z) {
        int n = c.px.length;
        // A segment (STEP long) whose start lies beyond REACH + STEP stays out of reach.
        double lim = REACH + 2 * STEP, lim2 = lim * lim, best = Double.POSITIVE_INFINITY;
        double pd = Double.POSITIVE_INFINITY, pa = 0, pf = 0;
        boolean falling = false;
        for (int i = 0; i < n - 1; i++) {
            double ax = c.px[i], az = c.pz[i];
            if ((x - ax) * (x - ax) + (z - az) * (z - az) > lim2) {
                if (falling) best = Math.min(best, section(c, x, z, pd, pa, pf));
                falling = false; pd = Double.POSITIVE_INFINITY;
                continue;
            }
            double ex = c.px[i + 1] - ax, ez = c.pz[i + 1] - az, l2 = ex * ex + ez * ez;
            double u = l2 <= 0 ? 0 : Math.max(0, Math.min(1, ((x - ax) * ex + (z - az) * ez) / l2));
            double qx = ax + u * ex - x, qz = az + u * ez - z, d = Math.hypot(qx, qz);
            if (d < pd) falling = true;
            else if (falling) { best = Math.min(best, section(c, x, z, pd, pa, pf)); falling = false; }
            pd = d; pa = c.s[i] + u * (c.s[i + 1] - c.s[i]); pf = c.floor[i] + u * (c.floor[i + 1] - c.floor[i]);
        }
        if (falling) best = Math.min(best, section(c, x, z, pd, pa, pf));
        return best;
    }

    /** Canyon cross-section at a column dist blocks from the centreline point at arc with floor fl. */
    private double section(Canyon c, double x, double z, double dist, double arc, double fl) {
        // Beyond the ends: the head is an amphitheatre (the walls close round it), the mouth has faded out already.
        if (dist > REACH) return Double.POSITIVE_INFINITY;
        // No canyon keeps one section: the floor narrows and widens and the walls ease and steepen along it (slow noises of
        // the arc), side gullies and spurs notch the walls (a 2-D noise of about 14 blocks) and the face is ragged.
        double t = c.length <= 0 ? 0 : arc / c.length;
        double b = Canyon.floorHalf(t) * (1 + 0.4 * GradientNoise2.value(seed ^ c.id ^ 0x1F3DL, arc / 70.0, 0.37));
        double k = Canyon.wall(t) * (1 + 0.3 * GradientNoise2.value(seed ^ c.id ^ 0x2C4BL, arc / 55.0, 0.71));
        if (dist <= b) return fl;
        double rise = (dist - b) * k + 0.03 * (dist - b) * (dist - b);
        rise *= 1 - 0.35 * smooth(0.1, 0.6, GradientNoise2.value(seed ^ c.id ^ 0x3A59L, x / 14.0, z / 14.0));
        // A ragged face: bumps of up to about a block and a half on the walls, none on the floor.
        rise += 1.4 * smooth(0, 3, dist - b) * ragged(x, z, c.id);
        return fl + rise;
    }

    private double ragged(double x, double z, long id) {
        return GradientNoise2.value(seed ^ id, x / 9.0, z / 9.0) + 0.5 * GradientNoise2.value(seed ^ id ^ 0x9E37L, x / 4.0, z / 4.0);
    }

    // ------------------------------------------------------------------ placement

    /** The canyons near a cell, memoized in a direct-mapped table over the low bits of both cell indices (a 36 km window
     * without conflicts): the sea columns of a chunk ask for the same cell 256 times, and a hash map with a boxed key
     * allocated on every ask. A replaced entry is the same list again (a pure memo). */
    private static final int NEAR_BITS = 7, NEAR_MASK = (1 << NEAR_BITS) - 1;
    private record Near(int i, int j, Canyon[] list) { }
    private final java.util.concurrent.atomic.AtomicReferenceArray<Near> nearTable = new java.util.concurrent.atomic.AtomicReferenceArray<>(1 << (2 * NEAR_BITS));
    private Canyon[] near(int ci, int cj) {
        int slot = (ci & NEAR_MASK) | (cj & NEAR_MASK) << NEAR_BITS;
        Near e = nearTable.getAcquire(slot);
        if (e != null && e.i == ci && e.j == cj) return e.list;
        Canyon[] list = nearBuild(ci, cj);
        nearTable.setRelease(slot, new Near(ci, cj, list));
        return list;
    }
    private Canyon[] nearBuild(int ci, int cj) {
        if (index.size() > 8192) index.clear();
        Long key = mix(ci, cj);
        Object o = index.get(key);
        if (o != null) return (Canyon[]) o;
        List<Canyon> out = new ArrayList<>();
        double x0 = (double) ci * CELL, z0 = (double) cj * CELL, x1 = x0 + CELL, z1 = z0 + CELL;
        // A head lies up to 280 blocks off its cell's point, the path runs at most MAX_LENGTH down or INCISE_MAX up from it
        // (the larger of the two counts), plus the reach of the walls: 1048 blocks, 3.6 cells.
        int r = (int) Math.ceil((280 + Math.max(MAX_LENGTH, INCISE_MAX) + REACH) / CELL);
        for (int dj = -r; dj <= r; dj++) for (int di = -r; di <= r; di++) {
            Canyon c = canyon(ci + di, cj + dj);
            if (c != null && c.maxX >= x0 && c.minX <= x1 && c.maxZ >= z0 && c.minZ <= z1) out.add(c);
        }
        Canyon[] a = out.isEmpty() ? EMPTY : out.toArray(new Canyon[0]);
        index.putIfAbsent(key, a);
        return a;
    }

    /** The canyon of a head cell, or null. */
    Canyon canyon(int i, int j) {
        if (canyons.size() > 8192) canyons.clear();
        Long key = mix(i, j);
        Object o = canyons.get(key);
        if (o == null) {
            Canyon c = build(i, j);
            o = c == null ? NONE : c;
            Object prior = canyons.putIfAbsent(key, o);
            if (prior != null) o = prior;
        }
        return o == NONE ? null : (Canyon) o;
    }

    /** Raw head of a cell {x, z, priority} before the spacing rule, or null. */
    double[] head(int i, int j) {
        if (heads.size() > 16384) heads.clear();
        Long key = mix(i, j);
        Object o = heads.get(key);
        if (o == null) {
            double[] h = findHead(i, j);
            o = h == null ? NONE : h;
            Object prior = heads.putIfAbsent(key, o);
            if (prior != null) o = prior;
        }
        return o == NONE ? null : (double[]) o;
    }

    private double[] findHead(int i, int j) {
        long h = HydroModel.hash(seed, i, j);
        double x = (i + 0.1 + 0.8 * unit(h, 1)) * CELL, z = (j + 0.1 + 0.8 * unit(h, 2)) * CELL;
        double target = HEAD_LOW + (HEAD_HIGH - HEAD_LOW) * unit(h, 3), travel = 0;
        for (int it = 0; it < 12; it++) {
            double c = c(x, z);
            if (Math.abs(c - target) < 0.0015) {
                double[] g = gradient(x, z, 16);
                if (Math.hypot(g[0], g[1]) < GRADIENT_MIN) return null;
                if (terrain.at((int) Math.floor(x), (int) Math.floor(z)) > SEA - FADE_FULL) return null;
                return new double[]{x, z, unit(h, 4)};
            }
            double[] g = gradient(x, z, 16);
            double g2 = g[0] * g[0] + g[1] * g[1];
            if (g2 < GRADIENT_MIN * GRADIENT_MIN) return null;
            double k = (target - c) / g2, sx = k * g[0], sz = k * g[1], len = Math.hypot(sx, sz);
            if (len > 64) { sx *= 64 / len; sz *= 64 / len; len = 64; }
            x += sx; z += sz; travel += len;
            if (travel > 280) return null;
        }
        return null;
    }

    private Canyon build(int i, int j) {
        double[] hd = head(i, j);
        if (hd == null) return null;
        long h = HydroModel.hash(seed, i, j);
        if (unit(h, 5) >= CHANCE) return null;
        // Spacing: no stronger head nearby. Heads move up to 280 blocks from their cell's point: cells three apart can
        // still hold heads closer than SPACING (four apart cannot: 3.2 cells - 560 > 200).
        for (int dj = -3; dj <= 3; dj++) for (int di = -3; di <= 3; di++) {
            if (di == 0 && dj == 0) continue;
            double[] o = head(i + di, j + dj);
            if (o == null || Math.hypot(o[0] - hd[0], o[1] - hd[1]) >= SPACING) continue;
            if (o[2] > hd[2] || (o[2] == hd[2] && (di < 0 || (di == 0 && dj < 0)))) return null;
        }
        // Down the fall line of the margin, with gentle meanders.
        ArrayList<double[]> down = new ArrayList<>();
        double x = hd[0], z = hd[1];
        double[] g = gradient(x, z, 24);
        double gl = Math.hypot(g[0], g[1]), dx = -g[0] / gl, dz = -g[1] / gl;
        double phase = 2 * Math.PI * unit(h, 6), wave = 150 + 90 * unit(h, 7), amp = 0.22 + 0.16 * unit(h, 8);
        double cPrev = c(x, z), s = 0;
        down.add(new double[]{x, z});
        while (s < MAX_LENGTH) {
            g = gradient(x, z, 24);
            gl = Math.hypot(g[0], g[1]);
            if (gl < GRADIENT_MIN * 0.5) break;
            double tx = -g[0] / gl, tz = -g[1] / gl, a = amp * Math.sin(2 * Math.PI * s / wave + phase);
            double rx = tx * Math.cos(a) - tz * Math.sin(a), rz = tx * Math.sin(a) + tz * Math.cos(a);
            dx = 0.6 * dx + 0.4 * rx; dz = 0.6 * dz + 0.4 * rz;
            double dl = Math.hypot(dx, dz); dx /= dl; dz /= dl;
            x += dx * STEP; z += dz * STEP; s += STEP;
            double c = c(x, z);
            if (c > cPrev + 0.01) break;
            if (terrain.at((int) Math.floor(x), (int) Math.floor(z)) > SEA - FADE_FULL) break;
            down.add(new double[]{x, z});
            cPrev = Math.min(cPrev, c);
            if (c <= END) break;
        }
        // Shelf-incising canyons cut back across the outer shelf, up the same fall line.
        ArrayList<double[]> up = new ArrayList<>();
        if (unit(h, 9) < INCISE_SHARE) {
            double to = INCISE_LOW + (INCISE_HIGH - INCISE_LOW) * unit(h, 10);
            x = hd[0]; z = hd[1]; s = 0;
            g = gradient(x, z, 24); gl = Math.hypot(g[0], g[1]); dx = g[0] / gl; dz = g[1] / gl;
            while (s < INCISE_MAX) {
                g = gradient(x, z, 24); gl = Math.hypot(g[0], g[1]);
                if (gl < GRADIENT_MIN * 0.5) break;
                dx = 0.6 * dx + 0.4 * g[0] / gl; dz = 0.6 * dz + 0.4 * g[1] / gl;
                double dl = Math.hypot(dx, dz); dx /= dl; dz /= dl;
                double nx = x + dx * STEP, nz = z + dz * STEP;
                if (c(nx, nz) >= to || terrain.at((int) Math.floor(nx), (int) Math.floor(nz)) > SEA - FADE_FULL) break;
                x = nx; z = nz; s += STEP;
                up.add(new double[]{x, z});
            }
        }
        int n = up.size() + down.size();
        if (n < 3) return null;
        double[] px = new double[n], pz = new double[n], base = new double[n];
        for (int k = 0; k < up.size(); k++) { double[] p = up.get(up.size() - 1 - k); px[k] = p[0]; pz[k] = p[1]; }
        for (int k = 0; k < down.size(); k++) { double[] p = down.get(k); px[up.size() + k] = p[0]; pz[up.size() + k] = p[1]; }
        double[] arc = new double[n];
        for (int k = 0; k < n; k++) {
            base[k] = terrain.at((int) Math.floor(px[k]), (int) Math.floor(pz[k]));
            if (k > 0) arc[k] = arc[k - 1] + Math.hypot(px[k] - px[k - 1], pz[k] - pz[k - 1]);
        }
        double length = arc[n - 1];
        if (length < MIN_LENGTH) return null;
        // Depth: a share of the fall of the slope it crosses, a steep head and a fading mouth; the thalweg never rises.
        double fall = base[0] - Math.min(base[n - 1], base[0]);
        double depth = Math.max(DEPTH_MIN, Math.min(DEPTH_MAX, DEPTH_SHARE * fall)) * (0.85 + 0.3 * unit(h, 11));
        double headStart = up.isEmpty() ? 0.4 : 0.25;
        double[] floor = new double[n];
        for (int k = 0; k < n; k++) {
            double d = depth * (headStart + (1 - headStart) * smooth(0, HEAD_RUN, arc[k])) * (1 + 0.2 * GradientNoise2.value(seed ^ h ^ 0x4E67L, arc[k] / 90.0, 0.53));
            double f = base[k] - d;
            if (k > 0) f = Math.min(f, floor[k - 1]);
            f = Math.max(f, base[k] - d - EXTRA);
            floor[k] = f;
        }
        for (int k = 0; k < n; k++) {
            double mouth = 1 - smooth(1 - MOUTH, 1, arc[k] / length);
            floor[k] = base[k] - Math.max(0, base[k] - floor[k]) * mouth;
        }
        return new Canyon(px, pz, floor, h);
    }

    // ------------------------------------------------------------------ helpers

    private double c(double x, double z) { return inputs.continents((int) Math.floor(x), (int) Math.floor(z)); }
    private double[] gradient(double x, double z, double r) {
        return new double[]{(c(x + r, z) - c(x - r, z)) / (2 * r), (c(x, z + r) - c(x, z - r)) / (2 * r)};
    }
    /** A bijective mix of a cell pair (a well spread key: Long.hashCode of the packed pair is i ^ j). */
    private static Long mix(int i, int j) {
        long v = ((long) i << 32) | (j & 0xffffffffL);
        v = (v ^ (v >>> 30)) * 0xBF58476D1CE4E5B9L; v = (v ^ (v >>> 27)) * 0x94D049BB133111EBL;
        return v ^ (v >>> 31);
    }
    private static double unit(long h, int k) { return (HydroModel.hash(h, k, 0x51) >>> 11) * 0x1.0p-53; }
    static double smooth(double a, double b, double v) {
        double t = (v - a) / (b - a);
        t = t < 0 ? 0 : t > 1 ? 1 : t;
        return t * t * (3 - 2 * t);
    }

    /** Canyons whose head cell lies in a window of cells (diagnostics and tests). */
    public List<Canyon> canyonsIn(int x0, int z0, int x1, int z1) {
        List<Canyon> out = new ArrayList<>();
        for (int j = Math.floorDiv(z0, CELL); j <= Math.floorDiv(z1, CELL); j++)
            for (int i = Math.floorDiv(x0, CELL); i <= Math.floorDiv(x1, CELL); i++) { Canyon c = canyon(i, j); if (c != null) out.add(c); }
        return out;
    }

    /** Seeded 2-D gradient noise in -1..1 (a smooth field for the ragged walls). */
    static final class GradientNoise2 {
        static double value(long seed, double x, double z) {
            int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
            double fx = x - ix, fz = z - iz, u = fx * fx * fx * (fx * (fx * 6 - 15) + 10), v = fz * fz * fz * (fz * (fz * 6 - 15) + 10);
            double a = grad(seed, ix, iz, fx, fz), b = grad(seed, ix + 1, iz, fx - 1, fz), c = grad(seed, ix, iz + 1, fx, fz - 1), d = grad(seed, ix + 1, iz + 1, fx - 1, fz - 1);
            return 1.4 * ((a + (b - a) * u) * (1 - v) + (c + (d - c) * u) * v);
        }
        private static double grad(long seed, int ix, int iz, double dx, double dz) {
            double ang = (HydroModel.hash(seed, ix, iz) >>> 11) * 0x1.0p-53 * 2 * Math.PI;
            return Math.cos(ang) * dx + Math.sin(ang) * dz;
        }
    }
}
