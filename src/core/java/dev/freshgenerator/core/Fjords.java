package dev.freshgenerator.core;

import java.util.concurrent.ConcurrentHashMap;

/** Fjords (user request 04.12): glacial troughs of a cold high coast drowned by the sea - a long narrow inlet from the sea
 * into the land, a U-shaped cross-section with steep walls, a floor below the sea that rises at the head into the valley
 * it came from. The fjords of Norway, Greenland, Patagonia: 1-20 km long, 1-5 km wide, walls of hundreds of metres, a
 * threshold (sill) at the mouth; here scaled to the world (300-700 blocks long, 40-90 wide, floor 14-34 under the sea).
 * <p>Sites: at most one fjord per CELL x CELL cell, at a point of the coast (the signed distance to the shore contour, in
 * blocks, near zero) of a cold zone (zone temperature under COLD) where the land 80-320 blocks inland is high (HIGH): only a
 * high coast had glaciers that cut troughs below the sea. The fjord runs inland along the rise of the shore distance,
 * winding a little, and starts 70 blocks out at sea. Pure functions of the seed and of the inputs (which are themselves
 * pure fields of the world); the sites are memoized per cell. The cut only lowers the ground. */
public final class Fjords {
    /** The fields a fjord is placed by: the signed distance to the shore contour (blocks, positive inland), the zone
     * temperature and the ground (before the fjords). */
    public interface Inputs {
        double shore(int x, int z);
        double zone(int x, int z);
        double ground(int x, int z);
    }

    public static final int CELL = 768, TRIES = 28, STEP = 12;
    public static final double COLD = -0.16, COAST_BAND = 26, HIGH = 84, CHANCE = 0.8, SEA = 63;
    public static final double LEN_MIN = 300, LEN_SPREAD = 400, HALF_MIN = 20, HALF_SPREAD = 25, DEPTH_MIN = 14, DEPTH_SPREAD = 20;
    /** The seaward start of the fjord (blocks before the coast point). */
    public static final double MOUTH = 70;
    /** The ground at the mouth and 45 blocks beyond lies at least this far under the sea. */
    public static final double MOUTH_UNDER = 3;
    /** The head: the floor rises from HEAD_FROM of the length to the ground at its end. */
    public static final double HEAD_FROM = 0.72;
    /** Cross-section: the ground over the floor rises as (distance / half width)^WALL - steep walls, a flat floor. */
    public static final double WALL = 3.0;
    /** Two fjords' coast points closer than SPACING: only the one of the higher priority stays (twin parallel troughs 60-80
     * blocks apart from neighbouring cells, audit of ef0fbd02, seed 42 X6300 Z-860). */
    public static final double SPACING = 420;
    /** Relief at the coast itself: the highest ground 40-120 blocks inland at least NEAR_HIGH - a trough cut into a low
     * coast read as a straight canal between low banks (same audit). */
    public static final double NEAR_HIGH = 76;
    /** Walls along the trough: the lower of the two flanks (FLANK_OFF half widths off the axis), averaged over the fjord
     * inland of its coast point, at least FLANK_HIGH. One high point within 120 blocks left 55% of the fjords cut into a
     * low plateau at Y76-90 - a canal 30 wide between banks of 13-15 blocks, not a trough between mountains (audit of
     * c3dd6c0b, seed -4756493632494684 X-1244 Z-2869). */
    public static final double FLANK_HIGH = 92, FLANK_OFF = 1.8;
    /** Width along the axis: knots every WIDTH_STEP blocks, the half width times 1 +- WIDTH_VARY between them. */
    public static final double WIDTH_STEP = 110, WIDTH_VARY = 0.25;

    /** One fjord: its axis (points every STEP blocks from the mouth), the coast point's index, length inland, half width at
     * the mouth, depth under the sea, the ground at the head, and the bounding box of the axis. */
    public record Fjord(double[] xs, double[] zs, int coast, double length, double half, double depth, double headGround,
                        double minX, double minZ, double maxX, double maxZ, double[] widths, double priority) { }

    private final long seed;
    private final GradientNoise wander;
    private final ConcurrentHashMap<Long, Object> cells = new ConcurrentHashMap<>();
    private static final Object NONE = new Object();

    public Fjords(long seed) { this.seed = seed; this.wander = new GradientNoise(seed ^ 0x666a6f7264L); }

    private double unit(long a, long b) { return GradientNoise.unit(seed, a, b); }

