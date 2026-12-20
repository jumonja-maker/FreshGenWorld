package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import dev.freshgenerator.underground.FloodedGeode;
import dev.freshgenerator.underground.FreshWorld;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.GeodeFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Predicate;

@Mixin(GeodeFeature.class)
abstract class GeodeFloodMixin {
    // Retain the original call and its replaceability predicate. The component
    // is checked against final block states after all buds have been placed.
    @WrapOperation(method = "place", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/feature/GeodeFeature;safeSetBlock(Lnet/minecraft/world/level/WorldGenLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Ljava/util/function/Predicate;)V"), require = 1, expect = 7)
    private void freshgenerator$rememberVoid(GeodeFeature feature, WorldGenLevel level, BlockPos pos,
            BlockState next, Predicate<BlockState> test, Operation<Void> original,
            @Local(argsOnly = true) ChunkGenerator generator, @Share("cavity") LocalRef<FloodedGeode> ref) {
        original.call(feature, level, pos, next, test);
        if (!next.is(Blocks.AIR) || !(level instanceof WorldGenRegion) || !FreshWorld.is(generator)) return;
        if (ref.get() == null) ref.set(new FloodedGeode());
        ref.get().note(pos);
    }

    @Inject(method = "place", at = @At("RETURN"), require = 1)
    private void freshgenerator$finishGeode(WorldGenLevel level, ChunkGenerator generator,
            RandomSource random, BlockPos origin, CallbackInfoReturnable<Boolean> cir,
            @Share("cavity") LocalRef<FloodedGeode> ref) {
        if (cir.getReturnValueZ() && ref.get() != null && level instanceof WorldGenRegion region)
            ref.get().finish(level, region.getCenter());
    }
}
