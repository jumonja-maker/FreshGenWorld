package dev.freshgenerator.mixin;

import net.minecraft.core.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Introspection accessor for package-private {@code GradientFunction$ClampedSampler} in flat 2D DAG compilation. */
@Mixin(targets = "net.minecraft.world.level.levelgen.densityfunction.generator.GradientFunction$ClampedSampler")
public interface GradientClampedAccessor {
    @Accessor("axis") Direction.Axis freshgenerator$axis();
    @Accessor("fromCoordinate") int freshgenerator$fromCoordinate();
    @Accessor("minCoordinate") int freshgenerator$minCoordinate();
    @Accessor("maxCoordinate") int freshgenerator$maxCoordinate();
    @Accessor("fromValue") float freshgenerator$fromValue();
    @Accessor("coordinateFactor") float freshgenerator$coordinateFactor();
}
