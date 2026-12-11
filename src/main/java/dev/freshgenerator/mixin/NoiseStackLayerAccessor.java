package dev.freshgenerator.mixin;

import net.minecraft.world.level.levelgen.synth.Noise;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Exposes fields of protected {@code NoiseStack$Layer} for bit-exact 2D Perlin slice precomputation. */
@Mixin(targets = "net.minecraft.world.level.levelgen.synth.NoiseStack$Layer")
public interface NoiseStackLayerAccessor {
    @Accessor("noise") Noise freshgenerator$noise();
    @Accessor("frequency") double freshgenerator$frequency();
    @Accessor("amplitude") float freshgenerator$amplitude();
}
