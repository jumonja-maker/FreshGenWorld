package dev.freshgenerator.core;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;

/** Cliffed coasts (user request 08.12): where high land meets the open sea, the waves cut the foot of the slope back into a
 * cliff and leave a wave-cut platform (a shore platform, a bench) at the low-tide level in front of it, with rock pools in
 * its hollows; harder parts of the rock stand out of the platform as sea stacks (the Twelve Apostles, Etretat, the Old Man
 * of Hoy, the Faroe Islands). Scaled to the world: a bench 12-32 blocks wide a block or two under the water, from which the
 * floor drops to the sea floor, and 1-6 stacks of 2.5-6 blocks radius standing 9-31 blocks over the sea.
 * <p>Sites: at most one per CELL cell, at a point of a coast (the shore contour) whose land rises fast (CLIFF_NEAR 14 blocks
 * in, CLIFF_FAR 30 blocks in) in a zone that is neither frozen (an ice foot, no wave erosion) nor of the coral seas; the
 * coast is traced both ways like a reef (CoralReefs), every point checked on the real ground. The cliff line lies 8-22
 * blocks inland of the old shore (the coast cut back): seaward of it the land is cut down to the bench and a deeper floor
 * raised to it, so the high land behind stands as a cliff over the bench. Pure functions of the seed and the inputs,
 * memoized per cell. */
public final class SeaCliffs {
    public static final double SEA = 63;
    public static final int CELL = 384, TRIES = 24;
    public static final double CHANCE = 0.8, STEP = 8, COAST_BAND = 18;
    /** The cliff line lies RETREAT_MIN..+SPREAD blocks inland of the shore contour (the waves cut the coast back): the land
     * there at least CLIFF_TOP (a cliff of 5+ blocks over the bench) and CLIFF_TOP + 2 16 blocks farther in. */
    public static final double RETREAT_MIN = 8, RETREAT_SPREAD = 14, CLIFF_TOP = 67;
    /** Zones: no cliffs below FROZEN (ice foot) or from WARM (the coral seas build reefs instead). */
    public static final double FROZEN = -0.42, WARM = 0.38;
    /** The bench: its top under the sea, its width, the drop beyond it to the floor (blocks per block) down to FLOOR. */
    public static final double BENCH = SEA - 1.6, BENCH_MIN = 12, BENCH_SPREAD = 20, DROP = 2.4, FLOOR = -70;
    /** Rock pools: the bench dips by up to POOL blocks where its noise is high. */
    public static final double POOL = 1.6;
    /** The ends of a site sink under the floor over END_RUN blocks (no shelf beyond the cliffs). */
    public static final double END_RUN = 40;
    /** Stacks stand where the stretch is at least this far from fading out (share of END_RUN). */
    static final double STACK_END = 0.8;
    /** Coves and buttresses of the cliff line: amplitude and period (blocks). */
    static final double COVE = 4.5, COVE_PERIOD = 19;
    public static final double STACK_R_MIN = 2.5, STACK_R_SPREAD = 3.5, STACK_TOP_MIN = 9, STACK_TOP_SPREAD = 22;
    static final double REACH = (BENCH - FLOOR) / DROP;

    public record Stack(double x, double z, double r, double top, long key) {
        double reach() { return r * 1.4 + 2; }
    }
    /** The cliff line (xs, zs), its seaward normal reversed (nx, nz point inland), the bench width and the retreat of the
     * line from the old shore at each point. */
    public record Site(double[] xs, double[] zs, double[] nx, double[] nz, double[] width, double[] retreat, List<Stack> stacks,
                       double minX, double minZ, double maxX, double maxZ, long key) { }

    private final long seed;
    private final GradientNoise rough, pools;
    private final ConcurrentHashMap<Long, Object> cells = new ConcurrentHashMap<>();
    private static final Object NONE = new Object();
    private record Slot(int ci, int cj, Object v) { }
    private static final int SLOT_BITS = 6, SLOT_MASK = (1 << SLOT_BITS) - 1;
    private final AtomicReferenceArray<Slot> table = new AtomicReferenceArray<>(1 << (2 * SLOT_BITS));

    public SeaCliffs(long seed) {
        this.seed = seed ^ 0x636c69666673L;
        rough = new GradientNoise(this.seed ^ 0x11L);
        pools = new GradientNoise(this.seed ^ 0x12L);
    }
    private double unit(long a, long b) { return GradientNoise.unit(seed, a, b); }

