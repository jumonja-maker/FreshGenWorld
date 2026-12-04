package dev.freshgenerator.road;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;

import static org.junit.jupiter.api.Assertions.*;

/** Contracts of the road planner's memo (code audits 26.11 OpenAI FG94-02/FG094-02/FG094-03 and 27.11 K-10/K-11). */
class RoadMemoTest {
    @Test void aFailureIsComputedAgainAndAKnownValueReplacesAnAbsentOne() {
        var memo = new RoadNetwork.Memo<Long, String>(4, "test");
        int[] calls = {0};
        // A transient failure is no fact about the world: the key is computed again at once (code audit 01.12 V-1: the
        // next request computed it again, but the pair and the road built on it in the same request kept "no road").
        assertEquals("ok", memo.get(1L, () -> { if (calls[0]++ == 0) throw new IllegalStateException("transient"); return "ok"; }));
        assertEquals(2, calls[0]);
        // A failure that stays is kept as none after RETRIES attempts, without computing it again each time.
        int[] failing = {0};
        assertNull(memo.get(3L, () -> { failing[0]++; throw new IllegalStateException("broken"); }));
        assertEquals(RoadNetwork.Memo.RETRIES, failing[0]);
        assertNull(memo.get(3L, () -> { failing[0]++; return "never"; }));
        assertEquals(RoadNetwork.Memo.RETRIES, failing[0]);
        assertNull(memo.get(2L, () -> null));
        memo.offer(2L, "built");
        assertEquals("built", memo.get(2L, () -> "never"), "the village the world built replaces the absent plan");
        memo.offer(3L, "built");
        assertEquals("built", memo.get(3L, () -> "never"), "and the plan that failed");
    }

    /** Code audit 01.12 V-1: a value computed from another memo (a road pair from two village plans) never keeps the
     * "none" of a transient failure of its input. */
    @Test void aDerivedValueDoesNotKeepATransientFailure() {
        var plans = new RoadNetwork.Memo<Long, String>(16, "plan");
        var pairs = new RoadNetwork.Memo<Long, Boolean>(16, "pair");
        int[] calls = {0};
        java.util.function.LongFunction<String> plan = k -> plans.get(k, () -> {
            if (k == 7L && calls[0]++ == 0) throw new java.util.ConcurrentModificationException("palette");
            return "village " + k;
        });
        assertEquals(Boolean.TRUE, pairs.get(1L, () -> plan.apply(7L) != null && plan.apply(8L) != null));
        assertEquals(Boolean.TRUE, pairs.get(1L, () -> false));
    }

    @Test void aValueOfferedWhileTheKeyIsComputedWins() throws Exception {
        var memo = new RoadNetwork.Memo<Long, String>(4, "test");
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        Thread t = new Thread(() -> memo.get(7L, () -> {
            started.countDown();
            try { release.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return null;
        }));
        t.start();
        started.await();
        memo.offer(7L, "known");
        release.countDown();
        t.join();
        assertEquals("known", memo.get(7L, () -> "recomputed"));
    }

    /** Code audit 28.11: an offer completed the future of a computation that then threw; the catch removed the entry, so
     * the first request got the village plan, holds() said false and the next request planned the village again. */
    @Test void aValueOfferedBeforeTheComputationFailsStays() throws Exception {
        var memo = new RoadNetwork.Memo<Long, String>(4, "test");
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        String[] first = new String[1];
        Thread t = new Thread(() -> first[0] = memo.get(9L, () -> {
            started.countDown();
            try { release.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            throw new IllegalStateException("model failure");
        }));
        t.start();
        started.await();
        memo.offer(9L, "generated-village");
        release.countDown();
        t.join();
        assertEquals("generated-village", first[0]);
        assertTrue(memo.holds(9L), "the offered value was dropped by the failed computation");
        assertEquals("generated-village", memo.get(9L, () -> "replanned"));
    }

    @Test void failuresAndOffersKeepTheMemoBounded() {
        var memo = new RoadNetwork.Memo<Long, String>(4, "test");
        for (long k = 0; k < 1000; k++) memo.get(k, () -> { throw new IllegalStateException("x"); });
        assertTrue(memo.order.size() <= 8, "failed keys pile up in the eviction order: " + memo.order.size());
        for (long k = 0; k < 1000; k++) memo.offer(10_000 + k, "v");
        assertTrue(memo.map.size() <= 5, "offers pass the limit: " + memo.map.size());
    }

    /** Audit 27bd45ad CODE-R27-EDGE: the "none" of a plan that failed RETRIES times is evicted; the plan that comes back
     * (offered by the world or computed again) is a replacement, and the decisions taken on it are dropped. */
    @Test void aFailedPlanThatComesBackAfterAnEvictionIsAReplacement() {
        int[] dropped = {0};
        var memo = new RoadNetwork.Memo<Long, String>(4, "plan", () -> dropped[0]++);
        assertNull(memo.get(1L, () -> { throw new IllegalStateException("broken"); }));
        assertNull(memo.get(2L, () -> { throw new IllegalStateException("broken"); }));
        for (long k = 100; k < 120; k++) memo.get(k, () -> "v");
        assertFalse(memo.map.containsKey(1L) || memo.map.containsKey(2L), "the failed entries were evicted");
        assertTrue(memo.offer(1L, "built"), "the world's village replaces an evicted failure");
        assertEquals("v2", memo.get(2L, () -> "v2"));
        assertEquals(1, dropped[0], "a failed plan computed again drops the decisions on it");
        // A plan that never failed is a first entry, as before.
        for (long k = 200; k < 220; k++) memo.get(k, () -> null);
        assertFalse(memo.offer(200L, "built"));
        assertEquals(1, dropped[0]);
    }
}
