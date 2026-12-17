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
        int idx = (int) ((tid ^ (tid >>> 7)) * 0x9E3779B9L) & MASK;
        Slot s = slots.getAcquire(idx);
        if (s != null && s.tid == tid) return s.ctx;
        return slowGet(cur, tid, idx, s);
    }

    private SamplerContext slowGet(Thread cur, long tid, int base, Slot first) {
        for (int step = 0; step < 4; step++) {
            int idx = (base + step) & MASK;
            Slot s = step == 0 ? first : slots.getAcquire(idx);
            if (s != null && s.tid == tid) return s.ctx;
            if (reclaimable(s)) {
                SamplerContext ctx = SamplerContext.builder().enableCaches().build();
                Slot next = new Slot(tid, new WeakReference<>(cur), ctx);
                if (slots.compareAndSet(idx, s, next)) return ctx;
                Slot now = slots.getAcquire(idx);
                if (now != null && now.tid == tid) return now.ctx;
            }
        }
        return SamplerContext.builder().enableCaches().build();
    }

    private static boolean reclaimable(Slot s) {
        if (s == null) return true;
        Thread t = s.thread.get();
        return t == null || !t.isAlive();
    }
}
