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

    @Override public DensitySampler compileSampler(CompileContext context) {
        Nodes nodes;
        synchronized (NODES) {
            Map<LatticeDensity, Nodes> byLattice = NODES.computeIfAbsent(context, c -> new HashMap<>());
            nodes = byLattice.get(this);
            if (nodes == null) {
                nodes = new Nodes(input.compileSampler(context), spacing, CUBIC.equals(interpolation), blur, level);
                byLattice.put(this, nodes);
            }
        }
        return new Sampler(nodes);
    }
    @Override public DensityFunction rewriteChildren(DfRewriteRule rule) { return new LatticeDensity(rule.rewrite(input), spacing, interpolation, blur, level); }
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
        /** Per world (compile context), not static: cache slots are numbered anew for each RandomState (audit 24.11
         * T-4: a shared context let a second world read the first world's node at the same position). Read only on
         * a table miss. */
        private final ThreadLocal<SamplerContext> context = ThreadLocal.withInitial(() -> SamplerContext.builder().enableCaches().build());
        private final DensitySampler input;
        private final int spacing, blur;
        private final boolean cubic;
        private final double level;
        private final NodeTable table = new NodeTable(), blurred;
        Nodes(DensitySampler input, int spacing, boolean cubic, int blur, double level) {
            this.input = input; this.spacing = spacing; this.cubic = cubic; this.blur = blur; this.level = level;
            blurred = blur > 0 ? new NodeTable() : null;
        }

        private float raw(int i, int j) {
            float v = table.get(i, j);
            if (v == v) return v;
            v = input.sampleValue(context.get(), i * spacing, 0, j * spacing);
            table.put(i, j, v);
            return v;
        }
        /** A node value: the input there, or with a blur the mean of the input over the square of nodes within blur of it
         * (a field averaged over (2 blur + 1) x spacing blocks: what it is worth in the region, not at the point). */
        private float node(int i, int j) {
            if (blur == 0) return raw(i, j);
            float v = blurred.get(i, j);
            if (v == v) return v;
            double sum = 0;
            for (int b = -blur; b <= blur; b++) for (int a = -blur; a <= blur; a++) sum += raw(i + a, j + b);
            v = (float) (sum / ((2 * blur + 1) * (2 * blur + 1)));
            blurred.put(i, j, v);
            return v;
        }

        float value(int x, int z) {
            if (level == level) return distance(x, z);
            if (cubic) return cubicValue(x, z);
            int i = Math.floorDiv(x, spacing), j = Math.floorDiv(z, spacing);
            float a = node(i, j), b = node(i + 1, j), c = node(i, j + 1), d = node(i + 1, j + 1);
            double tx = (double) (x - i * spacing) / spacing, tz = (double) (z - j * spacing) / spacing;
            return (float) ((a + (b - a) * tx) * (1 - tz) + (c + (d - c) * tx) * tz);
        }

        /** Catmull-Rom over the 4 x 4 nodes around (x, z). */
        private float cubicValue(int x, int z) {
            int i = Math.floorDiv(x, spacing), j = Math.floorDiv(z, spacing);
            double tx = (double) (x - i * spacing) / spacing, tz = (double) (z - j * spacing) / spacing;
            double r0 = row(i, j - 1, tx), r1 = row(i, j, tx), r2 = row(i, j + 1, tx), r3 = row(i, j + 2, tx);
            return (float) catmull(r0, r1, r2, r3, tz);
        }
        private double row(int i, int j, double t) { return catmull(node(i - 1, j), node(i, j), node(i + 1, j), node(i + 2, j), t); }
        /** Signed distance to the contour of the level: the value and the gradient of the Catmull-Rom surface. */
        private float distance(int x, int z) {
            int i = Math.floorDiv(x, spacing), j = Math.floorDiv(z, spacing);
            double tx = (double) (x - i * spacing) / spacing, tz = (double) (z - j * spacing) / spacing;
            double r0 = row(i, j - 1, tx), r1 = row(i, j, tx), r2 = row(i, j + 1, tx), r3 = row(i, j + 2, tx);
            double d0 = slope(i, j - 1, tx), d1 = slope(i, j, tx), d2 = slope(i, j + 1, tx), d3 = slope(i, j + 2, tx);
            double v = catmull(r0, r1, r2, r3, tz);
            double gx = catmull(d0, d1, d2, d3, tz) / spacing, gz = catmullSlope(r0, r1, r2, r3, tz) / spacing;
            return (float) Math.clamp((v - level) / Math.max(1e-9, Math.hypot(gx, gz)), -MAX_DISTANCE, MAX_DISTANCE);
        }
        private double slope(int i, int j, double t) { return catmullSlope(node(i - 1, j), node(i, j), node(i + 1, j), node(i + 2, j), t); }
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
