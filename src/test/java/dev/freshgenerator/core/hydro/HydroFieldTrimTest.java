package dev.freshgenerator.core.hydro;

import org.junit.jupiter.api.Test;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** The query-tile trim of HydroField while other threads stamp the tiles they read (code review 29.11 #1: sorting by
 * the live stamps broke the sort contract - TimSort may throw and fail the chunk on a long pre-generation). */
class HydroFieldTrimTest {
    private static HydroField.Tile tile() {
        return new HydroField.Tile(new HydroReach[0], new HydroModel.Group[0], new HydroModel.Group[0], new HydroOutlet[0], new HydroMouth[0], null);
    }

    @Test void trimKeepsTheNewestHalfWhileOtherThreadsStampTiles() throws Exception {
        int max = 20_000;
        ConcurrentHashMap<Long, HydroField.Tile> tiles = new ConcurrentHashMap<>();
        HydroField.Tile[] all = new HydroField.Tile[2 * max + 2];
        for (int i = 0; i < all.length; i++) all[i] = tile();
        AtomicLong clock = new AtomicLong();
        AtomicBoolean stop = new AtomicBoolean();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread[] stampers = new Thread[4];
        for (int s = 0; s < stampers.length; s++) {
            int salt = s;
            stampers[s] = new Thread(() -> {
                long r = 0x9E3779B97F4A7C15L * (salt + 1);
                while (!stop.get()) {
                    r ^= r << 13; r ^= r >>> 7; r ^= r << 17;
                    // A read of an old tile takes the newest stamp, as HydroField.tile does.
                    all[(int) Math.floorMod(r, (long) all.length)].used = clock.incrementAndGet();
                }
            });
            stampers[s].start();
        }
        try {
            for (int round = 0; round < 40; round++) {
                for (int i = 0; i < all.length; i++) tiles.putIfAbsent((long) i, all[i]);
                try { HydroField.trimOldestHalf(tiles, max); }
                catch (Throwable t) { failure.set(t); break; }
                assertEquals(all.length - all.length / 2, tiles.size(), "the oldest half by count is forgotten");
            }
        } finally {
            stop.set(true);
            for (Thread t : stampers) t.join();
        }
        assertNull(failure.get(), () -> "trim under concurrent stamps: " + failure.get());
        // Below the limit nothing is forgotten.
        int before = tiles.size();
        HydroField.trimOldestHalf(tiles, before);
        assertEquals(before, tiles.size());
    }

    @Test void trimForgetsTheLeastRecentlyUsedTiles() {
        ConcurrentHashMap<Long, HydroField.Tile> tiles = new ConcurrentHashMap<>();
        for (long i = 0; i < 100; i++) { HydroField.Tile t = tile(); t.used = 1000 - i; tiles.put(i, t); }
        HydroField.trimOldestHalf(tiles, 64);
        assertEquals(50, tiles.size());
        for (long i = 0; i < 50; i++) assertTrue(tiles.containsKey(i), "a recently used tile stays: " + i);
    }
}
