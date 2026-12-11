package dev.freshgenerator.mixin;

import dev.freshgenerator.underground.CaveVoids;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.chunk.ChunkAccess;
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
        CaveVoids.releaseOwn(chunk);
    }

    @Inject(method = "full", at = @At("HEAD"), require = 1)
    private static void freshgenerator$releaseCaveVoidsAtFull(WorldGenContext context, ChunkStep step,
                                                              StaticCache2D<GenerationChunkHolder> cache,
                                                              ChunkAccess chunk,
                                                              CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        CaveVoids.releaseOwn(chunk);
    }
}
