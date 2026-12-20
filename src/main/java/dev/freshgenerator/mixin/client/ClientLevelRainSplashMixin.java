package dev.freshgenerator.mixin.client;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import dev.freshgenerator.client.ClientWindState;
import dev.freshgenerator.client.PhysicalRainEngine;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Suppresses only vanilla's duplicate vertical rain splash particles when FreshGenerator's physical
 * rain engine is spawning slanted impact splashes, and forwards client block changes to
 * {@link ClientWindState} so wind/canopy caches react immediately to deforestation or roof changes.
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
        return options != ParticleTypes.RAIN || !PhysicalRainEngine.handleSplash(self, x, y, z, dx, dy, dz);
    }

    @Inject(method = "setBlocksDirty", at = @At("TAIL"))
    private void freshgenerator$notifyWindOnBlockChange(BlockPos pos, BlockState oldState, BlockState newState, CallbackInfo ci) {
        if (oldState != newState) {
            ClientWindState.onBlockChanged((ClientLevel) (Object) this, pos, oldState, newState);
        }
    }
}
