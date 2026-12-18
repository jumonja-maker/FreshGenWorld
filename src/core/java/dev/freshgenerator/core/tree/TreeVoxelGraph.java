package dev.freshgenerator.core.tree;

import java.util.Arrays;

/**
 * One rooted tree. Parent indices precede their children; only actual parent/child edges are
 * connections. Nearby branches of a different tree can never become part of this graph.
 * Coordinates are relative to the seedling above the soil. Direction bits are DOWN, UP,
 * NORTH, SOUTH, WEST, EAST. Indices belong to a single growth state.
 */
public final class TreeVoxelGraph {
    public enum Kind { TRUNK, BRANCH, ROOT }
    public static final int REACH = 14;
    public static final int MIN_Y = -16, MAX_Y = 63;
    static final int[] DX = {0, 0, 0, 0, -1, 1}, DY = {-1, 1, 0, 0, 0, 0}, DZ = {0, 0, -1, 1, 0, 0};
    private static final Kind[] KINDS = Kind.values();
    private int[] cells = new int[64], parents = new int[64];
    private byte[] kinds = new byte[64], edges = new byte[64], radii = new byte[64], rootRadii = new byte[64];
    private boolean[] rootFill = new boolean[64], solidRoot = new boolean[64];
    private double[] conductingArea = new double[64];
    private int count;
    private final CellTable wood = new CellTable();
    private int[] leafCells = new int[64], queue = new int[64];
    private byte[] leafDistances = new byte[64];
    private final CellTable foliage = new CellTable();
    private int leaves;

    static boolean contains(int x, int y, int z) {
        return x >= -REACH && x <= REACH && z >= -REACH && z <= REACH && y >= MIN_Y && y <= MAX_Y;
    }

    private static int key(int x, int y, int z) { return ((y - MIN_Y) << 10) | ((z + 15) << 5) | (x + 15); }
    private static int cellX(int k) { return (k & 31) - 15; }
    private static int cellY(int k) { return (k >>> 10) + MIN_Y; }
    private static int cellZ(int k) { return ((k >>> 5) & 31) - 15; }
    public int size() { return count; }
    public int x(int i) { return cellX(cells[i]); }
    public int y(int i) { return cellY(cells[i]); }
    public int z(int i) { return cellZ(cells[i]); }
    public int parent(int i) { return parents[i]; }
    public int radius(int i) { return radii[i]; }
    public Kind kind(int i) { return KINDS[kinds[i]]; }
    public int connections(int i) { return edges[i]; }
    public int indexAt(int x, int y, int z) { return contains(x, y, z) ? wood.get(key(x, y, z)) : -1; }
    public int leafCount() { return leaves; }
    public int leafX(int i) { return cellX(leafCells[i]); }
    public int leafY(int i) { return cellY(leafCells[i]); }
    public int leafZ(int i) { return cellZ(leafCells[i]); }
    public int leafDistance(int i) { return leafDistances[i]; }
    public int leafIndexAt(int x, int y, int z) { return contains(x, y, z) ? foliage.get(key(x, y, z)) : -1; }

