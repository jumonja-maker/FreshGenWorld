package dev.freshgenerator.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.freshgenerator.client.FreshWorldPresetEditor;
import dev.freshgenerator.client.FreshWorldUiBridge;
import dev.freshgenerator.core.tree.FreshWorldConfig;
import net.minecraft.client.gui.screens.worldselection.PresetEditor;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Attaches {@link FreshWorldConfig} and {@link FreshWorldPresetEditor} to {@link WorldCreationUiState},
 * activating the "Настроить" / "Customize" button right beside "Тип мира: FreshGenWorld".
 */
@Mixin(WorldCreationUiState.class)
public abstract class WorldCreationUiStateMixin implements FreshWorldUiBridge {
    @Shadow private WorldCreationUiState.WorldTypeEntry worldType;

    @Unique
    private FreshWorldConfig freshgenerator$worldConfig = FreshWorldConfig.INTENDED;

    @Override
    public FreshWorldConfig freshgenerator$getWorldConfig() {
        return this.freshgenerator$worldConfig;
    }

    @Override
    public void freshgenerator$setWorldConfig(FreshWorldConfig config, boolean syncDimensions) {
        this.freshgenerator$worldConfig = config == null ? FreshWorldConfig.INTENDED : config;
        if (syncDimensions) {
            FreshWorldUiBridge.syncOverworldDimension((WorldCreationUiState) (Object) this, this.freshgenerator$worldConfig);
        }
    }

    @ModifyReturnValue(method = "getPresetEditor", at = @At("RETURN"))
    private PresetEditor freshgenerator$provideFreshWorldEditor(PresetEditor original) {
        if (original == null && this.worldType != null && this.worldType.preset() != null
                && this.worldType.preset().is(WorldPresets.NORMAL)) {
            return FreshWorldPresetEditor.INSTANCE;
        }
        return original;
    }

    @Inject(method = "setWorldType", at = @At("TAIL"))
    private void freshgenerator$reapplyDimensionDelegationOnPresetSwitch(
            WorldCreationUiState.WorldTypeEntry entry, CallbackInfo ci) {
        if (entry != null && entry.preset() != null && entry.preset().is(WorldPresets.NORMAL)
                && this.freshgenerator$worldConfig.yieldTerrainToExternalMod()) {
            FreshWorldUiBridge.syncOverworldDimension((WorldCreationUiState) (Object) this, this.freshgenerator$worldConfig);
        }
    }
}