    /** A decided cell in the direct-mapped table. */
    private record Slot(int ci, int cj, Fjord fjord) { }
    private static final int SLOT_BITS = 6, SLOT_MASK = (1 << SLOT_BITS) - 1;
    /** Per-column reads go through a direct-mapped table of the cells (AGENTS.md: no ConcurrentHashMap with a packed key on
     * the path of every point - the first version cost 5-9 % of the generation, bench against f2219931); the map behind it
     * only keeps a cell pushed out of its slot from being built again. */
    private final java.util.concurrent.atomic.AtomicReferenceArray<Slot> table = new java.util.concurrent.atomic.AtomicReferenceArray<>(1 << (2 * SLOT_BITS));

    /** The fjord of cell (ci, cj), or null: the cell's candidate unless a candidate of a neighbouring cell of a higher
     * priority opens on the coast within SPACING (a pure function of the candidates, so of the seed and the inputs). */
    public Fjord fjord(int ci, int cj, Inputs in) {
        int idx = (ci & SLOT_MASK) << SLOT_BITS | (cj & SLOT_MASK);
        Slot s = table.getAcquire(idx);
        if (s != null && s.ci == ci && s.cj == cj) return s.fjord;
        Fjord f = candidate(ci, cj, in);
        if (f != null)
            for (int a = ci - 1; a <= ci + 1 && f != null; a++) for (int b = cj - 1; b <= cj + 1 && f != null; b++) {
                if (a == ci && b == cj) continue;
                Fjord o = candidate(a, b, in);
                if (o != null && o.priority > f.priority
                        && Math.hypot(o.xs[o.coast] - f.xs[f.coast], o.zs[o.coast] - f.zs[f.coast]) < SPACING) f = null;
            }
        table.setRelease(idx, new Slot(ci, cj, f));
        return f;
    }
    /** The candidate of a cell (before the spacing), memoized. */
    Fjord candidate(int ci, int cj, Inputs in) {
        long key = (long) ci << 32 ^ (cj & 0xffffffffL);
        Object o = cells.get(key);
        if (o == null) {
            Fjord f = build(ci, cj, in);
            o = f == null ? NONE : f;
            cells.putIfAbsent(key, o);
            if (cells.size() > 4096) cells.clear();
        }
        return o == NONE ? null : (Fjord) o;
    }