    private static int direction(int dx, int dy, int dz) {
        return dy != 0 ? (dy < 0 ? 0 : 1) : dz != 0 ? (dz < 0 ? 2 : 3) : (dx < 0 ? 4 : 5);
    }
    private void link(int child, int parent) {
        int d = direction(x(child) - x(parent), y(child) - y(parent), z(child) - z(parent));
        edges[parent] |= (byte)(1 << d);
        edges[child] |= (byte)(1 << (d ^ 1));
    }
    int add(int x, int y, int z, int parent, Kind kind, int rootRadius) {
        return add(x, y, z, parent, kind, rootRadius, false, false);
    }
    int addSolidRoot(int x, int y, int z, int parent, int rootRadius) {
        return add(x, y, z, parent, Kind.ROOT, rootRadius, true, false);
    }
    int addRootFill(int x, int y, int z, int parent, int rootRadius) {
        return add(x, y, z, parent, Kind.ROOT, rootRadius, true, true);
    }
    private int add(int x, int y, int z, int parent, Kind kind, int rootRadius, boolean isSolidRoot, boolean isRootFill) {
        if (!contains(x, y, z) || indexAt(x, y, z) >= 0) return -1;
        if (parent < 0 ? count != 0 || x != 0 || y != 0 || z != 0 || kind != Kind.TRUNK
                : parent >= count || Math.abs(x - x(parent)) + Math.abs(y - y(parent)) + Math.abs(z - z(parent)) != 1)
            throw new IllegalArgumentException("Invalid tree edge");
        if (count == cells.length) {
            int n = count * 2;
            cells = Arrays.copyOf(cells, n); parents = Arrays.copyOf(parents, n);
            kinds = Arrays.copyOf(kinds, n); edges = Arrays.copyOf(edges, n);
            radii = Arrays.copyOf(radii, n); rootRadii = Arrays.copyOf(rootRadii, n);
            rootFill = Arrays.copyOf(rootFill, n); solidRoot = Arrays.copyOf(solidRoot, n);
            conductingArea = Arrays.copyOf(conductingArea, n);
        }
        int i = count++;
        cells[i] = key(x, y, z); parents[i] = parent; kinds[i] = (byte)kind.ordinal();
        edges[i] = 0; radii[i] = 1; rootRadii[i] = (byte)rootRadius;
        solidRoot[i] = isSolidRoot; rootFill[i] = isRootFill;
        wood.put(cells[i], i);
        if (parent >= 0) link(i, parent);
        return i;
    }

    /** Stable compaction; remap[i] < 0 discards a whole marked subtree. */
    void compact(int[] remap) {
        int n = 0;
        wood.clear();
        for (int i = 0; i < count; i++) {
            if (remap[i] < 0) continue;
            int p = parents[i];
            remap[i] = n;
            parents[n] = p < 0 ? -1 : remap[p];
            cells[n] = cells[i]; kinds[n] = kinds[i]; rootRadii[n] = rootRadii[i]; radii[n] = radii[i];
            solidRoot[n] = solidRoot[i]; rootFill[n] = rootFill[i];
            edges[n] = 0; wood.put(cells[n], n);
            if (p >= 0) link(n, parents[n]);
            n++;
        }
        count = n;
    }

    /** Unquantized sapwood area is propagated once; rounding every internode would destroy taper. */
    void thicken(double alpha, double exposure, double basalHeartwoodRadius, int matureHeight) {
        thicken(alpha, exposure, basalHeartwoodRadius, matureHeight, matureHeight, 8, 0);
    }

    void thicken(double alpha, double exposure, double basalHeartwoodRadius, int matureHeight, int maxTrunkRadius) {
        thicken(alpha, exposure, basalHeartwoodRadius, matureHeight, matureHeight, maxTrunkRadius, 0);
    }

    void thicken(double alpha, double exposure, double basalHeartwoodRadius, int matureHeight, int maxTrunkRadius,
                 double buttressHeight) {
        thicken(alpha, exposure, basalHeartwoodRadius, matureHeight, matureHeight, maxTrunkRadius, buttressHeight);
    }

