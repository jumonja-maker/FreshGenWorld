package dev.freshgenerator.mixin;

import dev.freshgenerator.core.tree.FreshWorldConfig;
import dev.freshgenerator.landform.CaveHallDensity;
import dev.freshgenerator.underground.FreshWorld;
import dev.freshgenerator.underground.FreshWorldSettings;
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

/** Carry the source and per-world configuration of this exact state before any consumer can obtain it. */
@Mixin(RandomState.class)
abstract class RandomStateFrostMixin implements CaveHallDensity.FrostSource, CaveHallDensity.StateHolder, FreshWorldSettings.StateHolder {
    @Unique private volatile NoiseBasedChunkGenerator freshgenerator$frostGenerator;
    @Unique private volatile FreshWorldConfig freshgenerator$worldConfig = FreshWorldConfig.INTENDED;
    @Unique private CaveHallDensity.Model freshgenerator$hallModel;
    @Unique private volatile boolean freshgenerator$hallModelResolved;

    @Override public NoiseBasedChunkGenerator freshgenerator$frostGenerator() {
        return freshgenerator$frostGenerator;
    }

    @Override public boolean freshgenerator$hasHallModel() {
        return freshgenerator$hallModelResolved;
    }

    @Override public CaveHallDensity.Model freshgenerator$hallModel() {
        return freshgenerator$hallModel;
    }

    @Override public void freshgenerator$setHallModel(CaveHallDensity.Model model) {
        this.freshgenerator$hallModel = model;
        this.freshgenerator$hallModelResolved = true;
    }

    @Override public FreshWorldConfig freshgenerator$worldConfig() {
        return freshgenerator$worldConfig;
    }

    @Override public void freshgenerator$setWorldConfig(FreshWorldConfig config) {
        this.freshgenerator$worldConfig = config == null ? FreshWorldConfig.INTENDED : config;
    }

    @Inject(method = "createForGenerator", at = @At("RETURN"))
    private static void freshgenerator$bindFrost(HolderGetter<NormalNoise> noises, long seed, ChunkGenerator generator,
                                                 LevelHeightAccessor height, CallbackInfoReturnable<RandomState> result) {
        RandomStateFrostMixin self = (RandomStateFrostMixin) (Object) result.getReturnValue();
        self.freshgenerator$worldConfig = FreshWorldSettings.captureForNewRandomState();
        if (FreshWorld.is(generator)) {
            self.freshgenerator$frostGenerator = (NoiseBasedChunkGenerator) generator;
        }
    }
}
