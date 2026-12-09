package com.seibel.distanthorizons.test;

import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DfRewriteRule;

import java.util.function.UnaryOperator;

/** Test double with Distant Horizons' package prefix, mimicking RoughSurfaceDensitySampler$DhCacheGraph's rewrite rule. */
public final class FakeDhRewriteRule implements DfRewriteRule {
    private final UnaryOperator<DensityFunction> op;
    public FakeDhRewriteRule(UnaryOperator<DensityFunction> op) { this.op = op; }
    @Override public DensityFunction rewrite(DensityFunction df) { return op.apply(df); }
}
