package dev.freshgenerator.mixin;

import dev.freshgenerator.road.RoadLanterns;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The road surface precedes trees. Only at the end of FEATURES can a lamp use the actual tree stand. */
@Mixin(ChunkGenerator.class)
abstract class RoadLanternMixin {
    @Inject(method = "applyBiomeDecoration", at = @At("RETURN"), require = 1)
    private void freshgenerator$lanterns(WorldGenLevel level, ChunkAccess chunk, StructureManager structures, CallbackInfo ci) {
        RoadLanterns.decorate(level, chunk, (ChunkGenerator) (Object) this);
    }
}
