package dev.freshgenerator.core.hydro;

import java.util.ArrayList;
import java.util.List;

/** The mouth of a river into the sea (user request 04.12):
 * <ul>
 * <li>a <b>delta</b> on a low flat coast - the river splits some hundred blocks before the sea into distributaries that fan
 * out over the coastal plain and reach the sea each by its own mouth (the Nile, the Mississippi, the Lena): channels of
 * the river's water level between low islands;</li>
 * <li>an <b>estuary</b> on a higher coast - the last stretch of the river widens into a funnel toward the sea, its bed
 * deepening, its banks gentle mudflats (the Thames, the Gironde, the Saint Lawrence).</li></ul>
 * Built for the last reach of a wet river at least MIN_WIDTH wide (HydroReach.end INTO_SEA) from the river's main stem
 * upstream and the ground before the rivers round it (BaseTerrain); a pure function of the model. The channels carry the
 * river's own level, as the main stem does down to the coast; on the sea side the native sea takes over. */
public final class HydroMouth {
    public static final double MIN_WIDTH = 4, DELTA_LOW = 67.5, ESTUARY_HIGH = 64;
    static final double STEP = 8;
    public final boolean delta;
    /** Water level of the channels (the river's at the apex). */
    public final int level;
    /** Channel polylines (points every STEP blocks) with their half width at each point; the first point of a delta's
     * distributaries is the apex on the river. For an estuary one polyline: the main stem from the head to the mouth. */
    final double[][] xs, zs, half;
    public final double minX, minZ, maxX, maxZ;

    /** Box of each channel with its banks (a column far from a channel skips its points). */
    final double[] cMinX, cMinZ, cMaxX, cMaxZ;
    private HydroMouth(boolean delta, int level, double[][] xs, double[][] zs, double[][] half) {
        this.delta = delta; this.level = level; this.xs = xs; this.zs = zs; this.half = half;
        cMinX = new double[xs.length]; cMinZ = new double[xs.length]; cMaxX = new double[xs.length]; cMaxZ = new double[xs.length];
        for (int c = 0; c < xs.length; c++) {
            double ax = Double.MAX_VALUE, az = Double.MAX_VALUE, bx = -Double.MAX_VALUE, bz = -Double.MAX_VALUE;
            for (int i = 0; i < xs[c].length; i++) {
                double pad = half[c][i] + (delta ? 0 : BANK_REACH) + 2;
                ax = Math.min(ax, xs[c][i] - pad); bx = Math.max(bx, xs[c][i] + pad);
                az = Math.min(az, zs[c][i] - pad); bz = Math.max(bz, zs[c][i] + pad);
            }
            cMinX[c] = ax; cMinZ[c] = az; cMaxX[c] = bx; cMaxZ[c] = bz;
        }
        double ax = Double.MAX_VALUE, az = Double.MAX_VALUE, bx = -Double.MAX_VALUE, bz = -Double.MAX_VALUE;
        for (int c = 0; c < xs.length; c++) for (int i = 0; i < xs[c].length; i++) {
            double pad = half[c][i] + (delta ? 0 : BANK_REACH) + 20;
            ax = Math.min(ax, xs[c][i] - pad); bx = Math.max(bx, xs[c][i] + pad);
            az = Math.min(az, zs[c][i] - pad); bz = Math.max(bz, zs[c][i] + pad);
        }
        minX = ax; minZ = az; maxX = bx; maxZ = bz;
    }
    public boolean intersects(int x0, int z0, int x1, int z1) { return x1 >= minX && x0 <= maxX && z1 >= minZ && z0 <= maxZ; }
    boolean inBox(int x, int z) { return x >= minX && x <= maxX && z >= minZ && z <= maxZ; }
    /** Estuary banks: mudflats rising from the water's edge (a block over the level, then BANK_SLOPE per block and steeper
     * farther out) for BANK_REACH blocks, where they meet the natural ground. */
    static final double BANK_REACH = 48, BANK_SLOPE = 0.25, BANK_CURVE = 0.012;

