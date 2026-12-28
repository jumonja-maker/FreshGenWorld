package dev.freshgenerator.landform;

import dev.freshgenerator.mixin.MaterialRuleContextAccessor;
import dev.freshgenerator.mixin.MaterialRuleContextExtAccessor;
import net.minecraft.SharedConstants;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.PositionalRandomFactory;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.Xoroshiro128PlusPlus;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource.XoroshiroPositionalRandomFactory;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunctions;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensitySamplerSet;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.op.CacheFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.RangeChoiceFunction;
import net.minecraft.world.level.levelgen.material.MaterialRuleContext;
import net.minecraft.world.level.levelgen.material.MaterialRules;
import net.minecraft.world.level.levelgen.material.condition.ConditionEvaluator;
import net.minecraft.world.level.levelgen.material.condition.MaterialCondition;
import net.minecraft.world.level.levelgen.material.condition.VerticalGradientCondition;
import net.minecraft.world.level.levelgen.material.rule.MaterialRule;
import net.minecraft.world.level.levelgen.material.rule.OreVeinRule;
import net.minecraft.world.level.levelgen.material.rule.RuleEvaluator;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** Bit-exact compile-time pruning and flattening for per-chunk {@link MaterialRule} evaluation.
 * <p>Eliminates dead biome branches, dead landform/ecotone branches, empty ore veins (which vanilla eagerly sampled
 * over all 16x432x16 blocks for both density and richness on every chunk), and nested sequence dispatch overhead. */
public final class MaterialRuleOptimizer {
    public static final ConditionEvaluator ALWAYS_TRUE = () -> true;
    public static final ConditionEvaluator ALWAYS_FALSE = () -> false;
    public static final RuleEvaluator NEVER_RULE = (x, y, z) -> null;

    private static final Identifier ORE_RANDOM_ID = Identifier.withDefaultNamespace("ore");
    private static final int[] NO_BAND = new int[0];

    private record BandKey(DensityFunction fn, int minY, int maxY) { }
    private static final Map<RandomState, java.util.concurrent.ConcurrentHashMap<BandKey, int[]>> Y_BANDS = new WeakHashMap<>();
    private record LastBands(java.lang.ref.WeakReference<RandomState> state, java.lang.ref.WeakReference<java.util.concurrent.ConcurrentHashMap<BandKey, int[]>> bands) { }
    private static volatile LastBands lastBands;
    public static void clearLast() { lastBands = null; }

    private MaterialRuleOptimizer() { }

    public static ConditionEvaluator foldNot(ConditionEvaluator child) {
        if (child == ALWAYS_TRUE) return ALWAYS_FALSE;
        if (child == ALWAYS_FALSE) return ALWAYS_TRUE;
        return () -> !child.test();
    }

    /** A vertical gradient uses only the first float at a position. Use the same 26.4 generator directly,
     * avoiding a RandomSource wrapper and its Gaussian cache for each block in the transition band. */
    static final class Gradient extends MaterialRuleContext.LazyYCondition {
        private static final VarHandle LO = seedField("seedLo"), HI = seedField("seedHi");
        private final long lo, hi;
        private final int bottom, top;

        private static VarHandle seedField(String name) {
            try {
                var type = XoroshiroPositionalRandomFactory.class;
                return MethodHandles.privateLookupIn(type, MethodHandles.lookup()).findVarHandle(type, name, long.class);
            } catch (ReflectiveOperationException | SecurityException inaccessible) {
                return null;
            }
        }

        static Gradient create(MaterialRuleContext c, int bottom, int top, PositionalRandomFactory factory) {
            // Keep custom RNGs (including subclasses overriding at) and unknown mappings on the vanilla path.
            if (LO == null || HI == null || factory.getClass() != XoroshiroPositionalRandomFactory.class) return null;
            return new Gradient(c, bottom, top, (long) LO.get(factory), (long) HI.get(factory));
        }

        private Gradient(MaterialRuleContext c, int bottom, int top, long lo, long hi) {
            super(c);
            this.bottom = bottom;
            this.top = top;
            this.lo = lo;
            this.hi = hi;
        }

        @SuppressWarnings("deprecation") // Exact coordinate hash used by XoroshiroPositionalRandomFactory.at.
        float firstFloat(int x, int y, int z) {
            var rng = new Xoroshiro128PlusPlus(Mth.getSeed(x, y, z) ^ lo, hi);
            return (rng.nextLong() >>> 40) * 0x1p-24f;
        }

        @Override public boolean test() {
            // Bedrock and deepslate are tested across the whole column. Only the transition
            // needs LazyYCondition's per-position cache. Keep the vanilla lower-bound priority
            // for coincident or inverted anchors, and read the rule context, not tryApply's Y.
            int y = context.blockY();
            if (y <= bottom) return true;
            if (y >= top) return false;
            return super.test();
        }

