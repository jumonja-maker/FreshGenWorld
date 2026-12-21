package dev.freshgenerator.client;

import dev.freshgenerator.core.tree.FreshWorldConfig;
import dev.freshgenerator.underground.OverworldDelegation;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

/**
 * Client-side bridge linking {@link WorldCreationUiState} with {@link FreshWorldConfig}
 * and handling Overworld {@link LevelStem} delegation when yielding terrain to an external mod.
 */
public interface FreshWorldUiBridge {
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
        uiState.updateDimensions((registries, current) ->
                OverworldDelegation.select(registries, current, cfg.yieldTerrainToExternalMod()));
    }
}
