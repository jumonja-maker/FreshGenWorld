package dev.freshgenerator.client;

import dev.freshgenerator.client.CrownWearTracker.ChunkContribution;
import dev.freshgenerator.client.CrownWearTracker.OwnerKey;
import dev.freshgenerator.core.climate.WorldPrecipitationTracker;
import dev.freshgenerator.tree.DynamicBranchBlock;
import dev.freshgenerator.tree.DynamicRootySoilBlock;
import dev.freshgenerator.tree.DynamicSurfaceRootBlock;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

/**
 * Per-chunk natural canopy & crown-ownership index across loaded chunks (Plan 2.1 § 6.1).
 *
 * <p>Resolves connected foliage components to actual tree roots via bounded 6-way
 * {@link DynamicBranchBlock} graph traversal to {@link DynamicRootySoilBlock} (up to 48 steps
 * in loaded chunks) or vanilla/modded {@link BlockTags#LOGS} trunks, splitting touching trees
 * across separate roots and separating understory canopies with {@code >= 3}-block air gaps.
 */
final class ChunkCanopyIndex {
    private static final int REFRESH_TICKS = 400;
    private static final int MAX_BRANCH_STEPS = 144;
    private static final int MAX_LOG_STEPS = 52;
    private static final Direction[] CARDINALS = {Direction.EAST, Direction.WEST, Direction.SOUTH, Direction.NORTH};
    private static final Direction[] DOWN_FIRST_DIRS = {
            Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST, Direction.UP
    };

    static final byte SIDE_EAST = 1;
    static final byte SIDE_WEST = 2;
    static final byte SIDE_SOUTH = 4;
    static final byte SIDE_NORTH = 8;
    static final byte FLAG_EDGE_UNKNOWN = 16;
    static final byte FLAG_SOLID_ROOF = 32;

    private static final short[] EMPTY_CLUSTERS_MAP = new short[256];
    private static final short[] EMPTY_TOP_Y = new short[256];
    static {
        Arrays.fill(EMPTY_CLUSTERS_MAP, (short) -1);
        Arrays.fill(EMPTY_TOP_Y, Short.MIN_VALUE);
    }
    private static final Entry EMPTY = new Entry(
            new byte[0], EMPTY_TOP_Y, 0, 0L,
            EMPTY_CLUSTERS_MAP, null, null, new byte[256], new byte[256], new byte[256],
            new OwnerCluster[0], List.of());

    /** Pure block/height lookup interface allowing deterministic JUnit tests without a live ClientLevel. */
    interface BlockLookup {
        boolean isChunkLoaded(int cx, int cz);
        BlockState getBlockState(int x, int y, int z);
        int getMinY();
        int getMaxY();
        int getMotionBlockingHeight(int x, int z);
        int getMotionBlockingNoLeavesHeight(int x, int z);
    }

    /** Summary of one resolved crown owner inside a single chunk. */
    static final class OwnerCluster {
        final OwnerKey key;
        final LeafVisualProfile profile;
        final boolean understory;
        final int area;
        final int floweringCols;
        final int stage;
        final int repX, repY, repZ;
        final float meanDist;
        final float openE, openW, openS, openN;
        final float skyExposure;
        int liveCount;

        OwnerCluster(OwnerKey key, LeafVisualProfile profile, boolean understory,
                     int area, int floweringCols, int stage,
                     int repX, int repY, int repZ, float meanDist,
                     float openE, float openW, float openS, float openN, float skyExposure) {
            this.key = key;
            this.profile = profile;
            this.understory = understory;
            this.area = area;
            this.floweringCols = floweringCols;
            this.stage = stage;
            this.repX = repX;
            this.repY = repY;
            this.repZ = repZ;
            this.meanDist = meanDist;
            this.openE = openE;
            this.openW = openW;
            this.openS = openS;
            this.openN = openN;
            this.skyExposure = skyExposure;
            this.liveCount = area;
        }
    }

    static final class Entry {
        final byte[] xz;            // packed (dx << 4) | dz
        final short[] topY;
        final short[] colCluster;   // 256-slot map: (dz << 4) | dx -> upper cluster index or -1
        final short[] underCluster; // nullable 256-slot map: (dz << 4) | dx -> understory cluster index or -1
        final short[] underTopY;    // nullable 256-slot map: (dz << 4) | dx -> understory top leaf Y
        final byte[] openSidesMask; // 256-slot bitmask: E=1, W=2, S=4, N=8, EDGE_UNKNOWN=16, SOLID_ROOF=32
        final byte[] leafDistance;  // 256-slot LeavesBlock.DISTANCE (1..7)
        final byte[] leafProfileOrd;// 256-slot LeafVisualProfile ordinal or -1
        final OwnerCluster[] clusters;
        final List<ChunkContribution> contributions;
        int count;
        final long builtTick;

        Entry(byte[] xz, short[] topY, int count, long builtTick,
              short[] colCluster, short[] underCluster, short[] underTopY,
              byte[] openSidesMask, byte[] leafDistance, byte[] leafProfileOrd,
              OwnerCluster[] clusters, List<ChunkContribution> contributions) {
            this.xz = xz;
            this.topY = topY;
            this.count = count;
            this.builtTick = builtTick;
            this.colCluster = colCluster;
            this.underCluster = underCluster;
            this.underTopY = underTopY;
            this.openSidesMask = openSidesMask;
            this.leafDistance = leafDistance;
            this.leafProfileOrd = leafProfileOrd;
            this.clusters = clusters;
            this.contributions = contributions;
        }

        OwnerCluster clusterAtLocal(int dx, int dz) {
            int cid = colCluster[((dz & 15) << 4) | (dx & 15)];
            return cid >= 0 && cid < clusters.length ? clusters[cid] : null;
        }

        OwnerCluster underClusterAtLocal(int dx, int dz) {
            if (underCluster == null) return null;
            int cid = underCluster[((dz & 15) << 4) | (dx & 15)];
            return cid >= 0 && cid < clusters.length ? clusters[cid] : null;
        }

