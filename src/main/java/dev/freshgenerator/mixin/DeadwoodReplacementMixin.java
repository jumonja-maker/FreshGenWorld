package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.freshgenerator.tree.CharredWood;
import dev.freshgenerator.tree.CrownMemory;
import dev.freshgenerator.tree.DeadwoodDecay;
import dev.freshgenerator.tree.DynamicBranchBlock;
import dev.freshgenerator.tree.DynamicRootySoilBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** UPDATE_KNOWN_SHAPE and bulk felling can skip affectNeighborsAfterRemoval. Never let
 * a later placement inherit an earlier piece's decay clock, even with the same material. */
@Mixin(LevelChunk.class)
abstract class DeadwoodReplacementMixin {
    @ModifyReturnValue(method = "setBlockState(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Lnet/minecraft/world/level/block/state/BlockState;",
            at = @At("RETURN"), require = 1)
    private BlockState freshgenerator$forgetTreeData(BlockState old, BlockPos pos, BlockState next, int flags) {
        if (old != null && old != next && old.getBlock() instanceof net.minecraft.world.level.block.VegetationBlock) {
            LevelChunk chunk = (LevelChunk)(Object)this;
            if (chunk.getLevel() instanceof ServerLevel)
                dev.freshgenerator.flower.FlowerLife.replaced(chunk, pos, old);
        }
        if (old == null || !(old.getBlock() instanceof DynamicBranchBlock
                || old.getBlock() instanceof DynamicRootySoilBlock)) return old;
        LevelChunk chunk = (LevelChunk)(Object)this;
        if (chunk.getLevel() instanceof ServerLevel) {
            if (old.getBlock() instanceof DynamicBranchBlock) {
                DeadwoodDecay.replaced(chunk, pos, old, next);
                CharredWood.replaced(chunk, pos, old, next);
            }
            else if (!(next.getBlock() instanceof DynamicRootySoilBlock)
                    || DynamicRootySoilBlock.species(old)!=DynamicRootySoilBlock.species(next)
                    || next.getValue(DynamicRootySoilBlock.STAGE)<old.getValue(DynamicRootySoilBlock.STAGE))
                CrownMemory.removed(chunk, pos);
        }
        return old;
    }
}
