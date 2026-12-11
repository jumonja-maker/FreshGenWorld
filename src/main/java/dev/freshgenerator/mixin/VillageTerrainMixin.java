package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.*;
import com.llamalad7.mixinextras.sugar.Local;
import dev.freshgenerator.core.CaveAccessModel;
import dev.freshgenerator.village.*;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.*;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Local integration BEFORE materials, features, houses and trees. */
@Mixin(NoiseBasedChunkGenerator.class)
abstract class VillageTerrainMixin {
    @WrapOperation(method="buildTerrain(Lnet/minecraft/world/level/chunk/ChunkAccess;Lnet/minecraft/world/level/levelgen/blending/Blender;Lnet/minecraft/world/level/levelgen/RandomState;Lnet/minecraft/world/level/StructureManager;Lnet/minecraft/server/level/WorldGenRegion;Ljava/util/Set;Lnet/minecraft/world/level/levelgen/NoiseSettings;)Lnet/minecraft/world/level/chunk/ChunkAccess;",
            at=@At(value="INVOKE",target="Lnet/minecraft/world/level/levelgen/NoiseBasedChunkGenerator;createNoiseChunk(Lnet/minecraft/world/level/levelgen/RandomState;Lnet/minecraft/world/level/levelgen/densityfunction/DensityVolume;Lnet/minecraft/util/context/ContextMap;)Lnet/minecraft/world/level/levelgen/NoiseChunk;"),require=1)
    private NoiseChunk freshgenerator$plan(NoiseBasedChunkGenerator generator,RandomState state,DensityVolume volume,ContextMap context,
        Operation<NoiseChunk> original,@Local(argsOnly=true) ChunkAccess chunk,@Local(argsOnly=true) WorldGenRegion region,@Local(argsOnly=true) StructureManager manager) {
        VillageTerrainPlan plan=generator.generatorSettings().unwrapKey().map(k->k.identifier().toString()).orElse("").equals(CaveAccessModel.SETTINGS)
            ? VillageTerrainPlan.create(chunk,region,manager,generator.generatorSettings().value(),state) : VillageTerrainPlan.EMPTY;
        VillageTerrainPlan prev=VillageTerrainPlan.enter(plan);
        try {
            NoiseChunk noise=original.call(generator,state,volume,context);
            if(plan!=VillageTerrainPlan.EMPTY)((VillageNoiseAccess)noise).freshgenerator$villagePlan(plan);
            return noise;
        } finally {
            VillageTerrainPlan.exit(prev);
        }
    }
    @WrapOperation(method="buildTerrain(Lnet/minecraft/world/level/chunk/ChunkAccess;Lnet/minecraft/world/level/levelgen/blending/Blender;Lnet/minecraft/world/level/levelgen/RandomState;Lnet/minecraft/world/level/StructureManager;Lnet/minecraft/server/level/WorldGenRegion;Ljava/util/Set;Lnet/minecraft/world/level/levelgen/NoiseSettings;)Lnet/minecraft/world/level/chunk/ChunkAccess;",
            at=@At(value="INVOKE",target="Lnet/minecraft/world/level/levelgen/ChunkTerrainBuilder;fillChunk(Lnet/minecraft/world/level/chunk/ChunkAccess;Lnet/minecraft/world/level/levelgen/NoiseChunk;Lnet/minecraft/world/level/chunk/CarvingMask;)V"),require=1)
    private void freshgenerator$roof(ChunkTerrainBuilder builder,ChunkAccess chunk,NoiseChunk noise,CarvingMask mask,Operation<Void> original) {
        VillageTerrainPlan plan=((VillageNoiseAccess)noise).freshgenerator$villagePlan();
        if(mask!=null&&plan!=VillageTerrainPlan.EMPTY) {
            mask.applyFilter((x,y,z)->plan.permitsCarving(chunk.getPos().getBlockX(x),y,chunk.getPos().getBlockZ(z)));
        }
        original.call(builder,chunk,noise,mask);
    }
}
