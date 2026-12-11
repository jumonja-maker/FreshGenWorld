package dev.freshgenerator.mixin;

import dev.freshgenerator.landform.CaveHallDensity;
import dev.freshgenerator.underground.FreshWorld;
import net.minecraft.core.HolderGetter;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Carry the source of this exact state before any consumer can obtain it. A second dimension or
 * a renderer may own another state with the same numeric seed and a different source. */
@Mixin(RandomState.class)
abstract class RandomStateFrostMixin implements CaveHallDensity.FrostSource {
    @Unique private volatile NoiseBasedChunkGenerator freshgenerator$frostGenerator;

    @Override public NoiseBasedChunkGenerator freshgenerator$frostGenerator() {
        return freshgenerator$frostGenerator;
    }

    @Inject(method = "createForGenerator", at = @At("RETURN"))
    private static void freshgenerator$bindFrost(HolderGetter<NormalNoise> noises, long seed, ChunkGenerator generator,
                                                 LevelHeightAccessor height, CallbackInfoReturnable<RandomState> result) {
        if (FreshWorld.is(generator))
            ((RandomStateFrostMixin)(Object)result.getReturnValue()).freshgenerator$frostGenerator = (NoiseBasedChunkGenerator)generator;
    }
}
