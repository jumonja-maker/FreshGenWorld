package dev.freshgenerator.core.hydro;


import java.util.Arrays;

/** Block-level lake water: a 4-connected fill of the columns below the lake level from the basin interior.
 * If the fill reaches the edge of the search box (an unseen low spill on the block scale) or the open sea,
 * the level drops by one block and the fill repeats - the lake is watertight by construction. River channel
 * columns belong to their rivers and are not filled. */
final class HydroLakes {
    static final int MARGIN = 40, MAX_COLUMNS = 2_000_000, DIST_CAP = 31;
    /** Largest box (columns) of a block-scale check of a basin: its lattice region with MARGIN on every side. A basin of
     * a few square kilometres needs more than 4 x MAX_COLUMNS: without its check it became a breach whose river climbed
     * from the bottom of the basin to the lattice rim, into the lake beyond it, at that lake's level - a river with its
     * water 14 blocks over its ground for 600 blocks (audit 03.12 WATER-U4-EDGE, seed 5360502258521213839 X-396 Z954:
     * a lowland of 3.7 km2 closed by a long ridge, box 9.9 million columns; the block-scale fill holds water at Y93).
     * A natural fill needs one bit per box column. With excluded channels the fill needs separate visited
     * and result masks because the water remains connected through those channels. */
    static final long BOX_MAX = 8L * MAX_COLUMNS;
    private HydroLakes() { }

    static final class Mask {
        final int x0, z0, w, h, level;
        final long[] bits;
        final int count;
        /** Water depth over the mask (blocks of water above the ground surface): maximum and mean. */
        final double depthMax, depthMean;
        /** Columns holding at least two blocks of water. */
        final int deep;
        /** The shore cut into the valleys round the lake that this water was filled over (HydroShore), or null: the field
         * lowers the ground of the shore by the same cut. */
        final HydroShore shore;
        Mask(int x0, int z0, int w, int h, int level, long[] bits, int count) { this(x0, z0, w, h, level, bits, count, 0, 0, 0, null); }
        Mask(int x0, int z0, int w, int h, int level, long[] bits, int count, double depthMax, double depthMean, int deep) {
            this(x0, z0, w, h, level, bits, count, depthMax, depthMean, deep, null);
        }
        Mask(int x0, int z0, int w, int h, int level, long[] bits, int count, double depthMax, double depthMean, int deep, HydroShore shore) {
            this.x0 = x0; this.z0 = z0; this.w = w; this.h = h; this.level = level; this.bits = bits; this.count = count;
            this.depthMax = depthMax; this.depthMean = depthMean; this.deep = deep; this.shore = shore;
        }
        /** Share of the lake area with at least two blocks of water (depth = level + 0.5 - ground >= 1.5). */
        double deepShare() { return count == 0 ? 0 : deep / (double) count; }
        boolean contains(int x, int z) {
            int a = x - x0, b = z - z0;
            if (a < 0 || b < 0 || a >= w || b >= h) return false;
            int i = a + w * b;
            return (bits[i >>> 6] & (1L << (i & 63))) != 0;
        }
        int level() { return level; }
        /** Up to max columns of the mask, evenly spread in mask order (packed x << 32 | z). */
        long[] samples(int max) {
            if (count == 0) return new long[0];
            int stride = Math.max(1, (count + max - 1) / max), n = 0, seen = 0;
            long[] out = new long[(count + stride - 1) / stride];
            for (int i = 0; i < w * h && n < out.length; i++) {
                if ((bits[i >>> 6] & (1L << (i & 63))) == 0) continue;
                if (seen++ % stride == 0) out[n++] = ((long) (x0 + i % w) << 32) | ((z0 + i / w) & 0xffffffffL);
            }
            return n == out.length ? out : Arrays.copyOf(out, n);
        }
        /** Exact Euclidean distance (blocks, quarter-block resolution, capped at DIST_CAP) from a column to the
         * nearest lake column. The field covers the mask box widened by the cap on every side, so a column just
         * outside the box still sees water near its edge (audit 22.11 F-02); no chamfer over-estimate (FG3-05). */
        double distance(int x, int z) {
            int c = DIST_CAP + 1, a = x - x0 + c, b = z - z0 + c, W = w + 2 * c, H = h + 2 * c;
            if (a < 0 || b < 0 || a >= W || b >= H) return DIST_CAP;
            byte[] d = dist;
            // Built once per mask: concurrent first readers built the same map each (code audit 24.11 HY-02: eight
            // threads allocated 48 MB for one map).
            if (d == null) synchronized (this) { d = dist; if (d == null) dist = d = euclidean(); }
            return d[a + W * b] / 4.0;
        }
        private volatile byte[] dist;
        private static final int SQRT_LIMIT = (DIST_CAP + 1) * (DIST_CAP + 1);
        private static final byte[] SQRT_LUT = buildSqrtLut();
        private static byte[] buildSqrtLut() {
            byte[] lut = new byte[SQRT_LIMIT];
            int cap = DIST_CAP * 4;
            for (int d2 = 0; d2 < SQRT_LIMIT; d2++) lut[d2] = (byte) Math.min(cap, (int) Math.floor(Math.sqrt(d2) * 4));
            return lut;
        }
        /** Felzenszwalb-Huttenlocher squared distance transform (row-major vertical pass, then rows), quantized to quarter blocks. */
        private byte[] euclidean() {
            int c = DIST_CAP + 1, W = w + 2 * c, H = h + 2 * c;
            int far = 127;                         // > c = 32: any distance >= c clamps to DIST_CAP * 4 = 124
            byte[] g = new byte[W * H];
            boolean[] rowNear = new boolean[H];
            // Top-down row-major pass: sequential cache-friendly reads on bits[] and g[].
            for (int b = 0; b < c; b++) Arrays.fill(g, b * W, (b + 1) * W, (byte) far);
            for (int b = c; b < H; b++) {
                int row = b * W, prev = row - W;
                int mb = b - c;
                Arrays.fill(g, row, row + c, (byte) far);
                Arrays.fill(g, row + c + w, row + W, (byte) far);
                if (mb < h) {
                    int baseIdx = w * mb;
                    boolean near = false;
                    for (int ma = 0; ma < w; ma++) {
                        int i = baseIdx + ma;
                        int v;
                        if ((bits[i >>> 6] & (1L << (i & 63))) != 0) { v = 0; near = true; }
                        else {
                            v = (g[prev + c + ma] & 0xff) + 1;
                            if (v > far) v = far;
                            else if (v < c) near = true;
                        }
                        g[row + c + ma] = (byte) v;
                    }
                    if (near) rowNear[b] = true;
                } else {
                    boolean near = false;
                    for (int a = c, end = c + w; a < end; a++) {
                        int v = (g[prev + a] & 0xff) + 1;
                        if (v > far) v = far;
                        else if (v < c) near = true;
                        g[row + a] = (byte) v;
                    }
                    if (near) rowNear[b] = true;
                }
            }
            // Bottom-up row-major pass: rows >= c + h have no lake pixels below them, so start at c + h - 2.
            for (int b = c + h - 2; b >= 0; b--) {
                int row = b * W, next = row + W;
                boolean near = rowNear[b];
                for (int a = c, end = c + w; a < end; a++) {
                    int cand = (g[next + a] & 0xff) + 1;
                    int cur = g[row + a] & 0xff;
                    if (cand < cur) {
                        g[row + a] = (byte) cand;
                        if (cand < c) near = true;
                    }
                }
                rowNear[b] = near;
            }
            byte[] out = new byte[W * H];
            byte capByte = (byte) (DIST_CAP * 4);
            double[] f = new double[W], zz = new double[W + 1];
            int[] v = new int[W];
            double inf = 1e18;
            for (int b = 0; b < H; b++) {
                int row = b * W;
                if (!rowNear[b]) { Arrays.fill(out, row, row + W, capByte); continue; }
                for (int a = 0; a < W; a++) {
                    int gv = g[row + a] & 0xff;
                    f[a] = gv >= c ? inf : (double) (gv * gv);
                }
                int q0 = 0;
                while (q0 < W && f[q0] >= inf) q0++;
                if (q0 >= W) { Arrays.fill(out, row, row + W, capByte); continue; }
                int k = 0; v[0] = q0; zz[0] = -inf; zz[1] = inf;
                for (int q = q0 + 1; q < W; q++) {
                    double fq = f[q];
                    if (fq >= inf) continue;
                    double q2 = fq + (double) q * q;
                    double s = (q2 - (f[v[k]] + (double) v[k] * v[k])) / (2.0 * (q - v[k]));
                    while (s <= zz[k]) { k--; s = (q2 - (f[v[k]] + (double) v[k] * v[k])) / (2.0 * (q - v[k])); }
                    k++; v[k] = q; zz[k] = s; zz[k + 1] = inf;
                }
                k = 0;
                for (int q = 0; q < W; q++) {
                    while (zz[k + 1] < q) k++;
                    double d2 = (double) (q - v[k]) * (q - v[k]) + f[v[k]];
                    out[row + q] = d2 >= SQRT_LIMIT ? capByte : SQRT_LUT[(int) d2];
                }
            }
            return out;
        }
        private boolean inside(int a, int b) {
            if (a < 0 || b < 0 || a >= w || b >= h) return false;
            int i = a + w * b;
            return (bits[i >>> 6] & (1L << (i & 63))) != 0;
        }
        boolean intersects(int bx0, int bz0, int bx1, int bz1) { return bx1 >= x0 && bx0 < x0 + w && bz1 >= z0 && bz0 < z0 + h; }
    }

