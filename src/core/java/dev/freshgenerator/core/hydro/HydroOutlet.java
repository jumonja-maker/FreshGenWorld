package dev.freshgenerator.core.hydro;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.PriorityQueue;

/** Outlet channel of a through-flow lake (docs/hydrology-1.0.md, section 6).
 * <p>The lake level is set on the block scale (the highest watertight level), so its shore lies below and before the
 * lattice rim where the outlet river begins. A lake that feeds a river must overflow into it: a short channel runs
 * from the nearest shore to the start of the outlet river along a gentle curve that joins the river in its own
 * direction, at the lake level at the shore and never below the river's first water, cut through the saddle with low
 * banks and steep sides (a natural overflow notch). */
public final class HydroOutlet {
    static final HydroOutlet NONE = new HydroOutlet();
    static final double[] BANK_OFFSETS = {0.7, 1.5, 2.5};
    /** Carving reach beyond the channel edge (the sides rise 0.6 per block). */
    static final double INFLUENCE = 40, SIDE = 1.0;
    /** Last REF_BACK water levels of the channel (continuity of the outlet river's banks at its start). */
    double[][] tail() {
        int back = (int) HydroReach.REF_BACK;
        double[][] t = new double[2][back];
        for (int i = 0; i < back; i++) { int at = Math.max(0, water.length - back + i); t[0][i] = water[at]; t[1][i] = water[at]; }
        return t;
    }
    final double[] px, pz, s;
    final double length, half;
    final double ax, az, bx, bz;
    final int[] water;
    final int depth;
    final double minX, minZ, maxX, maxZ;

    private HydroOutlet() {
        px = pz = s = new double[0]; water = new int[0];
        length = half = ax = az = bx = bz = minX = minZ = maxX = maxZ = 0; depth = 0;
    }

    HydroOutlet(double[] px, double[] pz, double half, int[] water, int depth) {
        this.px = px; this.pz = pz; this.half = half; this.water = water; this.depth = depth;
        int n = px.length;
        s = new double[n];
        for (int i = 1; i < n; i++) s[i] = s[i - 1] + Math.hypot(px[i] - px[i - 1], pz[i] - pz[i - 1]);
        length = Math.max(1e-6, s[n - 1]);
        ax = px[0]; az = pz[0]; bx = px[n - 1]; bz = pz[n - 1];
        double reach = half + INFLUENCE, x0 = Double.MAX_VALUE, z0 = Double.MAX_VALUE, x1 = -Double.MAX_VALUE, z1 = -Double.MAX_VALUE;
        for (int i = 0; i < n; i++) { x0 = Math.min(x0, px[i]); x1 = Math.max(x1, px[i]); z0 = Math.min(z0, pz[i]); z1 = Math.max(z1, pz[i]); }
        minX = x0 - reach; maxX = x1 + reach; minZ = z0 - reach; maxZ = z1 + reach;
    }

