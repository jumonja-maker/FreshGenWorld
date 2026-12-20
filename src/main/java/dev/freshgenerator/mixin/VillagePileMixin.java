package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.freshgenerator.underground.FreshWorld;
import dev.freshgenerator.village.VillagePassages;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.BlockPileFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The native pile accepts a path as a support half the time. Check the
 * destination after the support roll and state selection, even across chunks. */
@Mixin(BlockPileFeature.class)
abstract class VillagePileMixin {
    @WrapOperation(method = "tryPlaceBlock", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/WorldGenLevel;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z"),
            require = 1)
    private boolean freshgenerator$keepPassage(WorldGenLevel level, BlockPos pos, BlockState state, int flags,
                                               Operation<Boolean> original) {
        if (level instanceof WorldGenRegion region
                && FreshWorld.is(region.getLevel().getChunkSource().getGenerator())
                && VillagePassages.reservedForWalking(level, pos)) return false;
        return original.call(level, pos, state, flags);
    }
}
