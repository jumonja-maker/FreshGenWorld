package dev.freshgenerator.mixin;

import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/** Mixin config plugin for runtime compatibility guards (e.g. yielding aquifer slab fast-path to C2ME). */
public final class FreshMixinPlugin implements IMixinConfigPlugin {
    @Override public void onLoad(String mixinPackage) {}
    @Override public String getRefMapperConfig() { return null; }

    @Override public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if ("dev.freshgenerator.mixin.CliffTemplateCacheMixin".equals(mixinClassName)) {
            var loader = FabricLoader.getInstance();
            return loader.getModContainer("clifftree")
                    .filter(mod -> "4.1.0".equals(mod.getMetadata().getVersion().getFriendlyString())).isPresent()
                    && loader.getModContainer("lithostitched")
                    .filter(mod -> "2.0.8".equals(mod.getMetadata().getVersion().getFriendlyString())).isPresent();
        }
        if ("dev.freshgenerator.mixin.DhChunkHashMixin".equals(mixinClassName)) {
            // Verify the exact DH class before applying the chunk hash optimisation.
            try {
                var mod = FabricLoader.getInstance().getModContainer("distanthorizons");
                if (mod.isEmpty() || !"3.4.1".equals(mod.get().getMetadata().getVersion().getFriendlyString())) return false;
                var file = mod.get().findPath("com/seibel/distanthorizons/core/pos/DhChunkPos.class");
                if (file.isEmpty()) return false;
                byte[] hash = java.security.MessageDigest.getInstance("SHA-256").digest(java.nio.file.Files.readAllBytes(file.get()));
                return java.util.HexFormat.of().formatHex(hash)
                        .equals("bd80ef3b0e0afb5fece29d1dd36d102a403bdc1d0e9afd66dc5a5761de7e599c");
            } catch (Exception unavailable) {
                return false;
            }
        }
        if ("dev.freshgenerator.mixin.TerraBlenderCompatMixin".equals(mixinClassName)) {
            try {
                return FabricLoader.getInstance().isModLoaded("terrablender");
            } catch (Throwable ignored) {
                return false;
            }
        }
        if ("dev.freshgenerator.mixin.NoiseBasedAquiferMixin".equals(mixinClassName)) {
            try {
                FabricLoader loader = FabricLoader.getInstance();
                return !loader.isModLoaded("c2me")
                        && !loader.isModLoaded("c2me-opts-worldgen-general")
                        && !loader.isModLoaded("c2me-opts-worldgen-vanilla")
                        && !loader.isModLoaded("c2me-opts-chunk-access");
            } catch (Throwable ignored) {
                return true;
            }
        }
        return true;
    }

    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
    @Override public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
