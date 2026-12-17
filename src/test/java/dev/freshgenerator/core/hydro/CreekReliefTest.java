package dev.freshgenerator.core.hydro;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CreekReliefTest {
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
}