    static HydroOutlet build(HydroModel m, HydroModel.Group g) {
        HydroLakes.Mask mask = g.mask;
        long rim = g.flood.rim;
        if (mask == null || m.channel(rim) != 2) return null;
        HydroReach r = m.reach(rim);
        if (r == null || !r.wet) return null;
        double ex = r.px[0], ez = r.pz[0];
        int level = mask.level(), start = r.core(m).water[0];
        // The river head stands higher than the lake (backwater from the water body it runs into): the lake cannot
        // overflow into it, and a channel would make the water rise downstream (audit 22.11 H02).
        if (start > level) return null;
        // Nearest shore anywhere on the accepted mask (no search window: a lowered lake can lie far from the rim).
        double best = Double.POSITIVE_INFINITY; int qx = 0, qz = 0;
        for (int word = 0; word < mask.bits.length; word++) {
            long bits = mask.bits[word];
            while (bits != 0) {
                int i = (word << 6) + Long.numberOfTrailingZeros(bits);
                bits &= bits - 1;
                int x = mask.x0 + i % mask.w, z = mask.z0 + i / mask.w;
                double dx = x + 0.5 - ex, dz = z + 0.5 - ez, d = dx * dx + dz * dz;
                if (d < best) { best = d; qx = x; qz = z; }
            }
        }
        best = Math.sqrt(best);
        double half = r.w0 / 2;
        // Skip only when the river head already overlaps the lake shore (best <= 1.0): skipping at best <= half + 2
        // left a 1-block dry levee sill between lake water and river water where water cannot pass in Minecraft
        // (iter51, seed 941827364519 X-313 Z-1738: W130 | .130 | W129 at best = 1.29).
        if (Double.isInfinite(best) || best <= 1.0) return null;
        double sx = qx + 0.5, sz = qz + 0.5, len = Math.hypot(ex - sx, ez - sz);
        // Quadratic curve shore -> river start whose end tangent is the river's own direction (no kink at the
        // junction): the control point lies on the river's backward tangent. The curve bends naturally unless the
        // river already points away from the shore.
        double tx = r.px[1] - r.px[0], tz = r.pz[1] - r.pz[0], tl = Math.max(1e-9, Math.hypot(tx, tz));
        tx /= tl; tz /= tl;
        double cxp = ex - tx * len * 0.5, czp = ez - tz * len * 0.5;
        int n = Math.max(4, (int) Math.ceil(len / 2)) + 1;
        double[] px = new double[n], pz = new double[n];
        for (int i = 0; i < n; i++) {
            double t = i / (double) (n - 1), u = 1 - t;
            px[i] = u * u * sx + 2 * u * t * cxp + t * t * ex;
            pz[i] = u * u * sz + 2 * u * t * czp + t * t * ez;
        }
        int[] water = profile(m, px, pz, half, level, start);
        // A long outlet drawn straight from the shore to the river cut through whatever stood between them: 950 blocks
        // through a sand ridge 67 blocks above the water (audit 28.11 water: seed -4236704723804360076 X2424 Z-946, ground
        // 130.9 over a bed at Y64). The basin itself goes round such a hill - its lattice region holds only ground up to
        // the spill level. Past CUT_CAP the outlet runs along the lowest way through the basin from the shore to the rim
        // (the overflow route of a filled depression), whichever of the two cuts less.
        double cut = maxCut(m, px, pz, water);
        if (cut > CUT_CAP) {
            double[][] way = corridor(m, g, mask, level, ex, ez, tx, tz);
            if (way != null) {
                int[] w2 = profile(m, way[0], way[1], half, level, start);
                if (maxCut(m, way[0], way[1], w2) < cut) { px = way[0]; pz = way[1]; water = w2; }
            }
        }
        return new HydroOutlet(px, pz, half, water, Math.max(1, r.d0));
    }
    /** Deepest cut of an outlet below the natural ground on its axis (blocks above its water, sampled per block). */
    static double maxCut(HydroModel m, double[] px, double[] pz, int[] water) {
        double cut = 0, a = 0;
        int b = 0;
        for (int i = 0; i + 1 < px.length; i++) {
            double dl = Math.hypot(px[i + 1] - px[i], pz[i + 1] - pz[i]);
            for (; b < water.length && b <= a + dl; b++) {
                double f = dl < 1e-9 ? 0 : (b - a) / dl;
                cut = Math.max(cut, m.terrain.at(px[i] + (px[i + 1] - px[i]) * f, pz[i] + (pz[i + 1] - pz[i]) * f) - water[b]);
            }
            a += dl;
        }
        return cut;
    }
    /** Cut above which a long outlet looks for the low way through its basin (blocks of natural ground over the water). */
    static final double CUT_CAP = 12;
    /** Relative cost per block of a lattice step per block of its ground above the lake level. */
    static final double CLIMB_COST = 0.25;

