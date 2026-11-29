package dev.freshgenerator.core.hydro;

import org.junit.jupiter.api.Test;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicIntegerArray;

import static org.junit.jupiter.api.Assertions.*;

class HydroParallelTest {
    @Test void everyItemRunsExactlyOnceAndIsVisibleToTheCaller() throws Exception {
        // Several callers at once (game workers building different model tiles) share the helpers.
        ExecutorService callers = Executors.newFixedThreadPool(4);
        try {
            var jobs = new java.util.ArrayList<Future<?>>();
            for (int c = 0; c < 4; c++) jobs.add(callers.submit(() -> {
                for (int round = 0; round < 50; round++) {
                    int n = 1 + round * 7;
                    AtomicIntegerArray hits = new AtomicIntegerArray(n);
                    long[] plain = new long[n];
                    HydroParallel.run(n, i -> { hits.incrementAndGet(i); plain[i] = (long) i * i + 1; });
                    for (int i = 0; i < n; i++) {
                        assertEquals(1, hits.get(i), "item " + i + " of " + n);
                        assertEquals((long) i * i + 1, plain[i], "plain write of item " + i + " seen by the caller");
                    }
                }
                return null;
            }));
            for (Future<?> j : jobs) j.get(60, TimeUnit.SECONDS);
        } finally { callers.shutdownNow(); }
    }

    @Test void aFailureReachesTheCallerAfterTheOtherItems() {
        AtomicIntegerArray hits = new AtomicIntegerArray(64);
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> HydroParallel.run(64, i -> {
            hits.incrementAndGet(i);
            if (i == 17) throw new IllegalStateException("item 17");
        }));
        assertEquals("item 17", e.getMessage());
        for (int i = 0; i < 64; i++) assertTrue(hits.get(i) <= 1, "item " + i + " ran at most once");
    }

    @Test void nestedRunsFinishWithoutHelpers() throws Exception {
        // Items that themselves split work (the pool may be saturated): the caller of each level does what is left.
        long[] sums = new long[32];
        CompletableFuture<Void> done = CompletableFuture.runAsync(() -> HydroParallel.run(32, i -> {
            long[] part = new long[32];
            HydroParallel.run(32, k -> part[k] = (long) i * 100 + k);
            long s = 0; for (long v : part) s += v;
            sums[i] = s;
        }));
        done.get(60, TimeUnit.SECONDS);
        for (int i = 0; i < 32; i++) assertEquals(32L * i * 100 + 496, sums[i]);
    }

    @Test void parallelModelEqualsTheSerialOne() {
        // Tile samples on other cores and the corner prefetch of the lake fills give the very model the calling thread
        // alone computes: routing, channels, node water and the block columns (lake masks, levels, carved ground).
        for (HydroModelTest.Field f : new HydroModelTest.Field[]{HydroModelTest.pitPlane(0, 0.15), HydroModelTest.island(0, 0.1)}) {
            HydroField serial = new HydroField(new HydroModel(f, 7)), parallel = new HydroField(new HydroModel(f, 7));
            StringBuilder a = new StringBuilder(), b = new StringBuilder();
            HydroParallel.serially(() -> describe(serial, a));
            describe(parallel, b);
            assertTrue(a.length() > 0);
            assertEquals(a.toString(), b.toString());
        }
    }
    private static void describe(HydroField field, StringBuilder out) {
        HydroModel m = field.model();
        for (int j = -24; j <= 24; j += 2) for (int i = -12; i <= 36; i += 2) {
            long k = HydroModel.node(i, j);
            out.append(m.down(k)).append(',').append(m.channel(k)).append(',').append(m.water(k)).append(';');
        }
        HydroField.Column c = new HydroField.Column();
        for (int z = -700; z <= 700; z += 7) for (int x = -300; x <= 1100; x += 7) {
            field.column(x, z, c);
            out.append(c.terrain).append(',').append(c.water).append(',').append(c.kind).append(',').append(c.width).append(';');
        }
    }
}
