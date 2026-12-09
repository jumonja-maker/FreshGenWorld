package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.freshgenerator.hydrology.VanillaDensityCompiler;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunctionCompiler;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DfRewriteRule;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import java.util.concurrent.locks.ReentrantLock;

/** Tracks the active world's {@link DensityFunctionCompiler} during compilation so external cache rewriters
 * (Distant Horizons' {@code RoughSurfaceDensitySampler}) compile FreshGenerator's long-range nodes into O(1)
 * {@link VanillaDensityCompiler.PreparedLeaf} nodes backed by the world's own vanilla {@code PreparedCache} graph. */
@Mixin(DensityFunctionCompiler.class)
abstract class DensityFunctionCompilerMixin implements VanillaDensityCompiler {
    @Shadow @Final private ReentrantLock compileLock;
    @Shadow @Final private DfRewriteRule optimizerRule;
    @Shadow @Final private DensityFunction.CompileContext context;

    @WrapMethod(method = "optimizeAndCompile")
    private DensitySampler freshgenerator$trackActive(DensityFunction function, Operation<DensitySampler> original) {
        VanillaDensityCompiler prev = VanillaDensityCompiler.enter(this);
        try {
            return original.call(function);
        } finally {
            VanillaDensityCompiler.leave(prev);
        }
    }

    @Override public DensityFunction freshgenerator$prepareLeaf(DensityFunction function) {
        this.compileLock.lock();
        try {
            DensityFunction optimized = this.optimizerRule.rewrite(function);
            DensitySampler sampler = optimized.compileSampler(this.context);
            return new VanillaDensityCompiler.PreparedLeaf(optimized.range(), optimized.domainAxes(), sampler);
        } finally {
            this.compileLock.unlock();
        }
    }
}
