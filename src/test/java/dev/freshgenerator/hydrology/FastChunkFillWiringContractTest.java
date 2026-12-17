package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroInputs;
import dev.freshgenerator.core.hydro.HydroModel;
import dev.freshgenerator.landform.LandformDensity;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.Interval;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.DfRewriteRule;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.TilingMode;
import net.minecraft.world.level.levelgen.densityfunction.generator.ConstantFunction;
import net.minecraft.world.level.levelgen.densityfunction.generator.GradientFunction;
import net.minecraft.world.level.levelgen.densityfunction.generator.SimpleDensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.BinaryFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.UnaryFunction;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

/** Regression lock for BUG-C04: FastChunkFill.tryLazyBandedHeight returns bit-exact heights matching a full 432-block
 * column scan while sampling < 40 blocks, and FastChunkFill.canSkyClip + maxNonAirY strictly bound sky air. */
class FastChunkFillWiringContractTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static DensityFunction countingColumnDf(double surfaceY, AtomicInteger samples) {
        return new DensityFunction() {
            @Override public DensitySampler compileSampler(CompileContext context) {
                return new DensitySampler() {
                    @Override public float sampleValue(SamplerContext ctx, int x, int y, int z) {
                        samples.incrementAndGet();
                        return (float) (surfaceY - y);
                    }
                    @Override public void sampleVolume(SamplerContext ctx, DensityBuffer out, DensityVolume vol) {
                        for (int iz = 0; iz < vol.sizeZ(); iz++) {
                            int bz = vol.blockZ(iz);
                            for (int ix = 0; ix < vol.sizeX(); ix++) {
                                int bx = vol.blockX(ix);
                                for (int iy = 0; iy < vol.sizeY(); iy++) {
                                    int by = vol.blockY(iy);
                                    samples.incrementAndGet();
                                    out.set(vol.indexUnchecked(ix, iy, iz), (float) (surfaceY - by));
                                }
                            }
                        }
                    }
                };
            }
            @Override public DensityFunction rewriteChildren(DfRewriteRule rule) { return this; }
            @Override public Interval range() { return Interval.of(-500f, 500f); }
            @Override public int domainAxes() { return ALL_AXES; }
            @Override public com.mojang.serialization.MapCodec<? extends DensityFunction> codec() {
                throw new UnsupportedOperationException();
            }
        };
    }

    private static HolderGetter<NormalNoise> vanillaNoises() {
        return net.minecraft.data.registries.VanillaRegistries.createWorldLookup()
                .lookupOrThrow(net.minecraft.core.registries.Registries.NOISE);
    }

    @Test
    void tryLazyBandedHeightMatchesFullColumnScanWithUnderFortyDensitySamples() {
        double surfaceY = 104.3;
        HydroInputs boundedIsland = new HydroInputs() {
            @Override public double height(int x, int z) {
                double r = Math.hypot(x - 32.0, z - 48.0);
                // Smooth convex dome peaking at surfaceY at (32,48) and sloping cleanly to ocean beyond r > 420.
                return surfaceY - 0.00025 * r * r;
            }
            @Override public double continents(int x, int z) { return Math.hypot(x - 32.0, z - 48.0) < 420.0 ? 0.35 : -0.45; }
            @Override public double temperature(int x, int z) { return 0.2; }
            @Override public double moisture(int x, int z) { return 0.2; }
            @Override public double erosion(int x, int z) { return 0.0; }
        };
        HydroField field = new HydroField(new HydroModel(boundedIsland, 12345L));
        AtomicInteger samples = new AtomicInteger();
        DensityFunction zero = new ConstantFunction(0.0f);
        DensityFunction finalDf = countingColumnDf(surfaceY, samples);
        DensityFunction hydroTerrain = new HydrologyDensity(zero, zero, zero, zero, zero, 63, HydrologyDensity.TERRAIN);
        DensityFunction prelim = new BinaryFunction(BinaryFunction.Type.SUB, hydroTerrain, new ConstantFunction(8.0f));

        NoiseRouter router = new NoiseRouter(zero, zero, zero, zero, zero, zero, prelim, finalDf);
        Aquifer.Config aqCfg = new Aquifer.Config(zero, zero, zero, zero, zero, prelim);
        NoiseGeneratorSettings settings = new NoiseGeneratorSettings(
                NoiseSettings.create(-112, 432),
                Blocks.WATER.defaultBlockState(),
                router,
                Holder.direct(null),
                List.of(),
                63,
                false,
                Optional.of(aqCfg),
                false,
                NoiseGeneratorSettings.DebugFunctions.EMPTY);

        assertTrue(FastChunkFill.preliminaryMatches(settings), "preliminaryMatches must detect hydrology(terrain) - 8");

        assertTrue(dev.freshgenerator.underground.FreshWorld.matches(Holder.direct(settings)));
        // Aquifer.surfaceLevel samples the quart corner, including in negative coordinates (FG-02).
        for (int x = -8; x <= 8; x++) for (int z = -8; z <= 8; z++) {
            double max = field.maxTerrainBound8(x, z);
            for (int dx = -8; dx <= 8; dx += 4) for (int dz = -8; dz <= 8; dz += 4) {
                int qx = (x + dx) & ~3, qz = (z + dz) & ~3;
                assertTrue(field.terrainAt(qx, qz) <= max);
            }
        }
        RandomState state = RandomState.createForTesting(vanillaNoises(), 12345L, settings);
        Aquifer.FluidStatus sea = new Aquifer.FluidStatus(63, Blocks.WATER.defaultBlockState());
        Aquifer.FluidPicker picker = (x, y, z) -> sea;
        Predicate<BlockState> surfacePred = bs -> !bs.isAir();
        Predicate<BlockState> solidPred = bs -> bs.is(Blocks.STONE);

        // Full reference scan over [-112, 320): highest y where surfaceY - y > 0 is floor(104.3) = 104 -> first free = 105.
        int expectedHeight = 105;

        samples.set(0);
        OptionalInt fastSurface = FastChunkFill.tryLazyBandedHeight(state, settings, field, picker, 32, 48, -112, 320, surfacePred);
        int surfaceSamples = samples.get();
        assertNotNull(fastSurface, "tryLazyBandedHeight must handle clean land columns without falling back");
        assertEquals(expectedHeight, fastSurface.orElseThrow(), "surface height must match reference");
        assertTrue(surfaceSamples > 0 && surfaceSamples < 40,
                "tryLazyBandedHeight must evaluate < 40 samples instead of 432, got " + surfaceSamples);

        samples.set(0);
        OptionalInt fastSolid = FastChunkFill.tryLazyBandedHeight(state, settings, field, picker, 32, 48, -112, 320, solidPred);
        int solidSamples = samples.get();
        assertNotNull(fastSolid);
        assertEquals(expectedHeight, fastSolid.orElseThrow(), "solid height must match reference");
        assertTrue(solidSamples > 0 && solidSamples < 40,
                "solid banded scan must evaluate < 40 samples instead of 432, got " + solidSamples);

        // Non-canonical finalDensity safely declines sky-clipping (returns fullTop = 320).
        DensityVolume fullChunk = new DensityVolume(16, 432, 16, 16, -112, 32);
        assertEquals(320, FastChunkFill.maxNonAirY(state, settings, field, picker, fullChunk));
    }

    @Test
    void canSkyClipDetectsCanonicalFinalDensityShape() {
        DensityFunction zero = new ConstantFunction(0.0f);
        DensityFunction fissure = new LandformDensity(zero, Optional.empty(), LandformDensity.FISSURE, Optional.empty(), Optional.empty());
        DensityFunction gradY = new GradientFunction(
                Direction.Axis.Y, TilingMode.CLAMP_TO_EDGE,
                new GradientFunction.Coordinate.Absolute(-1024),
                new GradientFunction.Coordinate.Absolute(1024),
                -1024f, 1024f);
        DensityFunction surface = new UnaryFunction(UnaryFunction.Type.SQUEEZE,
                new BinaryFunction(BinaryFunction.Type.MUL,
                        new ConstantFunction(0.125f),
                        new BinaryFunction(BinaryFunction.Type.SUB, fissure, gradY)));
        DensityFunction finalDf = new BinaryFunction(BinaryFunction.Type.ADD,
                SimpleDensityFunction.BEARDIFIER,
                new BinaryFunction(BinaryFunction.Type.MIN, surface, zero));

        DensityFunction hydroTerrain = new HydrologyDensity(zero, zero, zero, zero, zero, 63, HydrologyDensity.TERRAIN);
        DensityFunction prelim = new BinaryFunction(BinaryFunction.Type.SUB, hydroTerrain, new ConstantFunction(8.0f));
        Aquifer.Config aqCfg = new Aquifer.Config(zero, zero, zero, zero, zero, prelim);
        NoiseRouter router = new NoiseRouter(zero, zero, zero, zero, zero, zero, prelim, finalDf);
        NoiseGeneratorSettings settings = new NoiseGeneratorSettings(
                NoiseSettings.create(-112, 432),
                Blocks.WATER.defaultBlockState(),
                router,
                Holder.direct(null),
                List.of(),
                63,
                false,
                Optional.of(aqCfg),
                false,
                NoiseGeneratorSettings.DebugFunctions.EMPTY);

        assertTrue(FastChunkFill.canSkyClip(settings), "canSkyClip must recognize canonical FreshGenerator final_density");
        // Verify maxNonAirY sky-clipping bounds a 16x432x16 chunk volume over ~Y104 terrain cleanly to ~112..120.
        HydroInputs dome = new HydroInputs() {
            @Override public double height(int x, int z) {
                double r = Math.hypot(x - 24.0, z - 40.0);
                return 104.3 - 0.00025 * r * r;
            }
            @Override public double continents(int x, int z) { return Math.hypot(x - 24.0, z - 40.0) < 420.0 ? 0.35 : -0.45; }
            @Override public double temperature(int x, int z) { return 0.2; }
            @Override public double moisture(int x, int z) { return 0.2; }
            @Override public double erosion(int x, int z) { return 0.0; }
        };
        HydroField field = new HydroField(new HydroModel(dome, 12345L));
        RandomState state = RandomState.createForTesting(vanillaNoises(), 12345L, settings);
        Aquifer.FluidStatus sea = new Aquifer.FluidStatus(63, Blocks.WATER.defaultBlockState());
        Aquifer.FluidPicker picker = (x, y, z) -> sea;
        DensityVolume fullChunk = new DensityVolume(16, 432, 16, 16, -112, 32);
        int clippedTop = FastChunkFill.maxNonAirY(state, settings, field, picker, fullChunk);
        assertTrue(clippedTop >= 108 && clippedTop <= 124,
                "maxNonAirY should clip empty sky above Y~104 to ~112..120, got " + clippedTop);
        assertEquals(0, clippedTop & 3, "sky-clip ceiling must be 4-aligned");
        FastChunkFill.clearCaches();
    }
}
