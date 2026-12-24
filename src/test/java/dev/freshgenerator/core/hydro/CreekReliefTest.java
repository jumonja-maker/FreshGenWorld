package dev.freshgenerator.core.hydro;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CreekReliefTest {
    @Test void creekPoolsKeepRifflesShoreAndJointsAndScourTheOutsideOfBends() {
        assertEquals(0., HydroReach.creekScour(0, -.02, -1, 1));
        assertEquals(0., HydroReach.creekScour(.76, -.02, 1, 1));
        assertEquals(0., HydroReach.creekScour(.2, -.02, 1, 0));
        double outer = HydroReach.creekScour(.55, -.02, 1, 1);
        double inner = HydroReach.creekScour(.55, .02, 1, 1);
        double floor = 61 + 1.4 * .55 * .55;
        assertTrue(floor - outer < 61 && floor - inner > 61);
        for (int i = 0; i <= 76; i++) {
            double cut = HydroReach.creekScour(i / 100., -.02, 1, 1);
            assertTrue(cut >= 0 && cut < 1);
        }
    }

    @Test void creekBanksKeepTheDryShelfAndAMorePronouncedOuterBend() {
        assertEquals(62.4, HydroReach.creekBank(62.4, 62, 0, .02, -1, 1));
        assertEquals(64.4, HydroReach.creekBank(64.4, 62, 3.5, 0, 0, 1));
        assertEquals(64.4, HydroReach.creekBank(64.4, 62, 1, 0, 0, 0));
        double inner = HydroReach.creekBank(64.4, 62, 1, .02, 0, 1);
        double outer = HydroReach.creekBank(64.4, 62, 1, -.02, 0, 1);
        assertTrue(63.4 <= inner && inner < outer && outer < 64.4);
    }

    @Test void confinedUplandCreeksKeepBendsButFlatBasinsDoNot() {
        assertEquals(0., HydroReach.torrentWeight(.01, 190));
        assertEquals(0., HydroReach.torrentWeight(.06, 95));
        assertTrue(HydroReach.torrentWeight(.06, 155) > .5);
        assertEquals(1., HydroReach.torrentWeight(.25, 95));
    }

    @Test void longStraightCreekBowsBetweenUnchangedJointsOnly() {
        double[] x = new double[17], z = new double[17];
        for (int i = 0; i < x.length; i++) x[i] = 2 * i;
        double[] original = x.clone();
        HydroReach.softenStraightRun(x, z, 3, 1, 0);
        assertArrayEquals(original, x);
        for (int i : new int[]{0, 1, 15, 16}) assertEquals(0., z[i]);
        assertTrue(z[8] > 1);
        z[8] = 2;
        double[] curved = z.clone();
        HydroReach.softenStraightRun(x, z, 3, 1, 0);
        assertArrayEquals(curved, z);
        z[8] = 0;
        curved = z.clone();
        HydroReach.softenStraightRun(x, z, 3, 0, 0);
        HydroReach.softenStraightRun(x, z, 8, 1, 0);
        assertArrayEquals(curved, z);
    }

    @Test void smallStreamBendsMeetAtTheSameNode() {
        double[] x = {1204, 1236}, z = {2800, 2798};
        double[] nextX = {1236, 1268}, nextZ = {2798, 2802};
        HydroReach.meander(x, z, 2, 3, 0, .1, 817);
        HydroReach.meander(nextX, nextZ, 3, 7, .1, 1, 817);
        assertEquals(x[1], nextX[0], 1e-9);
        assertEquals(z[1], nextZ[0], 1e-9);
        assertNotEquals(2798., z[1]);
    }

    @Test void dryPoolApronTapersWithoutRemovingLipOrFollowingLowerRiffle() {
        var p = new HydroReach.Profile(new int[]{104,104,104,100,100,100,100,99}, new double[8],
                new double[]{2.5}, new double[]{0}, new double[]{0}, new double[]{4}, new double[]{3},
                new double[]{1}, new double[]{0}, new int[]{100}, new int[]{104}, 4);
        assertEquals(107., HydroReach.poolApron(p, 0, 5, 2, 0, 107));
        assertEquals(107., HydroReach.poolApron(p, 0, 5, 7, 0, 107));
        assertEquals(107., HydroReach.poolApron(p, 0, 15, 5, 0, 107));
        assertEquals(107., HydroReach.poolApron(p, 0, 4, 2, 1, 107));
        assertTrue(HydroReach.poolApron(p, 0, 4, 2, 3.25, 107) < 104);
        assertTrue(HydroReach.poolApron(p, 0, 4, 2.7, 3.25, 107) < 104);
        assertEquals(107., HydroReach.poolApron(p, 0, 4, 2.7, 0, 107));
        double near = HydroReach.poolApron(p, 0, 5, 5, 0, 107);
        assertTrue(near > 101 && near < 105);
        assertEquals(100., HydroReach.poolApron(p, 0, 5, 5, 0, 100));
    }

    @Test void highFallRoundsDryShouldersWithoutLoweringTheLipRidgeOrFollowingRiffle() {
        int[] water = new int[24];
        java.util.Arrays.fill(water, 0, 12, 136);
        java.util.Arrays.fill(water, 12, 16, 107);
        java.util.Arrays.fill(water, 16, 24, 106);
        var p = new HydroReach.Profile(water, new double[24], new double[]{11.5},
                new double[]{4}, new double[]{0}, new double[]{7}, new double[]{6},
                new double[]{1}, new double[]{0}, new int[]{107}, new int[]{136}, 30);
        double shoulder = HydroReach.fallShoulder(p, 0, 7, 11, 5, 144, 141);
        assertTrue(shoulder > 109 && shoulder < 125);
        assertTrue(HydroReach.fallShoulder(p, -5, 7, 6, 5, 144, 141) > shoulder);
        assertEquals(141., HydroReach.fallShoulder(p, 0, 3, 11, 1, 141, 141));
        assertEquals(159., HydroReach.fallShoulder(p, 0, 7, 11, 5, 159, 159));
        assertEquals(141., HydroReach.fallShoulder(p, 0, 24, 11, 5, 141, 141));
        assertEquals(123., HydroReach.fallShoulder(p, 4, 7, 16, 5, 123, 123));
        assertEquals(108., HydroReach.fallShoulder(p, 0, 7, 11, 5, 108, 141));
        // A shelf one block outside the lip is already much lower than
        // the surrounding terrain. Never take the slope allowance twice.
        assertEquals(120., HydroReach.fallShoulder(p, 0, 7, 11, 2.11, 120, 141));
        assertTrue(HydroReach.fallShoulder(p, 0, 7, 11, 2.11, 140, 141) >= 141 - 5 * (2.11 - 1.05));
        var bend = new HydroReach.Profile(water, new double[24], new double[]{11.5},
                new double[]{4}, new double[]{0}, new double[]{7}, new double[]{6},
                new double[]{1}, new double[]{0}, new int[]{115}, new int[]{136}, 30);
        double lowBank = HydroReach.fallShoulder(bend, 0, 7, 11, 6.9, 136, 136);
        assertTrue(lowBank >= 128 && lowBank < 136);
    }

    @Test void lowlandStraightReachGetsGentleBendWithExactEndpointsAndTangents() {
        double[] x = new double[17], z = new double[17];
        for (int i = 0; i < x.length; i++) { x[i] = 2 * i; z[i] = 2 * i; }
        double x0 = x[0], z0 = z[0], x1 = x[1], z1 = z[1], xn1 = x[15], zn1 = z[15], xn = x[16], zn = z[16];
        HydroReach.softenLowlandStraightRun(x, z, 4.0, 0x123456789ABCDEFL);
        assertEquals(x0, x[0], 1e-12); assertEquals(z0, z[0], 1e-12);
        assertEquals(x1, x[1], 1e-12); assertEquals(z1, z[1], 1e-12);
        assertEquals(xn1, x[15], 1e-12); assertEquals(zn1, z[15], 1e-12);
        assertEquals(xn, x[16], 1e-12); assertEquals(zn, z[16], 1e-12);
        double maxDev = 0;
        double dx = xn - x0, dz = zn - z0, len = Math.hypot(dx, dz);
        double nx = -dz / len, nz = dx / len;
        for (int i = 1; i < x.length - 1; i++) {
            maxDev = Math.max(maxDev, Math.abs((x[i] - x0) * nx + (z[i] - z0) * nz));
        }
        assertTrue(maxDev > 1.2, "Straight 45-deg lowland reach must deviate naturally from its chord, got " + maxDev);
    }
}