    public Site site(int ci, int cj, Fjords.Inputs in) {
        int idx = (ci & SLOT_MASK) << SLOT_BITS | (cj & SLOT_MASK);
        Slot s = table.getAcquire(idx);
        if (s != null && s.ci == ci && s.cj == cj) return (Site) s.v;
        long key = (long) ci << 32 ^ (cj & 0xffffffffL);
        Object o = cells.get(key);
        if (o == null) {
            Site b = build(ci, cj, in);
            o = b == null ? NONE : b;
            cells.putIfAbsent(key, o);
            if (cells.size() > 4096) cells.clear();
        }
        Site v = o == NONE ? null : (Site) o;
        table.setRelease(idx, new Slot(ci, cj, v));
        return v;
    }

    /** The retreat of the cliff line at a point (blocks inland of the shore contour). */
    double retreat(double x, double z) { return RETREAT_MIN + RETREAT_SPREAD * (0.5 + 0.5 * rough.value(x / 70.0 + 31.7, z / 70.0 - 12.9)); }
    private boolean cliff(Fjords.Inputs in, double x, double z, double nx, double nz) {
        double r = retreat(x, z);
        double top = in.ground((int) Math.round(x + nx * r), (int) Math.round(z + nz * r));
        double behind = in.ground((int) Math.round(x + nx * (r + 16)), (int) Math.round(z + nz * (r + 16)));
        double sea = in.ground((int) Math.round(x - nx * 26), (int) Math.round(z - nz * 26));
        return top >= CLIFF_TOP && behind >= CLIFF_TOP + 2 && sea < SEA - 3;
    }

    private Site build(int ci, int cj, Fjords.Inputs in) {
        long k0 = GradientNoise.mix(seed ^ 0x53L ^ (ci * 0x9E3779B97F4A7C15L + cj * 0xC2B2AE3D27D4EB4FL));
        if (unit(k0, 1) >= CHANCE) return null;
        for (int t = 0; t < TRIES; t++) {
            int px = ci * CELL + 48 + (int) (unit(k0, 10 + t) * (CELL - 96));
            int pz = cj * CELL + 48 + (int) (unit(k0, 50 + t) * (CELL - 96));
            if (Math.abs(in.shore(px, pz)) > COAST_BAND) continue;
            double zone = in.zone(px, pz);
            if (zone < FROZEN || zone >= WARM) continue;
            double[] n = normal(in, px, pz);
            if (n == null) continue;
            // The start on the shore contour itself (the cliff line is measured from it).
            double sh = in.shore(px, pz), ox = px - n[0] * sh, oz = pz - n[1] * sh;
            if (!cliff(in, ox, oz, n[0], n[1])) continue;
            double half = 60 + 110 * unit(k0, 120 + t);
            List<double[]> left = trace(in, ox, oz, n, -1, half), right = trace(in, ox, oz, n, 1, half);
            List<double[]> coast = new ArrayList<>();
            for (int i = left.size() - 1; i > 0; i--) coast.add(left.get(i));
            coast.addAll(right);
            // The longest run of cliff points (a lower stretch of the coast ends the cliffs).
            List<double[]> best = null, run = new ArrayList<>();
            for (double[] c : coast) {
                if (cliff(in, c[0], c[1], c[2], c[3])) run.add(c);
                else { if (best == null || run.size() > best.size()) best = run; run = new ArrayList<>(); }
            }
            if (best == null || run.size() > best.size()) best = run;
            if (best.size() < 7) continue;
            int m = best.size();
            double[] xs = new double[m], zs = new double[m], nxs = new double[m], nzs = new double[m], ws = new double[m], rs = new double[m];
            double ax = Double.MAX_VALUE, az = Double.MAX_VALUE, bx = -Double.MAX_VALUE, bz = -Double.MAX_VALUE;
            for (int i = 0; i < m; i++) {
                double[] p = best.get(i);
                double r = retreat(p[0], p[1]);
                xs[i] = p[0] + p[2] * r; zs[i] = p[1] + p[3] * r; nxs[i] = p[2]; nzs[i] = p[3]; rs[i] = r;
                ws[i] = BENCH_MIN + BENCH_SPREAD * (0.5 + 0.5 * rough.value(i * STEP / 90.0 + ci * 3.7, cj * 2.3 + t));
                ax = Math.min(ax, p[0]); az = Math.min(az, p[1]); bx = Math.max(bx, p[0]); bz = Math.max(bz, p[1]);
            }
            // Stacks: on the bench or just beyond it, off the stretches of the cliff, each a little apart - never where the
            // cliffs fade out at the ends (a stack on the dry end of a cut stood as a spire on a quarry floor: audit of
            // 4970713a, seed -4756493632494684 X-5911 Z-2910).
            List<Stack> stacks = new ArrayList<>();
            int count = 1 + (int) (unit(k0, 200 + t) * 6), skip = (int) Math.ceil(STACK_END * END_RUN / STEP);
            for (int s = 0; s < count && m - 2 * skip > 0; s++) {
                int i = skip + (int) (unit(k0, 300 + s) * (m - 2 * skip));
                double off = 5 + (ws[i] + 4) * unit(k0, 400 + s), r = STACK_R_MIN + STACK_R_SPREAD * unit(k0, 500 + s);
                double sx = xs[i] - nxs[i] * off + nzs[i] * (unit(k0, 600 + s) - 0.5) * STEP, sz = zs[i] - nzs[i] * off - nxs[i] * (unit(k0, 600 + s) - 0.5) * STEP;
                // Not higher than the cliff behind it (a stack is what is left of the headland).
                double cliffTop = in.ground((int) Math.round(xs[i] + nxs[i] * 2), (int) Math.round(zs[i] + nzs[i] * 2));
                double top = Math.min(SEA + STACK_TOP_MIN + STACK_TOP_SPREAD * unit(k0, 700 + s), cliffTop - 3);
                if (top < SEA + 5) continue;
                boolean apart = true;
                for (Stack o : stacks) if (Math.hypot(o.x - sx, o.z - sz) < o.r + r + 4) { apart = false; break; }
                if (apart) stacks.add(new Stack(sx, sz, r, top, k0 + s));
            }
            double maxW = BENCH_MIN + BENCH_SPREAD;
            double pad = maxW + REACH + 4;
            return new Site(xs, zs, nxs, nzs, ws, rs, List.copyOf(stacks), ax - pad, az - pad, bx + pad, bz + pad, k0 + t);
        }
        return null;
    }
    private static double[] normal(Fjords.Inputs in, int x, int z) {
        double gx = in.shore(x + 16, z) - in.shore(x - 16, z), gz = in.shore(x, z + 16) - in.shore(x, z - 16);
        double g = Math.hypot(gx, gz);
        return g < 6 ? null : new double[]{gx / g, gz / g};
    }
    private static List<double[]> trace(Fjords.Inputs in, double x, double z, double[] n0, int dir, double half) {
        List<double[]> out = new ArrayList<>();
        double nx = n0[0], nz = n0[1];
        out.add(new double[]{x, z, nx, nz});
        for (double s = STEP; s <= half; s += STEP) {
            x += -nz * dir * STEP; z += nx * dir * STEP;
            double sh = in.shore((int) Math.round(x), (int) Math.round(z));
            if (Math.abs(sh) > 40) break;
            x -= nx * sh; z -= nz * sh;
            if (((int) (s / STEP)) % 3 == 0) {
                double[] n = normal(in, (int) Math.round(x), (int) Math.round(z));
                if (n == null || n[0] * nx + n[1] * nz < 0.64) break;
                nx = n[0]; nz = n[1];
            }
            out.add(new double[]{x, z, nx, nz});
        }
        return out;
    }