        int upperTopYAtLocal(int dx, int dz) {
            if (topY == null || topY.length != 256) return Integer.MIN_VALUE;
            int y = topY[((dz & 15) << 4) | (dx & 15)];
            return y == Short.MIN_VALUE ? Integer.MIN_VALUE : y;
        }

        int topYForEntry(int index, int dx, int dz) {
            if (topY.length == 256) {
                return topY[((dz & 15) << 4) | (dx & 15)];
            }
            return topY[index];
        }

        int underTopYAtLocal(int dx, int dz) {
            if (underTopY == null) return Integer.MIN_VALUE;
            int y = underTopY[((dz & 15) << 4) | (dx & 15)];
            return y == Short.MIN_VALUE ? Integer.MIN_VALUE : y;
        }

        /** Removes a confirmed disappeared leaf column while keeping colCluster, topY, counts, and arrays synchronized. */
        void removeAt(int index) {
            int last = count - 1;
            if (index < 0 || index > last) return;
            int packed = xz[index] & 0xFF;
            int dx = packed >>> 4, dz = packed & 15;
            int col = (dz << 4) | dx;
            int cid = colCluster[col];
            if (cid >= 0 && cid < clusters.length && clusters[cid].liveCount > 0) {
                clusters[cid].liveCount--;
            }
            colCluster[col] = -1;
            leafProfileOrd[col] = -1;
            if (topY.length == 256) {
                topY[col] = Short.MIN_VALUE;
            }
            if (index != last) {
                xz[index] = xz[last];
                if (topY.length != 256) {
                    topY[index] = topY[last];
                }
            }
            count = last;
        }
    }

    /** Result slot reused across probes to avoid per-probe allocations. */
    static final class Pick {
        int x, topY, z, entryIndex;
        Entry entry;
        OwnerCluster cluster;
    }

    private record SupportAnchor(byte kind, int x, int y, int z, int stage) {}

    private static final SupportAnchor NO_ANCHOR = new SupportAnchor((byte) -1, 0, 0, 0, 0);

    /**
     * Reusable zero-allocation primitive buffers for chunk canopy building & bounded 48-step branch traversal.
     * Eliminates Long boxing, HashMap$Node churn, and temporary BlockPos allocations (Review_RU § 3.A).
     */
    static final class BuildScratch {
        private static final int BFS_CAP = 1024; // >= 1 + 144 * 5 max pushed entries, power of 2
        private static final int BFS_MASK = BFS_CAP - 1;

        final long[] bfsDeque = new long[BFS_CAP];
        final long[] walkedNodes = new long[MAX_BRANCH_STEPS];
        final LongOpenHashSet bfsVisited = new LongOpenHashSet(256);
        // Exact-start memoization strictly within one immutable chunk snapshot (startBlockPosLong -> anchor or NO_ANCHOR)
        final Long2ObjectOpenHashMap<SupportAnchor> startMemo = new Long2ObjectOpenHashMap<>(64);
        final Long2ObjectOpenHashMap<SupportAnchor> foundAnchors = new Long2ObjectOpenHashMap<>(8);
        final ArrayList<SupportAnchor> anchorList = new ArrayList<>(8);

        final short[] colTopY = new short[256];
        final byte[] colCanonSpecies = new byte[256];
        final short[] colGroundY = new short[256];
        final short[] underY = new short[256];
        final byte[] underProfileOrd = new byte[256];
        final byte[] underCanonSpecies = new byte[256];
        final byte[] underDist = new byte[256];
        final short[] dummyUnderCluster = new short[256];
        final byte[] scratchXZ = new byte[256];

        final boolean[] compVisited = new boolean[256];
        final int[] compQueue = new int[256];
        final int[] compCols = new int[256];
        final int[] colAnchorIdx = new int[256];

        // Diagnostic counters (zero overhead)
        long rootWalkCalls;
        long rootMemoHits;
        long rootVisitedNodes;
        long bgBuilds;
        long visualBuilds;
    }

    private final Long2ObjectOpenHashMap<Entry> entries = new Long2ObjectOpenHashMap<>(512);
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private final BuildScratch scratch = new BuildScratch();
    private final int[] speciesCounts = new int[LeafVisualProfile.values().length];
    private final BlockPos.MutableBlockPos[] speciesSamplePos = new BlockPos.MutableBlockPos[LeafVisualProfile.values().length];
    private final BlockState[] speciesSampleState = new BlockState[LeafVisualProfile.values().length];
    private ClientLevel level;

    ChunkCanopyIndex() {
        for (int i = 0; i < speciesSamplePos.length; i++) {
            speciesSamplePos[i] = new BlockPos.MutableBlockPos();
        }
    }

    long rootWalkCalls() { return scratch.rootWalkCalls; }
    long rootMemoHits() { return scratch.rootMemoHits; }
    long bgBuilds() { return scratch.bgBuilds; }
    long visualBuilds() { return scratch.visualBuilds; }

    void bind(ClientLevel level) {
        if (this.level != level) {
            entries.clear();
            this.level = level;
        }
    }

    void clear() {
        entries.clear();
        level = null;
    }

    void unload(ChunkPos pos) {
        entries.remove(pos.pack());
    }

    /** Marks affected chunks stale so the next access or background sync rebuilds them immediately. */
    void invalidateChunks(LongOpenHashSet chunkKeys) {
        var it = chunkKeys.iterator();
        while (it.hasNext()) {
            entries.remove(it.nextLong());
        }
    }

    /**
     * Layer-2 authoritative indexer: ensures chunk (cx, cz) is indexed and synchronized with
     * CrownWearTracker + LongRangeCanopyMemory. Only rebuilds when missing or explicitly forced
     * (reactive invalidations handle real block/chunk changes; unchanged forests are never rebuilt idly).
     */
    Entry ensureIndexed(ClientLevel lvl, int cx, int cz, long simTick, boolean forceRefresh,
                        BlockColors colors, LongRangeCanopyMemory memory, CrownWearTracker tracker,
                        RandomGenerator rng, int focusX, int focusZ) {
        bind(lvl);
        long key = ChunkPos.pack(cx, cz);
        Entry e = entries.get(key);
        if (e == null || forceRefresh) {
            LevelChunk chunk = lvl.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
            if (chunk == null) {
                if (e != null) entries.remove(key);
                return null;
            }
            scratch.bgBuilds++;
            e = buildForLevel(lvl, chunk, cx, cz, simTick, colors, memory, rng);
            entries.put(key, e);
            if (tracker != null) {
                WorldPrecipitationTracker precip = ClientWindState.precipitation(lvl);
                double worldWet = precip != null ? precip.wetness() : 0.0;
                boolean worldRain = precip != null && precip.isRainingNow();
                tracker.updateChunk(key, e.contributions, simTick, worldWet, worldRain,
                        ClientWindState.synopticSpeed(lvl), focusX, focusZ);
            }
        }
        return e;
    }

