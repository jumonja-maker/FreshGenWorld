package dev.freshgenerator;

import dev.freshgenerator.core.CaveRooms;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Random;
import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.*;

/** The squared-distance test in front of hypot (29.11) is a speed-up only: the same room for every point, also at the
 * very edge of a room's reach. */
class CaveRoomsNearTest {
    /** near() as it was: hypot for every room of the nine cells. */
    private static CaveRooms.Room reference(double x, double z, BiFunction<Integer, Integer, CaveRooms.Room> cache) {
        int i = (int) Math.floor(x / CaveRooms.CELL), j = (int) Math.floor(z / CaveRooms.CELL);
        CaveRooms.Room best = null; double bestD = Double.MAX_VALUE;
        for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
            CaveRooms.Room r = cache.apply(i + di, j + dj);
            if (r == null) continue;
            double d = Math.hypot(x - r.x, z - r.z);
            if (d < r.reach() && d < bestD) { best = r; bestD = d; }
        }
        return best;
    }

    @Test void nearFindsTheRoomOfTheHypotTest() {
        int checked = 0, edge = 0, found = 0;
        for (long seed : new long[]{1, 42, 7391827364L, -869037079925913110L}) {
            CaveRooms rooms = new CaveRooms(seed);
            HashMap<Long, CaveRooms.Room> memo = new HashMap<>();
            BiFunction<Integer, Integer, CaveRooms.Room> cache = (i, j) -> memo.computeIfAbsent(((long) i << 32) ^ (j & 0xffffffffL), k -> rooms.room(i, j));
            Random random = new Random(seed);
            for (int n = 0; n < 40_000; n++) {
                double x = random.nextDouble() * 40_000 - 20_000, z = random.nextDouble() * 40_000 - 20_000;
                if (random.nextBoolean()) { x = Math.floor(x); z = Math.floor(z); }
                CaveRooms.Room want = reference(x, z, cache);
                assertSame(want, rooms.near(x, z, cache), "point " + x + "," + z);
                if (want != null) found++;
                checked++;
            }
            // Points at the reach of real rooms: just inside, on it and just outside, by a few ulps and by 1e-12..1e-6.
            for (int i = -12; i <= 12; i++) for (int j = -12; j <= 12; j++) {
                CaveRooms.Room r = cache.apply(i, j);
                if (r == null) continue;
                for (double f : new double[]{1 - 1e-6, 1 - 1e-9, 1 - 1e-12, 1 - 1e-15, 1, 1 + 1e-15, 1 + 1e-12, 1 + 1e-9, 1 + 1e-6}) {
                    double a = random.nextDouble() * 2 * Math.PI, d = r.reach() * f;
                    double x = r.x + Math.cos(a) * d, z = r.z + Math.sin(a) * d;
                    for (int u = -2; u <= 2; u++) {
                        double xu = x + u * Math.ulp(x);
                        assertSame(reference(xu, z, cache), rooms.near(xu, z, cache), "edge " + xu + "," + z);
                        edge++;
                    }
                }
            }
        }
        System.out.println("CAVE_NEAR points " + checked + " with a room " + found + " edge points " + edge);
        assertTrue(found > 1000 && edge > 1000, "rooms found " + found + ", edge points " + edge);
    }
}
