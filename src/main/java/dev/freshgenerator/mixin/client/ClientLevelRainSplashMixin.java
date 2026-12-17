package dev.freshgenerator.mixin.client;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import dev.freshgenerator.client.PhysicalRainEngine;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Suppresses only vanilla's duplicate vertical rain splash particles when FreshGenerator's physical
 * rain engine is spawning slanted impact splashes. Leaves lava/campfire smoke AND all vanilla rain
 * audio inside {@code tickWeatherEffects()} completely untouched.
 */
@Mixin(ClientLevel.class)
public final class ClientLevelRainSplashMixin {
    @WrapWithCondition(
            method = "tickWeatherEffects",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/multiplayer/ClientLevel;addParticle(Lnet/minecraft/core/particles/ParticleOptions;DDDDDD)V"))
    private boolean freshgenerator$filterVerticalRainSplash(ClientLevel self, ParticleOptions options,
                                                            double x, double y, double z,
                                                            double dx, double dy, double dz) {
        return options != ParticleTypes.RAIN || !PhysicalRainEngine.isActive(self);
    }
}
