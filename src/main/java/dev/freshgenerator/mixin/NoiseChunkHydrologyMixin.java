package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.hydrology.HydroAquifer;
import dev.freshgenerator.hydrology.HydrologyDensity;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.PositionalRandomFactory;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.densityfunction.DensitySamplerSet;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Rivers and lakes of the drainage model enter the native noise fill at their own levels before findColumnMaxYs
 * (current world only). */
@Mixin(NoiseChunk.class)
abstract class NoiseChunkHydrologyMixin {
    @WrapOperation(method = "<init>", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/Aquifer$Config;create(Lnet/minecraft/world/level/levelgen/densityfunction/DensitySamplerSet;Lnet/minecraft/world/level/levelgen/PositionalRandomFactory;Lnet/minecraft/world/level/levelgen/densityfunction/DensityVolume;Lnet/minecraft/world/level/levelgen/Aquifer$FluidPicker;)Lnet/minecraft/world/level/levelgen/Aquifer;"), require = 1)
    private Aquifer freshgenerator$surfaceWater(Aquifer.Config config, DensitySamplerSet samplers, PositionalRandomFactory random,
                                                DensityVolume volume, Aquifer.FluidPicker picker, Operation<Aquifer> original,
                                                @Local(argsOnly = true) RandomState state, @Local(argsOnly = true) ContextMap context) {
        Aquifer aquifer = original.call(config, samplers, random, volume, picker);
        NoiseGeneratorSettings settings = HydroAquifer.activeSettings();
        if (settings == null) return aquifer;
        HydroField field = HydrologyDensity.field(state, settings);
        if (field == null) return aquifer;
        var landforms = dev.freshgenerator.landform.LandformDensity.world(state, settings);
        Beardifier beard = context.get(Beardifier.CONTEXT_KEY);
        Blender blender = context.get(Blender.CONTEXT_KEY);
        boolean clean = (beard == null || beard == Beardifier.EMPTY) && (blender == null || blender.isEmpty());
        boolean fluidDefault = settings.defaultFluid().isAir() || !settings.defaultFluid().getFluidState().isEmpty();
        return new HydroAquifer(aquifer, field, landforms, dev.freshgenerator.landform.CaveRoomDensity.model(state, settings),
                settings.noiseSettings().minY() + 10, dev.freshgenerator.underground.UnderLayers.of(state.seed(), landforms))
                .halls(dev.freshgenerator.landform.CaveHallDensity.model(state, settings))
                .chunkContext(clean, settings.seaLevel(), fluidDefault, dev.freshgenerator.hydrology.FastChunkFill.preliminaryMatches(settings));
    }
}
