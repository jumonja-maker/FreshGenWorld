package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.freshgenerator.tree.DynamicBranchBlock;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.entity.CreakingHeartBlockEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Only filter placement. The separate traversal still crosses thinner branches. */
@Mixin(CreakingHeartBlockEntity.class)
abstract class PaleResinSupportMixin {
    @WrapOperation(method = "lambda$spreadResin$1", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;is(Lnet/minecraft/tags/TagKey;)Z"), require = 1, allow = 1)
    private static boolean freshgenerator$validSupport(BlockState state, TagKey<Block> tag,
            Operation<Boolean> original) {
        return original.call(state, tag) && DynamicBranchBlock.supportsResin(state);
    }
}
