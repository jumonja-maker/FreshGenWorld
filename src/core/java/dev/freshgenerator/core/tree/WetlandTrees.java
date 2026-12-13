package dev.freshgenerator.core.tree;

import dev.freshgenerator.core.GradientNoise;

/** Response of existing tree species to a flooded stand. Heights are budgets for the live growth
 * solver (also used during sapling replay), never a second, prebuilt tree or a new wood family. */
final class WetlandTrees {
    private WetlandTrees() {}

    static double height(TreeSiteForces.Site s, double h, double water, double exposure, boolean stilt) {
        double vigour = s.cohort(), shelter = (1 - exposure) * (.42 + .58 * s.stand().interiority());
        double flooded = Math.clamp(-s.aboveWater() / 3, 0, 1);
        double hummock = water * (1 - flooded);
        // Favour sheltered, moist banks. Permanently submerged roots get less aeration.
        double patch = GradientNoise.unit(s.seed() ^ 0x574554544f50L, s.x(), s.z());
        if (stilt) {
            double canopy = 8 + 9 * vigour + 5 * shelter + 3 * hummock + 4 * (patch - .5);
            double target = (.42 * h + .58 * canopy) * (1 - .23 * flooded);
            return Math.max(6, target * (.74 + .26 * Math.clamp(3.5 * vigour, 0, 1)));
        }
        return h * (.81 + .18 * shelter + .21 * hummock + .16 * (patch - .5));
    }

    static int launch(TreeSiteForces.Site s) {
        // Reserve a larger clear trunk on older trees and lift arches over the water line.
        double depth = Math.clamp(-s.aboveWater(), 0, 3);
        return Math.clamp((int) Math.round(2 + 2 * s.cohort() + depth), 2, 5);
    }
}
