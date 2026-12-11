package dev.freshgenerator.mixin;

import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.op.RoundFunction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Introspection accessor for package-private {@code RoundFunction$Sampler} in flat 2D DAG compilation. */
@Mixin(targets = "net.minecraft.world.level.levelgen.densityfunction.op.RoundFunction$Sampler")
public interface RoundSamplerAccessor {
    @Accessor("type") RoundFunction.Type freshgenerator$type();
    @Accessor("input") DensitySampler freshgenerator$input();
    @Accessor("multiple") DensitySampler freshgenerator$multiple();
}
