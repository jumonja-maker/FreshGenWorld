package dev.freshgenerator.core.hydro;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HydroMouthRegressionTest {
    @Test void finalBendFindsTheOpenWaterBehindABar() {
        // The ocean is to the side of the projected end. A one-column depression on
        // the original axis must not attract the river away from the real shoreline.
        var m = new HydroModel(new HydroModelTest.Field(
                (x, z) -> z >= 12 ? 58.0 : x == 4 && z == 0 ? 59.0 : 65.0,
                (x, z) -> -.5, .2, .4, 0), 42);
        double[] x = {-24,-22,-20,-18,-16,-14,-12,-10,-8,-6,-4,-2,0};
        double[] z = new double[x.length];
        HydroReach.landfall(m, x, z);
        int n = x.length - 1;
        assertEquals(-24, x[0]);
        assertEquals(0, z[0]);
        assertTrue(z[n] >= 12);
        assertTrue(m.terrain.at(x[n], z[n]) < HydroModel.SEA_WATER);
        for (int i = 1; i <= n; i++) {
            assertTrue(z[i] >= z[i - 1]);
            assertTrue(Math.hypot(x[i]-x[i-1],z[i]-z[i-1]) < 4);
        }
        double[] wetX = x.clone(), wetZ = z.clone();
        HydroReach.landfall(m, x, z);
        assertArrayEquals(wetX, x);
        assertArrayEquals(wetZ, z);
    }

    @Test void shortCurvedShelfCanStillOpenIntoTheSea() {
        // Two samples one step apart along a bend have a chord shorter than STEP.
        var s = List.of(new double[]{6095.344, 6164.105, 2.276, 62},
                new double[]{6100.948, 6158.406, 2.267, 62},
                new double[]{6106.165, 6152.340, 2.193, 62},
                new double[]{6111.769, 6146.637, 2.096, 62},
                new double[]{6117, 6141, 2, 63});
        assertEquals(1, HydroMouth.tidalHead(s));
        assertNotNull(HydroMouth.estuary(s, 0, 1, 4.55, 36));
    }

    @Test void aShallowLandlockedPoolIsNotTheOcean() {
        var m = new HydroModel(new HydroModelTest.Field(
                (x, z) -> Math.abs(x) <= 4 && Math.abs(z) <= 4 || z >= 16 ? 60.0 : 65.0,
                (x, z) -> -.5, .2, .4, 0), 42);
        assertFalse(HydroReach.openWater(m, 0, 0));
        assertTrue(HydroReach.openWater(m, 0, 16));
        double[] x = {-24,-22,-20,-18,-16,-14,-12,-10,-8,-6,-4,-2,0};
        double[] z = new double[x.length];
        HydroReach.landfall(m, x, z);
        assertTrue(z[x.length - 1] >= 16);
    }

    // Sampled upstream from the sea, seed 8605871460711074316. The short interval
    // at the reach boundary matters. The upper course must keep both banks.
    private static List<double[]> inlet() {
        return List.of(
                new double[]{-342.74, -503.23, 2.22, 62},
                new double[]{-341.71, -511.14, 2.06, 62},
                new double[]{-340.82, -519.08, 2.32, 62},
                new double[]{-338.19, -526.58, 2.40, 62},
                new double[]{-336.80, -528.75, 2.22, 62},
                new double[]{-331.71, -534.91, 2.28, 62},
                new double[]{-328.32, -542.15, 2.41, 62},
                new double[]{-325.22, -549.51, 2.77, 63},
                new double[]{-324.19, -556.82, 2.22, 64},
                new double[]{-324.43, -564.80, 2.55, 66});
    }

    @Test void risingRiverKeepsItsBanksAndStillHasAnEstuary() {
        var s = inlet();
        int head = HydroMouth.tidalHead(s);
        assertEquals(4, head);
        var m = HydroMouth.estuary(s, 1, head, 4.44, 123L);
        assertNotNull(m);
        assertEquals(62, m.level);
        assertEquals(s.get(head)[2], m.half[0][0]);
        assertTrue(m.half[0][head] > 4);
        assertTrue(m.half[0][head] <= 6.5);
        var e = new double[5];
        var tmp = new double[3];
        for (int z = -580; z <= -540; z++) for (int x = -340; x <= -310; x++) {
            m.evaluate(x + .5, z + .5, e, tmp);
            assertTrue(Double.isNaN(e[0]));
            assertEquals(0, e[3]);
        }
        m.evaluate(-341.71, -511.14, e, tmp);
        assertTrue(e[0] < 61);
        assertEquals(1, e[3]);
    }

    @Test void floodDoesNotResumeBeyondAHigherReachOrCrossShortJoints() {
        var s = new ArrayList<>(inlet());
        for (int i = 0; i < 16; i++) s.add(new double[]{-330, -573 - i * 8, 3, 62});
        assertEquals(4, HydroMouth.tidalHead(s));
        s.set(6, new double[]{-331.71, -534.92, 2.4, 62});
        assertEquals(3, HydroMouth.tidalHead(s));
        s.set(0, new double[]{0, 0, 3, 63});
        assertTrue(HydroMouth.tidalHead(s) < 0);
    }

    @Test void upperArmStepsDownBeforeItCrossesALowerArm() {
        double[][] x = {{-16,-8,0,8,16}, {0,0,0,0,0}};
        double[][] z = {{0,0,0,0,0}, {-16,-8,0,8,16}};
        double[][] w = {{2,2,2,2,2}, {2,2,2,2,2}};
        double[] drops = {0, .9};
        HydroMouth.joinBranches(x, z, w, drops);
        assertEquals(0, drops[0]);
        assertTrue(drops[1] > 0 && drops[1] < .4);
        double[] settled = drops.clone();
        HydroMouth.joinBranches(x, z, w, drops);
        assertArrayEquals(settled, drops);
    }

    @Test void longLevelRiverFlaresGraduallyWithAShallowMargin() {
        var flat = new ArrayList<double[]>();
        for (int i = 0; i < 40; i++) flat.add(new double[]{0, i * 8, 3, 62});
        var m = HydroMouth.estuary(flat, 1, HydroMouth.tidalHead(flat), 6, 42L);
        assertNotNull(m);
        assertTrue(m.half[0].length > 12);
        for (int i = 1; i < m.half[0].length; i++) assertTrue(m.half[0][i] > m.half[0][i-1]);
        var e = new double[5];
        double last = 0;
        for (int i = 0; i < 100; i++) {
            m.evaluate(m.half[0][m.half[0].length-1] * i / 100, 0, e, new double[3]);
            assertTrue(e[0] > last && e[0] < 62);
            last = e[0];
        }
        assertTrue(last > 61);
    }
}
