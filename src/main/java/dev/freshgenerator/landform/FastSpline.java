package dev.freshgenerator.landform;

import net.minecraft.util.CubicSpline;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.op.SplineFunction;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Bit-exact allocation-free compiled samplers for {@link SplineFunction}.
 * <p>Vanilla {@code SplineFunction$Sampler.sampleValue} allocates a {@code PointSplineInput}, a {@code float[N]}
 * filled with {@code NaN} via {@code Arrays.fill}, and an {@code IntPredicate} lambda in {@code Mth.binarySearch}
 * on every point sample (2-4 GB of short-lived garbage and ~5.5% of landscape CPU time). This compiles 1-D splines
 * directly to primitive Hermite evaluators (including in-place {@code sampleVolume}) and 2-4D nested splines to
 * scalar-field state evaluators, reproducing every IEEE-754 {@code float} operation of {@link CubicSpline.Multipoint}
 * identically. */
public final class FastSpline {
    private FastSpline() { }

    /** Compiles a {@link CubicSpline} to a bit-exact fast sampler, or returns {@code null} to fall back to vanilla. */
    public static DensitySampler compile(DensityFunction.CompileContext context, CubicSpline<SplineFunction.Coordinate> spline) {
        if (spline instanceof CubicSpline.Constant<?> c) {
            return new ConstSampler(c.value());
        }
        if (!(spline instanceof CubicSpline.Multipoint<SplineFunction.Coordinate> mp)) return null;
        if (isFlat1D(mp)) {
            DensitySampler coord = mp.coordinate().function().compileSampler(context);
            float[] locs = mp.locations();
            float[] derivs = mp.derivatives();
            List<CubicSpline<SplineFunction.Coordinate>> kids = mp.values();
            int len = locs.length;
            if (len == 2) {
                float v0 = ((CubicSpline.Constant<?>) kids.get(0)).value();
                float v1 = ((CubicSpline.Constant<?>) kids.get(1)).value();
                return new Ramp1D(coord, locs[0], locs[1], v0, v1, derivs[0], derivs[1]);
            }
            float[] vals = new float[len];
            for (int i = 0; i < len; i++) vals[i] = ((CubicSpline.Constant<?>) kids.get(i)).value();
            return new Curve1D(coord, locs.clone(), vals, derivs.clone());
        }
        Map<DensityFunction, Integer> ids = new HashMap<>();
        List<DensitySampler> samplers = new ArrayList<>(4);
        Node root = buildNode(mp, context, ids, samplers);
        if (root == null || samplers.size() > 4) return null;
        return new MultiSampler(samplers.toArray(new DensitySampler[0]), root);
    }

    private static boolean isFlat1D(CubicSpline.Multipoint<SplineFunction.Coordinate> mp) {
        for (CubicSpline<SplineFunction.Coordinate> child : mp.values()) {
            if (!(child instanceof CubicSpline.Constant<?>)) return false;
        }
        return true;
    }