    /** The main stem upstream of the last reach: points every STEP blocks from the mouth up, {x, z, half width} each. */
    static List<double[]> stem(HydroModel m, HydroReach last, double length) {
        List<double[]> out = new ArrayList<>();
        HydroReach cur = last;
        double s = 0;
        while (cur != null && s < length) {
            for (double a = cur.length; a >= 0 && s < length; a -= STEP, s += STEP) {
                double[] p = cur.pointAt(a);
                out.add(new double[]{p[0], p[1], cur.width(a) / 2, cur.waterLevel(m, a)});
            }
            HydroReach up = null;
            for (Object d : m.donors(cur.from))
                if (d instanceof Long dk && m.channel(dk) == 2) {
                    HydroReach r = m.reach(dk);
                    if (r != null && r.wet && r.mainstem && r.to == cur.from) { up = r; break; }
                }
            cur = up;
        }
        return out;
    }

    /** The mouth of a reach into the sea, or null. */
    static HydroMouth build(HydroModel m, HydroReach last) {
        if (!last.wet || last.end != HydroReach.INTO_SEA) return null;
        double w = last.width(last.length);
        if (w < MIN_WIDTH) return null;
        HydroClimate.Setting set = m.setting(last.from);
        long h = HydroModel.hash(last.widthSeed ^ 0x6D6F757468L, HydroModel.ni(last.from), HydroModel.nj(last.from));
        double u = (h >>> 11) * 0x1.0p-53;
        if (u >= CHANCE) return null;
        List<double[]> stem = stem(m, last, 320);
        if (stem.size() < 14) return null;
        // The coast at the mouth: where the stem first stands over the sea ground (the mouth point lies a little out).
        int coast = 0;
        while (coast < stem.size() && m.terrain.at(stem.get(coast)[0], stem.get(coast)[1]) < HydroModel.SEA_LEVEL) coast++;
        if (coast >= stem.size() - 12) return null;
        double[] mouth = stem.get(coast);
        // The river's level near the coast: one level for the channels.
        int level = (int) stem.get(Math.min(stem.size() - 1, coast + 2))[3];
        // At most the sea level: a river at 64 at its mouth made channels two blocks over the sea (audit of aed8b0a2 K1).
        if (level == HydroModel.NO_WATER || level > HydroModel.SEA_LEVEL) return null;
        // Low ground round the lower course (a delta plain) or high banks (an estuary).
        double lowShare = 0, n = 0, banks = 0, bn = 0;
        for (int i = coast; i < Math.min(stem.size(), coast + 24); i += 2) {
            double[] p = stem.get(i), q = stem.get(Math.min(stem.size() - 1, i + 1));
            double tx = q[0] - p[0], tz = q[1] - p[1], tl = Math.max(1e-6, Math.hypot(tx, tz));
            double nx = -tz / tl, nz = tx / tl;
            for (double off : new double[]{30, 70, 120}) for (int sd = -1; sd <= 1; sd += 2) {
                double g = m.terrain.at(p[0] + nx * off * sd, p[1] + nz * off * sd);
                if (g >= HydroModel.SEA_LEVEL) { n++; if (g <= DELTA_LOW) lowShare++; }
                if (off == 30) { banks += g; bn++; }
            }
        }
        if (n < 8) return null;
        lowShare /= n; banks /= Math.max(1, bn);
        if (lowShare >= 0.8 && set != HydroClimate.Setting.ALPINE) return delta(m, stem, coast, level, w, h);
        // Elsewhere the drowned valley of the river: a funnel (its banks over the plain round it).
        if (banks >= ESTUARY_HIGH && lowShare < 0.8) return estuary(m, stem, coast, level, w, h);
        return null;
    }
    static final double CHANCE = 0.85;

    private static double unit(long h, int k) { return (HydroModel.hash(h, k, 0x6D) >>> 11) * 0x1.0p-53; }

