package dev.freshgenerator.core;

import org.junit.jupiter.api.Test;

import static dev.freshgenerator.core.Landforms.supportedSlope;
import static org.junit.jupiter.api.Assertions.*;

class MountainSlopeTest {
    @Test void escarpmentCornerAndTwoNodePocketRiseOnlyToTheirSpillPoint() {
        // Raw heights at X556 Z312 in 7600412963615293143. The next node south
        // is the edge of the scarp and drops to an open slope.
        Landforms.Ground slope = (x, z) -> {
            if (x != 556) return x < 556 ? 122.70 : 122.20;
            return switch (z) {
                case 308 -> 120.56;
                case 312 -> 109.90;
                case 316 -> 121.09;
                default -> z > 316 ? 106.67 : 123.45;
            };
        };
        assertEquals(120.59, supportedSlope(slope, 556, 312, 109.90), 1e-6);
        assertEquals(121.09, supportedSlope(slope, 556, 316, 121.09));

        for (int[] d : new int[][]{{4,0},{-4,0},{0,4},{0,-4}}) {
            int dx = d[0], dz = d[1];
            Landforms.Ground pair = (x, z) -> x == 0 && z == 0 ? 110 :
                    x == dx && z == dz ? 111 : x == 2*dx && z == 2*dz ? 120 : 129;
            assertEquals(119.5, supportedSlope(pair, 0, 0, 110));
            assertEquals(119.5, supportedSlope(pair, dx, dz, 111));
        }
    }

    @Test void openNotchesTurningValleysCliffsAndLowlandsKeepTheirHeights() {
        Landforms.Ground bend = (x, z) -> x == 0 && z == 0 ? 110 :
                x == -4 && z == 0 ? 109 : x == -4 && z == 4 ? 104 : 135;
        assertEquals(110, supportedSlope(bend, 0, 0, 110));
        assertEquals(109, supportedSlope(bend, -4, 0, 109));
        for (Landforms.Ground ground : new Landforms.Ground[]{
                (x,z) -> x < 0 ? 102 : 148, (x,z) -> 130 + Math.abs(x) * 4,
                (x,z) -> 190 - Math.abs(x) - Math.abs(z), (x,z) -> 104 + 3*x - 4*z}) {
            for (int x = -8; x <= 8; x += 4) {
                double h = ground.at(x, 0);
                assertEquals(h, supportedSlope(ground, x, 0, h));
            }
        }
        assertEquals(110, supportedSlope((x,z) -> 112, 0, 0, 110));
        assertEquals(70, supportedSlope((x,z) -> fail("lowland probe"), 0, 0, 70));
    }
}