    static Mask contain(HydroModel m, HydroModel.Group g, int target) {
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        int ni0 = Integer.MAX_VALUE, nj0 = Integer.MAX_VALUE, ni1 = Integer.MIN_VALUE, nj1 = Integer.MIN_VALUE;
        for (long k : g.flood.region) {
            minX = Math.min(minX, m.x(k)); maxX = Math.max(maxX, m.x(k)); minZ = Math.min(minZ, m.z(k)); maxZ = Math.max(maxZ, m.z(k));
            ni0 = Math.min(ni0, HydroModel.ni(k)); ni1 = Math.max(ni1, HydroModel.ni(k));
            nj0 = Math.min(nj0, HydroModel.nj(k)); nj1 = Math.max(nj1, HydroModel.nj(k));
        }
        int x0 = minX - MARGIN, z0 = minZ - MARGIN, w = maxX - minX + 2 * MARGIN + 1, h = maxZ - minZ + 2 * MARGIN + 1;
        if ((long) w * h > BOX_MAX) return null;
        boolean[] excluded = new boolean[w * h];
        // Channels of every reach whose start lies near the basin (inflows, outlet, passing rivers).
        for (int j = nj0 - 3; j <= nj1 + 3; j++) for (int i = ni0 - 3; i <= ni1 + 3; i++) {
            long n = HydroModel.node(i, j);
            if (m.channel(n) == 0) continue;
            HydroReach r = m.reach(n);
            if (r == null) continue;
            stamp(r, excluded, null, x0, z0, w, h);
        }
        try (Search s = new Search(m, x0, z0, w, h)) {
            int bottom = (int) Math.floor(m.h(g.deepest));
            Mask first = highest(s, g.interior, target, bottom, excluded);
            if (first != FAILED) return shaped(m, g, first, s);
            // The channels can cover every low interior seed (inflows end on the interior nodes). The basin was proven
            // watertight without channels (preCheck), so its water stands: fill without the channel exclusion, from the
            // target down, and finally at the proven level itself. A decided lake never ends up without water.
            Mask open = highest(s, g.interior, target, bottom, null);
            if (open != FAILED) return open;
            if (g.preLevel != HydroModel.NO_WATER && g.preLevel > target) {
                Mask mask = fill(s, g.interior, g.preLevel, null);
                if (mask != FAILED) return mask;
            }
            return null;
        }
    }
    static final Mask FAILED = new Mask(0, 0, 0, 0, 0, new long[0], 0);

    /** The floor of a dry basin under a flood up to target (the highest enclosed level from target down), or null: the salt
     * flat of a pan (HydroModel.playa). No channel is excluded - the dry washes run out onto the flat - and no shore is cut. */
    static Mask flood(HydroModel m, HydroModel.Group g, int target) {
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (long k : g.flood.region) { minX = Math.min(minX, m.x(k)); maxX = Math.max(maxX, m.x(k)); minZ = Math.min(minZ, m.z(k)); maxZ = Math.max(maxZ, m.z(k)); }
        int x0 = minX - MARGIN, z0 = minZ - MARGIN, w = maxX - minX + 2 * MARGIN + 1, h = maxZ - minZ + 2 * MARGIN + 1;
        if ((long) w * h > BOX_MAX) return null;
        try (Search s = new Search(m, x0, z0, w, h)) {
            Mask mask = highest(s, g.interior, target, (int) Math.floor(m.h(g.deepest)), null);
            return mask == FAILED ? null : mask;
        }
    }

    /** Block-scale containment of a hollow before any channel exists: the fill at the highest level (from the
     * target down) at which the water stays enclosed (with its depth), or null. */
    static Mask preCheck(HydroModel m, HydroModel.Flood f, long[] interior, long deepest, int target) {
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (long k : f.region) { minX = Math.min(minX, m.x(k)); maxX = Math.max(maxX, m.x(k)); minZ = Math.min(minZ, m.z(k)); maxZ = Math.max(maxZ, m.z(k)); }
        int x0 = minX - MARGIN, z0 = minZ - MARGIN, w = maxX - minX + 2 * MARGIN + 1, h = maxZ - minZ + 2 * MARGIN + 1;
        if ((long) w * h > BOX_MAX || interior.length == 0) return null;
        int bottom = (int) Math.floor(m.h(deepest));
        try (Search s = new Search(m, x0, z0, w, h)) {
            Mask mask = highest(s, interior, target, bottom, null);
            return mask != FAILED ? mask : null;
        }
    }

    /** Per-worker pooled BFS scratch buffers (eliminates multi-GB temporary array churn across preCheck/fill calls). */
    private static final int MAX_POOLED_WORDS = 65_536;
    private static final int MAX_POOLED_INTS = 262_144;
    private static final java.util.Set<FillScratch> SCRATCHES = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private static final ThreadLocal<FillScratch> SCRATCH = ThreadLocal.withInitial(() -> {
        FillScratch sc = new FillScratch();
        synchronized (SCRATCHES) { SCRATCHES.add(sc); }
        return sc;
    });

    static void clearOnStop() {
        synchronized (SCRATCHES) {
            for (FillScratch sc : SCRATCHES) sc.clear();
        }
    }

    private static final class FillScratch {
        boolean inUse;
        long[] bits, seen, cellPrefetched, coarseSeen;
        int[] qa, qb, want, wantU, wantV, coarseHeap, coarsePri, coarseVisited, bNext, bA, bB;

        void clear() {
            bits = seen = cellPrefetched = coarseSeen = null;
            qa = qb = want = wantU = wantV = coarseHeap = coarsePri = coarseVisited = bNext = bA = bB = null;
        }
    }

