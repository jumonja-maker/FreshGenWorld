package dev.freshgenerator.core;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class CellMemoTest {
    @Test void diagonalCellsDoNotCollideAndCacheIsBounded() {
        CellMemo<String> memo = new CellMemo<>(4, 128);
        AtomicInteger builds = new AtomicInteger();
        for (int i = -20; i < 20; i++) {
            String v = memo.get(i, i, (ci, cj) -> { builds.incrementAndGet(); return ci + ":" + cj; });
            assertEquals(i + ":" + i, v);
        }
        int afterFirst = builds.get();
        assertEquals(40, afterFirst);
        // Diagonal (i, i) entries must hit the cache instead of colliding on ci ^ cj == 0.
        for (int i = -20; i < 20; i++) {
            assertEquals(i + ":" + i, memo.get(i, i, (ci, cj) -> { builds.incrementAndGet(); return "rebuild"; }));
        }
        assertEquals(afterFirst, builds.get());
        // Null values are cached via NONE sentinel.
        assertNull(memo.get(999, 999, (ci, cj) -> { builds.incrementAndGet(); return null; }));
        int afterNull = builds.get();
        assertNull(memo.get(999, 999, (ci, cj) -> { builds.incrementAndGet(); return "unexpected"; }));
        assertEquals(afterNull, builds.get());
        // Exceeding maxMap stays bounded and returns exact values.
        for (int i = 0; i < 400; i++) {
            assertEquals(i + "," + (i * 3 + 1), memo.get(i, i * 3 + 1, (ci, cj) -> ci + "," + cj));
        }
    }

    @Test void concurrentLookupsAreConsistent() throws Exception {
        CellMemo<Long> memo = new CellMemo<>(5, 2048);
        Thread[] threads = new Thread[8];
        Throwable[] failure = new Throwable[1];
        for (int t = 0; t < threads.length; t++) {
            int salt = t;
            threads[t] = new Thread(() -> {
                try {
                    for (int k = 0; k < 2000; k++) {
                        int x = (k + salt * 13) % 97 - 48;
                        int z = (k * 7 + salt * 5) % 89 - 44;
                        long expected = (((long) x) << 32) ^ (z & 0xffffffffL);
                        long got = memo.get(x, z, (ci, cj) -> (((long) ci) << 32) ^ (cj & 0xffffffffL));
                        if (got != expected) throw new AssertionError("mismatch at " + x + "," + z);
                    }
                } catch (Throwable e) {
                    failure[0] = e;
                }
            });
            threads[t].start();
        }
        for (Thread t : threads) t.join();
        assertNull(failure[0]);
    }
}
