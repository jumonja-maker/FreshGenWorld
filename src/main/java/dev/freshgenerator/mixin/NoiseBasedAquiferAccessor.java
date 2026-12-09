package dev.freshgenerator.mixin;

import net.minecraft.world.level.levelgen.Aquifer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Reads the exact Y threshold above which NoiseBasedAquifer skips sampling and delegates directly to its global fluid picker. */
@Mixin(Aquifer.NoiseBasedAquifer.class)
public interface NoiseBasedAquiferAccessor {
    @Accessor("skipSamplingAboveY")
    int freshgenerator$skipSamplingAboveY();

    @Accessor("globalFluidPicker")
    Aquifer.FluidPicker freshgenerator$globalFluidPicker();
}
