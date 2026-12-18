package dev.freshgenerator.client;

import dev.freshgenerator.core.tree.FreshWorldConfig;
import dev.freshgenerator.underground.FreshWorld;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterList;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

import java.util.Map;
import java.util.Optional;

/**
 * Client-side bridge linking {@link WorldCreationUiState} with {@link FreshWorldConfig}
 * and handling Overworld {@link LevelStem} delegation when yielding terrain to an external mod.
 */
public interface FreshWorldUiBridge {
    ResourceKey<DimensionType> FG_OVERWORLD_DIM_TYPE = ResourceKey.create(
            Registries.DIMENSION_TYPE, Identifier.fromNamespaceAndPath("freshgenerator", "overworld"));
    ResourceKey<NoiseGeneratorSettings> LITHOSPHERE_OVERWORLD = ResourceKey.create(
            Registries.NOISE_SETTINGS, Identifier.fromNamespaceAndPath("lithosphere", "overworld"));

    FreshWorldConfig freshgenerator$getWorldConfig();

    void freshgenerator$setWorldConfig(FreshWorldConfig config, boolean syncDimensions);

    final class RecreateTransfer {
        private record Entry(java.nio.file.Path tempDir, FreshWorldConfig config) { }
        private static volatile Entry pending;
        private RecreateTransfer() { }

        public static void setPending(FreshWorldConfig cfg) {
            setPending(null, cfg);
        }

        public static void setPending(java.nio.file.Path tempDir, FreshWorldConfig cfg) {
            pending = cfg == null ? null : new Entry(tempDir, cfg);
        }

        public static void clear() {
            pending = null;
        }

        public static FreshWorldConfig consumePending() {
            Entry e = pending;
            pending = null;
            return e == null ? null : e.config;
        }

        public static FreshWorldConfig consumeIfMatching(java.nio.file.Path tempDir) {
            Entry e = pending;
            pending = null;
            if (e == null) return null;
            return java.util.Objects.equals(e.tempDir, tempDir) ? e.config : null;
        }
    }

    static FreshWorldConfig getConfig(WorldCreationUiState uiState) {
        if (uiState instanceof FreshWorldUiBridge bridge) {
            FreshWorldConfig cfg = bridge.freshgenerator$getWorldConfig();
            if (cfg != null) return cfg;
        }
        return FreshWorldConfig.INTENDED;
    }

    static void setConfig(WorldCreationUiState uiState, FreshWorldConfig config, boolean syncDimensions) {
        if (uiState instanceof FreshWorldUiBridge bridge) {
            bridge.freshgenerator$setWorldConfig(config == null ? FreshWorldConfig.INTENDED : config, syncDimensions);
        }
    }

    static boolean isNormalPresetSelected(WorldCreationUiState uiState) {
        if (uiState == null || uiState.getWorldType() == null) return false;
        var preset = uiState.getWorldType().preset();
        return preset != null && preset.is(WorldPresets.NORMAL);
    }

    /**
     * Swaps the Overworld {@link LevelStem} in {@link WorldCreationUiState} between FreshGenWorld
     * ({@code freshgenerator:overworld} + {@code freshgenerator:highlands_v2}) and the external/vanilla
     * Overworld ({@code minecraft:overworld} / {@code lithosphere:overworld}) when {@code yieldTerrainToExternalMod}
     * changes on the {@code FreshGenWorld} ({@code minecraft:normal}) preset.
     */
    static void syncOverworldDimension(WorldCreationUiState uiState, FreshWorldConfig cfg) {
        if (!isNormalPresetSelected(uiState)) return;
        uiState.updateDimensions((registryAccess, currentDimensions) -> {
            try {
                Registry<DimensionType> dimTypes = registryAccess.lookupOrThrow(Registries.DIMENSION_TYPE);
                Registry<NoiseGeneratorSettings> noiseReg = registryAccess.lookupOrThrow(Registries.NOISE_SETTINGS);
                Registry<MultiNoiseBiomeSourceParameterList> biomePresets =
                        registryAccess.lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST);

                if (cfg.yieldTerrainToExternalMod()) {
                    Holder<DimensionType> extDimType = dimTypes.getOrThrow(BuiltinDimensionTypes.OVERWORLD);
                    Optional<Holder.Reference<NoiseGeneratorSettings>> litho = noiseReg.get(LITHOSPHERE_OVERWORLD);
                    Holder<NoiseGeneratorSettings> extNoise = litho.isPresent()
                            ? litho.get()
                            : noiseReg.getOrThrow(NoiseGeneratorSettings.OVERWORLD);
                    Holder<MultiNoiseBiomeSourceParameterList> extBiomes =
                            biomePresets.getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD);
                    ChunkGenerator extGen = new NoiseBasedChunkGenerator(
                            MultiNoiseBiomeSource.createFromPreset(extBiomes), extNoise);
                    Map<ResourceKey<LevelStem>, LevelStem> map =
                            WorldDimensions.withOverworld(currentDimensions.dimensions(), extDimType, extGen);
                    return new WorldDimensions(map);
                } else {
                    Optional<Holder.Reference<DimensionType>> fgDimOpt = dimTypes.get(FG_OVERWORLD_DIM_TYPE);
                    Optional<Holder.Reference<NoiseGeneratorSettings>> fgNoiseOpt = noiseReg.get(FreshWorld.SETTINGS);
                    Optional<Holder.Reference<MultiNoiseBiomeSourceParameterList>> fgBiomeOpt =
                            biomePresets.get(MultiNoiseBiomeSourceParameterLists.OVERWORLD);
                    if (fgDimOpt.isPresent() && fgNoiseOpt.isPresent() && fgBiomeOpt.isPresent()) {
                        ChunkGenerator fgGen = new NoiseBasedChunkGenerator(
                                MultiNoiseBiomeSource.createFromPreset(fgBiomeOpt.get()), fgNoiseOpt.get());
                        Map<ResourceKey<LevelStem>, LevelStem> map =
                                WorldDimensions.withOverworld(currentDimensions.dimensions(), fgDimOpt.get(), fgGen);
                        return new WorldDimensions(map);
                    }
                }
            } catch (Exception e) {
                org.slf4j.LoggerFactory.getLogger("FreshGenerator")
                        .warn("FreshGenerator: failed to sync Overworld dimension preset: {}", e.toString());
            }
            return currentDimensions;
        });
    }
}
