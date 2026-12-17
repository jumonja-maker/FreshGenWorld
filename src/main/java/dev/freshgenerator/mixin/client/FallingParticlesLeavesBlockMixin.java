package dev.freshgenerator.mixin.client;

import dev.freshgenerator.client.LeafFallEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.FallingParticlesLeavesBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FallingParticlesLeavesBlock.class)
abstract class FallingParticlesLeavesBlockMixin {
    @Inject(method = "makeFallingLeavesParticles", at = @At("HEAD"), cancellable = true)
    private void freshgenerator$ownLeafFall(Level level, BlockPos pos, RandomSource random, CallbackInfo ci) {
        if (LeafFallEngine.replaces(level, (Block) (Object) this)) ci.cancel();
    }
}
