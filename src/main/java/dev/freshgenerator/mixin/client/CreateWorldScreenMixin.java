package dev.freshgenerator.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.freshgenerator.client.FreshWorldUiBridge;
import dev.freshgenerator.core.tree.FreshWorldConfig;
import dev.freshgenerator.underground.FreshWorldSettings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.file.Path;
import java.util.Optional;

/**
 * Writes the world's {@link FreshWorldConfig} into {@code <newWorldDir>/freshgenerator_world.json}
 * immediately upon world directory creation (before {@code IntegratedServer} starts), and preserves
 * existing per-world settings when "Пересоздать" / "Recreate" is used.
 */
@Mixin(CreateWorldScreen.class)
public abstract class CreateWorldScreenMixin {
    @Shadow @Final private WorldCreationUiState uiState;

    @Inject(method = "createTempDataPackDirFromExistingWorld", at = @At("HEAD"))
    private static void freshgenerator$captureExistingWorldConfigOnRecreate(
            Path existingWorldDir, Minecraft minecraft, CallbackInfoReturnable<Path> cir) {
        FreshWorldConfig existing = FreshWorldSettings.loadForWorld(existingWorldDir, false);
        FreshWorldUiBridge.RecreateTransfer.setPending(existing);
    }

    @ModifyReturnValue(method = "createFromExisting", at = @At("RETURN"))
    private static CreateWorldScreen freshgenerator$applyExistingWorldConfigOnRecreate(CreateWorldScreen screen) {
        FreshWorldConfig pending = FreshWorldUiBridge.RecreateTransfer.consumePending();
        if (pending != null && screen != null) {
            FreshWorldUiBridge.setConfig(screen.getUiState(), pending, pending.yieldTerrainToExternalMod());
        }
        return screen;
    }

    @WrapOperation(
            method = "createNewWorld",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/worldselection/CreateWorldScreen;createNewWorldDirectory(Lnet/minecraft/client/Minecraft;Ljava/lang/String;Ljava/nio/file/Path;)Ljava/util/Optional;"
            )
    )
    private Optional<LevelStorageSource.LevelStorageAccess> freshgenerator$persistPerWorldConfigBeforeServerStart(
            Minecraft minecraft,
            String targetFolder,
            Path tempDataPackDir,
            Operation<Optional<LevelStorageSource.LevelStorageAccess>> original) {
        Optional<LevelStorageSource.LevelStorageAccess> result = original.call(minecraft, targetFolder, tempDataPackDir);
        if (result.isPresent()) {
            FreshWorldConfig cfg = FreshWorldUiBridge.isNormalPresetSelected(this.uiState)
                    ? FreshWorldUiBridge.getConfig(this.uiState)
                    : FreshWorldConfig.INTENDED;
            if (FreshWorldUiBridge.isNormalPresetSelected(this.uiState) || !cfg.isIntendedDefault()) {
                Path worldRoot = result.get().getLevelPath(LevelResource.ROOT);
                FreshWorldSettings.saveToWorld(worldRoot, cfg);
            }
            FreshWorldSettings.setActiveServerConfig(cfg);
        }
        return result;
    }
}
