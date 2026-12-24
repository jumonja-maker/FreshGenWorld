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
    private byte[] kinds = new byte[64], edges = new byte[64], radii = new byte[64], prevRadii = new byte[64], rootRadii = new byte[64];
    private boolean[] rootFill = new boolean[64], solidRoot = new boolean[64];
    private double[] conductingArea = new double[64], contRadii = new double[64];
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
            radii = Arrays.copyOf(radii, n); prevRadii = Arrays.copyOf(prevRadii, n); rootRadii = Arrays.copyOf(rootRadii, n);
            rootFill = Arrays.copyOf(rootFill, n); solidRoot = Arrays.copyOf(solidRoot, n);
            conductingArea = Arrays.copyOf(conductingArea, n);
            contRadii = Arrays.copyOf(contRadii, n);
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

    /**
     * Two-phase DynamicTrees-caliber hydraulic Pipe Model + non-saturating trunk normalization:
     * 1. Branches thicken along their own dendritic forks via r_cont = (sum r_child^alpha)^(1/alpha) + branchTaper,
     *    giving major scaffold boughs genuine r = 5 -> 4 -> 3 -> 2 -> 1 taper instead of uniform r = 1..2 twigs.
     * 2. Trunk forks step organically where real branches join; raw trunk pipe radius is normalized smoothly into
     *    this individual's allometric target envelope so tall trees never saturate into uniform r = 7 tubes.
     */
    void thicken(double alpha, double branchTaper, double exposure, double basalHeartwoodRadius,
                 int realizedHeight, int maxTrunkRadius, boolean tropicalCocoaTrunk) {
        if (count == 0) return;
        int effHeight = Math.max(1, realizedHeight);
        double effBranchTaper = branchTaper * (0.94 + 0.24 * exposure);
        double maxBranchCap = Math.max(1.5, Math.min(4.85, maxTrunkRadius - 1.5));

        // Pass 1A (tip-to-base): compute continuous unrounded branch radii and raw hydraulic trunk pipe demand.
        Arrays.fill(conductingArea, 0, count, 0.0);
        Arrays.fill(contRadii, 0, count, 1.0);
        for (int i = count - 1; i >= 0; i--) {
            if (rootFill[i] || solidRoot[i]) continue;
            Kind k = kind(i);
            double rCont;
            double contributedArea;
            if (k == Kind.ROOT) {
                rCont = Math.clamp(rootRadii[i], 1, 6);
                contributedArea = Math.pow(rCont, alpha);
            } else if (conductingArea[i] <= 0.0) {
                rCont = 1.0;
                contributedArea = 1.0;
            } else if (k == Kind.BRANCH) {
                double rPipe = Math.pow(conductingArea[i], 1.0 / alpha);
                rCont = Math.min(maxBranchCap, rPipe + effBranchTaper);
                contributedArea = Math.pow(rCont, alpha);
            } else {
                // Trunk node: conserve branch hydraulic area + mild per-internode vascular gain
                double trunkStepGain = 0.075 * (1.0 + 0.45 * exposure);
                double rPipe = Math.pow(conductingArea[i], 1.0 / alpha) + trunkStepGain;
                rCont = rPipe;
                contributedArea = Math.pow(rCont, alpha);
            }
            contRadii[i] = rCont;
            int p = parents[i];
            if (p >= 0 && k != Kind.ROOT) {
                conductingArea[p] += contributedArea;
            }
        }

        // Pass 1B (tip-to-base quantization, biomechanical bole taper & fork-collar continuity):
        // Scale raw trunk pipe demand smoothly into [1 .. targetBoleCap] while coupling Metzger wind-cantilever taper
        // and fork-collar continuity so boles never plateau into uniform tubes or drop in a cliff (e.g. r=6 -> r=3) at forks.
        double rawBasePipe = Math.max(1.0, contRadii[0]);
        double targetBoleBase = Math.min(maxTrunkRadius - 0.35,
                Math.max(1.0, Math.pow(Math.pow(Math.min(rawBasePipe, 5.4), alpha)
                        + Math.pow(Math.max(0.0, basalHeartwoodRadius), alpha), 1.0 / alpha)));

        int highestTrunkIdx = 0;
        for (int i = 1; i < count; i++) {
            if (kind(i) == Kind.TRUNK && y(i) >= y(highestTrunkIdx)) highestTrunkIdx = i;
        }
        int highestTrunkY = y(highestTrunkIdx);
        double apexMaxBranchContR = 0.0;
        boolean apexHasBranches = false;
        for (int i = 1; i < count; i++) {
            if (kind(i) == Kind.BRANCH && parents[i] >= 0 && kind(parents[i]) == Kind.TRUNK
                    && y(parents[i]) >= Math.max(1, highestTrunkY - 1)) {
                apexHasBranches = true;
                if (contRadii[i] > apexMaxBranchContR) apexMaxBranchContR = contRadii[i];
            }
        }
        boolean trunkTaperedToTop = highestTrunkY >= 2;
        double forkCeiling = Math.max(1.0, targetBoleBase - (highestTrunkY >= 4 ? 1.15 : 0.75));
        double trunkApexTarget = apexHasBranches
                ? Math.clamp(apexMaxBranchContR + 0.55, 1.0, forkCeiling)
                : Math.min(1.45, targetBoleBase);

        // Snapshot starting radii before this pulse so child->parent propagation can never cause > +2 jump in one pulse.
        System.arraycopy(radii, 0, prevRadii, 0, count);

        for (int i = count - 1; i >= 0; i--) {
            if (rootFill[i] || solidRoot[i]) continue;
            Kind k = kind(i);
            boolean root = k == Kind.ROOT;
            double displayR = contRadii[i];

            if (k == Kind.TRUNK && conductingArea[i] > 0.0) {
                int yi = y(i);
                if (rawBasePipe > 1.05) {
                    double norm = Math.clamp((displayR - 1.0) / (rawBasePipe - 1.0), 0.0, 1.0);
                    double pipeMapped = 1.0 + (targetBoleBase - 1.0) * Math.pow(norm, 0.90);
                    displayR = pipeMapped;
                }
                if (basalHeartwoodRadius > 0.0 && effHeight >= 4) {
                    double spanY = Math.max(3.5, 0.90 * effHeight);
                    double u = Math.clamp(1.0 - Math.max(0, yi) / spanY, 0.0, 1.0);
                    double boleFloor = 1.0 + (targetBoleBase - 1.0) * Math.pow(u, 0.80);
                    displayR = 0.48 * displayR + 0.52 * boleFloor;
                }
                if (effHeight >= 9 && yi < effHeight - 2 && yi < highestTrunkY) {
                    double rem = (effHeight - 1 - yi) / (double) effHeight;
                    double minStem = 1.35 + 0.125 * effHeight * Math.pow(rem, 0.96);
                    displayR = Math.max(displayR, Math.min(maxTrunkRadius - 1.0, minStem));
                }
                // Continuous base-to-apex bole taper: never inflate a young climbing tip or arrive at a fork as a flat r=6 club!
                if (trunkTaperedToTop && yi >= 1 && yi <= highestTrunkY && targetBoleBase > trunkApexTarget + 0.15) {
                    double frac = Math.clamp(yi / (double) highestTrunkY, 0.0, 1.0);
                    double collarEnvelope = targetBoleBase + (trunkApexTarget - targetBoleBase) * Math.pow(frac, 0.82);
                    displayR = Math.min(displayR, collarEnvelope);
                }
                if (tropicalCocoaTrunk && effHeight >= 15 && yi >= 0 && yi <= 6 && basalHeartwoodRadius >= 3.4) {
                    double cocoaBoost = 1.35 * Math.clamp(1.0 - yi / 7.5, 0.0, 1.0);
                    displayR += cocoaBoost;
                } else if (effHeight >= 10 && yi <= 1 && displayR >= 4.1) {
                    double speciesFlare = basalHeartwoodRadius < 2.2 ? 0.38 : 0.82;
                    double collar = speciesFlare * (yi == 0 ? 1.0 : (effHeight >= 18 ? 0.38 : 0.0))
                            * Math.clamp((displayR - 3.8) / 3.0, 0.0, 1.0);
                    displayR += collar;
                }
                double yPos = Math.max(0, yi);
                boolean conifer = alpha <= 2.08 && branchTaper >= 0.23;
                boolean slenderWhite = alpha <= 2.06 && !conifer;
                double highFade = (conifer || slenderWhite)
                        ? Math.clamp((yPos - 1.4) / 1.5, 0.0, 1.0)
                        : Math.clamp((yPos - 6.2) / 2.4, 0.0, 1.0);
                double effectiveCap = maxTrunkRadius - 0.65 * highFade * (maxTrunkRadius >= 8 ? 1.0 : 0.4);
                if (displayR > effectiveCap) {
                    displayR = effectiveCap;
                }
            } else if (k == Kind.BRANCH) {
                displayR = Math.min(displayR, maxBranchCap);
            }

            int limit = root ? 6 : maxTrunkRadius;
            int stepCap = Math.min(limit, prevRadii[i] + 2);
            int floorR = Math.max(prevRadii[i], radii[i]);
            int q = (int) Math.clamp(Math.round(displayR), Math.min(floorR, stepCap), stepCap);
            radii[i] = (byte) Math.max(prevRadii[i], q);

            int p = parents[i];
            if (p >= 0 && !root) {
                int pCap = Math.min(kind(p) == Kind.ROOT ? 6 : maxTrunkRadius, prevRadii[p] + 2);
                if (radii[i] > radii[p]) {
                    radii[p] = (byte) Math.min(pCap, radii[i]);
                }
            }
        }

        // Enforce strict monotonic child <= parent after +2 pulse rate-limiting, then size solid roots & buttress fill.
        for (int i = 1; i < count; i++) {
            if (kind(i) == Kind.ROOT) continue;
            int p = parents[i];
            if (p >= 0 && radii[i] > radii[p]) {
                radii[i] = radii[p];
            }
        }
        sizeSolidRoots();
    }

    /** Sizes non-mangrove solid surface roots and vertical buttress fill in lockstep with current trunk radii. */
    void sizeSolidRoots() {
        for (int i = 0; i < count; i++) {
            if (!solidRoot[i] && !rootFill[i]) continue;
            int p = parents[i];
            int parentBound = p < 0 ? 6 : (kind(p) != Kind.ROOT ? Math.max(1, radii[p] - 1) : radii[p]);
            int limit = Math.min(rootRadii[i], parentBound);
            radii[i] = (byte) Math.clamp(limit, 1, 6);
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

    /**
     * Hollows 100%-enclosed deep interior leaves (distance >= 2, surrounded on all 6 cardinal sides by wood
     * or surviving leaves) whenever every outward neighbor retains an alternate distance-preserving support path.
     * Eliminates invisible buried cutout leaf quads (which Fancy graphics & Iris shadow cascades never cull!)
     * without changing a single visible outer or underside leaf block or raising any leaf's DISTANCE.
     */
    void hollowBuriedInteriorLeaves() {
        if (leaves <= 48) return;
        boolean[] drop = null;
        for (int i = 0; i < leaves; i++) {
            int di = leafDistances[i];
            if (di < 2) continue;
            int x = leafX(i), y = leafY(i), z = leafZ(i);
            boolean enclosed6 = true;
            for (int d = 0; d < 6; d++) {
                int nx = x + DX[d], ny = y + DY[d], nz = z + DZ[d];
                if (indexAt(nx, ny, nz) >= 0) continue;
                int nb = leafIndexAt(nx, ny, nz);
                if (nb < 0 || (drop != null && drop[nb])) {
                    enclosed6 = false;
                    break;
                }
            }
            if (!enclosed6) continue;
            // Verify every outward dependent neighbor (leafDistances[nb] == di + 1) has another surviving support <= di
            boolean safeForDependents = true;
            for (int d = 0; d < 6; d++) {
                int nb = leafIndexAt(x + DX[d], y + DY[d], z + DZ[d]);
                if (nb < 0 || (drop != null && drop[nb]) || leafDistances[nb] <= di) continue;
                int nx = leafX(nb), ny = leafY(nb), nz = leafZ(nb);
                int needMaxDist = leafDistances[nb] - 1;
                boolean hasOtherSupport = false;
                for (int d2 = 0; d2 < 6; d2++) {
                    int sx = nx + DX[d2], sy = ny + DY[d2], sz = nz + DZ[d2];
                    int sLeaf = leafIndexAt(sx, sy, sz);
                    if (sLeaf >= 0 && sLeaf != i && (drop == null || !drop[sLeaf]) && leafDistances[sLeaf] <= needMaxDist) {
                        hasOtherSupport = true;
                        break;
                    }
                }
                if (!hasOtherSupport) {
                    safeForDependents = false;
                    break;
                }
            }
            if (!safeForDependents) continue;
            if (drop == null) drop = new boolean[leaves];
            drop[i] = true;
        }
        if (drop == null) return;
        foliage.clear();
        int kept = 0;
        for (int i = 0; i < leaves; i++) {
            if (drop[i]) continue;
            leafCells[kept] = leafCells[i];
            leafDistances[kept] = leafDistances[i];
            foliage.put(leafCells[kept], kept++);
        }
        leaves = kept;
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