    private static HydroMouth delta(HydroModel m, List<double[]> stem, int coast, int level, double w, long h) {
        // Apex 120-220 blocks up the stem from the coast; distributaries fan out from it to the sea.
        double apexDist = Math.min(120 + 100 * unit(h, 1), (stem.size() - coast - 2) * STEP);
        int ai = coast + (int) (apexDist / STEP);
        // The apex where the river runs at the channels' level (a branch from a higher stretch fell a block into them: K2).
        while (ai > coast + 6 && stem.get(ai)[3] != level) ai--;
        if (stem.get(ai)[3] != level) return null;
        double[] a = stem.get(ai), mo = stem.get(coast);
        double dx = mo[0] - a[0], dz = mo[1] - a[1], dl = Math.hypot(dx, dz);
        if (dl < 60) return null;
        dx /= dl; dz /= dl;
        double tx = -dz, tz = dx;
        int count = 2 + (int) (unit(h, 2) * 3);
        List<double[][]> chans = new ArrayList<>();
        double flip = unit(h, 5) < 0.5 ? 1 : -1;
        for (int k = 0; k < count; k++) {
            // Ends spread along the coast on both sides of the main mouth, not on it, farther out for the later ones.
            double side = flip * (k % 2 == 0 ? 1 : -1) * (0.4 + 0.3 * k + 0.2 * unit(h, 10 + k)) * dl * 0.75;
            double ex = mo[0] + tx * side + dx * 18, ez = mo[1] + tz * side + dz * 18;
            // Each distributary splits off at a point of its own down the stem (a branching, not a fan from one point).
            int si = Math.max(coast + 4, ai - k * (3 + (int) (unit(h, 20 + k) * 4)));
            double[] sp = stem.get(si);
            double ctrlAlong = 0.38 + 0.22 * unit(h, 25 + k);
            double ctrlSide = 0.20 + 0.22 * unit(h, 28 + k);
            double cx = sp[0] + (ex - sp[0]) * ctrlAlong + tx * side * ctrlSide, cz = sp[1] + (ez - sp[1]) * ctrlAlong + tz * side * ctrlSide;
            double len = Math.hypot(ex - sp[0], ez - sp[1]);
            int pts = Math.max(6, (int) Math.ceil(len / STEP));
            double[] px = new double[pts + 1], pz = new double[pts + 1], ph = new double[pts + 1];
            boolean ok = true;
            double hw0 = Math.max(1.5, w * (0.25 + 0.15 * unit(h, 30 + k)));
            double absSide = Math.abs(side), sideSign = Math.signum(side);
            double f1 = 1.6 + unit(h, 40 + k) * 1.4, p1 = unit(h, 50 + k) * 6.283185;
            double a1 = Math.min(absSide * 0.26, 6.0 + 5.0 * unit(h, 60 + k));
            double f2 = 3.2 + unit(h, 70 + k) * 2.0, p2 = unit(h, 80 + k) * 6.283185;
            double a2 = Math.min(absSide * 0.09, 2.0 + 2.0 * unit(h, 90 + k));
            double wp = unit(h, 100 + k) * 6.283185;
            for (int i = 0; i <= pts && ok; i++) {
                double t = i / (double) pts, it = 1 - t;
                double bx = it * it * sp[0] + 2 * it * t * cx + t * t * ex, bz = it * it * sp[1] + 2 * it * t * cz + t * t * ez;
                // Two-harmonic organic meander with smooth bifurcation onset and strict half-plane bound
                // so distributaries form curved bars and lobes without ever looping back across the main stem.
                double s = Math.sin(Math.PI * t);
                double env = s * Math.sqrt(Math.max(0, s));
                double wob = (Math.sin(t * Math.PI * f1 + p1) * a1 + Math.sin(t * Math.PI * f2 + p2) * a2) * env;
                double bLat = ((bx - sp[0]) * tx + (bz - sp[1]) * tz) * sideSign;
                double maxBack = Math.max(0, bLat) * 0.70;
                if (wob * sideSign < -maxBack) wob = -sideSign * maxBack;
                px[i] = bx + tx * wob; pz[i] = bz + tz * wob;
                double swell = 1 + 0.20 * Math.sin(t * Math.PI * 3.5 + wp) * env;
                ph[i] = Math.max(1.4, hw0 * (0.9 + 0.55 * t) * swell);
                double g = m.terrain.at(px[i], pz[i]);
                if (i > 1 && g > DELTA_LOW + 1.5) ok = false;          // no hill in the way: a delta plain only
            }
            if (!ok || m.terrain.at(px[pts], pz[pts]) >= HydroModel.SEA_LEVEL - 0.5) continue;
            chans.add(new double[][]{px, pz, ph});
        }
        if (chans.isEmpty()) return null;
        double[][] xs = new double[chans.size()][], zs = new double[chans.size()][], hs = new double[chans.size()][];
        for (int c = 0; c < chans.size(); c++) { xs[c] = chans.get(c)[0]; zs[c] = chans.get(c)[1]; hs[c] = chans.get(c)[2]; }
        return new HydroMouth(true, level, xs, zs, hs);
    }