    /** Returns an already-cached chunk Entry without rebuilding (null if not yet indexed). */
    Entry peekEntry(int cx, int cz) {
        return entries.get(ChunkPos.pack(cx, cz));
    }

    /**
     * Strictly read-only pick from an already-indexed chunk (Layer 3 visual consumer).
     * Never triggers synchronous chunk builds or CrownWearTracker updates/evictions!
     */
    boolean pickCachedColumn(int cx, int cz, RandomGenerator rng, Pick out) {
        Entry e = entries.get(ChunkPos.pack(cx, cz));
        if (e == null || e.count <= 0) return false;
        int idx = rng.nextInt(e.count);
        int packed = e.xz[idx] & 0xFF;
        int dx = packed >>> 4, dz = packed & 15;
        out.x = (cx << 4) + dx;
        out.z = (cz << 4) + dz;
        out.topY = e.topYForEntry(idx, dx, dz);
        out.entry = e;
        out.entryIndex = idx;
        out.cluster = e.clusterAtLocal(dx, dz);
        return true;
    }

    boolean pickColumn(ClientLevel lvl, int cx, int cz, long nowTick, boolean allowRefresh,
                       RandomGenerator rng, Pick out) {
        return pickColumn(lvl, cx, cz, nowTick, allowRefresh, null, null, null, rng, 0, 0, out);
    }

    boolean pickColumn(ClientLevel lvl, int cx, int cz, long nowTick, boolean allowRefresh,
                       BlockColors colors, LongRangeCanopyMemory memory,
                       RandomGenerator rng, Pick out) {
        return pickColumn(lvl, cx, cz, nowTick, allowRefresh, colors, memory, null, rng, 0, 0, out);
    }

    boolean pickColumn(ClientLevel lvl, int cx, int cz, long nowTick, boolean allowRefresh,
                       BlockColors colors, LongRangeCanopyMemory memory, CrownWearTracker tracker,
                       RandomGenerator rng, int focusX, int focusZ, Pick out) {
        bind(lvl);
        long key = ChunkPos.pack(cx, cz);
        Entry e = entries.get(key);
        if (e == null || (allowRefresh && nowTick - e.builtTick >= REFRESH_TICKS)) {
            LevelChunk chunk = lvl.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
            if (chunk == null) {
                if (e != null) entries.remove(key);
                return false;
            }
            scratch.visualBuilds++;
            e = buildForLevel(lvl, chunk, cx, cz, nowTick, colors, memory, rng);
            entries.put(key, e);
            if (tracker != null) {
                WorldPrecipitationTracker precip = ClientWindState.precipitation(lvl);
                double worldWet = precip != null ? precip.wetness() : 0.0;
                boolean worldRain = precip != null && precip.isRainingNow();
                tracker.updateChunk(key, e.contributions, nowTick, worldWet, worldRain,
                        ClientWindState.synopticSpeed(lvl), focusX, focusZ);
            }
        }
        if (e.count <= 0) return false;
        int idx = rng.nextInt(e.count);
        int packed = e.xz[idx] & 0xFF;
        int dx = packed >>> 4, dz = packed & 15;
        out.x = (cx << 4) + dx;
        out.z = (cz << 4) + dz;
        out.topY = e.topYForEntry(idx, dx, dz);
        out.entry = e;
        out.entryIndex = idx;
        out.cluster = e.clusterAtLocal(dx, dz);
        return true;
    }

    int canopyCount(ClientLevel lvl, int cx, int cz, long nowTick) {
        bind(lvl);
        long key = ChunkPos.pack(cx, cz);
        Entry e = entries.get(key);
        if (e == null) {
            LevelChunk chunk = lvl.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
            if (chunk == null) return 0;
            e = buildForLevel(lvl, chunk, cx, cz, nowTick, null, null, null);
            entries.put(key, e);
        }
        return e.count;
    }

    /** Canonical species ordinal: merges AZALEA and FLOWERING_AZALEA onto one shared owner identity. */
    static byte canonicalSpecies(LeafVisualProfile profile) {
        if (profile == LeafVisualProfile.FLOWERING_AZALEA) {
            return (byte) LeafVisualProfile.AZALEA.ordinal();
        }
        return (byte) profile.ordinal();
    }

