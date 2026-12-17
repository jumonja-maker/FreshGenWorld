package dev.freshgenerator.mixin;

import dev.freshgenerator.core.tree.FreshWorldConfig;
import dev.freshgenerator.underground.FreshWorldSettings;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Per-world toggle for TerraBlender Overworld biome injection on {@code freshgenerator:overworld}.
 * Only loaded by {@link FreshMixinPlugin} when {@code terrablender} is installed.
 */
@Pseudo
@Mixin(targets = "terrablender.util.LevelUtils", remap = false)
public abstract class TerraBlenderCompatMixin {
    @Unique
    private static final ThreadLocal<FreshWorldConfig> freshgenerator$initializingConfig = new ThreadLocal<>();

    @Inject(method = "initializeOnServerStart", at = @At("HEAD"), require = 0)
    private static void freshgenerator$captureServerConfig(MinecraftServer server, CallbackInfo ci) {
        freshgenerator$initializingConfig.set(FreshWorldSettings.of(server));
    }

    @Inject(method = "initializeOnServerStart", at = @At("RETURN"), require = 0)
    private static void freshgenerator$releaseServerConfig(MinecraftServer server, CallbackInfo ci) {
        freshgenerator$initializingConfig.remove();
    }

    @Inject(method = "initializeBiomes", at = @At("HEAD"), cancellable = true, require = 0)
    private static void freshgenerator$gateOverworldRegions(
            RegistryAccess registryAccess,
            Holder<DimensionType> dimensionType,
            ResourceKey<LevelStem> levelResourceKey,
            ChunkGenerator chunkGenerator,
            long seed,
            CallbackInfo ci) {
        if (dimensionType == null) return;
        boolean fgOverworld = dimensionType.unwrapKey()
                .map(k -> "freshgenerator".equals(k.identifier().getNamespace())
                        && "overworld".equals(k.identifier().getPath()))
                .orElse(false);
        if (!fgOverworld) return;
        FreshWorldConfig cfg = freshgenerator$initializingConfig.get();
        if (cfg == null) cfg = FreshWorldSettings.activeOrIntended();
        if (!cfg.terraBlenderCompatEnabled()) {
            ci.cancel();
        }
    }
}
