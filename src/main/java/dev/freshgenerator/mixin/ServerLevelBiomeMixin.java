package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.freshgenerator.hydrology.HydroIce;
import dev.freshgenerator.hydrology.WorldBiomes;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.RandomState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Current world only: the level's fallback biome resolver for unloaded chunks is a caching one (WorldBiomes: one spare
 * instance is reused by the next lookup; explorer maps no longer stall the server thread), in-game freezing keeps a lake
 * decided open at generation open (HydroIce.keepsFreezing), and snowfall leaves the hot ground of active volcanoes bare
 * (LandformHeat.hotInGame: from built landform cells only). Snowfall, freezing and the precipitation of cauldrons follow
 * the snow line of the world (SnowCover, user request 05.12), as generation did. */
@Mixin(ServerLevel.class)
abstract class ServerLevelBiomeMixin {
    @WrapOperation(method = "<init>", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/biome/BiomeSource;createUncachedResolver(Lnet/minecraft/world/level/levelgen/RandomState;)Lnet/minecraft/world/level/biome/NoiseBiomeResolver;"), require = 1)
    private NoiseBiomeResolver freshgenerator$cachedFallback(BiomeSource source, RandomState state, Operation<NoiseBiomeResolver> original,
                                                       @Local(argsOnly = true) LevelStem stem) {
        return WorldBiomes.fallback(source, state, stem.generator(), original.call(source, state));
    }

    @WrapOperation(method = "tickPrecipitation", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/biome/Biome;shouldFreeze(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;)Z"), require = 1)
    private boolean freshgenerator$lakeDecision(Biome biome, LevelReader reader, BlockPos pos, Operation<Boolean> original) {
        ServerLevel level = (ServerLevel) (Object) this;
        boolean freeze = dev.freshgenerator.climate.SnowCover.shouldFreeze(dev.freshgenerator.climate.SnowCover.of(level), reader, pos, true,
                original.call(biome, reader, pos));
        return HydroIce.keepsFreezing(level, pos, freeze);
    }

    /** Snowfall in the game leaves the hot ground of an active volcano bare, as generation did. */
    @WrapOperation(method = "tickPrecipitation", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/biome/Biome;shouldSnow(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;)Z"), require = 1)
    private boolean freshgenerator$hotGround(Biome biome, LevelReader reader, BlockPos pos, Operation<Boolean> original) {
        ServerLevel level = (ServerLevel) (Object) this;
        boolean snow = dev.freshgenerator.climate.SnowCover.shouldSnow(dev.freshgenerator.climate.SnowCover.of(level), biome, reader, pos,
                original.call(biome, reader, pos));
        return snow && !dev.freshgenerator.landform.LandformHeat.hotInGame(level, level.getChunkSource().getGenerator(), pos);
    }

    /** Rain or snow over a block (cauldrons fill with water or powder snow) by the snow line. */
    @WrapOperation(method = "tickPrecipitation", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/biome/Biome;getPrecipitationAt(Lnet/minecraft/core/BlockPos;I)Lnet/minecraft/world/level/biome/Biome$Precipitation;"), require = 1)
    private Biome.Precipitation freshgenerator$precipitation(Biome biome, BlockPos pos, int seaLevel, Operation<Biome.Precipitation> original) {
        ServerLevel level = (ServerLevel) (Object) this;
        return dev.freshgenerator.climate.SnowCover.precipitation(dev.freshgenerator.climate.SnowCover.of(level), level,
                biome, pos, original.call(biome, pos, seaLevel));
    }

    /** Natural winter snowfall throughfall beneath open deciduous tree crowns (blocked by spruce boughs and roofs). */
    @Inject(method = "tickPrecipitation", at = @At("RETURN"), require = 1)
    private void freshgenerator$canopyThroughfall(BlockPos pos, CallbackInfo ci) {
        dev.freshgenerator.climate.SnowCover.tickCanopyThroughfall((ServerLevel) (Object) this, pos);
    }
}
