package dev.freshgenerator.core.hydro;

import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

/** Big waterfalls at the head of their gorges and lake shores drawn into the hollows of their slopes
 * (docs/hydrology-1.0.md, section 17). */
class HydroShapesTest {
    /** A plateau draining through one large river (a funnel toward z = 0) that leaves it over a 36-block step at x = 0,
     * a lowland below and the sea all round. */
    static HydroModelTest.Field plateau() {
        return new HydroModelTest.Field((x, z) -> {
            if (x < -2600 || x > 3600 || Math.abs(z) > 1600) return 50.0;
            return 66 + 0.004 * (3500 - x) + 36 * (1 - HydroClimate.smooth(-200, 200, x)) + 0.03 * Math.abs(z)
                    + 1.5 * HydroModelTest.noise(31, x / 90.0, z / 90.0);
        }, (x, z) -> x < -2600 || x > 3600 || Math.abs(z) > 1600 ? -0.5 : 0.3, 0.1, 0.3, 0.2);
    }

    /** A big waterfall of the plateau river (the first seed that draws one), as {model, reach, fall index}. */
    private static Object[] bigFall() {
        for (long seed = 1; seed <= 16; seed++) {
            HydroModel m = new HydroModel(plateau(), seed);
            for (int j = -8; j <= 8; j++) for (int i = -30; i <= 30; i++) {
                long n = HydroModel.node(i, j);
                if (m.channel(n) != 2 || m.bigFall(n) == 0) continue;
                HydroReach r = m.reach(n);
                if (r == null || !r.wet) continue;
                HydroReach.Profile p = r.profile(m);
                for (int f = 0; f < p.fallArcs.length; f++) if (p.big[f]) return new Object[]{m, r, f};
            }
        }
        return null;
    }

    @Test void bigWaterfallsFallIntoTheirGorges() throws Exception {
        Object[] found = bigFall();
        assertNotNull(found, "a big waterfall on the plateau river in 16 seeds");
        HydroModel m = (HydroModel) found[0];
        HydroReach r = (HydroReach) found[1];
        int f = (Integer) found[2];
        HydroReach.Profile p = r.profile(m);
        int height = p.fallTop[f] - p.poolLevel[f];
        double curtain = r.width(p.fallArcs[f]);
        double[] lip = r.pointAt(p.fallArcs[f]);
        System.out.printf("BIG seed %d lip %.0f,%.0f height %d curtain %.1f river %.1f-%.1f flow %.2f pool r %.1f depth %.1f%n", m.seed,
                lip[0], lip[1], height, curtain, r.w0, r.w1, m.flow(r.from), p.poolR[f], p.poolDepth[f]);
        assertTrue(height >= HydroModel.BIG_MIN - HydroReach.LIP_LOSS, "big fall height " + height);
        assertTrue(curtain >= HydroReach.LIP_MIN_WIDTH - 0.5 && curtain > 1.5 * r.w0, "curtain " + curtain + " over a river " + r.w0);
        assertTrue(p.poolR[f] >= curtain / 2, "the pool takes the curtain: r " + p.poolR[f] + " curtain " + curtain);
        // The river below runs in its gorge: the node below lies well under its natural level.
        assertTrue(m.water(r.to) <= m.h(r.to) - 1 - HydroReach.GORGE_MIN, "gorge below the fall: water " + m.water(r.to) + " ground " + m.h(r.to));
        // The network stays consistent.
        Map<String, Number> in = m.integrity(-2600, -1600, 3600, 1600);
        System.out.println("BIG_INTEGRITY " + in);
        assertEquals(0, in.get("falls_without_drop").intValue(), "falls without a drop " + in);
        assertEquals(0, in.get("junction_steps_3plus").intValue(), "junction steps " + in);
        assertEquals(0, in.get("nan_bed").intValue(), "NaN beds " + in);
        assertEquals(0, in.get("knick_falls_over_cap").intValue(), "knickpoints above their cap " + in);
        assertTrue(in.get("big_falls").intValue() >= 1, "big falls counted " + in);
        // Watertight round the fall: the pool, the spread channel above the lip and the gorge below.
        HydroField field = new HydroField(m);
        int n = 240, x0 = (int) lip[0] - n / 2, z0 = (int) lip[1] - n / 2;
        HydroField.Column[] grid = new HydroField.Column[n * n];
        double[] seq = new double[2 * n * n];
        for (int b = 0; b < n; b++) for (int a = 0; a < n; a++) {
            HydroField.Column c = new HydroField.Column();
            field.column(x0 + a, z0 + b, c);
            grid[a + n * b] = c;
            seq[2 * (a + n * b)] = c.terrain; seq[2 * (a + n * b) + 1] = c.water;
        }
        int wet = 0, leaks = 0;
        String example = null;
        for (int b = 1; b < n - 1; b++) for (int a = 1; a < n - 1; a++) {
            HydroField.Column c = grid[a + n * b];
            if (!c.wet()) continue;
            wet++;
            int level = c.effectiveWater();
            for (int d = 0; d < 4; d++) {
                HydroField.Column o = grid[a + (d == 0 ? 1 : d == 1 ? -1 : 0) + n * (b + (d == 2 ? 1 : d == 3 ? -1 : 0))];
                if (!o.wetIncludingSea() && o.terrain <= level) {
                    leaks++;
                    if (example == null) example = (x0 + a) + "," + (z0 + b) + " water " + level + " neighbour " + o.terrain + " kind " + o.kind;
                }
            }
        }
        assertTrue(wet > 300, "water round the fall: " + wet);
        assertTrue(leaks <= wet / 200, "leaking edges " + leaks + " of " + wet + ", e.g. " + example);
        // The same columns from a fresh model in reverse order on several threads.
        HydroField other = new HydroField(new HydroModel(plateau(), m.seed));
        double[] par = new double[seq.length];
        ExecutorService pool = Executors.newFixedThreadPool(4);
        List<Future<?>> jobs = new ArrayList<>();
        for (int t = 0; t < 4; t++) {
            int start = t;
            jobs.add(pool.submit(() -> {
                HydroField.Column c = new HydroField.Column();
                for (int i = n * n - 1 - start; i >= 0; i -= 4) { other.column(x0 + i % n, z0 + i / n, c); par[2 * i] = c.terrain; par[2 * i + 1] = c.water; }
            }));
        }
        for (Future<?> j : jobs) j.get();
        pool.shutdown();
        assertArrayEquals(seq, par, 0, "the same fall in any order and thread interleaving");
    }

