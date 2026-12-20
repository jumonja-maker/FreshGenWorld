package dev.freshgenerator.core.hydro;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReferenceArray;

/** Terrain height before hydrology at block resolution: the input field sampled on the native 4-block
 * cell grid and interpolated bilinearly. The game's terrain density uses this very function, so the
 * drainage model predicts the generated ground exactly (water containment depends on it). */
public final class BaseTerrain {
    public static final int CELL = 4;
    private static final int CACHE = 1 << 17;
    private record Corner(int x, int z, double h) { }
    private final HydroInputs inputs;
    /** Corners with a value that is not a float (synthetic inputs in tests): hashed record cache. */
    private final AtomicReferenceArray<Corner> corners = new AtomicReferenceArray<>(CACHE);

    /** Corners by grid index, direct-mapped by the low SLOT_BITS of both indices: any window up to
     * 2^SLOT_BITS corners (2048 blocks) on a side - a lake fill box, the query window of a chunk - has no
     * conflicts (the hashed cache lost half of the corners of a lake fill to conflicts and computed them again).
     * One long per slot, written and read atomically: tag (valid bit + high index bits) and the float bits of the
     * height. The game's heights are floats (density samples), so this is exact; other values use the record cache.
     * Tags cover corner indices of +-2^23 (+-33 million blocks, beyond the world border). */
    private static final int SLOT_BITS = 9, SLOT_MASK = (1 << SLOT_BITS) - 1, TAG_BITS = 15, TAG_MASK = (1 << TAG_BITS) - 1;
    private static final int TAG_MIN = -(1 << (TAG_BITS - 1)), TAG_MAX = (1 << (TAG_BITS - 1)) - 1, VALID = 1 << 30;
    private static final VarHandle SLOT = MethodHandles.arrayElementVarHandle(long[].class);
    private final long[] grid = new long[1 << (2 * SLOT_BITS)];
    /** Fine 1-block cache strictly for seaFree columns (rifts and closed crater bowls), removing 4x4 grid-aligned
     * cliff corners (R-ANGLE) without adding cost or changing heights anywhere outside seaFree terrain. */
    private static final int FINE_BITS = 7, FINE_MASK = (1 << FINE_BITS) - 1;
    private final long[] fineGrid = new long[1 << (2 * FINE_BITS)];

    public BaseTerrain(HydroInputs inputs) { this.inputs = Objects.requireNonNull(inputs); }

    /** The input field at a grid node (x and z multiples of {@link #CELL}). */
    public double corner(int x, int z) {
        if (((x | z) & (CELL - 1)) == 0) {
            int i = x >> 2, j = z >> 2, ti = i >> SLOT_BITS, tj = j >> SLOT_BITS;
            if (ti >= TAG_MIN && ti <= TAG_MAX && tj >= TAG_MIN && tj <= TAG_MAX) {
                int slot = (i & SLOT_MASK) | (j & SLOT_MASK) << SLOT_BITS;
                int tag = VALID | (ti & TAG_MASK) << TAG_BITS | (tj & TAG_MASK);
                long e = (long) SLOT.getOpaque(grid, slot);
                if ((int) (e >>> 32) == tag) return Float.intBitsToFloat((int) e);
                double h = hashed(x, z);
                float f = (float) h;
                if ((double) f == h) SLOT.setOpaque(grid, slot, (long) tag << 32 | (Float.floatToRawIntBits(f) & 0xffffffffL));
                return h;
            }
        }
        return hashed(x, z);
    }

    /** Cached height at a grid node, or {@link Double#NaN} if not cached (computes nothing). */
    public double getCached(int x, int z) {
        if (((x | z) & (CELL - 1)) == 0) {
            int i = x >> 2, j = z >> 2, ti = i >> SLOT_BITS, tj = j >> SLOT_BITS;
            if (ti >= TAG_MIN && ti <= TAG_MAX && tj >= TAG_MIN && tj <= TAG_MAX) {
                int slot = (i & SLOT_MASK) | (j & SLOT_MASK) << SLOT_BITS;
                int tag = VALID | (ti & TAG_MASK) << TAG_BITS | (tj & TAG_MASK);
                long e = (long) SLOT.getOpaque(grid, slot);
                if ((int) (e >>> 32) == tag) return Float.intBitsToFloat((int) e);
            }
        }
        int hash = x * 0x9E3779B1 ^ Integer.rotateLeft(z * 0x85EBCA6B, 13);
        Corner entry = corners.get((hash ^ (hash >>> 15)) & (CACHE - 1));
        return entry != null && entry.x == x && entry.z == z ? entry.h : Double.NaN;
    }

    /** Whether the input at a grid node is already cached (computes nothing; false may be stale, never wrong). */
    public boolean cached(int x, int z) {
        double v = getCached(x, z);
        return v == v;
    }

