package dev.freshgenerator.core.hydro;

import java.util.ArrayList;
import java.util.Arrays;

/** The shore of a lake drawn into the valleys that run down to it (docs/hydrology-1.0.md, section 17).
 * <p>A lake fills its basin to the spill level, and the basin of a real landscape is dissected by the hollows and dry
 * valleys of its slopes: the water floods their lower ends, so the shore runs in coves and bays between spurs and
 * headlands (shoreline development 1.5-3 for large lakes). The ground of the model is a smooth noise surface with valleys
 * only along the channels, and a lake filled over it was the contour of that surface - an oval (audit 01.12: median fill
 * of the ellipse of the same moments 0.9).
 * <p>The hollows are the lattice flow lines of the lake's own catchment (every node whose descent ends in one of its pits,
 * without a wet channel): each runs from its node to the node it drains to as a smooth curve, cut into the ground
 * by a depth and a half width that grow with the area it drains (a dry wash cuts deeper than a hollow of one lattice
 * cell), from nothing at the head of a hollow. The cut is a valley shape across the line, only near the lake level (it
 * fades out between BAND0 and BAND1 blocks above it: the slopes above the shore keep their ground), never within
 * RIM1 blocks of the outlet (the lake keeps its spill point and level) nor near a river (the channels keep their banks
 * and their water; a river reaching the lake enters it as before), and never below Y64 (no new ground under the native
 * sea fill).
 * <p>The lake level is the block-scale level found without the cut (HydroLakes.contain): the cut only adds the columns
 * the water reaches through the lowered valleys at that same level, and a fill that leaves its box keeps the lake as it
 * was. The field lowers every column of the lake's shore by the same function (HydroField.evaluate): the water lies on
 * ground at or below its level, and the dry ground beside it stands above it (the containment rule raises any carved
 * column next to water). A pure function of the model: built once per lake, under the lake's monitor. */
final class HydroShore {
    /** Lake level the shore is cut for. */
    final int level;
    /** Bounds of every cut (inclusive). */
    final int x0, z0, x1, z1;
    /** Segments of the hollow lines: ax, az, bx, bz, depth at a and b, half width at a and b. */
    private final double[] seg;
    /** Grid index of the segments (cells of SEG_CELL blocks): items of cell c in items[start[c] .. start[c + 1]). */
    private final int gx0, gz0, gw, gh;
    private final int[] start, items;
    /** Outlet points (the rim node and the head of the outlet river) the cut keeps away from. */
    private final double[] outlets;
    /** Wet reaches near the lake (river clearance), indexed on cells of RIVER_CELL blocks. */
    private final HydroReach[] rivers;
    private final int rx0, rz0, rw, rh;
    private final int[] rstart, ritems;

    /** Precomputed per-segment deltas/lengths: dx, dz, ll, dDepth, dHw (bit-exact with lines()). */
    private final double[] segPre;