    /** The ground the waves leave at (x, z) - {target, weight, on bench}: the bench (with its rock pools) from the cliff line
     * out to its width, then the drop to the floor (null inland of the cliff line). Toward the ends of the stretch the cliff
     * line comes back to the old shore and the bench narrows to nothing: the cut is always the whole of it (the bench under
     * the water), only the raise of the deeper floor fades. A blend of the bench with the land at the ends left a dry shelf at
     * Y65-67 boxed by a straight back wall and a straight cross wall (audit of 4970713a, seed -4756493632494684 X-5925..-5895
     * Z-2920..-2870). */
    double[] bench(Site st, double x, double z) {
        double best = Double.MAX_VALUE; int bi = -1; double bu = 0, braw = 0, blen = 0;
        for (int i = 0; i + 1 < st.xs.length; i++) {
            double ax = st.xs[i], az = st.zs[i], ex = x - ax, ez = z - az;
            double lim = Math.sqrt(best) + STEP * 1.6;
            if (bi >= 0 && (Math.abs(ex) > lim || Math.abs(ez) > lim)) continue;
            double vx = st.xs[i + 1] - ax, vz = st.zs[i + 1] - az;
            double l2 = vx * vx + vz * vz, raw = l2 == 0 ? 0 : (ex * vx + ez * vz) / l2, u = Math.clamp(raw, 0, 1);
            double qx = ex - u * vx, qz = ez - u * vz, d2 = qx * qx + qz * qz;
            if (d2 < best) { best = d2; bi = i; bu = u; braw = raw; blen = Math.sqrt(l2); }
        }
        if (bi < 0) return null;
        double nx = st.nx[bi] + (st.nx[bi + 1] - st.nx[bi]) * bu, nz = st.nz[bi] + (st.nz[bi + 1] - st.nz[bi]) * bu;
        double qx = st.xs[bi] + (st.xs[bi + 1] - st.xs[bi]) * bu, qz = st.zs[bi] + (st.zs[bi + 1] - st.zs[bi]) * bu;
        // Seaward of the cliff line, ragged: coves and buttresses of COVE blocks over tens of blocks, notches of a block or
        // two (a line parallel to a straight coast stood as a straight wall of 13-30 blocks: audit of 4970713a, seed
        // -3397847150348720 X1681 Z-5393, seed 933550359201208 X3276..3303 Z6693).
        double out = -((x - qx) * nx + (z - qz) * nz) + COVE * rough.value(x / COVE_PERIOD + 211, z / COVE_PERIOD - 57)
                + 1.6 * rough.value(x / 6.0 + 400, z / 6.0);
        int last = st.xs.length - 2;
        if (bi == 0 && braw < 0 || bi == last && braw > 1) return null;     // beyond the ends: the coast as it was
        double along = (bi + bu) / (st.xs.length - 1), end = Math.min(1, Math.min(along, 1 - along) * st.xs.length * STEP / END_RUN);
        end = end * end * (3 - 2 * end);
        out -= (1 - end) * (st.retreat[bi] + (st.retreat[bi + 1] - st.retreat[bi]) * bu);
        if (out < 0) return null;
        double w = st.width[bi] + (st.width[bi + 1] - st.width[bi]) * bu;
        w *= (1 + 0.12 * rough.value(x / 23.0, z / 23.0)) * end;
        boolean onBench = out <= w;
        double target = onBench ? BENCH - POOL * Math.max(0, pools.value(x / 7.0, z / 7.0) - 0.25) / 0.75 + 0.3 * rough.value(x / 5.0, z / 5.0)
                : BENCH - (out - w) * DROP;
        return new double[]{target, onBench ? 1 : end, onBench ? 1 : 0};
    }
    /** The surface of a stack at (x, z): sheer sides, a rounded top; NEGATIVE_INFINITY off it. */
    static double stack(Stack k, double x, double z, GradientNoise rough) {
        double d = Math.hypot(x - k.x, z - k.z) / (k.r * (1 + 0.15 * rough.value(x / 4.0 + k.key % 97, z / 4.0)));
        if (d >= 1.25) return Double.NEGATIVE_INFINITY;
        if (d <= 1) return k.top - 2.5 * d * d * d * d + 0.4 * rough.value(x / 3.0, z / 3.0);
        // A skirt of fallen blocks at the foot.
        return BENCH + 1.2 - (d - 1) * 8;
    }

