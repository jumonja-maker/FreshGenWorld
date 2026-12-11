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
    private record FlatLand(double ground, CaveHalls.Kind favoured, boolean river, double split) implements CaveHalls.Land {
        FlatLand(double ground, CaveHalls.Kind favoured, boolean river) { this(ground, favoured, river, -24); }
        @Override public double ground(int x, int z) { return ground; }
        @Override public boolean wet(int x, int z) { return river && Math.abs(x) < 3; }
        @Override public double favour(CaveHalls.Kind kind, int x, int z) { return kind == favoured ? 1 : 0; }
        @Override public double level(CaveHalls.Level level, int x, int z) {
            return switch (level) { case UPPER -> 6; case MAIN -> -24; case DEEP -> -48; case LOWER -> -68; };
        }
        @Override public double iceFloorLimit(int x, int z) { return -57; }
        @Override public double iceSplit(int x, int z) { return split; }
        @Override public double gallery(CaveHalls.Level main, int x, int y, int z) {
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

    @Test void iceHallsRequireARealLensAndTheMountainHallDescendsIntoItsLowerTier() {
        for (var kind : List.of(CaveHalls.Kind.ICE, CaveHalls.Kind.DEEP_ICE)) {
            assertTrue(halls(new FlatLand(244, kind, false, Double.POSITIVE_INFINITY), 42, 3).isEmpty());
        }
        var mountain = new FlatLand(244, CaveHalls.Kind.ICE, false, 34);
        var found = halls(mountain, 42, 4);
        assertFalse(found.isEmpty());
        assertTrue(found.stream().anyMatch(CaveHalls.Hall::hasSky));
        var styles = new java.util.HashSet<Integer>();
        for (var hall : found) {
            styles.add(hall.style);
            assertTrue(hall.floor0 >= mountain.split + 2);
            assertTrue(hall.icePassages.length >= 2);
            if (hall.hasSky()) assertTrue(mountain.ground - hall.skyY <= 62, "a straight bore through the summit");
            for (var passage : hall.icePassages) {
                double[] p = passage.path;
                assertEquals(12, p.length);
                assertTrue(p[1] > mountain.split && p[10] < mountain.split);
                double maxAllowed = Math.abs(p[10] - p[1]) > 95 ? 0.90 : 0.56;
                for (int a = 0; a <= 6; a += 3) {
                    assertTrue(Math.abs(p[a + 4] - p[a + 1]) <= Math.hypot(p[a + 3] - p[a], p[a + 5] - p[a + 2]) * maxAllowed);
                }
                // Upward-only ceiling vaulting: no deep downward bowl beneath the midpoints.
                assertTrue(passage.density(p[3], p[4] - 2.6, p[5], 2) > 0, "downward bowl under midpoint 1");
                assertTrue(passage.density(p[6], p[7] - 2.6, p[8], 2) > 0, "downward bowl under midpoint 2");
            }
        }
        assertTrue(styles.size() >= 3, "ice halls must produce varied architectural styles");
    }

    @Test void theFloorStandsOverItsKarstLevel() {
        for (CaveHalls.Kind kind : CaveHalls.Kind.values()) {
            for (CaveHalls.Hall h : halls(new FlatLand(120, kind, false), 3, 6)) {
                double level = new FlatLand(120, kind, false).level(CaveHalls.levelOf(kind), 0, 0);
                assertTrue(h.floor0 > level, kind + " floor base " + h.floor0 + " at or under its level " + level);
            }
        }
    }

    @Test void mountainReturnPassagesHaveDistinctOpeningsAndDifferentGrades() {
        var mountain = new FlatLand(244, CaveHalls.Kind.ICE, false, 34);
        double low = Double.POSITIVE_INFINITY, high = 0, biggestLegDifference = 0;
        int checked = 0;
        var archetypes = new java.util.HashSet<Integer>();
        for (var h : halls(mountain, 42, 4)) {
            assertTrue(h.icePassages.length >= 2);
            for (int i = 0; i < h.icePassages.length; i++) {
                archetypes.add(h.icePassages[i].archetype);
                double[] p = h.icePassages[i].path;
                for (int j = 0; j < i; j++) {
                    double[] q = h.icePassages[j].path;
                    assertTrue(Math.hypot(Math.hypot(p[9] - q[9], p[11] - q[11]), (p[10] - q[10]) / 1.6) > 8,
                            "two counted openings share the same air");
                    double starts = Math.hypot(Math.hypot(p[0] - q[0], p[2] - q[2]), (p[1] - q[1]) / 1.6);
                    double landings = Math.hypot(Math.hypot(p[3] - q[3], p[5] - q[5]), (p[4] - q[4]) / 1.6);
                    assertTrue(starts > 8 || landings > 10, "two passages follow the same first joint");
                }
                double drop = Math.abs(p[10] - p[1]);
                double run1 = Math.hypot(p[3] - p[0], p[5] - p[2]);
                double run2 = Math.hypot(p[6] - p[3], p[8] - p[5]);
                double run3 = Math.hypot(p[9] - p[6], p[11] - p[8]);
                double grade = drop / (run1 + run2 + run3);
                low = Math.min(low, grade); high = Math.max(high, grade);
                double g1 = Math.abs(p[4] - p[1]) / run1;
                double g2 = Math.abs(p[7] - p[4]) / run2;
                double g3 = Math.abs(p[10] - p[7]) / run3;
                biggestLegDifference = Math.max(biggestLegDifference, Math.max(Math.abs(g1 - g2), Math.abs(g2 - g3)));
                checked++;
            }
        }
        assertTrue(checked >= 4, "no mountain passages to compare");
        assertTrue(archetypes.size() >= 3, "ice passages must span multiple varied archetypes");
        assertTrue(high - low > 0.08, "the seed gives every descent the same grade");
        assertTrue(biggestLegDifference > 0.06, "all legs share identical slopes");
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
        // Ice skylights require mountain ground at Y88 or above; dripstone halls always remain closed.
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
                double gy = land.level(CaveHalls.levelOf(kind), 0, 0);
                for (double x = h.minX() - 90; x <= h.maxX() + 90 && !way; x += 2)
                    for (double z = h.minZ() - 90; z <= h.maxZ() + 90 && !way; z += 1)
                        for (double y = gy - 2; y <= gy + 2 && !way; y += 1) {
                            if (land.gallery(CaveHalls.levelOf(kind), (int) x, (int) Math.floor(y), (int) z) >= -0.3) continue;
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

    @Test void deepCathedralsKeepTheirPillarsFloorAndDarkRoof() {
        var found = halls(new FlatLand(106, CaveHalls.Kind.DEEP_ICE, false), 41551, 5);
        assertFalse(found.isEmpty());
        for (var h : found) {
            assertFalse(h.hasSky());
            assertTrue(h.icePassages.length >= 2 && h.icePassages.length <= 4);
            assertTrue(h.floor0 >= -57 && h.floor0 < -30);
            assertTrue(h.pillarCount >= 5 && h.pillarCount <= 9);
            assertTrue(h.lobe[2] >= 34 && h.lobe[2] <= 56);
            for (int i = 0; i < h.pillarCount; i++) {
                double x = h.pillars[3 * i], z = h.pillars[3 * i + 1], y = (h.roof(x,z) + h.floor(x,z)) / 2;
                assertTrue(h.roof(x,z) > h.floor(x,z) + 6);
                assertTrue(h.fromPillar(x,z) <= -3);
                assertTrue(h.density(x,y,z,2) > 0, "column severed inside the nave");
            }
        }
    }

    @Test void iceBreachesBendBetweenDomeAndMountainMouth() {
        int breaches = 0;
        for (var h : halls(new FlatLand(98, CaveHalls.Kind.ICE, false), 8888, 7)) {
            if (!h.hasSky()) continue;
            breaches++;
            double rise = 98 - h.skyY, mouthX = h.skyX + rise * h.skyLeanX, mouthZ = h.skyZ + rise * h.skyLeanZ;
            double offset = h.fromSky(mouthX, mouthZ);
            // Real sloping glacial fracture (27..39 deg off vertical), NOT a vertical missile silo!
            assertTrue(offset >= 0.45 * rise && offset <= 0.90 * rise, "offset " + offset + " vs rise " + rise);
            assertTrue(offset >= 2.0 * h.skyR, "mouth must be clearly offset from dome");
            assertTrue(h.skyShaft(mouthX, 98, mouthZ, 98));
            assertTrue(h.skyShaft(h.skyX, h.skyY, h.skyZ, 98));
            assertFalse(h.skyShaft(h.skyX, h.floor0, h.skyZ, 98));
            // Verify NO vertical laser column passes straight from surface to dome.
            boolean straightLaser = false;
            for (double dx = -h.skyR * 2; dx <= h.skyR * 2 && !straightLaser; dx += 1.0)
                for (double dz = -h.skyR * 2; dz <= h.skyR * 2 && !straightLaser; dz += 1.0) {
                    boolean open = true;
                    for (double y = h.skyY; y <= 98 && open; y += 1.0) open = h.skyShaft(h.skyX + dx, y, h.skyZ + dz, 98);
                    straightLaser = open;
                }
            assertFalse(straightLaser, "ice fracture must slant obliquely rather than drop vertically");
            for (int y = (int) h.skyY; y <= 98; y += 3) for (int dx = -48; dx <= 48; dx += 3)
                for (int dz = -48; dz <= 48; dz += 3) if (h.skyShaft(h.skyX + dx, y, h.skyZ + dz, 98))
                    assertTrue(Math.hypot(dx, dz) < h.skyHorizontalReach());
        }
        assertTrue(breaches > 0);
    }

    @Test void icePassagesStayConnectedAcrossDensityCellsAndProtectStructures() {
        int checked = 0;
        for (var h : halls(new FlatLand(98, CaveHalls.Kind.ICE, false), 321, 3)) {
            for (var pass : h.icePassages) {
                checked++;
                double[] p = pass.path;
                for (int a = 0; a <= 6; a += 3) for (int step = 0; step <= 24; step++) {
                    double t = step / 24.0;
                    double x = p[a] + t * (p[a + 3] - p[a]);
                    double y = p[a + 1] + t * (p[a + 4] - p[a + 1]) + 2.8; // walking waist above floor
                    double z = p[a + 2] + t * (p[a + 5] - p[a + 2]);
                    assertTrue(pass.density(x, y, z, 2) < 0 && h.reaches(x, z));
                    assertTrue(h.icePassagesIntersect(x - 2, y - 2, z - 2, x + 2, y + 2, z + 2));
                    // Trilinear interpolation of the eight cell corners is the density seen near the passage's centreline.
                    double ax = Math.floor(x / 4) * 4, ay = Math.floor(y / 4) * 4, az = Math.floor(z / 4) * 4;
                    double fx = (x - ax) / 4, fy = (y - ay) / 4, fz = (z - az) / 4, d = 0;
                    for (int i = 0; i <= 1; i++) for (int j = 0; j <= 1; j++) for (int k = 0; k <= 1; k++)
                        d += h.density(ax + 4 * i, ay + 4 * j, az + 4 * k, 2) * (i == 0 ? 1 - fx : fx) * (j == 0 ? 1 - fy : fy) * (k == 0 ? 1 - fz : fz);
                    assertTrue(d < 0, "interpolated wall on the centreline");
                }
                assertFalse(pass.intersects(pass.maxX + 10, pass.minY, pass.minZ, pass.maxX + 20, pass.maxY, pass.maxZ));
            }
        }
        assertTrue(checked > 0);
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
