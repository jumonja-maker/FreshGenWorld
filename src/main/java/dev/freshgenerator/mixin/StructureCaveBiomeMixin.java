package dev.freshgenerator.mixin;

import dev.freshgenerator.underground.CaveBiomes;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Predicate;

/** The structure checks of the current world see the cave biomes the chunks store (CaveBiomes, docs/underworld-ocean-1.0.md
 * section 3). The biome of a structure start is read from the source (Structure.GenerationContext.isValidBiome): the
 * native table put deep dark in its own places, the cave layer of the chunks in the quiet regions - an ancient city
 * stood in the native deep dark with the biome of the land round it, the tight passages of the deep dark had no city.
 * Now a city starts where the chunks will store deep dark, trial chambers keep out of it, and /locate and explorer maps
 * ask the same. Surface structures read the surface, where the layer keeps the source's biome. */
@Mixin(Structure.GenerationContext.class)
abstract class StructureCaveBiomeMixin {
    @Shadow @Final @Mutable private NoiseBiomeResolver noiseBiomeResolver;

    @Inject(method = "<init>(Lnet/minecraft/core/HolderGetter$Provider;Lnet/minecraft/world/level/chunk/ChunkGenerator;Lnet/minecraft/world/level/biome/BiomeSource;Lnet/minecraft/world/level/biome/Climate$Sampler;Lnet/minecraft/world/level/biome/NoiseBiomeResolver;Lnet/minecraft/world/level/levelgen/RandomState;Lnet/minecraft/world/level/levelgen/structure/templatesystem/StructureTemplateManager;Lnet/minecraft/world/level/levelgen/WorldgenRandom;JLnet/minecraft/world/level/ChunkPos;Lnet/minecraft/world/level/LevelHeightAccessor;Ljava/util/function/Predicate;)V",
            at = @At("RETURN"), require = 1)
    private void freshgenerator$caveBiomes(HolderGetter.Provider access, ChunkGenerator generator, BiomeSource source, Climate.Sampler sampler,
                                           NoiseBiomeResolver resolver, RandomState state, StructureTemplateManager templates, WorldgenRandom random,
                                           long seed, ChunkPos pos, LevelHeightAccessor height, Predicate<Holder<Biome>> valid, CallbackInfo ci) {
        NoiseBiomeResolver caves = CaveBiomes.structureResolver(resolver, generator, source, state);
        if (caves != null) noiseBiomeResolver = caves;
    }
}
