package dev.freshgenerator.mixin;

import dev.freshgenerator.tree.VegetationSupport;
import dev.freshgenerator.underground.FreshWorld;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.status.ChunkStatusTasks;
import net.minecraft.world.level.chunk.status.ChunkStep;
import net.minecraft.world.level.chunk.status.WorldGenContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.CompletableFuture;

/** The decoration task has finished structures and all features for the
 * current chunk. Its region permits one chunk of neighbouring reads. The
 * lighting tasks permit no adjacent terrain reads and run too late to edit. */
@Mixin(ChunkStatusTasks.class)
abstract class VegetationSupportMixin {
    @Inject(method="generateFeatures",at=@At("RETURN"),require=1)
    private static void freshgenerator$finishPlants(WorldGenContext context, ChunkStep step,
            StaticCache2D<GenerationChunkHolder> cache, ChunkAccess chunk,
            CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (chunk instanceof ProtoChunk && !(chunk instanceof ImposterProtoChunk)
                && step.targetStatus() == ChunkStatus.FEATURES && step.blockStateWriteRadius() >= 1
                && FreshWorld.is(context.generator())) {
            var level = new WorldGenRegion(context.level(), cache, step, chunk);
            dev.freshgenerator.underground.TerrainSupport.finish(level, chunk);
            VegetationSupport.finish(chunk, level);
        }
    }
}
