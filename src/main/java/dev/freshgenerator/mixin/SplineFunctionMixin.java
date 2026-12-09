package dev.freshgenerator.mixin;

import dev.freshgenerator.landform.FastSpline;
import net.minecraft.util.CubicSpline;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.op.SplineFunction;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Compiles {@link SplineFunction} into bit-exact allocation-free evaluators ({@link FastSpline}). */
@Mixin(SplineFunction.class)
public abstract class SplineFunctionMixin {
    @Shadow @Final private CubicSpline<SplineFunction.Coordinate> spline;

    @Inject(method = "compileSampler", at = @At("HEAD"), cancellable = true)
    private void freshgenerator$fastSpline(DensityFunction.CompileContext context, CallbackInfoReturnable<DensitySampler> cir) {
        DensitySampler fast = FastSpline.compile(context, spline);
        if (fast != null) cir.setReturnValue(fast);
    }
}
