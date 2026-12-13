package dev.freshgenerator.mixin;
import dev.freshgenerator.tree.DynamicDeadwood;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.FallenTreeFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Intercepts the selected fallen tree, keeping selector and placement probabilities intact. */
@Mixin(FallenTreeFeature.class)
abstract class LivingFallenTreeMixin {
    @Inject(method="place",at=@At("HEAD"),cancellable=true,require=1)
    private void freshgenerator$fallen(WorldGenLevel level,ChunkGenerator generator,RandomSource random,BlockPos origin,
                                       CallbackInfoReturnable<Boolean> cir) {
        Boolean placed=DynamicDeadwood.nativeFallen((FallenTreeFeature)(Object)this,level,generator,origin);
        if(placed!=null)cir.setReturnValue(placed);
    }
}