    private Fjord build(int ci, int cj, Inputs in) {
        long k0 = GradientNoise.mix(seed ^ (ci * 0x9E3779B97F4A7C15L) ^ (cj * 0xC2B2AE3D27D4EB4FL));
        if (unit(k0, 1) >= CHANCE) return null;
        for (int t = 0; t < TRIES; t++) {
            int px = ci * CELL + 96 + (int) (unit(k0, 10 + t) * (CELL - 192));
            int pz = cj * CELL + 96 + (int) (unit(k0, 50 + t) * (CELL - 192));
            double sh = in.shore(px, pz);
            if (Math.abs(sh) > COAST_BAND) continue;
            if (in.zone(px, pz) >= COLD) continue;
            double gx = in.shore(px + 24, pz) - in.shore(px - 24, pz), gz = in.shore(px, pz + 24) - in.shore(px, pz - 24);
            double g = Math.hypot(gx, gz);
            if (g < 8) continue;                                         // no clear direction inland
            double dx = gx / g, dz = gz / g;
            int qx = (int) Math.round(px + dx * 160), qz = (int) Math.round(pz + dz * 160);
            if (in.shore(qx, qz) < 100) continue;
            // High land inland: the highest ground 80-320 blocks in (one point at 160 blocks and Y96 left no fjord in
            // 22 x 22 km of seed 8675309, whose cold coasts are mostly low).
            double inland = 0;
            for (int k = 80; k <= 320; k += 40) inland = Math.max(inland, in.ground((int) Math.round(px + dx * k), (int) Math.round(pz + dz * k)));
            if (inland < HIGH) continue;
            double near = 0;
            for (int k = 40; k <= 120; k += 20) near = Math.max(near, in.ground((int) Math.round(px + dx * k), (int) Math.round(pz + dz * k)));
            if (near < NEAR_HIGH) continue;
            int sx = (int) Math.round(px - dx * MOUTH), sz = (int) Math.round(pz - dz * MOUTH);
            if (in.shore(sx, sz) > -15) continue;                       // the mouth must open on the sea
            // ... on the real sea: the shore contour of the range model is not the coast everywhere (seed 5551234
            // X-1783 Z6643: the mouth on ground Y100, a closed trough holding a pocket of sea-level water in a forest).
            // The ground at the mouth and beyond it out to sea lies under the sea.
            boolean sea = true;
            for (int k = 0; k <= 3 && sea; k++) {
                int mx = (int) Math.round(sx - dx * 15 * k), mz = (int) Math.round(sz - dz * 15 * k);
                if (in.ground(mx, mz) > SEA - MOUTH_UNDER) sea = false;
            }
            if (!sea) continue;
            double length = LEN_MIN + LEN_SPREAD * unit(k0, 100 + t);
            int n = (int) Math.ceil((length + MOUTH) / STEP) + 1;
            double[] xs = new double[n], zs = new double[n];
            double heading = Math.atan2(dz, dx), x = px - dx * MOUTH, z = pz - dz * MOUTH;
            int coast = (int) Math.round(MOUTH / STEP);
            int used = n;
            for (int i = 0; i < n; i++) {
                xs[i] = x; zs[i] = z;
                double s = i * STEP - MOUTH;
                if (s > 40 && in.shore((int) x, (int) z) < 0) { used = i; break; }   // out to the sea again: a strait, not a fjord
                // Winding (up to +-50 degrees over ~150 blocks): a weaker one read as a straight canal (audit of ef0fbd02).
                double turn = 1.0 * wander.value(s / 130.0 + ci * 3.1, cj * 2.7 + t) + 0.35 * wander.value(s / 45.0 + 17.3, ci * 1.7 + cj);
                x += Math.cos(heading + turn) * STEP; z += Math.sin(heading + turn) * STEP;
            }
            if ((used - 1) * STEP - MOUTH < LEN_MIN * 0.7) continue;
            if (used < n) { xs = java.util.Arrays.copyOf(xs, used); zs = java.util.Arrays.copyOf(zs, used); }
            double len = (xs.length - 1) * STEP - MOUTH;
            double half = HALF_MIN + HALF_SPREAD * unit(k0, 200 + t), depth = DEPTH_MIN + DEPTH_SPREAD * unit(k0, 300 + t);
            double minX = Double.MAX_VALUE, minZ = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
            for (int i = 0; i < xs.length; i++) { minX = Math.min(minX, xs[i]); maxX = Math.max(maxX, xs[i]); minZ = Math.min(minZ, zs[i]); maxZ = Math.max(maxZ, zs[i]); }
            double flank = 0; int flanks = 0;
            for (int i = coast + 1; i + 1 < xs.length; i++) {
                double ax = xs[i + 1] - xs[i - 1], az = zs[i + 1] - zs[i - 1], l = Math.hypot(ax, az);
                if (l < 1e-6) continue;
                double nx = -az / l, nz = ax / l, off = half * FLANK_OFF + 6;
                double a = in.ground((int) Math.round(xs[i] + nx * off), (int) Math.round(zs[i] + nz * off));
                double b = in.ground((int) Math.round(xs[i] - nx * off), (int) Math.round(zs[i] - nz * off));
                flank += Math.min(a, b); flanks++;
            }
            if (flanks == 0 || flank / flanks < FLANK_HIGH) continue;
            double head = in.ground((int) xs[xs.length - 1], (int) zs[zs.length - 1]);
            double[] widths = new double[(int) Math.ceil((len + MOUTH) / WIDTH_STEP) + 2];
            for (int k = 0; k < widths.length; k++) widths[k] = 1 + WIDTH_VARY * (2 * unit(k0, 400 + t * 64 + k) - 1);
            double pad = half * (1 + WIDTH_VARY);
            return new Fjord(xs, zs, coast, len, half, depth, head, minX - pad, minZ - pad, maxX + pad, maxZ + pad, widths, unit(k0, 999));
        }
        return null;
    }

    /** The ground h at (x, z) with the fjords around cut in (never higher than h). */
    public double apply(int x, int z, double h, Inputs in) {
        int ci = Math.floorDiv(x, CELL), cj = Math.floorDiv(z, CELL);
        double out = h;
        for (int a = ci - 1; a <= ci + 1; a++) for (int b = cj - 1; b <= cj + 1; b++) {
            Fjord f = fjord(a, b, in);
            if (f == null || x < f.minX || x > f.maxX || z < f.minZ || z > f.maxZ) continue;
            out = Math.min(out, cut(f, x, z, out));
        }
        return out;
    }

