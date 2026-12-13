package dev.freshgenerator.landform;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.freshgenerator.core.Strata;
import dev.freshgenerator.mixin.MaterialRuleContextAccessor;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.material.MaterialRuleContext;
import net.minecraft.world.level.levelgen.material.rule.MaterialRule;
import net.minecraft.world.level.levelgen.material.rule.RuleEvaluator;

import java.util.Optional;

/** The rock strata of steep faces ({@link Strata}; user request 08.12). Wraps the surface rules ({@code over}, StrataCompiler)
 * and runs before the underground ones: the cover of the surface (soil, snow, sand, gravel, the bands of the badlands, the
 * rock of the landforms) stays as it is; the bare stone the surface rules lay on steep and rocky ground (the peaks, the
 * steep faces of the mountain biomes) and the stone under the cover are painted - in the skin of a steep column: from the
 * top of its ground down to two blocks under the lowest ground within SKIN_REACH blocks (the foot of the face beside it).
 * Only the stone under the cover left the mountains grey: their faces are the surface rules' own stone (audit of 4970713a:
 * 0.24% of the rock of a mountain window painted, all of it under the cover). A gentle column (its ground at most SKIN_MIN
 * over that) passes at once: its rock lies under the soil anyway. Deeper rock stays stone, with its ores. Badlands keep
 * their native bands, and ground under the sea (reef slopes, the sea floor) its native rock: red beds and white calcite lay
 * on the slopes of reefs (audit of 4970713a, seed -3397847150348720 X1790..1850 Z1200..1460). {@code terrain}: the carved
 * ground (2-D); {@code temperature}: the zone temperature. The provinces read the landform model (volcanoes, karst) and the
 * ancient massifs of the world. */
