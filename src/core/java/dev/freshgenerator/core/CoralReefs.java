package dev.freshgenerator.core;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;

/** Coral reefs and atolls of the warm seas (user request 04.12). Corals grow in the warm, clear, shallow water of the
 * tropics up to the low-tide level and no higher; their limestone builds:
 * <ul>
 * <li><b>Fringing reefs</b> along a warm coast: a reef flat a few blocks under the surface from the shore out to a crest
 * awash at the low tide, then a steep fore-reef down to the shelf; the crest is cut by spurs and grooves.</li>
 * <li><b>Barrier reefs</b> farther out (tens to two hundred blocks), with a deeper lagoon between the crest and the shore
 * (the Great Barrier Reef, New Caledonia).</li>
 * <li><b>Atolls</b> in the open warm sea: a ring of reef round a lagoon over a volcano that sank (Darwin 1842; Bikini,
 * the Maldives) - low sandy islets (motu) on parts of the ring, passes through it into the lagoon, a lagoon floor with
 * patch reefs, a steep outer slope down to the deep floor.</li></ul>
 * Sites: reefs follow a stretch of a warm coast traced along the shore contour (points every STEP blocks re-projected on
 * it), each point validated on the real ground (a shelf under the sea); an atoll stands in a cell of its own, far from
 * land. Pure functions of the seed and of the inputs; only raises the ground; nothing but the motu rises above the sea. */
public final class CoralReefs {
    public static final double SEA = 63;
    /** Warm sea: zone temperature from WARM (reefs), atolls from ATOLL_WARM. */
    public static final double WARM = 0.38, ATOLL_WARM = 0.42;
    // ---- reefs ---------------------------------------------------------------------------------------------------------
    public static final int REEF_CELL = 640, REEF_TRIES = 16;
    public static final double REEF_CHANCE = 0.6, STEP = 10, COAST_BAND = 20;
    /** Crest under the sea (top water block 62: the crest stands at 60-61), its half width, the reef flat behind it. */
    public static final double CREST = SEA - 2.2, CREST_HALF = 4.5, FLAT = SEA - 4.5;
    /** Shelf a reef stands on: ground SEA - REEF_DEEPEST .. SEA - 2 under the crest. */
    public static final double REEF_DEEPEST = 26, FORE_SLOPE = 1.3;
    /** Below the shelf a reef stands on, the fore-reef drops on (a drop-off) at DEEP_SLOPE down to DEEP_FLOOR: the frame of a
     * reef reaches that far, so a deep floor beside a reef is never cut by the frame into a wall (audit c3dd6c0b, 34). */
    public static final double DEEP_SLOPE = 2.0, DEEP_FLOOR = -70;
    /** The ends of a reef sink under the shelf (END_SINK over the last END_RUN blocks of the line) and keep sinking beyond
     * the last point: a reef never leaves a flat shelf at SEA - REEF_DEEPEST over deeper ground (audit c3dd6c0b, 34). */
    public static final double END_SINK = 30, END_RUN = 60;
    static final double REACH = (CREST - (SEA - REEF_DEEPEST)) / FORE_SLOPE + (SEA - REEF_DEEPEST - DEEP_FLOOR) / DEEP_SLOPE;
    // ---- atolls --------------------------------------------------------------------------------------------------------
    public static final int ATOLL_CELL = 1280;
    public static final double ATOLL_CHANCE = 0.55, RING_MIN = 40, RING_SPREAD = 55, WIDTH_MIN = 13, WIDTH_SPREAD = 11;
    /** Lagoon floor, rim of the ring awash, motu tops. */
    public static final double LAGOON = SEA - 9, RIM = SEA - 1.6, MOTU = SEA + 1.4, PASS = SEA - 5;
    /** Highest the ground of an atoll's foot may be (open sea) and its outer slope. */
    public static final double ATOLL_FLOOR_MAX = SEA - 22, OUTER_SLOPE = 1.25;

    public record Reef(double[] xs, double[] zs, double[] nx, double[] nz, double minX, double minZ, double maxX, double maxZ,
                       double distance, boolean barrier, long key) { }
    public record Atoll(double x, double z, double ring, double width, double p1, double p2, double p3, double[] passes, double passHalf,
                        double motuPhase, double motuShare, long key) {
        double outline(double theta) { return 1 + 0.12 * Math.cos(2 * theta + p1) + 0.07 * Math.cos(3 * theta + p2) + 0.04 * Math.cos(5 * theta + p3); }
        double reach() { return (ring + width) * 1.25 + (RIM - (SEA - 120)) / OUTER_SLOPE; }
    }

