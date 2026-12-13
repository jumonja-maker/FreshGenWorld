package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.freshgenerator.hydrology.HydroIce;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.feature.SnowAndFreezeFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Snow and ice of the top layer by the snow line of the world (SnowCover, user request 05.12), not by the temperature of
 * each biome; lake ice decided per water body (HydroIce). Curtains of waterfalls whose lip froze freeze whole
 * (HydroIce.freezeCurtains). */
@Mixin(SnowAndFreezeFeature.class)
abstract class SnowAndFreezeMixin {
    @WrapOperation(method = "place", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/biome/Biome;shouldFreeze(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;Z)Z"), require = 1)
    private boolean freshgenerator$lakeIce(Biome biome, LevelReader reader, BlockPos pos, boolean edges, Operation<Boolean> original,
                                           @Local(argsOnly = true) WorldGenLevel level, @Local(argsOnly = true) ChunkGenerator generator) {
        boolean vanilla = original.call(biome, reader, pos, edges);
        return HydroIce.shouldFreeze(level, generator, pos, dev.freshgenerator.climate.SnowCover.shouldFreeze(
                dev.freshgenerator.climate.SnowCover.of(level.getLevel()), reader, pos, edges, vanilla));
    }

    /** Snow by the snow line; none on hot ground (the crater and the fresh flows of an active volcano). */
    @WrapOperation(method = "place", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/biome/Biome;shouldSnow(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;)Z"), require = 1)
    private boolean freshgenerator$hotGround(Biome biome, LevelReader reader, BlockPos pos, Operation<Boolean> original,
                                             @Local(argsOnly = true) WorldGenLevel level, @Local(argsOnly = true) ChunkGenerator generator) {
        boolean snow = dev.freshgenerator.climate.SnowCover.shouldSnow(dev.freshgenerator.climate.SnowCover.of(level.getLevel()),
                biome, reader, pos, original.call(biome, reader, pos));
        return snow && !dev.freshgenerator.landform.LandformHeat.hot(level.getLevel(), generator, pos);
    }

    @Inject(method = "place", at = @At("RETURN"), require = 1)
    private void freshgenerator$icefalls(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin,
                                         CallbackInfoReturnable<Boolean> cir) {
        HydroIce.freezeCurtains(level, generator, origin);
        dev.freshgenerator.climate.SnowCover.modulateCanopySnow(level, generator, origin);
    }
}
