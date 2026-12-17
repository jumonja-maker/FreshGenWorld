package dev.freshgenerator.hydrology;

import dev.freshgenerator.landform.FastSpline;
import dev.freshgenerator.landform.LandformDensity;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.CubicSpline;
import net.minecraft.util.Interval;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.VerticalAnchor;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.TilingMode;
import net.minecraft.world.level.levelgen.densityfunction.generator.ConstantFunction;
import net.minecraft.world.level.levelgen.densityfunction.generator.GradientFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.BinaryFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.SplineFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.upscale.Upscaler;
import net.minecraft.world.level.levelgen.synth.Noise;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Regression lock for BUG-C01 (IrGradXZ bytecode using MC 26.4 Math.clamp(JII)I) and BUG-M09 (NaN parity in FastSpline
 * and Flat2DSamplerCompiler splines against vanilla CubicSpline.Multipoint). */
class Flat2DSamplerCompilerIrCoverageTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static DensityFunction.CompileContext compileCtx() {
        return new DensityFunction.CompileContext() {
            @Override public Noise createNoiseSampler(Holder<NormalNoise> noise) { throw new UnsupportedOperationException(); }
            @Override public RandomSource createRandom(Identifier id) { return new LegacyRandomSource(id.hashCode() ^ 31L); }
            @Override public RandomSource createEndIslandRandom() { return new LegacyRandomSource(31L); }
            @Override public Upscaler.Cache upscalerCache() { throw new UnsupportedOperationException(); }
            @Override public VerticalAnchor.Context verticalAnchors() { return new VerticalAnchor.Context(-112, 432, 63); }
        };
    }

    private static DensityFunction wrapSampler(DensitySampler sampler) {
        return new DensityFunction() {
            @Override public DensitySampler compileSampler(CompileContext context) { return sampler; }
            @Override public DensityFunction rewriteChildren(net.minecraft.world.level.levelgen.densityfunction.DfRewriteRule rule) { return this; }
            @Override public Interval range() { return Interval.of(-1000f, 1000f); }
            @Override public int domainAxes() { return AXIS_X | AXIS_Z; }
            @Override public com.mojang.serialization.MapCodec<? extends DensityFunction> codec() { throw new UnsupportedOperationException(); }
        };
    }

    @Test void aridityParticipatesInLandformSharingInEitherCompileOrder() {
        var height = new ConstantFunction(100);
        var wet = new LandformDensity(height);
        var dry = new LandformDensity(height, java.util.Optional.of(new ConstantFunction(1)),
                LandformDensity.HEIGHT, java.util.Optional.empty(), java.util.Optional.empty());
        for (boolean wetFirst : new boolean[]{true, false}) {
            var context = compileCtx();
            (wetFirst ? wet : dry).compileSampler(context);
            var a = LandformDensity.worldOf(wet.compileSampler(context));
            var b = LandformDensity.worldOf(dry.compileSampler(context));
            assertNotSame(a, b);
            assertSame(a, LandformDensity.worldOf(wet.compileSampler(context)));
            assertSame(b, LandformDensity.worldOf(dry.compileSampler(context)));
            assertEquals(0, a.aridity(22906, -16640));
            assertEquals(1, b.aridity(22906, -16640));
        }
    }

    @Test
    void gradientFunctionOnXAndZCompilesAndMatchesVanillaBitForBit() {
        DensityFunction.CompileContext cc = compileCtx();
        GradientFunction gradX = new GradientFunction(
                Direction.Axis.X, TilingMode.CLAMP_TO_EDGE,
                new GradientFunction.Coordinate.Absolute(-120),
                new GradientFunction.Coordinate.Absolute(240),
                -3.5f, 7.25f);
        GradientFunction gradZ = new GradientFunction(
                Direction.Axis.Z, TilingMode.CLAMP_TO_EDGE,
                new GradientFunction.Coordinate.Absolute(50),
                new GradientFunction.Coordinate.Absolute(-90),
                12.0f, -4.0f);
        GradientFunction gradY = new GradientFunction(
                Direction.Axis.Y, TilingMode.CLAMP_TO_EDGE,
                new GradientFunction.Coordinate.Absolute(-64),
                new GradientFunction.Coordinate.Absolute(320),
                0.0f, 1.0f);

        DensitySampler sx = gradX.compileSampler(cc);
        DensitySampler sz = gradZ.compileSampler(cc);
        DensitySampler sy = gradY.compileSampler(cc);
        DensitySampler combined = new BinaryFunction.AddSampler(
                new BinaryFunction.AddSampler(sx, sz), sy);

        Flat2DSamplerCompiler.Float2D compiled = Flat2DSamplerCompiler.compileEmptyContext(combined);
        SamplerContext ctx = SamplerContext.builder().enableCaches().build();

        int[] coords = {-1_000_000, -1000, -121, -120, -119, -90, -89, 0, 49, 50, 51, 239, 240, 241, 1000, 1_000_000};
        for (int x : coords) {
            for (int z : coords) {
                float expected = combined.sampleValue(ctx, x, 0, z);
                float actual = compiled.sample(x, z);
                assertEquals(Float.floatToRawIntBits(expected), Float.floatToRawIntBits(actual),
                        () -> "IrGradXZ mismatch at (" + x + "," + z + "): expected=" + expected + " actual=" + actual);
            }
        }
    }

    @Test
    void nanCoordinateMatchesVanillaCubicSplineAcrossAllFastSplineAndCompiledTypes() {
        DensityFunction.CompileContext cc = compileCtx();
        DensitySampler nanAtZero = new DensitySampler() {
            @Override public float sampleValue(SamplerContext context, int x, int y, int z) {
                return (x == 0 && z == 0) ? Float.NaN : (x * 0.01f);
            }
            @Override public void sampleVolume(SamplerContext context, DensityBuffer output, DensityVolume volume) {
                DensitySampler.sampleVolumeNaive(context, output, volume, this);
            }
        };
        DensityFunction dfNan = wrapSampler(nanAtZero);
        DensityFunction dfConst = new ConstantFunction(0.25f);

        // 2-point Ramp1D
        CubicSpline<SplineFunction.Coordinate> ramp = CubicSpline.builder(new SplineFunction.Coordinate(dfNan))
                .addPoint(-1.0f, 0.0f, 0.0f)
                .addPoint(1.0f, 10.0f, 1.0f)
                .build();
        // N-point Curve1D
        CubicSpline<SplineFunction.Coordinate> curve = CubicSpline.builder(new SplineFunction.Coordinate(dfNan))
                .addPoint(-1.0f, -2.0f, 0.0f)
                .addPoint(0.0f, 1.0f, 0.5f)
                .addPoint(0.5f, 3.0f, -0.5f)
                .addPoint(1.0f, 0.0f, 0.0f)
                .build();
        // Multi-level nested MultiSampler (NaN at outer and inner coordinate)
        CubicSpline<SplineFunction.Coordinate> innerValid = CubicSpline.builder(new SplineFunction.Coordinate(dfConst))
                .addPoint(0.0f, 2.0f, 0.0f)
                .addPoint(1.0f, 5.0f, 0.0f)
                .build();
        CubicSpline<SplineFunction.Coordinate> multiOuterNan = new CubicSpline.Multipoint<>(
                new SplineFunction.Coordinate(dfNan),
                new float[]{-1.0f, 0.0f, 1.0f},
                java.util.List.of(innerValid, curve, ramp),
                new float[]{0.0f, 0.0f, 0.0f});
        CubicSpline<SplineFunction.Coordinate> multiInnerNan = new CubicSpline.Multipoint<>(
                new SplineFunction.Coordinate(dfConst),
                new float[]{0.0f, 1.0f},
                java.util.List.of(curve, ramp),
                new float[]{0.0f, 0.0f});

        SamplerContext ctx = SamplerContext.builder().enableCaches().build();
        for (CubicSpline<SplineFunction.Coordinate> sp : new CubicSpline[]{ramp, curve, multiOuterNan, multiInnerNan}) {
            DensitySampler fast = FastSpline.compile(cc, sp);
            assertNotNull(fast, "FastSpline must compile synthetic spline");
            // Verify NaN at (0, 0, 0) in FastSpline point sample, volume sample, AND Flat2DSamplerCompiler
            assertTrue(Float.isNaN(fast.sampleValue(ctx, 0, 0, 0)), "FastSpline point sample must return NaN");

            DensityVolume vol = new DensityVolume(2, 1, 2, 0, 0, 0);
            DensityBuffer buf = DensityBuffer.createUnpooled(vol.size());
            fast.sampleVolume(ctx, buf, vol);
            assertTrue(Float.isNaN(buf.get(vol.indexUnchecked(0, 0, 0))), "FastSpline volume sample must return NaN");
            assertFalse(Float.isNaN(buf.get(vol.indexUnchecked(1, 0, 0))), "Finite coordinate must stay finite");

            Flat2DSamplerCompiler.Float2D compiled = Flat2DSamplerCompiler.compileEmptyContext(fast);
            assertTrue(Float.isNaN(compiled.sample(0, 0)), "Compiled Float2D spline must return NaN");
            assertEquals(Float.floatToRawIntBits(fast.sampleValue(ctx, 50, 0, 10)),
                    Float.floatToRawIntBits(compiled.sample(50, 10)),
                    "Finite coordinate in compiled spline must match FastSpline bit-for-bit");
        }
    }
}