    private final long seed;
    private final GradientNoise rough, groove;
    private final ConcurrentHashMap<Long, Object> reefCells = new ConcurrentHashMap<>(), atollCells = new ConcurrentHashMap<>();
    private static final Object NONE = new Object();
    private record Slot(int ci, int cj, Object v) { }
    private static final int SLOT_BITS = 6, SLOT_MASK = (1 << SLOT_BITS) - 1;
    private final AtomicReferenceArray<Slot> reefTable = new AtomicReferenceArray<>(1 << (2 * SLOT_BITS)),
            atollTable = new AtomicReferenceArray<>(1 << (2 * SLOT_BITS));

    public CoralReefs(long seed) {
        this.seed = seed ^ 0x636f72616cL;
        rough = new GradientNoise(this.seed ^ 0x5L);
        groove = new GradientNoise(this.seed ^ 0x6L);
    }
    private double unit(long a, long b) { return GradientNoise.unit(seed, a, b); }

    public Reef reef(int ci, int cj, Fjords.Inputs in) {
        int idx = (ci & SLOT_MASK) << SLOT_BITS | (cj & SLOT_MASK);
        Slot s = reefTable.getAcquire(idx);
        if (s != null && s.ci == ci && s.cj == cj) return (Reef) s.v;
        long key = (long) ci << 32 ^ (cj & 0xffffffffL);
        Object o = reefCells.get(key);
        if (o == null) {
            Reef f = buildReef(ci, cj, in);
            o = f == null ? NONE : f;
            reefCells.putIfAbsent(key, o);
            if (reefCells.size() > 4096) reefCells.clear();
        }
        Reef v = o == NONE ? null : (Reef) o;
        reefTable.setRelease(idx, new Slot(ci, cj, v));
        return v;
    }
    public Atoll atoll(int ci, int cj, Fjords.Inputs in) {
        int idx = (ci & SLOT_MASK) << SLOT_BITS | (cj & SLOT_MASK);
        Slot s = atollTable.getAcquire(idx);
        if (s != null && s.ci == ci && s.cj == cj) return (Atoll) s.v;
        long key = (long) ci << 32 ^ (cj & 0xffffffffL);
        Object o = atollCells.get(key);
        if (o == null) {
            Atoll f = buildAtoll(ci, cj, in);
            o = f == null ? NONE : f;
            atollCells.putIfAbsent(key, o);
            if (atollCells.size() > 4096) atollCells.clear();
        }
        Atoll v = o == NONE ? null : (Atoll) o;
        atollTable.setRelease(idx, new Slot(ci, cj, v));
        return v;
    }

