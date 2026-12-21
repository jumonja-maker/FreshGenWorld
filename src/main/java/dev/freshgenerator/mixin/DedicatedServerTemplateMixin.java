package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.freshgenerator.underground.FreshWorldSettings;
import dev.freshgenerator.underground.OverworldDelegation;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.Main;
import net.minecraft.server.dedicated.DedicatedServerProperties;
import net.minecraft.server.dedicated.DedicatedServerSettings;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Adopts {@code config/freshgenerator_world_default.json} for a brand-new dedicated server world
 * strictly before {@code WorldLoader} and {@code saveDataTag} write {@code level.dat}.
 * Existing worlds (where {@code hasWorldData()} returns {@code true}, covering both {@code level.dat}
 * and {@code level.dat_old}) are never modified.
 */
@Mixin(Main.class)
abstract class DedicatedServerTemplateMixin {
    // WorldLoader may run on another thread. Bind the request to this launch only, including
    // --world and --universe overrides. A failed start must not affect the next world.
    @Unique
    private static final Set<DedicatedServerProperties> freshgenerator$externalTerrain =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    @WrapOperation(
            method = "main",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/storage/LevelStorageSource$LevelStorageAccess;hasWorldData()Z"
            )
    )
    private static boolean freshgenerator$adoptDedicatedTemplateBeforeWorldCreate(
            LevelStorageSource.LevelStorageAccess storageAccess,
            Operation<Boolean> original, @Local DedicatedServerSettings settings) {
        boolean hasWorldData = original.call(storageAccess);
        if (!hasWorldData) {
            var root = storageAccess.getLevelPath(LevelResource.ROOT);
            FreshWorldSettings.adoptDedicatedTemplateIfNew(root);
            if (FreshWorldSettings.loadForWorld(root, true).yieldTerrainToExternalMod()) {
                freshgenerator$externalTerrain.add(settings.getProperties());
            }
        }
        return hasWorldData;
    }

    @WrapOperation(method = "createNewWorldData", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/dedicated/DedicatedServerProperties;createDimensions(Lnet/minecraft/core/HolderLookup$Provider;)Lnet/minecraft/world/level/levelgen/WorldDimensions;"))
    private static WorldDimensions freshgenerator$selectNewOverworld(
            DedicatedServerProperties properties, HolderLookup.Provider registries, Operation<WorldDimensions> original) {
        WorldDimensions dimensions = original.call(properties, registries);
        if (!freshgenerator$externalTerrain.remove(properties)) return dimensions;
        // WorldPreset.createWorldDimensions keeps the selected preset's generator instance.
        var normal = registries.lookupOrThrow(Registries.WORLD_PRESET).get(WorldPresets.NORMAL)
                .flatMap(preset -> preset.value().overworld());
        if (normal.isEmpty() || normal.get().generator() != dimensions.overworld()) return dimensions;
        return OverworldDelegation.select(registries, dimensions, true);
    }
}
