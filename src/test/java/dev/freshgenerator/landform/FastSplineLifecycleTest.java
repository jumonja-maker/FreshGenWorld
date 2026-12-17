package dev.freshgenerator.landform;

import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer;
import org.junit.jupiter.api.Test;

import java.lang.ref.WeakReference;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class FastSplineLifecycleTest {
    @Test void checkRetainsOneSnapshotOfTheOwner() {
        var ref = new WeakReference<>(Thread.currentThread()) {
            @Override public Thread get() {
                Thread t = super.get();
                clear();
                return t;
            }
        };
        assertTrue(FastSpline.MultiSampler.ownerAlive(ref));
        assertFalse(FastSpline.MultiSampler.ownerAlive(ref));
        assertFalse(FastSpline.MultiSampler.ownerAlive(new WeakReference<>(new Thread())));
    }

    @Test void branchAndLeafReleaseAllAcquiredScopesEvenWhenSamplingThrows() throws Exception {
        var closed = ScopedDensityBuffer.class.getDeclaredField("closed");
        closed.setAccessible(true);
        var volume = new DensityVolume(2, 1, 2, 0, 0, 0);
        var context = SamplerContext.builder().enableCaches().build();
        var output = DensityBuffer.createUnpooled(volume.size());
        var leaf = new FastSpline.LeafBranchNode(1, new float[]{0, 1}, new float[]{2, 4}, new float[2]);
        var root = new FastSpline.BranchNode(0, new float[]{0, 1}, new float[2], new FastSpline.Node[]{leaf, leaf});
        class Probe implements DensitySampler {
            final ArrayList<DensityBuffer> acquired = new ArrayList<>();
            int failAt;
            public float sampleValue(SamplerContext c, int x, int y, int z) { return 0.5f; }
            public void sampleVolume(SamplerContext c, DensityBuffer out, DensityVolume v) {
                acquired.add(out);
                if (acquired.size() == failAt) throw new IllegalStateException("injected failure");
                out.fill(0.5f);
            }
        }
        Probe probe = new Probe();
        var sampler = new FastSpline.MultiSampler(new DensitySampler[]{probe, probe}, root);
        for (int fail : new int[]{1, 2, 0}) {
            probe.failAt = fail;
            probe.acquired.clear();
            if (fail > 0) {
                assertThrows(IllegalStateException.class, () -> sampler.sampleVolume(context, output, volume));
            } else {
                sampler.sampleVolume(context, output, volume);
                for (int i = 0; i < output.size(); i++) assertEquals(3.0f, output.get(i));
            }
            assertEquals(fail == 1 ? 1 : 2, probe.acquired.size());
            for (DensityBuffer b : probe.acquired) assertTrue(closed.getBoolean(b));
        }
    }
}
