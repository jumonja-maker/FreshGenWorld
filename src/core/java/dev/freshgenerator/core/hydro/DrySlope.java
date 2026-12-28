package dev.freshgenerator.core.hydro;

import static dev.freshgenerator.core.hydro.BaseTerrain.CELL;
import static dev.freshgenerator.core.hydro.HydroClimate.smooth;

/** Round narrow knobs on a hillside where short peaks in the native offset
 * and the mountain uplift coincide. Sample the original lattice only, never
 * a neighbouring HydroField column. One small cache per worker and world. */
final class DrySlope {
    private static final int SIDE = 16;
    private final long[] keys = new long[SIDE * SIDE];
    private final double[] cuts = new double[SIDE * SIDE];
    private final double[] corners = new double[4];
    private long cell;

    DrySlope() { clear(); }

    void clear() {
        java.util.Arrays.fill(keys, Long.MIN_VALUE);
        cell = Long.MIN_VALUE;
    }

    void apply(BaseTerrain ground, int x, int z, HydroField.Column c) {
        if (c.base <= 68 || c.base >= 144 || c.seaFree || c.kind != HydroField.NONE
                || c.water != HydroModel.NO_WATER || c.playa != HydroModel.NO_WATER
                || c.hold != HydroModel.NO_WATER || c.wetDistance <= 10 || c.terrain > c.base
                || c.base - c.terrain >= 3) return;
        int a = x & -CELL, b = z & -CELL;
        long k = key(a, b);
        if (cell != k) {
            corners[0] = shoulder(ground, a, b);
            corners[1] = shoulder(ground, a + CELL, b);
            corners[2] = shoulder(ground, a, b + CELL);
            corners[3] = shoulder(ground, a + CELL, b + CELL);
            cell = k;
        }
        double u = (x - a) / (double) CELL, v = (z - b) / (double) CELL;
        double cut = (1 - v) * ((1 - u) * corners[0] + u * corners[1])
                + v * ((1 - u) * corners[2] + u * corners[3]);
        if (cut <= 0) return;
        cut *= smooth(68, 74, c.base) * (1 - smooth(116, 144, c.base)) * smooth(10, 18, c.wetDistance);
        // A pre-existing dry cut takes precedence. Never excavate it twice.
        c.terrain = Math.min(c.terrain, c.base - cut);
    }

    private static long key(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }

    // Taper the correction across the four neighbouring nodes to avoid
    // replacing a sharp apex with a dimple. Never blur the height field itself.
    private double shoulder(BaseTerrain g, int x, int z) {
        return .6 * cut(g, x, z) + .1 * (cut(g, x - CELL, z) + cut(g, x + CELL, z)
                + cut(g, x, z - CELL) + cut(g, x, z + CELL));
    }

    private double cut(BaseTerrain g, int x, int z) {
        int slot = (x / CELL & (SIDE - 1)) + SIDE * (z / CELL & (SIDE - 1));
        long k = key(x, z);
        if (keys[slot] != k) {
            cuts[slot] = prominence(g, x, z);
            keys[slot] = k;
        }
        return cuts[slot];
    }

    static double prominence(BaseTerrain g, int x, int z) {
        double h = g.corner(x, z);
        int r = 2 * CELL;
        double west = g.corner(x - r, z), east = g.corner(x + r, z);
        double across = h - .5 * (west + east);
        if (across <= 0) return 0;
        double north = g.corner(x, z - r), south = g.corner(x, z + r);
        double along = h - .5 * (north + south), excess = .5 * (along + across);
        if (along <= 0 || excess <= .4) return 0;
        double rise = Math.max(Math.max(Math.abs(h - west), Math.abs(h - east)),
                Math.max(Math.abs(h - north), Math.abs(h - south)));
        if (rise >= 14) return 0;
        // A plane cancels in every opposing pair. A ridge still has a
        // supporting direction, including when it runs across the grid.
        double first = h - .5 * (g.corner(x - r, z - r) + g.corner(x + r, z + r));
        double second = h - .5 * (g.corner(x - r, z + r) + g.corner(x + r, z - r));
        double least = Math.min(Math.min(first, second), Math.min(across, along));
        if (least <= 0 || g.inputs().formRise(x, z) > 0 || g.inputs().seaFree(x, z)) return 0;
        double local = h - .25 * (g.corner(x - CELL, z) + g.corner(x + CELL, z)
                + g.corner(x, z - CELL) + g.corner(x, z + CELL));
        return Math.clamp(.55 * excess + .45 * local, 0, 3) * smooth(.4, 2, excess)
                * smooth(0, .85, least) * (1 - smooth(9, 14, rise));
    }
}