    /** One lake search over a box: the terrain of the box (a window over the grid corners, read once for all the fills
     * of the search) and the open-sea flags of the lattice nodes in it, memoized - the values every fill read through
     * the model's caches column by column (bench 29.11, a fresh lake district: the fills, their corner reads and their
     * model tile lookups were a third of the samples). Same values, same fills. One thread. */
    static final class Search implements AutoCloseable {
        final HydroModel m;
        final int x0, z0, w, h;
        final BaseTerrain.Window terrain;
        private final int ni0, nj0, nw;
        private final byte[] ocean;
        /** The shore cut the fill sees (HydroShore), or null for the natural ground. */
        final HydroShore shore;
        /** Borrowed per-worker scratch (null when nested/unpooled). */
        private FillScratch borrowed;
        /** Reusable BFS buffers across fills of this Search (cleared in O(visited) on exit; zero allocation on failed fills). */
        long[] bits, seen;
        int[] qa, qb, want, wantU, wantV;
        /** 4x4 grid cells whose corners have already been claimed/checked by prefetchWave across fills of this Search. */
        long[] cellPrefetched;
        int cellPrefetchedWords;
        /** Reusable scratch for coarse 4x4 escape proof. */
        long[] coarseSeen;
        int[] coarseHeap, coarsePri, coarseVisited;
        /** Reusable scratch for single-pass bottom-up level finder. */
        int[] bNext, bA, bB;
        Search(HydroModel m, int x0, int z0, int w, int h) {
            this.m = m; this.x0 = x0; this.z0 = z0; this.w = w; this.h = h;
            terrain = m.terrain.window(x0, z0, w, h);
            ni0 = x0 >> 5; nj0 = z0 >> 5;
            nw = ((x0 + w - 1) >> 5) + 1 - ni0;
            ocean = new byte[nw * (((z0 + h - 1) >> 5) + 1 - nj0)];
            shore = null;
            borrowScratch();
        }
        /** The same box and terrain window over the ground cut by a shore. */
        Search(Search base, HydroShore shore) {
            m = base.m; x0 = base.x0; z0 = base.z0; w = base.w; h = base.h; terrain = base.terrain;
            ni0 = base.ni0; nj0 = base.nj0; nw = base.nw; ocean = base.ocean; this.shore = shore;
            this.bits = base.bits; this.seen = base.seen; this.qa = base.qa; this.qb = base.qb;
            this.want = base.want; this.wantU = base.wantU; this.wantV = base.wantV;
            this.cellPrefetched = base.cellPrefetched;
            this.cellPrefetchedWords = base.cellPrefetchedWords;
        }
        /** Widened box for shaped(), reusing already-loaded terrain corners and ocean flags from the plain search. */
        Search(HydroModel m, int x0, int z0, int w, int h, Search prior, HydroShore shore) {
            this.m = m; this.x0 = x0; this.z0 = z0; this.w = w; this.h = h;
            terrain = m.terrain.window(x0, z0, w, h);
            if (prior != null) terrain.copyFrom(prior.terrain);
            ni0 = x0 >> 5; nj0 = z0 >> 5;
            nw = ((x0 + w - 1) >> 5) + 1 - ni0;
            int nh = ((z0 + h - 1) >> 5) + 1 - nj0;
            ocean = new byte[nw * nh];
            if (prior != null) {
                int i0 = Math.max(ni0, prior.ni0), i1 = Math.min(ni0 + nw, prior.ni0 + prior.nw);
                int priorNh = prior.ocean.length / prior.nw;
                int j0 = Math.max(nj0, prior.nj0), j1 = Math.min(nj0 + nh, prior.nj0 + priorNh);
                int len = i1 - i0;
                if (len > 0) for (int j = j0; j < j1; j++)
                    System.arraycopy(prior.ocean, (i0 - prior.ni0) + prior.nw * (j - prior.nj0),
                            ocean, (i0 - ni0) + nw * (j - nj0), len);
            }
            this.shore = shore;
            borrowScratch();
        }
        private void borrowScratch() {
            FillScratch sc = SCRATCH.get();
            if (sc.inUse) return;
            sc.inUse = true;
            borrowed = sc;
            bits = sc.bits; seen = sc.seen; cellPrefetched = sc.cellPrefetched; coarseSeen = sc.coarseSeen;
            qa = sc.qa; qb = sc.qb; want = sc.want; wantU = sc.wantU; wantV = sc.wantV;
            coarseHeap = sc.coarseHeap; coarsePri = sc.coarsePri; coarseVisited = sc.coarseVisited;
            bNext = sc.bNext; bA = sc.bA; bB = sc.bB;
        }
        @Override public void close() {
            FillScratch sc = borrowed;
            if (sc == null) return;
            borrowed = null;
            if (cellPrefetched != null && cellPrefetchedWords > 0) {
                Arrays.fill(cellPrefetched, 0, Math.min(cellPrefetchedWords, cellPrefetched.length), 0L);
                cellPrefetchedWords = 0;
            }
            sc.bits = bits != null && bits.length <= MAX_POOLED_WORDS ? bits : null;
            sc.seen = seen != null && seen.length <= MAX_POOLED_WORDS ? seen : null;
            sc.cellPrefetched = cellPrefetched != null && cellPrefetched.length <= MAX_POOLED_WORDS ? cellPrefetched : null;
            sc.coarseSeen = coarseSeen != null && coarseSeen.length <= MAX_POOLED_WORDS ? coarseSeen : null;
            sc.qa = qa != null && qa.length <= MAX_POOLED_INTS ? qa : null;
            sc.qb = qb != null && qb.length <= MAX_POOLED_INTS ? qb : null;
            sc.want = want != null && want.length <= MAX_POOLED_INTS ? want : null;
            sc.wantU = wantU != null && wantU.length <= MAX_POOLED_INTS ? wantU : null;
            sc.wantV = wantV != null && wantV.length <= MAX_POOLED_INTS ? wantV : null;
            sc.coarseHeap = coarseHeap != null && coarseHeap.length <= MAX_POOLED_INTS ? coarseHeap : null;
            sc.coarsePri = coarsePri != null && coarsePri.length <= MAX_POOLED_INTS ? coarsePri : null;
            sc.coarseVisited = coarseVisited != null && coarseVisited.length <= MAX_POOLED_INTS ? coarseVisited : null;
            sc.bNext = bNext != null && bNext.length <= MAX_POOLED_INTS ? bNext : null;
            sc.bA = bA != null && bA.length <= MAX_POOLED_INTS ? bA : null;
            sc.bB = bB != null && bB.length <= MAX_POOLED_INTS ? bB : null;
            sc.inUse = false;
        }
        void ensureFillBuffers(boolean channels) {
            int words = (w * h + 63) >>> 6;
            if (seen == null || seen.length < words) seen = new long[words];
            // Every visited column belongs to a natural fill. Keep a separate buffer only if already
            // pooled or needed for this search. A later fill on this same box may introduce channels.
            if (bits == null || bits.length < words) bits = seen;
            if (channels && bits == seen) bits = new long[words];
            if (qa == null || qb == null) {
                int initQ = Math.min(16384, Math.max(256, (w * h) >>> 3));
                qa = new int[initQ];
                qb = new int[initQ];
            }
        }
        void clearTouched(int tail) {
            int[] a = qa, b = qb;
            long[] bArr = bits, sArr = seen;
            int w0 = w;
            for (int k = 0; k < tail; k++) {
                int word = (a[k] + w0 * b[k]) >>> 6;
                sArr[word] = 0L;
                bArr[word] = 0L;
            }
        }
        /** Ground the water fills over at (x0 + a, z0 + b) as far as a fill at the level can tell: the natural ground, less
         * the shore's cut where the natural ground stands above the level (below it the column is water whatever the cut;
         * a lake of half a square kilometre cut every column of its bed: +11% on its first chunks). */
        double ground(int a, int b, int level) {
            double t = terrain.at(a, b);
            return shore == null || t <= level ? t : t - shore.incision(x0 + a, z0 + b, t);
        }
        /** m.ocean(HydroModel.nodeAt(x0 + a, z0 + b)), once per lattice node. */
        boolean ocean(int a, int b) {
            int i = (x0 + a) >> 5, j = (z0 + b) >> 5;
            int k = (i - ni0) + nw * (j - nj0);
            byte v = ocean[k];
            if (v == 0) v = loadOcean(i, j, k);
            return v == 2;
        }
        byte loadOcean(int i, int j, int k) {
            byte v = m.ocean(HydroModel.node(i, j)) ? (byte) 2 : (byte) 1;
            ocean[k] = v;
            return v;
        }
    }

    /** The highest search on its own box (tests). */
    static Mask highest(HydroModel m, long[] interior, int top, int bottom, boolean[] excluded, int x0, int z0, int w, int h) {
        try (Search s = new Search(m, x0, z0, w, h)) {
            return highest(s, interior, top, bottom, excluded);
        }
    }
    /** The fill at the highest level in (bottom, top] at which the water stays enclosed, or FAILED: the result of
     * scanning down from the top one block at a time, found with a few fills. Above the lowest seed the outcome is
     * monotone in the level - the water region at a lower level is a subset of the region at a higher one (fewer
     * seeds, fewer columns at or below the level), so it reaches neither the box edge nor the open sea when the
     * higher one does not - and below the lowest seed every fill fails. Galloping down from the top keeps the
     * common case (enclosed at the top or a block or two lower) as cheap as the scan, while a long descent no
     * longer floods the whole box once per level. Same level, same fill, same mask. */
    static Mask highest(Search s, long[] interior, int top, int bottom, boolean[] excluded) {
        HydroModel m = s.m;
        if (interior.length >= 4 && HydroParallel.active()) prefetchInterior(s, interior, excluded);
        double lowest = Double.POSITIVE_INFINITY;
        for (long k : interior) {
            int a = m.x(k) - s.x0, b = m.z(k) - s.z0;
            if (excluded == null || !excluded[a + s.w * b]) lowest = Math.min(lowest, s.terrain.at(a, b));
        }
        if (lowest == Double.POSITIVE_INFINITY) return FAILED;
        int lo = (int) Math.max(bottom + 1, Math.ceil(lowest));     // the lowest level with a seed
        if (lo > top) return FAILED;
        // Fast path: most contain() calls and full lakes hold at top directly.
        Mask atTop = fill(s, interior, top, excluded);
        if (atTop != FAILED) return atTop;
        if (top == lo) return FAILED;
        // When top escapes and shore is null, find the exact highest enclosed level in [lo, top - 1] in a single
        // bottom-up bucket-queue pass (never visiting columns above the actual spill saddle), then build the exact Mask once.
        if (s.shore == null && top - lo <= 1024) {
            int best = findHighestLevel(s, interior, lo, top - 1, excluded);
            if (best < lo) return FAILED;
            return fill(s, interior, best, excluded);
        }
        // Fallback for shaped/huge-span boxes: galloping + binary search.
        int bad = top, good = lo - 1;
        Mask kept = FAILED;
        for (int n = 0; ; n++) {
            int level = Math.max(lo, bad - (1 << n));
            Mask mask = fill(s, interior, level, excluded);
            if (mask != FAILED) { good = level; kept = mask; break; }
            bad = level;
            if (level == lo) return FAILED;
        }
        while (bad - good > 1) {
            int level = good + (bad - good) / 2;
            Mask mask = fill(s, interior, level, excluded);
            if (mask != FAILED) { good = level; kept = mask; } else bad = level;
        }
        return kept;
    }

