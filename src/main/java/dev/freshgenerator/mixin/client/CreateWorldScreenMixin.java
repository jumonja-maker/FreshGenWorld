package dev.freshgenerator.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.freshgenerator.client.FreshWorldUiBridge;
import dev.freshgenerator.core.tree.FreshWorldConfig;
import dev.freshgenerator.underground.FreshWorldSettings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.CommonComponents;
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
import org.spongepowered.asm.mixin.Unique;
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
    @Shadow private void onCreate() { throw new AssertionError(); }
    @Unique private boolean freshgenerator$configRejected;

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
        freshgenerator$configRejected = false;
        if (!FreshWorldUiBridge.isNormalPresetSelected(uiState)) {
            var result = original.call(minecraft, targetFolder, tempDataPackDir);
            if (result.isPresent()) FreshWorldSettings.setActiveServerConfig(FreshWorldConfig.INTENDED);
            return result;
        }

        // Lock and validate the target before vanilla copies any user datapacks. Its copy is
        // create-only, so copying on a failed attempt would also break an otherwise valid retry.
        Optional<LevelStorageSource.LevelStorageAccess> result = original.call(minecraft, targetFolder, null);
        if (result.isEmpty()) return result;
        var access = result.get();
        FreshWorldConfig cfg = FreshWorldUiBridge.getConfig(uiState);
        if (!FreshWorldSettings.saveToWorld(access.getLevelPath(LevelResource.ROOT), cfg)) {
            access.safeClose();
            freshgenerator$configRejected = true;
            return Optional.empty();
        }
        if (tempDataPackDir != null) {
            access.safeClose();
            result = original.call(minecraft, targetFolder, tempDataPackDir);
        }
        if (result.isPresent()) FreshWorldSettings.setActiveServerConfig(cfg);
        return result;
    }

    // Stop before vanilla's "pack copy failed" branch. The callback has handled the failure
    // and owns the screen, but has not consumed the draft or its temporary datapacks.
    @Inject(method = "createNewWorld", at = @At(value = "INVOKE", target = "Ljava/util/Optional;isEmpty()Z"),
            cancellable = true)
    private void freshgenerator$showSaveFailure(CallbackInfoReturnable<Boolean> cir) {
        if (!freshgenerator$configRejected) return;
        Minecraft mc = Minecraft.getInstance();
        CreateWorldScreen editor = (CreateWorldScreen) (Object) this;
        mc.setScreenAndShow(new ConfirmScreen(retry -> {
            mc.setScreenAndShow(editor);
            if (retry) onCreate();
        }, Component.translatable("worldeditor.freshgenerator.save_failed"),
                Component.translatable("worldeditor.freshgenerator.save_failed_hint", FreshWorldConfig.FILE_NAME),
                Component.translatable("worldeditor.freshgenerator.retry"), CommonComponents.GUI_BACK));
        cir.setReturnValue(true);
    }

    @Inject(method = "createWorldAndCleanup", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/screens/worldselection/CreateWorldScreen;removeTempDataPackDir()V"),
            cancellable = true)
    private void freshgenerator$keepDraftOnFailure(CallbackInfo ci) {
        if (freshgenerator$configRejected) {
            freshgenerator$configRejected = false;
            ci.cancel();
        }
    }
}
