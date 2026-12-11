package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.hydrology.HydroBiomes;
import dev.freshgenerator.hydrology.HydrologyDensity;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** River biomes from the drainage model, land biomes on volcanic islands and coast biomes that follow the real coast
 * when a chunk's biomes are filled (current world only). */
@Mixin(ChunkGenerator.class)
abstract class ChunkGeneratorHydrologyMixin {
    @WrapOperation(method = "doCreateNoiseBiomes", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/chunk/ProtoChunk;fillNoiseBiomesFromNoise(Lnet/minecraft/world/level/chunk/PalettedContainerFactory;Lnet/minecraft/world/level/biome/NoiseBiomeResolver;)V"), require = 1)
    private void freshgenerator$rivers(ProtoChunk chunk, PalettedContainerFactory factory, NoiseBiomeResolver resolver, Operation<Void> original,
                                      @Local(argsOnly = true) RandomState state) {
        if ((Object) this instanceof NoiseBasedChunkGenerator generator) {
            HydroField field = HydrologyDensity.field(state, generator.generatorSettings().value());
            if (field != null) resolver = HydroBiomes.wrap(resolver, field, generator.getBiomeSource(),
                    net.minecraft.core.QuartPos.fromBlock(chunk.getMinY() + chunk.getHeight() - 1),
                    dev.freshgenerator.landform.IslandBiomes.of(state, generator.generatorSettings().value(), generator.getBiomeSource()),
                    dev.freshgenerator.hydrology.CoastBiomes.of(state, generator.generatorSettings().value(), generator.getBiomeSource(), field),
                    dev.freshgenerator.underground.CaveBiomes.of(state, generator.generatorSettings().value(), generator.getBiomeSource(), field));
        }
        original.call(chunk, factory, resolver);
    }
}
