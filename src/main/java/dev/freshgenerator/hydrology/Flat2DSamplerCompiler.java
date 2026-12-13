package dev.freshgenerator.hydrology;

import dev.freshgenerator.climate.IslandClimateDensity;
import dev.freshgenerator.climate.LatticeDensity;
import dev.freshgenerator.climate.SamplerContextPool;
import dev.freshgenerator.core.CoastForms;
import dev.freshgenerator.core.DuneField;
import dev.freshgenerator.core.IslandClimate;
import dev.freshgenerator.landform.CoastFormDensity;
import dev.freshgenerator.landform.DuneDensity;
import dev.freshgenerator.landform.FastSpline;
import dev.freshgenerator.landform.LandformDensity;
import dev.freshgenerator.mixin.GradientClampedAccessor;
import dev.freshgenerator.mixin.RangeChoiceConstSamplerAccessor;
import dev.freshgenerator.mixin.RangeChoiceSamplerAccessor;
import dev.freshgenerator.mixin.RoundIntSamplerAccessor;
import dev.freshgenerator.mixin.RoundSamplerAccessor;
import dev.freshgenerator.mixin.ShiftBSamplerAccessor;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.densityfunction.CachingDensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.ContextBoundSampler;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.generator.ConstantFunction;
import net.minecraft.world.level.levelgen.densityfunction.generator.NoiseFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.BinaryFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.ClampFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.LerpFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.SliceFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.UnaryFunction;
import net.minecraft.world.level.levelgen.synth.Noise;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.objectweb.asm.Opcodes.*;

/** Compiles 2D ({@code y = 0}, empty {@code ContextMap}) {@link DensitySampler} DAGs into C2-JIT-friendly JVM
 * bytecode hidden classes via Fabric's already-loaded ASM ({@link ClassWriter}) and
 * {@link MethodHandles.Lookup#defineHiddenClass}.
 * <p>Eliminates recursive virtual dispatch across thousands of arithmetic, slice, spline, noise, and cache nodes per
 * sample, performs compile-time CSE and GC-safe structural deduplication across entry points, skips hidden-class
 * emission for trivial single-leaf samplers, preserves exact IEEE-754 float/double semantics and short-circuiting of
 * every vanilla sampler, and chunks generated methods well under HotSpot C2's huge-method threshold. */
public final class Flat2DSamplerCompiler {
    private static final Logger LOG = LoggerFactory.getLogger("FreshGenerator");
    private static final AtomicInteger CLASS_ID = new AtomicInteger();
    private static final Map<DensitySampler, WeakReference<Float2D>> CACHE = new WeakHashMap<>();
    private static final Map<Integer, List<StructEntry>> STRUCT_CACHE = new HashMap<>();

    /** Release the IR tables too. An evaluator already handed to a world remains valid. */
    public static void clearOnStop() {
        synchronized (CACHE) {
            STRUCT_CACHE.clear();
            CACHE.clear();
        }
    }

    /** Compiled 2D evaluator at {@code y = 0} with empty {@code ContextMap}. */
    @FunctionalInterface
    public interface Float2D {
        float sample(int x, int z);
    }

    /** Primitive-only per-thread scratch arrays (holds zero references to worlds, samplers, or hidden classes). */
    public static final class Scratch {
        public float[] vals;
        public long[] mask;
        boolean inUse;

        Scratch(int vLen, int mLen) {
            this.vals = new float[Math.max(16, vLen)];
            this.mask = new long[Math.max(4, mLen)];
        }
    }

    private static final ThreadLocal<Scratch[]> SCRATCH = ThreadLocal.withInitial(() -> new Scratch[4]);

    public static Scratch acquireScratch(int numVals, int numWords) {
        Scratch[] stack = SCRATCH.get();
        for (int i = 0; i < stack.length; i++) {
            Scratch s = stack[i];
            if (s == null) {
                s = new Scratch(numVals, numWords);
                s.inUse = true;
                stack[i] = s;
                return s;
            }
            if (!s.inUse) {
                s.inUse = true;
                if (s.vals.length < numVals) s.vals = new float[numVals];
                if (s.mask.length < numWords) s.mask = new long[numWords];
                for (int k = 0; k < numWords; k++) s.mask[k] = 0L;
                return s;
            }
        }
        Scratch tmp = new Scratch(numVals, numWords);
        tmp.inUse = true;
        return tmp;
    }

    public static void releaseScratch(Scratch s) {
        s.inUse = false;
    }

    /** Static runtime helpers inlined by C2. */
    public static float squeeze(float v) {
        float c = Math.clamp(v, -1.0f, 1.0f);
        return c / 2.0f - Mth.cube(c) / 24.0f;
    }

    public static float roundInt(float v, int typeOrd) {
        return switch (typeOrd) {
            case 0 -> (float) Math.floor(v);
            case 1 -> (float) Math.round(v);
            case 2 -> (float) Math.ceil(v);
            default -> v > 0.0f ? (float) Math.floor(v) : (float) Math.ceil(v);
        };
    }

    public static float roundMul(float v, float mult, int typeOrd) {
        if (mult == 0.0f) return v;
        return roundInt(v / mult, typeOrd) * mult;
    }

    private Flat2DSamplerCompiler() { }

    /** Compiles {@code root} for repeated evaluation at {@code (x, 0, z)} with an empty {@code ContextMap}. */
    public static Float2D compileEmptyContext(DensitySampler root) {
        synchronized (CACHE) {
            WeakReference<Float2D> ref = CACHE.get(root);
            Float2D hit = ref == null ? null : ref.get();
            if (hit != null) return hit;
        }
        Float2D compiled;
        try {
            compiled = new Compiler(root).compile();
        } catch (Throwable t) {
            if (Boolean.getBoolean("freshgenerator.strict")) {
                throw new RuntimeException("Flat2DSamplerCompiler failed for " + root.getClass().getName(), t);
            }
            LOG.warn("FreshGenerator: flat 2D compiler fallback for {}: {}", root.getClass().getSimpleName(), t.toString());
            SamplerContextPool fallbackPool = new SamplerContextPool();
            compiled = (x, z) -> root.sampleValue(fallbackPool.get(), x, 0, z);
        }
        synchronized (CACHE) {
            WeakReference<Float2D> prev = CACHE.get(root);
            Float2D existing = prev == null ? null : prev.get();
            if (existing != null) return existing;
            CACHE.put(root, new WeakReference<>(compiled));
        }
        return compiled;
    }

    // ---- ASM internal names and method descriptors ----
    private static final String INT_Object = "java/lang/Object";
    private static final String INT_Math = "java/lang/Math";
    private static final String INT_Mth = "net/minecraft/util/Mth";
    private static final String INT_Float2D = "dev/freshgenerator/hydrology/Flat2DSamplerCompiler$Float2D";
    private static final String INT_Compiler = "dev/freshgenerator/hydrology/Flat2DSamplerCompiler";
    private static final String INT_Scratch = "dev/freshgenerator/hydrology/Flat2DSamplerCompiler$Scratch";
    private static final String INT_FastPerlin = "dev/freshgenerator/hydrology/FastPerlinSlice";
    private static final String INT_FastPerlinZ0 = "dev/freshgenerator/hydrology/FastPerlinSlice$Z0";
    private static final String INT_Curve1D = "dev/freshgenerator/landform/FastSpline$Curve1D";
    private static final String INT_LeafBranch = "dev/freshgenerator/landform/FastSpline$LeafBranchNode";
    private static final String INT_FastSpline = "dev/freshgenerator/landform/FastSpline";
    private static final String INT_LatticeNodes = "dev/freshgenerator/climate/LatticeDensity$Nodes";
    private static final String INT_IslandClimate = "dev/freshgenerator/core/IslandClimate";
    private static final String INT_DuneField = "dev/freshgenerator/core/DuneField";
    private static final String INT_LandformWorld = "dev/freshgenerator/landform/LandformDensity$World";
    private static final String INT_CoastForms = "dev/freshgenerator/core/CoastForms";
    private static final String INT_DensitySampler = "net/minecraft/world/level/levelgen/densityfunction/DensitySampler";
    private static final String INT_SamplerContext = "net/minecraft/world/level/levelgen/densityfunction/SamplerContext";
    private static final String INT_SamplerContextPool = "dev/freshgenerator/climate/SamplerContextPool";
    private static final String INT_Noise = "net/minecraft/world/level/levelgen/synth/Noise";

    private static final String DESC_V = "()V";
    private static final String DESC_ObjArr_V = "([Ljava/lang/Object;)V";
    private static final String DESC_II_F = "(II)F";
    private static final String DESC_IIFA_LA_V = "(II[F[J)V";
    private static final String DESC_IIFA_LA_F = "(II[F[J)F";
    private static final String DESC_F_F = "(F)F";
    private static final String DESC_D_D = "(D)D";
    private static final String DESC_FF_F = "(FF)F";
    private static final String DESC_FFF_F = "(FFF)F";
    private static final String DESC_III_I = "(III)I";
    private static final String DESC_FI_F = "(FI)F";
    private static final String DESC_FFI_F = "(FFI)F";
    private static final String DESC_DD_F = "(DD)F";
    private static final String DESC_DD_D = "(DD)D";
    private static final String DESC_DDD_F = "(DDD)F";
    private static final String DESC_IIZ_D = "(IIZ)D";
    private static final String DESC_DDDD_D = "(DDDD)D";
    private static final String DESC_IID_D = "(IID)D";
    private static final String DESC_FA_F_I = "([FF)I";
    private static final String DESC_II_Scratch = "(II)L" + INT_Scratch + ";";
    private static final String DESC_Scratch_V = "(L" + INT_Scratch + ";)V";
    private static final String DESC__SamplerContext = "()L" + INT_SamplerContext + ";";
    private static final String DESC_CtxIII_F = "(L" + INT_SamplerContext + ";III)F";

    // ---- Pure-primitive IR Node Hierarchy (zero references to world objects) ----
    private sealed interface IrNode { }
    private record IrConst(float v) implements IrNode { }
    private record IrBin(int op, int left, int right, float extra) implements IrNode { }
    private record IrBinConst(int op, int child, float c) implements IrNode { }
    private record IrUnary(int op, int child, float extra) implements IrNode { }
    private record IrClamp(int child, float min, float max) implements IrNode { }
    private record IrLerp(int alpha, int first, int second) implements IrNode { }
    private record IrLerpConstFirst(int alpha, float first, int second) implements IrNode { }
    private record IrLerpConstSecond(int alpha, int first, float second) implements IrNode { }
    private record IrRangeChoice(int in, float min, float max, int inRange, int outRange) implements IrNode { }
    private record IrRangeChoiceConst(int in, float min, float max, float inVal, float outVal) implements IrNode { }
    private record IrRoundInt(int typeOrd, int child) implements IrNode { }
    private record IrRoundMul(int typeOrd, int child, int mult) implements IrNode { }
    private record IrNoiseY(int fieldIdx, double xzScale) implements IrNode { }
    private record IrNoiseGen(int fieldIdx, double xzScale, double constY) implements IrNode { }
    private record IrShiftedXzY(int fieldIdx, int sx, int sz, double xzScale) implements IrNode { }
    private record IrShiftedXzGen(int fieldIdx, int sx, int sz, double xzScale, double constY) implements IrNode { }
    private record IrShiftBZ0(int fieldIdx) implements IrNode { }
    private record IrShiftBGen(int fieldIdx) implements IrNode { }
    private record IrRamp1D(int coord, float loc0, float loc1, float val0, float val1, float d0, float d1, float span, float a, float b) implements IrNode { }
    private record IrCurve1D(int coord, int fieldIdx) implements IrNode { }
    private record IrMultiSpline(int[] coordIds, int rootIdx) implements IrNode { }
    private record IrLattice(int fieldIdx) implements IrNode { }
    private record IrIslandClimate(int local, int fieldIdx, float min, float max, boolean moisture) implements IrNode { }
    private record IrDune(int amp, int fieldIdx) implements IrNode { }
    private record IrLandform(int height, int fieldIdx) implements IrNode { }
    private record IrCoastForm(int input, int fieldIdx) implements IrNode { }
    private record IrGradXZ(boolean isX, int fromCoord, int minCoord, int maxCoord, float fromVal, float factor) implements IrNode { }
    private record IrOpaque(int fieldIdx, int y) implements IrNode { }

    // Binary op codes
    private static final int OP_ADD = 0, OP_SUB = 1, OP_MUL = 2, OP_DIV = 3, OP_MIN = 4, OP_MAX = 5;
    // Binary-const op codes
    private static final int COP_ADD = 0, COP_SUB = 1, COP_MUL = 2, COP_DIV = 3, COP_MIN = 4, COP_MAX = 5;
    // Unary op codes
    private static final int UOP_ABS = 0, UOP_SQUARE = 1, UOP_CUBE = 2, UOP_NEG = 3, UOP_SQRT = 4,
            UOP_SQUEEZE = 5, UOP_LEAKY_RELU = 6, UOP_SIGN = 7, UOP_LOG = 8;

    private record CacheKey(int cacheId, int y) { }
    private record FieldRef(Object obj, String castType, String desc, String name) { }

    /** Weak structural cache entry: holds ONLY pure-primitive IR nodes plus weak references to external objects
     * and the compiled {@link Float2D}. Zero strong references to world state prevent any cross-world leak. */
    private static final class StructEntry {
        final int rootId;
        final IrNode[] nodes;
        final WeakReference<Object>[] objRefs;
        final WeakReference<Float2D> compiled;

