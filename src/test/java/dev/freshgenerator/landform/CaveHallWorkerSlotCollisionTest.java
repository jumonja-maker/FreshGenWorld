package dev.freshgenerator.landform;

import dev.freshgenerator.core.CaveHalls;
import dev.freshgenerator.core.Landforms;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroInputs;
import dev.freshgenerator.core.hydro.HydroModel;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** Regression lock for BUG-H11: CaveHallDensity.Model secondary probe uses upper bits (tid >>> 6), so two live threads
 * colliding on (tid & 63) both cache distinct WorkerSlots without per-call heap allocations after warmup. */
class CaveHallWorkerSlotCollisionTest {
    private static DensitySampler constant(float v) {
        return new DensitySampler() {
            @Override public float sampleValue(SamplerContext ctx, int x, int y, int z) { return v; }
            @Override public void sampleVolume(SamplerContext ctx, DensityBuffer out, DensityVolume vol) {
                DensitySampler.sampleVolumeNaive(ctx, out, vol, this);
            }
        };
    }

    @Test
    void threadsCollidingOnLowSixBitsCacheIntoDistinctWorkerSlots() throws Exception {
        HydroInputs inputs = new HydroInputs() {
            @Override public double height(int x, int z) { return 80.0; }
            @Override public double continents(int x, int z) { return 0.3; }
            @Override public double temperature(int x, int z) { return 0.0; }
            @Override public double moisture(int x, int z) { return 0.0; }
            @Override public double erosion(int x, int z) { return 0.0; }
        };
        HydroField field = new HydroField(new HydroModel(inputs, 42L));
        DensitySampler zero = constant(0f);
        LandformDensity.World landforms = new LandformDensity.World(new Landforms(42L), constant(80f));
        CaveHallDensity.Model model = new CaveHallDensity.Model(
                new CaveHalls(42L), field, zero, zero, landforms,
                zero, zero, zero, zero, zero, zero, zero, zero, zero,
                null, true, null);

        Method workerMethod = CaveHallDensity.Model.class.getDeclaredMethod("worker");
        workerMethod.setAccessible(true);

        // Keep ONE live thread holding slot (tidA & 63), advance JVM thread IDs by 64 via short-lived threads
        // (which exit so the rest of the 64-slot table stays free), then spawn thread B with the EXACT same (tidB & 63)
        // and distinct (tidB >>> 6). Both must cache into distinct WorkerSlots with zero allocations after warmup!
        CountDownLatch holderReady = new CountDownLatch(1);
        CountDownLatch releaseBoth = new CountDownLatch(1);
        long[] holderTid = new long[1];
        Object[] holderFirst = new Object[1], holderSecond = new Object[1];
        AtomicReference<Throwable> err = new AtomicReference<>();

        Thread holder = new Thread(() -> {
            try {
                holderTid[0] = Thread.currentThread().threadId();
                holderFirst[0] = workerMethod.invoke(model);
                holderReady.countDown();
                releaseBoth.await();
                holderSecond[0] = workerMethod.invoke(model);
            } catch (Throwable ex) {
                err.compareAndSet(null, ex);
                holderReady.countDown();
            }
        }, "cave-hall-holder");
        holder.start();
        holderReady.await();

        int targetBucket = (int) (holderTid[0] & 63L);
        Thread collider = null;
        Object[] colFirst = new Object[1], colSecond = new Object[1];
        long[] colTid = new long[1];

        for (int attempt = 0; attempt < 256 && collider == null; attempt++) {
            Thread probe = new Thread(() -> {}, "probe-" + attempt);
            long tid = probe.threadId();
            if ((int) (tid & 63L) == targetBucket && (tid >>> 6) != (holderTid[0] >>> 6)) {
                // Next thread will be targetBucket + 1; instead check right BEFORE launching a live worker!
                CountDownLatch cReady = new CountDownLatch(1);
                Thread live = new Thread(() -> {
                    try {
                        colTid[0] = Thread.currentThread().threadId();
                        colFirst[0] = workerMethod.invoke(model);
                        colSecond[0] = workerMethod.invoke(model);
                        cReady.countDown();
                        releaseBoth.await();
                    } catch (Throwable ex) {
                        err.compareAndSet(null, ex);
                        cReady.countDown();
                    }
                }, "cave-hall-collider");
                // If probe itself matched, we want a live thread matching targetBucket: keep stepping until live matches!
                if ((int) (live.threadId() & 63L) == targetBucket && (live.threadId() >>> 6) != (holderTid[0] >>> 6)) {
                    live.start();
                    cReady.await();
                    collider = live;
                    break;
                }
            }
            // Also check directly by creating a reusable candidate Runnable thread without starting non-matching ones.
            CountDownLatch cReady = new CountDownLatch(1);
            Thread candidate = new Thread(() -> {
                try {
                    colTid[0] = Thread.currentThread().threadId();
                    colFirst[0] = workerMethod.invoke(model);
                    colSecond[0] = workerMethod.invoke(model);
                    cReady.countDown();
                    releaseBoth.await();
                } catch (Throwable ex) {
                    err.compareAndSet(null, ex);
                    cReady.countDown();
                }
            }, "cave-hall-cand-" + attempt);
            if ((int) (candidate.threadId() & 63L) == targetBucket && (candidate.threadId() >>> 6) != (holderTid[0] >>> 6)) {
                candidate.start();
                cReady.await();
                collider = candidate;
                break;
            }
        }
        releaseBoth.countDown();
        holder.join(5000);
        if (collider != null) collider.join(5000);
        if (err.get() != null) fail("Worker thread threw", err.get());

        assertNotNull(collider, "must obtain a second live thread colliding on (tid & 63)");
        assertEquals(holderTid[0] & 63L, colTid[0] & 63L, "threads must collide on low 6 bits");
        assertNotEquals(holderTid[0] >>> 6, colTid[0] >>> 6, "threads must differ in upper bits (tid >>> 6)");
        assertNotSame(holderFirst[0], colFirst[0], "colliding threads must never share a WorkerSlot");
        assertSame(holderFirst[0], holderSecond[0], "primary slot thread must reuse its WorkerSlot");
        assertSame(colFirst[0], colSecond[0], "colliding thread must reuse its cached secondary WorkerSlot (zero per-call alloc)");
    }
}