    /** Exact highest integer level in [lo, hi] at which the water from {@code interior} stays enclosed (does not reach
     * the box border or open sea), or {@code lo - 1} if even {@code lo} escapes. Runs a single bottom-up bucket-queue
     * flood from {@code lo} up to the first escaping spill level, so failing basins and lowered lakes never flood the
     * surrounding mountainside above their true spill saddle. Requires {@code s.shore == null}. */
    private static int findHighestLevel(Search s, long[] interior, int lo, int hi, boolean[] excluded) {
        HydroModel m = s.m;
        BaseTerrain.Window terrain = s.terrain;
        int x0 = s.x0, z0 = s.z0, w = s.w, h = s.h, wm1 = w - 1, hm1 = h - 1;
        int gx0 = terrain.gx0, gz0 = terrain.gz0, gw = terrain.gw;
        double[] corners = terrain.corners;
        s.ensureFillBuffers(false);
        long[] seen = s.seen;
        int span = hi - lo + 1;
        int[] bHead = new int[span], bTail = new int[span];
        Arrays.fill(bHead, -1);
        Arrays.fill(bTail, -1);
        int[] bNext = s.bNext, bA = s.bA, bB = s.bB;
        if (bNext == null) {
            s.bNext = bNext = new int[512];
            s.bA = bA = new int[512];
            s.bB = bB = new int[512];
        }
        int pushed = 0;
        try {
            for (long k : interior) {
                int a = m.x(k) - x0, b = m.z(k) - z0, i = a + w * b;
                if (excluded != null && excluded[i]) continue;
                long bit = 1L << (i & 63);
                if ((seen[i >>> 6] & bit) != 0) continue;
                double t = terrain.at(a, b);
                if (t > hi) continue;
                int req = (int) Math.ceil(t);
                int bk = req <= lo ? 0 : req - lo;
                if (bk == 0 && (a == 0 || b == 0 || a == wm1 || b == hm1 || (t < HydroModel.SEA_LEVEL && s.ocean(a, b))))
                    return lo - 1;
                seen[i >>> 6] |= bit;
                if (pushed == bNext.length) {
                    int cap = bNext.length * 2;
                    s.bNext = bNext = Arrays.copyOf(bNext, cap);
                    s.bA = bA = Arrays.copyOf(bA, cap);
                    s.bB = bB = Arrays.copyOf(bB, cap);
                }
                int id = pushed++;
                bA[id] = a; bB[id] = b; bNext[id] = -1;
                if (bTail[bk] < 0) bHead[bk] = id; else bNext[bTail[bk]] = id;
                bTail[bk] = id;
            }
            int prefetchedUpTo = 0;
            for (int curBk = 0; curBk < span; curBk++) {
                int curLevel = lo + curBk;
                int node = bHead[curBk];
                while (node >= 0) {
                    if (pushed - prefetchedUpTo >= WAVE_MIN) {
                        prefetchWave(s, bA, bB, prefetchedUpTo, pushed);
                        prefetchedUpTo = pushed;
                    }
                    int a = bA[node], b = bB[node];
                    node = bNext[node];
                    if (a == 0 || b == 0 || a == wm1 || b == hm1) return curLevel - 1;
                    int wx = x0 + a, wz = z0 + b;
                    int fx = wx & 3, fz = wz & 3;
                    int u = (wx >> 2) - gx0, v = (wz >> 2) - gz0;
                    int c0 = u + gw * v;
                    double ca = corners[c0]; if (ca != ca) ca = terrain.getAt(c0, u, v);
                    double cb = corners[c0 + 1]; if (cb != cb) cb = terrain.getAt(c0 + 1, u + 1, v);
                    double cc = corners[c0 + gw]; if (cc != cc) cc = terrain.getAt(c0 + gw, u, v + 1);
                    double cd = corners[c0 + gw + 1]; if (cd != cd) cd = terrain.getAt(c0 + gw + 1, u + 1, v + 1);
                    double tx = fx * 0.25, tz = fz * 0.25, omtz = 1.0 - tz;
                    double selfT = (ca + (cb - ca) * tx) * omtz + (cc + (cd - cc) * tx) * tz;
                    if (selfT < HydroModel.SEA_LEVEL && s.ocean(a, b)) return curLevel - 1;
                    int baseIdx = a + w * b;
                    // 4 neighbours with in-register bilinear interpolation
                    for (int d = 0; d < 4; d++) {
                        int na, nb, ni;
                        double t;
                        if (d == 0) {
                            na = a + 1; nb = b; ni = baseIdx + 1;
                            if ((seen[ni >>> 6] & (1L << (ni & 63))) != 0) continue;
                            if (fx < 3) { double ntx = (fx + 1) * 0.25; t = (ca + (cb - ca) * ntx) * omtz + (cc + (cd - cc) * ntx) * tz; }
                            else t = cb * omtz + cd * tz;
                        } else if (d == 1) {
                            na = a - 1; nb = b; ni = baseIdx - 1;
                            if ((seen[ni >>> 6] & (1L << (ni & 63))) != 0) continue;
                            if (fx > 0) { double ntx = (fx - 1) * 0.25; t = (ca + (cb - ca) * ntx) * omtz + (cc + (cd - cc) * ntx) * tz; }
                            else {
                                double la = corners[c0 - 1]; if (la != la) la = terrain.getAt(c0 - 1, u - 1, v);
                                double lc = corners[c0 + gw - 1]; if (lc != lc) lc = terrain.getAt(c0 + gw - 1, u - 1, v + 1);
                                t = (la + (ca - la) * 0.75) * omtz + (lc + (cc - lc) * 0.75) * tz;
                            }
                        } else if (d == 2) {
                            na = a; nb = b + 1; ni = baseIdx + w;
                            if ((seen[ni >>> 6] & (1L << (ni & 63))) != 0) continue;
                            if (fz < 3) { double ntz = (fz + 1) * 0.25; t = (ca + (cb - ca) * tx) * (1.0 - ntz) + (cc + (cd - cc) * tx) * ntz; }
                            else t = cc + (cd - cc) * tx;
                        } else {
                            na = a; nb = b - 1; ni = baseIdx - w;
                            if ((seen[ni >>> 6] & (1L << (ni & 63))) != 0) continue;
                            if (fz > 0) { double ntz = (fz - 1) * 0.25; t = (ca + (cb - ca) * tx) * (1.0 - ntz) + (cc + (cd - cc) * tx) * ntz; }
                            else {
                                double ua = corners[c0 - gw]; if (ua != ua) ua = terrain.getAt(c0 - gw, u, v - 1);
                                double ub = corners[c0 - gw + 1]; if (ub != ub) ub = terrain.getAt(c0 - gw + 1, u + 1, v - 1);
                                t = (ua + (ub - ua) * tx) * 0.25 + (ca + (cb - ca) * tx) * 0.75;
                            }
                        }
                        if (t > hi) {
                            seen[ni >>> 6] |= 1L << (ni & 63);
                            if (pushed == bNext.length) {
                                int cap = bNext.length * 2;
                                s.bNext = bNext = Arrays.copyOf(bNext, cap);
                                s.bA = bA = Arrays.copyOf(bA, cap);
                                s.bB = bB = Arrays.copyOf(bB, cap);
                            }
                            bA[pushed] = na; bB[pushed] = nb; pushed++;
                            continue;
                        }
                        int req = (int) Math.ceil(t);
                        int nbk = req <= curLevel ? curBk : req - lo;
                        if (nbk == curBk && (na == 0 || nb == 0 || na == wm1 || nb == hm1 || (t < HydroModel.SEA_LEVEL && s.ocean(na, nb))))
                            return curLevel - 1;
                        seen[ni >>> 6] |= 1L << (ni & 63);
                        if (pushed == bNext.length) {
                            int cap = bNext.length * 2;
                            s.bNext = bNext = Arrays.copyOf(bNext, cap);
                            s.bA = bA = Arrays.copyOf(bA, cap);
                            s.bB = bB = Arrays.copyOf(bB, cap);
                        }
                        int id = pushed++;
                        bA[id] = na; bB[id] = nb; bNext[id] = -1;
                        if (nbk == curBk && node < 0) {
                            node = id;
                            bTail[curBk] = id;
                        } else {
                            if (bTail[nbk] < 0) bHead[nbk] = id; else bNext[bTail[nbk]] = id;
                            bTail[nbk] = id;
                        }
                    }
                }
            }
            return hi;
        } finally {
            // Dense floods can enqueue millions of columns in just a few tens of thousands of words.
            int words = (w * h + 63) >>> 6;
            if (pushed >= words) Arrays.fill(seen, 0, words, 0L);
            else for (int k = 0; k < pushed; k++) seen[(bA[k] + w * bB[k]) >>> 6] = 0L;
        }
    }

