package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.freshgenerator.climate.FreshDensityRewriter;
import dev.freshgenerator.core.tree.FreshWorldConfig;
import dev.freshgenerator.hydrology.VanillaDensityCompiler;
import dev.freshgenerator.underground.FreshWorldSettings;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunctionCompiler;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DfRewriteRule;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import java.util.concurrent.locks.ReentrantLock;

/**
 * Tracks the active world's {@link DensityFunctionCompiler} during compilation (for Distant Horizons)
 * and, when a world has non-default {@link FreshWorldConfig} terrain/climate settings, applies a single
 * memoized {@link FreshDensityRewriter} under {@code compileLock}. On default "Задумано" worlds,
 * {@code freshgenerator$rewriter()} returns {@code null} and zero extra work is performed.
 */
@Mixin(DensityFunctionCompiler.class)
abstract class DensityFunctionCompilerMixin implements VanillaDensityCompiler {
    @Shadow @Final private ReentrantLock compileLock;
    @Shadow @Final private DfRewriteRule optimizerRule;
    @Shadow @Final private DensityFunction.CompileContext context;

    @Unique private FreshDensityRewriter freshgenerator$worldRewriter;
    @Unique private boolean freshgenerator$rewriterChecked;

    @Unique
    private FreshDensityRewriter freshgenerator$rewriter() {
        if (!this.freshgenerator$rewriterChecked) {
            FreshWorldConfig cfg = this.context instanceof CompileSeedAccessor acc
                    ? FreshWorldSettings.of(acc.freshgenerator$state())
                    : FreshWorldConfig.INTENDED;
            if (cfg.hasDensityGraphOverrides()) {
                this.freshgenerator$worldRewriter = new FreshDensityRewriter(cfg);
            }
            this.freshgenerator$rewriterChecked = true;
        }
        return this.freshgenerator$worldRewriter;
    }

    @WrapMethod(method = "optimizeAndCompile")
    private DensitySampler freshgenerator$trackActive(DensityFunction function, Operation<DensitySampler> original) {
        VanillaDensityCompiler prev = VanillaDensityCompiler.enter(this);
        try {
            DensityFunction target = function;
            this.compileLock.lock();
            try {
                FreshDensityRewriter rw = freshgenerator$rewriter();
                if (rw != null) target = rw.rewrite(function);
            } finally {
                this.compileLock.unlock();
            }
            return original.call(target);
        } finally {
            VanillaDensityCompiler.leave(prev);
        }
    }

    @Override
    public DensityFunction freshgenerator$prepareLeaf(DensityFunction function) {
        this.compileLock.lock();
        try {
            FreshDensityRewriter rw = freshgenerator$rewriter();
            DensityFunction target = rw != null ? rw.rewrite(function) : function;
            DensityFunction optimized = this.optimizerRule.rewrite(target);
            DensitySampler sampler = optimized.compileSampler(this.context);
            return new VanillaDensityCompiler.PreparedLeaf(optimized.range(), optimized.domainAxes(), sampler);
        } finally {
            this.compileLock.unlock();
        }
    }
}
