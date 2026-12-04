package dev.freshgenerator;

import dev.freshgenerator.village.VillageSite;
import org.junit.jupiter.api.Test;

import java.util.function.DoubleBinaryOperator;

import static org.junit.jupiter.api.Assertions.*;

/** Code audit K-07, audit 01.12: no village on steep ground, no house over a drop or in a deep cut. */
class VillageSiteTest {
    @Test void steepGroundOrAPitHasNoVillage() {
        DoubleBinaryOperator flat = (x, z) -> 70;
        assertFalse(VillageSite.unfit(flat, 0, 0));
        DoubleBinaryOperator gentle = (x, z) -> 70 + 0.2 * x;   // 1.6 blocks over 8: a hillside village
        assertFalse(VillageSite.unfit(gentle, 0, 0));
        DoubleBinaryOperator steep = (x, z) -> 70 + 0.6 * x;    // 4.8 blocks over 8 everywhere
        assertTrue(VillageSite.unfit(steep, 0, 0));
        DoubleBinaryOperator pit = (x, z) -> Math.hypot(x, z) < 12 ? 50 : 70;   // the meeting point in a pit
        assertTrue(VillageSite.unfit(pit, 0, 0));
        // A cliff 40 blocks off: a few steep cells, the village stays; the house on its edge goes.
        DoubleBinaryOperator cliff = (x, z) -> x < 40 ? 70 : 120;
        assertFalse(VillageSite.unfit(cliff, 0, 0));
        assertTrue(VillageSite.steepHouse(cliff, 36, 0, 44, 8));
        assertFalse(VillageSite.steepHouse(cliff, 0, 0, 8, 8));
        assertFalse(VillageSite.steepHouse(gentle, 0, 0, 8, 8), "2.4 blocks over a house and its margin");
    }

    @Test void negativeCoordinatesReadTheSameGrid() {
        DoubleBinaryOperator ramp = (x, z) -> 70 + 0.6 * Math.max(0, -x - 4000);
        assertFalse(VillageSite.unfit(ramp, -3800, -5000));
        assertTrue(VillageSite.unfit(ramp, -4100, -5000));
    }
}