    /** Exclude exactly the columns the field treats as this reach's channel (and mark them in also, when given). */
    private static void stamp(HydroReach r, boolean[] excluded, boolean[] also, int x0, int z0, int w, int h) {
        double half = r.maxWidth() / 2 + 1;
        double[] scratch = new double[2];
        double minPx = r.px[0], maxPx = minPx, minPz = r.pz[0], maxPz = minPz;
        for (int k = 1; k < r.px.length; k++) {
            double px = r.px[k], pz = r.pz[k];
            if (px < minPx) minPx = px; else if (px > maxPx) maxPx = px;
            if (pz < minPz) minPz = pz; else if (pz > maxPz) maxPz = pz;
        }
        int ax = (int) Math.floor(minPx - half), bx = (int) Math.ceil(maxPx + half);
        int az = (int) Math.floor(minPz - half), bz = (int) Math.ceil(maxPz + half);
        for (int z = Math.max(az, z0); z <= Math.min(bz, z0 + h - 1); z++)
            for (int x = Math.max(ax, x0); x <= Math.min(bx, x0 + w - 1); x++) {
                int i = (x - x0) + w * (z - z0);
                if ((also == null || also[i]) && excluded[i]) continue;
                if (r.inChannel(x, z, scratch)) { excluded[i] = true; if (also != null) also[i] = true; }
            }
    }

    /** The lake at the level found over the natural ground, with its shore drawn into the valleys of its slopes
     * (HydroShore): the same level and seeds over the cut ground in a box COVE_PAD blocks larger (the coves reach out of
     * the plain lake's box), only the wet channels left out (a dry wash drowned in a cove is lake); the plain mask when
     * there is nothing to cut or the water would leave that box (a cove through a low divide). */
    private static Mask shaped(HydroModel m, HydroModel.Group g, Mask plain, Search prior) {
        HydroShore shore = HydroShore.build(m, g, plain);
        if (shore == null) return plain;
        int x0 = plain.x0 - COVE_PAD, z0 = plain.z0 - COVE_PAD, w = plain.w + 2 * COVE_PAD, h = plain.h + 2 * COVE_PAD;
        if ((long) w * h > 4L * MAX_COLUMNS) return plain;
        boolean[] wetOnly = new boolean[w * h];
        int ni0 = Math.floorDiv(x0, HydroModel.SPACING) - 2, ni1 = Math.floorDiv(x0 + w, HydroModel.SPACING) + 2;
        int nj0 = Math.floorDiv(z0, HydroModel.SPACING) - 2, nj1 = Math.floorDiv(z0 + h, HydroModel.SPACING) + 2;
        for (int j = nj0; j <= nj1; j++) for (int i = ni0; i <= ni1; i++) {
            long n = HydroModel.node(i, j);
            if (m.channel(n) != 2) continue;
            HydroReach r = m.reach(n);
            if (r != null && r.wet) stamp(r, wetOnly, null, x0, z0, w, h);
        }
        try (Search ws = new Search(m, x0, z0, w, h, prior, shore)) {
            Mask mask = fill(ws, g.interior, plain.level, wetOnly);
            return mask == FAILED || mask.count < plain.count ? plain : mask;
        }
    }
    /** Extra box round a lake for the fill over its cut shore (the coves reach at most about DEPTH_MAX / SLOPE_REF beyond
     * the plain shore). */
    static final int COVE_PAD = 64;

    /** A fill on its own box (tests). */
    static Mask fill(HydroModel m, long[] interior, int level, boolean[] excluded, int x0, int z0, int w, int h) {
        try (Search s = new Search(m, x0, z0, w, h)) {
            return fill(s, interior, level, excluded);
        }
    }
    /** Budget of new (not yet in window) corner evaluations for the exact coarse 4x4 escape prover before yielding
     * to the parallel-prefetched 1x1 fill. Corners already in terrain.corners[] cost 0 budget. */
    private static final int COARSE_NEW_CORNER_BUDGET = 160;

    /** Exact 4x4 coarse escape proof when {@code s.shore == null}: because {@link BaseTerrain.Window#at} is bilinear on
     * every 4x4 cell, a cell whose four corners are all {@code <= level} has every column inside {@code cell ∩ box} at
     * or below {@code level}. A greedy-to-border path of such cells from any valid seed cell to a border cell (or to a
     * sea cell with all four corners {@code < SEA_LEVEL} whose representative column is ocean) proves mathematically
     * that {@link #fill} must return {@link #FAILED}, skipping millions of 1x1 visits on failing fills. Returns
     * {@code false} if no coarse proof is found within the new-corner budget (caller falls back to exact 1x1 fill). */
    private static boolean quickEscapes(Search s, long[] interior, int level, boolean[] excluded) {
        BaseTerrain.Window terrain = s.terrain;
        int gw = terrain.gw, cw = gw - 1, ch = terrain.gh - 1;
        if (cw < 3 || ch < 3) return false;
        int totalCells = cw * ch;
        int words = (totalCells + 63) >>> 6;
        long[] seen = s.coarseSeen;
        if (seen == null || seen.length < words) s.coarseSeen = seen = new long[words];
        int[] heap = s.coarseHeap, pri = s.coarsePri, visited = s.coarseVisited;
        if (heap == null) {
            s.coarseHeap = heap = new int[256];
            s.coarsePri = pri = new int[256];
            s.coarseVisited = visited = new int[256];
        }
        HydroModel m = s.m;
        int x0 = s.x0, z0 = s.z0, w = s.w, h = s.h, gx0 = terrain.gx0, gz0 = terrain.gz0;
        int hSize = 0, vCount = 0, newCorners = 0;
        boolean escaped = false;
        try {
            // Seed from interior nodes that are valid fill seeds AND whose 4x4 cell has max(4 corners) <= level.
            for (long k : interior) {
                int a = m.x(k) - x0, b = m.z(k) - z0, i = a + w * b;
                if (excluded != null && excluded[i]) continue;
                int u = ((x0 + a) >> 2) - gx0, v = ((z0 + b) >> 2) - gz0;
                int cid = u + cw * v;
                if ((seen[cid >>> 6] & (1L << (cid & 63))) != 0) continue;
                int c0 = u + gw * v;
                int missing = (terrain.isLoaded(c0) ? 0 : 1) + (terrain.isLoaded(c0 + 1) ? 0 : 1)
                        + (terrain.isLoaded(c0 + gw) ? 0 : 1) + (terrain.isLoaded(c0 + gw + 1) ? 0 : 1);
                if (missing > 0 && newCorners + missing > COARSE_NEW_CORNER_BUDGET) continue;
                newCorners += missing;
                double ca = terrain.get(c0), cb = terrain.get(c0 + 1), cc = terrain.get(c0 + gw), cd = terrain.get(c0 + gw + 1);
                double mx = Math.max(Math.max(ca, cb), Math.max(cc, cd));
                if (mx > level) continue;
                // Because all 4 corners <= level, terrain.at(a, b) <= level automatically, so (a, b) is a real seed!
                if (u == 0 || v == 0 || u == cw - 1 || v == ch - 1) { escaped = true; return true; }
                if (mx < HydroModel.SEA_LEVEL && s.ocean(a, b)) { escaped = true; return true; }
                seen[cid >>> 6] |= 1L << (cid & 63);
                if (vCount == visited.length) s.coarseVisited = visited = Arrays.copyOf(visited, visited.length * 2);
                visited[vCount++] = cid;
                int p = Math.min(Math.min(u, cw - 1 - u), Math.min(v, ch - 1 - v));
                if (hSize == heap.length) {
                    int cap = heap.length * 2;
                    s.coarseHeap = heap = Arrays.copyOf(heap, cap);
                    s.coarsePri = pri = Arrays.copyOf(pri, cap);
                }
                int pos = hSize++;
                while (pos > 0) {
                    int par = (pos - 1) >>> 1;
                    if (pri[par] <= p) break;
                    heap[pos] = heap[par]; pri[pos] = pri[par]; pos = par;
                }
                heap[pos] = cid; pri[pos] = p;
            }
            while (hSize > 0) {
                int cid = heap[0];
                hSize--;
                if (hSize > 0) {
                    int lastId = heap[hSize], lastP = pri[hSize];
                    int pos = 0, half = hSize >>> 1;
                    while (pos < half) {
                        int ch0 = (pos << 1) + 1, r = ch0 + 1;
                        if (r < hSize && pri[r] < pri[ch0]) ch0 = r;
                        if (lastP <= pri[ch0]) break;
                        heap[pos] = heap[ch0]; pri[pos] = pri[ch0]; pos = ch0;
                    }
                    heap[pos] = lastId; pri[pos] = lastP;
                }
                int u = cid % cw, v = cid / cw;
                for (int d = 0; d < 4; d++) {
                    int nu = u + (d == 0 ? 1 : d == 1 ? -1 : 0);
                    int nv = v + (d == 2 ? 1 : d == 3 ? -1 : 0);
                    int nid = nu + cw * nv;
                    if ((seen[nid >>> 6] & (1L << (nid & 63))) != 0) continue;
                    int c0 = nu + gw * nv;
                    int missing = (terrain.isLoaded(c0) ? 0 : 1) + (terrain.isLoaded(c0 + 1) ? 0 : 1)
                            + (terrain.isLoaded(c0 + gw) ? 0 : 1) + (terrain.isLoaded(c0 + gw + 1) ? 0 : 1);
                    if (missing > 0) {
                        if (newCorners + missing > COARSE_NEW_CORNER_BUDGET) return false;
                        newCorners += missing;
                    }
                    double ca = terrain.get(c0), cb = terrain.get(c0 + 1), cc = terrain.get(c0 + gw), cd = terrain.get(c0 + gw + 1);
                    double mx = Math.max(Math.max(ca, cb), Math.max(cc, cd));
                    if (mx > level) continue;
                    if (nu == 0 || nv == 0 || nu == cw - 1 || nv == ch - 1) { escaped = true; return true; }
                    if (mx < HydroModel.SEA_LEVEL) {
                        int ra = Math.max(0, Math.min(w - 1, ((gx0 + nu) << 2) - x0));
                        int rb = Math.max(0, Math.min(h - 1, ((gz0 + nv) << 2) - z0));
                        if (s.ocean(ra, rb)) { escaped = true; return true; }
                    }
                    seen[nid >>> 6] |= 1L << (nid & 63);
                    if (vCount == visited.length) s.coarseVisited = visited = Arrays.copyOf(visited, visited.length * 2);
                    visited[vCount++] = nid;
                    int p = Math.min(Math.min(nu, cw - 1 - nu), Math.min(nv, ch - 1 - nv));
                    if (hSize == heap.length) {
                        int cap = heap.length * 2;
                        s.coarseHeap = heap = Arrays.copyOf(heap, cap);
                        s.coarsePri = pri = Arrays.copyOf(pri, cap);
                    }
                    int pos = hSize++;
                    while (pos > 0) {
                        int par = (pos - 1) >>> 1;
                        if (pri[par] <= p) break;
                        heap[pos] = heap[par]; pri[pos] = pri[par]; pos = par;
                    }
                    heap[pos] = nid; pri[pos] = p;
                }
            }
            return escaped;
        } finally {
            for (int k = 0; k < vCount; k++) seen[visited[k] >>> 6] = 0L;
        }
    }

