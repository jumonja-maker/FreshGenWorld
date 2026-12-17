package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.Direction;
import dev.freshgenerator.tree.DynamicBranchBlock;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.CreakingHeartBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Keep vanilla axis checks and reject disconnected dynamic supports. */
@Mixin(CreakingHeartBlock.class)
abstract class PaleHeartSupportMixin {
    @WrapOperation(method = "hasRequiredLogs", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;is(Lnet/minecraft/tags/TagKey;)Z"), require = 1, allow = 1)
    private static boolean freshgenerator$validSupport(BlockState state, TagKey<Block> tag,
            Operation<Boolean> original, @Local Direction side) {
        return original.call(state, tag) && DynamicBranchBlock.supportsHeart(state, side.getOpposite());
    }
}
