package dev.freshgenerator.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The halls of the cave biomes (CaveHalls, docs/underworld-ocean-1.0.md, section 16): the rules a hall keeps over any
 * land - its roof under the ground, its floor over its karst level, a skylight that lets the vertical light through, the
 * kind the land asks for, and its air inside its outline only. */
class CaveHallsTest {
    /** A land of one climate: flat ground at height ground, a river along x = 0 when wet, the karst levels at Y6 and Y-24,
     * their galleries along the lines z = 0 mod 160 (three blocks round, half a level high). */
    private record FlatLand(double ground, CaveHalls.Kind favoured, boolean river) implements CaveHalls.Land {
        @Override public double ground(int x, int z) { return ground; }
        @Override public boolean wet(int x, int z) { return river && Math.abs(x) < 3; }
        @Override public double favour(CaveHalls.Kind kind, int x, int z) { return kind == favoured ? 1 : 0; }
        @Override public double level(boolean main, int x, int z) { return main ? -24 : 6; }
        @Override public double gallery(boolean main, int x, int y, int z) {
            double dz = Math.abs(Math.floorMod(z + 80, 160) - 80) / 3.0, dy = (y - level(main, x, z)) / 3.5;
            return dz * dz + dy * dy - 1;
        }
    }

    private static List<CaveHalls.Hall> halls(CaveHalls.Land land, long seed, int cells) {
        CaveHalls model = new CaveHalls(seed);
        List<CaveHalls.Hall> out = new ArrayList<>();
        for (int j = -cells; j < cells; j++) for (int i = -cells; i < cells; i++) {
            CaveHalls.Hall h = model.hall(i, j, land);
            if (h != null) out.add(h);
        }
        return out;
    }

    @Test void everyKindAppearsOnlyWhereTheLandAsksForIt() {
        for (CaveHalls.Kind kind : CaveHalls.Kind.values()) {
            List<CaveHalls.Hall> found = halls(new FlatLand(110, kind, false), 7, 8);
            assertFalse(found.isEmpty(), "no " + kind + " hall where the land favours it");
            for (CaveHalls.Hall h : found) assertEquals(kind, h.kind);
        }
        assertTrue(halls(new FlatLand(110, null, false), 7, 8).isEmpty(), "a hall where no kind is favoured");
    }

    @Test void theRoofKeepsItsRockUnderTheGround() {
        for (double ground : new double[]{70, 90, 140}) {
            for (CaveHalls.Kind kind : CaveHalls.Kind.values()) {
                for (CaveHalls.Hall h : halls(new FlatLand(ground, kind, false), 11, 6)) {
                    for (double x = h.minX(); x <= h.maxX(); x += 2) for (double z = h.minZ(); z <= h.maxZ(); z += 2) {
                        double roof = h.roof(x, z);
                        if (roof == Double.NEGATIVE_INFINITY) continue;
                        // The roof noise lifts a dome by at most 2.5 blocks over its planned height (3 kept free).
                        assertTrue(roof <= ground - CaveHalls.ROOF + 0.5, kind + " roof " + roof + " under ground " + ground);
                    }
                }
            }
        }
    }

    @Test void theFloorStandsOverItsKarstLevel() {
        for (CaveHalls.Kind kind : CaveHalls.Kind.values()) {
            for (CaveHalls.Hall h : halls(new FlatLand(120, kind, false), 3, 6)) {
                double level = kind.main ? -24 : 6;
                assertTrue(h.floor0 > level, kind + " floor base " + h.floor0 + " at or under its level " + level);
            }
        }
    }

    @Test void theAirOfAHallLiesInsideItsOutlineOrItsPassages() {
        for (CaveHalls.Hall h : halls(new FlatLand(100, CaveHalls.Kind.GARDEN, false), 5, 4)) {
            // Inside: over the floor and under the roof at the centre of the main lobe there is air (unless a pillar stands).
            double f = h.floor(h.x, h.z), r = h.roof(h.x, h.z);
            if (r - f > 6 && h.fromPillar(h.x, h.z) > 1) assertTrue(h.density((int) h.x, (f + r) / 2, (int) h.z, 2) < 0, "no air at the centre");
            // Far outside the box (beyond the reach of its passages) the hall is rock.
            assertEquals(2, h.density(h.maxX() + 90, h.floor0 + 5, h.z, 2), 1e-9);
            assertTrue(h.density(h.x, h.top + 30, h.z, 2) > 0, "air over the dome");
        }
    }