    void thicken(double alpha, double exposure, double basalHeartwoodRadius, int realizedHeight, int targetHeight,
                 int maxTrunkRadius, double buttressHeight) {
        int effHeight = Math.max(1, realizedHeight);
        // Pass 1 (tip-to-base): propagate conducting sapwood area, heartwood, and Mattheck root-collar flare.
        // Non-mangrove solid roots and vertical buttress fill (solidRoot/rootFill) are sized in Pass 2 so they
        // thicken smoothly in lockstep with the trunk without ever causing sudden jumps in trunk radius.
        Arrays.fill(radii, 0, count, (byte)1);
        Arrays.fill(conductingArea, 0, count, 0);
        for (int i = count - 1; i >= 0; i--) {
            if (rootFill[i] || solidRoot[i]) continue;
            boolean root = kind(i) == Kind.ROOT;
            double area = Math.max(1, conductingArea[i]);
            if (root) {
                area = Math.max(area, Math.pow(Math.clamp(rootRadii[i], 1, 6), alpha));
            } else if (conductingArea[i] > 0) {
                area += (kind(i) == Kind.TRUNK ? 0.62 : 0.27) * (1 + exposure);
            }
            // The pipe model describes conducting sapwood. Mature trees also carry inert heartwood
            // and an exponential Mattheck root-collar flare near the ground (strictly decreasing with y
            // so monotonic upward taper r(child) <= r(parent) always holds).
            double total = area;
            if (kind(i) == Kind.TRUNK && conductingArea[i] >= 2) {
                if (basalHeartwoodRadius > 0) {
                    // Metzger/Gray parabolic taper profile up to 82% of realized height: fills all intermediate radii (r=3..7).
                    double spanY = Math.max(4.0, 0.82 * effHeight);
                    double u = Math.clamp(1.0 - y(i) / spanY, 0.0, 1.0);
                    double fraction = Math.pow(u, 0.72);
                    total += Math.pow(basalHeartwoodRadius * fraction, alpha);
                }
                if (effHeight >= 12 && y(i) <= 4 && conductingArea[i] >= 5) {
                    double flareScale = Math.clamp((conductingArea[i] - 4.0) / 14.0, 0, 1);
                    // Slender white-barked species (low heartwood) keep graceful slender root collars instead of oak-thick flares.
                    double speciesFlare = basalHeartwoodRadius < 2.2 ? 0.45 : 1.0;
                    double hFlare = Math.max(1.15, 0.08 * effHeight);
                    double flareR = (1.10 + 0.90 * exposure + 0.75 * Math.clamp((effHeight - 12.0) / 22.0, 0, 1))
                            * flareScale * speciesFlare * Math.exp(-y(i) / hFlare);
                    if (flareR > 0.15) total += Math.pow(flareR, alpha);
                }
            }
            double radius = Math.pow(total, 1.0 / alpha);
            // A hard clip at eight left long columns of identical cubes under dense
            // whorls. Keep the unrounded sapwood flow for the parent. Compress only
            // the outer half of a thick stem into the available voxel widths, with
            // a larger allowance for heartwood at the collar and less near the tip.
            if (kind(i) == Kind.TRUNK && radius > 4.0 && (buttressHeight == 0 || y(i) > buttressHeight)) {
                double y = Math.max(0, y(i));
                double relative = Math.min(1.0, y / Math.max(1, effHeight));
                double excess = radius - 4.0;
                double capacity = (2.7 + .22 * basalHeartwoodRadius) * (.75 + .5 / (2 + y)) * (1 - .80 * relative);
                double taper = buttressHeight == 0 ? 1 : Math.min(1.0, (y - buttressHeight) / 3.0);
                radius = 4.0 + excess * capacity / Math.sqrt(capacity * capacity + taper * excess * excess);
            }
            radii[i] = (byte)Math.clamp(Math.round(radius), radii[i], root ? 6 : maxTrunkRadius);
            int p = parents[i];
            // Roots anchor the stem without injecting synthetic canopy area down multiple trunk joints.
            if (p >= 0 && !root) {
                if (radii[i] > radii[p]) radii[p] = radii[i];
                conductingArea[p] += area;
            }
        }
        // Pass 2 (base-to-tip, parent index guaranteed < child index): size non-mangrove solid roots and
        // vertical buttress fill in lockstep with the trunk radius (never thicker than trunk collar - 1 or parent).
        for (int i = 0; i < count; i++) {
            if (!solidRoot[i] && !rootFill[i]) continue;
            int p = parents[i];
            int parentBound = p < 0 ? 6 : (kind(p) != Kind.ROOT ? Math.max(1, radii[p] - 1) : radii[p]);
            int limit = Math.min(rootRadii[i], parentBound);
            radii[i] = (byte)Math.clamp(limit, 1, 6);
        }
    }

