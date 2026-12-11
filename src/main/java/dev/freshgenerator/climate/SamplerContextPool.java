package dev.freshgenerator.climate;

import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;

import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicReferenceArray;

/** Instance-owned lock-free pool of per-thread caching {@link SamplerContext} instances.
 * <p>Eliminates both per-call {@code SamplerContext.builder().enableCaches().build()} heap churn and the strong
 * world/sampler retention leaks of instance {@link ThreadLocal} fields on long-lived worker pools: dead threads' slots
 * are reclaimed automatically via {@link WeakReference}, and the entire pool is collected with the owning world. */
public final class SamplerContextPool {
    private static final int SIZE = 64, MASK = SIZE - 1;
    private record Slot(long tid, WeakReference<Thread> thread, SamplerContext ctx) { }
    private final AtomicReferenceArray<Slot> slots = new AtomicReferenceArray<>(SIZE);

    public SamplerContext get() {
        Thread cur = Thread.currentThread();
        long tid = cur.threadId();
        int idx = (int) tid & MASK;
        Slot s = slots.getAcquire(idx);
        if (s != null && s.tid == tid) return s.ctx;
        return slowGet(cur, tid, idx, s);
    }

    private SamplerContext slowGet(Thread cur, long tid, int idx, Slot s) {
        if (reclaimable(s)) {
            SamplerContext ctx = SamplerContext.builder().enableCaches().build();
            Slot next = new Slot(tid, new WeakReference<>(cur), ctx);
            if (slots.compareAndSet(idx, s, next)) return ctx;
            Slot now = slots.getAcquire(idx);
            if (now != null && now.tid == tid) return now.ctx;
        }
        int idx2 = (idx + 17) & MASK;
        Slot s2 = slots.getAcquire(idx2);
        if (s2 != null && s2.tid == tid) return s2.ctx;
        if (reclaimable(s2)) {
            SamplerContext ctx = SamplerContext.builder().enableCaches().build();
            Slot next = new Slot(tid, new WeakReference<>(cur), ctx);
            if (slots.compareAndSet(idx2, s2, next)) return ctx;
            Slot now = slots.getAcquire(idx2);
            if (now != null && now.tid == tid) return now.ctx;
        }
        return SamplerContext.builder().enableCaches().build();
    }

    private static boolean reclaimable(Slot s) {
        if (s == null) return true;
        Thread t = s.thread.get();
        return t == null || !t.isAlive();
    }
}
