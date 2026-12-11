package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.freshgenerator.underground.GeologyOres;
import dev.freshgenerator.underground.IceSprings;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.placement.FeaturePlacer;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The native coal, iron, copper, gold and diamond placements stay off while the current world is decorated: its ores
 * follow the geology (GeologyOres). Other worlds, commands and every other placement keep the native rule. The chunk
 * decoration of 26.3 places each feature through FeaturePlacer.placeWithBiomeCheck. */
@Mixin(FeaturePlacer.class)
abstract class GeologyOreMixin {
    @Shadow @Final private WorldGenLevel level;
    @Shadow @Final private ChunkGenerator generator;

    @WrapOperation(method = "place(Lnet/minecraft/world/level/levelgen/placement/PlacedFeature;Lnet/minecraft/util/RandomSource;Lnet/minecraft/core/BlockPos;Z)Z",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/feature/Feature;place(Lnet/minecraft/world/level/WorldGenLevel;Lnet/minecraft/world/level/chunk/ChunkGenerator;Lnet/minecraft/util/RandomSource;Lnet/minecraft/core/BlockPos;)Z"),
            require = 2)
    private boolean freshgenerator$iceSprings(Feature feature, WorldGenLevel region, ChunkGenerator gen, RandomSource random,
                                              BlockPos at, Operation<Boolean> original, PlacedFeature placed,
                                              RandomSource seed, BlockPos chunkOrigin, boolean biomeCheck) {
        if (biomeCheck && IceSprings.blocked(feature, placed, gen, region, at)) return false;
        return original.call(feature, region, gen, random, at);
    }

    @Inject(method = "placeWithBiomeCheck", at = @At("HEAD"), cancellable = true, require = 1)
    private void freshgenerator$geologyOres(PlacedFeature feature, RandomSource random, BlockPos origin, CallbackInfoReturnable<Boolean> cir) {
        if (GeologyOres.replacedHere(level, generator, feature)) cir.setReturnValue(false);
    }
}
