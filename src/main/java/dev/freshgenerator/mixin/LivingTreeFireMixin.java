package dev.freshgenerator.mixin;

import dev.freshgenerator.tree.TreeFireHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.FireBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Chars thick living lower trunks into fire-resistant standing snags and cleans up detached burned twigs. */
@Mixin(FireBlock.class)
public abstract class LivingTreeFireMixin {
    @Inject(method = "checkBurnOut", at = @At("HEAD"), cancellable = true)
    private void freshgenerator$protectCharredSnag(Level level, BlockPos pos, int chance,
                                                   RandomSource random, int age, CallbackInfo ci) {
        if (TreeFireHandler.isCharredSnag(level, pos)) {
            ci.cancel();
        }
    }

    @Inject(method = "checkBurnOut",
            at = @At(value = "INVOKE",
                     target = "Lnet/minecraft/world/level/Level;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;",
                     ordinal = 1),
            cancellable = true)
    private void freshgenerator$charLowerTrunk(Level level, BlockPos pos, int chance,
                                               RandomSource random, int age, CallbackInfo ci) {
        if (level instanceof ServerLevel server && TreeFireHandler.onBurnOut(server, pos, random)) {
            ci.cancel();
        }
    }

    @Inject(method = "checkBurnOut",
            at = @At(value = "INVOKE",
                     target = "Lnet/minecraft/world/level/block/state/BlockState;getBlock()Lnet/minecraft/world/level/block/Block;"))
    private void freshgenerator$pruneAfterBurnOut(Level level, BlockPos pos, int chance,
                                                  RandomSource random, int age, CallbackInfo ci) {
        if (level instanceof ServerLevel server) {
            TreeFireHandler.afterBurnOut(server, pos);
        }
    }
}
