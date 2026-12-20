package dev.freshgenerator.landform;

import dev.freshgenerator.hydrology.CoastBiomes;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;

/** Four-connected components of the pre-river surface. The graph always sees the original labels,
 * never another component's replacement. Scratch belongs to one resolver; shared cells contain no resolver. */
final class SurfacePatches {
    static final int SMALL = 16, CLUSTER = 48, BORDER = 6;
    private static final double SEA = dev.freshgenerator.core.hydro.HydroModel.SEA_LEVEL;
    static final int OCEAN = 1, KEEP = 2, BEACH = 4;
    static final class Node {
        final int x, z, flags;
        final String id;
        final Holder<Biome> biome;
        final double ground;
        final boolean provisional, pocket;
        // Monotone proofs. A fallback reading an unresolved shore must never publish a proof using that shore.
        volatile boolean large;
        volatile String target;
        volatile Holder<Biome> targetBiome;
        Node(int x, int z, String id, double ground, int flags, boolean provisional) {
            this(x, z, id, null, ground, flags, provisional);
        }
        Node(int x, int z, String id, Holder<Biome> biome, double ground, int flags, boolean provisional) {
            this(x, z, id, biome, ground, flags, provisional, false);
        }
        Node(int x, int z, String id, Holder<Biome> biome, double ground, int flags, boolean provisional, boolean pocket) {
            this.x = x; this.z = z; this.id = id; this.biome = biome; this.ground = ground;
            this.flags = flags; this.provisional = provisional;
            this.pocket = pocket && !provisional;
        }
    }

    interface Grid { Node get(int x, int z); }
    private final Grid grid;
    private final Grid cachedGrid;
    private final Node[] patch = new Node[SMALL + 1], cluster = new Node[CLUSTER];
    // Reusable scratch for choose() to avoid per-call HashMap allocations on border cells.
    private String[] voteIds = new String[16];
    @SuppressWarnings("unchecked")
    private Holder<Biome>[] voteBiomes = new Holder[16];
    private int[] voteCounts = new int[16], voteFlags = new int[16];
    private static final int[] DX = {-1, 1, 0, 0}, DZ = {0, 0, -1, 1};
    private boolean provisional;

    SurfacePatches(Grid grid) { this(grid, null); }
    SurfacePatches(Grid grid, Grid cachedGrid) { this.grid = grid; this.cachedGrid = cachedGrid; }

    private static boolean contains(Node[] nodes, int n, int x, int z) {
        for (int i = 0; i < n; i++) if (nodes[i].x == x && nodes[i].z == z) return true;
        return false;
    }
    private Node adjacent(Node a, int dir) {
        Node b = grid.get(a.x + DX[dir], a.z + DZ[dir]);
        provisional |= b.provisional;
        return b;
    }

    /** Stop at the first proof of 17 connected cells, including an already proved neighbour. */
    private boolean large(Node start) {
        if (start.large) return true;
        if (cachedGrid != null) {
            for (int d = 0; d < 4; d++) {
                Node b = cachedGrid.get(start.x + DX[d], start.z + DZ[d]);
                if (b != null && b.large && b.id.equals(start.id)) {
                    if (!provisional) start.large = true;
                    return true;
                }
            }
        }
        patch[0] = start;
        int n = 1;
        for (int head = 0; head < n; head++) {
            Node a = patch[head];
            if (cachedGrid != null && head > 0) {
                for (int d = 0; d < 4; d++) {
                    Node b = cachedGrid.get(a.x + DX[d], a.z + DZ[d]);
                    if (b != null && b.large && b.id.equals(start.id)) {
                        if (!provisional) for (int i = 0; i < n; i++) patch[i].large = true;
                        return true;
                    }
                }
            }
            for (int d = 0; d < 4; d++) {
                if (contains(patch, n, a.x + DX[d], a.z + DZ[d])) continue;
                Node b = adjacent(a, d);
                if (!b.id.equals(start.id)) continue;
                patch[n++] = b;
                if (n > SMALL || b.large) {
                    if (!provisional) for (int i = 0; i < n; i++) patch[i].large = true;
                    return true;
                }
            }
        }
        return false;
    }

    boolean provisional() { return provisional; }

    String resolve(Node start) {
        provisional = start.provisional;
        if (start.large || (start.flags & (KEEP | OCEAN)) != 0) return start.id;
        String cached = start.target;
        if (cached != null) return cached;
        if (large(start)) return start.id;
        String winner = choose(start, false);
        // At a triple junction several distinct short slivers may touch. Never absorb a broad
        // transition strip as a whole. Vote only along the individual component's own edges.
        if (winner == null) winner = choose(start, true);
        if (winner == null) {
            if (!provisional) {
                start.targetBiome = start.biome;
                start.target = start.id;
            }
            return start.id;
        }
        return winner;
    }

    Holder<Biome> resolveBiome(Node start) {
        provisional = start.provisional;
        if (start.large || (start.flags & (KEEP | OCEAN)) != 0) return start.biome;
        Holder<Biome> cached = start.targetBiome;
        if (cached != null) return cached;
        if (large(start)) return start.biome;
        Holder<Biome> winner = chooseBiome(start, false);
        if (winner == null) winner = chooseBiome(start, true);
        if (winner == null) {
            if (!provisional) {
                start.targetBiome = start.biome;
                start.target = start.id;
            }
            return start.biome;
        }
        return winner;
    }