public record StrataRule(DensityFunction terrain, DensityFunction temperature, Optional<DensityFunction> moisture, Optional<MaterialRule> over) implements MaterialRule {
    public static final Identifier ID = Identifier.parse("freshgenerator:strata");
    public static final MapCodec<StrataRule> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
            DensityFunction.CODEC.fieldOf("terrain").forGetter(StrataRule::terrain),
            DensityFunction.CODEC.fieldOf("temperature").forGetter(StrataRule::temperature),
            DensityFunction.CODEC.optionalFieldOf("moisture").forGetter(StrataRule::moisture),
            MaterialRule.CODEC.optionalFieldOf("over").forGetter(StrataRule::over)
    ).apply(i, StrataRule::new));
    /** Reach of the foot of a face, the least height of a face over it, and the depth under the foot the skin keeps. */
    static final int SKIN_REACH = 4, SKIN_MIN = 3, SKIN_UNDER = 2;
    /** No strata below this height (the deep rock keeps its native layers), nor in columns whose ground lies under SUBMERGED
     * (the sea floor and the slopes of reefs keep their rock). */
    static final int SKIN_FLOOR = 0;
    static final double SUBMERGED = 61;
    private record LastStrata(long seed, Strata strata) { }
    private static volatile LastStrata lastStrata;
    private static final java.util.Map<Long, Strata> MODELS = java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<>(4, 0.75f, true) {
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<Long, Strata> e) { return size() > 4; }
    });
    static Strata model(long seed) {
        LastStrata l = lastStrata;
        if (l != null && l.seed == seed) return l.strata;
        Strata s = MODELS.computeIfAbsent(seed, Strata::new);
        lastStrata = new LastStrata(seed, s);
        return s;
    }
    public static void clearLast() { lastStrata = null; MODELS.clear(); }

    @Override public MapCodec<StrataRule> codec() { return CODEC; }

    @Override public RuleEvaluator compile(MaterialRuleContext c) {
        var state = ((MaterialRuleContextAccessor) (Object) c).freshgenerator$randomState();
        var here = c.getDensitiesInChunk(terrain, false);
        var zone = c.getDensitiesInChunk(temperature, false);
        var moist = moisture.map(m -> c.getDensitiesInChunk(m, false)).orElse(null);
        var groundSampler = state.getSampler(terrain);
        Strata strata = model(state.seed());
        var craton = dev.freshgenerator.underground.FreshWorld.models(state.seed()).craton();
        LandformDensity.World world = LandformDensity.boundWorld(state);
        RuleEvaluator surface = over.map(r -> r.compile(c)).orElse(null);
        BlockState stone = Blocks.STONE.defaultBlockState();
        return new RuleEvaluator() {
            int lastX = Integer.MIN_VALUE, lastZ = Integer.MIN_VALUE;
            /** Skin of the column: from low up to top (low > top: none), and its province. */
            int low, top, province;
            SamplerContext groundCtx;
            final long[] nodeKey = new long[64];
            final double[] nodeVal = new double[64];
            { java.util.Arrays.fill(nodeKey, Long.MIN_VALUE); }
            double node(int x, int z) {
                int slot = ((x >> 2) & 7) | (((z >> 2) & 7) << 3);
                long key = ((long) x << 32) | (z & 0xffffffffL);
                if (nodeKey[slot] == key) return nodeVal[slot];
                if (groundCtx == null) groundCtx = SamplerContext.builder().enableCaches().build();
                double v = groundSampler.sampleValue(groundCtx, x, 0, z);
                nodeKey[slot] = key; nodeVal[slot] = v;
                return v;
            }
            /** The carved ground at a column, bilinear in the 4-block nodes (the grid the game interpolates it on). */
            double groundAt(int x, int z) {
                int x0 = x & ~3, z0 = z & ~3;
                double tx = (x & 3) * 0.25, tz = (z & 3) * 0.25;
                double a = node(x0, z0), b = node(x0 + 4, z0), d = node(x0, z0 + 4), e = node(x0 + 4, z0 + 4);
                return (a + (b - a) * tx) * (1 - tz) + (d + (e - d) * tx) * tz;
            }
            void enter(int x, int z) {
                lastX = x; lastZ = z; low = 1; top = 0;
                double g = here.get();
                if (!Double.isFinite(g) || g < SUBMERGED) return;
                double foot = Math.min(Math.min(groundAt(x - SKIN_REACH, z), groundAt(x + SKIN_REACH, z)),
                        Math.min(groundAt(x, z - SKIN_REACH), groundAt(x, z + SKIN_REACH)));
                if (g - foot < SKIN_MIN) return;
                // Karst towers (Guilin/Yangshuo) are monolithic grey limestone, not banded lighthouse stripes (iter51,
                // user screenshot seed 5630996342356151296 X115 Z395).
                if (world != null && world.coastForms() != null && world.coastForms().towerRise(x, z) > 0.5) return;
                if (c.getBiome().is(BiomeTags.IS_BADLANDS)) return;
                low = Math.max(SKIN_FLOOR, (int) Math.floor(foot) - SKIN_UNDER);
                top = (int) Math.ceil(g);
                double volcanic = world == null ? 0 : dev.freshgenerator.underground.Geology.volcanicWeight(world, x, z);
                double karst = world == null ? -1 : world.karst(x, z);
                double m = moist == null ? -0.3 : moist.get();
                province = strata.province(Strata.weights(volcanic, craton.weight(x, z), karst, zone.get(), m, g), x, z);
            }
            @Override public BlockState tryApply(int x, int y, int z) {
                if (x != lastX || z != lastZ) enter(x, z);
                BlockState s = surface == null ? null : surface.tryApply(x, y, z);
                if (s != null) return s == stone && y >= low && low <= top ? block(strata.rock(province, x, y, z)) : s;
                if (y < low || y > top) return null;
                return block(strata.rock(province, x, y, z));
            }
        };
    }

    static BlockState block(Strata.Rock r) {
        return switch (r) {
            case STONE -> Blocks.STONE.defaultBlockState();
            case GRANITE -> Blocks.GRANITE.defaultBlockState();
            case DIORITE -> Blocks.DIORITE.defaultBlockState();
            case ANDESITE -> Blocks.ANDESITE.defaultBlockState();
            case TUFF -> Blocks.TUFF.defaultBlockState();
            case CALCITE -> Blocks.CALCITE.defaultBlockState();
            case DEEPSLATE -> Blocks.DEEPSLATE.defaultBlockState();
            case DRIPSTONE -> Blocks.DRIPSTONE_BLOCK.defaultBlockState();
            case BASALT -> Blocks.BASALT.defaultBlockState();
            case SMOOTH_BASALT -> Blocks.SMOOTH_BASALT.defaultBlockState();
            case BLACKSTONE -> Blocks.BLACKSTONE.defaultBlockState();
            case SANDSTONE -> Blocks.SANDSTONE.defaultBlockState();
            case SMOOTH_SANDSTONE -> Blocks.SMOOTH_SANDSTONE.defaultBlockState();
            case RED_SANDSTONE -> Blocks.RED_SANDSTONE.defaultBlockState();
            case TERRACOTTA -> Blocks.TERRACOTTA.defaultBlockState();
            case ORANGE -> Blocks.DYED_TERRACOTTA.pick(DyeColor.ORANGE).defaultBlockState();
            case RED -> Blocks.DYED_TERRACOTTA.pick(DyeColor.RED).defaultBlockState();
            case BROWN -> Blocks.DYED_TERRACOTTA.pick(DyeColor.BROWN).defaultBlockState();
            case YELLOW -> Blocks.DYED_TERRACOTTA.pick(DyeColor.YELLOW).defaultBlockState();
            case WHITE -> Blocks.DYED_TERRACOTTA.pick(DyeColor.WHITE).defaultBlockState();
            case LIGHT_GRAY -> Blocks.DYED_TERRACOTTA.pick(DyeColor.LIGHT_GRAY).defaultBlockState();
        };
    }
}
