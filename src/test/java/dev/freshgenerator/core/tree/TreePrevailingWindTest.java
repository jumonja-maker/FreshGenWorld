package dev.freshgenerator.core.tree;

import dev.freshgenerator.core.climate.WindField;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TreePrevailingWindTest {
    private static final long SEED = -6490283417007843928L;

    private static TreeSiteForces tree(long seed, int x, int z, double ground, double windGx, double windGz) {
        return TreeSiteForces.of(new TreeSiteForces.Site(seed, x, 129, z, "freshgenerator:dry_woodland",
                ground, 0, 0, .1, .1, 128, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
                0, .1, .7068289346140519, 0, 0, 0, 0, .5, null, windGx, windGz));
    }

    private static double turn(TreeSiteForces f, double angle) {
        return Math.atan2(f.windZ() * Math.cos(angle) - f.windX() * Math.sin(angle),
                f.windX() * Math.cos(angle) + f.windZ() * Math.sin(angle));
    }

    @Test void exposedAcaciaFavoursGrowthWithTheAverageFlow() {
        var tree = tree(SEED, -5120, -1889, 0, -.2972300052642822, .141981840133667);
        // Mean clear-weather vector sampled at this crown over 12 in-game days.
        double x = .12561110331580735, z = -.9920795586664336;
        assertTrue(x * tree.windX() + z * tree.windZ() > .9);
        assertTrue(tree.branchVigor(x, z) > tree.branchVigor(-x, -z));
    }

    @Test void persistentDirectionMatchesTheWeatherRegionAndIgnoresTimeAndLocalGroundEdits() {
        for (long seed : new long[]{SEED, 4973465418510362370L, 7816086013865205307L, 0, Long.MIN_VALUE}) {
            WindField weather = WindField.fromWorldSeed(seed);
            for (int x : new int[]{-29999950, -2561, -2560, -1, 0, 1, 2559, 2560, 29999950}) {
                int z = 17 - x;
                double angle = weather.baseAngle() + weather.regionalDeviation(x, z);
                assertEquals(angle, WindField.prevailingAngle(seed, x, z), 1e-14);
                var first = tree(seed, x, z, .5, .85, -.7);
                assertEquals(1.0, Math.hypot(first.windX(), first.windZ()), 1e-12);
                assertTrue(Math.abs(turn(first, angle)) <= Math.toRadians(23) + 1e-12);
                weather.gustAt(weather.phaseAt(204000), x, z);
                tree(~seed, z, x, .2, -.1, .3);
                var later = tree(seed, x, z, -.3, .85, -.7);
                assertEquals(first.windX(), later.windX());
                assertEquals(first.windZ(), later.windZ());
            }
        }
    }

    @Test void localVariationPersistsAndObliqueFlowTurnsTowardTheContour() {
        double base = WindField.prevailingAngle(SEED, 0, 0);
        double u = Math.cos(base), v = Math.sin(base);
        double flat = turn(tree(SEED, 0, 0, 0, 0, 0), base);
        assertEquals(flat, turn(tree(SEED, 0, 0, 0, u, v), base), 1e-12);
        assertEquals(flat, turn(tree(SEED, 0, 0, 0, -v, u), base), 1e-12);
        double left = turn(tree(SEED, 0, 0, 0, u - v, v + u), base) - flat;
        double right = turn(tree(SEED, 0, 0, 0, u + v, v - u), base) - flat;
        assertTrue(left < 0 && right > 0);
        assertEquals(left, -right, 1e-12);
        assertNotEquals(flat, turn(tree(SEED, 60, 0, 0, 0, 0),
                WindField.prevailingAngle(SEED, 60, 0)), 1e-5);
    }
}
