package dev.freshgenerator.mixin;

import net.minecraft.world.level.levelgen.synth.Noise;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Introspection accessor for {@code ShiftNoiseFunction$ShiftB$1} noise field in flat 2D DAG compilation. */
@Mixin(targets = "net.minecraft.world.level.levelgen.densityfunction.generator.ShiftNoiseFunction$ShiftB$1")
public interface ShiftBSamplerAccessor {
    @Accessor("val$noise") Noise freshgenerator$noise();
}