    /** Watertight fill at a level, or FAILED when the water escapes (box edge or the open sea) or has no seed. The
     * fill is bounded by its box (at most BOX_MAX cells, checked by the callers): there is no separate
     * column budget, so a large watertight lake is never lowered just to fit a budget (audit 22.11 N-01). */
    static Mask fill(Search s, long[] interior, int level, boolean[] excluded) {
        // Channel columns belong to their rivers (not to the mask) but the water still connects through them: with
        // the channels cutting the fill, low ground between the stamped channels of a basin stayed dry below the
        // lake level and the river at that level spilled into it (audit 23.11: seed 120327 X147 Z-1597, a stream at
        // the lake level 91 beside ground at 88.6). Connectivity is that of the basin without channels, which the
        // preCheck proved watertight.
        boolean cut = s.shore != null;
        if (!cut && s.w >= 16 && s.h >= 16 && quickEscapes(s, interior, level, excluded)) return FAILED;
        HydroModel m = s.m;
        BaseTerrain.Window terrain = s.terrain;
        int x0 = s.x0, z0 = s.z0, w = s.w, h = s.h, wm1 = w - 1, hm1 = h - 1;
        int gx0 = terrain.gx0, gz0 = terrain.gz0, gw = terrain.gw;
        double[] corners = terrain.corners;
        HydroShore shore = s.shore;
        double shoreMaxH = cut ? level + HydroShore.BAND1 : Double.NEGATIVE_INFINITY;
        double[] shorePr = cut ? new double[2] : null;
        byte[] oceanArr = s.ocean;
        int oni0 = s.ni0, onj0 = s.nj0, onw = s.nw;
        s.ensureFillBuffers(excluded != null);
        long[] bits = s.bits, seen = s.seen;
        int words = (w * h + 63) >>> 6;
        // The queue holds the box coordinates of its columns (a column index needed a division per visit).
        int[] qa = s.qa, qb = s.qb;
        int head = 0, tail = 0, count = 0;
        boolean compacted = false;
        double depthSum = 0, depthMax = 0;
        int deep = 0;
        try {
            for (long k : interior) {
                int a = m.x(k) - x0, b = m.z(k) - z0, i = a + w * b;
                double rawT = terrain.at(a, b);
                double t = cut && rawT > level && rawT < shoreMaxH ? rawT - shore.incision(x0 + a, z0 + b, rawT, shorePr) : rawT;
                if (excluded != null && excluded[i] || t > level) continue;
                if (a == 0 || b == 0 || a == wm1 || b == hm1) return FAILED;
                if (rawT < HydroModel.SEA_LEVEL) {
                    int oi = (x0 + a) >> 5, oj = (z0 + b) >> 5, ok = (oi - oni0) + onw * (oj - onj0);
                    byte ov = oceanArr[ok];
                    if (ov == 0) ov = s.loadOcean(oi, oj, ok);
                    if (ov == 2) return FAILED;
                }
                long bit = 1L << (i & 63);
                if ((seen[i >>> 6] & bit) != 0) continue;
                seen[i >>> 6] |= bit;
                if (excluded != null) bits[i >>> 6] |= bit;
                count++;
                double dep = level + 0.5 - t; depthSum += dep; if (dep > depthMax) depthMax = dep; if (dep >= 1.5) deep++;
                if (tail == qa.length) { s.qa = qa = Arrays.copyOf(qa, qa.length * 2); s.qb = qb = Arrays.copyOf(qb, qb.length * 2); }
                qa[tail] = a; qb[tail] = b; tail++;
            }
            if (tail == 0) return FAILED;
            int waveEnd = 0;
            while (head < tail) {
                // The FIFO visits the fill wave by wave; the terrain of the next wave is computed first on free cores.
                if (head == waveEnd) {
                    // Retain only the frontier of a large flood. Move complete waves so
                    // visit order, prefetch batches and floating-point depth sums stay exact.
                    if (head >= 8192 && head >= tail - head) {
                        int pending = tail - head;
                        System.arraycopy(qa, head, qa, 0, pending);
                        System.arraycopy(qb, head, qb, 0, pending);
                        head = 0;
                        tail = pending;
                        compacted = true;
                    }
                    prefetchWave(s, qa, qb, head, tail);
                    waveEnd = tail;
                }
                int a = qa[head], b = qb[head];
                head++;
                int wx = x0 + a, wz = z0 + b;
                int fx = wx & 3, fz = wz & 3;
                int u = (wx >> 2) - gx0, v = (wz >> 2) - gz0;
                int c0 = u + gw * v;
                double ca = corners[c0]; if (ca != ca) ca = terrain.getAt(c0, u, v);
                double cb = corners[c0 + 1]; if (cb != cb) cb = terrain.getAt(c0 + 1, u + 1, v);
                double cc = corners[c0 + gw]; if (cc != cc) cc = terrain.getAt(c0 + gw, u, v + 1);
                double cd = corners[c0 + gw + 1]; if (cd != cd) cd = terrain.getAt(c0 + gw + 1, u + 1, v + 1);
                double tx = fx * 0.25, tz = fz * 0.25, omtz = 1.0 - tz;
                int baseIdx = a + w * b;
                // Cache the 32x32 lattice ocean byte once per dequeued interior cell across all 4 neighbours.
                int lx32 = wx & 31, lz32 = wz & 31;
                boolean innerOcean = lx32 > 0 && lx32 < 31 && lz32 > 0 && lz32 < 31;
                byte cellOcean = 0;
                // Exact 4-neighbour order: (a+1, b), (a-1, b), (a, b+1), (a, b-1) - bit-identical BFS & depthSum order.
                // Neighbour 0: (a+1, b)
                int ni = baseIdx + 1;
                long bit = 1L << (ni & 63);
                if ((seen[ni >>> 6] & bit) == 0) {
                    int na = a + 1;
                    double rawT = fx < 3 ? (ca + (cb - ca) * ((fx + 1) * 0.25)) * omtz + (cc + (cd - cc) * ((fx + 1) * 0.25)) * tz
                            : cb * omtz + cd * tz;
                    double t = cut && rawT > level && rawT < shoreMaxH ? rawT - shore.incision(wx + 1, wz, rawT, shorePr) : rawT;
                    if (t <= level) {
                        if (na == wm1) return FAILED;
                        if (rawT < HydroModel.SEA_LEVEL) {
                            byte ov = innerOcean ? cellOcean : 0;
                            if (ov == 0) {
                                int oi = (wx + 1) >> 5, oj = wz >> 5, ok = (oi - oni0) + onw * (oj - onj0);
                                ov = oceanArr[ok];
                                if (ov == 0) ov = s.loadOcean(oi, oj, ok);
                                if (innerOcean) cellOcean = ov;
                            }
                            if (ov == 2) return FAILED;
                        }
                        seen[ni >>> 6] |= bit;
                        if (excluded == null || !excluded[ni]) {
                            if (excluded != null) bits[ni >>> 6] |= bit;
                            count++;
                            double dep = level + 0.5 - t; depthSum += dep; if (dep > depthMax) depthMax = dep; if (dep >= 1.5) deep++;
                        }
                        if (tail == qa.length) { int cap = Math.min(w * h, qa.length * 2); s.qa = qa = Arrays.copyOf(qa, cap); s.qb = qb = Arrays.copyOf(qb, cap); }
                        qa[tail] = na; qb[tail] = b; tail++;
                    }
                }
                // Neighbour 1: (a-1, b)
                ni = baseIdx - 1;
                bit = 1L << (ni & 63);
                if ((seen[ni >>> 6] & bit) == 0) {
                    int na = a - 1;
                    double rawT;
                    if (fx > 0) {
                        double ntx = (fx - 1) * 0.25;
                        rawT = (ca + (cb - ca) * ntx) * omtz + (cc + (cd - cc) * ntx) * tz;
                    } else {
                        double la = corners[c0 - 1]; if (la != la) la = terrain.getAt(c0 - 1, u - 1, v);
                        double lc = corners[c0 + gw - 1]; if (lc != lc) lc = terrain.getAt(c0 + gw - 1, u - 1, v + 1);
                        rawT = (la + (ca - la) * 0.75) * omtz + (lc + (cc - lc) * 0.75) * tz;
                    }
                    double t = cut && rawT > level && rawT < shoreMaxH ? rawT - shore.incision(wx - 1, wz, rawT, shorePr) : rawT;
                    if (t <= level) {
                        if (na == 0) return FAILED;
                        if (rawT < HydroModel.SEA_LEVEL) {
                            byte ov = innerOcean ? cellOcean : 0;
                            if (ov == 0) {
                                int oi = (wx - 1) >> 5, oj = wz >> 5, ok = (oi - oni0) + onw * (oj - onj0);
                                ov = oceanArr[ok];
                                if (ov == 0) ov = s.loadOcean(oi, oj, ok);
                                if (innerOcean) cellOcean = ov;
                            }
                            if (ov == 2) return FAILED;
                        }
                        seen[ni >>> 6] |= bit;
                        if (excluded == null || !excluded[ni]) {
                            if (excluded != null) bits[ni >>> 6] |= bit;
                            count++;
                            double dep = level + 0.5 - t; depthSum += dep; if (dep > depthMax) depthMax = dep; if (dep >= 1.5) deep++;
                        }
                        if (tail == qa.length) { int cap = Math.min(w * h, qa.length * 2); s.qa = qa = Arrays.copyOf(qa, cap); s.qb = qb = Arrays.copyOf(qb, cap); }
                        qa[tail] = na; qb[tail] = b; tail++;
                    }
                }
                // Neighbour 2: (a, b+1)
                ni = baseIdx + w;
                bit = 1L << (ni & 63);
                if ((seen[ni >>> 6] & bit) == 0) {
                    int nb = b + 1;
                    double rawT = fz < 3 ? (ca + (cb - ca) * tx) * (1.0 - (fz + 1) * 0.25) + (cc + (cd - cc) * tx) * ((fz + 1) * 0.25)
                            : cc + (cd - cc) * tx;
                    double t = cut && rawT > level && rawT < shoreMaxH ? rawT - shore.incision(wx, wz + 1, rawT, shorePr) : rawT;
                    if (t <= level) {
                        if (nb == hm1) return FAILED;
                        if (rawT < HydroModel.SEA_LEVEL) {
                            byte ov = innerOcean ? cellOcean : 0;
                            if (ov == 0) {
                                int oi = wx >> 5, oj = (wz + 1) >> 5, ok = (oi - oni0) + onw * (oj - onj0);
                                ov = oceanArr[ok];
                                if (ov == 0) ov = s.loadOcean(oi, oj, ok);
                                if (innerOcean) cellOcean = ov;
                            }
                            if (ov == 2) return FAILED;
                        }
                        seen[ni >>> 6] |= bit;
                        if (excluded == null || !excluded[ni]) {
                            if (excluded != null) bits[ni >>> 6] |= bit;
                            count++;
                            double dep = level + 0.5 - t; depthSum += dep; if (dep > depthMax) depthMax = dep; if (dep >= 1.5) deep++;
                        }
                        if (tail == qa.length) { int cap = Math.min(w * h, qa.length * 2); s.qa = qa = Arrays.copyOf(qa, cap); s.qb = qb = Arrays.copyOf(qb, cap); }
                        qa[tail] = a; qb[tail] = nb; tail++;
                    }
                }
                // Neighbour 3: (a, b-1)
                ni = baseIdx - w;
                bit = 1L << (ni & 63);
                if ((seen[ni >>> 6] & bit) == 0) {
                    int nb = b - 1;
                    double rawT;
                    if (fz > 0) {
                        double ntz = (fz - 1) * 0.25;
                        rawT = (ca + (cb - ca) * tx) * (1.0 - ntz) + (cc + (cd - cc) * tx) * ntz;
                    } else {
                        double ua = corners[c0 - gw]; if (ua != ua) ua = terrain.getAt(c0 - gw, u, v - 1);
                        double ub = corners[c0 - gw + 1]; if (ub != ub) ub = terrain.getAt(c0 - gw + 1, u + 1, v - 1);
                        rawT = (ua + (ub - ua) * tx) * 0.25 + (ca + (cb - ca) * tx) * 0.75;
                    }
                    double t = cut && rawT > level && rawT < shoreMaxH ? rawT - shore.incision(wx, wz - 1, rawT, shorePr) : rawT;
                    if (t <= level) {
                        if (nb == 0) return FAILED;
                        if (rawT < HydroModel.SEA_LEVEL) {
                            byte ov = innerOcean ? cellOcean : 0;
                            if (ov == 0) {
                                int oi = wx >> 5, oj = (wz - 1) >> 5, ok = (oi - oni0) + onw * (oj - onj0);
                                ov = oceanArr[ok];
                                if (ov == 0) ov = s.loadOcean(oi, oj, ok);
                                if (innerOcean) cellOcean = ov;
                            }
                            if (ov == 2) return FAILED;
                        }
                        seen[ni >>> 6] |= bit;
                        if (excluded == null || !excluded[ni]) {
                            if (excluded != null) bits[ni >>> 6] |= bit;
                            count++;
                            double dep = level + 0.5 - t; depthSum += dep; if (dep > depthMax) depthMax = dep; if (dep >= 1.5) deep++;
                        }
                        if (tail == qa.length) { int cap = Math.min(w * h, qa.length * 2); s.qa = qa = Arrays.copyOf(qa, cap); s.qb = qb = Arrays.copyOf(qb, cap); }
                        qa[tail] = a; qb[tail] = nb; tail++;
                    }
                }
            }
            return new Mask(x0, z0, w, h, level, Arrays.copyOf(excluded == null ? seen : bits, words),
                    count, depthMax, depthSum / count, deep, s.shore);
        } finally {
            // After compaction some touched words have left the queue. Even without compaction
            // a dense fill is cheaper to clear by word than by revisiting every column.
            if (compacted || tail >= words) {
                if (excluded != null) Arrays.fill(bits, 0, words, 0L);
                Arrays.fill(seen, 0, words, 0L);
            } else s.clearTouched(tail);
        }
    }

