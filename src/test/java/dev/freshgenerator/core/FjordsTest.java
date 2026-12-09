package dev.freshgenerator.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Fjords (user request 04.12): only on a cold high coast whose mouth opens on the real sea, a U-shaped trough that only
 * lowers the ground, below the sea along its length and rising at the head. */
class FjordsTest {
    /** A straight coast along x = C0 (the middle of a cell): the sea west (ground seaGround), the land east rising to a plateau. */
    static final int C0 = Fjords.CELL / 2;
    static Fjords.Inputs coast(double zone, double plateau, double seaGround) {
        return new Fjords.Inputs() {
            @Override public double shore(int x, int z) { return x - C0; }
            @Override public double zone(int x, int z) { return zone; }
            @Override public double ground(int x, int z) { return x < C0 ? seaGround : Math.min(plateau, 64 + (x - C0) * 0.4); }
        };
    }

    static Fjords.Fjord anyFjord(Fjords f, Fjords.Inputs in) {
        for (int j = -12; j <= 12; j++) {
            Fjords.Fjord fj = f.fjord(0, j, in);
            if (fj != null) return fj;
        }
        return null;
    }

    @Test void aColdHighCoastHasFjordsAndTheyOnlyLowerTheGround() {
        Fjords.Inputs in = coast(-0.4, 140, 40);
        Fjords.Fjord fj = null;
        for (long seed = 1; seed < 40 && fj == null; seed++) fj = anyFjord(new Fjords(seed), in);
        assertNotNull(fj, "a cold high coast has fjords");
        // The coast point lies on the shore, the axis runs inland (east), the mouth starts at sea.
        assertEquals(C0, fj.xs()[fj.coast()], Fjords.COAST_BAND + Fjords.STEP);
        assertTrue(fj.xs()[0] < C0, "the mouth starts at sea");
        assertTrue(fj.xs()[fj.xs().length - 1] > C0 + 200, "the fjord runs inland");
        // Along the axis up to the head the ground is under the sea; the cut never raises it.
        int n = fj.xs().length;
        for (int i = 0; i < n; i++) {
            double x = fj.xs()[i], z = fj.zs()[i], h = in.ground((int) x, (int) z);
            double c = Fjords.cut(fj, x, z, h);
            assertTrue(c <= h, "the cut only lowers the ground");
            double s = i * Fjords.STEP - Fjords.MOUTH;
            if (s >= 0 && s < fj.length() * Fjords.HEAD_FROM) assertTrue(c < Fjords.SEA, "below the sea at s=" + s);
        }
        // A U-section: steep walls, a flat floor - the ground half-way to the wall is close to the floor.
        int mid = fj.coast() + (n - fj.coast()) / 3;
        double x = fj.xs()[mid], z = fj.zs()[mid], h = in.ground((int) x, (int) z);
        double floor = Fjords.cut(fj, x, z, h);
        double half = Fjords.cut(fj, x, z + fj.half() * 0.45, in.ground((int) x, (int) (z + fj.half() * 0.45)));
        assertTrue(half - floor < 0.2 * (h - floor), "flat floor of the U");
        // Outside the trough nothing changes.
        assertEquals(h, Fjords.cut(fj, x, z + fj.half() * 2, h), 1e-9);
    }

    @Test void noFjordOnAWarmCoastALowCoastOrAMouthOnLand() {
        for (long seed = 1; seed < 20; seed++) {
            assertNull(anyFjord(new Fjords(seed), coast(0.2, 140, 40)), "warm coast");
            assertNull(anyFjord(new Fjords(seed), coast(-0.4, 70, 40)), "low coast");
            // A low plateau (Y88) passes the inland checks but would be a canal between low banks (audit of c3dd6c0b).
            assertNull(anyFjord(new Fjords(seed), coast(-0.4, 88, 40)), "low plateau");
            // The range model's shore contour on land: the "sea" side is ground Y100 (seed 5551234 X-1783 Z6643).
            assertNull(anyFjord(new Fjords(seed), coast(-0.4, 140, 100)), "mouth on land");
        }
    }

    @Test void applyIsTheMinimumOverTheFjordsAndPure() {
        Fjords.Inputs in = coast(-0.4, 140, 40);
        Fjords a = new Fjords(7), b = new Fjords(7);
        for (int x = C0 - 100; x <= C0 + 800; x += 37) for (int z = -3000; z <= 3000; z += 53) {
            double h = in.ground(x, z);
            double v = a.apply(x, z, h, in);
            assertTrue(v <= h);
            assertEquals(v, b.apply(x, z, h, in), 0, "the same model from another instance");
        }
    }
}