    /** A lake has a block shore, not the shoreline of its coarser flood graph. Connect a
     * stranded inflow through low ground in this same basin. Never connect to an arbitrary
     * water body nearby, change the lake level or trench across the divide. */
    static HydroOutlet inlet(HydroModel m, HydroModel.Group g, HydroReach reach) {
        HydroLakes.Mask mask = g.mask;
        boolean pit = reach.end == HydroReach.INTO_CHANNEL;
        int last = reach.px.length - 1;
        int x = pit ? (int) Math.round(reach.px[last]) : m.x(reach.to);
        int z = pit ? (int) Math.round(reach.pz[last]) : m.z(reach.to);
        if (mask.contains(x, z) || reach.intoSink(m)) return null;
        if (mask.distance(x, z) <= 1) return null; // already shares a face with lake water
        // An inflow can cross a cove before its final node. It already drains into the lake.
        for (int i = 0; i < reach.px.length; i++)
            if (mask.contains((int) Math.round(reach.px[i]), (int) Math.round(reach.pz[i]))) return null;
        long entry = Arrays.binarySearch(g.flood.region, reach.to) >= 0 ? reach.to : reach.from;
        int j = reach.px.length - 2;
        double dx = reach.px[j] - x, dz = reach.pz[j] - z, l = Math.max(1e-6, Math.hypot(dx, dz));
        double[][] path = corridor(m, g, mask, mask.level, x, z, dx / l, dz / l, entry, true);
        if (path == null || path[0].length < 2) return null;
        double half = Math.max(1.1, reach.w1 / 2);
        if (pit) {
            // A shallow local pit can stand well above the deep pool in the same basin.
            // Follow the banks downhill from the shared node, not uphill from the lake.
            int top = reach.waterLevel(m, reach.length);
            if (top > mask.level) {
                for (double[] axis : path) {
                    for (int i = 0, k = axis.length - 1; i < k; i++, k--) {
                        double v = axis[i]; axis[i] = axis[k]; axis[k] = v;
                    }
                }
                int[] water = profile(m, path[0], path[1], half, top, mask.level, true);
                return new HydroOutlet(path[0], path[1], half, water, Math.max(1, reach.d1));
            }
        }
        // A horizontal backwater may be sampled from either end.
        return new HydroOutlet(path[0], path[1], half, new int[]{mask.level}, Math.max(1, reach.d1));
    }

    /** A second high pit may reach an existing descending inlet on the way
     * to the very same shore. End its cut at the first shared wet centre,
     * otherwise the two independently smoothed tails split again downstream.
     * Keep the original order for column ownership, shortest routes first
     * for junctions. Flat backwaters run the opposite way and are excluded. */
    static void joinInflows(ArrayList<HydroOutlet> paths) {
        if (paths.size() < 2) return;
        ArrayList<Integer> order = new ArrayList<>();
        for (int i = 0; i < paths.size(); i++) if (paths.get(i).water.length > 1) order.add(i);
        order.sort(java.util.Comparator.comparingDouble(i -> paths.get(i).length));
        for (int a = 1; a < order.size(); a++) {
            int index = order.get(a);
            HydroOutlet branch = paths.get(index);
            int last = branch.px.length - 1;
            for (int b = 0; b < a; b++) {
                HydroOutlet stem = paths.get(order.get(b));
                if (branch.bx != stem.bx || branch.bz != stem.bz) continue;
                for (int i = 1; i < last && branch.s[i] < branch.length - 4; i++) {
                    double x = branch.px[i], z = branch.pz[i];
                    int stage = branch.water[(int) Math.round(branch.s[i])];
                    if (stage > stem.water[0]) continue;
                    for (int j = 0; j < stem.px.length; j++) {
                        double dx = x - stem.px[j], dz = z - stem.pz[j];
                        if (dx * dx + dz * dz > 1 || stage != stem.water[(int) Math.round(stem.s[j])]) continue;
                        last = i;
                        break;
                    }
                }
            }
            if (last < branch.px.length - 1) {
                paths.set(index, new HydroOutlet(Arrays.copyOf(branch.px, last + 1),
                        Arrays.copyOf(branch.pz, last + 1), branch.half,
                        Arrays.copyOf(branch.water, (int) Math.round(branch.s[last]) + 1), branch.depth));
            }
        }
    }

