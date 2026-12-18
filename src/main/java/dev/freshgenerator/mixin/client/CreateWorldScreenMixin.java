package dev.freshgenerator.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.freshgenerator.client.FreshWorldUiBridge;
import dev.freshgenerator.core.tree.FreshWorldConfig;
import dev.freshgenerator.underground.FreshWorldSettings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.worldselection.CreateWorldCallback;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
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

    @Inject(method = "openFresh(Lnet/minecraft/client/Minecraft;Ljava/lang/Runnable;)V", at = @At("HEAD"))
    private static void freshgenerator$clearPendingOnOpenFreshSimple(Minecraft minecraft, Runnable onClose, CallbackInfo ci) {
        FreshWorldUiBridge.RecreateTransfer.clear();
    }

    @Inject(method = "openFresh(Lnet/minecraft/client/Minecraft;Ljava/lang/Runnable;Lnet/minecraft/client/gui/screens/worldselection/CreateWorldCallback;)V", at = @At("HEAD"))
    private static void freshgenerator$clearPendingOnOpenFreshCallback(Minecraft minecraft, Runnable onClose,
                                                                       CreateWorldCallback callback, CallbackInfo ci) {
        FreshWorldUiBridge.RecreateTransfer.clear();
    }

    @Inject(method = "popScreen", at = @At("HEAD"))
    private void freshgenerator$clearPendingOnPopScreen(CallbackInfo ci) {
        FreshWorldUiBridge.RecreateTransfer.clear();
    }

    @Inject(method = "createTempDataPackDirFromExistingWorld", at = @At("RETURN"))
    private static void freshgenerator$captureExistingWorldConfigOnRecreate(
            Path existingDataPackDir, Minecraft minecraft, CallbackInfoReturnable<Path> cir) {
        Path worldRoot = FreshWorldSettings.resolveWorldRootFromRecreatePath(existingDataPackDir);
        FreshWorldConfig existing = FreshWorldSettings.loadForWorld(worldRoot, false);
        FreshWorldUiBridge.RecreateTransfer.setPending(cir.getReturnValue(), existing);
    }

    @ModifyReturnValue(method = "createFromExisting", at = @At("RETURN"))
    private static CreateWorldScreen freshgenerator$applyExistingWorldConfigOnRecreate(
            CreateWorldScreen screen, Minecraft minecraft, Runnable onClose, LevelSettings levelSettings,
            WorldCreationContext context, Path tempDataPackDir) {
        FreshWorldConfig pending = FreshWorldUiBridge.RecreateTransfer.consumeIfMatching(tempDataPackDir);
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