    public static int findInterval(float[] locations, float value) {
        int lo = 0, hi = locations.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (value < locations[mid]) hi = mid;
            else lo = mid + 1;
        }
        return lo - 1;
    }

    public static final class ConstSampler implements DensitySampler {
        private final float value;
        ConstSampler(float value) { this.value = value; }
        public float value() { return value; }
        @Override public float sampleValue(SamplerContext context, int x, int y, int z) { return value; }
        @Override public void sampleVolume(SamplerContext context, DensityBuffer output, DensityVolume volume) {
            output.fill(value);
        }
    }

    /** 2-point 1-D spline (the dominant smoothstep / ramp shape): zero loops, zero arrays, in-place volume transform. */
    public static final class Ramp1D implements DensitySampler {
        private final DensitySampler coord;
        private final float loc0, loc1, val0, val1, d0, d1, span, a, b;
        Ramp1D(DensitySampler coord, float loc0, float loc1, float val0, float val1, float d0, float d1) {
            this.coord = coord;
            this.loc0 = loc0; this.loc1 = loc1;
            this.val0 = val0; this.val1 = val1;
            this.d0 = d0; this.d1 = d1;
            this.span = loc1 - loc0;
            float dv = val1 - val0;
            this.a = d0 * span - dv;
            this.b = -d1 * span + dv;
        }
        public DensitySampler coord() { return coord; }
        public float loc0() { return loc0; }
        public float loc1() { return loc1; }
        public float val0() { return val0; }
        public float val1() { return val1; }
        public float d0() { return d0; }
        public float d1() { return d1; }
        public float span() { return span; }
        public float a() { return a; }
        public float b() { return b; }
        public float eval(float c) {
            if (Float.isNaN(c)) return Float.NaN;
            if (c < loc0) return d0 == 0.0f ? val0 : val0 + d0 * (c - loc0);
            if (!(c < loc1)) return d1 == 0.0f ? val1 : val1 + d1 * (c - loc1);
            float t = (c - loc0) / span;
            return Mth.lerp(t, val0, val1) + t * (1.0f - t) * Mth.lerp(t, a, b);
        }
        @Override public float sampleValue(SamplerContext context, int x, int y, int z) {
            return eval(coord.sampleValue(context, x, y, z));
        }
        @Override public void sampleVolume(SamplerContext context, DensityBuffer output, DensityVolume volume) {
            coord.sampleVolume(context, output, volume);
            for (int i = 0, n = output.size(); i < n; i++) output.set(i, eval(output.get(i)));
        }
    }

    /** General N-point 1-D spline: primitive arrays, precomputed Hermite coefficients, in-place volume transform. */
    public static final class Curve1D implements DensitySampler {
        private final DensitySampler coord;
        private final float[] locs, vals, derivs, spans, as, bs;
        private final int last;
        Curve1D(DensitySampler coord, float[] locs, float[] vals, float[] derivs) {
            this.coord = coord;
            this.locs = locs; this.vals = vals; this.derivs = derivs;
            this.last = locs.length - 1;
            int segs = last;
            this.spans = new float[segs];
            this.as = new float[segs];
            this.bs = new float[segs];
            for (int i = 0; i < segs; i++) {
                float span = locs[i + 1] - locs[i];
                float dv = vals[i + 1] - vals[i];
                spans[i] = span;
                as[i] = derivs[i] * span - dv;
                bs[i] = -derivs[i + 1] * span + dv;
            }
        }
        public DensitySampler coord() { return coord; }
        public float eval(float c) {
            if (Float.isNaN(c)) return Float.NaN;
            int i = findInterval(locs, c);
            if (i < 0) {
                float d = derivs[0];
                return d == 0.0f ? vals[0] : vals[0] + d * (c - locs[0]);
            }
            if (i == last) {
                float d = derivs[last];
                return d == 0.0f ? vals[last] : vals[last] + d * (c - locs[last]);
            }
            float t = (c - locs[i]) / spans[i];
            return Mth.lerp(t, vals[i], vals[i + 1]) + t * (1.0f - t) * Mth.lerp(t, as[i], bs[i]);
        }
        @Override public float sampleValue(SamplerContext context, int x, int y, int z) {
            return eval(coord.sampleValue(context, x, y, z));
        }
        @Override public void sampleVolume(SamplerContext context, DensityBuffer output, DensityVolume volume) {
            coord.sampleVolume(context, output, volume);
            for (int i = 0, n = output.size(); i < n; i++) output.set(i, eval(output.get(i)));
        }
    }

    public sealed interface Node permits ConstNode, LeafBranchNode, BranchNode { }
    public record ConstNode(float value) implements Node { }
    public static final class LeafBranchNode implements Node {
        public final int coordIndex, last;
        final float[] locs, vals, derivs, spans, as, bs;
        LeafBranchNode(int coordIndex, float[] locs, float[] vals, float[] derivs) {
            this.coordIndex = coordIndex;
            this.locs = locs; this.vals = vals; this.derivs = derivs;
            this.last = locs.length - 1;
            this.spans = new float[last]; this.as = new float[last]; this.bs = new float[last];
            for (int i = 0; i < last; i++) {
                float span = locs[i + 1] - locs[i];
                float dv = vals[i + 1] - vals[i];
                spans[i] = span;
                as[i] = derivs[i] * span - dv;
                bs[i] = -derivs[i + 1] * span + dv;
            }
        }
        public float eval(float c) {
            if (Float.isNaN(c)) return Float.NaN;
            int i = findInterval(locs, c);
            if (i < 0) {
                float d = derivs[0];
                return d == 0.0f ? vals[0] : vals[0] + d * (c - locs[0]);
            }
            if (i == last) {
                float d = derivs[last];
                return d == 0.0f ? vals[last] : vals[last] + d * (c - locs[last]);
            }
            float t = (c - locs[i]) / spans[i];
            return Mth.lerp(t, vals[i], vals[i + 1]) + t * (1.0f - t) * Mth.lerp(t, as[i], bs[i]);
        }
    }
    public record BranchNode(int coordIndex, float[] locs, float[] derivs, Node[] children) implements Node { }

    private static Node buildNode(CubicSpline<SplineFunction.Coordinate> spline, DensityFunction.CompileContext context,
                                  Map<DensityFunction, Integer> ids, List<DensitySampler> samplers) {
        if (spline instanceof CubicSpline.Constant<?> c) return new ConstNode(c.value());
        if (!(spline instanceof CubicSpline.Multipoint<SplineFunction.Coordinate> mp)) return null;
        DensityFunction fn = mp.coordinate().function();
        Integer idx = ids.get(fn);
        if (idx == null) {
            idx = samplers.size();
            if (idx >= 4) return null;
            ids.put(fn, idx);
            samplers.add(fn.compileSampler(context));
        }
        List<CubicSpline<SplineFunction.Coordinate>> values = mp.values();
        Node[] kids = new Node[values.size()];
        boolean allConst = true;
        for (int i = 0; i < kids.length; i++) {
            Node child = buildNode(values.get(i), context, ids, samplers);
            if (child == null) return null;
            kids[i] = child;
            if (!(child instanceof ConstNode)) allConst = false;
        }
        if (allConst) {
            float[] vals = new float[kids.length];
            for (int i = 0; i < kids.length; i++) vals[i] = ((ConstNode) kids[i]).value;
            return new LeafBranchNode(idx, mp.locations().clone(), vals, mp.derivatives().clone());
        }
        return new BranchNode(idx, mp.locations().clone(), mp.derivatives().clone(), kids);
    }

    /** Multi-dimensional spline (2-4 coordinates): pooled per-thread scalar-field lazy cache (zero PointState/float[] churn). */
    public static final class MultiSampler implements DensitySampler {
        private static final int POOL_SIZE = 64, POOL_MASK = POOL_SIZE - 1;
        private final DensitySampler[] coords;
        private final Node root;
        private final java.util.concurrent.atomic.AtomicReferenceArray<PointState> pool =
                new java.util.concurrent.atomic.AtomicReferenceArray<>(POOL_SIZE);
        MultiSampler(DensitySampler[] coords, Node root) { this.coords = coords; this.root = root; }
        public DensitySampler[] coords() { return coords; }
        public Node root() { return root; }

        private static final class PointState {
            final long tid;
            final java.lang.ref.WeakReference<Thread> thread;
            SamplerContext context;
            int x, y, z;
            float v0, v1, v2, v3;
            boolean busy;
            PointState(long tid, Thread thread) {
                this.tid = tid;
                this.thread = thread == null ? null : new java.lang.ref.WeakReference<>(thread);
            }
            void reset(SamplerContext context, int x, int y, int z) {
                this.context = context; this.x = x; this.y = y; this.z = z;
                this.v0 = Float.NaN; this.v1 = Float.NaN; this.v2 = Float.NaN; this.v3 = Float.NaN;
            }
            float coord(DensitySampler[] coords, int idx) {
                return switch (idx) {
                    case 0 -> { float v = v0; yield v == v ? v : (v0 = coords[0].sampleValue(context, x, y, z)); }
                    case 1 -> { float v = v1; yield v == v ? v : (v1 = coords[1].sampleValue(context, x, y, z)); }
                    case 2 -> { float v = v2; yield v == v ? v : (v2 = coords[2].sampleValue(context, x, y, z)); }
                    default -> { float v = v3; yield v == v ? v : (v3 = coords[3].sampleValue(context, x, y, z)); }
                };
            }
        }

        static boolean ownerAlive(java.lang.ref.WeakReference<Thread> ref) {
            Thread owner = ref == null ? null : ref.get();
            return owner != null && owner.isAlive();
        }

        private PointState acquireState() {
            Thread cur = Thread.currentThread();
            long tid = cur.threadId();
            int base = (int) ((tid ^ (tid >>> 7)) * 0x9E3779B9L) & POOL_MASK;
            for (int step = 0; step < 4; step++) {
                int idx = (base + step) & POOL_MASK;
                PointState st = pool.getAcquire(idx);
                if (st != null && st.tid == tid) return st.busy ? null : st;
                if (st == null || !ownerAlive(st.thread)) {
                    PointState next = new PointState(tid, cur);
                    if (pool.compareAndSet(idx, st, next)) return next;
                    PointState now = pool.getAcquire(idx);
                    if (now != null && now.tid == tid) return now.busy ? null : now;
                }
            }
            return null;
        }

        private float evalPoint(Node node, PointState st) {
            if (node instanceof ConstNode c) return c.value;
            if (node instanceof LeafBranchNode lb) return lb.eval(st.coord(coords, lb.coordIndex));
            BranchNode br = (BranchNode) node;
            float c = st.coord(coords, br.coordIndex);
            if (Float.isNaN(c)) return Float.NaN;
            float[] locs = br.locs, derivs = br.derivs;
            int i = findInterval(locs, c);
            int last = locs.length - 1;
            if (i < 0) {
                float v = evalPoint(br.children[0], st);
                float d = derivs[0];
                return d == 0.0f ? v : v + d * (c - locs[0]);
            }
            if (i == last) {
                float v = evalPoint(br.children[last], st);
                float d = derivs[last];
                return d == 0.0f ? v : v + d * (c - locs[last]);
            }
            float loc0 = locs[i], loc1 = locs[i + 1];
            float span = loc1 - loc0;
            float t = (c - loc0) / span;
            float v0 = evalPoint(br.children[i], st);
            float v1 = evalPoint(br.children[i + 1], st);
            float a = derivs[i] * span - (v1 - v0);
            float b = -derivs[i + 1] * span + (v1 - v0);
            return Mth.lerp(t, v0, v1) + t * (1.0f - t) * Mth.lerp(t, a, b);
        }

        @Override public float sampleValue(SamplerContext context, int x, int y, int z) {
            PointState st = acquireState();
            if (st != null) {
                st.busy = true;
                st.reset(context, x, y, z);
                try {
                    return evalPoint(root, st);
                } finally {
                    st.context = null;
                    st.busy = false;
                }
            }
            PointState tmp = new PointState(0, null);
            tmp.reset(context, x, y, z);
            return evalPoint(root, tmp);
        }

        private ScopedDensityBuffer coordinate(int ci, SamplerContext context, DensityVolume volume, ScopedDensityBuffer[] bufs) {
            ScopedDensityBuffer buf = bufs[ci];
            if (buf == null) {
                buf = context.acquireBuffer(volume);
                bufs[ci] = buf; // owned by sampleVolume's finally even when the child throws
                coords[ci].sampleVolume(context, buf, volume);
            }
            return buf;
        }

        private float evalVol(Node node, SamplerContext context, DensityVolume volume, ScopedDensityBuffer[] bufs, int idx) {
            if (node instanceof ConstNode c) return c.value;
            if (node instanceof LeafBranchNode lb) {
                return lb.eval(coordinate(lb.coordIndex, context, volume, bufs).get(idx));
            }
            BranchNode br = (BranchNode) node;
            float c = coordinate(br.coordIndex, context, volume, bufs).get(idx);
            if (Float.isNaN(c)) return Float.NaN;
            float[] locs = br.locs, derivs = br.derivs;
            int i = findInterval(locs, c);
            int last = locs.length - 1;
            if (i < 0) {
                float v = evalVol(br.children[0], context, volume, bufs, idx);
                float d = derivs[0];
                return d == 0.0f ? v : v + d * (c - locs[0]);
            }
            if (i == last) {
                float v = evalVol(br.children[last], context, volume, bufs, idx);
                float d = derivs[last];
                return d == 0.0f ? v : v + d * (c - locs[last]);
            }
            float loc0 = locs[i], loc1 = locs[i + 1];
            float span = loc1 - loc0;
            float t = (c - loc0) / span;
            float v0 = evalVol(br.children[i], context, volume, bufs, idx);
            float v1 = evalVol(br.children[i + 1], context, volume, bufs, idx);
            float a = derivs[i] * span - (v1 - v0);
            float b = -derivs[i + 1] * span + (v1 - v0);
            return Mth.lerp(t, v0, v1) + t * (1.0f - t) * Mth.lerp(t, a, b);
        }

        @Override public void sampleVolume(SamplerContext context, DensityBuffer output, DensityVolume volume) {
            ScopedDensityBuffer[] bufs = new ScopedDensityBuffer[coords.length];
            try {
                for (int i = 0, n = output.size(); i < n; i++) {
                    output.set(i, evalVol(root, context, volume, bufs, i));
                }
            } finally {
                for (ScopedDensityBuffer buf : bufs) if (buf != null) buf.close();
            }
        }
    }
}