    /** The lowest way from the lake to the river start through the lattice region of the basin (a shortest path whose
     * steps cost more over higher ground), as a smoothed line from the shore to the river start that meets the river in its
     * own direction, or null when the region holds no way. Pure function of the basin and the terrain. */
    static double[][] corridor(HydroModel m, HydroModel.Group g, HydroLakes.Mask mask, int level, double ex, double ez, double tx, double tz) {
        return corridor(m, g, mask, level, ex, ez, tx, tz, g.flood.rim, false);
    }
    private static double[][] corridor(HydroModel m, HydroModel.Group g, HydroLakes.Mask mask, int level,
                                       double ex, double ez, double tx, double tz, long rim, boolean inlet) {
        long[] region = g.flood.region;
        double shoreReach = inlet ? HydroLakes.DIST_CAP - 1 : LAKE_REACH;
        if (Arrays.binarySearch(region, rim) < 0) return null;
        HashMap<Long, Double> cost = new HashMap<>();
        HashMap<Long, Long> parent = new HashMap<>();
        PriorityQueue<Step> heap = new PriorityQueue<>();
        cost.put(rim, 0.0);
        heap.add(new Step(0, rim));
        long target = HydroModel.NONE;
        while (!heap.isEmpty()) {
            Step e = heap.poll();
            long k = e.key;
            if (e.cost > cost.get(k)) continue;
            if (mask.distance(m.x(k), m.z(k)) <= shoreReach) { target = k; break; }
            for (int d = 0; d < 8; d++) {
                long nk = HydroModel.nb(k, d);
                if (Arrays.binarySearch(region, nk) < 0) continue;
                double climb = Math.max(0, Math.max(m.h(k), m.h(nk)) - level);
                double c = e.cost + m.dist(k, nk) * (1 + CLIMB_COST * climb);
                Double old = cost.get(nk);
                if (old == null || c < old) { cost.put(nk, c); parent.put(nk, k); heap.add(new Step(c, nk)); }
            }
        }
        if (target == HydroModel.NONE || !inlet && target == rim) return null;
        ArrayList<double[]> pts = new ArrayList<>();
        // Shore: the lake column nearest to the first node of the way.
        int tx0 = m.x(target), tz0 = m.z(target), r = (int) Math.ceil(shoreReach) + 2;
        double best = Double.POSITIVE_INFINITY; int qx = tx0, qz = tz0;
        for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
            if (!mask.contains(tx0 + dx, tz0 + dz)) continue;
            double d = dx * dx + dz * dz;
            if (d < best) { best = d; qx = tx0 + dx; qz = tz0 + dz; }
        }
        if (Double.isInfinite(best)) return null;
        pts.add(inlet ? new double[]{qx, qz} : new double[]{qx + 0.5, qz + 0.5});
        for (long k = target; k != rim; k = parent.get(k)) {
            if (k != target || best > 1) pts.add(new double[]{m.x(k), m.z(k)});
        }
        // The last step meets the river along its own direction (no kink at the junction).
        double[] last = pts.get(pts.size() - 1);
        double back = Math.min(JOIN, 0.5 * Math.hypot(ex - last[0], ez - last[1]));
        // A shore lying behind the mouth must not make a hairpin crossing the incoming reach.
        if (inlet) {
            double toward = (ex - last[0]) * tx + (ez - last[1]) * tz;
            back = Math.max(0, Math.min(back, toward * 0.5));
        }
        if (!inlet || back > 1e-6) pts.add(new double[]{ex - tx * back, ez - tz * back});
        pts.add(new double[]{ex, ez});
        // Chaikin corner cutting (end points kept): a lattice polyline has kinks every 32 blocks.
        for (int round = 0; round < 3; round++) {
            ArrayList<double[]> next = new ArrayList<>();
            next.add(pts.get(0));
            for (int i = 0; i + 1 < pts.size(); i++) {
                double[] a = pts.get(i), b = pts.get(i + 1);
                if (i > 0) next.add(new double[]{0.75 * a[0] + 0.25 * b[0], 0.75 * a[1] + 0.25 * b[1]});
                if (i + 2 < pts.size()) next.add(new double[]{0.25 * a[0] + 0.75 * b[0], 0.25 * a[1] + 0.75 * b[1]});
            }
            next.add(pts.get(pts.size() - 1));
            pts = next;
        }
        // Resampled every 2 blocks.
        ArrayList<double[]> even = new ArrayList<>();
        even.add(pts.get(0));
        double carry = 0;
        for (int i = 0; i + 1 < pts.size(); i++) {
            double[] a = pts.get(i), b = pts.get(i + 1);
            double dl = Math.hypot(b[0] - a[0], b[1] - a[1]);
            double t = 2 - carry;
            for (; t < dl; t += 2) even.add(new double[]{a[0] + (b[0] - a[0]) * t / dl, a[1] + (b[1] - a[1]) * t / dl});
            carry = dl - (t - 2);
        }
        double[] end = pts.get(pts.size() - 1), lastEven = even.get(even.size() - 1);
        if (Math.hypot(end[0] - lastEven[0], end[1] - lastEven[1]) > 1e-6) even.add(end);
        double[] px = new double[even.size()], pz = new double[even.size()];
        for (int i = 0; i < px.length; i++) { px[i] = even.get(i)[0]; pz[i] = even.get(i)[1]; }
        return new double[][]{px, pz};
    }
    private record Step(double cost, long key) implements Comparable<Step> {
        public int compareTo(Step o) { int c = Double.compare(cost, o.cost); return c != 0 ? c : Long.compare(key, o.key); }
    }
    /** A lattice node this close to the lake ends the way (blocks); the river joins the last JOIN blocks tangentially. */
    static final double LAKE_REACH = 12, JOIN = 24;

    /** Water profile along a line: from the lake level down to the river's first water, never above the banks. */
    private static int[] profile(HydroModel m, double[] px, double[] pz, double half, int level, int start) {
        return profile(m, px, pz, half, level, start, false);
    }

    private static int[] profile(HydroModel m, double[] px, double[] pz, double half, int level, int start, boolean inlet) {
        int n = px.length;
        int end = start;
        double[] arc = new double[n];
        for (int i = 1; i < n; i++) arc[i] = arc[i - 1] + Math.hypot(px[i] - px[i - 1], pz[i] - pz[i - 1]);
        double total = Math.max(1e-6, arc[n - 1]);
        int blocks = (int) Math.ceil(total) + 1;
        int[] water = new int[blocks];
        int seg = 0;
        for (int b = 0; b < blocks; b++) {
            double a = Math.min(total, b);
            while (seg < n - 2 && arc[seg + 1] < a) seg++;
            double f = arc[seg + 1] - arc[seg] < 1e-9 ? 0 : (a - arc[seg]) / (arc[seg + 1] - arc[seg]);
            double x = px[seg] + (px[seg + 1] - px[seg]) * f, z = pz[seg] + (pz[seg + 1] - pz[seg]) * f;
            double dx = px[seg + 1] - px[seg], dz = pz[seg + 1] - pz[seg], dl = Math.max(1e-9, Math.hypot(dx, dz));
            double nx = -dz / dl, nz = dx / dl, ceil = Double.POSITIVE_INFINITY;
            for (double off : BANK_OFFSETS) {
                double o = half + off;
                ceil = Math.min(ceil, Math.min(m.terrain.at(x + nx * o, z + nz * o), m.terrain.at(x - nx * o, z - nz * o)) - 1 - 1e-6);
            }
            // From a pit, follow natural steps and shelves instead of cutting a uniform
            // gradient through the upper valley. Meet the lake exactly at the shore.
            double ramp = inlet ? Math.min(level, end + total - a) : level + (end - level) * (a / total);
            int w = (int) Math.min(Math.floor(ramp + 1e-9), Math.floor(ceil));
            if (b > 0) w = Math.min(w, water[b - 1]);
            water[b] = Math.max(w, end);
        }
        return water;
    }

    boolean inBox(int x, int z) { return x >= minX && x <= maxX && z >= minZ && z <= maxZ; }
    boolean intersects(int x0, int z0, int x1, int z1) { return x1 >= minX && x0 <= maxX && z1 >= minZ && z0 <= maxZ; }

    /** Writes {carve, water, inChannel, distance}; carve = +inf beyond the influence. */
    void evaluate(double x, double z, double[] out) {
        double best = Double.MAX_VALUE, arcAt = 0;
        for (int i = 0; i + 1 < px.length; i++) {
            double ax0 = px[i], az0 = pz[i], dx = px[i + 1] - ax0, dz = pz[i + 1] - az0;
            double ll = dx * dx + dz * dz, t = ll < 1e-12 ? 0 : ((x - ax0) * dx + (z - az0) * dz) / ll;
            t = t < 0 ? 0 : t > 1 ? 1 : t;
            double qx = ax0 + dx * t - x, qz = az0 + dz * t - z, d2 = qx * qx + qz * qz;
            if (d2 < best) { best = d2; arcAt = s[i] + (s[i + 1] - s[i]) * t; }
        }
        double d = Math.sqrt(best);
        int at = Math.min(water.length - 1, (int) Math.round(arcAt)), w = water[at];
        out[3] = d; out[4] = w;
        if (d <= half) {
            double bed = w - depth, u = d / Math.max(half, HydroReach.MIN_HALF);
            out[0] = bed + (w + 0.4 - bed) * u * u; out[1] = w; out[2] = 1;
            return;
        }
        // Banks follow the water REF_BACK blocks upstream (never below the water above a step: flowing water from a
        // riffle stays in the channel instead of spreading over a shelf at the lower level), and the notch sides rise
        // a block per block (no wide flat shelf cut into a saddle) - audit 23.11 water B-1.
        double xb = d - half;
        int ref = water[Math.max(0, at - (int) HydroReach.REF_BACK)];
        out[0] = xb > INFLUENCE ? Double.POSITIVE_INFINITY : ref + 0.4 + Math.min(1.6 * xb, 1.4) + SIDE * Math.max(0, xb - 1);
        out[1] = HydroModel.NO_WATER; out[2] = 0;
    }
}