    @Test void aSkylightLeavesTheLightAStraightWayDown() {
        int skies = 0;
        for (CaveHalls.Hall h : halls(new FlatLand(80, CaveHalls.Kind.GARDEN, false), 13, 10)) {
            if (!h.hasSky()) continue;
            skies++;
            // Some column of the shaft is open from the ground down to the dome (the light of the game falls vertically).
            boolean straight = false;
            for (double dx = -h.skyR; dx <= h.skyR && !straight; dx += 0.5) for (double dz = -h.skyR; dz <= h.skyR && !straight; dz += 0.5) {
                boolean open = true;
                for (double y = h.skyY; y <= 80 && open; y += 1) open = h.skyShaft(h.skyX + dx, y, h.skyZ + dz, 80);
                straight = open;
            }
            assertTrue(straight, "a skylight without a vertical way for the light at " + h.skyX + " " + h.skyZ);
        }
        assertTrue(skies > 0, "no skylight over thin roofs");
        // Only the garden halls have skylights.
        for (CaveHalls.Kind kind : new CaveHalls.Kind[]{CaveHalls.Kind.ICE, CaveHalls.Kind.DRIP})
            for (CaveHalls.Hall h : halls(new FlatLand(80, kind, false), 13, 10)) assertFalse(h.hasSky(), kind + " with a skylight");
    }

    @Test void noSkylightOpensBesideARiver() {
        FlatLand land = new FlatLand(80, CaveHalls.Kind.GARDEN, true);
        int opened = 0;
        for (CaveHalls.Hall h : halls(land, 17, 12)) {
            if (!h.skyOpen(land)) continue;
            opened++;
            assertTrue(Math.abs(h.skyX) > h.skyR + 4, "a skylight beside the river at " + h.skyX);
        }
        assertTrue(opened > 0, "no skylight opened away from the river");
    }

    @Test void everyHallHasAWayIntoAGalleryOfItsLevel() {
        for (CaveHalls.Kind kind : CaveHalls.Kind.values()) {
            FlatLand land = new FlatLand(110, kind, false);
            for (CaveHalls.Hall h : halls(land, 19, 8)) {
                // Some point of a gallery is in the hall's air or in one of its passages.
                boolean way = false;
                double gy = land.level(kind.main, 0, 0);
                for (double x = h.minX() - 90; x <= h.maxX() + 90 && !way; x += 2)
                    for (double z = h.minZ() - 90; z <= h.maxZ() + 90 && !way; z += 1)
                        for (double y = gy - 2; y <= gy + 2 && !way; y += 1) {
                            if (land.gallery(kind.main, (int) x, (int) Math.floor(y), (int) z) >= -0.3) continue;
                            way = h.density(x, y, z, 2) < 0;
                        }
                assertTrue(way, kind + " hall at " + h.x + " " + h.z + " without a way into a gallery");
            }
        }
    }

    @Test void theReachOfAHallHoldsAllItsPassages() {
        // The density reads a hall where it reaches (Hall.reaches): everywhere else the hall is rock at the bound, at any
        // height - and the way to a gallery found on the last rings of the search ends inside the reach (a margin of 70
        // blocks round the lobes cut its end off, code review 01.12).
        for (CaveHalls.Kind kind : CaveHalls.Kind.values()) {
            FlatLand land = new FlatLand(110, kind, false);
            for (CaveHalls.Hall h : halls(land, 23, 8)) {
                for (int c = 0; c < h.passageCount; c++) {
                    int o = c * 10;
                    for (int e = 0; e < 3; e++) {
                        double px = h.passages[o + e * 3], pz = h.passages[o + e * 3 + 2];
                        assertTrue(h.reaches(px, pz), "a passage of the hall at " + h.x + " " + h.z + " out of its reach");
                    }
                }
            }
            for (CaveHalls.Hall h : halls(land, 29, 2))
                for (double x = h.minX() - 140; x <= h.maxX() + 140; x += 5)
                    for (double z = h.minZ() - 140; z <= h.maxZ() + 140; z += 5) {
                        if (h.reaches(x, z)) continue;
                        for (double y : new double[]{h.bottom() - 20, h.floor0, (h.floor0 + h.top) / 2, h.top, h.top + 20})
                            assertEquals(2, h.density(x, y, z, 2), 0, "hall air out of its reach");
                    }
        }
    }

    @Test void hallsArePureFunctionsOfTheSeed() {
        CaveHalls.Land land = new FlatLand(100, CaveHalls.Kind.DRIP, false);
        CaveHalls a = new CaveHalls(99), b = new CaveHalls(99);
        for (int j = -4; j < 4; j++) for (int i = -4; i < 4; i++) {
            CaveHalls.Hall x = a.hall(i, j, land), y = b.hall(i, j, land);
            assertEquals(x == null, y == null);
            if (x == null) continue;
            assertEquals(x.x, y.x); assertEquals(x.z, y.z); assertEquals(x.top, y.top);
            assertEquals(x.density(x.x + 3, x.floor0 + 4, x.z - 2, 2), y.density(y.x + 3, y.floor0 + 4, y.z - 2, 2));
        }
    }
}