    // ---- reefs ---------------------------------------------------------------------------------------------------------
    private Reef buildReef(int ci, int cj, Fjords.Inputs in) {
        long k0 = GradientNoise.mix(seed ^ 0x52L ^ (ci * 0x9E3779B97F4A7C15L + cj * 0xC2B2AE3D27D4EB4FL));
        if (unit(k0, 1) >= REEF_CHANCE) return null;
        for (int t = 0; t < REEF_TRIES; t++) {
            int px = ci * REEF_CELL + 64 + (int) (unit(k0, 10 + t) * (REEF_CELL - 128));
            int pz = cj * REEF_CELL + 64 + (int) (unit(k0, 50 + t) * (REEF_CELL - 128));
            if (Math.abs(in.shore(px, pz)) > COAST_BAND || in.zone(px, pz) < WARM) continue;
            double[] n = normal(in, px, pz);
            if (n == null) continue;
            boolean barrier = unit(k0, 100 + t) < 0.35;
            double dist = barrier ? 70 + 110 * unit(k0, 110 + t) : 16 + 26 * unit(k0, 110 + t);
            double half = 160 + 260 * unit(k0, 120 + t);
            // Trace the coast both ways from the point, re-projecting every step on the shore contour.
            List<double[]> left = trace(in, px, pz, n, -1, half), right = trace(in, px, pz, n, 1, half);
            List<double[]> coast = new ArrayList<>();
            for (int i = left.size() - 1; i > 0; i--) coast.add(left.get(i));
            coast.addAll(right);
            if (coast.size() < 12) continue;
            // The reef line: offshore of each coast point, kept where the shelf under it is shallow and warm.
            List<double[]> pts = new ArrayList<>();
            List<List<double[]>> runs = new ArrayList<>();
            for (int i = 0; i < coast.size(); i++) {
                double[] c = coast.get(i);
                double d = dist * (1 + 0.25 * groove.value(i * STEP / 140.0 + ci * 3.3, cj * 2.9 + t));
                double rx = c[0] - c[2] * d, rz = c[1] - c[3] * d;
                int ix = (int) Math.round(rx), iz = (int) Math.round(rz);
                double g = in.ground(ix, iz);
                boolean ok = g < CREST - 0.5 && g > SEA - REEF_DEEPEST && in.shore(ix, iz) < -6 && in.zone(ix, iz) >= WARM - 0.03;
                if (ok) pts.add(new double[]{rx, rz, c[2], c[3]});
                else if (!pts.isEmpty()) { runs.add(pts); pts = new ArrayList<>(); }
            }
            if (!pts.isEmpty()) runs.add(pts);
            // The longest run (a reef of one stretch; gaps are channels through it).
            List<double[]> best = null;
            for (List<double[]> r : runs) if (best == null || r.size() > best.size()) best = r;
            if (best == null || best.size() < 10) continue;
            int m = best.size();
            double[] xs = new double[m], zs = new double[m], nxs = new double[m], nzs = new double[m];
            double ax = Double.MAX_VALUE, az = Double.MAX_VALUE, bx = -Double.MAX_VALUE, bz = -Double.MAX_VALUE;
            for (int i = 0; i < m; i++) {
                double[] p = best.get(i);
                xs[i] = p[0]; zs[i] = p[1]; nxs[i] = p[2]; nzs[i] = p[3];
                ax = Math.min(ax, p[0]); az = Math.min(az, p[1]); bx = Math.max(bx, p[0]); bz = Math.max(bz, p[1]);
            }
            double pad = Math.max(barrier ? 30 : dist + 10, REACH) + CREST_HALF * 1.2 + 1;
            return new Reef(xs, zs, nxs, nzs, ax - pad, az - pad, bx + pad, bz + pad, dist, barrier, k0 + t);
        }
        return null;
    }
    /** Unit normal of the shore contour at a point, pointing inland, or null. */
    private static double[] normal(Fjords.Inputs in, int x, int z) {
        double gx = in.shore(x + 16, z) - in.shore(x - 16, z), gz = in.shore(x, z + 16) - in.shore(x, z - 16);
        double g = Math.hypot(gx, gz);
        return g < 6 ? null : new double[]{gx / g, gz / g};
    }
    /** Coast points from (x, z) along the contour in one direction: {x, z, inland normal x, z}, the first is the start. */
    private static List<double[]> trace(Fjords.Inputs in, double x, double z, double[] n0, int dir, double half) {
        List<double[]> out = new ArrayList<>();
        double nx = n0[0], nz = n0[1];
        out.add(new double[]{x, z, nx, nz});
        for (double s = STEP; s <= half; s += STEP) {
            x += -nz * dir * STEP; z += nx * dir * STEP;
            double sh = in.shore((int) Math.round(x), (int) Math.round(z));
            if (Math.abs(sh) > 40) break;                       // the contour ran off (a headland, a strait)
            x -= nx * sh; z -= nz * sh;
            if (((int) (s / STEP)) % 3 == 0) {
                double[] n = normal(in, (int) Math.round(x), (int) Math.round(z));
                if (n == null) break;
                // Turn smoothly: never more than 50 degrees between updates.
                if (n[0] * nx + n[1] * nz < 0.64) break;
                nx = n[0]; nz = n[1];
            }
            out.add(new double[]{x, z, nx, nz});
        }
        return out;
    }