    /** A bowl 420 blocks in radius on an island falling to the sea, its inner slopes folded into six spurs and six
     * hollows, tilted a little so that it spills on one side. */
    static HydroModelTest.Field foldedBowl() {
        return new HydroModelTest.Field((x, z) -> {
            double r = Math.hypot(x, z), th = Math.atan2(z, x);
            double base = r < 420 ? 70 + 0.06 * r : 95.2 - 0.03 * (r - 420);
            double fold = 5 * Math.cos(6 * th + r / 260.0) * HydroClimate.smooth(60, 220, r) * (1 - HydroClimate.smooth(380, 460, r));
            return base + fold + 0.004 * x + 1.2 * HydroModelTest.noise(41, x / 70.0, z / 70.0);
        }, (x, z) -> 0.3 - Math.hypot(x, z) / 2000.0, 0.1, 0.3, 0.2);
    }

    @Test void lakeShoresReachIntoTheHollowsOfTheirSlopes() throws Exception {
        HydroModel m = new HydroModel(foldedBowl(), 9);
        long pit = m.terminal(HydroModel.nodeAt(0, 0));
        HydroModel.Group g = m.decided(m.group(pit));
        assertEquals(HydroModel.Group.LAKE, g.state, "the bowl holds a lake");
        int level = m.water(g);
        HydroLakes.Mask mask = g.mask;
        assertNotNull(mask.shore, "the lake's shore is cut into its hollows");
        // The plain lake at the same level (natural ground, every channel left out) lies inside the shaped one.
        boolean[] excluded = new boolean[mask.w * mask.h];
        HydroLakes.Mask plain = HydroLakes.fill(m, g.interior, level, excluded, mask.x0, mask.z0, mask.w, mask.h);
        assertNotSame(HydroLakes.FAILED, plain);
        int outside = 0;
        for (int b = 0; b < mask.h; b++) for (int a = 0; a < mask.w; a++)
            if (plain.contains(mask.x0 + a, mask.z0 + b) && !mask.contains(mask.x0 + a, mask.z0 + b)) outside++;
        System.out.printf("SHORE level %d plain %d shaped %d (+%.1f%%) convexity %.3f -> %.3f%n", level, plain.count, mask.count,
                100.0 * (mask.count - plain.count) / plain.count, convexity(plain), convexity(mask));
        assertTrue(mask.count > plain.count * 1.01, "coves add water: " + plain.count + " -> " + mask.count);
        assertTrue(mask.count < plain.count * 1.6, "the lake keeps its size: " + plain.count + " -> " + mask.count);
        assertTrue(convexity(mask) < convexity(plain) - 0.01, "the shore is more indented");
        // Watertight: every lake column stands on ground at or below the water, every dry neighbour above it.
        HydroField field = new HydroField(m);
        HydroField.Column col = new HydroField.Column();
        int leaks = 0, dryLake = 0;
        String example = null;
        for (int b = 0; b < mask.h; b++) for (int a = 0; a < mask.w; a++) {
            int x = mask.x0 + a, z = mask.z0 + b;
            if (!mask.contains(x, z)) continue;
            field.column(x, z, col);
            if (col.terrain > level) dryLake++;
            for (int d = 0; d < 4; d++) {
                int nx = x + (d == 0 ? 1 : d == 1 ? -1 : 0), nz = z + (d == 2 ? 1 : d == 3 ? -1 : 0);
                if (mask.contains(nx, nz)) continue;
                field.column(nx, nz, col);
                if (!col.wetIncludingSea() && col.terrain <= level) {
                    leaks++;
                    if (example == null) example = nx + "," + nz + " terrain " + col.terrain + " base " + col.base + " kind " + col.kind;
                }
            }
        }
        assertEquals(0, dryLake, "lake columns above their water");
        assertEquals(0, leaks, "lake leaks, e.g. " + example);
        assertTrue(outside == 0, "the plain lake inside the shaped one: " + outside);
        Map<String, Number> in = m.integrity(-2200, -2200, 2200, 2200);
        assertEquals(0, in.get("lakes_without_water").intValue(), "lakes without water " + in);
        assertEquals(0, in.get("lake_outlets_detached").intValue(), "detached outlets " + in);
        // The same shore from a fresh model, columns asked in another order on several threads.
        HydroField a = new HydroField(new HydroModel(foldedBowl(), 9)), bField = new HydroField(new HydroModel(foldedBowl(), 9));
        int n = 400, x0 = -200, z0 = -200;
        double[] ra = new double[2 * n * n], rb = new double[2 * n * n];
        HydroField.Column c = new HydroField.Column();
        for (int i = 0; i < n * n; i++) { a.column(x0 + i % n, z0 + i / n, c); ra[2 * i] = c.terrain; ra[2 * i + 1] = c.water; }
        ExecutorService pool = Executors.newFixedThreadPool(4);
        List<Future<?>> jobs = new ArrayList<>();
        for (int t = 0; t < 4; t++) {
            int start = t;
            jobs.add(pool.submit(() -> {
                HydroField.Column cc = new HydroField.Column();
                for (int i = n * n - 1 - start; i >= 0; i -= 4) { bField.column(x0 + i % n, z0 + i / n, cc); rb[2 * i] = cc.terrain; rb[2 * i + 1] = cc.water; }
            }));
        }
        for (Future<?> j : jobs) j.get();
        pool.shutdown();
        assertArrayEquals(ra, rb, 0, "the same shore in any order and thread interleaving");
    }

