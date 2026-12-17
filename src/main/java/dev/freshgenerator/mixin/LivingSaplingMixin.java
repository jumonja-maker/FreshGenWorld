package dev.freshgenerator.mixin;

import dev.freshgenerator.tree.TreeSaplings;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.SaplingBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SaplingBlock.class)
abstract class LivingSaplingMixin {
    // The native bone-meal entry point consults TreeGrower.canGrow before advanceTree.
    // Single dark and pale oaks have a living young form even without three partners.
    @Inject(method="isValidBonemealTarget",at=@At("HEAD"),cancellable=true)
    private void freshgenerator$singleOak(net.minecraft.world.level.LevelReader reader,BlockPos p,BlockState state,
            net.minecraft.world.level.block.BonemealSource source,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> ci){
        if((state.is(net.minecraft.world.level.block.Blocks.DARK_OAK_SAPLING)||state.is(net.minecraft.world.level.block.Blocks.PALE_OAK_SAPLING))
                && reader instanceof ServerLevel server
                && dev.freshgenerator.underground.FreshWorldSettings.supportsLivingTrees(server,server.getChunkSource().getGenerator())
                && server.getMaxLocalRawBrightness(p.above())>=9
                && dev.freshgenerator.tree.DynamicRootySoilBlock.Substrate.from(server.getBlockState(p.below()))!=null)
            ci.setReturnValue(true);
    }
    @Inject(method="advanceTree",at=@At("HEAD"),cancellable=true)
    private void freshgenerator$living(ServerLevel level,BlockPos pos,BlockState state,RandomSource random,CallbackInfo ci){
        if(TreeSaplings.advance(level,pos,state))ci.cancel();
    }
}