    private double hashed(int x, int z) {
        int hash = x * 0x9E3779B1 ^ Integer.rotateLeft(z * 0x85EBCA6B, 13);
        int index = (hash ^ (hash >>> 15)) & (CACHE - 1);
        Corner entry = corners.get(index);
        if (entry != null && entry.x == x && entry.z == z) return entry.h;
        double h = inputs.height(x, z);
        if ((double) (float) h != h) corners.set(index, new Corner(x, z, h));
        return h;
    }

    /** Exact 1-block input height cached for steep seaFree columns (rifts / closed crater walls). */
    private double exact(int x, int z) {
        if (((x | z) & (CELL - 1)) == 0) return corner(x, z);
        int ti = x >> FINE_BITS, tj = z >> FINE_BITS;
        if (ti >= TAG_MIN && ti <= TAG_MAX && tj >= TAG_MIN && tj <= TAG_MAX) {
            int slot = (x & FINE_MASK) | ((z & FINE_MASK) << FINE_BITS);
            int tag = VALID | (ti & TAG_MASK) << TAG_BITS | (tj & TAG_MASK);
            long e = (long) SLOT.getOpaque(fineGrid, slot);
            if ((int) (e >>> 32) == tag) return Float.intBitsToFloat((int) e);
            double h = hashed(x, z);
            float f = (float) h;
            if ((double) f == h) SLOT.setOpaque(fineGrid, slot, (long) tag << 32 | (Float.floatToRawIntBits(f) & 0xffffffffL));
            return h;
        }
        return hashed(x, z);
    }

    /** Height at a block column. */
    public double at(int x, int z) {
        if (((x | z) & (CELL - 1)) != 0 && inputs.seaFree(x, z)) return exact(x, z);
        int x0 = x & ~3, z0 = z & ~3;
        double tx = (x & 3) * 0.25, tz = (z & 3) * 0.25;
        double a = corner(x0, z0), b = corner(x0 + CELL, z0), c = corner(x0, z0 + CELL), d = corner(x0 + CELL, z0 + CELL);
        return (a + (b - a) * tx) * (1 - tz) + (c + (d - c) * tx) * tz;
    }

    /** Height at an arbitrary point (bilinear in the same grid, 1-block bilinear inside seaFree walls). */
    public double at(double x, double z) {
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
        if (inputs.seaFree(ix, iz)) {
            double tx = x - ix, tz = z - iz;
            double a = at(ix, iz), b = at(ix + 1, iz), c = at(ix, iz + 1), d = at(ix + 1, iz + 1);
            return (a + (b - a) * tx) * (1 - tz) + (c + (d - c) * tx) * tz;
        }
        int x0 = (int) Math.floor(x * 0.25) << 2, z0 = (int) Math.floor(z * 0.25) << 2;
        double tx = (x - x0) * 0.25, tz = (z - z0) * 0.25;
        double a = corner(x0, z0), b = corner(x0 + CELL, z0), c = corner(x0, z0 + CELL), d = corner(x0 + CELL, z0 + CELL);
        return (a + (b - a) * tx) * (1 - tz) + (c + (d - c) * tx) * tz;
    }

    public HydroInputs inputs() { return inputs; }

    /** A window over the columns [x0, x0 + w) x [z0, z0 + h) (lake searches). */
    Window window(int x0, int z0, int w, int h) { return new Window(x0, z0, w, h); }

