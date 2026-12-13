package dev.freshgenerator.core.tree;

import dev.freshgenerator.core.GradientNoise;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/** Falling-tree geometry. The terrain callback uses horizontal offsets from the stump and absolute Y. */
public final class TreeFallPhysics {
    private TreeFallPhysics() { }
    public static final int NO_GROUND = Integer.MIN_VALUE;

    /** First moments in quarter-leaf units. Integer sums keep the result independent of traversal order. */
    public static final class Mass {
        private long x, z, weight;
        private void add(int dx, int dz, int w) {
            x += (long) dx * w;
            z += (long) dz * w;
            weight += w;
        }
        public void addWood(int dx, int dz, int radius, boolean surfaceRoot) {
            if (!surfaceRoot) add(dx, dz, 4 * radius * radius);
        }
        public void addLeaf(int dx, int dz) { add(dx, dz, 1); }
        public double leanX() { return weight == 0 ? 0 : (double) x / weight; }
        public double leanZ() { return weight == 0 ? 0 : (double) z / weight; }
        public double leanMagnitude() { return Math.hypot(leanX(), leanZ()); }
    }

    /** A sheltered, upright tree has no resolved lean. Only in that case use the prevailing wind of the region. */
    public static double angle(Mass mass, double downX, double downZ, double undermineX, double undermineZ,
                               long seed, int x, int z) {
        double vx = 0.50 * mass.leanX() + 0.35 * downX + 0.55 * undermineX;
        double vz = 0.50 * mass.leanZ() + 0.35 * downZ + 0.55 * undermineZ;
        if (Math.hypot(vx, vz) < 0.25)
            return Math.TAU * GradientNoise.unit(seed ^ 0x57A7_54EEL, x >> 8, z >> 8);
        return Math.atan2(vz, vx);
    }

    public record Segment(int x, int y, int z, int radius, int gap) {
        public boolean contact() { return gap == 0; }
    }
    public record Plan(double angle, List<Segment> trunk) {
        public Plan { trunk = List.copyOf(trunk); }
    }
    @FunctionalInterface public interface Terrain {
        /** Return the natural supporting surface beneath plants or water, or NO_GROUND for an unsafe column. */
        int ground(int dx, int dz, int referenceY);
    }

    /** The caller tests the complete footprint without writing any blocks. No proposal survives a failed check. */
    public static Plan planLaydown(double baseAngle, int trunkHeight, int baseRadius, boolean uprooted, int groundY,
                                   Terrain terrain, Predicate<Plan> fits) {
        if (trunkHeight < 4 || !Double.isFinite(baseAngle)) return null;
        int length = Math.clamp(Math.round(trunkHeight * 0.78), 4, 16);
        for (int degrees : new int[]{0, 22, -22, 45, -45}) {
            double angle = baseAngle + Math.toRadians(degrees);
            Plan plan = along(angle, length, baseRadius, uprooted ? 1 : 2, groundY, terrain);
            if (plan != null && fits.test(plan)) return plan;
        }
        return null;
    }

    private static Plan along(double angle, int length, int baseRadius, int offset, int groundY, Terrain terrain) {
        double vx = Math.cos(angle), vz = Math.sin(angle);
        double share = Math.abs(vx) / (Math.abs(vx) + Math.abs(vz));
        int[] x = new int[length], z = new int[length], ground = new int[length];
        for (int i = 0; i < length; i++) {
            // Exactly one horizontal step per segment. Vertical steps get an elbow in the block writer.
            int t = i + offset, nx = (int) Math.round(t * share);
            x[i] = vx < 0 ? -nx : nx;
            z[i] = vz < 0 ? nx - t : t - nx;
            if (Math.abs(x[i]) > 16 || Math.abs(z[i]) > 16) { length = i; break; }
            int ref = i == 0 ? groundY : ground[i - 1];
            ground[i] = terrain.ground(x[i], z[i], ref);
            if (ground[i] == NO_GROUND || i == 0 && Math.abs(ground[i] - groundY) > 3) return null;
            // A true uphill wall can break the tip. Climbing out of a gully must not truncate a bridge.
            if (i >= 4 && ground[i] - ref > 1 && ground[i] > ground[0] + 1) { length = i; break; }
        }
        int[] y = new int[length];
        if (!fit(ground, y, length, 0)) {
            // At most one gentle bend, only over a crest. Never bend down into a long unsupported hollow.
            boolean seated = false;
            for (int k = 1; k < length - 1; k++) {
                if (ground[k] <= line(ground, 0, length - 1, k)) continue;
                if (fit(ground, y, length, k)) { seated = true; break; }
            }
            if (!seated) return null;
        }
        int thick = Math.clamp(baseRadius, 3, 6), tip = Math.max(2, thick - 3);
        List<Segment> trunk = new ArrayList<>(length);
        for (int i = 0; i < length; i++) {
            int radius = thick - (int) Math.round((thick - tip) * (double) i / (length - 1));
            trunk.add(new Segment(x[i], y[i] + 1, z[i], radius, y[i] - ground[i]));
        }
        return new Plan(angle, trunk);
    }

    private static int line(int[] g, int a, int b, int i) {
        return g[a] + (int) Math.round((double) (i - a) * (g[b] - g[a]) / (b - a));
    }

    private static boolean fit(int[] g, int[] y, int n, int pivot) {
        int open = 0;
        for (int i = 0; i < n; i++) {
            y[i] = i < pivot ? line(g, 0, pivot, i) : line(g, pivot, n - 1, i);
            if (i > 0 && Math.abs(y[i] - y[i - 1]) > 1) return false;
            int gap = y[i] - g[i];
            if (gap < 0 || gap > 3) return false;
            if (gap == 0) open = 0;
            else if (++open > 3) return false;
        }
        return true;
    }
}
