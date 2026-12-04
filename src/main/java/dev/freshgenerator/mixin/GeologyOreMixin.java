package dev.freshgenerator.mixin;

import dev.freshgenerator.underground.GeologyOres;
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

    @Inject(method = "placeWithBiomeCheck", at = @At("HEAD"), cancellable = true, require = 1)
    private void freshgenerator$geologyOres(PlacedFeature feature, RandomSource random, BlockPos origin, CallbackInfoReturnable<Boolean> cir) {
        if (GeologyOres.replacedHere(level, generator, feature)) cir.setReturnValue(false);
    }
}
