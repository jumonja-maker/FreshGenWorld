package dev.freshgenerator.hydrology;

import com.mojang.serialization.MapCodec;
import net.minecraft.util.Interval;
import net.minecraft.world.level.levelgen.densityfunction.*;

/** Bridge to the active world's vanilla {@link DensityFunctionCompiler} for external cache rewriters (Distant Horizons'
 * {@code RoughSurfaceDensitySampler$DhCacheGraph}).
 * <p>Distant Horizons rewrites every {@code CacheFunction} into a {@code DhPreparedDensity} whose sampler requires a
 * DH-private {@code SamplerContext} field (crashing our long-range models' private contexts and worker threads), then
 * runs unmemoized {@code DfRewriteRule.SLICE_UNIFORM_AXES} and {@code BinaryFunction.compileSampler} ({@code range()})
 * over the rewritten graph (which expand any raw {@code CacheFunction} DAG exponentially into OOM/hang).
 * <p>Compiling each long-range FreshGenerator node through the active world's {@link DensityFunctionCompiler} right
 * when DH's rewriter reaches it produces an O(1) {@link PreparedLeaf} with precomputed {@code range},
 * {@code domainAxes} and compiled vanilla {@code DensitySampler} — reusing the world's {@code PreparedCache} instances
 * and single shared models with zero NPE, zero OOM and zero duplicate drainage models. */
public interface VanillaDensityCompiler {
    DensityFunction freshgenerator$prepareLeaf(DensityFunction function);

    ThreadLocal<VanillaDensityCompiler> ACTIVE = new ThreadLocal<>();

    static VanillaDensityCompiler enter(VanillaDensityCompiler compiler) {
        VanillaDensityCompiler prev = ACTIVE.get();
        ACTIVE.set(compiler);
        return prev;
    }

    static void leave(VanillaDensityCompiler prev) {
        if (prev == null) ACTIVE.remove();
        else ACTIVE.set(prev);
    }

    static boolean isExternalCacheRule(DfRewriteRule rule) {
        return rule.getClass().getName().startsWith("com.seibel.distanthorizons.");
    }

    /** Returns an opaque leaf wrapping {@code node} when {@code rule} is an external per-context cache rewriter
     * (Distant Horizons), or {@code null} for all normal / vanilla rewrite rules. */
    static DensityFunction freezeForExternal(DensityFunction node, DfRewriteRule rule) {
        if (!isExternalCacheRule(rule)) return null;
        VanillaDensityCompiler active = ACTIVE.get();
        return active != null ? active.freshgenerator$prepareLeaf(node) : new DeferredLeaf(node);
    }

    /** O(1) precompiled leaf barrier (mirrors MC's PreparedCache): stops DH's rewriter, SLICE_UNIFORM_AXES and
     * recursive range() walks immediately, returning the world's clean compiled vanilla sampler. */
    record PreparedLeaf(Interval range, int domainAxes, DensitySampler sampler) implements DensityFunction {
        @Override public DensitySampler compileSampler(CompileContext context) { return sampler; }
        @Override public DensityFunction rewriteChildren(DfRewriteRule rule) { return this; }
        @Override public MapCodec<? extends DensityFunction> codec() { throw new UnsupportedOperationException(); }
    }

    /** Fallback leaf when called outside a live DensityFunctionCompiler (unit tests). */
    record DeferredLeaf(DensityFunction inner) implements DensityFunction {
        @Override public DensitySampler compileSampler(CompileContext context) { return inner.compileSampler(context); }
        @Override public DensityFunction rewriteChildren(DfRewriteRule rule) { return this; }
        @Override public Interval range() { return inner.range(); }
        @Override public int domainAxes() { return inner.domainAxes(); }
        @Override public MapCodec<? extends DensityFunction> codec() { throw new UnsupportedOperationException(); }
    }
}