    /** The ground h at (x, z) with the cliffs cut back, the benches levelled and the stacks raised. On the bench the ground
     * is the bench whatever it was (the land seaward of the cliff line is cut down, a deeper floor raised); beyond it the
     * drop only raises; toward the ends of the stretch the change fades out along the coast. */
    public double apply(int x, int z, double h, Fjords.Inputs in) {
        double out = h, px = x + 0.5, pz = z + 0.5;
        int ci = Math.floorDiv(x, CELL), cj = Math.floorDiv(z, CELL);
        for (int a = ci - 1; a <= ci + 1; a++) for (int b = cj - 1; b <= cj + 1; b++) {
            Site st = site(a, b, in);
            if (st == null || px < st.minX || px > st.maxX || pz < st.minZ || pz > st.maxZ) continue;
            double[] bt = bench(st, px, pz);
            if (bt != null) {
                double target = bt[2] > 0 ? bt[0] : Math.max(out, bt[0]);
                out = out + (target - out) * bt[1];
            }
            for (Stack k : st.stacks) {
                if (Math.abs(px - k.x) > k.reach() || Math.abs(pz - k.z) > k.reach()) continue;
                double s = stack(k, px, pz, rough);
                if (s > out) out = s;
            }
        }
        return out;
    }
    /** The stack whose land (over the sea) holds (x, z), or null (the biomes of islands). */
    public Stack stackAt(int x, int z, Fjords.Inputs in) {
        int ci = Math.floorDiv(x, CELL), cj = Math.floorDiv(z, CELL);
        double px = x + 0.5, pz = z + 0.5;
        for (int a = ci - 1; a <= ci + 1; a++) for (int b = cj - 1; b <= cj + 1; b++) {
            Site st = site(a, b, in);
            if (st == null || px < st.minX || px > st.maxX || pz < st.minZ || pz > st.maxZ) continue;
            for (Stack k : st.stacks) if (Math.hypot(px - k.x, pz - k.z) < k.r * 1.05) return k;
        }
        return null;
    }
}
