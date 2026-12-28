package dev.freshgenerator.hydrology;

import dev.freshgenerator.climate.IslandClimateDensity;
import dev.freshgenerator.climate.LatticeDensity;
import dev.freshgenerator.landform.DuneDensity;
import dev.freshgenerator.landform.FastSpline;
import net.minecraft.SharedConstants;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.CubicSpline;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.densityfunction.CachingDensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.ContextBoundSampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.generator.ConstantFunction;
import net.minecraft.world.level.levelgen.densityfunction.generator.NoiseFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.BinaryFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.ClampFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.LerpFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.SliceFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.SplineFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.UnaryFunction;
import net.minecraft.world.level.levelgen.synth.Noise;
import net.minecraft.world.level.levelgen.synth.NoiseStack;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import net.minecraft.world.level.levelgen.synth.PerlinNoise;
import net.minecraft.core.Holder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Bit-exact verification of {@link Flat2DSamplerCompiler} across all arithmetic, short-circuit, spline,
 * cache, slice, noise, lattice, dune, island-climate, and multi-stage split DAG shapes. */
class Flat2DCompilerTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static Noise perlinStack(long seed, int octaves) {
        RandomSource rng = new LegacyRandomSource(seed);
        NoiseStack.Builder b = NoiseStack.builder();
        double freq = 0.01;
        float amp = 1.0f;
        for (int i = 0; i < octaves; i++) {
            b.add(new PerlinNoise(rng), freq, amp);
            freq *= 2.0;
            amp *= 0.5f;
        }
        return b.build();
    }

    private static void assertBitExact(DensitySampler raw, int samples, long seed) {
        Flat2DSamplerCompiler.Float2D compiled = Flat2DSamplerCompiler.compileEmptyContext(raw);
        SamplerContext ctx = SamplerContext.builder().enableCaches().build();
        Random rng = new Random(seed);
        int[] edgeCoords = {0, 1, -1, 16, -16, 255, -256, 1024, -1024, 16000, -16000, 123456, -654321};
        for (int x : edgeCoords) {
            for (int z : edgeCoords) {
                float expected = raw.sampleValue(ctx, x, 0, z);
                float actual = compiled.sample(x, z);
                assertEquals(Float.floatToRawIntBits(expected), Float.floatToRawIntBits(actual),
                        () -> "Mismatch at (" + x + "," + z + "): expected=" + expected + " actual=" + actual);
            }
        }
        for (int i = 0; i < samples; i++) {
            int x = rng.nextInt(200_000) - 100_000;
            int z = rng.nextInt(200_000) - 100_000;
            float expected = raw.sampleValue(ctx, x, 0, z);
            float actual = compiled.sample(x, z);
            assertEquals(Float.floatToRawIntBits(expected), Float.floatToRawIntBits(actual),
                    () -> "Mismatch at (" + x + "," + z + "): expected=" + expected + " actual=" + actual);
        }
    }

    @Test
    void arithmeticShortCircuitsAndUnaryOpsAreBitExact() {
        Noise n1 = perlinStack(101L, 3);
        Noise n2 = perlinStack(202L, 2);
        Noise n3 = perlinStack(303L, 1);

        DensitySampler a = new CachingDensitySampler(1, new SliceFunction.YSampler(new NoiseFunction.Sampler(n1, 1.0, 0.0), 0));
        DensitySampler b = new CachingDensitySampler(2, new NoiseFunction.Sampler(n2, 0.5, 0.0));
        DensitySampler sh = new NoiseFunction.ShiftedXzSampler(
                new BinaryFunction.ConstMulSampler(a, 12.0f),
                new BinaryFunction.ConstMulSampler(b, 12.0f),
                n3, 0.25, 0.0);

        // Exercise zero-short-circuit Mul/Div, Min/Max short-circuits, all 6 Const binary ops (including ConstSub/ConstDiv),
        // all unary ops, Clamp, Lerp (0, 1, mid), ContextBoundSampler fallback.
        DensitySampler gate = new ClampFunction.Sampler(new BinaryFunction.ConstAddSampler(a, 0.2f), 0.0f, 1.0f);
        DensitySampler mulZero = new BinaryFunction.MulSampler(gate, new BinaryFunction.ConstSubSampler(3.5f, b));
        DensitySampler divZero = new BinaryFunction.DivSampler(gate, new BinaryFunction.ConstAddSampler(new UnaryFunction.AbsSampler(sh), 1.0f));
        DensitySampler minSc = new BinaryFunction.MinSampler(a, new BinaryFunction.ConstAddSampler(sh, 10.0f), -0.5f);
        DensitySampler maxSc = new BinaryFunction.MaxSampler(b, new BinaryFunction.ConstAddSampler(sh, -10.0f), 0.5f);
        DensitySampler cdiv = new BinaryFunction.ConstDivSampler(2.0f, new BinaryFunction.ConstAddSampler(new UnaryFunction.SquareSampler(a), 0.5f));
        DensitySampler uChain = new UnaryFunction.SqueezeSampler(
                new UnaryFunction.LeakyReLUSampler(
                        new UnaryFunction.NegateSampler(
                                new UnaryFunction.CubeSampler(
                                        new BinaryFunction.ConstMinSampler(
                                                new BinaryFunction.ConstMaxSampler(sh, -1.5f), 1.5f))),
                        0.25f));
        DensitySampler sqrtSign = new BinaryFunction.AddSampler(
                new UnaryFunction.SqrtSampler(new BinaryFunction.ConstMaxSampler(a, 0.0f)),
                new UnaryFunction.SignSampler(b));
        DensitySampler logTerm = new UnaryFunction.LogSampler(new BinaryFunction.ConstAddSampler(new UnaryFunction.AbsSampler(a), 1.0f));
        DensitySampler alpha = new ClampFunction.Sampler(new BinaryFunction.ConstAddSampler(new BinaryFunction.ConstMulSampler(b, 2.0f), 0.5f), 0.0f, 1.0f);
        DensitySampler l1 = new LerpFunction.Sampler(alpha, mulZero, divZero);
        DensitySampler l2 = new LerpFunction.ConstFirstSampler(alpha, -2.5f, minSc);
        DensitySampler l3 = new LerpFunction.ConstSecondSampler(alpha, maxSc, 4.25f);
        DensitySampler blendAlpha = new ContextBoundSampler(net.minecraft.world.level.levelgen.blending.Blender.ALPHA_KEY, new ConstantFunction.Sampler(1.0f));

        DensitySampler root = new BinaryFunction.MulSampler(blendAlpha,
                new BinaryFunction.AddSampler(
                        new BinaryFunction.SubSampler(new BinaryFunction.AddSampler(l1, l2), l3),
                        new BinaryFunction.AddSampler(new BinaryFunction.AddSampler(cdiv, uChain),
                                new BinaryFunction.AddSampler(sqrtSign, logTerm))));

        assertBitExact(root, 4000, 777L);
    }

    @Test
    void fastSplinesAndDeepStageSplittingAreBitExact() {
        Noise n1 = perlinStack(404L, 2);
        Noise n2 = perlinStack(505L, 2);
        Noise n3 = perlinStack(606L, 2);
        DensityFunction.CompileContext cc = new DensityFunction.CompileContext() {
            @Override public Noise createNoiseSampler(Holder<NormalNoise> noise) { throw new UnsupportedOperationException(); }
            @Override public RandomSource createRandom(Identifier id) { return new LegacyRandomSource(id.hashCode() ^ 99L); }
            @Override public RandomSource createEndIslandRandom() { return new LegacyRandomSource(99L); }
            @Override public net.minecraft.world.level.levelgen.densityfunction.op.upscale.Upscaler.Cache upscalerCache() {
                throw new UnsupportedOperationException();
            }
            @Override public net.minecraft.world.level.levelgen.VerticalAnchor.Context verticalAnchors() {
                return new net.minecraft.world.level.levelgen.VerticalAnchor.Context(-64, 384, 63);
            }
        };
        DensityFunction df1 = constWrap(new NoiseFunction.Sampler(n1, 1.0, 0.0));
        DensityFunction df2 = constWrap(new NoiseFunction.Sampler(n2, 0.5, 0.0));
        DensityFunction df3 = constWrap(new NoiseFunction.Sampler(n3, 0.25, 0.0));

        // 2-point Ramp1D (inlined), N-point Curve1D, and 3D nested MultiSampler (tableswitch)
        CubicSpline<SplineFunction.Coordinate> ramp = CubicSpline.builder(new SplineFunction.Coordinate(df1))
                .addPoint(-0.5f, 0.0f, 0.0f)
                .addPoint(0.5f, 1.0f, 0.2f)
                .build();
        CubicSpline<SplineFunction.Coordinate> curve = CubicSpline.builder(new SplineFunction.Coordinate(df2))
                .addPoint(-1.0f, -2.0f, 0.5f)
                .addPoint(-0.2f, 0.3f, 0.0f)
                .addPoint(0.4f, 1.7f, -0.3f)
                .addPoint(1.0f, 0.5f, 0.0f)
                .build();
        CubicSpline<SplineFunction.Coordinate> innerA = CubicSpline.builder(new SplineFunction.Coordinate(df3))
                .addPoint(-0.6f, 10.0f, 0.0f)
                .addPoint(0.0f, 20.0f, 1.0f)
                .addPoint(0.6f, 35.0f, 0.0f)
                .build();
        CubicSpline<SplineFunction.Coordinate> innerB = new CubicSpline.Multipoint<>(
                new SplineFunction.Coordinate(df2),
                new float[]{-0.4f, 0.4f},
                java.util.List.of(innerA, CubicSpline.<SplineFunction.Coordinate>constant(-5.0f)),
                new float[]{0.0f, 0.5f});
        CubicSpline<SplineFunction.Coordinate> multi = new CubicSpline.Multipoint<>(
                new SplineFunction.Coordinate(df1),
                new float[]{-0.7f, 0.0f, 0.7f},
                java.util.List.of(innerB, innerA, CubicSpline.<SplineFunction.Coordinate>constant(42.0f)),
                new float[]{-0.2f, 0.0f, 0.3f});

        DensitySampler sRamp = FastSpline.compile(cc, ramp);
        DensitySampler sCurve = FastSpline.compile(cc, curve);
        DensitySampler sMulti = FastSpline.compile(cc, multi);
        DensitySampler lat = new LatticeDensity(df1, 32).compileSampler(cc);
        DensitySampler dune = new DuneDensity(constWrap(sRamp), 64.0).compileSampler(cc);
        DensitySampler ic = new IslandClimateDensity(
                constWrap(new BinaryFunction.ConstAddSampler(new BinaryFunction.ConstMulSampler(sMulti, 3.0f), 60.0f)),
                df1, df2, IslandClimateDensity.TEMPERATURE).compileSampler(cc);

        // Build a deep chain (>200 ops & shared slots) to exercise eager stage chunking and splitSub helpers
        // without causing exponential 2^N recursion in uncached raw.sampleValue()
        DensitySampler base = new BinaryFunction.AddSampler(new BinaryFunction.AddSampler(sRamp, sCurve),
                new BinaryFunction.AddSampler(sMulti, new BinaryFunction.AddSampler(lat, new BinaryFunction.AddSampler(dune, ic))));
        DensitySampler acc = base;
        for (int i = 0; i < 120; i++) {
            acc = new BinaryFunction.ConstAddSampler(new BinaryFunction.ConstMulSampler(acc, 0.99f), (i & 3) * 0.1f);
            if ((i % 20) == 19) {
                // Share the same leaf subgraph multiple times (exercises CSE & unconditional slots cleanly)
                acc = new BinaryFunction.AddSampler(acc, new BinaryFunction.ConstMulSampler(sRamp, 0.05f));
            }
        }

        assertBitExact(acc, 2000, 999L);
    }

    private static final class ExposedPerlin extends PerlinNoise {
        ExposedPerlin(RandomSource rng) { super(rng); }
        byte[] perms() { return this.perms; }
        double ox() { return this.offsetX; }
        double oy() { return this.offsetY; }
        double oz() { return this.offsetZ; }
    }

    @Test
    void packedGradientPairsCoverTheEntirePermutationAndItsWrap() {
        var p = new ExposedPerlin(new LegacyRandomSource(3260225258892902264L));
        Noise vanilla = NoiseStack.builder().add(p, 1.0, 1.0f).build();
        byte[][] perms = {p.perms()};
        double[] ox = {p.ox()}, oy = {p.oy()}, oz = {p.oz()}, freq = {1.0};
        float[] amp = {1.0f};
        var fixedY = FastPerlinSlice.buildDirectY(perms, ox, oy, oz, freq, amp, -17.25);
        var fixedZ = FastPerlinSlice.Z0.buildDirect(perms, ox, oy, oz, freq, amp);
        // Fractional offsets engage both halves of each pair, including the pair at 255 → 0.
        for (int i = -128; i < 128; i++) {
            double x = i + 0.375 - p.ox();
            for (int j = -128; j < 128; j++) {
                double z = j + 0.625 - p.oz();
                double y = j + 0.625 - p.oy();
                assertEquals(Float.floatToRawIntBits(vanilla.get(x, -17.25, z)), Float.floatToRawIntBits(fixedY.get(x, z)));
                assertEquals(Float.floatToRawIntBits(vanilla.get(x, y, 0)), Float.floatToRawIntBits(fixedZ.get(x, y)));
            }
        }
    }

    @Test
    void fastPerlinSliceY0ConstYAndZ0AreBitExact() {
        for (int octaves : new int[]{1, 2, 5, 9}) {
            RandomSource rng = new LegacyRandomSource(12345L + octaves * 97L);
            ExposedPerlin[] ps = new ExposedPerlin[octaves];
            byte[][] perms = new byte[octaves][];
            double[] ox = new double[octaves], oy = new double[octaves], oz = new double[octaves], freq = new double[octaves];
            float[] amp = new float[octaves];
            NoiseStack.Builder b = NoiseStack.builder();
            double f = 0.0078125;
            float a = 0.65f;
            for (int i = 0; i < octaves; i++) {
                ps[i] = new ExposedPerlin(rng);
                perms[i] = ps[i].perms();
                ox[i] = ps[i].ox(); oy[i] = ps[i].oy(); oz[i] = ps[i].oz();
                freq[i] = f; amp[i] = a;
                b.add(ps[i], f, a);
                f *= 2.0; a *= 0.5f;
            }
            Noise vanilla = b.build();
            FastPerlinSlice sliceY0 = FastPerlinSlice.buildDirectY(perms, ox, oy, oz, freq, amp, 0.0);
            FastPerlinSlice sliceY17 = FastPerlinSlice.buildDirectY(perms, ox, oy, oz, freq, amp, 17.25);
            FastPerlinSlice.Z0 sliceZ0 = FastPerlinSlice.Z0.buildDirect(perms, ox, oy, oz, freq, amp);

            Random coords = new Random(555L + octaves);
            double[] edge = {0.0, -0.0, 1.0, -1.0, 0.5, -0.5, 255.999, -256.001, 1.6777215E7, -1.6777216E7, 3.3554433E7, -5.0E7};
            for (double u : edge) {
                for (double v : edge) {
                    assertEquals(Float.floatToRawIntBits(vanilla.get(u, 0.0, v)), Float.floatToRawIntBits(sliceY0.get(u, v)),
                            "Y0 edge mismatch oct=" + octaves + " u=" + u + " v=" + v);
                    assertEquals(Float.floatToRawIntBits(vanilla.get(u, 17.25, v)), Float.floatToRawIntBits(sliceY17.get(u, v)),
                            "Y17 edge mismatch oct=" + octaves + " u=" + u + " v=" + v);
                    assertEquals(Float.floatToRawIntBits(vanilla.get(u, v, 0.0)), Float.floatToRawIntBits(sliceZ0.get(u, v)),
                            "Z0 edge mismatch oct=" + octaves + " u=" + u + " v=" + v);
                }
            }
            for (int i = 0; i < 10_000; i++) {
                double u = (coords.nextDouble() - 0.5) * 400_000.0;
                double v = (coords.nextDouble() - 0.5) * 400_000.0;
                assertEquals(Float.floatToRawIntBits(vanilla.get(u, 0.0, v)), Float.floatToRawIntBits(sliceY0.get(u, v)));
                assertEquals(Float.floatToRawIntBits(vanilla.get(u, 17.25, v)), Float.floatToRawIntBits(sliceY17.get(u, v)));
                assertEquals(Float.floatToRawIntBits(vanilla.get(u, v, 0.0)), Float.floatToRawIntBits(sliceZ0.get(u, v)));
            }
        }
    }

    private static DensityFunction constWrap(DensitySampler sampler) {
        return new DensityFunction() {
            @Override public DensitySampler compileSampler(CompileContext context) { return sampler; }
            @Override public DensityFunction rewriteChildren(net.minecraft.world.level.levelgen.densityfunction.DfRewriteRule rule) { return this; }
            @Override public net.minecraft.util.Interval range() { return net.minecraft.util.Interval.of(-1000f, 1000f); }
            @Override public int domainAxes() { return AXIS_X | AXIS_Z; }
            @Override public com.mojang.serialization.MapCodec<? extends DensityFunction> codec() { throw new UnsupportedOperationException(); }
        };
    }
}