        StructEntry(int rootId, IrNode[] nodes, WeakReference<Object>[] objRefs, Float2D compiled) {
            this.rootId = rootId;
            this.nodes = nodes;
            this.objRefs = objRefs;
            this.compiled = new WeakReference<>(compiled);
        }

        boolean matches(int oRootId, List<IrNode> oNodes, Object[] oObjs) {
            if (this.rootId != oRootId || this.nodes.length != oNodes.size() || this.objRefs.length != oObjs.length) {
                return false;
            }
            for (int i = 0; i < oObjs.length; i++) {
                Object ref = this.objRefs[i].get();
                Object cur = oObjs[i];
                if (ref == null) return false;
                if (ref != cur && !(ref instanceof SamplerContextPool && cur instanceof SamplerContextPool)) {
                    return false;
                }
            }
            for (int i = 0; i < this.nodes.length; i++) {
                if (!irEquals(this.nodes[i], oNodes.get(i))) return false;
            }
            return true;
        }
    }

    private static int fBits(float f) { return Float.floatToRawIntBits(f); }
    private static long dBits(double d) { return Double.doubleToRawLongBits(d); }

    private static boolean irEquals(IrNode a, IrNode b) {
        if (a == b) return true;
        if (a.getClass() != b.getClass()) return false;
        return switch (a) {
            case IrConst x -> { IrConst y = (IrConst) b; yield fBits(x.v) == fBits(y.v); }
            case IrBin x -> { IrBin y = (IrBin) b; yield x.op == y.op && x.left == y.left && x.right == y.right && fBits(x.extra) == fBits(y.extra); }
            case IrBinConst x -> { IrBinConst y = (IrBinConst) b; yield x.op == y.op && x.child == y.child && fBits(x.c) == fBits(y.c); }
            case IrUnary x -> { IrUnary y = (IrUnary) b; yield x.op == y.op && x.child == y.child && fBits(x.extra) == fBits(y.extra); }
            case IrClamp x -> { IrClamp y = (IrClamp) b; yield x.child == y.child && fBits(x.min) == fBits(y.min) && fBits(x.max) == fBits(y.max); }
            case IrLerp x -> { IrLerp y = (IrLerp) b; yield x.alpha == y.alpha && x.first == y.first && x.second == y.second; }
            case IrLerpConstFirst x -> { IrLerpConstFirst y = (IrLerpConstFirst) b; yield x.alpha == y.alpha && fBits(x.first) == fBits(y.first) && x.second == y.second; }
            case IrLerpConstSecond x -> { IrLerpConstSecond y = (IrLerpConstSecond) b; yield x.alpha == y.alpha && x.first == y.first && fBits(x.second) == fBits(y.second); }
            case IrRangeChoice x -> { IrRangeChoice y = (IrRangeChoice) b; yield x.in == y.in && fBits(x.min) == fBits(y.min) && fBits(x.max) == fBits(y.max) && x.inRange == y.inRange && x.outRange == y.outRange; }
            case IrRangeChoiceConst x -> { IrRangeChoiceConst y = (IrRangeChoiceConst) b; yield x.in == y.in && fBits(x.min) == fBits(y.min) && fBits(x.max) == fBits(y.max) && fBits(x.inVal) == fBits(y.inVal) && fBits(x.outVal) == fBits(y.outVal); }
            case IrRoundInt x -> { IrRoundInt y = (IrRoundInt) b; yield x.typeOrd == y.typeOrd && x.child == y.child; }
            case IrRoundMul x -> { IrRoundMul y = (IrRoundMul) b; yield x.typeOrd == y.typeOrd && x.child == y.child && x.mult == y.mult; }
            case IrNoiseY x -> { IrNoiseY y = (IrNoiseY) b; yield x.fieldIdx == y.fieldIdx && dBits(x.xzScale) == dBits(y.xzScale); }
            case IrNoiseGen x -> { IrNoiseGen y = (IrNoiseGen) b; yield x.fieldIdx == y.fieldIdx && dBits(x.xzScale) == dBits(y.xzScale) && dBits(x.constY) == dBits(y.constY); }
            case IrShiftedXzY x -> { IrShiftedXzY y = (IrShiftedXzY) b; yield x.fieldIdx == y.fieldIdx && x.sx == y.sx && x.sz == y.sz && dBits(x.xzScale) == dBits(y.xzScale); }
            case IrShiftedXzGen x -> { IrShiftedXzGen y = (IrShiftedXzGen) b; yield x.fieldIdx == y.fieldIdx && x.sx == y.sx && x.sz == y.sz && dBits(x.xzScale) == dBits(y.xzScale) && dBits(x.constY) == dBits(y.constY); }
            case IrShiftBZ0 x -> { IrShiftBZ0 y = (IrShiftBZ0) b; yield x.fieldIdx == y.fieldIdx; }
            case IrShiftBGen x -> { IrShiftBGen y = (IrShiftBGen) b; yield x.fieldIdx == y.fieldIdx; }
            case IrRamp1D x -> { IrRamp1D y = (IrRamp1D) b; yield x.coord == y.coord && fBits(x.loc0) == fBits(y.loc0) && fBits(x.loc1) == fBits(y.loc1) && fBits(x.val0) == fBits(y.val0) && fBits(x.val1) == fBits(y.val1) && fBits(x.d0) == fBits(y.d0) && fBits(x.d1) == fBits(y.d1); }
            case IrCurve1D x -> { IrCurve1D y = (IrCurve1D) b; yield x.coord == y.coord && x.fieldIdx == y.fieldIdx; }
            case IrMultiSpline x -> { IrMultiSpline y = (IrMultiSpline) b; yield x.rootIdx == y.rootIdx && Arrays.equals(x.coordIds, y.coordIds); }
            case IrLattice x -> { IrLattice y = (IrLattice) b; yield x.fieldIdx == y.fieldIdx; }
            case IrIslandClimate x -> { IrIslandClimate y = (IrIslandClimate) b; yield x.local == y.local && x.fieldIdx == y.fieldIdx && fBits(x.min) == fBits(y.min) && fBits(x.max) == fBits(y.max) && x.moisture == y.moisture; }
            case IrDune x -> { IrDune y = (IrDune) b; yield x.amp == y.amp && x.fieldIdx == y.fieldIdx; }
            case IrLandform x -> { IrLandform y = (IrLandform) b; yield x.height == y.height && x.fieldIdx == y.fieldIdx; }
            case IrCoastForm x -> { IrCoastForm y = (IrCoastForm) b; yield x.input == y.input && x.fieldIdx == y.fieldIdx; }
            case IrGradXZ x -> { IrGradXZ y = (IrGradXZ) b; yield x.isX == y.isX && x.fromCoord == y.fromCoord && x.minCoord == y.minCoord && x.maxCoord == y.maxCoord && fBits(x.fromVal) == fBits(y.fromVal) && fBits(x.factor) == fBits(y.factor); }
            case IrOpaque x -> { IrOpaque y = (IrOpaque) b; yield x.fieldIdx == y.fieldIdx && x.y == y.y; }
        };
    }

    private static int irHash(IrNode n) {
        return switch (n) {
            case IrConst x -> 1 + 31 * fBits(x.v);
            case IrBin x -> 2 + 31 * (x.op * 131 + x.left * 17 + x.right * 7 + fBits(x.extra));
            case IrBinConst x -> 3 + 31 * (x.op * 131 + x.child * 17 + fBits(x.c));
            case IrUnary x -> 4 + 31 * (x.op * 131 + x.child * 17 + fBits(x.extra));
            case IrClamp x -> 5 + 31 * (x.child * 17 + fBits(x.min) + fBits(x.max));
            case IrLerp x -> 6 + 31 * (x.alpha * 131 + x.first * 17 + x.second);
            case IrLerpConstFirst x -> 7 + 31 * (x.alpha * 131 + fBits(x.first) + x.second);
            case IrLerpConstSecond x -> 8 + 31 * (x.alpha * 131 + x.first * 17 + fBits(x.second));
            case IrRangeChoice x -> 9 + 31 * (x.in * 131 + fBits(x.min) + fBits(x.max) + x.inRange * 17 + x.outRange);
            case IrRangeChoiceConst x -> 10 + 31 * (x.in * 131 + fBits(x.min) + fBits(x.max) + fBits(x.inVal) + fBits(x.outVal));
            case IrRoundInt x -> 11 + 31 * (x.typeOrd * 17 + x.child);
            case IrRoundMul x -> 12 + 31 * (x.typeOrd * 131 + x.child * 17 + x.mult);
            case IrNoiseY x -> 13 + 31 * (x.fieldIdx * 17 + Long.hashCode(dBits(x.xzScale)));
            case IrNoiseGen x -> 14 + 31 * (x.fieldIdx * 17 + Long.hashCode(dBits(x.xzScale)) + Long.hashCode(dBits(x.constY)));
            case IrShiftedXzY x -> 15 + 31 * (x.fieldIdx * 131 + x.sx * 17 + x.sz + Long.hashCode(dBits(x.xzScale)));
            case IrShiftedXzGen x -> 16 + 31 * (x.fieldIdx * 131 + x.sx * 17 + x.sz + Long.hashCode(dBits(x.xzScale)) + Long.hashCode(dBits(x.constY)));
            case IrShiftBZ0 x -> 17 + 31 * x.fieldIdx;
            case IrShiftBGen x -> 18 + 31 * x.fieldIdx;
            case IrRamp1D x -> 19 + 31 * (x.coord * 17 + fBits(x.loc0) + fBits(x.loc1) + fBits(x.val0) + fBits(x.val1));
            case IrCurve1D x -> 20 + 31 * (x.coord * 17 + x.fieldIdx);
            case IrMultiSpline x -> 21 + 31 * (x.rootIdx * 17 + Arrays.hashCode(x.coordIds));
            case IrLattice x -> 22 + 31 * x.fieldIdx;
            case IrIslandClimate x -> 23 + 31 * (x.local * 17 + x.fieldIdx + fBits(x.min) + fBits(x.max) + (x.moisture ? 1 : 0));
            case IrDune x -> 24 + 31 * (x.amp * 17 + x.fieldIdx);
            case IrLandform x -> 25 + 31 * (x.height * 17 + x.fieldIdx);
            case IrCoastForm x -> 26 + 31 * (x.input * 17 + x.fieldIdx);
            case IrGradXZ x -> 27 + 31 * ((x.isX ? 1 : 0) + x.fromCoord * 17 + x.minCoord + x.maxCoord + fBits(x.fromVal) + fBits(x.factor));
            case IrOpaque x -> 28 + 31 * (x.fieldIdx * 17 + x.y);
        };
    }

    private static int computeStructHash(int rootId, List<IrNode> nodes, Object[] objs) {
        int h = rootId * 31 + nodes.size();
        for (int i = 0; i < nodes.size(); i++) {
            h = h * 31 + irHash(nodes.get(i));
        }
        for (Object o : objs) {
            h = h * 31 + (o instanceof SamplerContextPool ? 0x5A3C19 : System.identityHashCode(o));
        }
        return h;
    }