    /** The surface of a reef at (x, z): NEGATIVE_INFINITY off it. */
    double surface(Reef r, double x, double z) {
        double best = Double.MAX_VALUE; int bi = -1; double bu = 0, braw = 0, blen = 0;
        for (int i = 0; i + 1 < r.xs.length; i++) {
            double ax = r.xs[i], az = r.zs[i], ex = x - ax, ez = z - az;
            double lim = Math.sqrt(best) + STEP * 1.6;
            if (bi >= 0 && (Math.abs(ex) > lim || Math.abs(ez) > lim)) continue;
            double vx = r.xs[i + 1] - ax, vz = r.zs[i + 1] - az;
            double l2 = vx * vx + vz * vz, raw = l2 == 0 ? 0 : (ex * vx + ez * vz) / l2, u = Math.clamp(raw, 0, 1);
            double qx = ex - u * vx, qz = ez - u * vz, d2 = qx * qx + qz * qz;
            if (d2 < best) { best = d2; bi = i; bu = u; braw = raw; blen = Math.sqrt(l2); }
        }
        if (bi < 0) return Double.NEGATIVE_INFINITY;
        best = Math.sqrt(best);
        // How far the point lies beyond an end of the line (0 beside it).
        int last = r.xs.length - 2;
        double beyond = bi == 0 && braw < 0 ? -braw * blen : bi == last && braw > 1 ? (braw - 1) * blen : 0;
        double nx = r.nx[bi] + (r.nx[bi + 1] - r.nx[bi]) * bu, nz = r.nz[bi] + (r.nz[bi + 1] - r.nz[bi]) * bu;
        double qx = r.xs[bi] + (r.xs[bi + 1] - r.xs[bi]) * bu, qz = r.zs[bi] + (r.zs[bi + 1] - r.zs[bi]) * bu;
        double side = (x - qx) * nx + (z - qz) * nz;           // > 0 toward the shore
        // The ends of the reef sink into the shelf and on under it.
        double along = (bi + bu) / (r.xs.length - 1), end = Math.min(1, Math.min(along, 1 - along) * r.xs.length * STEP / END_RUN);
        // Spurs and grooves across the crest: the crest dips into grooves 2-3 blocks deep.
        double g = groove.value(x / 7.0, z / 7.0), crest = CREST - 0.6 * rough.value(x / 9.0, z / 9.0) - (g > 0.25 ? 2.5 * (g - 0.25) : 0);
        double half = CREST_HALF * (0.8 + 0.4 * rough.value(x / 31.0 + 50, z / 31.0));
        double s;
        if (best <= half) s = crest;
        else if (side < 0) {                                                       // fore-reef: steep down to the shelf
            s = crest - (best - half) * FORE_SLOPE;
            double shelf = SEA - REEF_DEEPEST;
            if (s < shelf) s = shelf - (shelf - s) * (DEEP_SLOPE / FORE_SLOPE);   // and a drop-off below it
        }
        else if (!r.barrier) s = side <= r.distance + 6 ? FLAT + 0.8 * rough.value(x / 6.0, z / 6.0) : Double.NEGATIVE_INFINITY;   // the reef flat to the shore
        else s = crest - (best - half) * 0.6;                                        // back-reef of a barrier: into the lagoon
        return s - (1 - end) * END_SINK - beyond * FORE_SLOPE;
    }
    /** The zone of a reef at (x, z): the crest (1, corals cover it), the reef flat behind it (2), the upper fore-reef (3),
     * or none (0). */
    public int reefZone(int x, int z, Fjords.Inputs in) {
        int ci = Math.floorDiv(x, REEF_CELL), cj = Math.floorDiv(z, REEF_CELL);
        for (int a = ci - 1; a <= ci + 1; a++) for (int b = cj - 1; b <= cj + 1; b++) {
            Reef r = reef(a, b, in);
            if (r == null || x < r.minX || x > r.maxX || z < r.minZ || z > r.maxZ) continue;
            double s = surface(r, x + 0.5, z + 0.5);
            if (s >= CREST - 1.3) return 1;
            if (s >= FLAT - 1.2) return 2;
            if (s >= CREST - 7) return 3;
        }
        return 0;
    }

