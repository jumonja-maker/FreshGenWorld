package dev.freshgenerator.mixin;

import dev.freshgenerator.tree.TreeVitalityRuntime;
import dev.freshgenerator.underground.FreshWorld;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** In 26.4 this call is on the first server flash only, including when difficulty prevents fire. */
@Mixin(LightningBolt.class)
abstract class LivingTreeLightningMixin {
    @Shadow private boolean visualOnly;
    @Shadow private BlockPos getStrikePosition() { throw new AssertionError(); }

    @Inject(method = "tick()V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LightningBolt;powerLightningRod()V"), require = 1)
    private void freshgenerator$breakCrown(CallbackInfo ci) {
        if (!visualOnly && ((LightningBolt)(Object)this).level() instanceof ServerLevel level
                && dev.freshgenerator.underground.FreshWorldSettings.supportsLivingTrees(
                        level, level.getChunkSource().getGenerator())) {
            TreeVitalityRuntime.lightning(level, getStrikePosition());
        }
    }
}