    private Entry buildForLevel(ClientLevel lvl, LevelChunk centerChunk, int cx, int cz, long nowTick,
                                BlockColors colors, LongRangeCanopyMemory memory, RandomGenerator rng) {
        BlockLookup lookup = new LevelBlockLookup(lvl, centerChunk, cx, cz, cursor);
        Entry entry = buildPure(lookup, cx, cz, nowTick, scratch);

        if (memory != null) {
            if (entry.count == 0) {
                // Record confirmed empty / deforested chunk (negative record!)
                memory.record(cx, cz, null, 0, null, 0, 0f, 0f, 64, nowTick);
            } else {
                Arrays.fill(speciesCounts, 0);
                int baseX = cx << 4, baseZ = cz << 4;
                long sumY = 0;
                for (int i = 0; i < entry.count; i++) {
                    int packed = entry.xz[i] & 0xFF;
                    int dx = packed >>> 4, dz = packed & 15;
                    int x = baseX + dx, z = baseZ + dz;
                    int ly = entry.topYForEntry(i, dx, dz);
                    sumY += ly;
                    int ord = entry.leafProfileOrd[(dz << 4) | dx];
                    if (ord >= 0 && ord < speciesCounts.length) {
                        if (speciesCounts[ord] == 0) {
                            speciesSamplePos[ord].set(x, ly, z);
                            speciesSampleState[ord] = centerChunk.getBlockState(cursor.set(x, ly, z));
                        }
                        speciesCounts[ord]++;
                    }
                }
                int best1 = -1, best2 = -1, c1 = 0, c2 = 0;
                for (int i = 0; i < speciesCounts.length; i++) {
                    int c = speciesCounts[i];
                    if (c > c1) {
                        best2 = best1; c2 = c1;
                        best1 = i; c1 = c;
                    } else if (c > c2) {
                        best2 = i; c2 = c;
                    }
                }
                LeafVisualProfile[] all = LeafVisualProfile.values();
                LeafVisualProfile p1 = best1 >= 0 ? all[best1] : null;
                LeafVisualProfile p2 = best2 >= 0 ? all[best2] : null;
                int t1 = sampleProfileTint(p1, best1, colors, lvl, rng);
                int t2 = sampleProfileTint(p2, best2, colors, lvl, rng);
                float share = (c1 + c2) > 0 ? (float) c1 / (c1 + c2) : 1.0f;
                memory.record(cx, cz, p1, t1, p2, t2, share, entry.count / 256.0f, (int) (sumY / entry.count), nowTick);
            }
        }
        return entry;
    }

    /**
     * Pure, deterministic crown-ownership builder for chunk {@code (cx, cz)}.
     * Produces identical root-resolved {@link OwnerKey} splits regardless of chunk load order
     * once the connecting branch/trunk chunks are loaded.
     */
    static Entry buildPure(BlockLookup lookup, int cx, int cz, long nowTick) {
        return buildPure(lookup, cx, cz, nowTick, new BuildScratch());
    }

    static Entry buildPure(BlockLookup lookup, int cx, int cz, long nowTick, BuildScratch s) {
        int baseX = cx << 4, baseZ = cz << 4;
        int minY = lookup.getMinY();

        short[] colTopY = s.colTopY;
        byte[] colProfileOrd = new byte[256];
        byte[] colCanonSpecies = s.colCanonSpecies;
        byte[] colDist = new byte[256];
        byte[] colOpenMask = new byte[256];
        short[] colCluster = new short[256];
        short[] colGroundY = s.colGroundY;

        short[] underY = s.underY;
        byte[] underProfileOrd = s.underProfileOrd;
        byte[] underCanonSpecies = s.underCanonSpecies;
        byte[] underDist = s.underDist;

        Arrays.fill(colTopY, Short.MIN_VALUE);
        Arrays.fill(colProfileOrd, (byte) -1);
        Arrays.fill(colCanonSpecies, (byte) -1);
        Arrays.fill(colCluster, (short) -1);
        Arrays.fill(underY, Short.MIN_VALUE);
        Arrays.fill(underProfileOrd, (byte) -1);
        Arrays.fill(underCanonSpecies, (byte) -1);
        s.startMemo.clear();

        byte[] scratchXZ = s.scratchXZ;
        int count = 0;

        for (int dz = 0; dz < 16; dz++) {
            int z = baseZ + dz;
            for (int dx = 0; dx < 16; dx++) {
                int x = baseX + dx;
                int col = (dz << 4) | dx;
                int mb = lookup.getMotionBlockingHeight(x, z);
                int mbnl = lookup.getMotionBlockingNoLeavesHeight(x, z);
                colGroundY[col] = (short) mbnl;
                if (mb < minY) continue;

                BlockState st = lookup.getBlockState(x, mb, z);
                int leafY = mb;
                boolean underSolidRoof = false;
                LeafVisualProfile prof = LeafVisualProfile.natural(st);
                if (prof == null && st.is(Blocks.SNOW) && mb - 1 >= minY) {
                    BlockState below = lookup.getBlockState(x, mb - 1, z);
                    prof = LeafVisualProfile.natural(below);
                    if (prof != null) {
                        st = below;
                        leafY = mb - 1;
                    }
                }
                // Check for a roofed tree crown beneath a solid shelter roof (up to 12 blocks below MOTION_BLOCKING),
                // stopping early on solid ground / water without scanning 12 blocks underground on plains/oceans!
                if (prof == null && !st.isAir() && st.getFluidState().isEmpty()) {
                    int roofScanMin = Math.max(minY, mb - 12);
                    int solidStreak = 0;
                    boolean sawAir = false;
                    for (int ry = mb - 1; ry >= roofScanMin; ry--) {
                        BlockState below = lookup.getBlockState(x, ry, z);
                        LeafVisualProfile underRoofProf = LeafVisualProfile.natural(below);
                        if (underRoofProf != null) {
                            prof = underRoofProf;
                            st = below;
                            leafY = ry;
                            underSolidRoof = true;
                            break;
                        }
                        if (below.isAir() || below.canBeReplaced()) {
                            sawAir = true;
                            solidStreak = 0;
                        } else {
                            if (sawAir) break; // reached ground below open roof space
                            if (++solidStreak >= 2) break; // solid terrain (>=3 solid blocks from surface), not a roof
                        }
                    }
                }
                if (prof == null) continue;

                colTopY[col] = (short) leafY;
                colProfileOrd[col] = (byte) prof.ordinal();
                colCanonSpecies[col] = canonicalSpecies(prof);
                colDist[col] = st.getValue(LeavesBlock.DISTANCE).byteValue();
                colOpenMask[col] = computeOpenMask(lookup, x, leafY, z, underSolidRoof);
                scratchXZ[count] = (byte) ((dx << 4) | dz);
                count++;

                // Scan downward for a distinct understory canopy separated by >= 3 air blocks
                int yScan = leafY - 1;
                int scanMin = Math.max(minY, leafY - 20);
                while (yScan >= scanMin && LeafVisualProfile.natural(lookup.getBlockState(x, yScan, z)) != null) {
                    yScan--;
                }
                int airGap = 0;
                while (yScan >= scanMin) {
                    BlockState uSt = lookup.getBlockState(x, yScan, z);
                    if (uSt.isAir() || uSt.canBeReplaced()) {
                        airGap++;
                        yScan--;
                        continue;
                    }
                    if (airGap >= 3) {
                        LeafVisualProfile uProf = LeafVisualProfile.natural(uSt);
                        if (uProf != null) {
                            underY[col] = (short) yScan;
                            underProfileOrd[col] = (byte) uProf.ordinal();
                            underCanonSpecies[col] = canonicalSpecies(uProf);
                            underDist[col] = uSt.getValue(LeavesBlock.DISTANCE).byteValue();
                        }
                    }
                    break;
                }
            }
        }

        if (count == 0) {
            return new Entry(EMPTY.xz, EMPTY.topY, 0, nowTick,
                    EMPTY_CLUSTERS_MAP, null, null, new byte[256], new byte[256], colProfileOrd,
                    new OwnerCluster[0], List.of());
        }

        ArrayList<OwnerCluster> clusters = new ArrayList<>(12);
        ArrayList<ChunkContribution> contributions = new ArrayList<>(12);
        Map<OwnerKey, Integer> keyToClusterId = new HashMap<>(16);

        // 1. Connected components of top canopy -> root/trunk resolution & Voronoi splitting
        resolveLayer(lookup, baseX, baseZ, colTopY, colProfileOrd, colCanonSpecies, colDist,
                colOpenMask, colGroundY, colCluster, false, clusters, contributions, keyToClusterId, s);

        // 2. Understory connected components (distinct OwnerKey with KIND_UNDERSTORY, skyExposure = 0.35)
        Arrays.fill(s.dummyUnderCluster, (short) -1);
        int clustersBeforeUnder = clusters.size();
        resolveLayer(lookup, baseX, baseZ, underY, underProfileOrd, underCanonSpecies, underDist,
                null, colGroundY, s.dummyUnderCluster, true, clusters, contributions, keyToClusterId, s);
        short[] underClusterOut = null;
        short[] underTopYOut = null;
        if (clusters.size() > clustersBeforeUnder) {
            underClusterOut = s.dummyUnderCluster.clone();
            underTopYOut = underY.clone();
        }

        List<ChunkContribution> uniqueContribs = CrownWearTracker.deduplicateContributions(contributions);

        byte[] xz = new byte[count];
        System.arraycopy(scratchXZ, 0, xz, 0, count);
        short[] ty = colTopY.clone();
        return new Entry(xz, ty, count, nowTick,
                colCluster, underClusterOut, underTopYOut, colOpenMask, colDist, colProfileOrd,
                clusters.toArray(OwnerCluster[]::new), uniqueContribs);
    }