    /** Area over the area of the convex hull of the mask's columns. */
    private static double convexity(HydroLakes.Mask mask) {
        List<long[]> pts = new ArrayList<>();
        for (int b = 0; b < mask.h; b++) for (int a = 0; a < mask.w; a++) {
            int x = mask.x0 + a, z = mask.z0 + b;
            if (!mask.contains(x, z)) continue;
            if (!mask.contains(x + 1, z) || !mask.contains(x - 1, z) || !mask.contains(x, z + 1) || !mask.contains(x, z - 1)) {
                pts.add(new long[]{x, z}); pts.add(new long[]{x + 1, z}); pts.add(new long[]{x, z + 1}); pts.add(new long[]{x + 1, z + 1});
            }
        }
        pts.sort((p, q) -> p[0] != q[0] ? Long.compare(p[0], q[0]) : Long.compare(p[1], q[1]));
        int k = 0, n = pts.size();
        long[][] hull = new long[2 * n][];
        for (int i = 0; i < n; i++) {
            while (k >= 2 && cross(hull[k - 2], hull[k - 1], pts.get(i)) <= 0) k--;
            hull[k++] = pts.get(i);
        }
        for (int i = n - 2, t = k + 1; i >= 0; i--) {
            while (k >= t && cross(hull[k - 2], hull[k - 1], pts.get(i)) <= 0) k--;
            hull[k++] = pts.get(i);
        }
        double area = 0;
        for (int i = 0; i + 1 < k; i++) area += (double) hull[i][0] * hull[i + 1][1] - (double) hull[i + 1][0] * hull[i][1];
        return mask.count / (Math.abs(area) / 2);
    }
    private static long cross(long[] o, long[] a, long[] b) { return (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0]); }
}
