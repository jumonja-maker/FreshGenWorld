package dev.freshgenerator.mixin;

import dev.freshgenerator.hydrology.HydrologyDensity;
import dev.freshgenerator.underground.CaveVoids;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.material.rule.MaterialRule;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;

/** The voids of each chunk of the current world as its noise left them (CaveVoids), at the start of its surface step,
 * kept with the chunk: the cave lakes that cross the borders of chunks are decided from them. */
@Mixin(NoiseBasedChunkGenerator.class)
abstract class CaveVoidsMixin {
    @Inject(method = "buildSurface", at = @At("HEAD"), require = 1)
    private void freshgenerator$caveVoids(ChunkAccess chunk, NoiseChunk noise, RandomState state, BiomeManager biomes,
                                          Set<Holder<Biome>> possible, MaterialRule rule, CallbackInfo ci) {
        var field = HydrologyDensity.field(state, ((NoiseBasedChunkGenerator) (Object) this).generatorSettings().value());
        if (field != null) CaveVoids.capture(chunk);
    }
}
