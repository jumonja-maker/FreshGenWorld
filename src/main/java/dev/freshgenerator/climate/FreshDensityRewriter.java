package dev.freshgenerator.climate;

import com.mojang.serialization.MapCodec;
import dev.freshgenerator.core.tree.FreshWorldConfig;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.Interval;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunctions;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.DfRewriteRule;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.op.CacheFunction;

import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Per-compiler {@link DfRewriteRule} applying a world's custom {@link FreshWorldConfig} terrain,
 * flooding, and XYZ climate overrides at sampler compilation time.
 *
 * <p>Never runs when {@link FreshWorldConfig#hasDensityGraphOverrides()} is {@code false}
 * (preset "Задумано"), guaranteeing zero overhead and 100% bit-exactness on default worlds.
 * Memoizes rewritten {@code HolderHolder} nodes as single shared {@link CacheFunction} instances
 * so Minecraft's {@code DensityFunctionCompiler}, {@code Flat2DSamplerCompiler}, {@code HydroModel},
 * {@code CaveBiomes}, {@code ForestWorldMemo}, and Distant Horizons all evaluate one unified cached DAG.
 */
public final class FreshDensityRewriter implements DfRewriteRule {
    /** Marker implemented by compiled runtime wrapper samplers so model extractors ({@code LandformDensity.worldOf},
     * {@code HydrologyDensity}, {@code CoastFormDensity}, {@code CaveHallDensity}, {@code CaveRoomDensity}) unwrap cleanly. */
    public interface UnwrappableSampler extends DensitySampler {
        DensitySampler input();
    }

    private static final String P = "freshgenerator:highlands_v2/";
    private static final String L = P + "landscape/";
    private static final String CL = L + "climate/";

    private static final String ID_CONTINENTS = P + "continents";
    private static final String ID_NATIVE_HEIGHT = L + "native_height";
    private static final String ID_RANGE_SHAPE = L + "range/shape";
    private static final String ID_RANGE_OLD_SCALED = L + "range/old_scaled";
    private static final String ID_MASSIF = L + "massif/massif";
    private static final String ID_FORM_ADJUSTMENT = L + "form_adjustment";
    private static final String ID_UPLIFT = L + "uplift";
    private static final String ID_FOOTHILL = L + "foothill";
    private static final String ID_FOOTHILL_APRON = L + "foothill_apron";
    private static final String ID_ROLLING_RELIEF = L + "rolling_relief";
    private static final String ID_SURFACE_DETAIL_QUIET = L + "surface_detail_quiet";
    private static final String ID_ESCARPMENT_DROP = L + "escarpment/drop";
    private static final String ID_RELIEF_SHAPE_BASE = L + "relief_shape_base";
    private static final String ID_DRY_FLOOR = L + "dry_floor";

    private static final String ID_ZONE_TEMP_LOCAL = CL + "zone_temperature_local";
    private static final String ID_BIOME_MOISTURE_LOCAL = CL + "biome_moisture_local";
    private static final String ID_REF_TEMP = CL + "reference_temperature";
    private static final String ID_MOISTURE = CL + "moisture";
    private static final String ID_COOLING_HEIGHT = CL + "cooling_height";
    private static final String ID_ALTITUDE_COOLING = CL + "altitude_cooling";
    private static final String ID_BELT_HEIGHT = L + "massif/belt_height";

    private final FreshWorldConfig cfg;
    private final Map<Identifier, DensityFunction> keyMemo = new HashMap<>();
    private final Map<DensityFunction, DensityFunction> nodeMemo = new IdentityHashMap<>();
    private final Set<Identifier> active = new HashSet<>();

    public FreshDensityRewriter(FreshWorldConfig cfg) {
        this.cfg = cfg;
    }

    @Override
    public DensityFunction rewrite(DensityFunction fn) {
        DensityFunction seen = nodeMemo.get(fn);
        if (seen != null) return seen;

        if (fn instanceof DensityFunctions.HolderHolder hh) {
            Holder<DensityFunction> holder = hh.function();
            Optional<ResourceKey<DensityFunction>> keyOpt = holder.unwrapKey();
            if (keyOpt.isPresent()) {
                Identifier id = keyOpt.get().identifier();
                DensityFunction hit = keyMemo.get(id);
                if (hit != null) {
                    nodeMemo.put(fn, hit);
                    return hit;
                }
                if (active.add(id)) {
                    try {
                        DensityFunction raw = holder.value();
                        boolean wasCached = raw instanceof CacheFunction;
                        DensityFunction rawInner = wasCached ? ((CacheFunction) raw).input() : raw;
                        DensityFunction inner = rawInner.rewriteChildren(this);
                        DensityFunction adjusted = transform(id.toString(), inner);
                        DensityFunction result;
                        if (inner == rawInner && adjusted == inner) {
                            result = fn;
                        } else {
                            DensityFunction unwrapped = adjusted instanceof CacheFunction cfAdj ? cfAdj.input() : adjusted;
                            DensityFunction boundary = unwrapped instanceof IdentityBoundaryFunction
                                    ? unwrapped
                                    : new IdentityBoundaryFunction(unwrapped);
                            result = new CacheFunction(boundary);
                            nodeMemo.put(adjusted, adjusted);
                            nodeMemo.put(boundary, boundary);
                        }
                        keyMemo.put(id, result);
                        nodeMemo.put(fn, result);
                        nodeMemo.put(result, result);
                        return result;
                    } finally {
                        active.remove(id);
                    }
                }
            }
        }

        DensityFunction rewritten = fn.rewriteChildren(this);
        nodeMemo.put(fn, rewritten);
        nodeMemo.put(rewritten, rewritten);
        return rewritten;
    }

    private DensityFunction transform(String id, DensityFunction inner) {
        return switch (id) {
            case ID_CONTINENTS -> {
                int flood = cfg.surfaceFloodingBlocks();
                if (flood == 0) yield inner;
                yield DensityFunctions.add(inner, DensityFunctions.constant(-flood * 0.011f));
            }
            case ID_NATIVE_HEIGHT -> {
                int flood = cfg.surfaceFloodingBlocks();
                if (flood == 0) yield inner;
                yield DensityFunctions.add(inner, DensityFunctions.constant(-flood * 0.45f));
            }
            case ID_RANGE_SHAPE, ID_RANGE_OLD_SCALED, ID_MASSIF -> {
                float mScale = cfg.effectiveMountainScale();
                if (mScale == 1.0f) yield inner;
                if (mScale <= 0.0f) yield DensityFunctions.zero();
                yield DensityFunctions.mul(inner, DensityFunctions.constant(mScale));
            }
            case ID_FORM_ADJUSTMENT -> {
                float mScale = cfg.effectiveMountainScale();
                if (mScale >= 1.0f) yield inner;
                if (mScale <= 0.0f) yield DensityFunctions.zero();
                yield DensityFunctions.mul(inner, DensityFunctions.constant(mScale));
            }
            case ID_UPLIFT -> {
                float mScale = cfg.effectiveMountainScale();
                if (mScale <= 0.0f) yield DensityFunctions.zero();
                // Allow boosted mountains (> 100%) to lift past the internal 294-304 range knee up toward the
                // soft world ceiling (313), where ReliefShape & SoftTopCompression smoothly damp peaks below Y=319.
                if (mScale > 1.0f) {
                    float postBoost = 1.0f + 0.22f * (mScale - 1.0f);
                    yield DensityFunctions.mul(inner, DensityFunctions.constant(postBoost));
                }
                yield inner;
            }
            case ID_FOOTHILL, ID_FOOTHILL_APRON -> {
                float fScale = cfg.foothillScale();
                if (fScale == 1.0f) yield inner;
                yield DensityFunctions.mul(inner, DensityFunctions.constant(fScale));
            }
            case ID_ROLLING_RELIEF, ID_SURFACE_DETAIL_QUIET, ID_ESCARPMENT_DROP -> {
                float contrast = cfg.reliefContrast();
                if (contrast == 1.0f) yield inner;
                yield DensityFunctions.mul(inner, DensityFunctions.constant(contrast));
            }
            case ID_RELIEF_SHAPE_BASE -> {
                float contrast = cfg.reliefContrast();
                if (contrast == 1.0f) yield inner;
                yield new LandContrastFunction(inner, 0.35f + 0.65f * contrast);
            }
            case ID_DRY_FLOOR -> {
                if (cfg.softTopCompression()
                        && (cfg.effectiveMountainScale() > 1.0f
                        || cfg.reliefContrast() > 1.0f
                        || cfg.foothillScale() > 1.0f
                        || cfg.surfaceFloodingBlocks() < 0)) {
                    yield new SoftTopFunction(inner);
                }
                yield inner;
            }
            case ID_ZONE_TEMP_LOCAL, ID_REF_TEMP -> applyClimate(inner, cfg.temperatureOffset());
            case ID_BIOME_MOISTURE_LOCAL, ID_MOISTURE -> applyClimate(inner, cfg.moistureOffset());
            case ID_COOLING_HEIGHT, ID_BELT_HEIGHT -> {
                int snowOff = cfg.snowLineOffsetBlocks();
                if (snowOff == 0) yield inner;
                yield DensityFunctions.add(inner, DensityFunctions.constant(-snowOff));
            }
            case ID_ALTITUDE_COOLING -> {
                if (cfg.altitudeCoolingPercent() == FreshWorldConfig.DEF_ALTITUDE_COOLING) yield inner;
                yield DensityFunctions.mul(inner, DensityFunctions.constant((float) cfg.altitudeCoolingFactor()));
            }
            default -> inner;
        };
    }

    private DensityFunction applyClimate(DensityFunction inner, float offset) {
        DensityFunction fn = inner;
        if (cfg.hasClimateScaleOverride()) {
            fn = new ScaleXZFunction(fn, 1.0 / cfg.effectiveClimateScaleX(), 1.0 / cfg.effectiveClimateScaleZ());
        }
        if (offset != 0.0f) {
            fn = DensityFunctions.clamp(DensityFunctions.add(fn, DensityFunctions.constant(offset)), -1.0f, 1.0f);
        }
        return fn;
    }

    /**
     * O(1) identity-hashed boundary wrapper (mirrors {@code Holder.Reference}'s pointer-identity
     * {@code hashCode}/{@code equals} so {@code DensityFunctionCompiler.preparedCaches} never triggers
     * exponential structural {@code Record.hashCode()} traversal across a 40-deep diamond DAG).
     * Compiles directly to {@code delegate.compileSampler(context)} with zero runtime wrapper overhead.
     */
    static final class IdentityBoundaryFunction implements DensityFunction {
        private static final MapCodec<IdentityBoundaryFunction> CODEC = MapCodec.unit(() -> {
            throw new UnsupportedOperationException("Runtime-only IdentityBoundaryFunction");
        });

        private final DensityFunction delegate;
        private final Interval range;
        private final int domainAxes;

        IdentityBoundaryFunction(DensityFunction delegate) {
            this.delegate = delegate;
            this.range = delegate.range();
            this.domainAxes = delegate.domainAxes();
        }

        @Override
        public DensitySampler compileSampler(CompileContext context) {
            return delegate.compileSampler(context);
        }

        @Override
        public DensityFunction rewriteChildren(DfRewriteRule rule) {
            DensityFunction next = rule.rewrite(delegate);
            return next == delegate ? this : new IdentityBoundaryFunction(next);
        }

        @Override public Interval range() { return range; }
        @Override public int domainAxes() { return domainAxes; }
        @Override public MapCodec<? extends DensityFunction> codec() { return CODEC; }
    }

    /** Scales X and Z lookup coordinates prior to {@code island_climate} so island coastlines remain exact. */
    record ScaleXZFunction(DensityFunction input, double invScaleX, double invScaleZ) implements DensityFunction {
        private static final MapCodec<ScaleXZFunction> CODEC = MapCodec.unit(() -> {
            throw new UnsupportedOperationException("Runtime-only ScaleXZFunction");
        });

        @Override
        public DensitySampler compileSampler(CompileContext context) {
            DensitySampler inner = input.compileSampler(context);
            double ix = invScaleX, iz = invScaleZ;
            return new UnwrappableSampler() {
                @Override public DensitySampler input() { return inner; }
                @Override
                public float sampleValue(SamplerContext ctx, int x, int y, int z) {
                    int sx = (int) Math.round(x * ix);
                    int sz = (int) Math.round(z * iz);
                    return inner.sampleValue(ctx, sx, y, sz);
                }

                @Override
                public void sampleVolume(SamplerContext ctx, DensityBuffer output, DensityVolume volume) {
                    for (int a = 0; a < volume.sizeX(); a++) {
                        int sx = (int) Math.round(volume.blockX(a) * ix);
                        for (int c = 0; c < volume.sizeZ(); c++) {
                            int sz = (int) Math.round(volume.blockZ(c) * iz);
                            for (int b = 0; b < volume.sizeY(); b++) {
                                output.set(volume.indexUnchecked(a, b, c), inner.sampleValue(ctx, sx, volume.blockY(b), sz));
                            }
                        }
                    }
                }
            };
        }

        @Override
        public DensityFunction rewriteChildren(DfRewriteRule rule) {
            return new ScaleXZFunction(rule.rewrite(input), invScaleX, invScaleZ);
        }

        @Override public Interval range() { return input.range(); }
        @Override public int domainAxes() { return input.domainAxes() | AXIS_X | AXIS_Z; }
        @Override public MapCodec<? extends DensityFunction> codec() { return CODEC; }
    }

    /** Strictly monotonic land-only relief contrast above Y = 64.5 (leaves sea floor and Y = 62..63 shores exact). */
    record LandContrastFunction(DensityFunction input, float slopeAboveCoast) implements DensityFunction {
        private static final float PIVOT = 64.5f;
        private static final MapCodec<LandContrastFunction> CODEC = MapCodec.unit(() -> {
            throw new UnsupportedOperationException("Runtime-only LandContrastFunction");
        });

        private float map(float h) {
            return h <= PIVOT ? h : PIVOT + (h - PIVOT) * slopeAboveCoast;
        }

        @Override
        public DensitySampler compileSampler(CompileContext context) {
            DensitySampler inner = input.compileSampler(context);
            float k = slopeAboveCoast;
            return new UnwrappableSampler() {
                @Override public DensitySampler input() { return inner; }
                @Override
                public float sampleValue(SamplerContext ctx, int x, int y, int z) {
                    float h = inner.sampleValue(ctx, x, y, z);
                    return h <= PIVOT ? h : PIVOT + (h - PIVOT) * k;
                }

                @Override
                public void sampleVolume(SamplerContext ctx, DensityBuffer output, DensityVolume volume) {
                    inner.sampleVolume(ctx, output, volume);
                    for (int a = 0; a < volume.sizeX(); a++) {
                        for (int b = 0; b < volume.sizeY(); b++) {
                            for (int c = 0; c < volume.sizeZ(); c++) {
                                int idx = volume.indexUnchecked(a, b, c);
                                float h = output.get(idx);
                                if (h > PIVOT) output.set(idx, PIVOT + (h - PIVOT) * k);
                            }
                        }
                    }
                }
            };
        }

        @Override
        public DensityFunction rewriteChildren(DfRewriteRule rule) {
            return new LandContrastFunction(rule.rewrite(input), slopeAboveCoast);
        }

        @Override
        public Interval range() {
            Interval r = input.range();
            return Interval.encapsulating(map(r.min()), map(r.max()));
        }

        @Override public int domainAxes() { return input.domainAxes(); }
        @Override public MapCodec<? extends DensityFunction> codec() { return CODEC; }
    }

    /** Smooth hyperbolic build-height safety ceiling (identity <= 304, asymptote < 314 < Y = 319). */
    record SoftTopFunction(DensityFunction input) implements DensityFunction {
        private static final MapCodec<SoftTopFunction> CODEC = MapCodec.unit(() -> {
            throw new UnsupportedOperationException("Runtime-only SoftTopFunction");
        });

        @Override
        public DensitySampler compileSampler(CompileContext context) {
            DensitySampler inner = input.compileSampler(context);
            return new UnwrappableSampler() {
                @Override public DensitySampler input() { return inner; }
                @Override
                public float sampleValue(SamplerContext ctx, int x, int y, int z) {
                    float h = inner.sampleValue(ctx, x, y, z);
                    return h <= 304.0f ? h : (float) FreshWorldConfig.compressNearBuildTop(h);
                }

                @Override
                public void sampleVolume(SamplerContext ctx, DensityBuffer output, DensityVolume volume) {
                    inner.sampleVolume(ctx, output, volume);
                    for (int a = 0; a < volume.sizeX(); a++) {
                        for (int b = 0; b < volume.sizeY(); b++) {
                            for (int c = 0; c < volume.sizeZ(); c++) {
                                int idx = volume.indexUnchecked(a, b, c);
                                float h = output.get(idx);
                                if (h > 304.0f) output.set(idx, (float) FreshWorldConfig.compressNearBuildTop(h));
                            }
                        }
                    }
                }
            };
        }

        @Override
        public DensityFunction rewriteChildren(DfRewriteRule rule) {
            return new SoftTopFunction(rule.rewrite(input));
        }

        @Override
        public Interval range() {
            Interval r = input.range();
            return Interval.encapsulating(r.min(), Math.min(r.max(), 314.0f));
        }

        @Override public int domainAxes() { return input.domainAxes(); }
        @Override public MapCodec<? extends DensityFunction> codec() { return CODEC; }
    }
}
