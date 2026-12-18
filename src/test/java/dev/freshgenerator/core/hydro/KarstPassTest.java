package dev.freshgenerator.core.hydro;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class KarstPassTest {
    private static final HydroInputs TOWERS = new HydroInputs() {
        public double height(int x, int z) { return 73 + formRise(x, z); }
        public double continents(int x, int z) { return .25; }
        public double temperature(int x, int z) { return .5; }
        public double moisture(int x, int z) { return .6; }
        public double erosion(int x, int z) { return 0; }
        public double formRise(int x, int z) {
            double east = Math.hypot(x - 24, z - 10), west = Math.hypot(x - 22, z + 15);
            return Math.max(0, Math.min(64, (11 - Math.min(east, west)) * 10));
        }
    };

    @Test void oversteeredLoopFindsThePassBetweenTwoTowers() {
        double[] x = new double[25], z = new double[x.length];
        for (int i = 0; i < x.length; i++) {
            x[i] = 2 * i;
            z[i] = 13 * Math.sin(Math.PI * i / 24);
        }
        assertTrue(TOWERS.formRise((int)x[12], (int)z[12]) > 50);
        HydroReach.routeBetweenTowers(TOWERS, x, z, 5);
        assertEquals(0, x[0]);
        assertEquals(0, z[0]);
        assertEquals(48, x[24]);
        assertEquals(0, z[24], 1e-12);
        for (int i = 1; i < x.length; i++) {
            assertTrue(x[i] > x[i-1]);
            assertEquals(0, TOWERS.formRise((int)x[i], (int)Math.floor(z[i])));
        }
        double[] after = z.clone();
        HydroReach.routeBetweenTowers(TOWERS, x, z, 5);
        assertArrayEquals(after, z);
    }

    @Test void widePoolLeavesRockStandingOutsideTheFlowingThroat() {
        assertTrue(HydroField.towerBank(63.3, 7.5, 63.54, 64));
        assertFalse(HydroField.towerBank(63.3, 1.1, 63.54, 64));
        assertFalse(HydroField.towerBank(0, 7.5, 63.54, 64));
        assertFalse(HydroField.towerBank(1.25, 4, 60, 64));
    }
}
