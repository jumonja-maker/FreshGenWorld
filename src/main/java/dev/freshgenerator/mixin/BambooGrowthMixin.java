package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalIntRef;
import dev.freshgenerator.underground.FreshWorld;
import dev.freshgenerator.underground.FreshWorldSettings;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.BambooStalkBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BambooLeaves;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.BambooFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Vanilla's cursor points one above the last trunk segment, even on an obstruction.
 * Retain its full clear-space height, podzol and random stream. On a collision, fit all
 * three crown writes to the contiguous prefix actually installed by this invocation. */
@Mixin(BambooFeature.class)
abstract class BambooGrowthMixin {
    @WrapOperation(method="place", at=@At(value="INVOKE",
            target="Lnet/minecraft/world/level/WorldGenLevel;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z"),
            require=5)
    private boolean freshgenerator$fitTop(WorldGenLevel level,BlockPos pos,BlockState next,int flags,
                                          Operation<Boolean> original,
                                          @Local(argsOnly=true) BlockPos origin,
                                          @Local(argsOnly=true) ChunkGenerator generator,
                                          @Share("segments") LocalIntRef segments,
                                          @Share("tip") LocalIntRef tip) {
        if(!next.is(Blocks.BAMBOO) || !(FreshWorld.is(generator) || FreshWorldSettings.supportsLivingTrees(level,generator)))
            return original.call(level,pos,next,flags);
        var leaves=next.getValue(BambooStalkBlock.LEAVES);
        int height=segments.get();
        if(leaves==BambooLeaves.NONE) {
            if(pos.getY()-origin.getY()!=height)return false;
            boolean ok=original.call(level,pos,next,flags);
            if(ok)segments.set(height+1);
            return ok;
        }
        if(height<3)return false;
        int offset=leaves==BambooLeaves.SMALL ? 2 : next.getValue(BambooStalkBlock.STAGE)==1 ? 0 : 1;
        if(offset==0) {
            BlockPos above=origin.above(height);
            if(level.isInsideBuildHeight(above) && level.isEmptyBlock(above) && original.call(level,above,next,flags)) {
                tip.set(height);
                return true;
            }
            tip.set(height-1);
        }
        BlockPos at=origin.above(tip.get()-offset);
        var old=level.getBlockState(at);
        return old.is(Blocks.BAMBOO) && old.getValue(BambooStalkBlock.LEAVES)==BambooLeaves.NONE
                && original.call(level,at,next,flags);
    }
}