    /** Smallest wave (queued columns) and smallest set of missing corners worth handing to other cores. */
    private static final int WAVE_MIN = 16, CORNER_BATCH = 12;
    /** Computes on free cores the grid corners that the fill reads next: only columns sitting on a 4x4 cell boundary
     * can cross into an adjacent cell (fx==0 -> u-1, fz==0 -> v-1; +x/+z boundaries stay on already-loaded corners of
     * the current cell). Cuts wave scanning by ~4x and avoids integer divisions in cachedCorner/fetch. */
    private static void prefetchWave(Search s, int[] qa, int[] qb, int from, int to) {
        if (to - from < WAVE_MIN || !HydroParallel.active()) return;
        BaseTerrain.Window terrain = s.terrain;
        int x0 = s.x0, z0 = s.z0, gx0 = terrain.gx0, gz0 = terrain.gz0, gw = terrain.gw, gh = terrain.gh;
        int cellWords = (gw * gh + 63) >>> 6;
        long[] cellDone = s.cellPrefetched;
        if (cellDone == null || cellDone.length < cellWords) s.cellPrefetched = cellDone = new long[cellWords];
        if (cellWords > s.cellPrefetchedWords) s.cellPrefetchedWords = cellWords;
        int[] want = s.want, wantU = s.wantU, wantV = s.wantV;
        if (want == null) {
            s.want = want = new int[1024];
            s.wantU = wantU = new int[1024];
            s.wantV = wantV = new int[1024];
        }
        int n = 0;
        for (int q = from; q < to; q++) {
            int wx = x0 + qa[q], wz = z0 + qb[q];
            int fx = wx & 3, fz = wz & 3;
            int u = (wx >> 2) - gx0, v = (wz >> 2) - gz0;
            int c0 = u + gw * v;
            long cBit = 1L << (c0 & 63);
            if ((cellDone[c0 >>> 6] & cBit) == 0) {
                cellDone[c0 >>> 6] |= cBit;
                if (n + 12 > want.length) {
                    int cap = Math.max(want.length * 2, n + 64);
                    s.want = want = Arrays.copyOf(want, cap);
                    s.wantU = wantU = Arrays.copyOf(wantU, cap);
                    s.wantV = wantV = Arrays.copyOf(wantV, cap);
                }
                if (terrain.claim(c0)) { want[n] = c0; wantU[n] = u; wantV[n] = v; n++; }
                if (terrain.claim(c0 + 1)) { want[n] = c0 + 1; wantU[n] = u + 1; wantV[n] = v; n++; }
                if (terrain.claim(c0 + gw)) { want[n] = c0 + gw; wantU[n] = u; wantV[n] = v + 1; n++; }
                if (terrain.claim(c0 + gw + 1)) { want[n] = c0 + gw + 1; wantU[n] = u + 1; wantV[n] = v + 1; n++; }
            }
            if (fx == 0 && u > 0) {
                int cl = c0 - 1;
                long lBit = 1L << (cl & 63);
                if ((cellDone[cl >>> 6] & lBit) == 0) {
                    cellDone[cl >>> 6] |= lBit;
                    if (n + 4 > want.length) {
                        int cap = Math.max(want.length * 2, n + 64);
                        s.want = want = Arrays.copyOf(want, cap);
                        s.wantU = wantU = Arrays.copyOf(wantU, cap);
                        s.wantV = wantV = Arrays.copyOf(wantV, cap);
                    }
                    if (terrain.claim(cl)) { want[n] = cl; wantU[n] = u - 1; wantV[n] = v; n++; }
                    if (terrain.claim(cl + gw)) { want[n] = cl + gw; wantU[n] = u - 1; wantV[n] = v + 1; n++; }
                }
            } else if (fx == 3 && u + 2 < gw) {
                int cr = c0 + 1;
                long rBit = 1L << (cr & 63);
                if ((cellDone[cr >>> 6] & rBit) == 0) {
                    cellDone[cr >>> 6] |= rBit;
                    if (n + 4 > want.length) {
                        int cap = Math.max(want.length * 2, n + 64);
                        s.want = want = Arrays.copyOf(want, cap);
                        s.wantU = wantU = Arrays.copyOf(wantU, cap);
                        s.wantV = wantV = Arrays.copyOf(wantV, cap);
                    }
                    if (terrain.claim(cr + 1)) { want[n] = cr + 1; wantU[n] = u + 2; wantV[n] = v; n++; }
                    if (terrain.claim(cr + gw + 1)) { want[n] = cr + gw + 1; wantU[n] = u + 2; wantV[n] = v + 1; n++; }
                }
            }
            if (fz == 0 && v > 0) {
                int cu = c0 - gw;
                long uBit = 1L << (cu & 63);
                if ((cellDone[cu >>> 6] & uBit) == 0) {
                    cellDone[cu >>> 6] |= uBit;
                    if (n + 4 > want.length) {
                        int cap = Math.max(want.length * 2, n + 64);
                        s.want = want = Arrays.copyOf(want, cap);
                        s.wantU = wantU = Arrays.copyOf(wantU, cap);
                        s.wantV = wantV = Arrays.copyOf(wantV, cap);
                    }
                    if (terrain.claim(cu)) { want[n] = cu; wantU[n] = u; wantV[n] = v - 1; n++; }
                    if (terrain.claim(cu + 1)) { want[n] = cu + 1; wantU[n] = u + 1; wantV[n] = v - 1; n++; }
                }
            } else if (fz == 3 && v + 2 < gh) {
                int cd2 = c0 + gw;
                long dBit = 1L << (cd2 & 63);
                if ((cellDone[cd2 >>> 6] & dBit) == 0) {
                    cellDone[cd2 >>> 6] |= dBit;
                    if (n + 4 > want.length) {
                        int cap = Math.max(want.length * 2, n + 64);
                        s.want = want = Arrays.copyOf(want, cap);
                        s.wantU = wantU = Arrays.copyOf(wantU, cap);
                        s.wantV = wantV = Arrays.copyOf(wantV, cap);
                    }
                    if (terrain.claim(cd2 + gw)) { want[n] = cd2 + gw; wantU[n] = u; wantV[n] = v + 2; n++; }
                    if (terrain.claim(cd2 + gw + 1)) { want[n] = cd2 + gw + 1; wantU[n] = u + 1; wantV[n] = v + 2; n++; }
                }
            }
        }
        // Corners already in the terrain's cache are copied straight into corners[] on the spot (avoiding a second lookup).
        int u = 0;
        for (int k = 0; k < n; k++) if (!terrain.tryLoadCached(want[k], wantU[k], wantV[k])) {
            want[u] = want[k]; wantU[u] = wantU[k]; wantV[u] = wantV[k]; u++;
        }
        if (u < WAVE_MIN) {
            // Too few for other cores: left to the fill, and free for a later wave to hand over.
            for (int k = 0; k < u; k++) terrain.release(want[k]);
            return;
        }
        final int[] corners = want, cu = wantU, cv = wantV;
        final int count = u;
        HydroParallel.run((count + CORNER_BATCH - 1) / CORNER_BATCH, batch -> {
            for (int k = batch * CORNER_BATCH, e = Math.min(count, k + CORNER_BATCH); k < e; k++)
                terrain.fetchAt(corners[k], cu[k], cv[k]);
        });
    }