    private String choose(Node start, boolean single) {
        int idx = chooseIndex(start, single);
        return idx < 0 ? null : voteIds[idx];
    }

    private Holder<Biome> chooseBiome(Node start, boolean single) {
        int idx = chooseIndex(start, single);
        return idx < 0 ? null : voteBiomes[idx];
    }

    /** Each exposed edge must see the same large dry component ID directly or
     * through exactly one small neighbour. Only raw graph nodes and monotone
     * connectivity proofs are read. In particular no resolved target participates. */
    private Node enclosed(int size) {
        Node habitat = null;
        for (int i = 0; i < size; i++) {
            Node a = cluster[i];
            if (a.flags != 0) return null;
            for (int d = 0; d < 4; d++) {
                if (contains(cluster, size, a.x + DX[d], a.z + DZ[d])) continue;
                Node rim = adjacent(a, d);
                if (rim.flags != 0) return null;
                if (large(rim)) {
                    if (habitat != null && !habitat.id.equals(rim.id)) return null;
                    habitat = rim;
                } else {
                    boolean backed = false;
                    for (int k = 0; k < 4; k++) {
                        Node next = adjacent(rim, k);
                        if (next.flags != 0) return null;
                        if (!large(next)) continue;
                        if (habitat != null && !habitat.id.equals(next.id)) return null;
                        habitat = next;
                        backed = true;
                    }
                    if (!backed) return null;
                }
            }
        }
        return habitat;
    }

    private int chooseIndex(Node start, boolean single) {
        cluster[0] = start;
        int n = 1, vCount = 0;
        double top = start.ground;
        for (int head = 0; head < n; head++) {
            Node a = cluster[head];
            for (int d = 0; d < 4; d++) {
                if (contains(cluster, n, a.x + DX[d], a.z + DZ[d])) continue;
                Node b = adjacent(a, d);
                if ((b.flags & KEEP) != 0) continue;
                if (!large(b)) {
                    if ((b.flags & OCEAN) != 0) continue;
                    if (single && !b.id.equals(start.id)) continue;
                    if (n == (single ? SMALL : CLUSTER)) return -1;
                    cluster[n++] = b;
                    top = Math.max(top, b.ground);
                } else {
                    // Count every common edge, including multiple edges to the same neighbouring cell.
                    int slot = -1;
                    for (int i = 0; i < vCount; i++) {
                        if (voteIds[i].equals(b.id)) { slot = i; break; }
                    }
                    if (slot < 0) {
                        if (vCount == voteIds.length) {
                            int next = voteIds.length << 1;
                            voteIds = java.util.Arrays.copyOf(voteIds, next);
                            voteBiomes = java.util.Arrays.copyOf(voteBiomes, next);
                            voteCounts = java.util.Arrays.copyOf(voteCounts, next);
                            voteFlags = java.util.Arrays.copyOf(voteFlags, next);
                        }
                        slot = vCount++;
                        voteIds[slot] = b.id;
                        voteBiomes[slot] = b.biome;
                        voteCounts[slot] = 1;
                        voteFlags[slot] = b.flags;
                    } else {
                        voteCounts[slot]++;
                        voteFlags[slot] = b.flags;
                    }
                }
            }
        }
        // A broad patch can contact us through a single raw fringe of other tiny
        // labels. The fringe is not evidence of a second habitat on its own. For
        // larger islands, and islands with no direct mature neighbour, require a
        // *complete* one-habitat rim proof. A seven-cell transition, a shore, or
        // even one unclassified side still fails this test.
        if (single && (n > BORDER || vCount == 0)) {
            Node rim = enclosed(n);
            if (rim == null) return -1;
            voteIds[0] = rim.id;
            voteBiomes[0] = rim.biome;
            voteCounts[0] = 1;
            voteFlags[0] = rim.flags;
            vCount = 1;
        }
        int count = 0, best = 0, bestIdx = -1;
        String winner = null;
        for (int i = 0; i < vCount; i++) {
            String id = voteIds[i];
            int f = voteFlags[i];
            if ((f & OCEAN) != 0 && top >= SEA) continue;
            if ((f & BEACH) != 0) {
                // Permit an isolated depression wholly enclosed by sand up to the normal small-patch
                // limit. On a headland or at a junction the stricter six-cell limit still applies.
                int limit = vCount == 1 && top <= SEA + 3 ? SMALL : BORDER;
                if (n > limit || top > CoastBiomes.BEACH_TOP) continue;
            }
            count++;
            int c = voteCounts[i];
            if (c > best || c == best && id.compareTo(winner) < 0) {
                best = c;
                winner = id;
                bestIdx = i;
            }
        }
        if (count == 0 || count > 1 && n > BORDER) return -1;
        Holder<Biome> winnerBiome = voteBiomes[bestIdx];
        if (!provisional) {
            for (int i = 0; i < n; i++) {
                cluster[i].targetBiome = winnerBiome;
                cluster[i].target = winner;
            }
        }
        return bestIdx;
    }
}
