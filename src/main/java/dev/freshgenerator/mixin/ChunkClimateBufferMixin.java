package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.freshgenerator.hydrology.ChunkClimateBuffer;
import net.minecraft.world.level.biome.Climate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Optional if another optimizer has already replaced this allocation. */
@Mixin(targets = "net.minecraft.world.level.biome.Climate$RTree")
abstract class ChunkClimateBufferMixin {
    @WrapOperation(method = "search", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/biome/Climate$TargetPoint;toParameterArray()[J"), require = 0)
    private long[] freshgenerator$chunkParameters(Climate.TargetPoint point, Operation<long[]> original) {
        long[] values = ChunkClimateBuffer.borrow(point);
        return values == null ? original.call(point) : values;
    }
}
