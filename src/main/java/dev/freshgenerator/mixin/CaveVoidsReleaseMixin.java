package dev.freshgenerator.mixin;

import dev.freshgenerator.underground.CaveVoids;
import dev.freshgenerator.underground.FreshWorld;
import dev.freshgenerator.underground.TerrainSupport;
import net.minecraft.server.level.GenerationChunkHolder;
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

/** Drops a chunk's temporary {@link CaveVoids} attachment on the chunk itself once it reaches {@code LIGHT} (after
 * all eight neighbours have finished {@code FEATURES} via {@code INITIALIZE_LIGHT} radius-1 dependency) or {@code FULL},
 * eliminating cross-chunk {@code ProtoChunk} mutation from {@code CaveDecor}. */
@Mixin(ChunkStatusTasks.class)
abstract class CaveVoidsReleaseMixin {
    @Inject(method = "light", at = @At("HEAD"), require = 1)
    private static void freshgenerator$releaseCaveVoidsAtLight(WorldGenContext context, ChunkStep step,
                                                               StaticCache2D<GenerationChunkHolder> cache,
                                                               ChunkAccess chunk,
                                                               CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (chunk instanceof ProtoChunk && !(chunk instanceof ImposterProtoChunk)
                && !chunk.getPersistedStatus().isOrAfter(ChunkStatus.LIGHT)
                && FreshWorld.is(context.generator())) {
            TerrainSupport.braceGravel(chunk);
        }
        CaveVoids.releaseOwn(chunk);
    }

    // This is the first generation step after the light future completes. Use the existing
    // light data, without asking the server for a chunk or touching an already playable world.
    @Inject(method = "generateSpawn", at = @At("HEAD"), require = 1)
    private static void freshgenerator$plantAfterLight(WorldGenContext context, ChunkStep step,
                                                       StaticCache2D<GenerationChunkHolder> cache,
                                                       ChunkAccess chunk,
                                                       CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (chunk instanceof ProtoChunk && !(chunk instanceof ImposterProtoChunk)
                && !chunk.getPersistedStatus().isOrAfter(ChunkStatus.SPAWN)
                && FreshWorld.is(context.generator())) {
            dev.freshgenerator.flower.FlowerLife.finishWildflowers(chunk, cache, context.lightEngine(), context.level());
        }
    }

    @Inject(method = "full", at = @At("HEAD"), require = 1)
    private static void freshgenerator$releaseCaveVoidsAtFull(WorldGenContext context, ChunkStep step,
                                                              StaticCache2D<GenerationChunkHolder> cache,
                                                              ChunkAccess chunk,
                                                              CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        CaveVoids.releaseOwn(chunk);
    }
}