    private HydroShore(int level, double[] seg, double[] outlets, HydroReach[] rivers) {
        this.level = level; this.seg = seg; this.outlets = outlets; this.rivers = rivers;
        int n = seg.length / SEG_FIELDS;
        this.segPre = new double[n * 5];
        double ax = Double.POSITIVE_INFINITY, az = Double.POSITIVE_INFINITY, bx = Double.NEGATIVE_INFINITY, bz = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < n; i++) {
            int o = i * SEG_FIELDS, p = i * 5;
            double dx = seg[o + 2] - seg[o], dz = seg[o + 3] - seg[o + 1];
            segPre[p] = dx; segPre[p + 1] = dz; segPre[p + 2] = dx * dx + dz * dz;
            segPre[p + 3] = seg[o + 5] - seg[o + 4]; segPre[p + 4] = seg[o + 7] - seg[o + 6];
            double r = Math.max(seg[o + 6], seg[o + 7]);
            ax = Math.min(ax, Math.min(seg[o], seg[o + 2]) - r); bx = Math.max(bx, Math.max(seg[o], seg[o + 2]) + r);
            az = Math.min(az, Math.min(seg[o + 1], seg[o + 3]) - r); bz = Math.max(bz, Math.max(seg[o + 1], seg[o + 3]) + r);
        }
        x0 = (int) Math.floor(ax); z0 = (int) Math.floor(az); x1 = (int) Math.ceil(bx); z1 = (int) Math.ceil(bz);
        gx0 = Math.floorDiv(x0, SEG_CELL); gz0 = Math.floorDiv(z0, SEG_CELL);
        gw = Math.floorDiv(x1, SEG_CELL) - gx0 + 1; gh = Math.floorDiv(z1, SEG_CELL) - gz0 + 1;
        int[] count = new int[gw * gh + 1], list = new int[0];
        for (int pass = 0; pass < 2; pass++) {
            int[] fill = pass == 1 ? new int[gw * gh] : null;
            for (int i = 0; i < n; i++) {
                int o = i * SEG_FIELDS;
                double r = Math.max(seg[o + 6], seg[o + 7]);
                int ca = Math.floorDiv((int) Math.floor(Math.min(seg[o], seg[o + 2]) - r), SEG_CELL) - gx0;
                int cb = Math.floorDiv((int) Math.ceil(Math.max(seg[o], seg[o + 2]) + r), SEG_CELL) - gx0;
                int da = Math.floorDiv((int) Math.floor(Math.min(seg[o + 1], seg[o + 3]) - r), SEG_CELL) - gz0;
                int db = Math.floorDiv((int) Math.ceil(Math.max(seg[o + 1], seg[o + 3]) + r), SEG_CELL) - gz0;
                for (int cz = Math.max(0, da); cz <= Math.min(gh - 1, db); cz++)
                    for (int cx = Math.max(0, ca); cx <= Math.min(gw - 1, cb); cx++) {
                        int c = cx + gw * cz;
                        if (pass == 0) count[c + 1]++;
                        else list[count[c] + fill[c]++] = i;
                    }
            }
            if (pass == 0) {
                for (int c = 0; c < gw * gh; c++) count[c + 1] += count[c];
                list = new int[count[gw * gh]];
            }
        }
        start = count; items = list;
        // Rivers: cells of RIVER_CELL blocks over the same bounds.
        rx0 = Math.floorDiv(x0, RIVER_CELL); rz0 = Math.floorDiv(z0, RIVER_CELL);
        rw = Math.floorDiv(x1, RIVER_CELL) - rx0 + 1; rh = Math.floorDiv(z1, RIVER_CELL) - rz0 + 1;
        int[] rc = new int[rw * rh + 1];
        int[][] boxes = new int[rivers.length][];
        for (int i = 0; i < rivers.length; i++) {
            HydroReach r = rivers[i];
            double pad = r.maxWidth() / 2 + RIVER1 + 1, mx0 = Double.POSITIVE_INFINITY, mz0 = Double.POSITIVE_INFINITY, mx1 = Double.NEGATIVE_INFINITY, mz1 = Double.NEGATIVE_INFINITY;
            for (int k = 0; k < r.px.length; k++) { mx0 = Math.min(mx0, r.px[k]); mx1 = Math.max(mx1, r.px[k]); mz0 = Math.min(mz0, r.pz[k]); mz1 = Math.max(mz1, r.pz[k]); }
            boxes[i] = new int[]{Math.max(0, Math.floorDiv((int) Math.floor(mx0 - pad), RIVER_CELL) - rx0), Math.min(rw - 1, Math.floorDiv((int) Math.ceil(mx1 + pad), RIVER_CELL) - rx0),
                    Math.max(0, Math.floorDiv((int) Math.floor(mz0 - pad), RIVER_CELL) - rz0), Math.min(rh - 1, Math.floorDiv((int) Math.ceil(mz1 + pad), RIVER_CELL) - rz0)};
            for (int cz = boxes[i][2]; cz <= boxes[i][3]; cz++) for (int cx = boxes[i][0]; cx <= boxes[i][1]; cx++) rc[cx + rw * cz + 1]++;
        }
        for (int c = 0; c < rw * rh; c++) rc[c + 1] += rc[c];
        int[] ri = new int[rc[rw * rh]], rf = new int[rw * rh];
        for (int i = 0; i < rivers.length; i++)
            for (int cz = boxes[i][2]; cz <= boxes[i][3]; cz++) for (int cx = boxes[i][0]; cx <= boxes[i][1]; cx++) {
                int c = cx + rw * cz;
                ri[rc[c] + rf[c]++] = i;
            }
        rstart = rc; ritems = ri;
    }

    /** Whether the cut can reach any column of a block box. */
    boolean intersects(int bx0, int bz0, int bx1, int bz1) { return bx1 >= x0 && bx0 <= x1 && bz1 >= z0 && bz0 <= z1; }

    /** Depth of the cut at a column whose natural ground is h0 (0 outside the shore). */
    double incision(int x, int z, double h0) {
        return incision(x, z, h0, null);
    }

    /** Allocation-free incision using caller-provided 2-element scratch {@code pr} (may be null). */
    double incision(int x, int z, double h0, double[] pr) {
        if (x < x0 || x > x1 || z < z0 || z > z1 || h0 <= FLOOR || h0 >= level + BAND1) return 0;
        double band = 1 - HydroClimate.smooth(level + BAND0, level + BAND1, h0);
        if (band <= 0) return 0;
        double d = lines(x, z);
        if (d <= 0) return 0;
        double rim2 = Double.POSITIVE_INFINITY;
        for (int i = 0; i < outlets.length; i += 2) {
            double dx = x - outlets[i], dz = z - outlets[i + 1];
            double r2 = dx * dx + dz * dz;
            if (r2 < rim2) rim2 = r2;
        }
        double rim = rim2 >= RIM1 * RIM1 ? RIM1 : Math.sqrt(rim2);
        d *= band * HydroClimate.smooth(RIM0, RIM1, rim);
        if (d <= 0) return 0;
        d *= HydroClimate.smooth(RIVER0, RIVER1, riverEdge(x, z, pr));
        // Never below Y64: the native sea fill would stand in a hollow cut lower.
        return Math.min(d, h0 - FLOOR);
    }

    /** Deepest cut of the hollow lines at a column (before the clearances and the band). */
    private double lines(int x, int z) {
        int cx = (x >> 4) - gx0, cz = (z >> 4) - gz0;
        if (cx < 0 || cz < 0 || cx >= gw || cz >= gh) return 0;
        int c = cx + gw * cz;
        int k0 = start[c], k1 = start[c + 1];
        if (k0 == k1) return 0;
        double[] segArr = seg, preArr = segPre;
        int[] itemArr = items;
        double best = 0;
        for (int k = k0; k < k1; k++) {
            int idx = itemArr[k], o = idx * SEG_FIELDS, p = idx * 5;
            double ax = segArr[o], az = segArr[o + 1], dx = preArr[p], dz = preArr[p + 1];
            double ll = preArr[p + 2], t = ll < 1e-12 ? 0 : ((x - ax) * dx + (z - az) * dz) / ll;
            t = t < 0 ? 0 : t > 1 ? 1 : t;
            double hw = segArr[o + 6] + preArr[p + 4] * t;
            double qx = ax + dx * t - x, qz = az + dz * t - z, d2 = qx * qx + qz * qz;
            double hw2 = hw * hw;
            if (d2 >= hw2) continue;
            double u = d2 / hw2, om = 1 - u, depth = (segArr[o + 4] + preArr[p + 3] * t) * om * om;
            if (depth > best) best = depth;
        }
        return best;
    }

    /** Distance from a column to the nearest wet channel edge of the rivers near the lake (RIVER1 + 1 when farther). */
    private double riverEdge(int x, int z, double[] pr) {
        int cx = (x >> 5) - rx0, cz = (z >> 5) - rz0;
        double best = RIVER1 + 1;
        if (cx < 0 || cz < 0 || cx >= rw || cz >= rh) return best;
        int c = cx + rw * cz;
        int k0 = rstart[c], k1 = rstart[c + 1];
        if (k0 == k1) return best;
        if (pr == null) pr = new double[2];
        for (int k = k0; k < k1; k++) {
            HydroReach r = rivers[ritems[k]];
            r.project(x, z, pr);
            double e = pr[0] - r.width(pr[1]) / 2;
            if (e < best) best = e;
        }
        return best;
    }

    /** The shore of a lake whose block-scale water stands at mask.level, or null when it has nothing to cut (no hollow of
     * its catchment reaches the band above its level, or the level is too low). */
    static HydroShore build(HydroModel m, HydroModel.Group g, HydroLakes.Mask mask) {
        int level = mask.level;
        if (level < FLOOR + 1 || mask.count < MIN_COLUMNS) return null;
        double variation = HydroClimate.smooth(30000, 80000, mask.count);
        int i0 = Math.floorDiv(mask.x0 - REACH, HydroModel.SPACING), i1 = Math.floorDiv(mask.x0 + mask.w + REACH, HydroModel.SPACING);
        int j0 = Math.floorDiv(mask.z0 - REACH, HydroModel.SPACING), j1 = Math.floorDiv(mask.z0 + mask.h + REACH, HydroModel.SPACING);
        long[] pits = g.pits;
        ArrayList<double[]> lines = new ArrayList<>();
        java.util.HashMap<Long, double[]> depthMemo = new java.util.HashMap<>();
        for (int j = j0; j <= j1; j++) for (int i = i0; i <= i1; i++) {
            long n = HydroModel.node(i, j);
            if (m.ocean(n) || m.channel(n) == 2) continue;
            long t = m.terminal(n);
            if (t == HydroModel.OCEAN_ID || Arrays.binarySearch(pits, t) < 0) continue;
            long v = flowTarget(m, n);
            if (v == HydroModel.NONE) continue;
            double hu = m.h(n), hv = m.h(v);
            // Under the lake or high above the band: nothing to cut there.
            if (Math.max(hu, hv) < level - 2 || Math.min(hu, hv) > level + BAND1 + DEPTH_MAX) continue;
            double[] dn = hollow(m, n, depthMemo, variation);
            if (dn[0] <= 0) continue;
            double up = 0, upW = HW0;
            for (Object d : m.donors(n)) if (d instanceof Long u && m.channel(u) != 2) {
                double[] du = hollow(m, u, depthMemo, variation);
                if (du[0] > up) { up = du[0]; upW = du[1]; }
            }
            up = Math.min(up, dn[0]);
            // Centreline: centripetal Catmull-Rom through the node and its target, with the largest hollow above and the
            // node below as tangents.
            long md = mainHollow(m, n);
            double x1 = m.x(n), z1 = m.z(n), x2 = m.x(v), z2 = m.z(v);
            double x0 = md != HydroModel.NONE ? m.x(md) : 2 * x1 - x2, z0 = md != HydroModel.NONE ? m.z(md) : 2 * z1 - z2;
            long vv = flowTarget(m, v);
            double x3 = vv != HydroModel.NONE ? m.x(vv) : 2 * x2 - x1, z3 = vv != HydroModel.NONE ? m.z(vv) : 2 * z2 - z1;
            double[] px = new double[LINE_POINTS], pz = new double[LINE_POINTS];
            HydroReach.catmullRom(x0, z0, x1, z1, x2, z2, x3, z3, px, pz);
            for (int k = 0; k + 1 < LINE_POINTS; k++) {
                double ta = k / (double) (LINE_POINTS - 1), tb = (k + 1) / (double) (LINE_POINTS - 1);
                double fa = HydroClimate.smooth(0, RAMP, ta), fb = HydroClimate.smooth(0, RAMP, tb);
                lines.add(new double[]{px[k], pz[k], px[k + 1], pz[k + 1], up + (dn[0] - up) * fa, up + (dn[0] - up) * fb,
                        upW + (dn[1] - upW) * fa, upW + (dn[1] - upW) * fb});
            }
        }
        if (lines.isEmpty()) return null;
        double[] seg = new double[lines.size() * SEG_FIELDS];
        for (int k = 0; k < lines.size(); k++) System.arraycopy(lines.get(k), 0, seg, k * SEG_FIELDS, SEG_FIELDS);
        // The spill point and the head of the outlet river.
        long rim = g.flood.rim;
        double[] outlets;
        HydroReach out = m.channel(rim) > 0 ? m.reach(rim) : null;
        if (out != null) outlets = new double[]{m.x(rim), m.z(rim), out.px[0], out.pz[0]};
        else outlets = new double[]{m.x(rim), m.z(rim)};
        // Wet reaches near the lake: every channel on land that can pass within RIVER1 of a cut (the channels of a lake's
        // interior run under its water).
        ArrayList<HydroReach> rivers = new ArrayList<>();
        for (int j = j0 - RIVER_NODES; j <= j1 + RIVER_NODES; j++) for (int i = i0 - RIVER_NODES; i <= i1 + RIVER_NODES; i++) {
            long n = HydroModel.node(i, j);
            if (m.channel(n) != 2) continue;
            HydroReach r = m.reach(n);
            if (r != null && r.wet && r.end != HydroReach.INTO_LAKE && r.end != HydroReach.TERMINAL) rivers.add(r);
        }
        return new HydroShore(level, seg, outlets, rivers.toArray(new HydroReach[0]));
    }
    /** The lattice node a node drains to (its flow target, or its steepest neighbour where it drains into a basin), NONE. */
    private static long flowTarget(HydroModel m, long n) {
        long d = m.down(n);
        if (d != HydroModel.NONE && d != HydroModel.OCEAN_ID && d != HydroModel.BASIN_FLAG) return d;
        byte r = m.receiver(n);
        return r >= 0 && r < 8 ? HydroModel.nb(n, r) : HydroModel.NONE;
    }
    /** Largest hollow (no wet channel) draining into a node, or NONE. */
    private static long mainHollow(HydroModel m, long n) {
        long best = HydroModel.NONE; double ba = -1;
        for (Object d : m.donors(n)) if (d instanceof Long u && m.channel(u) != 2) {
            double a = m.area(u);
            if (a > ba || (a == ba && u < best)) { ba = a; best = u; }
        }
        return best;
    }
    /** {depth, half width} of the hollow leaving a node: from the area it drains, in full where the ground really is a
     * hollow - a dry channel, or a line of the lattice flow lying in a fold of the ground (lower than the ground on both
     * sides across it) - and a seeded share elsewhere (on an even slope every node drains the same way and the lines lie
     * side by side: equal cuts made a comb of parallel fingers); shallower on gentle ground (SLOPE_REF: a cut as deep on a
     * slope of 0.02 drowned a finger 150 blocks long). */
    private static double[] hollow(HydroModel m, long n, java.util.HashMap<Long, double[]> memo, double variation) {
        double[] v = memo.get(n);
        if (v != null) return v;
        double cells = Math.max(1, m.area(n) / HydroModel.CELL_KM2);
        double depth = Math.min(DEPTH_MAX, DEPTH_K * Math.pow(cells, DEPTH_EXP)), shape = 1;
        long t = flowTarget(m, n);
        if (t == HydroModel.NONE) depth = 0;
        else {
            double dx = m.x(t) - m.x(n), dz = m.z(t) - m.z(n), dl = Math.max(1e-6, Math.hypot(dx, dz));
            double slope = Math.max(0, m.h(n) - m.h(t)) / dl;
            if (m.channel(n) != 1) {
                // A fold of the ground is a hollow at full depth; elsewhere each line of the flow keeps a seeded share of
                // it (gullies of uneven size at uneven spacing, most of them faint - not a comb of equal cuts).
                double u = (HydroModel.hash(m.seed ^ SALT, HydroModel.ni(n), HydroModel.nj(n)) >>> 11) * 0x1.0p-53;
                shape = Math.max(HydroClimate.smooth(FOLD0, FOLD1, fold(m, n, t)), u * u);
            }
            depth *= shape * Math.min(1, slope / SLOPE_REF);
        }
        v = new double[]{depth, hollowWidth(m.seed, n, depth, variation)};
        memo.put(n, v);
        return v;
    }

    // Let adjacent valleys of the same depth have different flanks. Sample once at
    // each drainage node so neighbouring segments share endpoints and taper smoothly.
    static double hollowWidth(long seed, long node, double depth, double variation) {
        if (variation == 0 || depth == 0) return HW0 + HW_D * depth;
        double u = (HydroModel.hash(seed ^ 0x434F564557L, HydroModel.ni(node), HydroModel.nj(node)) >>> 11) * 0x1.0p-53;
        return HW0 + HW_D * Math.min(DEPTH_MAX, depth * (1 + .26 * variation * (2 * u - 1)));
    }
    /** How much a node lies in a fold of the ground across the way it drains (to its neighbour t): the lattice heights of
     * the neighbours on both sides above its own (blocks). Lattice heights only - sampling the block ground across every
     * line read new terrain far from the lake: half of the lake work on the first chunks of a fresh area (bench 02.12). */
    private static double fold(HydroModel m, long n, long t) {
        int di = HydroModel.ni(t) - HydroModel.ni(n), dj = HydroModel.nj(t) - HydroModel.nj(n), d = -1;
        for (int k = 0; k < 8; k++) if (HydroModel.DX[k] == di && HydroModel.DZ[k] == dj) d = k;
        if (d < 0) return 0;
        return 0.5 * (m.h(HydroModel.nb(n, (d + 2) & 7)) + m.h(HydroModel.nb(n, (d + 6) & 7))) - m.h(n);
    }

    static final int SEG_FIELDS = 8, SEG_CELL = 16, RIVER_CELL = 32, LINE_POINTS = 9, REACH = 64, RIVER_NODES = 3, MIN_COLUMNS = 400;
    /** Depth of a hollow: DEPTH_K x (lattice cells drained)^DEPTH_EXP, at most DEPTH_MAX; half width HW0 + HW_D x depth. */
    static final double DEPTH_K = 3.2, DEPTH_EXP = 0.35, DEPTH_MAX = 7, HW0 = 4, HW_D = 2.5;
    /** The cut reaches its full depth over the first RAMP of a hollow's line below a head (from its donors' depth). */
    static final double RAMP = 0.5;
    /** Slope from which a hollow takes its full depth (on gentler ground the depth falls with the slope: a cove reaches
     * at most about depth / SLOPE_REF blocks inland), and the fold of the ground (a node this far below its lattice
     * neighbours across its flow) over which a lattice flow line becomes a hollow. */
    static final double SLOPE_REF = 0.12, FOLD0 = 0.3, FOLD1 = 1.5;
    static final long SALT = 0x5A0E1C0BL;
    /** The cut fades out between BAND0 and BAND1 blocks of natural ground above the lake level. */
    static final double BAND0 = 6, BAND1 = 14;
    /** Clearance round the outlet and from the edge of a river channel: none within the first value, full beyond the second. */
    static final double RIM0 = 24, RIM1 = 56, RIVER0 = 6, RIVER1 = 14;
    /** Lowest ground a cut may leave (the native sea fill stands below Y63). */
    static final double FLOOR = HydroModel.SEA_LEVEL + 1;
}
