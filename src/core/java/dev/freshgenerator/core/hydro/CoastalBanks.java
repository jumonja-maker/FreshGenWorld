package dev.freshgenerator.core.hydro;

import dev.freshgenerator.core.GradientNoise;
import java.util.concurrent.atomic.AtomicReferenceArray;

import static dev.freshgenerator.core.hydro.HydroClimate.smooth;
import static dev.freshgenerator.core.hydro.HydroModel.SEA_LEVEL;

/** Grade the dry shoulders of low sea bluffs before containment and surface decoration.
 * The native shelf can drop a dozen blocks within one terrain cell. Interpolating that
 * drop directly gives a straight lip and parallel ledges along a whole row of cells. */
final class CoastalBanks {
    static final double TOP = SEA_LEVEL + 14;
    private static final int STEP = BaseTerrain.CELL, RANGE = 10;
    private static final double TOE = 1.6;
    private final BaseTerrain ground;
    private final GradientNoise exposure;
    private record Node(int x, int z, double distance) {}
    private final AtomicReferenceArray<Node> nodes = new AtomicReferenceArray<>(4096);
    static final double SHELF_BOTTOM = 43;
    private static final int RUN = 28;
    private record Shelf(int x, int z, double distance, double weight) {}
    private final AtomicReferenceArray<Shelf> shelf = new AtomicReferenceArray<>(4096);

    CoastalBanks(BaseTerrain ground, long seed) {
        this.ground = ground;
        exposure = new GradientNoise(seed ^ 0x434f415354L);
    }

    // Sample existing drainage corners only. No chunk reads or recursive water queries.
    // The finite radius is shorter than three cells, including across chunk boundaries.
    private double distance(int x, int z) {
        int slot = ((x >> 2) & 63) | (((z >> 2) & 63) << 6);
        Node n = nodes.get(slot);
        if (n != null && n.x == x && n.z == z) return n.distance;
        int best = RANGE * RANGE;
        double depth = 0;
        for (int dz = -2 * STEP; dz <= 2 * STEP; dz += STEP)
            for (int dx = -2 * STEP; dx <= 2 * STEP; dx += STEP) {
                int d = dx * dx + dz * dz;
                if (d >= RANGE * RANGE || d > best) continue;
                double drop = SEA_LEVEL - ground.corner(x + dx, z + dz);
                if (drop <= 2 || (d == best && drop <= depth) || ground.inputs().seaFree(x + dx, z + dz)) continue;
                best = d;
                depth = drop;
            }
        double result = Math.sqrt(best);
        // On the last dry cell, locate the waterline on the actual height profile.
        // A deep shelf can put the sea less than a block from its inland corner.
        // Using the full cell there left a continuous low wall facing the ocean.
        if (best == STEP * STEP) {
            double rise = Math.max(0, ground.corner(x, z) - SEA_LEVEL);
            result = Math.min(result, TOE + STEP * rise / (rise + depth));
        }
        nodes.set(slot, new Node(x, z, result));
        return result;
    }

    // Measure the low backshore independently from the plunge under water. Sample on
    // the same grid as drainage, using only the original height, never another chunk.
    private Shelf margin(int x, int z) {
        int slot = ((x >> 2) & 63) | (((z >> 2) & 63) << 6);
        Shelf n = shelf.get(slot);
        if (n != null && n.x == x && n.z == z) return n;
        int best = RUN * RUN;
        for (int dz = -RUN + STEP; dz < RUN; dz += STEP)
            for (int dx = -RUN + STEP; dx < RUN; dx += STEP) {
                int d2 = dx * dx + dz * dz;
                if (d2 < best && ground.corner(x + dx, z + dz) >= SEA_LEVEL - .5) best = d2;
            }
        double d = Math.sqrt(best), weight = 1 - smooth(16, RUN, d);
        if (weight > 0) {
            // A high bluff may have a narrow low ledge. Fade the entire apron out
            // near it, including on the seaward side of a projecting headland.
            int reach = ((int)d + 14) & -STEP;
            for (int dz = -reach; dz <= reach && weight > 0; dz += STEP)
                for (int dx = -reach; dx <= reach; dx += STEP) {
                    int r2 = dx * dx + dz * dz;
                    if (r2 > (d + 14) * (d + 14)) continue;
                    double h = ground.corner(x + dx, z + dz);
                    if (h <= SEA_LEVEL + 3.5) continue;
                    double cliff = smooth(SEA_LEVEL + 3.5, SEA_LEVEL + 8, h)
                            * (1 - smooth(8, 14, Math.sqrt(r2) - d));
                    weight = Math.min(weight, 1 - cliff);
                }
        }
        n = new Shelf(x, z, d, weight);
        shelf.set(slot, n);
        return n;
    }

