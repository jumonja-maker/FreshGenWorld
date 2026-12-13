package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.hydrology.FastChunkFill;
import dev.freshgenerator.hydrology.HydroAquifer;
import dev.freshgenerator.hydrology.HydrologyDensity;
import dev.freshgenerator.hydrology.RiverBeardifier;
import dev.freshgenerator.underground.CaveVoids;
import dev.freshgenerator.village.VillageTerrainPlan;
import net.minecraft.core.Holder;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;

/** Captures cave voids of each chunk after terrain fill, and scopes NoiseGeneratorSettings + RiverBeardifier into
 * NoiseChunk creation in MC 26.4. */
@Mixin(NoiseBasedChunkGenerator.class)
abstract class CaveVoidsMixin implements FastChunkFill.FluidPickerAccess {
    @Shadow @Final private Holder<NoiseGeneratorSettings> settings;
    @Shadow @Final private java.util.function.Supplier<Aquifer.FluidPicker> globalFluidPicker;

    @Override public Aquifer.FluidPicker freshgenerator$fluidPicker() { return this.globalFluidPicker.get(); }

    @Inject(method = "buildTerrain(Lnet/minecraft/world/level/chunk/ChunkAccess;Lnet/minecraft/world/level/levelgen/blending/Blender;Lnet/minecraft/world/level/levelgen/RandomState;Lnet/minecraft/world/level/StructureManager;Lnet/minecraft/server/level/WorldGenRegion;Ljava/util/Set;Lnet/minecraft/world/level/levelgen/NoiseSettings;)Lnet/minecraft/world/level/chunk/ChunkAccess;",
            at = @At("RETURN"), require = 1)
    private void freshgenerator$caveVoids(ChunkAccess chunk, Blender blender, RandomState state, StructureManager structures,
                                          WorldGenRegion region, Set<Holder<Biome>> possible, NoiseSettings noiseSettings,
                                          CallbackInfoReturnable<ChunkAccess> cir) {
        var field = HydrologyDensity.field(state, this.settings.value());
        if (field != null) CaveVoids.capture(chunk);
    }

    @WrapMethod(method = "createNoiseChunk")
    private NoiseChunk freshgenerator$hydroNoiseChunk(RandomState state, DensityVolume volume, ContextMap context, Operation<NoiseChunk> original) {
        NoiseGeneratorSettings s = this.settings.value();
        Beardifier beard = context != ContextMap.EMPTY && context.has(Beardifier.CONTEXT_KEY) ? context.get(Beardifier.CONTEXT_KEY) : null;
        Blender blender = context != ContextMap.EMPTY && context.has(Blender.CONTEXT_KEY) ? context.get(Blender.CONTEXT_KEY) : null;
        boolean hasBeard = beard != null && beard != Beardifier.EMPTY;
        boolean hasBlender = blender != null && !blender.isEmpty();
        HydroField field = HydrologyDensity.field(state, s);
        if (hasBeard && field != null) {
            ContextMap.Builder b = ContextMap.builder().set(Beardifier.CONTEXT_KEY, new RiverBeardifier(beard, field));
            if (context.has(Blender.CONTEXT_KEY)) b.set(Blender.CONTEXT_KEY, blender);
            if (context.has(Blender.ALPHA_KEY)) b.set(Blender.ALPHA_KEY, context.get(Blender.ALPHA_KEY));
            if (context.has(Blender.OFFSET_KEY)) b.set(Blender.OFFSET_KEY, context.get(Blender.OFFSET_KEY));
            context = b.build();
        }
        if (!hasBeard && !hasBlender && field != null && VillageTerrainPlan.current() == VillageTerrainPlan.EMPTY) {
            int clippedTop = FastChunkFill.maxNonAirY(state, s, field, this.globalFluidPicker.get(), volume);
            if (clippedTop < volume.maxBlockY() + 1) {
                volume = new DensityVolume(volume.sizeX(), clippedTop - volume.minBlockY(), volume.sizeZ(),
                        volume.minBlockX(), volume.minBlockY(), volume.minBlockZ());
            }
        }
        NoiseGeneratorSettings prev = HydroAquifer.enterSettings(s);
        try {
            return original.call(state, volume, context);
        } finally {
            HydroAquifer.exitSettings(prev);
        }
    }
}
