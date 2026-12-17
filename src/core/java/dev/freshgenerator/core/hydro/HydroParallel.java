package dev.freshgenerator.core.hydro;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;

/** Runs independent pure work items (rows of model samples) on the calling thread and on a shared pool of helpers.
 * <p>Building the drainage model of a fresh area is serial: one thread builds a query tile while the others wait for
 * it (bench 28.11, seed 42 lowland: 80% of the wall time a single thread ran, 28 model tiles of 67 ms each for 36
 * chunks). The samples of a model tile are pure functions of their position, written to their own slots, so the
 * result does not depend on which thread computes which row.
 * <p>The caller claims items itself until none are left, so it never waits for a helper that has not started (a busy
 * pool only makes it slower); it then waits for the items helpers have claimed. Helpers run only these items: they
 * never reach the model, its maps or the chunk executor, so no lock of the caller is needed by them. Not a
 * ForkJoinPool: a join from a game worker would help with unrelated chunk tasks that re-enter the model under the
 * caller's map lock. */
final class HydroParallel {
    private HydroParallel() { }

    /** Helpers besides the caller (capped at physical-core share so C2ME workers are never oversubscribed). */
    static final int HELPERS = Math.max(0, Math.min(8, Runtime.getRuntime().availableProcessors() / 2));
    /** Helpers run a notch below the game's threads (code review 29.11 #8: fifteen helpers at normal priority competed
     * with the server and the render thread in single player). Work waits in the queue only while the helpers are
     * busy; a caller that finds a full queue does its items itself, so stale jobs (each holding a model tile or a wave
     * of corners until a helper drops it) stay bounded. */
    private static final ThreadPoolExecutor POOL = HELPERS == 0 ? null : new ThreadPoolExecutor(HELPERS, HELPERS, 0, TimeUnit.MILLISECONDS,
            new LinkedBlockingQueue<>(), runnable -> {
        Thread t = new Thread(runnable, "FreshGenerator drainage sampler");
        t.setDaemon(true);
        // The caller waits for the items its helpers started: a helper below the priority of the game's workers starved
        // under full load and held the caller (and its tile) for seconds - a priority inversion (audit 01.12, 02 B-6).
        t.setPriority(Thread.NORM_PRIORITY);
        return t;
    });

    /** Tests: the reference computation, everything on the calling thread. */
    private static final ThreadLocal<Boolean> SERIAL = new ThreadLocal<>();
    static void serially(Runnable work) {
        SERIAL.set(Boolean.TRUE);
        try { work.run(); } finally { SERIAL.remove(); }
    }
    /** Whether work handed to run() can reach other cores (prefetches are pointless otherwise). */
    static boolean active() { return POOL != null && SERIAL.get() == null; }

    /** Runs item(0..n-1), each exactly once; returns when all are done. The first failure is rethrown. */
    static void run(int n, IntConsumer item) {
        if (n < 2 || !active()) {
            for (int i = 0; i < n; i++) item.accept(i);
            return;
        }
        Job job = new Job(n, item);
        int helpers = Math.min(HELPERS, n - 1);
        for (int h = 0; h < helpers && POOL.getQueue().size() < HELPERS; h++) {
            try { POOL.execute(job::work); }
            catch (java.util.concurrent.RejectedExecutionException e) { break; }
        }
        job.work();
        job.await();
    }

    private static final class Job {
        final int n;
        final IntConsumer item;
        final AtomicInteger next = new AtomicInteger(), done = new AtomicInteger();
        volatile Throwable failure;
        Job(int n, IntConsumer item) { this.n = n; this.item = item; }

        void work() {
            for (int i; (i = next.getAndIncrement()) < n; ) {
                try {
                    if (failure == null) item.accept(i);
                } catch (Throwable t) {
                    synchronized (this) { if (failure == null) failure = t; }
                } finally {
                    if (done.incrementAndGet() == n) synchronized (this) { notifyAll(); }
                }
            }
        }

        void await() {
            if (done.get() < n) {
                boolean interrupted = false;
                try {
                    java.util.concurrent.ForkJoinPool.managedBlock(new java.util.concurrent.ForkJoinPool.ManagedBlocker() {
                        @Override public boolean block() throws InterruptedException {
                            synchronized (Job.this) {
                                while (done.get() < n) Job.this.wait();
                            }
                            return true;
                        }
                        @Override public boolean isReleasable() { return done.get() >= n; }
                    });
                } catch (InterruptedException e) {
                    interrupted = true;
                    synchronized (this) {
                        while (done.get() < n) {
                            try { wait(); } catch (InterruptedException ignored) { }
                        }
                    }
                }
                if (interrupted) Thread.currentThread().interrupt();
            }
            Throwable t = failure;
            if (t instanceof RuntimeException r) throw r;
            if (t instanceof Error e) throw e;
            if (t != null) throw new IllegalStateException(t);
        }
    }
}
