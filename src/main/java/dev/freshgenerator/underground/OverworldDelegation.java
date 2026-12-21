package dev.freshgenerator.underground;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.WorldDimensions;
import org.slf4j.LoggerFactory;

/** Selects only the Overworld, before a new world's dimensions are baked or saved. */
public final class OverworldDelegation {
    private static final ResourceKey<DimensionType> FG_TYPE = ResourceKey.create(
            Registries.DIMENSION_TYPE, Identifier.fromNamespaceAndPath("freshgenerator", "overworld"));
    private static final ResourceKey<NoiseGeneratorSettings> LITHOSPHERE = ResourceKey.create(
            Registries.NOISE_SETTINGS, Identifier.fromNamespaceAndPath("lithosphere", "overworld"));

    private OverworldDelegation() { }

    public static WorldDimensions select(HolderLookup.Provider registries, WorldDimensions current, boolean external) {
        // A pack may have supplied its own generator or biome source on the normal preset.
        // Only give up our own keyed generator. Never reconstruct someone else's from vanilla defaults.
        if (external && (!(current.overworld() instanceof NoiseBasedChunkGenerator noise)
                || !noise.generatorSettings().is(FreshWorld.SETTINGS))) return current;
        try {
            var type = registries.lookupOrThrow(Registries.DIMENSION_TYPE)
                    .getOrThrow(external ? BuiltinDimensionTypes.OVERWORLD : FG_TYPE);
            var settings = registries.lookupOrThrow(Registries.NOISE_SETTINGS);
            var noise = external ? settings.get(LITHOSPHERE)
                    .orElseGet(() -> settings.getOrThrow(NoiseGeneratorSettings.OVERWORLD))
                    : settings.getOrThrow(FreshWorld.SETTINGS);
            var biomes = registries.lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST)
                    .getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD);
            var generator = new NoiseBasedChunkGenerator(MultiNoiseBiomeSource.createFromPreset(biomes), noise);
            return new WorldDimensions(WorldDimensions.withOverworld(current.dimensions(), type, generator));
        } catch (RuntimeException unavailable) {
            LoggerFactory.getLogger("FreshGenerator").warn(
                    "Could not switch Overworld generator (external={}), retaining the selected dimensions", external, unavailable);
            return current;
        }
    }
}
