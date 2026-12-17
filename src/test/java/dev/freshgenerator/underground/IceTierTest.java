package dev.freshgenerator.underground;

import com.mojang.serialization.Lifecycle;
import com.mojang.serialization.MapCodec;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroModel;
import dev.freshgenerator.landform.LandformDensity;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.biome.*;
import net.minecraft.world.level.levelgen.VerticalAnchor;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.generator.ConstantFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.upscale.Upscaler;
import net.minecraft.world.level.levelgen.synth.Noise;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.stream.Stream;
import static org.junit.jupiter.api.Assertions.*;

class IceTierTest {
    private static final long SEED = 672591L;
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @Test void deepToeRetreatsFromHeatAndBothBoundariesAreSeeded() {
        UnderLayers layers = UnderLayers.of(SEED, null);
        int n = 0;
        double upperFraction = 0, totalShare = 0, lowest = 0, highest = -100;
        for (int x = -2000; x < 2000; x += 67) {
            int z = 107 - x;
            var band = layers.iceBand(x, z, 78, 1.05, -89, 0);
            assertEquals(band, layers.iceBand(x, z, 78, 1.05, -89, 0));
            assertTrue(band.bottom() >= -63 && band.bottom() <= -42, "core bottom " + band.bottom());
            // Fringe cold must taper shallower than deep core (no dead-code flat slab at -60!).
            var fringe = layers.iceBand(x, z, 78, 0.60, -89, 0);
            assertTrue(fringe.present() && fringe.bottom() > band.bottom() + 20, "fringe " + fringe.bottom() + " vs core " + band.bottom());
            var mid = layers.iceBand(x, z, 78, 0.80, -89, 0);
            totalShare += (68 - mid.bottom()) / 180.0;
            upperFraction += (68 - band.split()) / (68 - band.bottom());
            lowest = Math.min(lowest, band.split());
            highest = Math.max(highest, band.split());
            n++;
            var mountain = layers.iceBand(x, z, 260, 1.05, -89, 0);
            assertEquals(band.bottom(), mountain.bottom(), 0.0001);
            assertTrue(mountain.split() < 46, "mountain split " + mountain.split());
        }
        assertEquals(0.58, totalShare / n, 0.05, "typical cold ice share should sit near ~60% of underground");
        assertEquals(1.0 / 3, upperFraction / n, 0.02);
        assertTrue(highest - lowest > 4, "both tiers follow the wavy front");
        var warm = layers.iceBand(0, 0, 78, 1.0, -64, 1);
        assertEquals(-38, warm.bottom(), 0.0001);
        assertFalse(layers.iceBand(0, 0, 78, 0.55, -89, 0).present());
        assertFalse(layers.iceBand(0, 0, 70, 1.05, 30, 1).present());
        assertEquals(0.25, warm.oreBoost());
        assertEquals(0.15, layers.iceBand(0, 0, 78, 1.05, -50, 1).oreBoost());
        assertEquals(0, UnderLayers.IceBand.NONE.oreBoost());
    }

    @Test void pureReadyAndChunkResolveAndLocateBothTiers() {
        var registry = new MappedRegistry<Biome>(Registries.BIOME, Lifecycle.stable());
        var surface = registry.register(Biomes.FROZEN_PEAKS, biome(-0.9f), RegistrationInfo.BUILT_IN);
        var upper = registry.register(CaveBiomes.UPPER_ICE_CAVES, biome(-0.5f), RegistrationInfo.BUILT_IN);
        var lower = registry.register(CaveBiomes.ICE_CAVES, biome(-0.6f), RegistrationInfo.BUILT_IN);
        var magma = registry.register(CaveBiomes.MAGMA_CAVES, biome(2), RegistrationInfo.BUILT_IN);
        registry.bindAllTagsToEmpty();
        registry.freeze();
        NoiseBiomeResolver land = (qx, qy, qz) -> surface;
        var source = new BiomeSource() {
            @Override protected MapCodec<? extends BiomeSource> codec() { throw new UnsupportedOperationException(); }
            @Override protected Stream<Holder<Biome>> collectPossibleBiomes() { return Stream.of(surface, upper, lower, magma); }
            @Override public NoiseBiomeResolver createResolver(Climate.Sampler sampler) { return land; }
        };
        var field = new HydroField(new HydroModel(new CaveWaterLakesTest.Arctic(), SEED));
        var world = LandformDensity.worldOf(new LandformDensity(new ConstantFunction(100)).compileSampler(new Compile(SEED)));
        // PURE and READY first, while this drainage tile has never been requested.
        for (var mode : new CaveBiomes.Mode[]{CaveBiomes.Mode.PURE, CaveBiomes.Mode.READY, CaveBiomes.Mode.CHUNK}) {
            var resolver = new CaveBiomes(source, field, world, null, null, SEED, mode, land);
            assertTrue(resolver.isCave(upper));
            assertTrue(resolver.isCave(lower));
            assertTrue(resolver.places(upper::equals));
            assertTrue(resolver.places(lower::equals));
            assertTrue(resolver.may(land, 0, 0, upper::equals));
            assertTrue(resolver.may(land, 0, 0, lower::equals));
            int[] a = resolver.span(land, 0, 0, upper::equals), b = resolver.span(land, 0, 0, lower::equals);
            assertNotNull(a);
            assertNotNull(b);
            assertTrue(a[0] > b[0] && a[1] > b[1]);
            assertSame(upper, resolver.on(surface, land, 0, 12, 0));  // Y50
            assertSame(lower, resolver.on(surface, land, 0, -11, 0)); // Y-42
            assertSame(magma, resolver.on(surface, land, 0, -25, 0)); // Y-98
            for (int qy = -25; qy <= 35; qy++) {
                int y = (qy << 2) + 2;
                var actual = resolver.on(surface, land, 0, qy, 0);
                if (actual == upper) assertTrue(a[0] <= y && y <= a[1]);
                if (actual == lower) assertTrue(b[0] <= y && y <= b[1]);
            }
            if (mode != CaveBiomes.Mode.CHUNK) assertFalse(field.ready(2, 2));
        }
    }

