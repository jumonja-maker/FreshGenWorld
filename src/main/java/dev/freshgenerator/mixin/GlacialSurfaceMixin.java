package dev.freshgenerator.mixin;

import dev.freshgenerator.underground.FreshWorld;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.freshgenerator.ice.GlacialSurface;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.CarvingMask;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.ChunkTerrainBuilder;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import java.util.Set;

/** Current-chunk ice volumes during native terrain/surface generation, before features.
 * The invocation scope is always restored, including nested calls and failures. */
@Mixin(NoiseBasedChunkGenerator.class)
abstract class GlacialSurfaceMixin {
    @Shadow @Final private Holder<NoiseGeneratorSettings> settings;

    @WrapOperation(method="buildTerrain(Lnet/minecraft/world/level/chunk/ChunkAccess;Lnet/minecraft/world/level/levelgen/blending/Blender;Lnet/minecraft/world/level/levelgen/RandomState;Lnet/minecraft/world/level/StructureManager;Lnet/minecraft/server/level/WorldGenRegion;Ljava/util/Set;Lnet/minecraft/world/level/levelgen/NoiseSettings;)Lnet/minecraft/world/level/chunk/ChunkAccess;",
            at=@At(value="INVOKE", target="Lnet/minecraft/world/level/levelgen/ChunkTerrainBuilder;fillChunk(Lnet/minecraft/world/level/chunk/ChunkAccess;Lnet/minecraft/world/level/levelgen/NoiseChunk;Lnet/minecraft/world/level/chunk/CarvingMask;)V"), require=1)
    private void freshgenerator$glacialSurface(ChunkTerrainBuilder builder, ChunkAccess chunk, NoiseChunk noise, CarvingMask mask,
            Operation<Void> original, @Local(argsOnly=true) RandomState state, @Local(argsOnly=true) Set<Holder<Biome>> possibleBiomes) {
        if(!FreshWorld.matches(this.settings)) {
            original.call(builder,chunk,noise,mask);
            return;
        }
        // Code audit 01.12 (02 M-3, 06 2.13): every scope is entered inside the try of its own restore - a failure in the
        // landform model or the sampler lookup left the ice flag of this worker thread set (GlacialMaterialMixin then
        // cancelled the native frozen-ocean extension of other worlds on the thread) or a landform scope entered.
        boolean previous=GlacialSurface.begin();
        try {
            // The landform model of the world for the native surface pass: no badlands pillars in rifts and crater bowls.
            var world=dev.freshgenerator.landform.LandformDensity.world(state,this.settings.value());
            var landforms=dev.freshgenerator.landform.LandformSurfaceScope.enter(world);
            try {
                // The landform heights at the grid nodes of this chunk, kept for the native pass and its sampling context
                // (the context the material rules read their fields through): LandformSurfaceScope.Corners.
                var corners=dev.freshgenerator.landform.LandformSurfaceScope.remember(world,
                    noise.cachingSamplers().get(this.settings.value().noiseRouter().finalDensity()).context());
                try {
                    original.call(builder,chunk,noise,mask);
                } finally {
                    dev.freshgenerator.landform.LandformSurfaceScope.forget(corners);
                }
                GlacialSurface.apply(chunk,state,state.materialSystem(),chunk,possibleBiomes,this.settings.value());
                dev.freshgenerator.hydrology.CloudForestSoil.apply(chunk, state, this.settings.value(), possibleBiomes);
                var source = ((NoiseBasedChunkGenerator)(Object)this).getBiomeSource();
                dev.freshgenerator.hydrology.AridHighlandsSoil.apply(chunk, state, this.settings.value(), source, possibleBiomes);
                dev.freshgenerator.hydrology.SemiDesertSoil.apply(chunk, state, this.settings.value(), source, possibleBiomes);
                dev.freshgenerator.hydrology.BiomeSoil.apply(chunk, state, this.settings.value(), world, source, possibleBiomes);
                dev.freshgenerator.hydrology.BeachHollows.apply(chunk, state, this.settings.value(), possibleBiomes);
            } finally {
                dev.freshgenerator.landform.LandformSurfaceScope.exit(landforms);
            }
        } finally {
            GlacialSurface.end(previous);
        }
    }
}