    /** The heights of one box of columns: the grid corners the box touches are read from this terrain's cache once and
     * kept in an array (one lake search fills its box up to a dozen times, and each fill read four corners through the
     * cache per column it looked at: 18% of the samples of a fresh lake district, bench 29.11). The interpolation is the
     * arithmetic of at(int, int), so every value is that of at(). One thread reads it; prefetch helpers write disjoint
     * slots and finish before the reader continues (HydroParallel.run). */
    final class Window {
        final int x0, z0, w, h;
        /** Corner grid: index of the first corner (in CELL units) and its size. */
        final int gx0, gz0, gw, gh;
        final double[] corners;
        private final long[] requested;
        private int lastCell = -1;
        private double lca, lcb, lcc, lcd;
        private Window(int x0, int z0, int w, int h) {
            this.x0 = x0; this.z0 = z0; this.w = w; this.h = h;
            gx0 = x0 >> 2; gz0 = z0 >> 2;
            gw = ((x0 + w - 1) >> 2) + 2 - gx0;
            gh = ((z0 + h - 1) >> 2) + 2 - gz0;
            corners = new double[gw * gh];
            java.util.Arrays.fill(corners, Double.NaN);
            requested = new long[(corners.length + 63) >>> 6];
        }
        /** Height of the column (x0 + a, z0 + b): the value of at(x0 + a, z0 + b). */
        double at(int a, int b) {
            int x = x0 + a, z = z0 + b;
            if (((x | z) & (CELL - 1)) != 0 && inputs.seaFree(x, z)) return exact(x, z);
            int i = ((x >> 2) - gx0) + gw * ((z >> 2) - gz0);
            if (i != lastCell) {
                lastCell = i;
                lca = get(i); lcb = get(i + 1); lcc = get(i + gw); lcd = get(i + gw + 1);
            }
            double tx = (x & 3) * 0.25, tz = (z & 3) * 0.25;
            return (lca + (lcb - lca) * tx) * (1 - tz) + (lcc + (lcd - lcc) * tx) * tz;
        }
        double get(int i) {
            double v = corners[i];
            if (v != v) corners[i] = v = load(i);
            return v;
        }
        boolean isLoaded(int i) { return corners[i] == corners[i]; }
        private double load(int i) { return corner((gx0 + i % gw) << 2, (gz0 + i / gw) << 2); }
        /** Index of the lower corner of the cell holding the column (x0 + a, z0 + b); the others are +1, +gw, +gw + 1. */
        int cell(int a, int b) { return (((x0 + a) >> 2) - gx0) + gw * (((z0 + b) >> 2) - gz0); }
        int gridWidth() { return gw; }
        /** Whether a corner still has to be read and nobody asked for it yet (marks it asked). */
        boolean claim(int i) {
            if (corners[i] == corners[i]) return false;
            long bit = 1L << (i & 63);
            if ((requested[i >>> 6] & bit) != 0) return false;
            requested[i >>> 6] |= bit;
            return true;
        }
        /** Takes back a claim that was not handed to other cores (a later wave may ask for the corner again). */
        void release(int i) { requested[i >>> 6] &= ~(1L << (i & 63)); }
        /** Populates {@code corners[i]} directly from the shared cache if present; returns {@code true} on hit. */
        boolean tryLoadCached(int i, int u, int v) {
            double h = getCached((gx0 + u) << 2, (gz0 + v) << 2);
            if (h == h) { corners[i] = h; return true; }
            return false;
        }
        /** Whether the corner at grid coordinates (gx0 + u, gz0 + v) is already in the terrain cache (no division). */
        boolean cachedCornerAt(int u, int v) { return cached((gx0 + u) << 2, (gz0 + v) << 2); }
        /** Whether the corner is in the terrain's cache already (reading it costs a lookup, not a field evaluation). */
        boolean cachedCorner(int i) { return cached((gx0 + i % gw) << 2, (gz0 + i / gw) << 2); }
        /** Reads a corner into the window (prefetch helpers: each slot by one thread). */
        void fetch(int i) { corners[i] = load(i); }
        /** Reads a corner at grid index (u, v) into the window without integer division. */
        void fetchAt(int i, int u, int v) { corners[i] = corner((gx0 + u) << 2, (gz0 + v) << 2); }
        /** Ensures corner i = u + gw * v is loaded without integer division. */
        double getAt(int i, int u, int v) {
            double val = corners[i];
            if (val != val) corners[i] = val = corner((gx0 + u) << 2, (gz0 + v) << 2);
            return val;
        }
        /** Copies already-loaded corners from an overlapping window (reuses plain-lake corners inside COVE_PAD). */
        void copyFrom(Window src) {
            int gxStart = Math.max(gx0, src.gx0), gxEnd = Math.min(gx0 + gw, src.gx0 + src.gw);
            int gzStart = Math.max(gz0, src.gz0), gzEnd = Math.min(gz0 + gh, src.gz0 + src.gh);
            int len = gxEnd - gxStart;
            if (len <= 0 || gzEnd <= gzStart) return;
            for (int gz = gzStart; gz < gzEnd; gz++) {
                System.arraycopy(src.corners, (gxStart - src.gx0) + src.gw * (gz - src.gz0),
                        corners, (gxStart - gx0) + gw * (gz - gz0), len);
            }
        }
    }

    /** Smallest set of missing nodes worth handing to other cores, and the batch a helper takes. */
    private static final int PREFETCH_MIN = 24, PREFETCH_BATCH = 8;
    /** Computes on free cores the grid nodes xz[0..n) (packed x << 32 | z, multiples of CELL) that are not cached yet:
     * only the cache of pure values is filled, so a caller that reads them afterwards gets the same heights. Does
     * nothing for a handful of nodes or without helpers. */
    public void prefetch(long[] xz, int n) {
        if (n < PREFETCH_MIN || !HydroParallel.active()) return;
        long[] want = new long[n];
        int u = 0;
        for (int k = 0; k < n; k++) if (!cached((int) (xz[k] >> 32), (int) xz[k])) want[u++] = xz[k];
        if (u < PREFETCH_MIN) return;
        final int count = u;
        HydroParallel.run((count + PREFETCH_BATCH - 1) / PREFETCH_BATCH, batch -> {
            for (int k = batch * PREFETCH_BATCH, e = Math.min(count, k + PREFETCH_BATCH); k < e; k++)
                corner((int) (want[k] >> 32), (int) want[k]);
        });
    }
}