    private static void resolveLayer(BlockLookup lookup, int baseX, int baseZ,
                                     short[] layerY, byte[] profileOrd, byte[] canonSpecies, byte[] distArr,
                                     byte[] openMask, short[] groundY, short[] outColCluster, boolean understory,
                                     ArrayList<OwnerCluster> clusters, ArrayList<ChunkContribution> contributions,
                                     Map<OwnerKey, Integer> keyToClusterId, BuildScratch s) {
        boolean[] visited = s.compVisited;
        int[] queue = s.compQueue;
        int[] compCols = s.compCols;
        int[] colAnchorIdx = s.colAnchorIdx;
        Arrays.fill(visited, false);
        LeafVisualProfile[] allProfiles = LeafVisualProfile.values();

        for (int start = 0; start < 256; start++) {
            if (visited[start] || canonSpecies[start] < 0) continue;
            byte sp = canonSpecies[start];
            int qHead = 0, qTail = 0, compLen = 0;
            queue[qTail++] = start;
            visited[start] = true;

            while (qHead < qTail) {
                int c = queue[qHead++];
                compCols[compLen++] = c;
                int dx = c & 15, dz = c >>> 4;
                int cy = layerY[c];
                // 4-neighbor BFS within chunk
                for (int dir = 0; dir < 4; dir++) {
                    int ndx = dx + (dir == 0 ? 1 : (dir == 1 ? -1 : 0));
                    int ndz = dz + (dir == 2 ? 1 : (dir == 3 ? -1 : 0));
                    if (ndx < 0 || ndx >= 16 || ndz < 0 || ndz >= 16) continue;
                    int nc = (ndz << 4) | ndx;
                    if (visited[nc] || canonSpecies[nc] != sp) continue;
                    if (Math.abs(layerY[nc] - cy) <= (understory ? 3 : 4)) {
                        visited[nc] = true;
                        queue[qTail++] = nc;
                    }
                }
            }

            // Discover all reachable roots / trunks beneath this component (strictly in loaded chunks, zero boxing)
            s.foundAnchors.clear();
            s.anchorList.clear();
            for (int i = 0; i < compLen; i++) {
                int c = compCols[i];
                int wx = baseX + (c & 15);
                int wz = baseZ + (c >>> 4);
                int wy = layerY[c];
                SupportAnchor anchor = findSupportAnchor(lookup, wx, wy, wz, s);
                if (anchor != null) {
                    long ak = BlockPos.asLong(anchor.x, anchor.y, anchor.z);
                    if (s.foundAnchors.putIfAbsent(ak, anchor) == null) {
                        s.anchorList.add(anchor);
                    }
                }
            }

            int anchorCount = s.anchorList.size();
            if (anchorCount == 0) {
                // Fallback deterministic CANOPY_PATCH / UNDERSTORY keyed by canonical min (x, y, z)
                int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, minY = Integer.MAX_VALUE;
                for (int i = 0; i < compLen; i++) {
                    int c = compCols[i];
                    int wx = baseX + (c & 15), wz = baseZ + (c >>> 4), wy = layerY[c];
                    if (wx < minX || (wx == minX && wz < minZ) || (wx == minX && wz == minZ && wy < minY)) {
                        minX = wx; minZ = wz; minY = wy;
                    }
                }
                byte kind = understory ? OwnerKey.KIND_UNDERSTORY : OwnerKey.KIND_CANOPY_PATCH;
                OwnerKey key = new OwnerKey(kind, minX, (short) minY, minZ, sp);
                emitClusterGroup(lookup, baseX, baseZ, key, 12, sp, compCols, compLen, -1, colAnchorIdx,
                        layerY, profileOrd, distArr, openMask, groundY, outColCluster, understory,
                        allProfiles, clusters, contributions, keyToClusterId);
            } else if (anchorCount == 1) {
                SupportAnchor a = s.anchorList.get(0);
                byte kind = understory ? OwnerKey.KIND_UNDERSTORY : a.kind;
                OwnerKey key = new OwnerKey(kind, a.x, (short) a.y, a.z, sp);
                emitClusterGroup(lookup, baseX, baseZ, key, a.stage, sp, compCols, compLen, -1, colAnchorIdx,
                        layerY, profileOrd, distArr, openMask, groundY, outColCluster, understory,
                        allProfiles, clusters, contributions, keyToClusterId);
            } else {
                // Multiple distinct roots/trunks beneath touching crowns -> deterministic nearest-anchor Voronoi split!
                for (int i = 0; i < compLen; i++) {
                    int c = compCols[i];
                    int wx = baseX + (c & 15), wz = baseZ + (c >>> 4);
                    int bestIdx = 0;
                    SupportAnchor best = s.anchorList.get(0);
                    long bestD2 = distSq2D(wx, wz, best.x, best.z);
                    for (int j = 1; j < anchorCount; j++) {
                        SupportAnchor cand = s.anchorList.get(j);
                        long d2 = distSq2D(wx, wz, cand.x, cand.z);
                        if (d2 < bestD2 || (d2 == bestD2 && compareAnchor(cand, best) < 0)) {
                            bestD2 = d2;
                            best = cand;
                            bestIdx = j;
                        }
                    }
                    colAnchorIdx[i] = bestIdx;
                }
                for (int aIdx = 0; aIdx < anchorCount; aIdx++) {
                    SupportAnchor a = s.anchorList.get(aIdx);
                    byte kind = understory ? OwnerKey.KIND_UNDERSTORY : a.kind;
                    OwnerKey key = new OwnerKey(kind, a.x, (short) a.y, a.z, sp);
                    emitClusterGroup(lookup, baseX, baseZ, key, a.stage, sp, compCols, compLen, aIdx, colAnchorIdx,
                            layerY, profileOrd, distArr, openMask, groundY, outColCluster, understory,
                            allProfiles, clusters, contributions, keyToClusterId);
                }
            }
        }
    }

