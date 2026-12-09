package dev.freshgenerator.landform;

/** The landform model of the chunk whose native surface is being built (set by GlacialSurfaceMixin round
 * MaterialSystem.buildSurface, restored afterwards): the native eroded-badlands pillars are left out of rifts and
 * crater bowls. A pillar rises to an absolute height above Y64 and is filled with terracotta down to the ground, so in
 * a rift 100 blocks deep it stood as a fin 70 blocks high on the floor (seed 30307 X878 Z1045). */
public final class LandformSurfaceScope {
    private LandformSurfaceScope() {}
    private static final ThreadLocal<LandformDensity.World> CURRENT = new ThreadLocal<>();
    private static final java.util.concurrent.atomic.AtomicInteger CURRENT_ACTIVE = new java.util.concurrent.atomic.AtomicInteger();

    public static LandformDensity.World enter(LandformDensity.World world) {
        LandformDensity.World previous = CURRENT.get();
        if (previous == null && world != null) CURRENT_ACTIVE.incrementAndGet();
        else if (previous != null && world == null) CURRENT_ACTIVE.decrementAndGet();
        CURRENT.set(world);
        return previous;
    }

    public static void exit(LandformDensity.World previous) {
        LandformDensity.World cur = CURRENT.get();
        if (previous == null) {
            if (cur != null) CURRENT_ACTIVE.decrementAndGet();
            CURRENT.remove();
        } else {
            if (cur == null) CURRENT_ACTIVE.incrementAndGet();
            CURRENT.set(previous);
        }
    }

    /** Whether the native badlands pillar at (x, z) is left out. */
    public static boolean noPillar(int x, int z) {
        if (CURRENT_ACTIVE.get() == 0) return false;
        LandformDensity.World world = CURRENT.get();
        return world != null && world.noPillar(x, z);
    }

    /** Landform heights at the grid nodes (x and z multiples of 4) read during one native surface pass, for the sampling
     * context of that pass only (speed audit 29.11). A surface field that reads the interpolated ground
     * (coherent/height) asks for the four nodes of a column's cell through a volume of the context, and the context
     * keeps one volume: every change of cell computed four full landscape heights again - about 256 for the 25 nodes
     * of a chunk, 5.7% of the samples of a plains chunk (JFR, seed 42). Only a memo: within the pass nothing changes
     * what the context returns for a node (the pass asks for no other volume of the landscape), so the value stored is
     * the value a new evaluation would return. Other contexts, threads and passes never see it. */
    public static final class Corners {
        private static final int BITS = 3, MASK = (1 << BITS) - 1, SLOTS = 1 << (2 * BITS);
        final LandformDensity.World world;
        final net.minecraft.world.level.levelgen.densityfunction.SamplerContext context;
        private final int[] xs = new int[SLOTS], zs = new int[SLOTS];
        private final float[] values = new float[SLOTS];
        private final boolean[] known = new boolean[SLOTS];
        Corners(LandformDensity.World world, net.minecraft.world.level.levelgen.densityfunction.SamplerContext context) {
            this.world = world; this.context = context;
        }
        private static int slot(int x, int z) { return ((x >> 2) & MASK) | ((z >> 2) & MASK) << BITS; }
        /** The height stored for node (x, z), or NaN. */
        float get(int x, int z) {
            int s = slot(x, z);
            return known[s] && xs[s] == x && zs[s] == z ? values[s] : Float.NaN;
        }
        void put(int x, int z, float value) {
            int s = slot(x, z);
            xs[s] = x; zs[s] = z; values[s] = value; known[s] = true;
        }
    }
    private static final ThreadLocal<Corners> CORNERS = new ThreadLocal<>();
    private static final java.util.concurrent.atomic.AtomicInteger CORNERS_ACTIVE = new java.util.concurrent.atomic.AtomicInteger();

    /** Starts remembering the node heights of a surface pass of this thread (no memo without a model or a context). */
    public static Corners remember(LandformDensity.World world, net.minecraft.world.level.levelgen.densityfunction.SamplerContext context) {
        Corners previous = CORNERS.get();
        if (world == null || context == null) {
            if (previous != null) CORNERS_ACTIVE.decrementAndGet();
            CORNERS.remove();
        } else {
            if (previous == null) CORNERS_ACTIVE.incrementAndGet();
            CORNERS.set(new Corners(world, context));
        }
        return previous;
    }
    public static void forget(Corners previous) {
        Corners cur = CORNERS.get();
        if (previous == null) {
            if (cur != null) CORNERS_ACTIVE.decrementAndGet();
            CORNERS.remove();
        } else {
            if (cur == null) CORNERS_ACTIVE.incrementAndGet();
            CORNERS.set(previous);
        }
    }
    /** The memo of the running pass if it belongs to this model and this sampling context, or null. */
    static Corners corners(LandformDensity.World world, net.minecraft.world.level.levelgen.densityfunction.SamplerContext context) {
        if (CORNERS_ACTIVE.get() == 0) return null;
        Corners c = CORNERS.get();
        return c != null && c.context == context && c.world == world ? c : null;
    }
}
