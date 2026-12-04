package dev.freshgenerator.core.hydro;

import dev.freshgenerator.core.OceanFloor;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

/** Submarine canyons (docs/underworld-ocean-1.0.md section 8): on a synthetic margin whose floor follows OceanFloor.ABYSS. */
class SeaCanyonsTest {
    /** Margin along z: land to -x, the shelf, the slope and the rise to +x (continentalness falls 0.00025 per block). */
    static double cont(int x, int z) { return -0.19 - x / 4000.0 + 0.012 * HydroModelTest.noise(5, x / 400.0, z / 400.0); }
    static double abyss(double c) {
        double[][] a = OceanFloor.ABYSS;
        if (c >= a[a.length - 1][0]) return 52 + (c - a[a.length - 1][0]) * 120;
        for (int i = a.length - 1; i > 0; i--)
            if (c >= a[i - 1][0]) return a[i - 1][1] + (a[i][1] - a[i - 1][1]) * (c - a[i - 1][0]) / (a[i][0] - a[i - 1][0]);
        return a[0][1];
    }
    static final HydroModelTest.Field MARGIN = new HydroModelTest.Field(
            (x, z) -> abyss(cont(x, z)) + 1.5 * HydroModelTest.noise(6, x / 60.0, z / 60.0), SeaCanyonsTest::cont, 0.2, 0, 0);

    static SeaCanyons canyons() { return new SeaCanyons(MARGIN, new BaseTerrain(MARGIN), 42); }

    @Test void canyonsHeadAtTheShelfBreakAndRunDownTheSlope() {
        SeaCanyons sc = canyons();
        List<SeaCanyons.Canyon> list = sc.canyonsIn(-600, -4000, 2400, 4000);
        assertTrue(list.size() >= 8 && list.size() <= 40, "canyons along 8 km of margin: " + list.size());
        int incised = 0;
        for (SeaCanyons.Canyon c : list) {
            int n = c.px.length;
            double c0 = cont((int) c.px[0], (int) c.pz[0]), c1 = cont((int) c.px[n - 1], (int) c.pz[n - 1]);
            assertTrue(c0 >= -0.31 && c0 <= -0.21, "head at the shelf edge: " + c0);
            if (c0 > -0.24) incised++;
            assertTrue(c1 < c0 - 0.1, "down the slope: " + c0 + " -> " + c1);
            assertTrue(c.length >= SeaCanyons.MIN_LENGTH && c.length <= SeaCanyons.MAX_LENGTH + SeaCanyons.INCISE_MAX + 12, "length " + c.length);
            for (int k = 1; k < n; k++) if (c.s[k] < (1 - SeaCanyons.MOUTH) * c.length)
                assertTrue(c.floor[k] <= c.floor[k - 1] + 1e-9, "the thalweg never rises above its mouth at " + c.s[k]);
            // Spacing between heads.
            for (SeaCanyons.Canyon o : list) if (o != c)
                assertTrue(Math.hypot(o.px[0] - c.px[0], o.pz[0] - c.pz[0]) > 120 || Math.abs(o.s[o.s.length - 1] - c.s[n - 1]) > 0, "spaced heads");
        }
        assertTrue(incised > 0 && incised < list.size(), "some canyons cut back across the outer shelf: " + incised + " of " + list.size());
    }

    @Test void canyonsCutOnlyTheSeaFloorWithoutWalls() {
        SeaCanyons sc = canyons();
        BaseTerrain t = new BaseTerrain(MARGIN);
        int cut = 0, deep = 0;
        double steepest = 0;
        for (int z = -2000; z <= 2000; z += 3) {
            double prev = Double.NaN;
            for (int x = -400; x <= 1800; x++) {
                double h0 = t.at(x, z), f = sc.floor(x, z, h0);
                assertTrue(f <= h0 + 1e-9, "never raised at " + x + "," + z);
                if (h0 >= HydroModel.SEA_LEVEL - SeaCanyons.FADE_NONE) assertEquals(h0, f, 0, "coast and land untouched at " + x + "," + z);
                if (f < h0 - 0.5) cut++;
                if (h0 - f > SeaCanyons.DEPTH_MIN) deep++;
                assertTrue(h0 - f <= SeaCanyons.DEPTH_MAX * 1.15 + SeaCanyons.EXTRA + 1e-6, "cut " + (h0 - f) + " at " + x + "," + z);
                if (!Double.isNaN(prev)) steepest = Math.max(steepest, Math.abs(f - prev));
                prev = f;
            }
        }
        assertTrue(cut > 2000 && deep > 300, "canyons cut the slope: " + cut + " columns, " + deep + " deep");
        assertTrue(steepest < 4.5, "walls, not cliffs: steepest step " + steepest);
    }

    /** Through the field's columns, as the world reads them: the guyots raise the floor only where they stand, so the
     * canyons cut below their level stay (a max over the guyot floor put back every canyon below Y40 - code review 30.11). */
    @Test void theFieldKeepsTheCanyonsBelowTheGuyotLevel() {
        HydroField field = new HydroField(new HydroModel(MARGIN, 42));
        HydroField.Column c = new HydroField.Column();
        int deep = 0, raised = 0;
        for (int z = -2000; z <= 2000; z += 4) for (int x = 300; x <= 1300; x += 2) {
            field.column(x, z, c);
            if (c.base < 40 && c.terrain < c.base - 6) deep++;
            if (c.terrain > c.base + 1e-9) raised++;
        }
        assertTrue(deep > 200, "canyons cut under Y40 in the field: " + deep);
        assertEquals(0, raised, "no guyot on the slope of the margin");
    }

    @Test void canyonsArePureFunctionsOfTheSeed() {
        SeaCanyons a = canyons(), b = canyons();
        BaseTerrain t = new BaseTerrain(MARGIN);
        // b first visits the far end of the window, a the near one: the same floors whatever the order.
        for (int z = 1500; z >= -1500; z -= 37) for (int x = 1700; x >= -300; x -= 23) b.floor(x, z, t.at(x, z));
        for (int z = -1500; z <= 1500; z += 37) for (int x = -300; x <= 1700; x += 23)
            assertEquals(a.floor(x, z, t.at(x, z)), b.floor(x, z, t.at(x, z)), 0, "at " + x + "," + z);
        SeaCanyons other = new SeaCanyons(MARGIN, t, 43);
        int differ = 0;
        for (int z = -1500; z <= 1500; z += 37) for (int x = -300; x <= 1700; x += 23) if (a.floor(x, z, t.at(x, z)) != other.floor(x, z, t.at(x, z))) differ++;
        assertTrue(differ > 0, "another seed, other canyons");
    }
}
