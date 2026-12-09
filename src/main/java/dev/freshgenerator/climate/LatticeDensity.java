package dev.freshgenerator.climate;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Interval;
import net.minecraft.world.level.levelgen.densityfunction.*;

import dev.freshgenerator.core.NodeTable;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/** A smooth horizontal field read from a lattice: the input is sampled at lattice nodes (every {@code spacing}
 * blocks) and interpolated bilinearly. For fields whose shortest wavelength is many times the spacing - the domain
 * warp of the climate borders (wavelengths 512-8192 blocks on a 32-block lattice: under 2% of the displacement,
 * about a block) - one cached lookup replaces evaluating the noises in every column that asks for the climate.
 * <p>Pure function of the input: node values do not depend on which thread or column computed them first. One node
 * cache per compile context (one per RandomState) and lattice. With a blur, a node is the mean of the input over the
 * nodes around it: the regional level of a field whose detail (dips, hills, coasts) must not be followed. */
public record LatticeDensity(DensityFunction input, int spacing, String interpolation, int blur, double level) implements DensityFunction {
    public static final Identifier ID = Identifier.parse("freshgenerator:lattice");
    /** Bilinear (the climate fields) or Catmull-Rom cubic: C1-continuous, so a coarse lattice shows no facets on the
     * slopes of a terrain field (mountain ranges, user request 26.11). */
    public static final String BILINEAR = "bilinear", CUBIC = "cubic";
    /** With a level the value is the signed distance (blocks, clamped to +-MAX_DISTANCE) to the contour of the field at that
     * level, positive above it: (value - level) / |gradient| of the interpolated surface - how far a coast is, whatever
     * its steepness. Without one (NaN) the value itself. */
    public static final double NO_LEVEL = Double.NaN, MAX_DISTANCE = 4096;
    public static final MapCodec<LatticeDensity> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
            DensityFunction.CODEC.fieldOf("input").forGetter(LatticeDensity::input),
            Codec.intRange(1, 4096).fieldOf("spacing").forGetter(LatticeDensity::spacing),
            Codec.STRING.validate(v -> BILINEAR.equals(v) || CUBIC.equals(v) ? com.mojang.serialization.DataResult.success(v)
                    : com.mojang.serialization.DataResult.error(() -> "freshgenerator:lattice interpolation must be bilinear or cubic, got " + v))
                    .optionalFieldOf("interpolation", BILINEAR).forGetter(LatticeDensity::interpolation),
            Codec.intRange(0, 8).optionalFieldOf("blur", 0).forGetter(LatticeDensity::blur),
            Codec.DOUBLE.optionalFieldOf("level", NO_LEVEL).forGetter(LatticeDensity::level)
    ).apply(i, LatticeDensity::new));
    public LatticeDensity {
        if (!Double.isNaN(level) && !CUBIC.equals(interpolation)) throw new IllegalArgumentException("freshgenerator:lattice level needs cubic interpolation");
    }
    public LatticeDensity(DensityFunction input, int spacing, String interpolation) { this(input, spacing, interpolation, 0, NO_LEVEL); }
    public LatticeDensity(DensityFunction input, int spacing) { this(input, spacing, BILINEAR, 0, NO_LEVEL); }

    private static final Map<CompileContext, Map<LatticeDensity, Nodes>> NODES = new WeakHashMap<>();
    /** One per-thread sampling context pool shared by every lattice of a world (compile context): uses a lock-free
     * thread-id direct-mapped table (eliminating ThreadLocalMap hash collisions / getEntryAfterMiss) with a ThreadLocal
     * fallback on slot collisions, and is collected with the CompileContext when the world closes. */
    private static final Map<CompileContext, ContextPool> CONTEXTS = new WeakHashMap<>();

    private static final class ContextPool {
        private record Slot(long tid, SamplerContext ctx) { }
        private final java.util.concurrent.atomic.AtomicReferenceArray<Slot> slots =
                new java.util.concurrent.atomic.AtomicReferenceArray<>(64);
        private final ThreadLocal<SamplerContext> fallback =
                ThreadLocal.withInitial(() -> SamplerContext.builder().enableCaches().build());

        SamplerContext get() {
            long tid = Thread.currentThread().threadId();
            int idx = (int) tid & 63;
            Slot s = slots.getAcquire(idx);
            if (s != null && s.tid == tid) return s.ctx;
            return slowGet(tid, idx, s);
        }

        private SamplerContext slowGet(long tid, int idx, Slot s) {
            if (s == null) {
                SamplerContext ctx = SamplerContext.builder().enableCaches().build();
                if (slots.compareAndSet(idx, null, new Slot(tid, ctx))) return ctx;
                Slot cur = slots.getAcquire(idx);
                if (cur != null && cur.tid == tid) return cur.ctx;
            }
            return fallback.get();
        }
    }

    @Override public DensitySampler compileSampler(CompileContext context) {
        Nodes nodes;
        synchronized (NODES) {
            Map<LatticeDensity, Nodes> byLattice = NODES.computeIfAbsent(context, c -> new HashMap<>());
            nodes = byLattice.get(this);
            if (nodes == null) {
                ContextPool pool = CONTEXTS.computeIfAbsent(context, c -> new ContextPool());
                nodes = new Nodes(input.compileSampler(context), spacing, CUBIC.equals(interpolation), blur, level, pool);
                byLattice.put(this, nodes);
            }
        }
        return new Sampler(nodes);
    }
    @Override public DensityFunction rewriteChildren(DfRewriteRule rule) {
        DensityFunction frozen = dev.freshgenerator.hydrology.VanillaDensityCompiler.freezeForExternal(this, rule);
        if (frozen != null) return frozen;
        return new LatticeDensity(rule.rewrite(input), spacing, interpolation, blur, level);
    }
    /** Bilinear interpolation stays inside the bounds of the node values; the cubic one overshoots by at most 25% of
     * the node range. */
    @Override public Interval range() {
        if (!Double.isNaN(level)) return Interval.encapsulating((float) -MAX_DISTANCE, (float) MAX_DISTANCE);
        Interval r = input.range();
        if (!CUBIC.equals(interpolation) || !Float.isFinite(r.min()) || !Float.isFinite(r.max())) return r;
        // Rows overshoot by 1/8 of the node range, the column of rows by 1/8 of theirs: 9/32 in all (OpenAI 26.11: 1.28125
        // for nodes in 0..1 against a declared 1.25).
        float pad = 0.28125f * (r.max() - r.min());
        return Interval.encapsulating(r.min() - pad, r.max() + pad);
    }
    @Override public int domainAxes() { return AXIS_X | AXIS_Z; }
    @Override public MapCodec<LatticeDensity> codec() { return CODEC; }

    /** Node values of one lattice, shared by every sampler of the same compile context. Lookups go through a
     * lock-free direct-mapped table (no ThreadLocal, no map: the climate is read by every height sample). */
    static final class Nodes {
        private final ContextPool context;
        private final DensitySampler input;
        private final int spacing, blur, shift, mask;
        private final double invSpacing;
        private final boolean cubic;
        private final double level;
        private final NodeTable table = new NodeTable(), blurred;
        Nodes(DensitySampler input, int spacing, boolean cubic, int blur, double level, ContextPool context) {
            this.input = input; this.spacing = spacing; this.cubic = cubic; this.blur = blur; this.level = level;
            this.context = context;
            if ((spacing & (spacing - 1)) == 0) {
                this.shift = Integer.numberOfTrailingZeros(spacing);
                this.mask = spacing - 1;
                this.invSpacing = 1.0 / spacing;
            } else {
                this.shift = -1; this.mask = 0; this.invSpacing = 0;
            }
            blurred = blur > 0 ? new NodeTable() : null;
        }

        private float raw(int i, int j) {
            float v = table.get(i, j);
            return v == v ? v : computeRaw(i, j, null);
        }
        private float computeRaw(int i, int j, SamplerContext ctx) {
            int px = shift >= 0 ? i << shift : i * spacing;
            int pz = shift >= 0 ? j << shift : j * spacing;
            float v = input.sampleValue(ctx != null ? ctx : context.get(), px, 0, pz);
            table.put(i, j, v);
            return v;
        }
        /** A node value: the input there, or with a blur the mean of the input over the square of nodes within blur of it
         * (a field averaged over (2 blur + 1) x spacing blocks: what it is worth in the region, not at the point). */
        private float node(int i, int j) {
            if (blur == 0) return raw(i, j);
            float v = blurred.get(i, j);
            if (v == v) return v;
            SamplerContext ctx = null;
            double sum = 0;
            for (int b = -blur; b <= blur; b++) for (int a = -blur; a <= blur; a++) {
                float r = table.get(i + a, j + b);
                if (r != r) {
                    if (ctx == null) ctx = context.get();
                    r = computeRaw(i + a, j + b, ctx);
                }
                sum += r;
            }
            v = (float) (sum / ((2 * blur + 1) * (2 * blur + 1)));
            blurred.put(i, j, v);
            return v;
        }

        float value(int x, int z) {
            if (level == level) return distance(x, z);
            if (cubic) return cubicValue(x, z);
            int i, j; double tx, tz;
            if (shift >= 0) {
                i = x >> shift; j = z >> shift;
                tx = (x & mask) * invSpacing; tz = (z & mask) * invSpacing;
            } else {
                i = Math.floorDiv(x, spacing); j = Math.floorDiv(z, spacing);
                tx = (double) (x - i * spacing) / spacing; tz = (double) (z - j * spacing) / spacing;
            }
            float a = node(i, j), b = node(i + 1, j), c = node(i, j + 1), d = node(i + 1, j + 1);
            return (float) ((a + (b - a) * tx) * (1 - tz) + (c + (d - c) * tx) * tz);
        }

        /** Catmull-Rom over the 4 x 4 nodes around (x, z). */
        private float cubicValue(int x, int z) {
            int i, j; double tx, tz;
            if (shift >= 0) {
                i = x >> shift; j = z >> shift;
                tx = (x & mask) * invSpacing; tz = (z & mask) * invSpacing;
            } else {
                i = Math.floorDiv(x, spacing); j = Math.floorDiv(z, spacing);
                tx = (double) (x - i * spacing) / spacing; tz = (double) (z - j * spacing) / spacing;
            }
            double r0 = row(i, j - 1, tx), r1 = row(i, j, tx), r2 = row(i, j + 1, tx), r3 = row(i, j + 2, tx);
            return (float) catmull(r0, r1, r2, r3, tz);
        }
        private double row(int i, int j, double t) { return catmull(node(i - 1, j), node(i, j), node(i + 1, j), node(i + 2, j), t); }
        /** Signed distance to the contour of the level: the value and the gradient of the Catmull-Rom surface (reads each
         * of the 16 stencil nodes once instead of twice). */
        private float distance(int x, int z) {
            int i, j; double tx, tz;
            if (shift >= 0) {
                i = x >> shift; j = z >> shift;
                tx = (x & mask) * invSpacing; tz = (z & mask) * invSpacing;
            } else {
                i = Math.floorDiv(x, spacing); j = Math.floorDiv(z, spacing);
                tx = (double) (x - i * spacing) / spacing; tz = (double) (z - j * spacing) / spacing;
            }
            float p00 = node(i - 1, j - 1), p10 = node(i, j - 1), p20 = node(i + 1, j - 1), p30 = node(i + 2, j - 1);
            float p01 = node(i - 1, j),     p11 = node(i, j),     p21 = node(i + 1, j),     p31 = node(i + 2, j);
            float p02 = node(i - 1, j + 1), p12 = node(i, j + 1), p22 = node(i + 1, j + 1), p32 = node(i + 2, j + 1);
            float p03 = node(i - 1, j + 2), p13 = node(i, j + 2), p23 = node(i + 1, j + 2), p33 = node(i + 2, j + 2);
            double r0 = catmull(p00, p10, p20, p30, tx), d0 = catmullSlope(p00, p10, p20, p30, tx);
            double r1 = catmull(p01, p11, p21, p31, tx), d1 = catmullSlope(p01, p11, p21, p31, tx);
            double r2 = catmull(p02, p12, p22, p32, tx), d2 = catmullSlope(p02, p12, p22, p32, tx);
            double r3 = catmull(p03, p13, p23, p33, tx), d3 = catmullSlope(p03, p13, p23, p33, tx);
            double v = catmull(r0, r1, r2, r3, tz);
            double gx = shift >= 0 ? catmull(d0, d1, d2, d3, tz) * invSpacing : catmull(d0, d1, d2, d3, tz) / spacing;
            double gz = shift >= 0 ? catmullSlope(r0, r1, r2, r3, tz) * invSpacing : catmullSlope(r0, r1, r2, r3, tz) / spacing;
            return (float) Math.clamp((v - level) / Math.max(1e-9, Math.hypot(gx, gz)), -MAX_DISTANCE, MAX_DISTANCE);
        }
        /** Derivative of catmull by t (per node). */
        private static double catmullSlope(double p0, double p1, double p2, double p3, double t) {
            return 0.5 * (p2 - p0 + t * (2 * (2 * p0 - 5 * p1 + 4 * p2 - p3) + 3 * t * (3 * (p1 - p2) + p3 - p0)));
        }
        private static double catmull(double p0, double p1, double p2, double p3, double t) {
            return p1 + 0.5 * t * (p2 - p0 + t * (2 * p0 - 5 * p1 + 4 * p2 - p3 + t * (3 * (p1 - p2) + p3 - p0)));
        }
    }

    public static final class Sampler implements DensitySampler {
        private final Nodes nodes;
        Sampler(Nodes nodes) { this.nodes = nodes; }
        @Override public float sampleValue(SamplerContext context, int x, int y, int z) { return nodes.value(x, z); }
        @Override public void sampleVolume(SamplerContext context, DensityBuffer output, DensityVolume volume) {
            for (int a = 0; a < volume.sizeX(); a++) for (int b = 0; b < volume.sizeZ(); b++) {
                float v = nodes.value(volume.blockX(a), volume.blockZ(b));
                for (int y = 0; y < volume.sizeY(); y++) output.set(volume.indexUnchecked(a, y, b), v);
            }
        }
    }
}
