package dev.freshgenerator.mixin;

import dev.freshgenerator.underground.FreshWorld;
import dev.freshgenerator.underground.TerrainSupport;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.structures.MineshaftPieces;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MineshaftPieces.MineShaftCorridor.class)
abstract class MineshaftRoofMixin {
    @Inject(method = "postProcess", at = @At("TAIL"), require = 1)
    private void freshgenerator$openCut(WorldGenLevel level, StructureManager manager, ChunkGenerator generator,
                                         RandomSource random, BoundingBox clip, ChunkPos chunk, BlockPos center,
                                         CallbackInfo ci) {
        if (FreshWorld.is(generator)) {
            var corridor = (MineshaftPieces.MineShaftCorridor) (Object) this;
            TerrainSupport.openCut(level, corridor.getBoundingBox(), clip);
        }
    }
}
