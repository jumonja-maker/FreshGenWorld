package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.freshgenerator.village.VillageNoiseAccess;
import dev.freshgenerator.village.VillageTerrainPlan;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.NoiseChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Retaining walls of hillside village plots ({@link VillageTerrainPlan#wall}): a solid block of the noise fill
 * ({@code NoiseColumn.SOLID}, which is {@code null}) on the face of a terrace step becomes dry stone.
 * Uses primitive {@code @ModifyExpressionValue} + {@code @Local} (zero varargs/boxing allocations).
 */
@Mixin(NoiseChunk.class)
abstract class VillageWallMixin {
    @ModifyExpressionValue(
            method = "prepareColumn",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/level/levelgen/Aquifer;computeSubstance(IIID)Lnet/minecraft/world/level/block/state/BlockState;"),
            require = 1)
    private BlockState freshgenerator$wall(BlockState state,
                                           @Local(name = "blockX") int x,
                                           @Local(name = "blockY") int y,
                                           @Local(name = "blockZ") int z) {
        if (state != null) return state;
        VillageTerrainPlan plan = ((VillageNoiseAccess) this).freshgenerator$villagePlan();
        return plan == VillageTerrainPlan.EMPTY ? null : plan.wall(x, y, z);
    }
}
