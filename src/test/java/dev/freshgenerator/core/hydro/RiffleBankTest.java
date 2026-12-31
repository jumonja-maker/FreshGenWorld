package dev.freshgenerator.core.hydro;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RiffleBankTest {
    private static int top(double height) {
        return (int) Math.ceil(height) - 1;
    }

    @Test void lowDivideFollowsTheDescendingWater() {
        // Two cross sections of the same rib near the mouth of a tributary.
        assertEquals(143, top(HydroField.riffleBank(144.01, 143.58, 142.97, 142, 143)));
        assertEquals(142, top(HydroField.riffleBank(144.01, 142.81, 142.22, 142, 142)));
        assertEquals(144, top(HydroField.riffleBank(144.01, 142.81, 142.22, 142, 144)));
    }

    @Test void risingGroundLeavesAnAsymmetricShoulder() {
        assertEquals(144, top(HydroField.riffleBank(144.43, 145.93, 145.10, 142, 143)));
        assertEquals(143, top(HydroField.riffleBank(144.35, 145.40, 145.00, 142, 142)));
        assertEquals(144.35, HydroField.riffleBank(144.35, 145.40, 147, 142, 142));
    }

    @Test void neverRaisesAnExistingBankOrCutsBelowTheLocalStage() {
        for (int level = 72; level < 290; level++) {
            double rim = level + 2.01;
            assertEquals(level, top(HydroField.riffleBank(rim, level - 2, level - 4, level, level)));
            assertEquals(rim, HydroField.riffleBank(rim, level - 2, level - 4, level, level + 4));
        }
    }
}