        @Override protected boolean compute() {
            int y = context.blockY();
            double chance = Mth.map(y, (double) bottom, top, 1.0, 0.0);
            return firstFloat(context.blockX(), y, context.blockZ()) < chance;
        }
    }

    private static ConditionEvaluator compileTest(MaterialCondition condition, MaterialRuleContext c) {
        if (condition instanceof VerticalGradientCondition gradient) {
            var fast = Gradient.create(c, c.resolveAnchorY(gradient.trueAtAndBelow()),
                    c.resolveAnchorY(gradient.falseAtAndAbove()), c.getOrCreateRandomFactory(gradient.randomName()));
            if (fast != null) return fast;
        }
        return condition.compile(c);
    }

    public static RuleEvaluator compileCondition(MaterialCondition ifTrue, MaterialRule thenRun, MaterialRuleContext c) {
        ConditionEvaluator cond = compileTest(ifTrue, c);
        if (cond == ALWAYS_FALSE) return NEVER_RULE;
        RuleEvaluator rule = thenRun.compile(c);
        if (rule == NEVER_RULE) return NEVER_RULE;
        if (cond == ALWAYS_TRUE) return rule;
        return (x, y, z) -> cond.test() ? rule.tryApply(x, y, z) : null;
    }

    public static RuleEvaluator compileSequence(List<MaterialRule> sequence, MaterialRuleContext c) {
        int n = sequence.size();
        if (n == 0) return NEVER_RULE;
        if (n == 1) return sequence.getFirst().compile(c);
        List<RuleEvaluator> live = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            RuleEvaluator r = sequence.get(i).compile(c);
            if (r == NEVER_RULE) continue;
            if (r instanceof FlatSequence fs) {
                for (RuleEvaluator child : fs.rules) live.add(child);
            } else {
                live.add(r);
            }
        }
        int sz = live.size();
        if (sz == 0) return NEVER_RULE;
        if (sz == 1) return live.get(0);
        if (sz == 2) {
            RuleEvaluator r0 = live.get(0), r1 = live.get(1);
            return (x, y, z) -> {
                BlockState b = r0.tryApply(x, y, z);
                return b != null ? b : r1.tryApply(x, y, z);
            };
        }
        if (sz == 3) {
            RuleEvaluator r0 = live.get(0), r1 = live.get(1), r2 = live.get(2);
            return (x, y, z) -> {
                BlockState b = r0.tryApply(x, y, z);
                if (b != null) return b;
                b = r1.tryApply(x, y, z);
                return b != null ? b : r2.tryApply(x, y, z);
            };
        }
        return new FlatSequence(live.toArray(new RuleEvaluator[0]));
    }

    private static final class FlatSequence implements RuleEvaluator {
        final RuleEvaluator[] rules;
        FlatSequence(RuleEvaluator[] rules) { this.rules = rules; }
        @Override public BlockState tryApply(int x, int y, int z) {
            for (RuleEvaluator r : rules) {
                BlockState b = r.tryApply(x, y, z);
                if (b != null) return b;
            }
            return null;
        }
    }

    /** Compiles an {@link OreVeinRule} over only its exact active Y band (aligned to 8 blocks). When no block in the
     * chunk has {@code density > 0} (~95% of chunks), skips sampling {@code richness} altogether and returns
     * {@link #NEVER_RULE} so {@link #compileSequence} drops it completely. Returns {@code null} to fall back to vanilla
     * when debug flags are active or the density function has no Y-only range gate. */
    public static RuleEvaluator compileOreVein(OreVeinRule rule, MaterialRuleContext c) {
        if (!((Object) c instanceof MaterialRuleContextExtAccessor ext) || !((Object) c instanceof MaterialRuleContextAccessor acc)) return null;
        DensityVolume fullVol = ext.freshgenerator$expectedVolume();
        if (fullVol == null || fullVol.stepBlockX() != 1 || fullVol.stepBlockY() != 1 || fullVol.stepBlockZ() != 1) return null;
        RandomState state = acc.freshgenerator$randomState();
        int[] band = activeYBand(state, rule.density(), fullVol.minBlockY(), fullVol.maxBlockY());
        if (band == NO_BAND) return null;
        int yLo = band[0], yHi = band[1]; // exclusive upper bound
        if (yLo >= yHi) return NEVER_RULE;
        // Align band to 8 blocks (matching ore_vein/toggle & mask cell_size_y = 8) while staying inside fullVol.
        int minVolY = fullVol.minBlockY(), maxVolYExcl = fullVol.maxBlockY() + 1;
        int subLo = Math.max(minVolY, yLo & ~7);
        int subHi = Math.min(maxVolYExcl, (yHi + 7) & ~7);
        if (subLo >= subHi) return NEVER_RULE;
        DensityVolume subVol = new DensityVolume(fullVol.sizeX(), subHi - subLo, fullVol.sizeZ(),
                fullVol.minBlockX(), subLo, fullVol.minBlockZ());
        DensitySamplerSet samplers = ext.freshgenerator$densitySamplers();
        DensitySampler.Bound densitySampler = samplers.get(rule.density());
        int sz = subVol.size();
        DensityBuffer densityBuf;
        try (var probe = densitySampler.sampleVolume(subVol)) {
            boolean anyPositive = false;
            for (int i = 0; i < sz; i++) {
                if (probe.get(i) > 0.0f) { anyPositive = true; break; }
            }
            if (!anyPositive) return NEVER_RULE;
            densityBuf = DensityBuffer.createUnpooled(sz);
            for (int i = 0; i < sz; i++) densityBuf.set(i, probe.get(i));
        }
        // Chunk actually has an ore vein: sample richness on the same thin sub-volume (hits toggle cache!).
        DensitySampler.Bound richnessSampler = samplers.get(rule.richness());
        DensityBuffer richnessBuf = DensityBuffer.createUnpooled(sz);
        richnessSampler.sampleVolume(richnessBuf, subVol);
        MaterialRules.DensityGetter gap = c.getDensitiesInChunk(rule.fillerGap(), false);
        PositionalRandomFactory randomFactory = c.getOrCreateRandomFactory(ORE_RANDOM_ID);
        int minX = subVol.minBlockX(), minZ = subVol.minBlockZ();
        int sizeX = subVol.sizeX(), sizeZ = subVol.sizeZ();
        BlockState oreBlock = rule.oreBlock();
        BlockState rawOreBlock = rule.rawOreBlock();
        BlockState fillerBlock = rule.fillerBlock();
        float rawOreChance = rule.rawOreChance();
        return (x, y, z) -> {
            if (y < subLo || y >= subHi) return null;
            int ix = x - minX, iz = z - minZ;
            if ((ix | iz) < 0 || ix >= sizeX || iz >= sizeZ) return null;
            int idx = subVol.indexUnchecked(ix, y - subLo, iz);
            float d = densityBuf.get(idx);
            if (d <= 0.0f) return null;
            RandomSource rng = randomFactory.at(x, y, z);
            if (rng.nextFloat() > d) return null;
            float r = richnessBuf.get(idx);
            if (rng.nextFloat() < r && gap.get() < 0.0f) {
                return rng.nextFloat() < rawOreChance ? rawOreBlock : oreBlock;
            }
            return fillerBlock;
        };
    }

    private static DensityFunction unwrap(DensityFunction fn) {
        for (int guard = 0; guard < 16; guard++) {
            if (fn instanceof DensityFunctions.HolderHolder hh) fn = hh.function().value();
            else if (fn instanceof CacheFunction cf) fn = cf.input();
            else return fn;
        }
        return fn;
    }

    private static int[] activeYBand(RandomState state, DensityFunction fn, int minY, int maxY) {
        BandKey key = new BandKey(fn, minY, maxY);
        java.util.concurrent.ConcurrentHashMap<BandKey, int[]> byKey = null;
        LastBands l = lastBands;
        if (l != null && l.state.get() == state) byKey = l.bands.get();
        if (byKey == null) {
            synchronized (Y_BANDS) {
                byKey = Y_BANDS.computeIfAbsent(state, k -> new java.util.concurrent.ConcurrentHashMap<>());
            }
            lastBands = new LastBands(new java.lang.ref.WeakReference<>(state), new java.lang.ref.WeakReference<>(byKey));
        }
        int[] hit = byKey.get(key);
        if (hit != null) return hit;
        int[] res = computeActiveYBand(state, fn, minY, maxY);
        int[] prior = byKey.putIfAbsent(key, res);
        return prior != null ? prior : res;
    }

    private static int[] computeActiveYBand(RandomState state, DensityFunction fn, int minY, int maxY) {
        DensityFunction u = unwrap(fn);
        if (!(u instanceof RangeChoiceFunction rc)) return NO_BAND;
        if (rc.input().domainAxes() != DensityFunction.AXIS_Y) return NO_BAND;
        if (rc.whenOutOfRange().range().max() > 0.0f) return NO_BAND;
        DensitySampler inputSampler = state.getSampler(rc.input());
        SamplerContext ctx = SamplerContext.builder().build();
        float lo = rc.minInclusive(), hi = rc.maxExclusive();
        int first = Integer.MAX_VALUE, last = Integer.MIN_VALUE;
        for (int y = minY; y <= maxY; y++) {
            float v = inputSampler.sampleValue(ctx, 0, y, 0);
            if (v >= lo && v < hi) {
                if (y < first) first = y;
                if (y > last) last = y;
            }
        }
        return first > last ? new int[]{0, 0} : new int[]{first, last + 1};
    }
}
