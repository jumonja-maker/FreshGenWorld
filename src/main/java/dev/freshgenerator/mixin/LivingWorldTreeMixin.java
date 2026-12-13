package dev.freshgenerator.mixin;

import dev.freshgenerator.tree.DynamicTreeWorldgen;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(TreeFeature.class)
abstract class LivingWorldTreeMixin {
    @Inject(method="place",at=@At("HEAD"),cancellable=true)
    private void freshgenerator$growSelectedTree(WorldGenLevel world,ChunkGenerator generator,RandomSource random,
                                                BlockPos origin,CallbackInfoReturnable<Boolean> result) {
        Boolean placed=DynamicTreeWorldgen.selected(world,generator,origin,(TreeFeature)(Object)this);
        if(placed!=null)result.setReturnValue(placed);
    }
}
