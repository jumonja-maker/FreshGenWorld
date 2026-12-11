package dev.freshgenerator.mixin;

import net.minecraft.world.level.levelgen.synth.GradientNoise;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Exposes immutable permutation table and offsets of {@link GradientNoise} for bit-exact 2D slice compilation. */
@Mixin(GradientNoise.class)
public interface GradientNoiseAccessor {
    @Accessor("perms")
    byte[] freshgenerator$perms();

    @Accessor("offsetX")
    double freshgenerator$offsetX();

    @Accessor("offsetY")
    double freshgenerator$offsetY();

    @Accessor("offsetZ")
    double freshgenerator$offsetZ();
}
