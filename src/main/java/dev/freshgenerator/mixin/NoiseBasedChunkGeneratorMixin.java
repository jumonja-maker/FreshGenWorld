package dev.freshgenerator.mixin;

import dev.freshgenerator.hydrology.FastChunkFill;
import dev.freshgenerator.hydrology.HydroAquifer;
import dev.freshgenerator.hydrology.HydrologyDensity;
import dev.freshgenerator.village.VillageNoiseAccess;
import dev.freshgenerator.village.VillageTerrainPlan;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import org.apache.commons.lang3.mutable.MutableObject;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.OptionalInt;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Bit-exact sky-clipped chunk fill ({@code doFill}) and cached banded height queries ({@code getBaseHeight} /
 * {@code iterateNoiseColumn}) for FreshGenerator worlds. Leaves vanilla worlds, villages, blended chunks, and
 * structure-beardified chunks completely untouched. */
@Mixin(NoiseBasedChunkGenerator.class)
abstract class NoiseBasedChunkGeneratorMixin {
    @Shadow @Final private Holder<NoiseGeneratorSettings> settings;
    @Shadow @Final private Supplier<Aquifer.FluidPicker> globalFluidPicker;

    @Inject(method = "doFill", at = @At("HEAD"), cancellable = true)
    private void freshgenerator$fastDoFill(NoiseChunk noiseChunk, ChunkAccess chunk, CallbackInfo ci) {
        if (SharedConstants.DEBUG_AQUIFERS) return;
        if (!(noiseChunk.aquifer() instanceof HydroAquifer ha) || !ha.canSkyClip()) return;
        if (((VillageNoiseAccess) noiseChunk).freshgenerator$villagePlan() != VillageTerrainPlan.EMPTY) return;
        NoiseGeneratorSettings s = this.settings.value();
        if (!FastChunkFill.canSkyClip(s)) return;
        FastChunkFill.doFill(noiseChunk, ha, chunk, s);
        ci.cancel();
    }

    @Inject(method = "getBaseHeight", at = @At("HEAD"), cancellable = true)
    private void freshgenerator$cacheBaseHeightHead(int x, int z, Heightmap.Types type, LevelHeightAccessor level,
                                                    RandomState state, CallbackInfoReturnable<Integer> cir) {
        NoiseGeneratorSettings s = this.settings.value();
        if (HydrologyDensity.field(state, s) == null) return;
        FastChunkFill.HeightCache cache = FastChunkFill.heightCache(state, s);
        if (cache == null) return;
        int hit = cache.get(x, z, type.ordinal(), level.getMinY(), level.getHeight());
        if (hit != Integer.MIN_VALUE) cir.setReturnValue(hit);
    }

    @Inject(method = "getBaseHeight", at = @At("RETURN"))
    private void freshgenerator$cacheBaseHeightReturn(int x, int z, Heightmap.Types type, LevelHeightAccessor level,
                                                      RandomState state, CallbackInfoReturnable<Integer> cir) {
        NoiseGeneratorSettings s = this.settings.value();
        if (HydrologyDensity.field(state, s) == null) return;
        FastChunkFill.HeightCache cache = FastChunkFill.heightCache(state, s);
        if (cache == null) return;
        cache.put(x, z, type.ordinal(), level.getMinY(), level.getHeight(), cir.getReturnValueI());
    }

    @Inject(method = "iterateNoiseColumn", at = @At("HEAD"), cancellable = true)
    private void freshgenerator$bandedIterateColumn(LevelHeightAccessor level, RandomState state, int x, int z,
                                                    MutableObject<NoiseColumn> column, Predicate<BlockState> predicate,
                                                    CallbackInfoReturnable<OptionalInt> cir) {
        if (column != null || predicate == null || predicate.test(Blocks.AIR.defaultBlockState())) return;
        NoiseGeneratorSettings s = this.settings.value();
        if (!FastChunkFill.canSkyClip(s) || HydrologyDensity.field(state, s) == null) return;
        NoiseSettings clamped = s.noiseSettings().clampToHeightAccessor(level);
        if (clamped.height() <= 0) {
            cir.setReturnValue(OptionalInt.empty());
            return;
        }
        DensityVolume fullVol = new DensityVolume(1, clamped.height(), 1, x, clamped.minY(), z);
        try (NoiseChunk noiseChunk = new NoiseChunk(state, null, s, this.globalFluidPicker.get(), Blender.empty(), fullVol)) {
            if (noiseChunk.aquifer() instanceof HydroAquifer ha) {
                cir.setReturnValue(FastChunkFill.bandedHeight(noiseChunk, ha, s, x, z,
                        clamped.minY(), clamped.minY() + clamped.height(), predicate));
            }
        }
    }
}
