package dev.freshgenerator.core.hydro;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LakeInletFloorTest {
    @Test void submergedReachSharesTheDrownedValleyFloor() {
        // Seed 725596045044877832 at Z2894. The four cells omitted from the lake mask
        // stood at Y85 between two stretches of lake bed at Y82.
        var lake = new HydroLakes.Mask(1394, 2894, 6, 1, 86, new long[]{0b100001}, 2);
        double[] bed = {85.57, 85.01, 85.27, 85.80};
        for (int i = 0; i < bed.length; i++) {
            double shore = 82.58 + (i + 1) * .04;
            assertEquals(shore, HydroField.inletFloor(lake, 1395 + i, 2894, 3.70, bed[i], shore));
        }
        assertEquals(81, HydroField.inletFloor(lake, 1396, 2894, 3.70, 81, 82.6));
    }

    @Test void onlyFaceConnectedEdgesMayFloodAndTheUnderwaterCutFades() {
        var lake = new HydroLakes.Mask(1393, 2901, 1, 1, 86, new long[]{1}, 1);
        assertEquals(84.3, HydroField.inletFloor(lake, 1394, 2901, 4, 86.2, 84.3));
        assertEquals(86.2, HydroField.inletFloor(lake, 1394, 2902, 4, 86.2, 84.3));
        assertEquals(86.2, HydroField.inletFloor(lake, 1395, 2901, 4, 86.2, 84.3));
        assertEquals(86.5, HydroField.inletFloor(lake, 1394, 2901, 4, 86.5, 86.1));
        double last = 82;
        for (int d = 4; d <= 7; d++) {
            double floor = HydroField.inletFloor(lake, 1393 + d, 2901, 4, 85, 82);
            assertTrue(floor > last && floor <= 85);
            last = floor;
        }
        assertEquals(85, last);
    }
}
