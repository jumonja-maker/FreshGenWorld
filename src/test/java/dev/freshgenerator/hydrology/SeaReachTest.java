package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.hydro.BaseTerrain;
import dev.freshgenerator.core.hydro.HydroInputs;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class SeaReachTest {
    /** Land at Y70 with a sea west of x = -2000 (floor Y40), a pond of radius 120 at (600, 0) (floor Y55) and a bay of
     * 600 x 600 blocks (0.36 km2, a pocket on its own) joined to the sea by a strait 64 blocks wide (floor Y50). */
    record Ground() implements HydroInputs {
        public double height(int x, int z) {
            if (x < -2000) return 40;
            if (Math.hypot(x - 600, z) < 120) return 55;
            if (x >= -1600 && x < -1000 && Math.abs(z - 2000) < 300) return 50;  // the bay
            if (x >= -2000 && x < -1600 && Math.abs(z - 2000) < 32) return 50;   // its strait
            return 70;
        }
        public double continents(int x, int z) { return 0.1; }
        public double temperature(int x, int z) { return 0; }
        public double moisture(int x, int z) { return 0; }
        public double erosion(int x, int z) { return 0; }
    }

    @Test void terrainIndexSharesLiveReachAndReplacesClearedReference() throws Exception {
        BaseTerrain terrain = new BaseTerrain(new Ground());
        SeaReach first = SeaReach.forTerrain(terrain);
        assertSame(first, SeaReach.forTerrain(terrain));
        var map = SeaReach.class.getDeclaredField("BY_TERRAIN");
        var lock = SeaReach.class.getDeclaredField("WORLDS");
        map.setAccessible(true);
        lock.setAccessible(true);
        synchronized (lock.get(null)) {
            Object stored = ((java.util.Map<?, ?>)map.get(null)).get(terrain);
            var ref = assertInstanceOf(java.lang.ref.WeakReference.class, stored);
            assertSame(first, ref.get());
            ref.clear(); // emulate collection deterministically
        }
        SeaReach second = SeaReach.forTerrain(terrain);
        assertNotSame(first, second);
        assertSame(second, SeaReach.forTerrain(terrain));
        assertEquals(first.reach(600, 0), second.reach(600, 0));
    }

    @Test void pondIsAPocketTheSeaAndItsBayAreOpen() {
        SeaReach r = SeaReach.forTerrain(new BaseTerrain(new Ground()));
        assertFalse(r.open(600, 0), "pond centre");
        assertFalse(r.open(600 + 125, 0), "pond shore (next water cell)");
        assertTrue(r.open(-3000, 0), "sea");
        assertTrue(r.open(-1300, 2000), "small bay open through its strait");
        assertFalse(r.open(3000, 3000), "dry land far from water is not open sea");
        // A beach keeps its sand only by the water (user screenshots 04.12): dry land tells "no water" from the sea.
        assertEquals(SeaReach.NO_WATER, r.reach(3000, 3000), "dry land far from water");
        assertEquals(SeaReach.SEA, r.reach(-2010, 0), "the sea shore");
        assertEquals(SeaReach.POCKET, r.reach(600, 0), "pond");
    }

    @Test void verdictDoesNotDependOnTheOrderOfQueries() {
        List<int[]> points = new ArrayList<>();
        for (int z = -2400; z <= 2800; z += 40) for (int x = -2600; x <= 1000; x += 40) points.add(new int[]{x, z});
        SeaReach a = SeaReach.forTerrain(new BaseTerrain(new Ground()));
        boolean[] first = new boolean[points.size()];
        for (int i = 0; i < points.size(); i++) first[i] = a.open(points.get(i)[0], points.get(i)[1]);
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < points.size(); i++) order.add(i);
        Collections.shuffle(order, new Random(7));
        SeaReach b = SeaReach.forTerrain(new BaseTerrain(new Ground()));
        for (int i : order) assertEquals(first[i], b.open(points.get(i)[0], points.get(i)[1]), "point " + points.get(i)[0] + "," + points.get(i)[1]);
    }

    /** Sea south of z = 64 (floor Y40), land at Y70 north of it, and a pond (floor Y55) a few blocks north-west of a sea
     * beach: the beach column sees pond cells and sea cells in the same ring. */
    record PondBySea() implements HydroInputs {
        public double height(int x, int z) {
            if (z > 64) return 40;
            if (Math.abs(x) <= 40 && z >= 0 && z <= 30) return 55;
            return 70;
        }
        public double continents(int x, int z) { return 0.1; }
        public double temperature(int x, int z) { return 0; }
        public double moisture(int x, int z) { return 0; }
        public double erosion(int x, int z) { return 0; }
    }

    @Test void aSeaBeachNextToAPondStaysOnTheSea() {
        SeaReach r = SeaReach.forTerrain(new BaseTerrain(new PondBySea()));
        assertEquals(-1, r.known(0, 40), "nothing explored yet");
        // Own cell (0, 1) is dry; the first ring holds the pond (north-west, met first) and the sea (south).
        assertTrue(r.open(0, 40), "sea beach beside a pond");
        assertEquals(1, r.known(0, 40), "remembered");
        assertFalse(r.open(0, 10), "the pond itself");
        assertEquals(0, r.known(0, 10));
    }

    @Test void deepEnclosedInlandSeaIsClassifiedAsSeaWhileShallowPondStaysPocket() {
        HydroInputs deepBasin = new HydroInputs() {
            public double height(int x, int z) {
                if (x >= 0 && x < 768 && z >= 0 && z < 640) {
                    double edge = Math.min(Math.min(x, 768 - x), Math.min(z, 640 - z));
                    return edge > 96 ? -15.0 : 50.0;
                }
                if (Math.hypot(x + 1200, z) < 120) return 55.0;
                return 74.0;
            }
            public double continents(int x, int z) { return 0.2; }
            public double temperature(int x, int z) { return 0.6; }
            public double moisture(int x, int z) { return -0.2; }
            public double erosion(int x, int z) { return 0.0; }
        };
        SeaReach r1 = SeaReach.forTerrain(new BaseTerrain(deepBasin));
        assertTrue(r1.open(384, 320), "Deep 0.49 km2 abyssal inland sea must be classified as open sea");
        assertEquals(SeaReach.SEA, r1.reach(384, 320));
        assertFalse(r1.open(-1200, 0), "Shallow pond must remain an enclosed pocket");
        assertEquals(SeaReach.POCKET, r1.reach(-1200, 0));

        SeaReach r2 = SeaReach.forTerrain(new BaseTerrain(deepBasin));
        assertTrue(r2.open(16, 16), "Starting from shallow rim of deep inland sea must give identical SEA verdict");
        assertTrue(r2.open(384, 320));
    }
}
