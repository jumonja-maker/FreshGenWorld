package dev.freshgenerator.core.hydro;

import org.junit.jupiter.api.Test;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** The query-tile trim of HydroField while other threads stamp the tiles they read (code review 29.11 #1: sorting by
 * the live stamps broke the sort contract - TimSort may throw and fail the chunk on a long pre-generation). */
class HydroFieldTrimTest {
    @Test void stopDropsBuffersOnSurvivingWorkersWithoutChangingResults() throws Exception {
        var ocean=new HydroModelTest.Field((x,z)->32.0,(x,z)->-0.5,0,0,0);
        var field=new HydroField(new HydroModel(ocean,42));
        var threads=HydroField.class.getDeclaredField("LOCAL");
        threads.setAccessible(true);
        var local=(ThreadLocal<?>)threads.get(null);
        try(var pool=Executors.newSingleThreadExecutor()){
            double before=pool.submit(()->field.terrainAt(173,-12)).get();
            Object slot=pool.submit(local::get).get();
            var value=slot.getClass().getDeclaredField("value");
            value.setAccessible(true);
            Object old=value.get(slot);
            assertNotNull(old);
            HydroField.clearOnStop();
            assertNull(value.get(slot));
            assertEquals(before,pool.submit(()->field.terrainAt(173,-12)).get().doubleValue());
            assertNotNull(value.get(slot));
            assertNotSame(old,value.get(slot));
        }
    }

    private static HydroField.Tile tile() {
        return new HydroField.Tile(new HydroReach[0], new HydroModel.Group[0], new HydroModel.Group[0], new HydroOutlet[0], new HydroMouth[0], null);
    }

    @Test void renewalFencesBothBuilderAndWaiterOfAnOldTile() throws Exception {
        // Pause a real build in the old model. A new request must finish before the old one is released.
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var first = new AtomicBoolean(true);
        var ocean = new HydroModelTest.Field((x, z) -> {
            if (first.compareAndSet(true, false)) {
                entered.countDown();
                try { assertTrue(release.await(30, TimeUnit.SECONDS)); }
                catch (InterruptedException e) { throw new AssertionError(e); }
            }
            return 32.0;
        }, (x, z) -> -0.5, 0, 0, 0);
        var old = new HydroModel(ocean, 42);
        var field = new HydroField(old);
        try (var pool = Executors.newFixedThreadPool(3)) {
            try {
                var owner = pool.submit(() -> field.tile(0, 0));
                assertTrue(entered.await(10, TimeUnit.SECONDS));
                var reader = new AtomicReference<Thread>();
                var waiter = pool.submit(() -> {
                    reader.set(Thread.currentThread());
                    return field.tile(0, 0);
                });
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while ((reader.get() == null || reader.get().getState() != Thread.State.WAITING)
                        && System.nanoTime() < deadline) Thread.sleep(1);
                assertNotNull(reader.get());
                assertEquals(Thread.State.WAITING, reader.get().getState(), "reader must await the old future");
                assertFalse(waiter.isDone());

                var model = field.renew(old);
                assertSame(model, field.renew(old), "one replacement even with concurrent renewal requests");
                assertFalse(field.ready(0, 0));
                var fresh = pool.submit(() -> field.tile(0, 0)).get(10, TimeUnit.SECONDS);
                assertSame(model, fresh.model);
                assertTrue(field.ready(0, 0));
                release.countDown();
                assertSame(fresh, owner.get(10, TimeUnit.SECONDS));
                assertSame(fresh, waiter.get(10, TimeUnit.SECONDS));
                assertTrue(field.ready(0, 0), "late completion cannot poison the front cache");
                assertSame(fresh, field.tile(0, 0));
                field.tile(32 * HydroField.QUERY, 0); // evict the same front-cache slot
                assertSame(fresh, field.tile(0, 0), "the backing map is also isolated");
            } finally {
                release.countDown();
            }
        }
    }

    @Test void oxbowPointChunkAndBoxAgreeAfterRenewal() {
        var island = new HydroModelTest.Field((x, z) -> 93 - 0.010 * Math.hypot(x, z)
                + 1.8 * HydroModelTest.noise(11, x / 200.0, z / 240.0),
                (x, z) -> Math.hypot(x, z) > 3000 ? -0.5 : 0.1, 0.4, 0.85, 0);
        var field = new HydroField(new HydroModel(island, 42));
        int x = -846, z = -2257;
        assertTrue(field.oxbowAt(x, z));
        assertTrue(field.oxbowNearChunk(x & ~15, z & ~15));
        var old = field.oxbowsIn(-870, -2300, -800, -2200);
        assertFalse(old.isEmpty());
        field.renew(field.model());
        assertFalse(field.ready(x, z));
        assertTrue(field.oxbowNearChunk(x & ~15, z & ~15));
        assertTrue(field.oxbowAt(x, z));
        var fresh = field.oxbowsIn(-870, -2300, -800, -2200);
        assertEquals(old.size(), fresh.size());
        for (int i = 0; i < old.size(); i++) {
            assertNotSame(old.get(i), fresh.get(i));
            assertArrayEquals(old.get(i), fresh.get(i));
        }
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
