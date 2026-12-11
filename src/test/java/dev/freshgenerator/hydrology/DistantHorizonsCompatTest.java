package dev.freshgenerator.hydrology;

import com.mojang.serialization.MapCodec;
import com.seibel.distanthorizons.test.FakeDhRewriteRule;
import dev.freshgenerator.climate.IslandClimateDensity;
import dev.freshgenerator.climate.LatticeDensity;
import dev.freshgenerator.landform.CaveHallDensity;
import dev.freshgenerator.landform.CoastFormDensity;
import dev.freshgenerator.landform.LandformDensity;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.Interval;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.densityfunction.*;
import net.minecraft.world.level.levelgen.synth.Noise;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Objects;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** Distant Horizons 3.4.0 compatibility:
 * <ul>
 * <li>RoughSurfaceDensitySampler$DhCacheGraph rewrites CacheFunction nodes into DhPreparedDensity whose
 * DhCachedDensitySampler throws NullPointerException whenever called with a SamplerContext lacking DH's private
 * ContextKey. Long-range FreshGenerator density nodes keep their already-bound native inputs under DH's rewrite so both
 * the server and DH share the world's single clean model.</li>
 * <li>CaveHallDensity and CoastFormDensity key their cached models by both CompileContext and inputs, so even a
 * non-DH rewritten graph in the same CompileContext cannot poison the server's model.</li>
 * </ul> */
class DistantHorizonsCompatTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    /** Minimal CompileContext for unit tests (mirrors RandomState's per-world compile context). */
    private static final class TestCompileContext implements DensityFunction.CompileContext {
        @Override public Noise createNoiseSampler(Holder<NormalNoise> noise) { throw new UnsupportedOperationException(); }
        @Override public RandomSource createRandom(Identifier id) { return new LegacyRandomSource(id.hashCode() ^ 42L); }
        @Override public RandomSource createEndIslandRandom() { return new LegacyRandomSource(42L); }
        @Override public net.minecraft.world.level.levelgen.densityfunction.op.upscale.Upscaler.Cache upscalerCache() {
            throw new UnsupportedOperationException();
        }
        @Override public net.minecraft.world.level.levelgen.VerticalAnchor.Context verticalAnchors() {
            return new net.minecraft.world.level.levelgen.VerticalAnchor.Context(-64, 384, 63);
        }
    }

    /** Constant leaf DensityFunction returning a fixed value. */
    private record ConstDf(float value) implements DensityFunction {
        @Override public DensitySampler compileSampler(CompileContext context) {
            return new DensitySampler() {
                @Override public float sampleValue(SamplerContext ctx, int x, int y, int z) { return value; }
                @Override public void sampleVolume(SamplerContext ctx, DensityBuffer out, DensityVolume v) {
                    DensitySampler.sampleVolumeNaive(ctx, out, v, this);
                }
            };
        }
        @Override public DensityFunction rewriteChildren(DfRewriteRule rule) { return this; }
        @Override public Interval range() { return Interval.of(value, value); }
        @Override public int domainAxes() { return 0; }
        @Override public MapCodec<? extends DensityFunction> codec() { throw new UnsupportedOperationException(); }
    }

    /** Mimics Distant Horizons' DhPreparedDensity + DhCachedDensitySampler: throws NPE on any plain SamplerContext. */
    private static final class PoisonedDhDf implements DensityFunction {
        @Override public DensitySampler compileSampler(CompileContext context) {
            return new DensitySampler() {
                @Override public float sampleValue(SamplerContext ctx, int x, int y, int z) {
                    // Exact failure mode of RoughSurfaceDensitySampler$DhCachedDensitySampler.getCacheCell:484
                    Objects.requireNonNull(null, "missing DH CACHE_CONTEXT_KEY");
                    return 0f;
                }
                @Override public void sampleVolume(SamplerContext ctx, DensityBuffer out, DensityVolume v) {
                    sampleValue(ctx, 0, 0, 0);
                }
            };
        }
        @Override public DensityFunction rewriteChildren(DfRewriteRule rule) { return this; }
        @Override public Interval range() { return Interval.of(-100, 300); }
        @Override public int domainAxes() { return ALL_AXES; }
        @Override public MapCodec<? extends DensityFunction> codec() { throw new UnsupportedOperationException(); }
    }

    @Test void dhRewriteFreezesAllSixLongRangeNodesAndBlocksSliceUniformAxesExplosion() {
        java.util.concurrent.atomic.AtomicInteger childRewrites = new java.util.concurrent.atomic.AtomicInteger();
        DensityFunction tracked = new DensityFunction() {
            @Override public DensitySampler compileSampler(CompileContext context) { return new ConstDf(70f).compileSampler(context); }
            @Override public DensityFunction rewriteChildren(DfRewriteRule rule) { childRewrites.incrementAndGet(); return this; }
            @Override public Interval range() { return Interval.of(70f, 70f); }
            @Override public int domainAxes() { return AXIS_X | AXIS_Z; }
            @Override public MapCodec<? extends DensityFunction> codec() { throw new UnsupportedOperationException(); }
        };
        DensityFunction zero = new ConstDf(0f);
        LandformDensity land = new LandformDensity(tracked, Optional.of(zero), LandformDensity.HEIGHT, Optional.empty(), Optional.empty());
        CoastFormDensity coast = new CoastFormDensity(land, zero, zero, zero);
        HydrologyDensity hydro = new HydrologyDensity(coast, zero, zero, zero, zero, 63, HydrologyDensity.TERRAIN);
        CaveHallDensity halls = new CaveHallDensity(hydro, zero, zero, land, zero, zero, zero, zero, zero);
        IslandClimateDensity island = new IslandClimateDensity(tracked, zero, zero, IslandClimateDensity.TEMPERATURE);
        LatticeDensity lattice = new LatticeDensity(tracked, 32);

        DfRewriteRule dhRule = new FakeDhRewriteRule(df -> new PoisonedDhDf());
        for (DensityFunction node : java.util.List.of(hydro, land, coast, halls, island, lattice)) {
            DensityFunction frozen = node.rewriteChildren(dhRule);
            assertInstanceOf(VanillaDensityCompiler.DeferredLeaf.class, frozen);
            assertSame(node, ((VanillaDensityCompiler.DeferredLeaf) frozen).inner());
            // Distant Horizons runs unmemoized DfRewriteRule.SLICE_UNIFORM_AXES right after DhCacheGraph.rewrite:
            // the leaf must stop it cleanly without descending into the inner CacheFunction DAG (prevents OOM).
            DfRewriteRule.SLICE_UNIFORM_AXES.rewrite(frozen);
        }
        assertEquals(0, childRewrites.get(), "Neither DH rewrite nor SLICE_UNIFORM_AXES may descend into frozen nodes");

        // Inside an active VanillaDensityCompiler, freezeForExternal produces an O(1) PreparedLeaf whose range(),
        // domainAxes() and compileSampler() never walk the raw inner DAG again.
        TestCompileContext ctx = new TestCompileContext();
        java.util.List<DensityFunction> preparedByVanilla = new java.util.ArrayList<>();
        VanillaDensityCompiler prev = VanillaDensityCompiler.enter(df -> {
            preparedByVanilla.add(df);
            return new VanillaDensityCompiler.PreparedLeaf(Interval.of(10f, 200f), df.domainAxes(), new ConstDf(123f).compileSampler(ctx));
        });
        DensityFunction prepared;
        try {
            prepared = land.rewriteChildren(dhRule);
        } finally {
            VanillaDensityCompiler.leave(prev);
        }
        assertInstanceOf(VanillaDensityCompiler.PreparedLeaf.class, prepared);
        assertEquals(java.util.List.of(land), preparedByVanilla);
        assertEquals(Interval.of(10f, 200f), prepared.range());
        assertEquals(123f, prepared.compileSampler(ctx).sampleValue(SamplerContext.builder().build(), 0, 0, 0));
        assertSame(prepared, prepared.rewriteChildren(DfRewriteRule.SLICE_UNIFORM_AXES));

        // Normal (non-DH) rewrite rules still rewrite children as before.
        DensityFunction c2 = new ConstDf(80f);
        DfRewriteRule normalRule = df -> df == tracked ? c2 : df;
        assertNotSame(lattice, lattice.rewriteChildren(normalRule));
        assertNotSame(island, island.rewriteChildren(normalRule));
        assertNotSame(land, land.rewriteChildren(normalRule));
        assertNotSame(coast, coast.rewriteChildren(normalRule));
        assertNotSame(hydro, hydro.rewriteChildren(normalRule));
        assertNotSame(halls, halls.rewriteChildren(normalRule));
    }

    @Test void caveHallAndCoastFormDoNotPoisonServerModelAcrossRewrittenInputsInSameContext() {
        TestCompileContext ctx = new TestCompileContext();
        DensityFunction ground = new ConstDf(90f), zero = new ConstDf(0f), poisoned = new PoisonedDhDf();

        // 1. Poisoned graph compiled FIRST in the same CompileContext (exact order from the DH crash log).
        LandformDensity badLand = new LandformDensity(poisoned);
        CoastFormDensity badCoast = new CoastFormDensity(badLand, poisoned, poisoned, poisoned);
        HydrologyDensity badHydro = new HydrologyDensity(badCoast, poisoned, poisoned, poisoned, poisoned, 63, HydrologyDensity.TERRAIN);
        CaveHallDensity badHalls = new CaveHallDensity(badHydro, poisoned, poisoned, badLand, poisoned, poisoned, poisoned, poisoned, poisoned);
        badCoast.compileSampler(ctx);
        badHalls.compileSampler(ctx);

        // 2. Clean server graph compiled SECOND in the same CompileContext must NOT inherit the poisoned models.
        LandformDensity cleanLand = new LandformDensity(ground);
        CoastFormDensity cleanCoast = new CoastFormDensity(cleanLand, zero, zero, zero);
        HydrologyDensity cleanHydro = new HydrologyDensity(cleanCoast, zero, zero, zero, zero, 63, HydrologyDensity.TERRAIN);
        CaveHallDensity cleanHalls = new CaveHallDensity(cleanHydro, zero, zero, cleanLand, zero, zero, zero, zero, zero);

        DensitySampler coastSampler = cleanCoast.compileSampler(ctx);
        DensitySampler hallSampler = cleanHalls.compileSampler(ctx);
        SamplerContext sc = SamplerContext.builder().enableCaches().build();
        assertDoesNotThrow(() -> coastSampler.sampleValue(sc, 64, 0, 64));
        assertDoesNotThrow(() -> hallSampler.sampleValue(sc, 64, 32, 64));
    }

    @SuppressWarnings("unchecked")
    private static Holder<net.minecraft.world.level.biome.Biome> fakeBiome(String name) {
        return (Holder<net.minecraft.world.level.biome.Biome>) (Holder<?>) Holder.direct(name);
    }

    @Test void isAnyBiomeMatchesDhAcceptAllPredicateAndRejectsTargetedLocate() {
        var plains = fakeBiome("plains");
        var river = fakeBiome("river");
        var forest = fakeBiome("forest");
        var source = new net.minecraft.world.level.biome.BiomeSource() {
            @Override protected MapCodec<? extends net.minecraft.world.level.biome.BiomeSource> codec() { throw new UnsupportedOperationException(); }
            @Override protected java.util.stream.Stream<Holder<net.minecraft.world.level.biome.Biome>> collectPossibleBiomes() {
                return java.util.stream.Stream.of(plains, river, forest);
            }
            @Override public net.minecraft.world.level.biome.NoiseBiomeResolver createResolver(net.minecraft.world.level.biome.Climate.Sampler s) {
                return (x, y, z) -> plains;
            }
        };
        assertTrue(HydroBiomes.isAnyBiome(source, b -> true));
        assertFalse(HydroBiomes.isAnyBiome(source, b -> b == river));
        assertFalse(HydroBiomes.isAnyBiome(source, b -> false));
        assertTrue(HydrologyDensity.keepOwnInputs(new FakeDhRewriteRule(df -> df)));
        assertFalse(HydrologyDensity.keepOwnInputs(df -> df));
        assertDoesNotThrow(HydroBiomes::clearPointMemos);
    }
}