    @Test void sameFallbackResolverRevisitsItsCeilingWhenTheValleyIsCarved() {
        var registry = new MappedRegistry<Biome>(Registries.BIOME, Lifecycle.stable());
        var surface = registry.register(Biomes.FROZEN_PEAKS, biome(-0.9f), RegistrationInfo.BUILT_IN);
        var upper = registry.register(CaveBiomes.UPPER_ICE_CAVES, biome(-0.5f), RegistrationInfo.BUILT_IN);
        registry.bindAllTagsToEmpty();
        registry.freeze();
        int[] reads = {0};
        NoiseBiomeResolver land = (qx, qy, qz) -> { reads[0]++; return surface; };
        var source = new BiomeSource() {
            @Override protected MapCodec<? extends BiomeSource> codec() { throw new UnsupportedOperationException(); }
            @Override protected Stream<Holder<Biome>> collectPossibleBiomes() { return Stream.of(surface, upper); }
            @Override public NoiseBiomeResolver createResolver(Climate.Sampler sampler) { return land; }
        };
        var island = new dev.freshgenerator.core.hydro.HydroInputs() {
            public double height(int x, int z) { return 40 + 24 * Math.exp(-((double)x*x + (double)z*z) / 90000); }
            public double continents(int x, int z) { return height(x,z) < 57 ? -0.3 : 0.2; }
            public double temperature(int x, int z) { return 0.1; }
            public double moisture(int x, int z) { return 0.9; }
            public double erosion(int x, int z) { return 0.8; }
            public boolean wetlandRelief() { return true; }
        };
        var field = new HydroField(new HydroModel(island, 123));
        var world = LandformDensity.worldOf(new LandformDensity(new ConstantFunction(64)).compileSampler(new Compile(123)));
        var fallback = new CaveBiomes(source, field, world, null, null, 123, CaveBiomes.Mode.READY, land);
        // Quart (4, 12, -8) has centre (18, 50, -30). Before incision the lowest ground is > 60.
        assertSame(upper, fallback.on(surface, land, 4, 12, -8));
        assertSame(upper, fallback.on(surface, land, 4, 12, -8));
        assertEquals(1, reads[0]);
        assertFalse(field.ready(18, -30));
        assertTrue(field.terrainAt(18, -30) < 60);
        assertTrue(field.ready(18, -30));
        assertSame(surface, fallback.on(surface, land, 4, 12, -8));
        assertSame(surface, fallback.on(surface, land, 4, 12, -8));
        assertEquals(2, reads[0]);
        // At X2 the centre is already warm. The western five-block sample crosses into a cold tile.
        fallback.on(surface, land, 0, 12, -8);
        fallback.on(surface, land, 0, 12, -8);
        assertEquals(3, reads[0]);
        assertFalse(field.ready(-3, -30));
        field.terrainAt(-3, -30);
        fallback.on(surface, land, 0, 12, -8);
        assertEquals(4, reads[0], "warming only a neighbour must also refresh the column");
    }

    private static Biome biome(float temperature) {
        return new Biome.BiomeBuilder().temperature(temperature).downfall(0.5f).hasPrecipitation(true)
                .specialEffects(new BiomeSpecialEffects.Builder().waterColor(0x1b59a3).build())
                .mobSpawnSettings(MobSpawnSettings.EMPTY).generationSettings(BiomeGenerationSettings.EMPTY).build();
    }

    private record Compile(long seed) implements DensityFunction.CompileContext {
        @Override public Noise createNoiseSampler(Holder<NormalNoise> noise) { throw new UnsupportedOperationException(); }
        @Override public RandomSource createRandom(Identifier id) { return RandomSource.create(seed ^ id.hashCode()); }
        @Override public RandomSource createEndIslandRandom() { return RandomSource.create(seed); }
        @Override public Upscaler.Cache upscalerCache() { throw new UnsupportedOperationException(); }
        @Override public VerticalAnchor.Context verticalAnchors() { return new VerticalAnchor.Context(-112, 432, 63); }
    }
}
