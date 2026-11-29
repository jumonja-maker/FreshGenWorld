package dev.freshgenerator.landform;

import dev.freshgenerator.core.Landforms;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The memo of landform heights at grid nodes (speed audit 29.11): only inside a surface pass, only for the sampling
 * context of that pass, only for grid nodes at Y 0 - and the value it returns is the value a new evaluation returns. */
class LandformSurfaceScopeTest {
    /** A pure ground that counts its evaluations. */
    private static final class Ground implements DensitySampler {
        int calls;
        @Override public float sampleValue(SamplerContext context, int x, int y, int z) {
            calls++;
            return 70 + Math.floorMod(x * 31 + z * 17, 7) + y * 0.5f;
        }
        @Override public void sampleVolume(SamplerContext context, DensityBuffer output, DensityVolume volume) {
            DensitySampler.sampleVolumeNaive(context, output, volume, this);
        }
    }

    private static SamplerContext context() { return SamplerContext.builder().enableCaches().build(); }

    @Test void aNodeIsEvaluatedOnceInAPassOfItsContextAndEverywhereElseAsBefore() {
        Ground sites = new Ground(), height = new Ground();
        LandformDensity.World world = new LandformDensity.World(new Landforms(42L), sites);
        LandformDensity.Sampler sampler = new LandformDensity.Sampler(world, height);
        SamplerContext a = context(), b = context();

        float outside = sampler.sampleValue(a, 16, 0, 32);
        assertEquals(1, height.calls);
        assertEquals(Float.floatToRawIntBits(outside), Float.floatToRawIntBits(sampler.sampleValue(a, 16, 0, 32)));
        assertEquals(2, height.calls, "no memo outside a surface pass");

        LandformSurfaceScope.Corners previous = LandformSurfaceScope.remember(world, a);
        try {
            float first = sampler.sampleValue(a, 16, 0, 32);
            assertEquals(3, height.calls);
            float again = sampler.sampleValue(a, 16, 0, 32);
            assertEquals(3, height.calls, "a node of the pass is evaluated once");
            assertEquals(Float.floatToRawIntBits(outside), Float.floatToRawIntBits(first));
            assertEquals(Float.floatToRawIntBits(first), Float.floatToRawIntBits(again));

            sampler.sampleValue(b, 16, 0, 32);
            assertEquals(4, height.calls, "another sampling context never reads the memo");
            sampler.sampleValue(a, 17, 0, 32);
            sampler.sampleValue(a, 17, 0, 32);
            assertEquals(6, height.calls, "only grid nodes are remembered");
            sampler.sampleValue(a, 16, 5, 32);
            sampler.sampleValue(a, 16, 5, 32);
            assertEquals(8, height.calls, "only Y 0, where the compiler slices the horizontal field");

            // The four nodes of a cell, as an interpolated field asks for them, twice: evaluated once each
            // (16, 32 is known already).
            DensityVolume cell = new DensityVolume(2, 1, 2, 16, 0, 32, 4, 1, 4);
            DensityBuffer one = DensityBuffer.createUnpooled(cell.size()), two = DensityBuffer.createUnpooled(cell.size());
            sampler.sampleVolume(a, one, cell);
            assertEquals(11, height.calls);
            sampler.sampleVolume(a, two, cell);
            assertEquals(11, height.calls);
            for (int i = 0; i < cell.size(); i++) assertEquals(Float.floatToRawIntBits(one.get(i)), Float.floatToRawIntBits(two.get(i)));

            // A nested pass (another chunk built on this thread while the first waits) has its own memo; the outer
            // one comes back untouched.
            LandformSurfaceScope.Corners outer = LandformSurfaceScope.remember(world, b);
            try {
                sampler.sampleValue(a, 16, 0, 32);
                assertEquals(12, height.calls, "the outer pass is hidden while the nested one runs");
                sampler.sampleValue(b, 16, 0, 32);
                sampler.sampleValue(b, 16, 0, 32);
                assertEquals(13, height.calls);
            } finally {
                LandformSurfaceScope.forget(outer);
            }
            sampler.sampleValue(a, 16, 0, 32);
            assertEquals(13, height.calls, "the outer memo is back");
        } finally {
            LandformSurfaceScope.forget(previous);
        }
        sampler.sampleValue(a, 16, 0, 32);
        assertEquals(14, height.calls, "no memo after the pass");
    }

    @Test void twoNodesInOneSlotNeverAnswerForEachOther() {
        Ground sites = new Ground(), height = new Ground();
        LandformDensity.World world = new LandformDensity.World(new Landforms(7L), sites);
        LandformDensity.Sampler sampler = new LandformDensity.Sampler(world, height);
        SamplerContext a = context();
        LandformSurfaceScope.Corners previous = LandformSurfaceScope.remember(world, a);
        try {
            // 32 blocks apart: the same slot of the 8 x 8 table.
            float near = sampler.sampleValue(a, 0, 0, 0), far = sampler.sampleValue(a, 32, 0, 0);
            LandformDensity.Sampler plain = new LandformDensity.Sampler(world, new Ground());
            SamplerContext other = context();
            assertEquals(Float.floatToRawIntBits(plain.sampleValue(other, 0, 0, 0)), Float.floatToRawIntBits(near));
            assertEquals(Float.floatToRawIntBits(plain.sampleValue(other, 32, 0, 0)), Float.floatToRawIntBits(far));
            assertEquals(Float.floatToRawIntBits(near), Float.floatToRawIntBits(sampler.sampleValue(a, 0, 0, 0)));
            assertEquals(Float.floatToRawIntBits(far), Float.floatToRawIntBits(sampler.sampleValue(a, 32, 0, 0)));
        } finally {
            LandformSurfaceScope.forget(previous);
        }
    }
}