    private static void emitClusterGroup(BlockLookup lookup, int baseX, int baseZ,
                                         OwnerKey key, int stage, byte sp,
                                         int[] compCols, int compLen, int matchAnchorIdx, int[] colAnchorIdx,
                                         short[] layerY, byte[] profileOrd, byte[] distArr,
                                         byte[] openMask, short[] groundY, short[] outColCluster, boolean understory,
                                         LeafVisualProfile[] allProfiles,
                                         ArrayList<OwnerCluster> clusters, ArrayList<ChunkContribution> contributions,
                                         Map<OwnerKey, Integer> keyToClusterId) {
        int area = 0;
        int floweringCols = 0;
        int repX = baseX, repY = 64, repZ = baseZ, bestY = Integer.MIN_VALUE;
        double distSum = 0, skySum = 0, promSum = 0;
        float oE = 0, oW = 0, oS = 0, oN = 0;
        LeafVisualProfile repProfile = allProfiles[sp];

        for (int i = 0; i < compLen; i++) {
            if (matchAnchorIdx >= 0 && colAnchorIdx[i] != matchAnchorIdx) continue;
            int c = compCols[i];
            area++;
            int wx = baseX + (c & 15), wz = baseZ + (c >>> 4), wy = layerY[c];
            LeafVisualProfile colProf = allProfiles[profileOrd[c]];
            if (colProf == LeafVisualProfile.FLOWERING_AZALEA) {
                floweringCols++;
                repProfile = LeafVisualProfile.FLOWERING_AZALEA;
            }
            distSum += distArr[c];
            if (wy > bestY || (wy == bestY && (wx < repX || (wx == repX && wz < repZ)))) {
                bestY = wy;
                repX = wx;
                repY = wy;
                repZ = wz;
            }
            if (openMask != null) {
                byte mask = openMask[c];
                if ((mask & SIDE_EAST) != 0) oE++;
                if ((mask & SIDE_WEST) != 0) oW++;
                if ((mask & SIDE_SOUTH) != 0) oS++;
                if ((mask & SIDE_NORTH) != 0) oN++;
                skySum += (mask & FLAG_SOLID_ROOF) != 0 ? 0.0 : 1.0;
            } else {
                byte uMask = computeOpenMask(lookup, wx, wy, wz, false);
                if ((uMask & SIDE_EAST) != 0) oE++;
                if ((uMask & SIDE_WEST) != 0) oW++;
                if ((uMask & SIDE_SOUTH) != 0) oS++;
                if ((uMask & SIDE_NORTH) != 0) oN++;
                skySum += WorldPrecipitationTracker.UNDERSTORY_SKY_EXPOSURE;
            }
            promSum += Math.max(0, wy - groundY[c]);
        }
        if (area <= 0) return;

        float meanDist = (float) (distSum / area);
        float skyExp = (float) (skySum / area);
        float prom = (float) (promSum / area);
        OwnerCluster cluster = new OwnerCluster(
                key, repProfile, understory, area, floweringCols, stage,
                repX, repY, repZ, meanDist, oE, oW, oS, oN, skyExp);
        int cid = clusters.size();
        clusters.add(cluster);
        keyToClusterId.putIfAbsent(key, cid);
        for (int i = 0; i < compLen; i++) {
            if (matchAnchorIdx >= 0 && colAnchorIdx[i] != matchAnchorIdx) continue;
            outColCluster[compCols[i]] = (short) cid;
        }
        contributions.add(new ChunkContribution(
                key, repProfile, area, floweringCols, stage,
                repX, repY, repZ, meanDist, oE, oW, oS, oN, skyExp, prom));
    }

