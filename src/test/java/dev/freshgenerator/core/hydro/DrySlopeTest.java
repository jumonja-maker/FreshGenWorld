package dev.freshgenerator.core.hydro;

import java.util.function.ToDoubleBiFunction;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DrySlopeTest {
    private static BaseTerrain slope(ToDoubleBiFunction<Integer, Integer> bump) {
        return new BaseTerrain(new HydroModelTest.Field(
                (x, z) -> 90 + .25 * z + bump.applyAsDouble(x, z), (x, z) -> .5, 0, 0, 0));
    }

    private static BaseTerrain pyramid() {
        return slope((x, z) -> Math.max(0, 4 - .5 * Math.max(Math.abs(x), Math.abs(z))));
    }

    private static HydroField.Column column(BaseTerrain g, int x, int z) {
        HydroField.Column c = new HydroField.Column();
        c.base = c.terrain = g.at(x, z);
        return c;
    }

    @Test void roundsIsolatedApexWithoutLoweringTheHillsideOrChangingDrainageInputs() {
        BaseTerrain g = pyramid();
        DrySlope filter = new DrySlope();
        HydroField.Column peak = column(g, 0, 0);
        filter.apply(g, 0, 0, peak);
        assertTrue(peak.terrain >= 91 && peak.terrain <= 92.5);
        assertEquals(94, peak.base);
        assertEquals(94, g.at(0, 0));
        for (int x : new int[]{-4, 4, -16, 16}) {
            HydroField.Column c = column(g, x, 0);
            filter.apply(g, x, 0, c);
            if (Math.abs(x) == 4) assertTrue(c.terrain <= peak.terrain);
            else assertEquals(c.base, c.terrain);
        }
    }

    @Test void supportsPlanesAndRidgesIncludingDiagonalsAcrossWorldChanges() {
        DrySlope filter = new DrySlope();
        BaseTerrain g = pyramid();
        filter.apply(g, 0, 0, column(g, 0, 0));
        for (BaseTerrain control : new BaseTerrain[]{
                slope((x, z) -> .25 * x),
                slope((x, z) -> Math.max(0, 4 - .5 * Math.abs(x))),
                slope((x, z) -> Math.max(0, 4 - .5 * Math.abs(x - z)))}) {
            filter.clear();
            for (int x = -8; x <= 8; x++) {
                HydroField.Column c = column(control, x, 0);
                filter.apply(control, x, 0, c);
                assertEquals(c.base, c.terrain);
            }
        }
    }

    @Test void leavesBanksWaterRiftsAndPreexistingCutsAlone() {
        BaseTerrain g = pyramid();
        DrySlope filter = new DrySlope();
        for (int i = 0; i < 6; i++) {
            HydroField.Column c = column(g, 0, 0);
            switch (i) {
                case 0 -> c.wetDistance = 10;
                case 1 -> c.water = 96;
                case 2 -> c.hold = 95;
                case 3 -> c.playa = 95;
                case 4 -> c.seaFree = true;
                case 5 -> c.terrain -= 3;
            }
            double before = c.terrain;
            filter.apply(g, 0, 0, c);
            assertEquals(before, c.terrain);
        }
    }
}
