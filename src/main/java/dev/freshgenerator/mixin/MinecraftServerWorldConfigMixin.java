package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.freshgenerator.core.tree.FreshWorldConfig;
import dev.freshgenerator.underground.FreshWorldSettings;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.file.Path;

/**
 * Loads the world's isolated {@code freshgenerator_world.json} as soon as {@link MinecraftServer}
 * initializes — strictly before {@code createLevels()} constructs {@code ServerChunkCache} and
 * {@code RandomState} — so every density sampler, structure state, biome resolver, and feature
 * sees the exact per-world configuration from tick zero.
 */
@Mixin(MinecraftServer.class)
abstract class MinecraftServerWorldConfigMixin implements FreshWorldSettings.ServerHolder {
    @Shadow @Final protected LevelStorageSource.LevelStorageAccess storageSource;
    @Shadow public abstract boolean isDedicatedServer();

    @Unique private volatile FreshWorldConfig freshgenerator$worldConfig;

    @Override
    public FreshWorldConfig freshgenerator$worldConfig() {
        return freshgenerator$ensureLoaded();
    }

    @Override
    public FreshWorldConfig freshgenerator$ensureLoaded() {
        FreshWorldConfig current = this.freshgenerator$worldConfig;
        if (current != null) return current;
        Path root = this.storageSource != null ? this.storageSource.getLevelPath(LevelResource.ROOT) : null;
        FreshWorldConfig loaded = FreshWorldSettings.loadForServer(root, this.isDedicatedServer());
        this.freshgenerator$worldConfig = loaded;
        FreshWorldSettings.setActiveServerConfig(loaded);
        return loaded;
    }

    @Inject(method = "<init>", at = @At("TAIL"))
    private void freshgenerator$loadPerWorldConfig(CallbackInfo ci) {
        freshgenerator$ensureLoaded();
    }

    @WrapMethod(method = "createLevels")
    private void freshgenerator$bindDuringCreateLevels(Operation<Void> original) {
        FreshWorldConfig prev = FreshWorldSettings.enterServerCreation(freshgenerator$ensureLoaded());
        try {
            original.call();
        } finally {
            FreshWorldSettings.leaveServerCreation(prev);
        }
    }
}
