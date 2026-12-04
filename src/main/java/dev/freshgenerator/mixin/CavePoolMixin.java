package dev.freshgenerator.mixin;

import dev.freshgenerator.hydrology.CavePools;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Underground aquifer pools of the current world get a rim where they stand open against cave air (CavePools), before
 * the first feature of the chunk. */
@Mixin(ChunkGenerator.class)
abstract class CavePoolMixin {
    @Inject(method = "applyBiomeDecoration", at = @At("HEAD"), require = 1)
    private void freshgenerator$cavePools(WorldGenLevel level, ChunkAccess chunk, StructureManager structures, CallbackInfo ci) {
        CavePools.seal(level, chunk, (ChunkGenerator) (Object) this);
    }
}