    void beginFoliage() { foliage.clear(); leaves = 0; }
    void leafCandidate(int x, int y, int z) {
        if (!contains(x, y, z)) return;
        int k = key(x, y, z);
        if (wood.get(k) >= 0 || foliage.get(k) >= 0) return;
        if (leaves == leafCells.length) {
            leafCells = Arrays.copyOf(leafCells, leaves * 2);
            leafDistances = Arrays.copyOf(leafDistances, leaves * 2);
            queue = Arrays.copyOf(queue, leaves * 2);
        }
        foliage.put(k, leaves); leafCells[leaves] = k; leafDistances[leaves++] = 0;
    }

    /** Multi-source BFS through actual candidate leaves. Air pockets never shorten a distance. */
    void finishFoliage() {
        int tail = 0;
        for (int i = 0; i < leaves; i++) {
            int x = leafX(i), y = leafY(i), z = leafZ(i);
            for (int d = 0; d < 6; d++) {
                int w = indexAt(x + DX[d], y + DY[d], z + DZ[d]);
                if (w >= 0) {
                    queue[tail++] = i; leafDistances[i] = 1; break;
                }
            }
        }
        for (int head = 0; head < tail; head++) {
            int i = queue[head], dist = leafDistances[i] + 1;
            if (dist > 4) continue;
            int x = leafX(i), y = leafY(i), z = leafZ(i);
            for (int d = 0; d < 6; d++) {
                int j = leafIndexAt(x + DX[d], y + DY[d], z + DZ[d]);
                if (j >= 0 && leafDistances[j] == 0) { leafDistances[j] = (byte)dist; queue[tail++] = j; }
            }
        }
        if (tail == leaves) return;
        foliage.clear();
        int out = 0;
        for (int i = 0; i < leaves; i++) if (leafDistances[i] > 0) {
            leafCells[out] = leafCells[i]; leafDistances[out] = leafDistances[i];
            foliage.put(leafCells[out], out++);
        }
        leaves = out;
    }

    /** Removes isolated single-block diagonal leaf flecks hovering at the top/perimeter of a mature crown
     * (0 face-adjacent leaf neighbours and not directly capping a vertical wood tip from below). */
    void pruneIsolatedLeaves() {
        if (leaves <= 8) return;
        boolean[] drop = null;
        for (int i = 0; i < leaves; i++) {
            int x = leafX(i), y = leafY(i), z = leafZ(i);
            boolean hasAdjLeaf = false;
            for (int d = 0; d < 6; d++) {
                if (leafIndexAt(x + DX[d], y + DY[d], z + DZ[d]) >= 0) { hasAdjLeaf = true; break; }
            }
            if (!hasAdjLeaf && indexAt(x, y - 1, z) < 0) {
                if (drop == null) drop = new boolean[leaves];
                drop[i] = true;
            }
        }
        if (drop == null) return;
        foliage.clear();
        int kept = 0;
        for (int i = 0; i < leaves; i++) {
            if (drop[i]) continue;
            leafCells[kept] = leafCells[i];
            leafDistances[kept] = 0;
            foliage.put(leafCells[kept], kept++);
        }
        leaves = kept;
        // Re-run BFS distance compaction so remaining leaves always carry exact shortest path 1..4.
        finishFoliage();
    }

    /** Sparse primitive index. Allocations scale with occupied voxels rather than enclosing volume. */
    private static final class CellTable {
        private int[] keys = new int[128], values = new int[128];
        private int size;
        private int slot(int k) {
            int h = k * 0x9e3779b9;
            int i = (h ^ (h >>> 16)) & (keys.length - 1);
            while (values[i] != 0 && keys[i] != k) i = (i + 1) & (keys.length - 1);
            return i;
        }
        int get(int k) { return values[slot(k)] - 1; }
        void put(int k, int value) {
            if (size * 3 >= keys.length * 2) {
                int[] oldK = keys, oldV = values;
                keys = new int[oldK.length * 2]; values = new int[keys.length]; size = 0;
                for (int j = 0; j < oldV.length; j++) if (oldV[j] != 0) put(oldK[j], oldV[j] - 1);
            }
            int i = slot(k);
            if (values[i] == 0) size++;
            keys[i] = k; values[i] = value + 1;
        }
        void clear() { if (size != 0) Arrays.fill(values, 0); size = 0; }
    }
}
