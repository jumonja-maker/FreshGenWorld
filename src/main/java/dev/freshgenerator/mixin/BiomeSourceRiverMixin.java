package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.datafixers.util.Pair;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.hydrology.HydroBiomes;
import dev.freshgenerator.hydrology.HydrologyDensity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.levelgen.RandomState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.function.Predicate;

/** The biome search (/locate biome) sees the river biomes the chunks store (audit 23.11: the search read the source
 * without the drainage overlay - river at seed 42 X2914 Z2478 searched as ocean). A river search counts wide rivers at
 * any height near its probes and reports the river column itself; any other search reads the source and checks the
 * stored biome only where the source matches; the drainage model answers within a fixed radius of the search origin
 * (HydroBiomes.Search; audit 24.11 T-3, code audit 24.11 K-2, K-3, G1, G3). */
@Mixin(BiomeSource.class)
abstract class BiomeSourceRiverMixin {
    @Unique private static final ThreadLocal<HydroBiomes.Search> freshgenerator$search = new ThreadLocal<>();

    @WrapOperation(method = "findClosestBiome3d", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/biome/BiomeSource;createCachingResolver(Lnet/minecraft/world/level/levelgen/RandomState;)Lnet/minecraft/world/level/biome/NoiseBiomeResolver;"), require = 1)
    private NoiseBiomeResolver freshgenerator$rivers(BiomeSource self, RandomState state, Operation<NoiseBiomeResolver> original,
                                               @Local(argsOnly = true, ordinal = 0) int radius,
                                               @Local(argsOnly = true) Predicate<Holder<Biome>> wanted, @Local(argsOnly = true) BlockPos origin,
                                               @Local(argsOnly = true) net.minecraft.world.level.LevelReader level) {
        NoiseBiomeResolver resolver = original.call(self, state);
        // The noise of the world, for a place to stand in a cave biome (CaveSpot) and point lookups before the first chunk.
        net.minecraft.world.level.levelgen.NoiseGeneratorSettings settings = level instanceof net.minecraft.server.level.ServerLevel server
                && server.getChunkSource().getGenerator() instanceof net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator noise
                ? noise.generatorSettings().value() : null;
        // Single-point biome lookup (e.g. Distant Horizons' DhRoughSurfaceGenerator calling findClosestBiome3d with
        // radius 1 and an accept-all predicate): answer with the exact stored surface biome without spawning a 2048-block
        // river prefetch storm or smearing rivers 24 blocks wide.
        if (radius <= 4 && HydroBiomes.isAnyBiome(self, wanted)) {
            HydroField field = HydrologyDensity.boundField(state);
            if (field == null && settings != null) field = HydrologyDensity.field(state, settings);
            freshgenerator$search.set(null);
            if (field == null) return resolver;
            var world = dev.freshgenerator.landform.LandformDensity.boundWorld(state);
            if (world == null && settings != null) world = dev.freshgenerator.landform.LandformDensity.world(state, settings);
            return HydroBiomes.pointLookup(resolver, state, self, field, world, settings);
        }
        HydroField field = HydrologyDensity.boundField(state);
        if (field == null && settings != null) field = HydrologyDensity.field(state, settings);
        var world = field == null ? null : dev.freshgenerator.landform.LandformDensity.boundWorld(state);
        if (field != null && world == null && settings != null) world = dev.freshgenerator.landform.LandformDensity.world(state, settings);
        var caves = field == null ? null
                : (settings != null
                        ? dev.freshgenerator.underground.CaveBiomes.of(state, settings, self, field, true)
                        : dev.freshgenerator.underground.CaveBiomes.ofBound(state, self, field));
        NoiseBiomeResolver search = field != null ? HydroBiomes.search(resolver, field, self, wanted, origin,
                dev.freshgenerator.landform.IslandBiomes.of(state, world, self, settings),
                dev.freshgenerator.hydrology.CoastBiomes.of(state, null, self, field, true),
                caves, state, settings) : resolver;
        if (search instanceof HydroBiomes.Search s) s.level(level, radius);
        freshgenerator$search.set(search instanceof HydroBiomes.Search s ? s : null);
        return search;
    }

    @ModifyReturnValue(method = "findClosestBiome3d", at = @At("RETURN"), require = 1)
    private Pair<BlockPos, Holder<Biome>> freshgenerator$riverPosition(Pair<BlockPos, Holder<Biome>> result) {
        HydroBiomes.Search search = freshgenerator$search.get();
        if (search == null) return result;
        freshgenerator$search.remove();
        return search.finish(result);
    }

    /** A search that ends with an exception (between the resolver and RETURN) is ended too: before, the static
     * thread-local kept it - its world's drainage field and resolver - on the server thread until the next search, and
     * its background prefetch went on to the end (code audit 29.11 A-02). */
    @WrapMethod(method = "findClosestBiome3d", require = 1)
    private Pair<BlockPos, Holder<Biome>> freshgenerator$endSearch(BlockPos origin, int radius, int horizontalStep, int verticalStep,
                                                                   Predicate<Holder<Biome>> wanted, RandomState state,
                                                                   net.minecraft.world.level.LevelReader level,
                                                                   Operation<Pair<BlockPos, Holder<Biome>>> original) {
        HydroBiomes.Search previous = freshgenerator$search.get();
        if (previous != null) freshgenerator$search.set(null);
        try {
            return original.call(origin, radius, horizontalStep, verticalStep, wanted, state, level);
        } finally {
            HydroBiomes.Search left = freshgenerator$search.get();
            if (left != null) left.cancel();
            if (previous != null) freshgenerator$search.set(previous);
            else freshgenerator$search.remove();
        }
    }
}
