package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.freshgenerator.underground.FreshWorldSettings;
import net.minecraft.server.Main;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Adopts {@code config/freshgenerator_world_default.json} for a brand-new dedicated server world
 * strictly before {@code WorldLoader} and {@code saveDataTag} write {@code level.dat}.
 * Existing worlds (where {@code hasWorldData()} returns {@code true}, covering both {@code level.dat}
 * and {@code level.dat_old}) are never modified.
 */
@Mixin(Main.class)
abstract class DedicatedServerTemplateMixin {
    @WrapOperation(
            method = "main",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/storage/LevelStorageSource$LevelStorageAccess;hasWorldData()Z"
            )
    )
    private static boolean freshgenerator$adoptDedicatedTemplateBeforeWorldCreate(
            LevelStorageSource.LevelStorageAccess storageAccess,
            Operation<Boolean> original) {
        boolean hasWorldData = original.call(storageAccess);
        if (!hasWorldData) {
            FreshWorldSettings.adoptDedicatedTemplateIfNew(storageAccess.getLevelPath(LevelResource.ROOT));
        }
        return hasWorldData;
    }
}