    /**
     * Traces from a foliage column down to its supporting tree root or trunk using zero-allocation
     * primitive buffers and exact start-block memoization strictly within the immutable chunk snapshot.
     */
    private static SupportAnchor findSupportAnchor(BlockLookup lookup, int x, int leafY, int z, BuildScratch s) {
        int minY = lookup.getMinY();
        int bottomY = leafY;
        int leafFloor = Math.max(minY, leafY - 10);
        while (bottomY > leafFloor && LeafVisualProfile.natural(lookup.getBlockState(x, bottomY - 1, z)) != null) {
            bottomY--;
        }

        // Check directly below the leaf column first, then 4 horizontal neighbors at bottomY and bottomY - 1
        int sx = 0, sy = 0, sz = 0;
        BlockState startState = null;
        if (bottomY - 1 >= minY) {
            BlockState below = lookup.getBlockState(x, bottomY - 1, z);
            if (isWoodSupport(below)) {
                sx = x; sy = bottomY - 1; sz = z;
                startState = below;
            }
        }
        if (startState == null) {
            outer:
            for (int dy = 0; dy >= -1; dy--) {
                int py = bottomY + dy;
                if (py < minY) continue;
                for (Direction d : CARDINALS) {
                    int nx = x + d.getStepX(), nz = z + d.getStepZ();
                    if (!lookup.isChunkLoaded(nx >> 4, nz >> 4)) continue;
                    BlockState nst = lookup.getBlockState(nx, py, nz);
                    if (isWoodSupport(nst)) {
                        sx = nx; sy = py; sz = nz;
                        startState = nst;
                        break outer;
                    }
                }
            }
        }
        if (startState == null) return null;

        long startKey = BlockPos.asLong(sx, sy, sz);
        SupportAnchor cached = s.startMemo.get(startKey);
        if (cached != null) {
            s.rootMemoHits++;
            return cached == NO_ANCHOR ? null : cached;
        }

        SupportAnchor result = null;
        if (startState.getBlock() instanceof DynamicBranchBlock branch) {
            result = walkDynamicBranchToRoot(lookup, sx, sy, sz, branch.family(), s);
        } else if (startState.is(BlockTags.LOGS)) {
            result = walkLogsToBase(lookup, sx, sy, sz);
        }
        s.startMemo.put(startKey, result == null ? NO_ANCHOR : result);
        return result;
    }

    private static boolean isWoodSupport(BlockState st) {
        return (st.getBlock() instanceof DynamicBranchBlock && !(st.getBlock() instanceof DynamicSurfaceRootBlock))
                || st.is(BlockTags.LOGS);
    }

    /**
     * Primitive zero-allocation bounded BFS along mutual 6-way DynamicBranchBlock links
     * (strictly inside loaded chunks, exact 48-pop limit, DOWN-first priority, exact lowest-branch tie-break).
     */
    private static SupportAnchor walkDynamicBranchToRoot(BlockLookup lookup, int startX, int startY, int startZ,
                                                         dev.freshgenerator.tree.WoodFamily family, BuildScratch s) {
        s.rootWalkCalls++;
        long[] deque = s.bfsDeque;
        LongOpenHashSet visited = s.bfsVisited;
        visited.clear();

        int head = 0, tail = 0;
        long startPacked = BlockPos.asLong(startX, startY, startZ);
        deque[tail] = startPacked;
        tail = (tail + 1) & BuildScratch.BFS_MASK;
        visited.add(startPacked);

        int steps = 0;
        int walkedCount = 0;
        long[] walked = s.walkedNodes;
        int lowX = startX, lowY = startY, lowZ = startZ;
        int minY = lookup.getMinY(), maxY = lookup.getMaxY();

        while (head != tail && steps < MAX_BRANCH_STEPS) {
            long curPacked = deque[head];
            head = (head + 1) & BuildScratch.BFS_MASK;
            if (steps > 0) {
                SupportAnchor memoHit = s.startMemo.get(curPacked);
                if (memoHit != null && memoHit != NO_ANCHOR && memoHit.kind == OwnerKey.KIND_ROOT_TREE) {
                    s.rootMemoHits++;
                    for (int i = 0; i < walkedCount; i++) s.startMemo.put(walked[i], memoHit);
                    return memoHit;
                }
            }
            if (walkedCount < walked.length) walked[walkedCount++] = curPacked;
            steps++;
            s.rootVisitedNodes++;

            int cx = BlockPos.getX(curPacked);
            int cy = BlockPos.getY(curPacked);
            int cz = BlockPos.getZ(curPacked);
            if (cy < lowY || (cy == lowY && (cx < lowX || (cx == lowX && cz < lowZ)))) {
                lowX = cx; lowY = cy; lowZ = cz;
            }
            if (!lookup.isChunkLoaded(cx >> 4, cz >> 4)) continue;
            BlockState curState = lookup.getBlockState(cx, cy, cz);
            if (!(curState.getBlock() instanceof DynamicBranchBlock curBranch) || curBranch.family() != family) {
                continue;
            }

            // Check directly below for DynamicRootySoilBlock (collar connection!)
            int downY = cy - 1;
            if (downY >= minY) {
                BlockState below = lookup.getBlockState(cx, downY, cz);
                if (below.getBlock() instanceof DynamicRootySoilBlock) {
                    int stage = below.getValue(DynamicRootySoilBlock.STAGE);
                    SupportAnchor found = new SupportAnchor(OwnerKey.KIND_ROOT_TREE, cx, downY, cz, stage);
                    for (int i = 0; i < walkedCount; i++) s.startMemo.put(walked[i], found);
                    return found;
                }
            }

            int curR = DynamicBranchBlock.radius(curState);
            for (Direction d : DOWN_FIRST_DIRS) {
                if (!curState.getValue(DynamicBranchBlock.connection(d))) continue;
                int nx = cx + d.getStepX();
                int ny = cy + d.getStepY();
                int nz = cz + d.getStepZ();
                if (ny < minY || ny > maxY) continue;
                if (!lookup.isChunkLoaded(nx >> 4, nz >> 4)) continue;
                long nk = BlockPos.asLong(nx, ny, nz);
                if (!visited.add(nk)) continue;
                BlockState nst = lookup.getBlockState(nx, ny, nz);
                if (nst.getBlock() instanceof DynamicRootySoilBlock) {
                    int stage = nst.getValue(DynamicRootySoilBlock.STAGE);
                    SupportAnchor found = new SupportAnchor(OwnerKey.KIND_ROOT_TREE, nx, ny, nz, stage);
                    for (int i = 0; i < walkedCount; i++) s.startMemo.put(walked[i], found);
                    return found;
                }
                if (nst.getBlock() instanceof DynamicBranchBlock nb
                        && !(nb instanceof DynamicSurfaceRootBlock)
                        && nb.family() == family
                        && nst.getValue(DynamicBranchBlock.connection(d.getOpposite()))) {
                    // Prioritize descending OR moving into strictly thicker parent limbs so tall 30-45m crowns walk straight to trunk!
                    if (d == Direction.DOWN || DynamicBranchBlock.radius(nst) > curR) {
                        head = (head - 1) & BuildScratch.BFS_MASK;
                        deque[head] = nk;
                    } else {
                        deque[tail] = nk;
                        tail = (tail + 1) & BuildScratch.BFS_MASK;
                    }
                }
            }
        }
        return new SupportAnchor(OwnerKey.KIND_LOG_TRUNK, lowX, lowY, lowZ, 12);
    }