    /** Nearest point of a fjord's axis: {distance, s (blocks from the coast point, negative at sea)}. Squared distances, and
     * a segment that cannot be nearer than the best is skipped (Math.hypot per segment cost 1.2 ms a chunk: audit K17). */
    static void nearest(Fjord f, double x, double z, double[] out) {
        double best = Double.MAX_VALUE, bestS = 0;
        for (int i = 0; i + 1 < f.xs.length; i++) {
            double ax = f.xs[i], az = f.zs[i], ex = x - ax, ez = z - az;
            if (best < Double.MAX_VALUE) {
                double lim = Math.sqrt(best) + STEP * 1.5;
                if (Math.abs(ex) > lim || Math.abs(ez) > lim) continue;
            }
            double vx = f.xs[i + 1] - ax, vz = f.zs[i + 1] - az;
            double l2 = vx * vx + vz * vz, u = l2 == 0 ? 0 : Math.clamp((ex * vx + ez * vz) / l2, 0, 1);
            double qx = ex - u * vx, qz = ez - u * vz, d2 = qx * qx + qz * qz;
            if (d2 < best) { best = d2; bestS = (i + u) * STEP - MOUTH; }
        }
        out[0] = Math.sqrt(best); out[1] = bestS;
    }
    /** The half width of a fjord at s. */
    static double halfAt(Fjord f, double bestS) {
        double t = Math.clamp(bestS / f.length, -1, 1);
        double w = (bestS + MOUTH) / WIDTH_STEP;
        int k = Math.clamp((int) Math.floor(w), 0, f.widths.length - 2);
        double fr = Math.clamp(w - k, 0, 1), sm = fr * fr * (3 - 2 * fr);
        return f.half * (f.widths[k] + (f.widths[k + 1] - f.widths[k]) * sm) * (1 - 0.35 * Math.max(0, t));
    }
    /** How far across its trough (0 on the axis, 1 at the top of a wall) a point lies in a fjord around, or -1 outside:
     * the cover of the walls (rock, not the soil and turf ledges of the 4-block grid). */
    public double across(int x, int z, Inputs in) {
        int ci = Math.floorDiv(x, CELL), cj = Math.floorDiv(z, CELL);
        double best = -1;
        double[] nr = new double[2];
        for (int a = ci - 1; a <= ci + 1; a++) for (int b = cj - 1; b <= cj + 1; b++) {
            Fjord f = fjord(a, b, in);
            if (f == null || x < f.minX || x > f.maxX || z < f.minZ || z > f.maxZ) continue;
            nearest(f, x + 0.5, z + 0.5, nr);
            double half = halfAt(f, nr[1]);
            if (nr[0] < half && (best < 0 || nr[0] / half < best) && nr[1] / f.length < HEAD_END) best = nr[0] / half;
        }
        return best;
    }

    /** The ground under one fjord: the U-section round its floor. */
    static double cut(Fjord f, double x, double z, double h) {
        double[] nr = new double[2];
        nearest(f, x, z, nr);
        double best = nr[0], bestS = nr[1];
        double t = Math.clamp(bestS / f.length, -1, 1);
        // Narrower inland (a fjord tapers toward its head), wider and narrower reaches along it.
        double half = halfAt(f, bestS);
        if (best >= half) return h;
        double floor = SEA - f.depth;
        if (t > HEAD_FROM) {
            // The head: the floor climbs into the valley it came from, reaching the ground at the end of the axis.
            double r = (t - HEAD_FROM) / (1 - HEAD_FROM), sr = r * r * (3 - 2 * r);
            floor = floor + (Math.max(floor, f.headGround) - floor) * sr;
        }
        if (h <= floor) return h;
        double u = best / half;
        double cut = floor + (h - floor) * u * u * u;
        // The trough fades into the ground over the last stretch of the head: it ended in a wall of 30 blocks where the
        // plateau stood over the ground at the end of the axis (audit of aed8b0a2, seed 8675309 X8210 Z5000).
        double fade = 1 - smoothstep(HEAD_FADE, HEAD_END, t);
        return h - (h - cut) * fade;
    }
    /** The share of the length from which the trough fades out, and where it is gone. */
    public static final double HEAD_FADE = 0.82, HEAD_END = 1.0;
    static double smoothstep(double a, double b, double v) {
        double q = Math.clamp((v - a) / (b - a), 0, 1);
        return q * q * (3 - 2 * q);
    }
}