    private static HydroMouth estuary(HydroModel m, List<double[]> stem, int coast, int level, double w, long h) {
        double length = 110 + 110 * unit(h, 3), mouthW = w * (3 + 2 * unit(h, 4));
        int last = Math.min(stem.size() - 1, coast + (int) (length / STEP));
        // From the sea a little beyond the coast up to the head.
        int first = Math.max(0, coast - 3);
        int n = last - first + 1;
        double[] px = new double[n], pz = new double[n], ph = new double[n];
        for (int i = 0; i < n; i++) {
            double[] p = stem.get(last - i);                     // head first
            px[i] = p[0]; pz[i] = p[1];
            // Widening toward the sea: 0 at the head, 1 at the seaward end.
            double t = i / (double) (n - 1);
            ph[i] = w / 2 + (mouthW / 2 - w / 2) * Math.pow(t, 1.6);
        }
        return new HydroMouth(false, level, new double[][]{px}, new double[][]{pz}, new double[][]{ph});
    }

    /** Distance of (x, z) from a channel's centreline, its half width there and the position along it (0..1). */
    private static void nearest(double[] xs, double[] zs, double[] hs, double x, double z, double[] out) {
        // Squared distances, and a segment whose end lies farther than the best so far plus a step is skipped (Math.hypot
        // and a full pass over every segment cost 6 ms a chunk in a delta, bench of 04.12).
        double best = Double.MAX_VALUE, bh = 0, bt = 0;
        for (int i = 0; i + 1 < xs.length; i++) {
            double ax = xs[i], az = zs[i], ex = x - ax, ez = z - az;
            double lim = Math.sqrt(best) + STEP * 1.6;
            if (best < Double.MAX_VALUE && (Math.abs(ex) > lim || Math.abs(ez) > lim)) continue;
            double vx = xs[i + 1] - ax, vz = zs[i + 1] - az;
            double l2 = vx * vx + vz * vz, u = l2 == 0 ? 0 : Math.max(0, Math.min(1, (ex * vx + ez * vz) / l2));
            double qx = ex - u * vx, qz = ez - u * vz, d2 = qx * qx + qz * qz;
            if (d2 < best) { best = d2; bh = hs[i] + (hs[i + 1] - hs[i]) * u; bt = (i + u) / (xs.length - 1); }
        }
        out[0] = Math.sqrt(best); out[1] = bh; out[2] = bt;
    }

    /** The column under the mouth's channels: {bed (NaN: none), water distance (edge, >= 0 outside)} into out. The channels
     * of a delta: a bed 1.5-3 blocks under the level; an estuary's funnel: deeper toward the sea, gentle banks beside it
     * (out[2]: the ground the bank slope allows, +inf away from it). */
    void evaluate(double x, double z, double[] out, double[] tmp) {
        double bed = Double.NaN, edge = Double.POSITIVE_INFINITY, bank = Double.POSITIVE_INFINITY;
        for (int c = 0; c < xs.length; c++) {
            if (x < cMinX[c] - 20 || x > cMaxX[c] + 20 || z < cMinZ[c] - 20 || z > cMaxZ[c] + 20) continue;
            nearest(xs[c], zs[c], half[c], x, z, tmp);
            double d = tmp[0], hw = tmp[1], t = tmp[2];
            if (delta) {
                // Subtle natural bank irregularity along delta sandbars (avoids crisp ruler-drawn channel banks).
                double bankJag = 0.65 * Math.sin(x * 0.23 + z * 0.17 + c * 2.1) + 0.35 * Math.cos(x * 0.11 - z * 0.29 - c * 1.3);
                hw = Math.max(1.2, hw + bankJag);
            }
            edge = Math.min(edge, d - hw);
            if (d < hw) {
                double q = d / hw, depth = delta ? 1.5 + 1.5 * (1 - q * q) : 2 + (3 + 3 * t) * (1 - q * q);
                double b = level - 1 - depth + 1;
                bed = Double.isNaN(bed) ? b : Math.min(bed, b);
            } else if (!delta && d < hw + BANK_REACH) {
                double e = d - hw;
                bank = Math.min(bank, level + 1 + e * BANK_SLOPE + e * e * BANK_CURVE);
            }
        }
        out[0] = bed; out[1] = Math.max(0, edge); out[2] = bank;
    }
}
