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
    private static final int POCKET_LIMIT = 16, POCKET_FLOOR = HydroModel.SEA_WATER - 12;
    private static final double BACKSHORE = SEA_LEVEL + .4;
    private record Pocket(int x, int z, double target) {}
    private final AtomicReferenceArray<Pocket> pockets = new AtomicReferenceArray<>(4096);

    CoastalBanks(BaseTerrain ground, long seed) {
        this.ground = ground;
        exposure = new GradientNoise(seed ^ 0x434f415354L);
    }

    // A few shelf nodes can be stranded behind the beach ridge. Interpolating
    // them as open seafloor cuts a square well up to 15 blocks below the rim.
    // Work on the original lattice, before the shallow-water ramp. Keep deeper
    // pockets wet and only round off tiny one-block hollows on the dry beach.
    void backshore(int x, int z, HydroField.Column c) {
        // Blending two unchanged valley floors can round one ULP below the
        // input. Do not leave a full-depth pit at that one column.
        if (Math.abs(c.terrain - c.base) > Math.ulp(c.base) || c.base < POCKET_FLOOR || c.base >= BACKSHORE
                || c.seaFree || c.kind != HydroField.NONE
                || c.water != HydroModel.NO_WATER || c.playa != HydroModel.NO_WATER || c.hold != HydroModel.NO_WATER
                || c.wetDistance <= 6) return;
        int a = x & -STEP, b = z & -STEP;
        double u = (x-a) / (double) STEP, v = (z-b) / (double) STEP;
        double nw = target(a,b), ne = target(a+STEP,b), sw = target(a,b+STEP), se = target(a+STEP,b+STEP);
        double goal = Math.max(Math.max(nw, ne), Math.max(sw, se));
        if (goal > HydroModel.SEA_WATER && c.base <= HydroModel.SEA_WATER - 2) return;
        if (goal <= c.base || !ground.inputs().coastalBank(x,z) || ground.inputs().riftShore(x,z)) return;
        // Weight only the contributing corners. The low side of a cell can
        // touch a different water body across a dry diagonal saddle.
        double strength = (1-v)*((nw == goal ? 1-u : 0) + (ne == goal ? u : 0))
                + v*((sw == goal ? 1-u : 0) + (se == goal ? u : 0));
        double weight = goal == BACKSHORE ? smooth(0,.5,strength) : .65 * strength;
        c.terrain += (goal-c.base) * weight * smooth(6,14,c.wetDistance);
    }

    private double target(int x, int z) {
        double h = ground.corner(x,z);
        if (h >= BACKSHORE || h < POCKET_FLOOR) return 0;
        int slot = ((x >> 2) & 63) | (((z >> 2) & 63) << 6);
        Pocket p = pockets.get(slot);
        if (p != null && p.x == x && p.z == z) return p.target;
        double goal = h <= HydroModel.SEA_WATER ? pocketTarget(x,z,h) : rimTarget(x,z);
        pockets.set(slot, new Pocket(x,z,goal));
        return goal;
    }

    // Include the low, already dry lip of a tiny pocket or raising its centre
    // alone leaves a one-block trench around it. Do not recurse through dry nodes.
    private double rimTarget(int x, int z) {
        for (int k = 0; k < 4; k++) {
            int px = x + (k == 0 ? STEP : k == 1 ? -STEP : 0);
            int pz = z + (k == 2 ? STEP : k == 3 ? -STEP : 0);
            if (ground.corner(px,pz) <= HydroModel.SEA_WATER && target(px,pz) == BACKSHORE) return BACKSHORE;
        }
        return 0;
    }

    private double pocketTarget(int x, int z, double h) {
        int[] xs = new int[POCKET_LIMIT], zs = new int[POCKET_LIMIT];
        xs[0] = x; zs[0] = z;
        double low = h, rim = h;
        int count = 1;
        for (int i = 0; i < count; i++) {
            next: for (int k = 0; k < 4; k++) {
                int px = xs[i] + (k == 0 ? STEP : k == 1 ? -STEP : 0);
                int pz = zs[i] + (k == 2 ? STEP : k == 3 ? -STEP : 0);
                for (int j = 0; j < count; j++) if (xs[j] == px && zs[j] == pz) continue next;
                double n = ground.corner(px,pz);
                if (n < POCKET_FLOOR || n > SEA_LEVEL + 7) return 0;
                if (n > HydroModel.SEA_WATER) {
                    rim = Math.max(rim,n);
                    continue;
                }
                if (count == POCKET_LIMIT) return 0;
                low = Math.min(low,n);
                xs[count] = px; zs[count++] = pz;
            }
        }
        if (rim < SEA_LEVEL + 1.5 || rim-low < 3.5) return 0;
        for (int i = 0; i < count; i++) {
            if (ground.inputs().seaFree(xs[i],zs[i]) || !ground.inputs().coastalBank(xs[i],zs[i])
                    || ground.inputs().riftShore(xs[i],zs[i])) return 0;
        }
        return count <= 4 && low > HydroModel.SEA_WATER - 2 ? BACKSHORE : HydroModel.SEA_WATER;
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
        if (h <= SHELF_BOTTOM || h >= SEA_LEVEL || h != c.base || c.seaFree
                || c.kind != HydroField.NONE || c.water != HydroModel.NO_WATER
                || c.playa != HydroModel.NO_WATER || c.wetDistance <= 6) return;
        if (h >= HydroModel.SEA_WATER) {
            // A lone interpolation corner barely above the waterline becomes a square
            // of dry soil in the inlet. Preserve even diagonal bars and offshore forms.
            if (h == HydroModel.SEA_WATER || ((x | z) & (STEP - 1)) != 0
                    || c.hold != HydroModel.NO_WATER) return;
            for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dz == 0) continue;
                if (ground.at(x + dx, z + dz) > HydroModel.SEA_WATER) return;
            }
            if (ground.inputs().coastalBank(x, z) && !ground.inputs().riftShore(x, z))
                c.terrain = HydroModel.SEA_WATER - .06;
            return;
        }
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
