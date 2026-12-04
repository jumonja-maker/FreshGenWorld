package dev.freshgenerator;

import dev.freshgenerator.core.CaveRooms;
import dev.freshgenerator.core.CoalSeams;
import dev.freshgenerator.core.Craton;
import dev.freshgenerator.core.Dolines;
import dev.freshgenerator.core.GlacialIce;
import dev.freshgenerator.core.Kimberlite;
import dev.freshgenerator.core.OceanFloor;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The pure models of the underground (docs/underworld-ocean-1.0.md): kimberlite pipes, coal seams, ancient massifs and
 * the keels of icebergs. */
class UndergroundModelsTest {
    @Test void pipesAreRootedCarrotsWithAFewScoreDiamonds() {
        Kimberlite k = new Kimberlite(42, new Craton(42));
        int pipes = 0, cells = 0;
        long diamonds = 0, blocks = 0;
        for (int j = -6; j < 6; j++) for (int i = -6; i < 6; i++) {
            cells++;
            var p = k.pipe(i, j);
            assertEquals(p, k.pipe(i, j), "deterministic");
            if (p == null) continue;
            pipes++;
            assertTrue(p.top() >= Kimberlite.TOP_LOW && p.top() <= Kimberlite.TOP_HIGH, "top in its band");
            // A carrot: narrow root, wide diatreme, closed crown.
            assertTrue(p.radius(Kimberlite.BOTTOM + 3, 0) < p.radius(p.top() - 6, 0), "flares upward");
            assertEquals(0, p.radius(p.top() + 1, 0));
            assertTrue(p.inside(p.axisX(-70), -70, p.axisZ(-70)), "axis inside");
            if (pipes > 6) continue;
            for (int y = Kimberlite.BOTTOM; y <= p.top(); y++)
                for (int dz = -10; dz <= 10; dz++) for (int dx = -10; dx <= 10; dx++) {
                    int x = (int) Math.floor(p.axisX(y)) + dx, z = (int) Math.floor(p.axisZ(y)) + dz;
                    if (!p.inside(x + 0.5, y + 0.5, z + 0.5)) continue;
                    blocks++;
                    if (Kimberlite.material(p, x, y, z) == 2) diamonds++;
                }
        }
        assertTrue(pipes > cells / 5 && pipes < cells, "pipes in a share of the cells: " + pipes + "/" + cells);
        double perPipe = diamonds / 6.0;
        assertTrue(perPipe > 60 && perPipe < 320, "a rich, rare find per pipe: " + perPipe + " in " + blocks / 6 + " blocks");
    }

    @Test void seamsAreThinBandsThatFollowTheBasins() {
        CoalSeams s = new CoalSeams(7);
        int covered1 = 0, covered5 = 0, covered0 = 0, n = 0;
        for (int z = 0; z < 512; z += 4) for (int x = 0; x < 512; x += 4) {
            n++;
            int t1 = s.thickness(2, x, z, 1), t5 = s.thickness(2, x, z, 0.5);
            assertTrue(t1 >= 0 && t1 <= 3, "one to three blocks");
            if (t1 > 0) covered1++;
            if (t5 > 0) covered5++;
            if (s.thickness(2, x, z, 0.1) > 0) covered0++;
        }
        assertEquals(0, covered0, "no coal outside the basins");
        assertTrue(covered1 > covered5 && covered5 > 0, "richer in the heart of a basin: " + covered1 + " > " + covered5);
        assertTrue(covered1 < n * 0.45, "a seam pinches out: " + covered1 + "/" + n);
        // Nearly flat: neighbouring columns never step by more than a block, also across chunk borders.
        for (int k = 0; k < CoalSeams.SEAMS; k++) for (int x = -300; x < 300; x++)
            assertTrue(Math.abs(s.bottom(k, x + 1, 17) - s.bottom(k, x, 17)) <= 1, "smooth seam " + k + " at " + x);
    }