    /** Walks vanilla/modded logs downward (including diagonal leaning steps) to the lowest trunk base. */
    private static SupportAnchor walkLogsToBase(BlockLookup lookup, int x, int y, int z) {
        int minY = lookup.getMinY();
        for (int step = 0; step < MAX_LOG_STEPS && y > minY; step++) {
            int ny = y - 1;
            if (lookup.isChunkLoaded(x >> 4, z >> 4) && isVanillaLog(lookup.getBlockState(x, ny, z))) {
                y = ny;
                continue;
            }
            boolean moved = false;
            for (Direction d : CARDINALS) {
                int nx = x + d.getStepX(), nz = z + d.getStepZ();
                if (lookup.isChunkLoaded(nx >> 4, nz >> 4) && isVanillaLog(lookup.getBlockState(nx, ny, nz))) {
                    x = nx; y = ny; z = nz;
                    moved = true;
                    break;
                }
            }
            if (!moved) break;
        }
        return new SupportAnchor(OwnerKey.KIND_LOG_TRUNK, x, y, z, 12);
    }

    private static boolean isVanillaLog(BlockState st) {
        return st.is(BlockTags.LOGS) && !(st.getBlock() instanceof DynamicBranchBlock);
    }

    private static byte computeOpenMask(BlockLookup lookup, int x, int y, int z, boolean solidRoofAbove) {
        int mask = solidRoofAbove ? FLAG_SOLID_ROOF : 0;
        for (int i = 0; i < 4; i++) {
            Direction d = CARDINALS[i];
            int nx = x + d.getStepX(), nz = z + d.getStepZ();
            if (!lookup.isChunkLoaded(nx >> 4, nz >> 4)) {
                mask |= FLAG_EDGE_UNKNOWN;
                continue;
            }
            BlockState nst = lookup.getBlockState(nx, y, nz);
            if (nst.isAir() || (nst.canBeReplaced() && !nst.is(BlockTags.LEAVES))) {
                mask |= (1 << i); // E=1, W=2, S=4, N=8
            }
        }
        return (byte) mask;
    }

    private static long distSq2D(int x1, int z1, int x2, int z2) {
        long dx = x1 - x2, dz = z1 - z2;
        return dx * dx + dz * dz;
    }

    private static int compareAnchor(SupportAnchor a, SupportAnchor b) {
        if (a.x != b.x) return Integer.compare(a.x, b.x);
        if (a.z != b.z) return Integer.compare(a.z, b.z);
        return Integer.compare(a.y, b.y);
    }

    private int sampleProfileTint(LeafVisualProfile profile, int ord, BlockColors colors,
                                  ClientLevel lvl, RandomGenerator rng) {
        if (profile == null || ord < 0) return 0;
        if (colors != null && rng != null && speciesSampleState[ord] != null) {
            return profile.tint(colors, lvl, speciesSampleState[ord], speciesSamplePos[ord],
                    profile.leafShape(), false, rng, true);
        }
        return rng != null ? profile.defaultTint(rng) : 0xff489624;
    }

    /** Zero-allocation ClientLevel adapter caching the center chunk and last neighbor chunk. */
    private static final class LevelBlockLookup implements BlockLookup {
        private final ClientLevel level;
        private final LevelChunk centerChunk;
        private final int centerCx, centerCz;
        private final BlockPos.MutableBlockPos cursor;
        private int lastCx = Integer.MIN_VALUE, lastCz = Integer.MIN_VALUE;
        private LevelChunk lastChunk;

        LevelBlockLookup(ClientLevel level, LevelChunk centerChunk, int cx, int cz, BlockPos.MutableBlockPos cursor) {
            this.level = level;
            this.centerChunk = centerChunk;
            this.centerCx = cx;
            this.centerCz = cz;
            this.cursor = cursor;
        }

        private LevelChunk chunkAt(int cx, int cz) {
            if (cx == centerCx && cz == centerCz) return centerChunk;
            if (cx == lastCx && cz == lastCz) return lastChunk;
            lastCx = cx;
            lastCz = cz;
            lastChunk = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
            return lastChunk;
        }

        @Override public boolean isChunkLoaded(int cx, int cz) { return chunkAt(cx, cz) != null; }

        @Override public BlockState getBlockState(int x, int y, int z) {
            LevelChunk ch = chunkAt(x >> 4, z >> 4);
            if (ch == null) return Blocks.AIR.defaultBlockState();
            return ch.getBlockState(cursor.set(x, y, z));
        }

        @Override public int getMinY() { return centerChunk.getMinY(); }

        @Override public int getMaxY() { return centerChunk.getMaxY(); }

        @Override public int getMotionBlockingHeight(int x, int z) {
            LevelChunk ch = chunkAt(x >> 4, z >> 4);
            return ch == null ? getMinY() - 1 : ch.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
        }

        @Override public int getMotionBlockingNoLeavesHeight(int x, int z) {
            LevelChunk ch = chunkAt(x >> 4, z >> 4);
            return ch == null ? getMinY() - 1 : ch.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        }
    }
}