    /** Parallel-prefetches the 4-grid corners of all interior seed columns in highest() before scanning them sequentially. */
    private static void prefetchInterior(Search s, long[] interior, boolean[] excluded) {
        HydroModel m = s.m;
        BaseTerrain.Window terrain = s.terrain;
        int x0 = s.x0, z0 = s.z0, w = s.w, gx0 = terrain.gx0, gz0 = terrain.gz0, gw = terrain.gw;
        int cap = interior.length * 4;
        int[] want = new int[cap], wantU = new int[cap], wantV = new int[cap];
        int n = 0;
        for (long k : interior) {
            int wx = m.x(k), wz = m.z(k);
            int a = wx - x0, b = wz - z0;
            if (excluded != null && excluded[a + w * b]) continue;
            int u = (wx >> 2) - gx0, v = (wz >> 2) - gz0;
            int c0 = u + gw * v;
            if (terrain.claim(c0)) { want[n] = c0; wantU[n] = u; wantV[n] = v; n++; }
            if (terrain.claim(c0 + 1)) { want[n] = c0 + 1; wantU[n] = u + 1; wantV[n] = v; n++; }
            if (terrain.claim(c0 + gw)) { want[n] = c0 + gw; wantU[n] = u; wantV[n] = v + 1; n++; }
            if (terrain.claim(c0 + gw + 1)) { want[n] = c0 + gw + 1; wantU[n] = u + 1; wantV[n] = v + 1; n++; }
        }
        int u = 0;
        for (int k = 0; k < n; k++) if (!terrain.cachedCornerAt(wantU[k], wantV[k])) {
            want[u] = want[k]; wantU[u] = wantU[k]; wantV[u] = wantV[k]; u++;
        }
        if (u < CORNER_BATCH) {
            for (int k = 0; k < u; k++) terrain.release(want[k]);
            return;
        }
        final int count = u;
        HydroParallel.run((count + CORNER_BATCH - 1) / CORNER_BATCH, batch -> {
            for (int k = batch * CORNER_BATCH, e = Math.min(count, k + CORNER_BATCH); k < e; k++)
                terrain.fetchAt(want[k], wantU[k], wantV[k]);
        });
    }
}
