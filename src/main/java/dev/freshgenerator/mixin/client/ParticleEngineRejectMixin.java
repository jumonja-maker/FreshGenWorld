package dev.freshgenerator.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.freshgenerator.client.FreshManagedParticle;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleGroup;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * When Minecraft's {@code ParticleGroup.add(Particle)} rejects a FreshGenerator particle above the
 * 12,288 probabilistic / 16,384 hard group cap, mark that particle removed so ticket pools release
 * the dead slot on the next tick instead of retaining zombie tickets for minutes.
 */
@Mixin(ParticleEngine.class)
abstract class ParticleEngineRejectMixin {
    @WrapOperation(
            method = "tick",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/particle/ParticleGroup;add(Lnet/minecraft/client/particle/Particle;)Z"
            ),
            require = 1
    )
    private boolean freshgenerator$markRejectedManagedParticle(
            ParticleGroup<?> group,
            Particle particle,
            Operation<Boolean> original) {
        boolean accepted = original.call(group, particle);
        if (!accepted && particle instanceof FreshManagedParticle managed) {
            managed.freshgenerator$markRejected();
        }
        return accepted;
    }
}
