package dev.freshgenerator.core;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ForkJoinPool;

/** Waits for another thread's computation without running other tasks meanwhile. A join of a CompletableFuture in a
 * worker of a ForkJoinPool (the game's worker pool) runs unrelated queued tasks - other chunks - on the waiting thread
 * while it waits; such a task can wait in turn for what the waiting thread holds further down its own stack (a drainage
 * tile it builds, a road it plans), and the waits close a ring (01.12: the server stopped at "Selecting global world
 * spawn"). The wait here only blocks; in a ForkJoinPool it is a managed block, so the pool may start a spare worker
 * instead of running tasks on this thread. */
public final class Waits {
    private Waits() {}

    /** The value of f, waited for without helping; an exceptional completion is thrown as by join. */
    public static <V> V await(CompletableFuture<V> f) {
        if (!f.isDone()) {
            CountDownLatch done = new CountDownLatch(1);
            f.whenComplete((v, e) -> done.countDown());
            ForkJoinPool.ManagedBlocker blocker = new ForkJoinPool.ManagedBlocker() {
                @Override public boolean block() throws InterruptedException { done.await(); return true; }
                @Override public boolean isReleasable() { return done.getCount() == 0; }
            };
            boolean interrupted = false;
            while (done.getCount() > 0) {
                try { ForkJoinPool.managedBlock(blocker); }
                catch (InterruptedException e) { interrupted = true; }
            }
            if (interrupted) Thread.currentThread().interrupt();
        }
        return f.join(); // done: returns or throws at once, runs nothing
    }
}
