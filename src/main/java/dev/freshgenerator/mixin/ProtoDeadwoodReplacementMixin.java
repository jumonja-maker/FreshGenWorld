package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.freshgenerator.tree.CharredWood;
import dev.freshgenerator.tree.DeadwoodDecay;
import dev.freshgenerator.tree.DynamicBranchBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** A later decoration can replace fallen wood before promotion to LevelChunk. */
@Mixin(ProtoChunk.class)
abstract class ProtoDeadwoodReplacementMixin {
    @ModifyReturnValue(method = "setBlockState(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Lnet/minecraft/world/level/block/state/BlockState;",
            at = @At("RETURN"), require = 1)
    private BlockState freshgenerator$forgetFallenWood(BlockState old, BlockPos pos, BlockState next, int flags) {
        if (old != null && old.getBlock() instanceof DynamicBranchBlock) {
            ProtoChunk chunk = (ProtoChunk)(Object)this;
            DeadwoodDecay.replaced(chunk, pos, old, next);
            CharredWood.replaced(chunk, pos, old, next);
        }
        return old;
    }
}