    private static Float2D lookupStruct(int hash, int rootId, List<IrNode> nodes, Object[] objs) {
        synchronized (CACHE) {
            List<StructEntry> bucket = STRUCT_CACHE.get(hash);
            if (bucket == null) return null;
            Iterator<StructEntry> it = bucket.iterator();
            while (it.hasNext()) {
                StructEntry e = it.next();
                Float2D fn = e.compiled.get();
                if (fn == null) {
                    it.remove();
                    continue;
                }
                if (e.matches(rootId, nodes, objs)) {
                    return fn;
                }
            }
            if (bucket.isEmpty()) STRUCT_CACHE.remove(hash);
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static void putStruct(int hash, int rootId, List<IrNode> nodes, Object[] objs, Float2D fn) {
        WeakReference<Object>[] refs = new WeakReference[objs.length];
        for (int i = 0; i < objs.length; i++) refs[i] = new WeakReference<>(objs[i]);
        StructEntry entry = new StructEntry(rootId, nodes.toArray(IrNode[]::new), refs, fn);
        synchronized (CACHE) {
            STRUCT_CACHE.computeIfAbsent(hash, _ -> new ArrayList<>(2)).add(entry);
            // Opportunistically prune dead buckets if cache grows across many world reloads
            if (STRUCT_CACHE.size() > 256) {
                STRUCT_CACHE.values().removeIf(b -> {
                    b.removeIf(e -> e.compiled.get() == null);
                    return b.isEmpty();
                });
            }
        }
    }

    private static final class Compiler {
        private static final int SUBTREE_SPLIT_LIMIT = 140;
        private static final int EAGER_STAGE_OP_LIMIT = 240;
        private static final int UNCOND_SLOT_MIN_COST = 6;
        private static final int COND_SLOT_MIN_COST = 10;

        private final DensitySampler rootSampler;
        private final List<IrNode> nodes = new ArrayList<>(256);
        private final Map<Object, Integer> canon = new HashMap<>(512);
        private final Map<CacheKey, Integer> cacheNodes = new HashMap<>(256);

        private final List<FieldRef> fields = new ArrayList<>(64);
        private final IdentityHashMap<Object, Integer> objToField = new IdentityHashMap<>();
        private final List<FastSpline.Node> multiRoots = new ArrayList<>(8);
        private final IdentityHashMap<FastSpline.Node, Integer> multiRootToIdx = new IdentityHashMap<>();
        private final Map<NoiseSliceKey, Integer> noiseSliceFields = new HashMap<>();
        private int ctxPoolFieldIdx = -1;

        private int rootId;
        private int[] useCount;
        private boolean[] alwaysReach;
        private boolean[] anyReach;
        private int[] slotOf;        // -1 if no slot, 0..U-1 unconditional, U..U+C-1 conditional
        private boolean[] splitSub;  // true if single-use node promoted to helper method for method size cap
        private int numUncondSlots;
        private int numCondSlots;
        private int numWords;
        private boolean needScratch;

        private String thisInternal;
        private final List<PendingSub> pendingMultiSubs = new ArrayList<>();

        private record NoiseSliceKey(Noise noise, long constYBits, boolean isZ0) {
            @Override public boolean equals(Object o) {
                return o instanceof NoiseSliceKey k && this.noise == k.noise && this.constYBits == k.constYBits && this.isZ0 == k.isZ0;
            }
            @Override public int hashCode() {
                return System.identityHashCode(noise) * 31 + Long.hashCode(constYBits) * 7 + (isZ0 ? 1 : 0);
            }
        }

        private record PendingSub(String name, int[] coordIds, FastSpline.Node node) { }

        Compiler(DensitySampler rootSampler) {
            this.rootSampler = rootSampler;
        }

        Float2D compile() throws Throwable {
            this.rootId = lower(rootSampler, 0);

            // 0-class fast paths for trivial single-leaf graphs (avoids hidden class + CodeCache footprint)
            IrNode rootNode = nodes.get(rootId);
            if (rootNode instanceof IrConst c) {
                float v = c.v;
                return (x, z) -> v;
            }
            if (rootNode instanceof IrNoiseY ny) {
                FastPerlinSlice slice = (FastPerlinSlice) fields.get(ny.fieldIdx).obj;
                double sc = ny.xzScale;
                return sc == 1.0 ? (x, z) -> slice.get(x, z) : (x, z) -> slice.get((double) x * sc, (double) z * sc);
            }
            if (rootNode instanceof IrLattice lat) {
                LatticeDensity.Nodes ln = (LatticeDensity.Nodes) fields.get(lat.fieldIdx).obj;
                return ln::value;
            }

            // Structural deduplication across distinct entry-point DensitySampler wrappers
            Object[] structObjs = snapshotStructObjs();
            int structHash = computeStructHash(rootId, nodes, structObjs);
            Float2D dup = lookupStruct(structHash, rootId, nodes, structObjs);
            if (dup != null) return dup;

            analyze();

            this.thisInternal = "dev/freshgenerator/hydrology/Flat2D$" + CLASS_ID.incrementAndGet();
            byte[] bytecode = emitClass();
            MethodHandles.Lookup hidden = MethodHandles.lookup().defineHiddenClass(bytecode, true, MethodHandles.Lookup.ClassOption.NESTMATE);
            Object[] refArgs = new Object[fields.size()];
            for (int i = 0; i < fields.size(); i++) refArgs[i] = fields.get(i).obj;
            Float2D fn = (Float2D) hidden.findConstructor(hidden.lookupClass(), MethodType.methodType(void.class, Object[].class))
                    .invoke(refArgs);
            putStruct(structHash, rootId, nodes, structObjs, fn);
            return fn;
        }

        private Object[] snapshotStructObjs() {
            int fLen = fields.size();
            int mLen = multiRoots.size();
            Object[] arr = new Object[fLen + mLen];
            for (int i = 0; i < fLen; i++) arr[i] = fields.get(i).obj;
            for (int i = 0; i < mLen; i++) arr[fLen + i] = multiRoots.get(i);
            return arr;
        }

        private int addField(Object obj, String internalName) {
            Integer existing = objToField.get(obj);
            if (existing != null) return existing;
            int idx = fields.size();
            String desc = internalName.startsWith("[") ? internalName : "L" + internalName + ";";
            fields.add(new FieldRef(obj, internalName, desc, "r" + idx));
            objToField.put(obj, idx);
            return idx;
        }

        private int addMultiRoot(FastSpline.Node root) {
            Integer existing = multiRootToIdx.get(root);
            if (existing != null) return existing;
            int idx = multiRoots.size();
            multiRoots.add(root);
            multiRootToIdx.put(root, idx);
            return idx;
        }

        private int addNoiseYField(Noise noise, double constY) {
            NoiseSliceKey k = new NoiseSliceKey(noise, Double.doubleToRawLongBits(constY), false);
            Integer hit = noiseSliceFields.get(k);
            if (hit != null) return hit;
            if (noise instanceof FastPerlinSlice.Access acc) {
                FastPerlinSlice slice = acc.freshgenerator$forY(constY);
                if (slice != null) {
                    int idx = addField(slice, INT_FastPerlin);
                    noiseSliceFields.put(k, idx);
                    return idx;
                }
            }
            return -1;
        }

        private int addNoiseZ0Field(Noise noise) {
            NoiseSliceKey k = new NoiseSliceKey(noise, 0L, true);
            Integer hit = noiseSliceFields.get(k);
            if (hit != null) return hit;
            if (noise instanceof FastPerlinSlice.Access acc) {
                FastPerlinSlice.Z0 slice = acc.freshgenerator$z0();
                if (slice != null) {
                    int idx = addField(slice, INT_FastPerlinZ0);
                    noiseSliceFields.put(k, idx);
                    return idx;
                }
            }
            return -1;
        }

        private int intern(IrNode node, Object key) {
            Integer hit = canon.get(key);
            if (hit != null) return hit;
            int id = nodes.size();
            nodes.add(node);
            canon.put(key, id);
            return id;
        }

        private int internConst(float v) {
            int bits = Float.floatToRawIntBits(v);
            Integer hit = canon.get(bits);
            if (hit != null) return hit;
            int id = nodes.size();
            nodes.add(new IrConst(v));
            canon.put(bits, id);
            return id;
        }

        private int lower(DensitySampler s, int y) {
            if (s instanceof SliceFunction.YSampler ys) {
                return lower(ys.input(), ys.y());
            }
            if (s instanceof SliceFunction.XzSampler xzs) {
                return internConst(xzs.sampleValue(SamplerContext.builder().enableCaches().build(), 0, y, 0));
            }
            if (s instanceof CachingDensitySampler cs) {
                CacheKey ck = new CacheKey(cs.id(), y);
                Integer hit = cacheNodes.get(ck);
                if (hit != null) return hit;
                int id = lower(cs.input(), y);
                cacheNodes.put(ck, id);
                return id;
            }
            if (s instanceof ContextBoundSampler cbs) {
                return lower(cbs.fallbackSampler(), y);
            }
            if (s instanceof ConstantFunction.Sampler cs) {
                return internConst(cs.value());
            }
            if (s instanceof FastSpline.ConstSampler cs) {
                return internConst(cs.value());
            }
            // Binary functions
            if (s instanceof BinaryFunction.AddSampler b) {
                int l = lower(b.left(), y), r = lower(b.right(), y);
                return internBin(OP_ADD, l, r, 0.0f);
            }
            if (s instanceof BinaryFunction.SubSampler b) {
                int l = lower(b.left(), y), r = lower(b.right(), y);
                return internBin(OP_SUB, l, r, 0.0f);
            }
            if (s instanceof BinaryFunction.MulSampler b) {
                int l = lower(b.left(), y);
                if (nodes.get(l) instanceof IrConst lc && lc.v == 0.0f) return internConst(0.0f);
                int r = lower(b.right(), y);
                return internBin(OP_MUL, l, r, 0.0f);
            }
            if (s instanceof BinaryFunction.DivSampler b) {
                int l = lower(b.left(), y);
                if (nodes.get(l) instanceof IrConst lc && lc.v == 0.0f) return internConst(0.0f);
                int r = lower(b.right(), y);
                return internBin(OP_DIV, l, r, 0.0f);
            }
            if (s instanceof BinaryFunction.MinSampler b) {
                int l = lower(b.left(), y), r = lower(b.right(), y);
                return internBin(OP_MIN, l, r, b.rightMinValue());
            }
            if (s instanceof BinaryFunction.MaxSampler b) {
                int l = lower(b.left(), y), r = lower(b.right(), y);
                return internBin(OP_MAX, l, r, b.rightMaxValue());
            }
            if (s instanceof BinaryFunction.ConstAddSampler b) {
                int l = lower(b.left(), y);
                return internBinConst(COP_ADD, l, b.right());
            }
            if (s instanceof BinaryFunction.ConstSubSampler b) {
                int r = lower(b.right(), y);
                return internBinConst(COP_SUB, r, b.left());
            }
            if (s instanceof BinaryFunction.ConstMulSampler b) {
                int l = lower(b.left(), y);
                return internBinConst(COP_MUL, l, b.right());
            }
            if (s instanceof BinaryFunction.ConstDivSampler b) {
                int r = lower(b.right(), y);
                return internBinConst(COP_DIV, r, b.left());
            }
            if (s instanceof BinaryFunction.ConstMinSampler b) {
                int l = lower(b.left(), y);
                return internBinConst(COP_MIN, l, b.right());
            }
            if (s instanceof BinaryFunction.ConstMaxSampler b) {
                int l = lower(b.left(), y);
                return internBinConst(COP_MAX, l, b.right());
            }
            // Unary functions
            if (s instanceof UnaryFunction.AbsSampler u) return internUnary(UOP_ABS, lower(u.input(), y), 0.0f);
            if (s instanceof UnaryFunction.SquareSampler u) return internUnary(UOP_SQUARE, lower(u.input(), y), 0.0f);
            if (s instanceof UnaryFunction.CubeSampler u) return internUnary(UOP_CUBE, lower(u.input(), y), 0.0f);
            if (s instanceof UnaryFunction.NegateSampler u) return internUnary(UOP_NEG, lower(u.input(), y), 0.0f);
            if (s instanceof UnaryFunction.SqrtSampler u) return internUnary(UOP_SQRT, lower(u.input(), y), 0.0f);
            if (s instanceof UnaryFunction.SqueezeSampler u) return internUnary(UOP_SQUEEZE, lower(u.input(), y), 0.0f);
            if (s instanceof UnaryFunction.LeakyReLUSampler u) return internUnary(UOP_LEAKY_RELU, lower(u.input(), y), u.negativeFactor());
            if (s instanceof UnaryFunction.SignSampler u) return internUnary(UOP_SIGN, lower(u.input(), y), 0.0f);
            if (s instanceof UnaryFunction.LogSampler u) return internUnary(UOP_LOG, lower(u.input(), y), 0.0f);
            // Clamp
            if (s instanceof ClampFunction.Sampler c) {
                int ch = lower(c.input(), y);
                if (nodes.get(ch) instanceof IrConst cc) return internConst(Math.clamp(cc.v, c.min(), c.max()));
                IrClamp node = new IrClamp(ch, c.min(), c.max());
                return intern(node, List.of("clamp", ch, Float.floatToRawIntBits(c.min()), Float.floatToRawIntBits(c.max())));
            }
            // Lerp
            if (s instanceof LerpFunction.Sampler l) {
                int a = lower(l.alpha(), y);
                if (nodes.get(a) instanceof IrConst ac) {
                    if (ac.v == 0.0f) return lower(l.first(), y);
                    if (ac.v == 1.0f) return lower(l.second(), y);
                }
                int f = lower(l.first(), y), sec = lower(l.second(), y);
                IrLerp node = new IrLerp(a, f, sec);
                return intern(node, node);
            }
            if (s instanceof LerpFunction.ConstFirstSampler l) {
                int a = lower(l.alpha(), y);
                if (nodes.get(a) instanceof IrConst ac) {
                    if (ac.v == 0.0f) return internConst(l.first());
                    if (ac.v == 1.0f) return lower(l.second(), y);
                }
                int sec = lower(l.second(), y);
                IrLerpConstFirst node = new IrLerpConstFirst(a, l.first(), sec);
                return intern(node, List.of("lcf", a, Float.floatToRawIntBits(l.first()), sec));
            }
            if (s instanceof LerpFunction.ConstSecondSampler l) {
                int a = lower(l.alpha(), y);
                if (nodes.get(a) instanceof IrConst ac) {
                    if (ac.v == 0.0f) return lower(l.first(), y);
                    if (ac.v == 1.0f) return internConst(l.second());
                }
                int f = lower(l.first(), y);
                IrLerpConstSecond node = new IrLerpConstSecond(a, f, l.second());
                return intern(node, List.of("lcs", a, f, Float.floatToRawIntBits(l.second())));
            }
            // RangeChoice (via Mixin accessors)
            if ((Object) s instanceof RangeChoiceSamplerAccessor rc) {
                int in = lower(rc.freshgenerator$input(), y);
                float min = rc.freshgenerator$minInclusive(), max = rc.freshgenerator$maxExclusive();
                if (nodes.get(in) instanceof IrConst ic) {
                    return (ic.v >= min && ic.v < max)
                            ? lower(rc.freshgenerator$whenInRange(), y)
                            : lower(rc.freshgenerator$whenOutOfRange(), y);
                }
                int inR = lower(rc.freshgenerator$whenInRange(), y);
                int outR = lower(rc.freshgenerator$whenOutOfRange(), y);
                IrRangeChoice node = new IrRangeChoice(in, min, max, inR, outR);
                return intern(node, List.of("rc", in, Float.floatToRawIntBits(min), Float.floatToRawIntBits(max), inR, outR));
            }
            if ((Object) s instanceof RangeChoiceConstSamplerAccessor rc) {
                int in = lower(rc.freshgenerator$input(), y);
                float min = rc.freshgenerator$minInclusive(), max = rc.freshgenerator$maxExclusive();
                float inV = rc.freshgenerator$whenInRange(), outV = rc.freshgenerator$whenOutOfRange();
                if (nodes.get(in) instanceof IrConst ic) {
                    return internConst((ic.v >= min && ic.v < max) ? inV : outV);
                }
                IrRangeChoiceConst node = new IrRangeChoiceConst(in, min, max, inV, outV);
                return intern(node, List.of("rcc", in, Float.floatToRawIntBits(min), Float.floatToRawIntBits(max),
                        Float.floatToRawIntBits(inV), Float.floatToRawIntBits(outV)));
            }
            // RoundFunction (via Mixin accessors)
            if ((Object) s instanceof RoundIntSamplerAccessor ri) {
                int ch = lower(ri.freshgenerator$input(), y);
                int ord = ri.freshgenerator$type().ordinal();
                IrRoundInt node = new IrRoundInt(ord, ch);
                return intern(node, node);
            }
            if ((Object) s instanceof RoundSamplerAccessor rm) {
                int ch = lower(rm.freshgenerator$input(), y);
                int mu = lower(rm.freshgenerator$multiple(), y);
                int ord = rm.freshgenerator$type().ordinal();
                IrRoundMul node = new IrRoundMul(ord, ch, mu);
                return intern(node, node);
            }
            // GradientFunction$ClampedSampler (via Mixin accessor)
            if ((Object) s instanceof GradientClampedAccessor gc) {
                Direction.Axis axis = gc.freshgenerator$axis();
                if (axis == Direction.Axis.Y) {
                    return internConst(s.sampleValue(SamplerContext.EMPTY_UNCACHED, 0, y, 0));
                }
                IrGradXZ node = new IrGradXZ(axis == Direction.Axis.X, gc.freshgenerator$fromCoordinate(),
                        gc.freshgenerator$minCoordinate(), gc.freshgenerator$maxCoordinate(),
                        gc.freshgenerator$fromValue(), gc.freshgenerator$coordinateFactor());
                return intern(node, List.of("grad", node.isX, node.fromCoord, node.minCoord, node.maxCoord,
                        Float.floatToRawIntBits(node.fromVal), Float.floatToRawIntBits(node.factor)));
            }
            // NoiseFunction
            if (s instanceof NoiseFunction.Sampler ns) {
                double constY = (double) y * ns.yScale();
                int fIdx = addNoiseYField(ns.noise(), constY);
                if (fIdx >= 0) {
                    IrNoiseY node = new IrNoiseY(fIdx, ns.xzScale());
                    return intern(node, List.of("ny", fIdx, Double.doubleToRawLongBits(ns.xzScale())));
                }
                int gIdx = addField(ns.noise(), INT_Noise);
                IrNoiseGen node = new IrNoiseGen(gIdx, ns.xzScale(), constY);
                return intern(node, List.of("ng", gIdx, Double.doubleToRawLongBits(ns.xzScale()), Double.doubleToRawLongBits(constY)));
            }
            if (s instanceof NoiseFunction.ShiftedXzSampler ns) {
                int sx = lower(ns.shiftX(), y);
                int sz = lower(ns.shiftZ(), y);
                double constY = (double) y * ns.yScale();
                int fIdx = addNoiseYField(ns.noise(), constY);
                if (fIdx >= 0) {
                    IrShiftedXzY node = new IrShiftedXzY(fIdx, sx, sz, ns.xzScale());
                    return intern(node, List.of("sny", fIdx, sx, sz, Double.doubleToRawLongBits(ns.xzScale())));
                }
                int gIdx = addField(ns.noise(), INT_Noise);
                IrShiftedXzGen node = new IrShiftedXzGen(gIdx, sx, sz, ns.xzScale(), constY);
                return intern(node, List.of("sng", gIdx, sx, sz, Double.doubleToRawLongBits(ns.xzScale()), Double.doubleToRawLongBits(constY)));
            }
            // ShiftNoiseFunction$ShiftB$1 (via Mixin accessor)
            if ((Object) s instanceof ShiftBSamplerAccessor sb) {
                Noise noise = sb.freshgenerator$noise();
                int fIdx = addNoiseZ0Field(noise);
                if (fIdx >= 0) {
                    IrShiftBZ0 node = new IrShiftBZ0(fIdx);
                    return intern(node, node);
                }
                int gIdx = addField(noise, INT_Noise);
                IrShiftBGen node = new IrShiftBGen(gIdx);
                return intern(node, node);
            }
            // FastSpline
            if (s instanceof FastSpline.Ramp1D r) {
                int c = lower(r.coord(), y);
                if (nodes.get(c) instanceof IrConst cc) return internConst(r.eval(cc.v));
                IrRamp1D node = new IrRamp1D(c, r.loc0(), r.loc1(), r.val0(), r.val1(), r.d0(), r.d1(), r.span(), r.a(), r.b());
                return intern(node, List.of("ramp", c,
                        Float.floatToRawIntBits(r.loc0()), Float.floatToRawIntBits(r.loc1()),
                        Float.floatToRawIntBits(r.val0()), Float.floatToRawIntBits(r.val1()),
                        Float.floatToRawIntBits(r.d0()), Float.floatToRawIntBits(r.d1())));
            }
            if (s instanceof FastSpline.Curve1D cv) {
                int c = lower(cv.coord(), y);
                if (nodes.get(c) instanceof IrConst cc) return internConst(cv.eval(cc.v));
                int fIdx = addField(cv, INT_Curve1D);
                IrCurve1D node = new IrCurve1D(c, fIdx);
                return intern(node, node);
            }
            if (s instanceof FastSpline.MultiSampler ms) {
                DensitySampler[] coords = ms.coords();
                int[] cIds = new int[coords.length];
                for (int i = 0; i < coords.length; i++) cIds[i] = lower(coords[i], y);
                int rIdx = addMultiRoot(ms.root());
                IrMultiSpline node = new IrMultiSpline(cIds, rIdx);
                List<Integer> cList = new ArrayList<>(cIds.length);
                for (int cid : cIds) cList.add(cid);
                return intern(node, List.of("multi", rIdx, cList));
            }
            // Custom FreshGenerator samplers
            if (s instanceof LatticeDensity.Sampler ls) {
                int fIdx = addField(ls.nodes(), INT_LatticeNodes);
                IrLattice node = new IrLattice(fIdx);
                return intern(node, node);
            }
            if (s instanceof IslandClimateDensity.Sampler ic) {
                int loc = lower(ic.input(), y);
                int fIdx = addField(ic.model(), INT_IslandClimate);
                IrIslandClimate node = new IrIslandClimate(loc, fIdx, ic.min(), ic.max(), ic.moisture());
                return intern(node, List.of("ic", loc, fIdx, Float.floatToRawIntBits(ic.min()), Float.floatToRawIntBits(ic.max()), ic.moisture()));
            }
            if (s instanceof DuneDensity.Sampler ds) {
                int amp = lower(ds.amplitude(), y);
                int fIdx = addField(ds.field(), INT_DuneField);
                IrDune node = new IrDune(amp, fIdx);
                return intern(node, node);
            }
            if (s instanceof LandformDensity.Sampler lf) {
                int h = lower(lf.height(), y);
                int fIdx = addField(lf.world(), INT_LandformWorld);
                IrLandform node = new IrLandform(h, fIdx);
                return intern(node, node);
            }
            if (s instanceof CoastFormDensity.Sampler cf) {
                int in = lower(cf.input(), y);
                int fIdx = addField(cf.model(), INT_CoastForms);
                IrCoastForm node = new IrCoastForm(in, fIdx);
                return intern(node, node);
            }
            // Fallback opaque leaf
            if (ctxPoolFieldIdx < 0) {
                ctxPoolFieldIdx = addField(new SamplerContextPool(), INT_SamplerContextPool);
            }
            int fIdx = addField(s, INT_DensitySampler);
            IrOpaque node = new IrOpaque(fIdx, y);
            return intern(node, node);
        }

        private int internBin(int op, int l, int r, float extra) {
            if (nodes.get(l) instanceof IrConst lc && nodes.get(r) instanceof IrConst rc) {
                return internConst(switch (op) {
                    case OP_ADD -> lc.v + rc.v;
                    case OP_SUB -> lc.v - rc.v;
                    case OP_MUL -> lc.v == 0.0f ? 0.0f : lc.v * rc.v;
                    case OP_DIV -> lc.v == 0.0f ? 0.0f : lc.v / rc.v;
                    case OP_MIN -> lc.v <= extra ? lc.v : Math.min(lc.v, rc.v);
                    case OP_MAX -> lc.v >= extra ? lc.v : Math.max(lc.v, rc.v);
                    default -> throw new AssertionError();
                });
            }
            IrBin node = new IrBin(op, l, r, extra);
            return intern(node, List.of("bin", op, l, r, Float.floatToRawIntBits(extra)));
        }

        private int internBinConst(int cop, int child, float c) {
            if (nodes.get(child) instanceof IrConst cc) {
                return internConst(switch (cop) {
                    case COP_ADD -> cc.v + c;
                    case COP_SUB -> c - cc.v;
                    case COP_MUL -> cc.v * c;
                    case COP_DIV -> c / cc.v;
                    case COP_MIN -> Math.min(cc.v, c);
                    case COP_MAX -> Math.max(cc.v, c);
                    default -> throw new AssertionError();
                });
            }
            IrBinConst node = new IrBinConst(cop, child, c);
            return intern(node, List.of("bcon", cop, child, Float.floatToRawIntBits(c)));
        }

        private int internUnary(int uop, int child, float extra) {
            if (nodes.get(child) instanceof IrConst cc) {
                return internConst(switch (uop) {
                    case UOP_ABS -> Math.abs(cc.v);
                    case UOP_SQUARE -> Mth.square(cc.v);
                    case UOP_CUBE -> Mth.cube(cc.v);
                    case UOP_NEG -> -cc.v;
                    case UOP_SQRT -> Mth.sqrt(cc.v);
                    case UOP_SQUEEZE -> squeeze(cc.v);
                    case UOP_LEAKY_RELU -> cc.v > 0.0f ? cc.v : cc.v * extra;
                    case UOP_SIGN -> Math.signum(cc.v);
                    case UOP_LOG -> (float) Math.log(cc.v);
                    default -> throw new AssertionError();
                });
            }
            IrUnary node = new IrUnary(uop, child, extra);
            return intern(node, List.of("un", uop, child, Float.floatToRawIntBits(extra)));
        }

        // ---- Phase 2: Reachability, Use Counts, Size Splitting & Slot Assignment ----
        private void analyze() {
            int n = nodes.size();
            anyReach = new boolean[n];
            alwaysReach = new boolean[n];
            useCount = new int[n];
            slotOf = new int[n];
            Arrays.fill(slotOf, -1);
            splitSub = new boolean[n];

            anyReach[rootId] = true;
            alwaysReach[rootId] = true;
            for (int id = rootId; id >= 0; id--) {
                if (!anyReach[id]) continue;
                boolean alw = alwaysReach[id];
                IrNode node = nodes.get(id);
                switch (node) {
                    case IrBin b -> {
                        markChild(b.left, alw);
                        boolean rightAlw = alw && (b.op == OP_ADD || b.op == OP_SUB);
                        markChild(b.right, rightAlw);
                    }
                    case IrBinConst b -> markChild(b.child, alw);
                    case IrUnary u -> markChild(u.child, alw);
                    case IrClamp c -> markChild(c.child, alw);
                    case IrLerp l -> {
                        markChild(l.alpha, alw);
                        markChild(l.first, false);
                        markChild(l.second, false);
                    }
                    case IrLerpConstFirst l -> {
                        markChild(l.alpha, alw);
                        markChild(l.second, false);
                    }
                    case IrLerpConstSecond l -> {
                        markChild(l.alpha, alw);
                        markChild(l.first, false);
                    }
                    case IrRangeChoice rc -> {
                        markChild(rc.in, alw);
                        markChild(rc.inRange, false);
                        markChild(rc.outRange, false);
                    }
                    case IrRangeChoiceConst rc -> markChild(rc.in, alw);
                    case IrRoundInt r -> markChild(r.child, alw);
                    case IrRoundMul r -> {
                        markChild(r.child, alw);
                        markChild(r.mult, alw);
                    }
                    case IrShiftedXzY sn -> {
                        markChild(sn.sx, alw);
                        markChild(sn.sz, alw);
                    }
                    case IrShiftedXzGen sn -> {
                        markChild(sn.sx, alw);
                        markChild(sn.sz, alw);
                    }
                    case IrRamp1D r -> markChild(r.coord, alw);
                    case IrCurve1D c -> markChild(c.coord, alw);
                    case IrMultiSpline ms -> {
                        FastSpline.Node mroot = multiRoots.get(ms.rootIdx);
                        int rootCoord = -1;
                        if (mroot instanceof FastSpline.LeafBranchNode lb) rootCoord = lb.coordIndex;
                        else if (mroot instanceof FastSpline.BranchNode br) rootCoord = br.coordIndex();
                        for (int i = 0; i < ms.coordIds.length; i++) {
                            int cid = ms.coordIds[i];
                            anyReach[cid] = true;
                            if (alw && i == rootCoord) alwaysReach[cid] = true;
                            useCount[cid] += 2;
                        }
                    }
                    case IrIslandClimate ic -> markChild(ic.local, alw);
                    case IrDune d -> markChild(d.amp, alw);
                    case IrLandform lf -> markChild(lf.height, alw);
                    case IrCoastForm cf -> markChild(cf.input, alw);
                    case IrConst _, IrNoiseY _, IrNoiseGen _, IrShiftBZ0 _, IrShiftBGen _, IrLattice _, IrGradXZ _, IrOpaque _ -> { }
                }
            }

            // Bottom-up inline cost & slot/helper promotion
            int[] cost = new int[n];
            for (int id = 0; id <= rootId; id++) {
                if (!anyReach[id]) continue;
                IrNode node = nodes.get(id);
                if (node instanceof IrConst) {
                    cost[id] = 1;
                    continue;
                }
                int own = ownCost(node, cost);
                boolean shared = (id != rootId) && (useCount[id] >= 2);
                int minSharedCost = alwaysReach[id] ? UNCOND_SLOT_MIN_COST : COND_SLOT_MIN_COST;
                if (shared && (own >= minSharedCost || (useCount[id] >= 4 && own >= 6))) {
                    slotOf[id] = 0; // placeholder; assigned final index below
                    cost[id] = 2;
                } else if (id != rootId && own > SUBTREE_SPLIT_LIMIT) {
                    if (alwaysReach[id]) {
                        slotOf[id] = 0;
                    } else {
                        splitSub[id] = true;
                    }
                    cost[id] = 2;
                } else {
                    cost[id] = own;
                }
            }

            int u = 0;
            for (int id = 0; id < rootId; id++) {
                if (slotOf[id] == 0 && alwaysReach[id]) {
                    slotOf[id] = u++;
                }
            }
            int c = 0;
            for (int id = 0; id < rootId; id++) {
                if (slotOf[id] == 0 && !alwaysReach[id]) {
                    slotOf[id] = u + (c++);
                }
            }
            this.numUncondSlots = u;
            this.numCondSlots = c;
            this.numWords = (c + 63) >>> 6;
            this.needScratch = (u + c) > 0;
        }

        private void markChild(int cid, boolean alw) {
            anyReach[cid] = true;
            if (alw) alwaysReach[cid] = true;
            useCount[cid]++;
        }

        /** Cost estimate used for slot promotion and method-size splitting.
         * Expensive external calls (noise, spline, lattice, world models, opaque) always score >= 12 so shared
         * instances are guaranteed to get a scratch slot and never evaluate twice. */
        private int ownCost(IrNode node, int[] cost) {
            return switch (node) {
                case IrConst _ -> 1;
                case IrBin b -> 2 + cost[b.left] + cost[b.right];
                case IrBinConst b -> 2 + cost[b.child];
                case IrUnary u -> 2 + cost[u.child];
                case IrClamp c -> 3 + cost[c.child];
                case IrLerp l -> 6 + cost[l.alpha] + cost[l.first] + cost[l.second];
                case IrLerpConstFirst l -> 5 + cost[l.alpha] + cost[l.second];
                case IrLerpConstSecond l -> 5 + cost[l.alpha] + cost[l.first];
                case IrRangeChoice rc -> 5 + cost[rc.in] + cost[rc.inRange] + cost[rc.outRange];
                case IrRangeChoiceConst rc -> 4 + cost[rc.in];
                case IrRoundInt r -> 3 + cost[r.child];
                case IrRoundMul r -> 3 + cost[r.child] + cost[r.mult];
                case IrGradXZ _ -> 4;
                case IrNoiseY _, IrNoiseGen _, IrShiftBZ0 _, IrShiftBGen _, IrLattice _, IrOpaque _ -> 12;
                case IrShiftedXzY sn -> 12 + cost[sn.sx] + cost[sn.sz];
                case IrShiftedXzGen sn -> 12 + cost[sn.sx] + cost[sn.sz];
                case IrRamp1D r -> 10 + cost[r.coord];
                case IrCurve1D c -> 12 + cost[c.coord];
                case IrMultiSpline _ -> 18;
                case IrIslandClimate ic -> 12 + cost[ic.local];
                case IrDune d -> 12 + cost[d.amp];
                case IrLandform lf -> 12 + cost[lf.height];
                case IrCoastForm cf -> 12 + cost[cf.input];
            };
        }

        // ---- Phase 3: Bytecode Emission via ASM ----
        private String helperDesc() {
            return needScratch ? DESC_IIFA_LA_F : DESC_II_F;
        }

        private byte[] emitClass() {
            List<List<Integer>> eagerStages = new ArrayList<>();
            List<Integer> curStage = new ArrayList<>();
            int curOps = 0;
            for (int id = 0; id < rootId; id++) {
                if (slotOf[id] >= 0 && alwaysReach[id]) {
                    int opEst = exprOpEst(id);
                    if (!curStage.isEmpty() && curOps + opEst > EAGER_STAGE_OP_LIMIT) {
                        eagerStages.add(curStage);
                        curStage = new ArrayList<>();
                        curOps = 0;
                    }
                    curStage.add(id);
                    curOps += opEst;
                }
            }
            if (!curStage.isEmpty()) eagerStages.add(curStage);

            // Pre-register MultiSpline LeafBranchNode / locs[] fields BEFORE writing fields & constructor
            for (int id = 0; id <= rootId; id++) {
                if (anyReach[id] && nodes.get(id) instanceof IrMultiSpline ms) {
                    collectMultiFields(multiRoots.get(ms.rootIdx));
                }
            }

            final String selfName = this.thisInternal;
            ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES) {
                @Override
                protected String getCommonSuperClass(String type1, String type2) {
                    if (type1.equals(selfName) || type2.equals(selfName)) return INT_Object;
                    return super.getCommonSuperClass(type1, type2);
                }
            };
            cw.visit(Opcodes.V25, ACC_PUBLIC | ACC_FINAL | ACC_SUPER, selfName, null, INT_Object, new String[]{INT_Float2D});

            // Instance fields
            for (FieldRef f : fields) {
                cw.visitField(ACC_PRIVATE | ACC_FINAL, f.name, f.desc, null, null).visitEnd();
            }

            // Constructor(Object[] args)
            {
                MethodVisitor mv = cw.visitMethod(ACC_PUBLIC, "<init>", DESC_ObjArr_V, null, null);
                mv.visitCode();
                mv.visitVarInsn(ALOAD, 0);
                mv.visitMethodInsn(INVOKESPECIAL, INT_Object, "<init>", DESC_V, false);
                for (int i = 0; i < fields.size(); i++) {
                    FieldRef f = fields.get(i);
                    mv.visitVarInsn(ALOAD, 0);
                    mv.visitVarInsn(ALOAD, 1);
                    emitInt(mv, i);
                    mv.visitInsn(AALOAD);
                    mv.visitTypeInsn(CHECKCAST, f.castType);
                    mv.visitFieldInsn(PUTFIELD, selfName, f.name, f.desc);
                }
                mv.visitInsn(RETURN);
                mv.visitMaxs(0, 0);
                mv.visitEnd();
            }

            // public float sample(int x, int z)
            {
                MethodVisitor mv = cw.visitMethod(ACC_PUBLIC, "sample", DESC_II_F, null, null);
                mv.visitCode();
                if (!needScratch) {
                    LocalAlloc alloc = new LocalAlloc(3);
                    emitExpr(mv, rootId, alloc, false);
                    mv.visitInsn(FRETURN);
                } else {
                    Label tryStart = new Label();
                    Label tryEnd = new Label();
                    Label catchHandler = new Label();
                    mv.visitTryCatchBlock(tryStart, tryEnd, catchHandler, null);
                    // locals: 0=this, 1=x, 2=z, 3=Scratch, 4=float[] v, 5=long[] m, 6=res
                    emitInt(mv, numUncondSlots + numCondSlots);
                    emitInt(mv, numWords);
                    mv.visitMethodInsn(INVOKESTATIC, INT_Compiler, "acquireScratch", DESC_II_Scratch, false);
                    mv.visitVarInsn(ASTORE, 3);

                    mv.visitLabel(tryStart);
                    mv.visitVarInsn(ALOAD, 3);
                    mv.visitFieldInsn(GETFIELD, INT_Scratch, "vals", "[F");
                    mv.visitVarInsn(ASTORE, 4);
                    mv.visitVarInsn(ALOAD, 3);
                    mv.visitFieldInsn(GETFIELD, INT_Scratch, "mask", "[J");
                    mv.visitVarInsn(ASTORE, 5);
                    for (int s = 0; s < eagerStages.size(); s++) {
                        mv.visitVarInsn(ALOAD, 0);
                        mv.visitVarInsn(ILOAD, 1);
                        mv.visitVarInsn(ILOAD, 2);
                        mv.visitVarInsn(ALOAD, 4);
                        mv.visitVarInsn(ALOAD, 5);
                        mv.visitMethodInsn(INVOKEVIRTUAL, selfName, "eager_" + s, DESC_IIFA_LA_V, false);
                    }
                    mv.visitVarInsn(ALOAD, 0);
                    mv.visitVarInsn(ILOAD, 1);
                    mv.visitVarInsn(ILOAD, 2);
                    mv.visitVarInsn(ALOAD, 4);
                    mv.visitVarInsn(ALOAD, 5);
                    mv.visitMethodInsn(INVOKEVIRTUAL, selfName, "evalRoot", DESC_IIFA_LA_F, false);
                    mv.visitVarInsn(FSTORE, 6);
                    mv.visitLabel(tryEnd);

                    mv.visitVarInsn(ALOAD, 3);
                    mv.visitMethodInsn(INVOKESTATIC, INT_Compiler, "releaseScratch", DESC_Scratch_V, false);
                    mv.visitVarInsn(FLOAD, 6);
                    mv.visitInsn(FRETURN);

                    mv.visitLabel(catchHandler);
                    mv.visitVarInsn(ASTORE, 7);
                    mv.visitVarInsn(ALOAD, 3);
                    mv.visitMethodInsn(INVOKESTATIC, INT_Compiler, "releaseScratch", DESC_Scratch_V, false);
                    mv.visitVarInsn(ALOAD, 7);
                    mv.visitInsn(ATHROW);
                }
                mv.visitMaxs(0, 0);
                mv.visitEnd();
            }

            // Root evaluator when needScratch
            if (needScratch) {
                MethodVisitor mv = cw.visitMethod(ACC_PRIVATE, "evalRoot", DESC_IIFA_LA_F, null, null);
                mv.visitCode();
                LocalAlloc alloc = new LocalAlloc(5);
                emitExpr(mv, rootId, alloc, true);
                mv.visitInsn(FRETURN);
                mv.visitMaxs(0, 0);
                mv.visitEnd();
            }

            // Eager stages
            for (int s = 0; s < eagerStages.size(); s++) {
                List<Integer> stage = eagerStages.get(s);
                MethodVisitor mv = cw.visitMethod(ACC_PRIVATE, "eager_" + s, DESC_IIFA_LA_V, null, null);
                mv.visitCode();
                LocalAlloc alloc = new LocalAlloc(5);
                for (int id : stage) {
                    int slot = slotOf[id];
                    mv.visitVarInsn(ALOAD, 3);
                    emitInt(mv, slot);
                    emitExpr(mv, id, alloc, true);
                    mv.visitInsn(FASTORE);
                }
                mv.visitInsn(RETURN);
                mv.visitMaxs(0, 0);
                mv.visitEnd();
            }

            // Conditional shared lazy getters: get_<slot>
            for (int id = 0; id < rootId; id++) {
                if (slotOf[id] >= numUncondSlots) {
                    int slot = slotOf[id];
                    int bitIndex = slot - numUncondSlots;
                    int wordIdx = bitIndex >>> 6;
                    long bitMask = 1L << (bitIndex & 63);
                    MethodVisitor mv = cw.visitMethod(ACC_PRIVATE, "get_" + slot, DESC_IIFA_LA_F, null, null);
                    mv.visitCode();
                    LocalAlloc alloc = new LocalAlloc(5);
                    Label miss = new Label();
                    // if ((m[wordIdx] & bitMask) != 0L) return v[slot];
                    mv.visitVarInsn(ALOAD, 4);
                    emitInt(mv, wordIdx);
                    mv.visitInsn(LALOAD);
                    emitLong(mv, bitMask);
                    mv.visitInsn(LAND);
                    mv.visitInsn(LCONST_0);
                    mv.visitInsn(LCMP);
                    mv.visitJumpInsn(IFEQ, miss);
                    mv.visitVarInsn(ALOAD, 3);
                    emitInt(mv, slot);
                    mv.visitInsn(FALOAD);
                    mv.visitInsn(FRETURN);

                    mv.visitLabel(miss);
                    int resLoc = alloc.next();
                    emitExpr(mv, id, alloc, true);
                    mv.visitVarInsn(FSTORE, resLoc);
                    mv.visitVarInsn(ALOAD, 3);
                    emitInt(mv, slot);
                    mv.visitVarInsn(FLOAD, resLoc);
                    mv.visitInsn(FASTORE);
                    // m[wordIdx] |= bitMask; (re-read m[wordIdx] after children ran!)
                    mv.visitVarInsn(ALOAD, 4);
                    emitInt(mv, wordIdx);
                    mv.visitVarInsn(ALOAD, 4);
                    emitInt(mv, wordIdx);
                    mv.visitInsn(LALOAD);
                    emitLong(mv, bitMask);
                    mv.visitInsn(LOR);
                    mv.visitInsn(LASTORE);
                    mv.visitVarInsn(FLOAD, resLoc);
                    mv.visitInsn(FRETURN);
                    mv.visitMaxs(0, 0);
                    mv.visitEnd();
                }
            }

            // Single-use split sub-expression helpers: sub_<id>
            for (int id = 0; id < rootId; id++) {
                if (splitSub[id]) {
                    MethodVisitor mv = cw.visitMethod(ACC_PRIVATE, "sub_" + id, helperDesc(), null, null);
                    mv.visitCode();
                    LocalAlloc alloc = new LocalAlloc(needScratch ? 5 : 3);
                    emitExpr(mv, id, alloc, needScratch);
                    mv.visitInsn(FRETURN);
                    mv.visitMaxs(0, 0);
                    mv.visitEnd();
                }
            }

            // Deferred MultiSpline sub-branch helpers
            for (int i = 0; i < pendingMultiSubs.size(); i++) {
                PendingSub ps = pendingMultiSubs.get(i);
                MethodVisitor mv = cw.visitMethod(ACC_PRIVATE, ps.name, helperDesc(), null, null);
                mv.visitCode();
                LocalAlloc alloc = new LocalAlloc(needScratch ? 5 : 3);
                emitMultiNode(mv, ps.coordIds, ps.node, alloc, needScratch, false);
                mv.visitInsn(FRETURN);
                mv.visitMaxs(0, 0);
                mv.visitEnd();
            }

            cw.visitEnd();
            return cw.toByteArray();
        }

        private void collectMultiFields(FastSpline.Node node) {
            if (node instanceof FastSpline.LeafBranchNode lb) {
                addField(lb, INT_LeafBranch);
            } else if (node instanceof FastSpline.BranchNode br) {
                addField(br.locs(), "[F");
                for (FastSpline.Node child : br.children()) collectMultiFields(child);
            }
        }

        private int exprOpEst(int id) {
            IrNode node = nodes.get(id);
            return switch (node) {
                case IrConst _ -> 1;
                case IrBin b -> 2 + refEst(b.left) + refEst(b.right);
                case IrBinConst b -> 2 + refEst(b.child);
                case IrUnary u -> 2 + refEst(u.child);
                case IrClamp c -> 3 + refEst(c.child);
                case IrLerp l -> 6 + refEst(l.alpha) + refEst(l.first) + refEst(l.second);
                case IrLerpConstFirst l -> 5 + refEst(l.alpha) + refEst(l.second);
                case IrLerpConstSecond l -> 5 + refEst(l.alpha) + refEst(l.first);
                case IrRangeChoice rc -> 5 + refEst(rc.in) + refEst(rc.inRange) + refEst(rc.outRange);
                case IrRangeChoiceConst rc -> 4 + refEst(rc.in);
                case IrRoundInt r -> 3 + refEst(r.child);
                case IrRoundMul r -> 3 + refEst(r.child) + refEst(r.mult);
                case IrShiftedXzY sn -> 5 + refEst(sn.sx) + refEst(sn.sz);
                case IrShiftedXzGen sn -> 6 + refEst(sn.sx) + refEst(sn.sz);
                case IrRamp1D r -> 10 + refEst(r.coord);
                case IrCurve1D c -> 4 + refEst(c.coord);
                case IrMultiSpline _ -> 15;
                case IrIslandClimate ic -> 6 + refEst(ic.local);
                case IrDune d -> 6 + refEst(d.amp);
                case IrLandform lf -> 5 + refEst(lf.height);
                case IrCoastForm cf -> 5 + refEst(cf.input);
                default -> 4;
            };
        }

        private int refEst(int id) {
            if (slotOf[id] >= 0 || splitSub[id]) return 1;
            return exprOpEst(id);
        }

        private static final class LocalAlloc {
            private int next;
            LocalAlloc(int start) { this.next = start; }
            int next() { return next++; }
        }

        private static void emitInt(MethodVisitor mv, int v) {
            if (v >= -1 && v <= 5) mv.visitInsn(ICONST_0 + v);
            else if (v >= Byte.MIN_VALUE && v <= Byte.MAX_VALUE) mv.visitIntInsn(BIPUSH, v);
            else if (v >= Short.MIN_VALUE && v <= Short.MAX_VALUE) mv.visitIntInsn(SIPUSH, v);
            else mv.visitLdcInsn(v);
        }

        private static void emitFloat(MethodVisitor mv, float v) {
            int bits = Float.floatToRawIntBits(v);
            if (bits == 0) mv.visitInsn(FCONST_0); // preserves -0.0f via LDC
            else if (v == 1.0f) mv.visitInsn(FCONST_1);
            else if (v == 2.0f) mv.visitInsn(FCONST_2);
            else mv.visitLdcInsn(v);
        }

        private static void emitDouble(MethodVisitor mv, double v) {
            long bits = Double.doubleToRawLongBits(v);
            if (bits == 0L) mv.visitInsn(DCONST_0); // preserves -0.0d via LDC
            else if (v == 1.0d) mv.visitInsn(DCONST_1);
            else mv.visitLdcInsn(v);
        }

        private static void emitLong(MethodVisitor mv, long v) {
            if (v == 0L) mv.visitInsn(LCONST_0);
            else if (v == 1L) mv.visitInsn(LCONST_1);
            else mv.visitLdcInsn(v);
        }

        private void emitRef(MethodVisitor mv, int id, LocalAlloc alloc, boolean hasScratch) {
            int slot = slotOf[id];
            if (slot >= 0) {
                if (slot < numUncondSlots) {
                    mv.visitVarInsn(ALOAD, 3);
                    emitInt(mv, slot);
                    mv.visitInsn(FALOAD);
                } else {
                    mv.visitVarInsn(ALOAD, 0);
                    mv.visitVarInsn(ILOAD, 1);
                    mv.visitVarInsn(ILOAD, 2);
                    mv.visitVarInsn(ALOAD, 3);
                    mv.visitVarInsn(ALOAD, 4);
                    mv.visitMethodInsn(INVOKEVIRTUAL, thisInternal, "get_" + slot, DESC_IIFA_LA_F, false);
                }
                return;
            }
            if (splitSub[id]) {
                mv.visitVarInsn(ALOAD, 0);
                mv.visitVarInsn(ILOAD, 1);
                mv.visitVarInsn(ILOAD, 2);
                if (hasScratch) {
                    mv.visitVarInsn(ALOAD, 3);
                    mv.visitVarInsn(ALOAD, 4);
                }
                mv.visitMethodInsn(INVOKEVIRTUAL, thisInternal, "sub_" + id, helperDesc(), false);
                return;
            }
            emitExpr(mv, id, alloc, hasScratch);
        }

        private void emitExpr(MethodVisitor mv, int id, LocalAlloc alloc, boolean hasScratch) {
            IrNode node = nodes.get(id);
            switch (node) {
                case IrConst c -> emitFloat(mv, c.v);
                case IrBin b -> emitBin(mv, b, alloc, hasScratch);
                case IrBinConst b -> emitBinConst(mv, b, alloc, hasScratch);
                case IrUnary u -> emitUnary(mv, u, alloc, hasScratch);
                case IrClamp c -> {
                    emitRef(mv, c.child, alloc, hasScratch);
                    emitFloat(mv, c.min);
                    emitFloat(mv, c.max);
                    mv.visitMethodInsn(INVOKESTATIC, "java/lang/Math", "clamp", DESC_FFF_F, false);
                }
                case IrLerp l -> {
                    int tmpA = alloc.next();
                    emitRef(mv, l.alpha, alloc, hasScratch);
                    mv.visitVarInsn(FSTORE, tmpA);
                    Label notZero = new Label(), doLerp = new Label(), done = new Label();
                    mv.visitVarInsn(FLOAD, tmpA); mv.visitInsn(FCONST_0); mv.visitInsn(FCMPL); mv.visitJumpInsn(IFNE, notZero);
                    emitRef(mv, l.first, alloc, hasScratch);
                    mv.visitJumpInsn(GOTO, done);
                    mv.visitLabel(notZero);
                    mv.visitVarInsn(FLOAD, tmpA); mv.visitInsn(FCONST_1); mv.visitInsn(FCMPL); mv.visitJumpInsn(IFNE, doLerp);
                    emitRef(mv, l.second, alloc, hasScratch);
                    mv.visitJumpInsn(GOTO, done);
                    mv.visitLabel(doLerp);
                    mv.visitVarInsn(FLOAD, tmpA);
                    emitRef(mv, l.first, alloc, hasScratch);
                    emitRef(mv, l.second, alloc, hasScratch);
                    mv.visitMethodInsn(INVOKESTATIC, INT_Mth, "lerp", DESC_FFF_F, false);
                    mv.visitLabel(done);
                }
                case IrLerpConstFirst l -> {
                    int tmpA = alloc.next();
                    emitRef(mv, l.alpha, alloc, hasScratch);
                    mv.visitVarInsn(FSTORE, tmpA);
                    Label notZero = new Label(), doLerp = new Label(), done = new Label();
                    mv.visitVarInsn(FLOAD, tmpA); mv.visitInsn(FCONST_0); mv.visitInsn(FCMPL); mv.visitJumpInsn(IFNE, notZero);
                    emitFloat(mv, l.first);
                    mv.visitJumpInsn(GOTO, done);
                    mv.visitLabel(notZero);
                    mv.visitVarInsn(FLOAD, tmpA); mv.visitInsn(FCONST_1); mv.visitInsn(FCMPL); mv.visitJumpInsn(IFNE, doLerp);
                    emitRef(mv, l.second, alloc, hasScratch);
                    mv.visitJumpInsn(GOTO, done);
                    mv.visitLabel(doLerp);
                    mv.visitVarInsn(FLOAD, tmpA);
                    emitFloat(mv, l.first);
                    emitRef(mv, l.second, alloc, hasScratch);
                    mv.visitMethodInsn(INVOKESTATIC, INT_Mth, "lerp", DESC_FFF_F, false);
                    mv.visitLabel(done);
                }
                case IrLerpConstSecond l -> {
                    int tmpA = alloc.next();
                    emitRef(mv, l.alpha, alloc, hasScratch);
                    mv.visitVarInsn(FSTORE, tmpA);
                    Label notZero = new Label(), doLerp = new Label(), done = new Label();
                    mv.visitVarInsn(FLOAD, tmpA); mv.visitInsn(FCONST_0); mv.visitInsn(FCMPL); mv.visitJumpInsn(IFNE, notZero);
                    emitRef(mv, l.first, alloc, hasScratch);
                    mv.visitJumpInsn(GOTO, done);
                    mv.visitLabel(notZero);
                    mv.visitVarInsn(FLOAD, tmpA); mv.visitInsn(FCONST_1); mv.visitInsn(FCMPL); mv.visitJumpInsn(IFNE, doLerp);
                    emitFloat(mv, l.second);
                    mv.visitJumpInsn(GOTO, done);
                    mv.visitLabel(doLerp);
                    mv.visitVarInsn(FLOAD, tmpA);
                    emitRef(mv, l.first, alloc, hasScratch);
                    emitFloat(mv, l.second);
                    mv.visitMethodInsn(INVOKESTATIC, INT_Mth, "lerp", DESC_FFF_F, false);
                    mv.visitLabel(done);
                }
                case IrRangeChoice rc -> {
                    int tmp = alloc.next();
                    emitRef(mv, rc.in, alloc, hasScratch);
                    mv.visitVarInsn(FSTORE, tmp);
                    Label outLbl = new Label(), done = new Label();
                    mv.visitVarInsn(FLOAD, tmp); emitFloat(mv, rc.min); mv.visitInsn(FCMPL); mv.visitJumpInsn(IFLT, outLbl);
                    mv.visitVarInsn(FLOAD, tmp); emitFloat(mv, rc.max); mv.visitInsn(FCMPG); mv.visitJumpInsn(IFGE, outLbl);
                    emitRef(mv, rc.inRange, alloc, hasScratch);
                    mv.visitJumpInsn(GOTO, done);
                    mv.visitLabel(outLbl);
                    emitRef(mv, rc.outRange, alloc, hasScratch);
                    mv.visitLabel(done);
                }
                case IrRangeChoiceConst rc -> {
                    int tmp = alloc.next();
                    emitRef(mv, rc.in, alloc, hasScratch);
                    mv.visitVarInsn(FSTORE, tmp);
                    Label outLbl = new Label(), done = new Label();
                    mv.visitVarInsn(FLOAD, tmp); emitFloat(mv, rc.min); mv.visitInsn(FCMPL); mv.visitJumpInsn(IFLT, outLbl);
                    mv.visitVarInsn(FLOAD, tmp); emitFloat(mv, rc.max); mv.visitInsn(FCMPG); mv.visitJumpInsn(IFGE, outLbl);
                    emitFloat(mv, rc.inVal);
                    mv.visitJumpInsn(GOTO, done);
                    mv.visitLabel(outLbl);
                    emitFloat(mv, rc.outVal);
                    mv.visitLabel(done);
                }
                case IrRoundInt r -> {
                    emitRef(mv, r.child, alloc, hasScratch);
                    emitInt(mv, r.typeOrd);
                    mv.visitMethodInsn(INVOKESTATIC, INT_Compiler, "roundInt", DESC_FI_F, false);
                }
                case IrRoundMul r -> {
                    emitRef(mv, r.child, alloc, hasScratch);
                    emitRef(mv, r.mult, alloc, hasScratch);
                    emitInt(mv, r.typeOrd);
                    mv.visitMethodInsn(INVOKESTATIC, INT_Compiler, "roundMul", DESC_FFI_F, false);
                }
                case IrNoiseY n -> {
                    FieldRef f = fields.get(n.fieldIdx);
                    mv.visitVarInsn(ALOAD, 0); mv.visitFieldInsn(GETFIELD, thisInternal, f.name, f.desc);
                    mv.visitVarInsn(ILOAD, 1); mv.visitInsn(I2D);
                    if (n.xzScale != 1.0) { emitDouble(mv, n.xzScale); mv.visitInsn(DMUL); }
                    mv.visitVarInsn(ILOAD, 2); mv.visitInsn(I2D);
                    if (n.xzScale != 1.0) { emitDouble(mv, n.xzScale); mv.visitInsn(DMUL); }
                    mv.visitMethodInsn(INVOKEVIRTUAL, INT_FastPerlin, "get", DESC_DD_F, false);
                }
                case IrNoiseGen n -> {
                    FieldRef f = fields.get(n.fieldIdx);
                    mv.visitVarInsn(ALOAD, 0); mv.visitFieldInsn(GETFIELD, thisInternal, f.name, f.desc);
                    mv.visitVarInsn(ILOAD, 1); mv.visitInsn(I2D);
                    if (n.xzScale != 1.0) { emitDouble(mv, n.xzScale); mv.visitInsn(DMUL); }
                    emitDouble(mv, n.constY);
                    mv.visitVarInsn(ILOAD, 2); mv.visitInsn(I2D);
                    if (n.xzScale != 1.0) { emitDouble(mv, n.xzScale); mv.visitInsn(DMUL); }
                    mv.visitMethodInsn(INVOKEINTERFACE, INT_Noise, "get", DESC_DDD_F, true);
                }
                case IrShiftedXzY n -> {
                    FieldRef f = fields.get(n.fieldIdx);
                    mv.visitVarInsn(ALOAD, 0); mv.visitFieldInsn(GETFIELD, thisInternal, f.name, f.desc);
                    mv.visitVarInsn(ILOAD, 1); mv.visitInsn(I2D);
                    if (n.xzScale != 1.0) { emitDouble(mv, n.xzScale); mv.visitInsn(DMUL); }
                    emitRef(mv, n.sx, alloc, hasScratch); mv.visitInsn(F2D); mv.visitInsn(DADD);
                    mv.visitVarInsn(ILOAD, 2); mv.visitInsn(I2D);
                    if (n.xzScale != 1.0) { emitDouble(mv, n.xzScale); mv.visitInsn(DMUL); }
                    emitRef(mv, n.sz, alloc, hasScratch); mv.visitInsn(F2D); mv.visitInsn(DADD);
                    mv.visitMethodInsn(INVOKEVIRTUAL, INT_FastPerlin, "get", DESC_DD_F, false);
                }
                case IrShiftedXzGen n -> {
                    FieldRef f = fields.get(n.fieldIdx);
                    mv.visitVarInsn(ALOAD, 0); mv.visitFieldInsn(GETFIELD, thisInternal, f.name, f.desc);
                    mv.visitVarInsn(ILOAD, 1); mv.visitInsn(I2D);
                    if (n.xzScale != 1.0) { emitDouble(mv, n.xzScale); mv.visitInsn(DMUL); }
                    emitRef(mv, n.sx, alloc, hasScratch); mv.visitInsn(F2D); mv.visitInsn(DADD);
                    emitDouble(mv, n.constY);
                    mv.visitVarInsn(ILOAD, 2); mv.visitInsn(I2D);
                    if (n.xzScale != 1.0) { emitDouble(mv, n.xzScale); mv.visitInsn(DMUL); }
                    emitRef(mv, n.sz, alloc, hasScratch); mv.visitInsn(F2D); mv.visitInsn(DADD);
                    mv.visitMethodInsn(INVOKEINTERFACE, INT_Noise, "get", DESC_DDD_F, true);
                }
                case IrShiftBZ0 n -> {
                    FieldRef f = fields.get(n.fieldIdx);
                    mv.visitVarInsn(ALOAD, 0); mv.visitFieldInsn(GETFIELD, thisInternal, f.name, f.desc);
                    mv.visitVarInsn(ILOAD, 2); mv.visitInsn(I2D); emitDouble(mv, 0.25d); mv.visitInsn(DMUL);
                    mv.visitVarInsn(ILOAD, 1); mv.visitInsn(I2D); emitDouble(mv, 0.25d); mv.visitInsn(DMUL);
                    mv.visitMethodInsn(INVOKEVIRTUAL, INT_FastPerlinZ0, "get", DESC_DD_F, false);
                    emitFloat(mv, 4.0f); mv.visitInsn(FMUL);
                }
                case IrShiftBGen n -> {
                    FieldRef f = fields.get(n.fieldIdx);
                    mv.visitVarInsn(ALOAD, 0); mv.visitFieldInsn(GETFIELD, thisInternal, f.name, f.desc);
                    mv.visitVarInsn(ILOAD, 2); mv.visitInsn(I2D); emitDouble(mv, 0.25d); mv.visitInsn(DMUL);
                    mv.visitVarInsn(ILOAD, 1); mv.visitInsn(I2D); emitDouble(mv, 0.25d); mv.visitInsn(DMUL);
                    mv.visitInsn(DCONST_0);
                    mv.visitMethodInsn(INVOKEINTERFACE, INT_Noise, "get", DESC_DDD_F, true);
                    emitFloat(mv, 4.0f); mv.visitInsn(FMUL);
                }
                case IrRamp1D r -> {
                    int tmpC = alloc.next(), tmpT = alloc.next();
                    emitRef(mv, r.coord, alloc, hasScratch);
                    mv.visitVarInsn(FSTORE, tmpC);
                    Label notNaN = new Label(), notLow = new Label(), inSeg = new Label(), done = new Label();
                    mv.visitVarInsn(FLOAD, tmpC); mv.visitVarInsn(FLOAD, tmpC); mv.visitInsn(FCMPG); mv.visitJumpInsn(IFEQ, notNaN);
                    emitFloat(mv, Float.NaN);
                    mv.visitJumpInsn(GOTO, done);
                    mv.visitLabel(notNaN);
                    mv.visitVarInsn(FLOAD, tmpC); emitFloat(mv, r.loc0); mv.visitInsn(FCMPG); mv.visitJumpInsn(IFGE, notLow);
                    if (r.d0 == 0.0f) {
                        emitFloat(mv, r.val0);
                    } else {
                        emitFloat(mv, r.val0); emitFloat(mv, r.d0);
                        mv.visitVarInsn(FLOAD, tmpC); emitFloat(mv, r.loc0); mv.visitInsn(FSUB);
                        mv.visitInsn(FMUL); mv.visitInsn(FADD);
                    }
                    mv.visitJumpInsn(GOTO, done);
                    mv.visitLabel(notLow);
                    mv.visitVarInsn(FLOAD, tmpC); emitFloat(mv, r.loc1); mv.visitInsn(FCMPG); mv.visitJumpInsn(IFLT, inSeg);
                    if (r.d1 == 0.0f) {
                        emitFloat(mv, r.val1);
                    } else {
                        emitFloat(mv, r.val1); emitFloat(mv, r.d1);
                        mv.visitVarInsn(FLOAD, tmpC); emitFloat(mv, r.loc1); mv.visitInsn(FSUB);
                        mv.visitInsn(FMUL); mv.visitInsn(FADD);
                    }
                    mv.visitJumpInsn(GOTO, done);
                    mv.visitLabel(inSeg);
                    mv.visitVarInsn(FLOAD, tmpC); emitFloat(mv, r.loc0); mv.visitInsn(FSUB);
                    emitFloat(mv, r.span); mv.visitInsn(FDIV); mv.visitVarInsn(FSTORE, tmpT);
                    mv.visitVarInsn(FLOAD, tmpT); emitFloat(mv, r.val0); emitFloat(mv, r.val1);
                    mv.visitMethodInsn(INVOKESTATIC, INT_Mth, "lerp", DESC_FFF_F, false);
                    mv.visitVarInsn(FLOAD, tmpT); mv.visitInsn(FCONST_1); mv.visitVarInsn(FLOAD, tmpT); mv.visitInsn(FSUB); mv.visitInsn(FMUL);
                    mv.visitVarInsn(FLOAD, tmpT); emitFloat(mv, r.a); emitFloat(mv, r.b);
                    mv.visitMethodInsn(INVOKESTATIC, INT_Mth, "lerp", DESC_FFF_F, false);
                    mv.visitInsn(FMUL); mv.visitInsn(FADD);
                    mv.visitLabel(done);
                }
                case IrCurve1D c -> {
                    FieldRef f = fields.get(c.fieldIdx);
                    mv.visitVarInsn(ALOAD, 0); mv.visitFieldInsn(GETFIELD, thisInternal, f.name, f.desc);
                    emitRef(mv, c.coord, alloc, hasScratch);
                    mv.visitMethodInsn(INVOKEVIRTUAL, INT_Curve1D, "eval", DESC_F_F, false);
                }
                case IrMultiSpline ms -> emitMultiNode(mv, ms.coordIds, multiRoots.get(ms.rootIdx), alloc, hasScratch, true);
                case IrLattice l -> {
                    FieldRef f = fields.get(l.fieldIdx);
                    mv.visitVarInsn(ALOAD, 0); mv.visitFieldInsn(GETFIELD, thisInternal, f.name, f.desc);
                    mv.visitVarInsn(ILOAD, 1); mv.visitVarInsn(ILOAD, 2);
                    mv.visitMethodInsn(INVOKEVIRTUAL, INT_LatticeNodes, "value", DESC_II_F, false);
                }
                case IrIslandClimate ic -> {
                    FieldRef f = fields.get(ic.fieldIdx);
                    emitRef(mv, ic.local, alloc, hasScratch);
                    mv.visitInsn(F2D);
                    mv.visitVarInsn(ALOAD, 0); mv.visitFieldInsn(GETFIELD, thisInternal, f.name, f.desc);
                    mv.visitVarInsn(ILOAD, 1); mv.visitVarInsn(ILOAD, 2); emitInt(mv, ic.moisture ? 0 : 1);
                    mv.visitMethodInsn(INVOKEVIRTUAL, INT_IslandClimate, "offset", DESC_IIZ_D, false);
                    emitDouble(mv, (double) ic.min);
                    emitDouble(mv, (double) ic.max);
                    mv.visitMethodInsn(INVOKESTATIC, INT_IslandClimate, "apply", DESC_DDDD_D, false);
                    mv.visitInsn(D2F);
                }
                case IrDune d -> {
                    int tmpA = alloc.next();
                    emitRef(mv, d.amp, alloc, hasScratch);
                    mv.visitVarInsn(FSTORE, tmpA);
                    Label zero = new Label(), done = new Label();
                    mv.visitVarInsn(FLOAD, tmpA); mv.visitInsn(FCONST_0); mv.visitInsn(FCMPG); mv.visitJumpInsn(IFLE, zero);
                    FieldRef f = fields.get(d.fieldIdx);
                    mv.visitVarInsn(FLOAD, tmpA); mv.visitInsn(F2D);
                    mv.visitVarInsn(ALOAD, 0); mv.visitFieldInsn(GETFIELD, thisInternal, f.name, f.desc);
                    mv.visitVarInsn(ILOAD, 1); mv.visitInsn(I2D); mv.visitVarInsn(ILOAD, 2); mv.visitInsn(I2D);
                    mv.visitMethodInsn(INVOKEVIRTUAL, INT_DuneField, "height", DESC_DD_D, false);
                    mv.visitInsn(DMUL); mv.visitInsn(D2F);
                    mv.visitJumpInsn(GOTO, done);
                    mv.visitLabel(zero);
                    mv.visitInsn(FCONST_0);
                    mv.visitLabel(done);
                }
                case IrLandform lf -> {
                    FieldRef f = fields.get(lf.fieldIdx);
                    mv.visitVarInsn(ALOAD, 0); mv.visitFieldInsn(GETFIELD, thisInternal, f.name, f.desc);
                    mv.visitVarInsn(ILOAD, 1); mv.visitVarInsn(ILOAD, 2);
                    emitRef(mv, lf.height, alloc, hasScratch);
                    mv.visitInsn(F2D);
                    mv.visitMethodInsn(INVOKEVIRTUAL, INT_LandformWorld, "apply", DESC_IID_D, false);
                    mv.visitInsn(D2F);
                }
                case IrCoastForm cf -> {
                    FieldRef f = fields.get(cf.fieldIdx);
                    mv.visitVarInsn(ALOAD, 0); mv.visitFieldInsn(GETFIELD, thisInternal, f.name, f.desc);
                    mv.visitVarInsn(ILOAD, 1); mv.visitVarInsn(ILOAD, 2);
                    emitRef(mv, cf.input, alloc, hasScratch);
                    mv.visitInsn(F2D);
                    mv.visitMethodInsn(INVOKEVIRTUAL, INT_CoastForms, "apply", DESC_IID_D, false);
                    mv.visitInsn(D2F);
                }
                case IrGradXZ g -> {
                    mv.visitVarInsn(ILOAD, g.isX ? 1 : 2);
                    mv.visitInsn(I2L);
                    emitInt(mv, g.minCoord);
                    emitInt(mv, g.maxCoord);
                    mv.visitMethodInsn(INVOKESTATIC, "java/lang/Math", "clamp", "(JII)I", false);
                    emitInt(mv, g.fromCoord);
                    mv.visitInsn(ISUB);
                    mv.visitInsn(I2F);
                    emitFloat(mv, g.factor);
                    mv.visitInsn(FMUL);
                    emitFloat(mv, g.fromVal);
                    mv.visitInsn(FADD);
                }
                case IrOpaque o -> {
                    FieldRef f = fields.get(o.fieldIdx);
                    FieldRef pool = fields.get(ctxPoolFieldIdx);
                    mv.visitVarInsn(ALOAD, 0); mv.visitFieldInsn(GETFIELD, thisInternal, f.name, f.desc);
                    mv.visitVarInsn(ALOAD, 0); mv.visitFieldInsn(GETFIELD, thisInternal, pool.name, pool.desc);
                    mv.visitMethodInsn(INVOKEVIRTUAL, INT_SamplerContextPool, "get", DESC__SamplerContext, false);
                    mv.visitVarInsn(ILOAD, 1); emitInt(mv, o.y); mv.visitVarInsn(ILOAD, 2);
                    mv.visitMethodInsn(INVOKEINTERFACE, INT_DensitySampler, "sampleValue", DESC_CtxIII_F, true);
                }
            }
        }

        private void emitBin(MethodVisitor mv, IrBin b, LocalAlloc alloc, boolean hasScratch) {
            switch (b.op) {
                case OP_ADD -> {
                    emitRef(mv, b.left, alloc, hasScratch);
                    emitRef(mv, b.right, alloc, hasScratch);
                    mv.visitInsn(FADD);
                }
                case OP_SUB -> {
                    emitRef(mv, b.left, alloc, hasScratch);
                    emitRef(mv, b.right, alloc, hasScratch);
                    mv.visitInsn(FSUB);
                }
                case OP_MUL -> {
                    emitRef(mv, b.left, alloc, hasScratch);
                    mv.visitInsn(DUP);
                    mv.visitInsn(FCONST_0);
                    mv.visitInsn(FCMPL);
                    Label evalR = new Label(), done = new Label();
                    mv.visitJumpInsn(IFNE, evalR);
                    mv.visitInsn(POP);
                    mv.visitInsn(FCONST_0);
                    mv.visitJumpInsn(GOTO, done);
                    mv.visitLabel(evalR);
                    emitRef(mv, b.right, alloc, hasScratch);
                    mv.visitInsn(FMUL);
                    mv.visitLabel(done);
                }
                case OP_DIV -> {
                    emitRef(mv, b.left, alloc, hasScratch);
                    mv.visitInsn(DUP);
                    mv.visitInsn(FCONST_0);
                    mv.visitInsn(FCMPL);
                    Label evalR = new Label(), done = new Label();
                    mv.visitJumpInsn(IFNE, evalR);
                    mv.visitInsn(POP);
                    mv.visitInsn(FCONST_0);
                    mv.visitJumpInsn(GOTO, done);
                    mv.visitLabel(evalR);
                    emitRef(mv, b.right, alloc, hasScratch);
                    mv.visitInsn(FDIV);
                    mv.visitLabel(done);
                }
                case OP_MIN -> {
                    emitRef(mv, b.left, alloc, hasScratch);
                    mv.visitInsn(DUP);
                    emitFloat(mv, b.extra);
                    mv.visitInsn(FCMPG);
                    Label done = new Label();
                    mv.visitJumpInsn(IFLE, done);
                    emitRef(mv, b.right, alloc, hasScratch);
                    mv.visitMethodInsn(INVOKESTATIC, INT_Math, "min", DESC_FF_F, false);
                    mv.visitLabel(done);
                }
                case OP_MAX -> {
                    emitRef(mv, b.left, alloc, hasScratch);
                    mv.visitInsn(DUP);
                    emitFloat(mv, b.extra);
                    mv.visitInsn(FCMPL);
                    Label done = new Label();
                    mv.visitJumpInsn(IFGE, done);
                    emitRef(mv, b.right, alloc, hasScratch);
                    mv.visitMethodInsn(INVOKESTATIC, INT_Math, "max", DESC_FF_F, false);
                    mv.visitLabel(done);
                }
            }
        }

        private void emitBinConst(MethodVisitor mv, IrBinConst b, LocalAlloc alloc, boolean hasScratch) {
            switch (b.op) {
                case COP_ADD -> { emitRef(mv, b.child, alloc, hasScratch); emitFloat(mv, b.c); mv.visitInsn(FADD); }
                case COP_SUB -> { emitFloat(mv, b.c); emitRef(mv, b.child, alloc, hasScratch); mv.visitInsn(FSUB); }
                case COP_MUL -> { emitRef(mv, b.child, alloc, hasScratch); emitFloat(mv, b.c); mv.visitInsn(FMUL); }
                case COP_DIV -> { emitFloat(mv, b.c); emitRef(mv, b.child, alloc, hasScratch); mv.visitInsn(FDIV); }
                case COP_MIN -> { emitRef(mv, b.child, alloc, hasScratch); emitFloat(mv, b.c); mv.visitMethodInsn(INVOKESTATIC, INT_Math, "min", DESC_FF_F, false); }
                case COP_MAX -> { emitRef(mv, b.child, alloc, hasScratch); emitFloat(mv, b.c); mv.visitMethodInsn(INVOKESTATIC, INT_Math, "max", DESC_FF_F, false); }
            }
        }

        private void emitUnary(MethodVisitor mv, IrUnary u, LocalAlloc alloc, boolean hasScratch) {
            emitRef(mv, u.child, alloc, hasScratch);
            switch (u.op) {
                case UOP_ABS -> mv.visitMethodInsn(INVOKESTATIC, INT_Math, "abs", DESC_F_F, false);
                case UOP_SQUARE -> { mv.visitInsn(DUP); mv.visitInsn(FMUL); }
                case UOP_CUBE -> { mv.visitInsn(DUP); mv.visitInsn(DUP); mv.visitInsn(FMUL); mv.visitInsn(FMUL); }
                case UOP_NEG -> mv.visitInsn(FNEG);
                case UOP_SQRT -> mv.visitMethodInsn(INVOKESTATIC, INT_Mth, "sqrt", DESC_F_F, false);
                case UOP_SQUEEZE -> mv.visitMethodInsn(INVOKESTATIC, INT_Compiler, "squeeze", DESC_F_F, false);
                case UOP_LEAKY_RELU -> {
                    Label done = new Label();
                    mv.visitInsn(DUP); mv.visitInsn(FCONST_0); mv.visitInsn(FCMPL); mv.visitJumpInsn(IFGT, done);
                    emitFloat(mv, u.extra); mv.visitInsn(FMUL);
                    mv.visitLabel(done);
                }
                case UOP_SIGN -> mv.visitMethodInsn(INVOKESTATIC, INT_Math, "signum", DESC_F_F, false);
                case UOP_LOG -> { mv.visitInsn(F2D); mv.visitMethodInsn(INVOKESTATIC, INT_Math, "log", DESC_D_D, false); mv.visitInsn(D2F); }
            }
        }

        private static int multiTreeSize(FastSpline.Node node) {
            if (node instanceof FastSpline.ConstNode || node instanceof FastSpline.LeafBranchNode) return 1;
            FastSpline.BranchNode br = (FastSpline.BranchNode) node;
            int sum = br.children().length;
            for (FastSpline.Node ch : br.children()) sum += multiTreeSize(ch);
            return sum;
        }

        private void emitMultiNode(MethodVisitor mv, int[] coordIds, FastSpline.Node node,
                                   LocalAlloc alloc, boolean hasScratch, boolean allowSplit) {
            if (node instanceof FastSpline.ConstNode c) {
                emitFloat(mv, c.value());
                return;
            }
            if (node instanceof FastSpline.LeafBranchNode lb) {
                FieldRef f = fields.get(objToField.get(lb));
                mv.visitVarInsn(ALOAD, 0); mv.visitFieldInsn(GETFIELD, thisInternal, f.name, f.desc);
                emitRef(mv, coordIds[lb.coordIndex], alloc, hasScratch);
                mv.visitMethodInsn(INVOKEVIRTUAL, INT_LeafBranch, "eval", DESC_F_F, false);
                return;
            }
            FastSpline.BranchNode br = (FastSpline.BranchNode) node;
            if (allowSplit && multiTreeSize(br) > 24) {
                String name = "msub_" + pendingMultiSubs.size();
                pendingMultiSubs.add(new PendingSub(name, coordIds, br));
                mv.visitVarInsn(ALOAD, 0); mv.visitVarInsn(ILOAD, 1); mv.visitVarInsn(ILOAD, 2);
                if (hasScratch) { mv.visitVarInsn(ALOAD, 3); mv.visitVarInsn(ALOAD, 4); }
                mv.visitMethodInsn(INVOKEVIRTUAL, thisInternal, name, helperDesc(), false);
                return;
            }
            float[] locs = br.locs();
            float[] derivs = br.derivs();
            FastSpline.Node[] kids = br.children();
            int last = locs.length - 1;
            int tmpC = alloc.next();
            emitRef(mv, coordIds[br.coordIndex()], alloc, hasScratch);
            mv.visitVarInsn(FSTORE, tmpC);

            Label done = new Label();
            Label notNaN = new Label();
            mv.visitVarInsn(FLOAD, tmpC); mv.visitVarInsn(FLOAD, tmpC); mv.visitInsn(FCMPG); mv.visitJumpInsn(IFEQ, notNaN);
            emitFloat(mv, Float.NaN);
            mv.visitJumpInsn(GOTO, done);
            mv.visitLabel(notNaN);

            FieldRef locsField = fields.get(objToField.get(locs));
            mv.visitVarInsn(ALOAD, 0); mv.visitFieldInsn(GETFIELD, thisInternal, locsField.name, locsField.desc);
            mv.visitVarInsn(FLOAD, tmpC);
            mv.visitMethodInsn(INVOKESTATIC, INT_FastSpline, "findInterval", DESC_FA_F_I, false);

            Label lowLbl = new Label();
            Label highLbl = new Label();
            Label[] table = new Label[last + 1];
            table[0] = lowLbl;
            for (int k = 0; k < last; k++) {
                table[k + 1] = new Label();
            }
            mv.visitTableSwitchInsn(-1, last - 1, highLbl, table);

            // i < 0
            mv.visitLabel(lowLbl);
            emitMultiNode(mv, coordIds, kids[0], alloc, hasScratch, true);
            if (derivs[0] != 0.0f) {
                emitFloat(mv, derivs[0]);
                mv.visitVarInsn(FLOAD, tmpC); emitFloat(mv, locs[0]); mv.visitInsn(FSUB);
                mv.visitInsn(FMUL); mv.visitInsn(FADD);
            }
            mv.visitJumpInsn(GOTO, done);

            // 0 <= i < last
            int tmpT = alloc.next(), tmpV0 = alloc.next(), tmpV1 = alloc.next(), tmpDv = alloc.next();
            for (int k = 0; k < last; k++) {
                mv.visitLabel(table[k + 1]);
                float loc0 = locs[k], loc1 = locs[k + 1], span = loc1 - loc0;
                float d0s = derivs[k] * span, negD1s = -derivs[k + 1] * span;
                mv.visitVarInsn(FLOAD, tmpC); emitFloat(mv, loc0); mv.visitInsn(FSUB);
                emitFloat(mv, span); mv.visitInsn(FDIV); mv.visitVarInsn(FSTORE, tmpT);
                emitMultiNode(mv, coordIds, kids[k], alloc, hasScratch, true);
                mv.visitVarInsn(FSTORE, tmpV0);
                emitMultiNode(mv, coordIds, kids[k + 1], alloc, hasScratch, true);
                mv.visitVarInsn(FSTORE, tmpV1);
                mv.visitVarInsn(FLOAD, tmpV1); mv.visitVarInsn(FLOAD, tmpV0); mv.visitInsn(FSUB); mv.visitVarInsn(FSTORE, tmpDv);
                mv.visitVarInsn(FLOAD, tmpT); mv.visitVarInsn(FLOAD, tmpV0); mv.visitVarInsn(FLOAD, tmpV1);
                mv.visitMethodInsn(INVOKESTATIC, INT_Mth, "lerp", DESC_FFF_F, false);
                mv.visitVarInsn(FLOAD, tmpT); mv.visitInsn(FCONST_1); mv.visitVarInsn(FLOAD, tmpT); mv.visitInsn(FSUB); mv.visitInsn(FMUL);
                mv.visitVarInsn(FLOAD, tmpT);
                emitFloat(mv, d0s); mv.visitVarInsn(FLOAD, tmpDv); mv.visitInsn(FSUB);
                emitFloat(mv, negD1s); mv.visitVarInsn(FLOAD, tmpDv); mv.visitInsn(FADD);
                mv.visitMethodInsn(INVOKESTATIC, INT_Mth, "lerp", DESC_FFF_F, false);
                mv.visitInsn(FMUL); mv.visitInsn(FADD);
                mv.visitJumpInsn(GOTO, done);
            }

            // i == last (default)
            mv.visitLabel(highLbl);
            emitMultiNode(mv, coordIds, kids[last], alloc, hasScratch, true);
            if (derivs[last] != 0.0f) {
                emitFloat(mv, derivs[last]);
                mv.visitVarInsn(FLOAD, tmpC); emitFloat(mv, locs[last]); mv.visitInsn(FSUB);
                mv.visitInsn(FMUL); mv.visitInsn(FADD);
            }

            mv.visitLabel(done);
        }
    }
}
