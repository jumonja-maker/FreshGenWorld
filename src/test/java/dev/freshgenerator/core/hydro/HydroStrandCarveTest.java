package dev.freshgenerator.core.hydro;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HydroStrandCarveTest {
    @Test void oppositeSectionsExchangeRankWithoutCuttingAWall() {
        // Use the real connectivity of a sequence of three reaches, then vary only their distances
        // and side profiles to reproduce the mountainside at X1049 Z2950 on seed 725596045044877832.
        HydroModel model = new HydroModel(HydroModelTest.island(0, .1), 42);
        for (HydroReach up : new HydroField(model).reachesIn(-640, -640, 640, 640)) {
            if (!up.mainstem || up.end != HydroReach.INTO_CHANNEL) continue;
            HydroReach mid = model.reach(up.to);
            if (mid == null || !mid.mainstem || mid.end != HydroReach.INTO_CHANNEL) continue;
            HydroReach down = model.reach(mid.to);
            if (down == null || down.connected(up)) continue;

            double a = carve(mid, up, down, 0, 0, false);
            assertEquals((172 + 172 + 204) / 3.0, a, 1e-10);
            assertEquals(a, carve(mid, up, down, 0, 0, true), 1e-10);
            assertEquals(carve(mid, up, down, .25, .250001, false),
                    carve(mid, up, down, .25, .250001, true), 1e-4);
            assertEquals(172, carve(mid, up, down, .25, HydroField.SWAP_BLEND, false));
            return;
        }
        fail("No three consecutive sections on the reference island");
    }

    private static double carve(HydroReach mid, HydroReach up, HydroReach down,
                                double second, double third, boolean swap) {
        HydroReach[] found = {mid, swap ? down : up, swap ? up : down};
        double[] tmp = new double[HydroField.EW + 3];
        tmp[0] = 64;
        tmp[2] = 64 + second;
        tmp[4] = 64 + third;
        for (int i = 0; i < found.length; i++) {
            tmp[HydroField.CARVES + i] = found[i] == up ? 204 : 172;
            tmp[HydroField.EW + i] = 1;
        }
        return HydroField.strandCarve(found, tmp, 3, 0, 7L);
    }
}