    void shallows(int x, int z, HydroField.Column c) {
        double h = c.terrain;
        if (h <= SHELF_BOTTOM || h >= HydroModel.SEA_WATER || h != c.base || c.seaFree
                || c.kind != HydroField.NONE || c.water != HydroModel.NO_WATER
                || c.playa != HydroModel.NO_WATER || c.wetDistance <= 6) return;
        int a = x & -STEP, b = z & -STEP;
        Shelf nw = margin(a,b), ne = margin(a+STEP,b), sw = margin(a,b+STEP), se = margin(a+STEP,b+STEP);
        double u = (x - a) / (double) STEP, v = (z - b) / (double) STEP;
        double weight = (1-v)*((1-u)*nw.weight + u*ne.weight) + v*((1-u)*sw.weight + u*se.weight);
        if (weight <= 0) return;
        double d = (1-v)*((1-u)*nw.distance + u*ne.distance) + v*((1-u)*sw.distance + u*se.distance);
        // A broad, gently curved ramp with a locally varying run. Keep existing
        // shallower bars, leave at least one full water block and retain the deep shelf.
        double grade = .34 + .18 * exposure.fractal(x + 1357, z - 811, 36, 2);
        double target = Math.min(HydroModel.SEA_WATER - .06, SEA_LEVEL - .36 - d * (grade + .008 * d));
        if (target <= h || ground.inputs().riftShore(x,z)) return;
        // The pocket classifier samples on an 8-block grid. Cutting off the entire
        // ramp there can create a vertical wall right beside a low sandy rim.
        // Continue just its inshore part, fading out towards the deeper centre.
        if (!ground.inputs().openShelf(x,z)) {
            if (d >= 16 || !ground.inputs().coastalBank(x,z)) return;
            weight *= 1 - smooth(8, 16, d);
        }
        c.terrain += (target - h) * weight * smooth(SHELF_BOTTOM, 48, h) * smooth(6, 14, c.wetDistance);
    }

    void apply(int x, int z, HydroField.Column c) {
        double h = c.terrain;
        if (h <= SEA_LEVEL || h >= TOP || c.seaFree || c.kind != HydroField.NONE
                || c.water != HydroModel.NO_WATER || c.playa != HydroModel.NO_WATER
                || c.wetDistance <= 6 || Math.abs(c.base - h) >= 1.5) return;
        int a = x & -STEP, b = z & -STEP;
        double u = (x - a) / (double) STEP, v = (z - b) / (double) STEP;
        double d = (1 - v) * ((1 - u) * distance(a, b) + u * distance(a + STEP, b))
                + v * ((1 - u) * distance(a, b + STEP) + u * distance(a + STEP, b + STEP));
        if (d >= RANGE) return;

        // Vary the run of the slope along the shore. Keep the toe dry, fade back
        // into the inland surface and leave tall natural cliffs and gentle beaches.
        double run = d - TOE + 2.8 * exposure.value(x / 12., z / 12.)
                + 1.55 * exposure.value((x + z) / 6., (z - x) / 6.);
        double target = SEA_LEVEL + .12 + .82 * Math.max(0, run);
        if (target >= h || !ground.inputs().coastalBank(x, z) || ground.inputs().riftShore(x, z)) return;
        double weight = smooth(SEA_LEVEL, SEA_LEVEL + 2.5, h) * (1 - smooth(SEA_LEVEL + 7, TOP, h))
                * (1 - smooth(6, RANGE, d)) * smooth(6, 14, c.wetDistance)
                * (1 - smooth(.02, 1.5, Math.abs(c.base - h)));
        c.terrain -= weight * (h - target);
    }
}