    // ---- atolls --------------------------------------------------------------------------------------------------------
    private Atoll buildAtoll(int ci, int cj, Fjords.Inputs in) {
        long h = GradientNoise.mix(seed ^ 0x41L ^ (ci * 0x9E3779B97F4A7C15L + cj * 0xC2B2AE3D27D4EB4FL));
        if (unit(h, 1) >= ATOLL_CHANCE) return null;
        double ring = RING_MIN + RING_SPREAD * unit(h, 2), width = WIDTH_MIN + WIDTH_SPREAD * unit(h, 3);
        double margin = (ring + width) * 1.3 + 90;
        double x = ci * ATOLL_CELL + margin + unit(h, 4) * (ATOLL_CELL - 2 * margin), z = cj * ATOLL_CELL + margin + unit(h, 5) * (ATOLL_CELL - 2 * margin);
        int ix = (int) Math.round(x), iz = (int) Math.round(z);
        if (in.zone(ix, iz) < ATOLL_WARM || in.shore(ix, iz) > -160) return null;
        // Open sea under the whole edifice and round it.
        for (int k = 0; k < 12; k++) {
            double a = k * Math.PI / 6;
            for (double rr : new double[]{0, 0.6, 1.0, 1.6}) {
                double g = in.ground((int) Math.round(x + Math.cos(a) * (ring + width) * rr), (int) Math.round(z + Math.sin(a) * (ring + width) * rr));
                if (g > ATOLL_FLOOR_MAX) return null;
            }
        }
        int np = 1 + (int) (unit(h, 6) * 3);
        double[] passes = new double[np];
        for (int k = 0; k < np; k++) passes[k] = unit(h, 20 + k) * 2 * Math.PI;
        return new Atoll(x, z, ring, width, unit(h, 7) * 6.283, unit(h, 8) * 6.283, unit(h, 9) * 6.283, passes, 0.13 + 0.06 * unit(h, 10),
                unit(h, 11) * 6.283, 0.35 + 0.25 * unit(h, 12), h);
    }
    /** The surface of an atoll at (x, z), NEGATIVE_INFINITY beyond its foot. */
    double surface(Atoll a, double x, double z) {
        double dx = x - a.x, dz = z - a.z, theta = Math.atan2(dz, dx), o = a.outline(theta);
        double d = Math.hypot(dx, dz), ring = a.ring * o, half = a.width * 0.5 * (0.85 + 0.3 * rough.value(Math.cos(theta) * 2 + 7.7, Math.sin(theta) * 2 - 3.1));   // periodic in the angle (a seam at +-pi: audit K8)
        double off = d - ring;                                    // < 0 inside
        // The motu: islets on parts of the ring (a slow function of the angle), never in a pass.
        double pass = 0;
        for (double p : a.passes) {
            double dt = Math.abs(Math.atan2(Math.sin(theta - p), Math.cos(theta - p)));
            pass = Math.max(pass, 1 - smooth(a.passHalf * 0.6, a.passHalf, dt));
        }
        double motu = smooth(1 - a.motuShare - 0.08, 1 - a.motuShare + 0.08, 0.5 + 0.5 * Math.sin(3 * theta + a.motuPhase + 0.8 * Math.sin(7 * theta + a.motuPhase)));
        double top = RIM + (MOTU - RIM) * motu * (1 - pass) + 0.5 * rough.value(x / 6.0, z / 6.0);
        top = top + (PASS - top) * pass;
        if (Math.abs(off) <= half) {
            double q = Math.abs(off) / half;
            // Islets round over the ring; the reef rim beside them stays awash.
            return top - (top > SEA ? (top - RIM) * q * q : 0.4 * q * q);
        }
        if (off < 0) {
            // The lagoon: a sandy floor sloping from the ring, with patch reefs.
            double in = -off - half;
            double floor = LAGOON + (RIM - 1.5 - LAGOON) * Math.exp(-in / 9.0);
            double patch = groove.value(x / 11.0, z / 11.0);
            if (patch > 0.45) floor = Math.max(floor, Math.min(SEA - 2.5, floor + (patch - 0.45) * 18));
            return floor + 0.5 * rough.value(x / 8.0, z / 8.0);
        }
        // The outer slope.
        return top - 0.4 - (off - half) * OUTER_SLOPE;
    }
    /** The atoll at (x, z): 1 on a motu (land over the sea), 2 on the reef of the ring, 3 in the lagoon, 0 elsewhere. */
    public int atollZone(int x, int z, Fjords.Inputs in) {
        Atoll a = atoll(Math.floorDiv(x, ATOLL_CELL), Math.floorDiv(z, ATOLL_CELL), in);
        if (a == null) return 0;
        double px = x + 0.5, pz = z + 0.5, d = Math.hypot(px - a.x, pz - a.z);
        if (d > (a.ring + a.width) * 1.3) return 0;
        double s = surface(a, px, pz);
        double ring = a.ring * a.outline(Math.atan2(pz - a.z, px - a.x));
        if (s > SEA) return 1;
        if (Math.abs(d - ring) <= a.width * 0.65) return 2;
        return d < ring ? 3 : 0;
    }

    /** The ground h at (x, z) with the reefs and atolls raised in (never lower than h). */
    public double apply(int x, int z, double h, Fjords.Inputs in) {
        if (h >= SEA) return h;
        double out = h, px = x + 0.5, pz = z + 0.5;
        Atoll a = atoll(Math.floorDiv(x, ATOLL_CELL), Math.floorDiv(z, ATOLL_CELL), in);
        if (a != null && Math.abs(px - a.x) < a.reach() && Math.abs(pz - a.z) < a.reach()) out = Math.max(out, surface(a, px, pz));
        int ci = Math.floorDiv(x, REEF_CELL), cj = Math.floorDiv(z, REEF_CELL);
        for (int i = ci - 1; i <= ci + 1; i++) for (int j = cj - 1; j <= cj + 1; j++) {
            Reef r = reef(i, j, in);
            if (r == null || px < r.minX || px > r.maxX || pz < r.minZ || pz > r.maxZ) continue;
            double s = surface(r, px, pz);
            // A reef never builds above its crest (the sea level): no land from a reef.
            if (s > out) out = Math.min(Math.max(out, s), CREST + 0.6);
        }
        return out;
    }

    static double smooth(double a, double b, double v) {
        double t = Math.clamp((v - a) / (b - a), 0, 1);
        return t * t * (3 - 2 * t);
    }
}
