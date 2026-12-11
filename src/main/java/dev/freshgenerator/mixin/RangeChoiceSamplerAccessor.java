package dev.freshgenerator.mixin;

import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Introspection accessor for package-private {@code RangeChoiceFunction$Sampler} in flat 2D DAG compilation. */
@Mixin(targets = "net.minecraft.world.level.levelgen.densityfunction.op.RangeChoiceFunction$Sampler")
public interface RangeChoiceSamplerAccessor {
    @Accessor("input") DensitySampler freshgenerator$input();
    @Accessor("minInclusive") float freshgenerator$minInclusive();
    @Accessor("maxExclusive") float freshgenerator$maxExclusive();
    @Accessor("whenInRange") DensitySampler freshgenerator$whenInRange();
    @Accessor("whenOutOfRange") DensitySampler freshgenerator$whenOutOfRange();
}
