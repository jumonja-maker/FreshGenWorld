package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.freshgenerator.ice.GlacialSurface;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.WorldGenerationContext;
import net.minecraft.world.level.levelgen.material.MaterialSystem;
import net.minecraft.world.level.levelgen.material.rule.MaterialRule;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import java.util.Set;

/** Current-chunk ice volumes during native surface generation, before features.
 * The invocation scope is always restored, including nested calls and failures. */
@Mixin(NoiseBasedChunkGenerator.class)
abstract class GlacialSurfaceMixin {
    @WrapOperation(method="buildSurface", at=@At(value="INVOKE", target=
        "Lnet/minecraft/world/level/levelgen/material/MaterialSystem;buildSurface(Lnet/minecraft/world/level/levelgen/RandomState;Lnet/minecraft/world/level/biome/BiomeManager;Lnet/minecraft/world/level/levelgen/WorldGenerationContext;Lnet/minecraft/world/level/chunk/ChunkAccess;Lnet/minecraft/world/level/levelgen/NoiseChunk;Lnet/minecraft/world/level/levelgen/material/rule/MaterialRule;Ljava/util/Set;)V"), require=1)
    private void freshgenerator$glacialSurface(MaterialSystem system, RandomState state,
            BiomeManager biomes, WorldGenerationContext context, ChunkAccess chunk, NoiseChunk noise,
            MaterialRule rule, Set<Holder<Biome>> possibleBiomes, Operation<Void> original) {
        var generator=(NoiseBasedChunkGenerator)(Object)this;
        if(!generator.generatorSettings().unwrapKey().map(k->k.identifier().toString()).orElse("")
                .equals("freshgenerator:highlands_v2")) {
            original.call(system,state,biomes,context,chunk,noise,rule,possibleBiomes);
            return;
        }
        // Code audit 01.12 (02 M-3, 06 2.13): every scope is entered inside the try of its own restore - a failure in the
        // landform model or the sampler lookup left the ice flag of this worker thread set (GlacialMaterialMixin then
        // cancelled the native frozen-ocean extension of other worlds on the thread) or a landform scope entered.
        boolean previous=GlacialSurface.begin();
        try {
            // The landform model of the world for the native surface pass: no badlands pillars in rifts and crater bowls.
            var world=dev.freshgenerator.landform.LandformDensity.world(state,generator.generatorSettings().value());
            var landforms=dev.freshgenerator.landform.LandformSurfaceScope.enter(world);
            try {
                // The landform heights at the grid nodes of this chunk, kept for the native pass and its sampling context
                // (the context the material rules read their fields through): LandformSurfaceScope.Corners.
                var corners=dev.freshgenerator.landform.LandformSurfaceScope.remember(world,
                    noise.cachingSamplers().get(generator.generatorSettings().value().noiseRouter().finalDensity()).context());
                try {
                    original.call(system,state,biomes,context,chunk,noise,rule,possibleBiomes);
                } finally {
                    dev.freshgenerator.landform.LandformSurfaceScope.forget(corners);
                }
                GlacialSurface.apply(chunk,state,system,biomes,possibleBiomes,generator.generatorSettings().value());
            } finally {
                dev.freshgenerator.landform.LandformSurfaceScope.exit(landforms);
            }
        } finally {
            GlacialSurface.end(previous);
        }
    }
}