    @Test void massifsAreRegionsNotSpeckles() {
        Craton c = new Craton(99);
        int high = 0, n = 0;
        for (int z = -8000; z < 8000; z += 200) for (int x = -8000; x < 8000; x += 200) {
            double w = c.weight(x, z);
            assertTrue(w >= 0 && w <= 1);
            n++;
            if (w > 0.5) high++;
        }
        assertTrue(high > n / 10 && high < n * 2 / 3, "a share of the land is ancient massif: " + high + "/" + n);
        // Neighbours 16 blocks apart hardly differ (regions kilometres across).
        for (int x = 0; x < 4000; x += 16) assertTrue(Math.abs(c.weight(x + 16, 5) - c.weight(x, 5)) < 0.08);
    }

    @Test void continentalSlopeIsASlopeNotAWall() {
        // From the abyssal plain to the shelf the target floor never falls back, and no stretch of it is steeper than
        // the old even ramp by much (a wall of 16 blocks over 4 stood where dY/dC reached 765: audit 30.11).
        double[][] a = OceanFloor.ABYSS;
        for (int i = 0; i + 1 < a.length; i++) {
            if (a[i][0] < -0.7) continue;
            double secant = (a[i + 1][1] - a[i][1]) / (a[i + 1][0] - a[i][0]);
            assertTrue(secant >= 0, "rises toward the coast at C " + a[i][0]);
            assertTrue(secant <= 360, "no wall at C " + a[i][0] + ": " + secant);
            assertTrue(a[i][2] <= 350 && a[i][2] <= 3 * Math.max(secant, 1e-9) + 1e-9 || a[i][0] == -0.7, "monotone derivative at C " + a[i][0]);
        }
        assertEquals(-22, a[3][1], 1e-9, "the abyssal plain");
    }

    @Test void dolinesLetTheSkyLightOntoTheChamberFloor() {
        CaveRooms rooms = new CaveRooms(99999);
        int dolines = 0;
        for (int j = -20; j < 20; j++) for (int i = -20; i < 20; i++) {
            CaveRooms.Room r = rooms.room(i, j);
            if (r == null) continue;
            Dolines.Doline raw = Dolines.of(r);
            if (raw == null) continue;
            for (double ground : new double[]{70, 95, 120}) {
                Dolines.Doline d = Dolines.of(r, (x, z) -> ground);
                double roof = ground - d.topY();
                if (roof < Dolines.ROOF_MIN || roof > Dolines.ROOF_MAX) continue;
                dolines++;
                // The mouth lies within LIGHT_OFFSET radii of the opening in the dome: the column over the middle of the
                // two is open from the sky down to the dome.
                double mx = d.axisX(ground), mz = d.axisZ(ground);
                assertTrue(Math.hypot(mx - d.topX(), mz - d.topZ()) <= Dolines.LIGHT_OFFSET * d.radius() + 1e-6, "lean limited");
                double cx = (mx + d.topX()) / 2, cz = (mz + d.topZ()) / 2;
                for (double y = d.topY(); y <= ground - 1; y += 1) assertTrue(d.shaft(cx, y, cz, ground), "open column at " + y);
                assertEquals(raw.radius(), d.radius(), 1e-12, "only the lean changes");
            }
        }
        assertTrue(dolines > 0, "dolines over chambers of every depth");
    }

    @Test void bergsFloatOverDeepWaterAndGroundInShallowWater() {
        int deep = 0, shallow = 0;
        for (int z = -2048; z <= 2048; z += 8) for (int x = -2048; x <= 2048; x += 8) {
            var d = GlacialIce.ocean(5, x, z, 63, -20, 1);
            if (d.present()) { deep++; assertTrue(d.baseY() >= -20 + 8, "keel clear of the abyssal floor: " + d.baseY()); }
            var s = GlacialIce.ocean(5, x, z, 63, 50, 1);
            if (s.present()) { shallow++; assertTrue(s.baseY() >= 51); }
        }
        assertTrue(deep > 100 && shallow > 100);
    }
}
