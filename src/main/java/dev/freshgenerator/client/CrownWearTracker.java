package dev.freshgenerator.client;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.climate.CrownSheddingModel;
import dev.freshgenerator.core.climate.CrownSheddingModel.ChannelState;
import dev.freshgenerator.core.climate.CrownSheddingModel.SpeciesWearProfile;
import dev.freshgenerator.core.climate.WorldPrecipitationTracker;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Three-tier client-level physical crown wear &amp; shedding tracker (Plan 3.0 § A1).
 *
 * <p>Lives inside {@link ClientWindState} (per {@code ClientLevel}) so camera switches,
 * {@code F3+T} resource reloads, {@code 0%} leaf amount, or {@code MINIMAL} particles
 * never reset or perturb tree state.
 *
 * <ul>
 *   <li>{@code activeOwners} ({@link HashMap}, hard ceiling 16,384; outer soft cap 16,000):
 *       active crowns ticked on their deterministic 20-tick phase slot.</li>
 *   <li>{@code loadedParked} ({@link LinkedHashMap}, cap 65,536, flat inline single-chunk layout):
 *       compact physical state for evicted crowns whose chunks are still loaded in the client world
 *       (zero {@code OwnerTerrainCache}, zero {@code phaseBuckets}), backed by reverse index
 *       {@code chunkToParked} so chunk unloads and real deforestation stay 100% conserved without
 *       overflowing unloaded {@code dormantHistory}.</li>
 *   <li>{@code dormantHistory} ({@link LinkedHashMap} LRU, cap 4,096): strictly unloaded/departed
 *       chunk shares; read-only visual queries never touch or reorder it.</li>
 * </ul>
 */
final class CrownWearTracker {
    static final int PHASE_STRIDE = 20; // 1/20 active owners per tick -> dt = 20 ticks = 1.0 s
    static final int MAX_ACTIVE_OWNERS = 16_384;
    static final int OUTER_SOFT_CAP = 16_000; // 384 slots reserved as headroom for near 9x9 bursts
    static final int NEAR_PROTECT_CHUNKS = 4; // 9x9 protected near neighborhood
    static final double OUTER_SWAP_HYSTERESIS = 48.0; // 3-chunk distance margin preventing stationary ping-pong
    static final int MAX_LOADED_PARKED = 65_536;
    static final int MAX_DORMANT_OWNERS = 4_096;

    /** Read-only classification of an owner's live status for long-range upwind checks. */
    enum OwnerStatus {
        ACTIVE_EMITTING,
        ACTIVE_QUIET,
        PARKED_LOADED,
        UNKNOWN
    }

    /** Typed collision-free owner identity across +-30,000,000 blocks. */
    record OwnerKey(byte kind, int x, short y, int z, byte species) {
        static final byte KIND_ROOT_TREE = 0;
        static final byte KIND_LOG_TRUNK = 1;
        static final byte KIND_CANOPY_PATCH = 2;
        static final byte KIND_UNDERSTORY = 3;

        long stableHash() {
            long h = (((long) x) * 0x9E3779B97F4A7C15L)
                    ^ (((long) z) * 0xBF58476D1CE4E5B9L)
                    ^ (((long) y) << 16)
                    ^ (((long) kind) << 8)
                    ^ (species & 0xFFL);
            return GradientNoise.mix(h);
        }

        int phaseSlot() {
            return Math.floorMod(Long.hashCode(stableHash()), PHASE_STRIDE);
        }
    }

    /** Per-chunk geometric contribution of one crown owner. */
    record ChunkContribution(
            OwnerKey key,
            LeafVisualProfile profile,
            int area,
            int floweringCols,
            int stage,
            int repX,
            int repY,
            int repZ,
            float meanDist,
            float openE,
            float openW,
            float openS,
            float openN,
            float skyExposure,
            float prominence
    ) {}

    /** Direct physical atmosphere sampler (bypasses 6-tick float particle flow cache). */
    @FunctionalInterface
    interface PhysicalSampler {
        boolean sample(int x, int y, int z, double[] out7);

        default boolean sampleOwner(OwnerState st, boolean worldRaining, double[] out7) {
            return sample(st.repX, st.repY, st.repZ, out7);
        }
    }

    /** Exact terrain-summary and upwind-shelter caches bound to one static crown representative block. */
    static final class OwnerTerrainCache {
        int bx, bz;
        int envVer;
        int minStamp = -1000;
        int clearGen;
        boolean valid;
        boolean hasHumidity;
        double groundY, canopyTopY, meanGroundY, gradX, gradZ;
        double waterGradX, waterGradZ, openWater, temp, humidity;

        // Dedicated zero-ULP upwind shelter cache (strictly isolated from terrain fields above!)
        int shelterBx, shelterBy, shelterBz;
        int shelterFlowVer;
        int shelterClearGen;
        int shelterRayGen;
        boolean shelterValid;
        double cachedShelter;
    }

    static boolean isBetterRep(ChunkContribution c, int bestArea, int rx, int ry, int rz) {
        if (c.area != bestArea) return c.area > bestArea;
        if (c.repX != rx) return c.repX < rx;
        if (c.repZ != rz) return c.repZ < rz;
        return c.repY < ry;
    }

    /** Combines any duplicate contributions for the same OwnerKey inside one chunk deterministically. */
    static List<ChunkContribution> deduplicateContributions(List<ChunkContribution> contribs) {
        int n = contribs.size();
        if (n <= 1) {
            if (n == 1 && contribs.get(0).area <= 0) return List.of();
            return n == 0 ? List.of() : List.copyOf(contribs);
        }
        // Fast check: most chunks already have unique positive keys
        boolean hasDupOrZero = false;
        HashMap<OwnerKey, ChunkContribution> byKey = null;
        for (int i = 0; i < n; i++) {
            ChunkContribution c = contribs.get(i);
            if (c.area <= 0) {
                hasDupOrZero = true;
                continue;
            }
            if (byKey == null) {
                for (int j = 0; j < i; j++) {
                    if (contribs.get(j).key.equals(c.key)) {
                        hasDupOrZero = true;
                        break;
                    }
                }
                if (!hasDupOrZero) continue;
                byKey = new HashMap<>(n * 2);
                for (int j = 0; j < i; j++) {
                    ChunkContribution prev = contribs.get(j);
                    if (prev.area > 0) mergeIntoMap(byKey, prev);
                }
            }
            mergeIntoMap(byKey, c);
        }
        if (!hasDupOrZero) return List.copyOf(contribs);
        if (byKey == null) {
            ArrayList<ChunkContribution> filtered = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                ChunkContribution c = contribs.get(i);
                if (c.area > 0) filtered.add(c);
            }
            return List.copyOf(filtered);
        }
        return List.copyOf(byKey.values());
    }

    private static void mergeIntoMap(HashMap<OwnerKey, ChunkContribution> byKey, ChunkContribution c) {
        ChunkContribution existing = byKey.get(c.key);
        if (existing == null) {
            byKey.put(c.key, c);
            return;
        }
        int tot = existing.area + c.area;
        boolean pickC = isBetterRep(c, existing.area, existing.repX, existing.repY, existing.repZ);
        byKey.put(c.key, new ChunkContribution(
                c.key, c.profile, tot, existing.floweringCols + c.floweringCols,
                Math.max(existing.stage, c.stage),
                pickC ? c.repX : existing.repX,
                pickC ? c.repY : existing.repY,
                pickC ? c.repZ : existing.repZ,
                (existing.meanDist * existing.area + c.meanDist * c.area) / tot,
                existing.openE + c.openE, existing.openW + c.openW,
                existing.openS + c.openS, existing.openN + c.openN,
                (existing.skyExposure * existing.area + c.skyExposure * c.area) / tot,
                (existing.prominence * existing.area + c.prominence * c.area) / tot
        ));
    }

    static final class OwnerState {
        final OwnerKey key;
        final LeafVisualProfile profile;
        final SpeciesWearProfile primaryProfile;
        final SpeciesWearProfile petalProfile;
        final int phaseSlot;
        final ChannelState primary = new ChannelState();
        final ChannelState petal;
        final OwnerTerrainCache terrainCache = new OwnerTerrainCache();

        final Long2ObjectOpenHashMap<ChunkContribution> chunks = new Long2ObjectOpenHashMap<>(4);
        int totalArea;
        int totalFloweringCols;
        int stage;
        int repX, repY, repZ;
        double meanDist;
        double openE, openW, openS, openN;
        double skyExposure;
        double prominence;

        double crownWet;
        long lastSimTick;
        boolean stepInitialized;
        int bucketIndex = -1;
        SpatialCell spatialCell;
        int spatialSlot = -1;
        // Cached exact chunk geometry for zero-allocation protection checks (-1 = uncomputed)
        int geomChunkCount = -1;
        int singleCx, singleCz;
        int minCx, maxCx, minCz, maxCz;

        OwnerState(OwnerKey key, LeafVisualProfile profile) {
            this.key = key;
            this.profile = profile;
            this.primaryProfile = SpeciesWearProfile.fromPhysics(profile.speciesPhysics);
            this.petalProfile = (profile == LeafVisualProfile.FLOWERING_AZALEA || profile == LeafVisualProfile.AZALEA)
                    ? SpeciesWearProfile.AZALEA_PETAL : null;
            this.petal = this.petalProfile != null ? new ChannelState() : null;
            this.phaseSlot = key.phaseSlot();
        }

        void recomputeGeometry() {
            int area = 0, flw = 0, bestStage = 0;
            double dSum = 0, eSum = 0, wSum = 0, sSum = 0, nSum = 0, skySum = 0, promSum = 0;
            int bestArea = -1;
            int rx = key.x, ry = key.y, rz = key.z;
            int count = 0;
            int oneCx = 0, oneCz = 0;
            int loCx = Integer.MAX_VALUE, hiCx = Integer.MIN_VALUE;
            int loCz = Integer.MAX_VALUE, hiCz = Integer.MIN_VALUE;
            for (var e : Long2ObjectMaps.fastIterable(chunks)) {
                long ck = e.getLongKey();
                ChunkContribution c = e.getValue();
                int cx = ChunkPos.getX(ck);
                int cz = ChunkPos.getZ(ck);
                if (count == 0) {
                    oneCx = cx;
                    oneCz = cz;
                }
                if (cx < loCx) loCx = cx;
                if (cx > hiCx) hiCx = cx;
                if (cz < loCz) loCz = cz;
                if (cz > hiCz) hiCz = cz;
                count++;
                area += c.area;
                flw += c.floweringCols;
                if (c.stage > bestStage) bestStage = c.stage;
                dSum += c.meanDist * c.area;
                eSum += c.openE;
                wSum += c.openW;
                sSum += c.openS;
                nSum += c.openN;
                skySum += c.skyExposure * c.area;
                promSum += c.prominence * c.area;
                if (isBetterRep(c, bestArea, rx, ry, rz)) {
                    bestArea = c.area;
                    rx = c.repX;
                    ry = c.repY;
                    rz = c.repZ;
                }
            }
            this.geomChunkCount = count;
            this.singleCx = oneCx;
            this.singleCz = oneCz;
            this.minCx = loCx;
            this.maxCx = hiCx;
            this.minCz = loCz;
            this.maxCz = hiCz;
            this.totalArea = area;
            this.totalFloweringCols = flw;
            this.stage = bestStage;
            this.repX = rx;
            this.repY = ry;
            this.repZ = rz;
            if (area > 0) {
                this.meanDist = dSum / area;
                this.openE = eSum;
                this.openW = wSum;
                this.openS = sSum;
                this.openN = nSum;
                this.skyExposure = skySum / area;
                this.prominence = promSum / area;
            } else {
                this.meanDist = 4.0;
                this.openE = this.openW = this.openS = this.openN = 0.0;
                this.skyExposure = 0.0;
                this.prominence = 0.0;
            }
        }
    }

    /**
     * Compact state for a loaded-but-evicted crown. Stores the single-chunk common case inline
     * without allocating a chunk map; falls back to {@code extraChunks} only for multi-chunk trees.
     */
    private static final class ParkedCrown {
        final OwnerKey key;
        final LeafVisualProfile profile;
        final SpeciesWearProfile primaryProfile;
        final SpeciesWearProfile petalProfile;
        final ChannelState primary = new ChannelState();
        final ChannelState petal;
        int totalArea;
        int totalFloweringCols;
        int stage;
        double crownWet;
        long lastSimTick;

        long firstChunkKey = Long.MIN_VALUE;
        ChunkContribution firstContrib;
        Long2ObjectOpenHashMap<ChunkContribution> extraChunks;

        ParkedCrown(OwnerKey key, LeafVisualProfile profile, SpeciesWearProfile primaryProfile,
                    SpeciesWearProfile petalProfile, ChannelState pri, ChannelState pet,
                    int stage, double crownWet, long lastSimTick) {
            this.key = key;
            this.profile = profile;
            this.primaryProfile = primaryProfile;
            this.petalProfile = petalProfile;
            this.primary.copyFrom(pri);
            if (petalProfile != null) {
                this.petal = new ChannelState();
                if (pet != null) this.petal.copyFrom(pet);
            } else {
                this.petal = null;
            }
            this.stage = stage;
            this.crownWet = crownWet;
            this.lastSimTick = lastSimTick;
        }

        boolean hasChunk(long ck) {
            if (firstContrib != null && firstChunkKey == ck) return true;
            return extraChunks != null && extraChunks.containsKey(ck);
        }

        ChunkContribution getChunk(long ck) {
            if (firstContrib != null && firstChunkKey == ck) return firstContrib;
            return extraChunks != null ? extraChunks.get(ck) : null;
        }

        ChunkContribution putChunk(long ck, ChunkContribution c) {
            ChunkContribution prev;
            if (firstContrib == null) {
                firstChunkKey = ck;
                firstContrib = c;
                prev = null;
            } else if (firstChunkKey == ck) {
                prev = firstContrib;
                firstContrib = c;
            } else {
                if (extraChunks == null) extraChunks = new Long2ObjectOpenHashMap<>(2);
                prev = extraChunks.put(ck, c);
            }
            recomputeTotals();
            return prev;
        }

        ChunkContribution removeChunk(long ck) {
            ChunkContribution removed = null;
            if (firstContrib != null && firstChunkKey == ck) {
                removed = firstContrib;
                firstContrib = null;
                firstChunkKey = Long.MIN_VALUE;
                if (extraChunks != null && !extraChunks.isEmpty()) {
                    var it = extraChunks.long2ObjectEntrySet().iterator();
                    var e = it.next();
                    firstChunkKey = e.getLongKey();
                    firstContrib = e.getValue();
                    it.remove();
                    if (extraChunks.isEmpty()) extraChunks = null;
                }
            } else if (extraChunks != null) {
                removed = extraChunks.remove(ck);
                if (extraChunks.isEmpty()) extraChunks = null;
            }
            recomputeTotals();
            return removed;
        }

        void recomputeTotals() {
            int area = 0, flw = 0, st = 0;
            if (firstContrib != null) {
                area += firstContrib.area;
                flw += firstContrib.floweringCols;
                st = Math.max(st, firstContrib.stage);
            }
            if (extraChunks != null) {
                for (ChunkContribution c : extraChunks.values()) {
                    area += c.area;
                    flw += c.floweringCols;
                    st = Math.max(st, c.stage);
                }
            }
            this.totalArea = area;
            this.totalFloweringCols = flw;
            if (st > 0) this.stage = st;
        }

        void copyChunksInto(OwnerState dst, Long2ObjectOpenHashMap<List<OwnerKey>> chunkToOwners) {
            if (firstContrib != null) {
                dst.chunks.put(firstChunkKey, firstContrib);
                addOwnerToChunkMap(chunkToOwners, firstChunkKey, key);
            }
            if (extraChunks != null) {
                for (var e : extraChunks.long2ObjectEntrySet()) {
                    dst.chunks.put(e.getLongKey(), e.getValue());
                    addOwnerToChunkMap(chunkToOwners, e.getLongKey(), key);
                }
            }
        }

        void removeAllFromChunkMap(Long2ObjectOpenHashMap<List<OwnerKey>> chunkToParked) {
            if (firstContrib != null) {
                removeOwnerFromChunkMap(chunkToParked, firstChunkKey, key);
            }
            if (extraChunks != null) {
                for (long ck : extraChunks.keySet()) {
                    removeOwnerFromChunkMap(chunkToParked, ck, key);
                }
            }
        }

        // Preview the same per-chunk replacement as activateNewOwner without mutating parked state.
        ChunkContribution representativeAfterPut(long chunkKey, ChunkContribution incoming) {
            ChunkContribution best = incoming;
            if (firstContrib != null && firstChunkKey != chunkKey
                    && isBetterRep(firstContrib, best.area, best.repX, best.repY, best.repZ)) {
                best = firstContrib;
            }
            if (extraChunks != null) {
                for (var entry : Long2ObjectMaps.fastIterable(extraChunks)) {
                    if (entry.getLongKey() == chunkKey) continue;
                    ChunkContribution c = entry.getValue();
                    if (isBetterRep(c, best.area, best.repX, best.repY, best.repZ)) best = c;
                }
            }
            return best;
        }
    }

    private static final class DormantRecord {
        final LeafVisualProfile profile;
        final SpeciesWearProfile primaryProfile;
        final SpeciesWearProfile petalProfile;
        final ChannelState primary = new ChannelState();
        final ChannelState petal;
        int savedArea;
        int savedFloweringCols;
        int stage;
        double crownWet;
        long lastSimTick;

        DormantRecord(LeafVisualProfile profile, SpeciesWearProfile primaryProfile, SpeciesWearProfile petalProfile,
                      int area, int flw, int stage, double crownWet, long lastSimTick,
                      ChannelState priPart, ChannelState petPart) {
            this.profile = profile;
            this.primaryProfile = primaryProfile;
            this.petalProfile = petalProfile;
            this.primary.copyFrom(priPart);
            if (petalProfile != null && petPart != null) {
                this.petal = new ChannelState();
                this.petal.copyFrom(petPart);
            } else {
                this.petal = null;
            }
            this.savedArea = area;
            this.savedFloweringCols = flw;
            this.stage = stage;
            this.crownWet = crownWet;
            this.lastSimTick = lastSimTick;
        }
    }

    // 4x4 chunks (64x64 blocks) empirically outperformed 1x1, 2x2, and 8x8 across axial, diagonal, grid, and dense flights.
    private static final int SPATIAL_CELL_SHIFT = 6;
    private static final int SPATIAL_CELL_MASK = (1 << SPATIAL_CELL_SHIFT) - 1;

    private static final class SpatialCell {
        final long cellKey;
        final int x0, x1, z0, z1;
        int listIndex;
        int size;
        long[] positions = new long[32];
        OwnerState[] owners = new OwnerState[32];

        SpatialCell(long cellKey, int cx, int cz) {
            this.cellKey = cellKey;
            this.x0 = cx << SPATIAL_CELL_SHIFT;
            this.x1 = this.x0 + SPATIAL_CELL_MASK;
            this.z0 = cz << SPATIAL_CELL_SHIFT;
            this.z1 = this.z0 + SPATIAL_CELL_MASK;
        }
    }

    private final long worldSeed;
    private final HashMap<OwnerKey, OwnerState> activeOwners = new HashMap<>(1024);
    // Built lazily on the first eviction search; exact activeOwners (HashMap) tie-break order is always preserved.
    private Long2ObjectOpenHashMap<SpatialCell> spatialCellMap;
    private SpatialCell[] spatialCells;
    private int[] cellX0, cellX1, cellZ0, cellZ1;
    private int spatialCellCount;
    private long[] cellHeapD2;
    private int[] cellHeapIdx;
    private OwnerState[] selHeapState = new OwnerState[32];
    private long[] selHeapDist = new long[32];
    private int[] selHeapSeq = new int[32];
    private long[] ordDistBuf = new long[32];
    private int[] tieRunStart = new int[16];
    private int[] tieRunEnd = new int[16];
    private long[] tieRunD2 = new long[16];
    @SuppressWarnings("unchecked")
    private final ArrayList<OwnerState>[] phaseBuckets = new ArrayList[PHASE_STRIDE];
    private final Long2ObjectOpenHashMap<List<OwnerKey>> chunkToOwners = new Long2ObjectOpenHashMap<>(512);

    // Tier 2: compact storage for evicted crowns whose chunks are STILL loaded
    private final LinkedHashMap<OwnerKey, ParkedCrown> loadedParked = new LinkedHashMap<>(256, 0.75f, false);
    private final Long2ObjectOpenHashMap<List<OwnerKey>> chunkToParked = new Long2ObjectOpenHashMap<>(512);

    // Tier 3: bounded LRU history strictly for UNLOADED chunks
    private final LinkedHashMap<OwnerKey, DormantRecord> dormantHistory = new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<OwnerKey, DormantRecord> eldest) {
            if (size() > MAX_DORMANT_OWNERS) {
                dormantEvictions++;
                return true;
            }
            return false;
        }
    };

    private final double[] sampleScratch = new double[7];
    private final ChannelState tmpPrimary = new ChannelState();
    private final ChannelState tmpPetal = new ChannelState();
    private final ChannelState mergeScratch = new ChannelState();

    private long activeEvictions;
    private long parkedEvictions;
    private long dormantEvictions;
    private long initCount;
    private long reactivations;

    // Exact O(1) distance upper-bound cache avoiding O(N) victim scans on outer rings that cannot displace any active crown
    private int activeTopologyEpoch;
    private int cachedDistEpoch = -1;
    private int cachedFocusX;
    private int cachedFocusZ;
    private double cachedMaxUnprotectedDist;
    private double cachedMaxAllDist;
    // Conservative only, and only for the exact focus that just admitted an outer group.
    private int postSwapEpoch = -1;
    private double postSwapUpper;

    CrownWearTracker(long worldSeed) {
        this.worldSeed = worldSeed;
        for (int i = 0; i < PHASE_STRIDE; i++) {
            phaseBuckets[i] = new ArrayList<>(128);
        }
    }

    void clear() {
        for (OwnerState st : activeOwners.values()) {
            st.bucketIndex = -1;
            st.spatialCell = null;
            st.spatialSlot = -1;
        }
        spatialCellMap = null;
        spatialCells = null;
        cellX0 = cellX1 = cellZ0 = cellZ1 = null;
        cellHeapD2 = null;
        cellHeapIdx = null;
        spatialCellCount = 0;
        activeOwners.clear();
        for (int i = 0; i < PHASE_STRIDE; i++) {
            phaseBuckets[i].clear();
        }
        chunkToOwners.clear();
        loadedParked.clear();
        chunkToParked.clear();
        dormantHistory.clear();
        activeEvictions = 0;
        parkedEvictions = 0;
        dormantEvictions = 0;
        initCount = 0;
        reactivations = 0;
        activeTopologyEpoch++;
        cachedDistEpoch = -1;
        postSwapEpoch = -1;
    }

    private void recomputeActiveGeometry(OwnerState st) {
        st.recomputeGeometry();
        if (spatialCellMap != null) {
            SpatialCell cell = st.spatialCell;
            int cx = st.repX >> SPATIAL_CELL_SHIFT;
            int cz = st.repZ >> SPATIAL_CELL_SHIFT;
            long ck = (((long) cx) << 32) | (cz & 0xffff_ffffL);
            if (cell != null && cell.cellKey == ck) {
                cell.positions[st.spatialSlot] = packedPosition(st);
            } else {
                if (cell != null) removeFromSpatial(st);
                addToSpatial(st);
            }
        }
        activeTopologyEpoch++;
    }

    private static long packedPosition(OwnerState st) {
        return ((long) st.repX << 32) | (st.repZ & 0xffff_ffffL);
    }

    private void ensureSpatialIndex() {
        if (spatialCellMap != null) return;
        int initCap = Math.max(64, activeOwners.size() >>> 6);
        spatialCellMap = new Long2ObjectOpenHashMap<>(initCap);
        spatialCells = new SpatialCell[initCap];
        cellX0 = new int[initCap];
        cellX1 = new int[initCap];
        cellZ0 = new int[initCap];
        cellZ1 = new int[initCap];
        cellHeapD2 = new long[initCap];
        cellHeapIdx = new int[initCap];
        spatialCellCount = 0;
        for (OwnerState st : activeOwners.values()) {
            addToSpatial(st);
        }
    }

    private void addToSpatial(OwnerState st) {
        int cx = st.repX >> SPATIAL_CELL_SHIFT;
        int cz = st.repZ >> SPATIAL_CELL_SHIFT;
        long ck = (((long) cx) << 32) | (cz & 0xffff_ffffL);
        SpatialCell cell = spatialCellMap.get(ck);
        if (cell == null) {
            cell = new SpatialCell(ck, cx, cz);
            int idx = spatialCellCount;
            if (idx == spatialCells.length) {
                int next = idx << 1;
                spatialCells = java.util.Arrays.copyOf(spatialCells, next);
                cellX0 = java.util.Arrays.copyOf(cellX0, next);
                cellX1 = java.util.Arrays.copyOf(cellX1, next);
                cellZ0 = java.util.Arrays.copyOf(cellZ0, next);
                cellZ1 = java.util.Arrays.copyOf(cellZ1, next);
                cellHeapD2 = new long[next];
                cellHeapIdx = new int[next];
            }
            cell.listIndex = idx;
            spatialCells[idx] = cell;
            cellX0[idx] = cell.x0;
            cellX1[idx] = cell.x1;
            cellZ0[idx] = cell.z0;
            cellZ1[idx] = cell.z1;
            spatialCellCount = idx + 1;
            spatialCellMap.put(ck, cell);
        }
        int slot = cell.size;
        if (slot == cell.positions.length) {
            int next = slot << 1;
            cell.positions = java.util.Arrays.copyOf(cell.positions, next);
            cell.owners = java.util.Arrays.copyOf(cell.owners, next);
        }
        cell.positions[slot] = packedPosition(st);
        cell.owners[slot] = st;
        cell.size = slot + 1;
        st.spatialCell = cell;
        st.spatialSlot = slot;
    }

    private void removeFromSpatial(OwnerState st) {
        SpatialCell cell = st.spatialCell;
        if (cell == null) return;
        int slot = st.spatialSlot;
        int last = --cell.size;
        if (slot != last) {
            OwnerState moved = cell.owners[last];
            cell.owners[slot] = moved;
            cell.positions[slot] = cell.positions[last];
            moved.spatialSlot = slot;
        }
        cell.owners[last] = null;
        st.spatialCell = null;
        st.spatialSlot = -1;
        if (last == 0) {
            spatialCellMap.remove(cell.cellKey);
            int cIdx = cell.listIndex;
            int cLast = --spatialCellCount;
            if (cIdx != cLast) {
                SpatialCell movedCell = spatialCells[cLast];
                spatialCells[cIdx] = movedCell;
                cellX0[cIdx] = cellX0[cLast];
                cellX1[cIdx] = cellX1[cLast];
                cellZ0[cIdx] = cellZ0[cLast];
                cellZ1[cIdx] = cellZ1[cLast];
                movedCell.listIndex = cIdx;
            }
            spatialCells[cLast] = null;
        }
    }

    private void addActive(OwnerState st) {
        activeOwners.put(st.key, st);
        if (spatialCellMap != null) {
            addToSpatial(st);
        }
        ArrayList<OwnerState> bucket = phaseBuckets[st.phaseSlot];
        st.bucketIndex = bucket.size();
        bucket.add(st);
        activeTopologyEpoch++;
    }

    private void removeActive(OwnerState st) {
        activeOwners.remove(st.key);
        if (spatialCellMap != null) {
            removeFromSpatial(st);
        }
        ArrayList<OwnerState> bucket = phaseBuckets[st.phaseSlot];
        int idx = st.bucketIndex;
        if (idx >= 0 && idx < bucket.size() && bucket.get(idx) == st) {
            int last = bucket.size() - 1;
            if (idx != last) {
                OwnerState moved = bucket.get(last);
                bucket.set(idx, moved);
                moved.bucketIndex = idx;
            }
            bucket.remove(last);
        }
        st.bucketIndex = -1;
        activeTopologyEpoch++;
    }

    private static void addOwnerToChunkMap(Long2ObjectOpenHashMap<List<OwnerKey>> map, long ck, OwnerKey key) {
        List<OwnerKey> list = map.get(ck);
        if (list == null) {
            list = new ArrayList<>(4);
            list.add(key);
            map.put(ck, list);
        } else if (!list.contains(key)) {
            list.add(key);
        }
    }

    private static void removeOwnerFromChunkMap(Long2ObjectOpenHashMap<List<OwnerKey>> map, long ck, OwnerKey key) {
        List<OwnerKey> list = map.get(ck);
        if (list != null) {
            list.remove(key);
            if (list.isEmpty()) map.remove(ck);
        }
    }

    private static boolean isNearChunkCoords(int cx, int cz, int fcx, int fcz) {
        return Math.max(Math.abs((long) cx - fcx), Math.abs((long) cz - fcz)) <= NEAR_PROTECT_CHUNKS;
    }

    static boolean isNearChunk(long chunkKey, int focusX, int focusZ) {
        return isNearChunkCoords(ChunkPos.getX(chunkKey), ChunkPos.getZ(chunkKey), focusX >> 4, focusZ >> 4);
    }

    static boolean isOwnerProtected(OwnerState st, int focusX, int focusZ) {
        return isOwnerProtectedChunkCoords(st, focusX >> 4, focusZ >> 4);
    }

    private static boolean isOwnerProtectedChunkCoords(OwnerState st, int fcx, int fcz) {
        int count = st.chunks.size();
        if (count == 0) return false;
        if (st.geomChunkCount == count) {
            if (count == 1) {
                return isNearChunkCoords(st.singleCx, st.singleCz, fcx, fcz);
            }
            long loX = (long) fcx - NEAR_PROTECT_CHUNKS;
            long hiX = (long) fcx + NEAR_PROTECT_CHUNKS;
            long loZ = (long) fcz - NEAR_PROTECT_CHUNKS;
            long hiZ = (long) fcz + NEAR_PROTECT_CHUNKS;
            if (st.maxCx < loX || st.minCx > hiX || st.maxCz < loZ || st.minCz > hiZ) {
                return false;
            }
        }
        LongIterator it = st.chunks.keySet().iterator();
        while (it.hasNext()) {
            long ck = it.nextLong();
            if (isNearChunkCoords(ChunkPos.getX(ck), ChunkPos.getZ(ck), fcx, fcz)) return true;
        }
        return false;
    }

    int bucketTotalCount() {
        int sum = 0;
        for (int i = 0; i < PHASE_STRIDE; i++) sum += phaseBuckets[i].size();
        return sum;
    }

    int activeCount() { return activeOwners.size(); }

    int parkedCount() { return loadedParked.size(); }

    int dormantCount() { return dormantHistory.size(); }

    long activeEvictions() { return activeEvictions; }

    long parkedEvictions() { return parkedEvictions; }

    long dormantEvictions() { return dormantEvictions; }

    long initCount() { return initCount; }

    long reactivations() { return reactivations; }

    /** Zero-allocation fast check whether a cached chunk has any owner missing from activeOwners or unattached to chunkKey. */
    boolean needsReactivation(long chunkKey, List<ChunkContribution> contribs) {
        int n = contribs.size();
        if (n == 0) return false;
        for (int i = 0; i < n; i++) {
            ChunkContribution c = contribs.get(i);
            if (c.area <= 0) continue;
            OwnerState st = activeOwners.get(c.key);
            if (st == null || !st.chunks.containsKey(chunkKey)) return true;
        }
        return false;
    }

    /** Read-only status query distinguishing quiet active crowns from parked loaded crowns and unknown chunks. */
    OwnerStatus statusOf(OwnerKey key) {
        OwnerState st = activeOwners.get(key);
        if (st != null) {
            double r = st.primary.visibleRate + (st.petal != null ? st.petal.visibleRate : 0.0);
            return r > 1e-6 ? OwnerStatus.ACTIVE_EMITTING : OwnerStatus.ACTIVE_QUIET;
        }
        if (loadedParked.containsKey(key)) return OwnerStatus.PARKED_LOADED;
        return OwnerStatus.UNKNOWN;
    }

    /**
     * Registers or updates all crown cluster contributions belonging to a loaded chunk.
     * Uses the unified admission gate shared with {@link #reactivateChunk}.
     */
    void updateChunk(long chunkKey, List<ChunkContribution> contribs, long simTicks,
                     double worldWetness, boolean worldRaining, double synopticWindSpeed,
                     int focusX, int focusZ) {
        admitChunk(chunkKey, contribs, simTicks, worldWetness, worldRaining, synopticWindSpeed,
                focusX, focusZ, false);
    }

    /**
     * Reactivates evicted/unattached owners from an already-cached {@link ChunkCanopyIndex.Entry}
     * without re-scanning blocks, duplicating area, or rejuvenating wear.
     * Returns {@code true} if at least one owner was activated or re-attached.
     */
    boolean reactivateChunk(long chunkKey, List<ChunkContribution> contribs, long simTicks,
                            double worldWetness, boolean worldRaining, double synopticWindSpeed,
                            int focusX, int focusZ) {
        if (!needsReactivation(chunkKey, contribs)) return false;
        return admitChunk(chunkKey, contribs, simTicks, worldWetness, worldRaining, synopticWindSpeed,
                focusX, focusZ, true);
    }

    private boolean admitChunk(long chunkKey, List<ChunkContribution> contribs, long simTicks,
                               double worldWetness, boolean worldRaining, double synopticWindSpeed,
                               int focusX, int focusZ, boolean reactivationOnly) {
        List<ChunkContribution> unique = deduplicateContributions(contribs);
        HashMap<OwnerKey, ChunkContribution> nextByKey = new HashMap<>(Math.max(4, unique.size() * 2));
        for (int i = 0, n = unique.size(); i < n; i++) {
            ChunkContribution c = unique.get(i);
            if (c.area > 0) nextByKey.put(c.key, c);
        }

        // 1. On real chunk rebuild (updateChunk), handle owners vanished from this still-loaded chunk
        //    (real deforestation) across BOTH activeOwners and loadedParked, NEVER wiping unloaded dormantHistory!
        if (!reactivationOnly) {
            List<OwnerKey> prevActive = chunkToOwners.get(chunkKey);
            if (prevActive != null) {
                for (int i = prevActive.size() - 1; i >= 0; i--) {
                    OwnerKey oldKey = prevActive.get(i);
                    if (nextByKey.containsKey(oldKey)) continue;
                    prevActive.remove(i);
                    OwnerState st = activeOwners.get(oldKey);
                    if (st == null) continue;
                    int oldArea = st.totalArea;
                    int oldFlw = st.totalFloweringCols;
                    st.chunks.remove(chunkKey);
                    recomputeActiveGeometry(st);
                    if (st.totalArea <= 0) {
                        removeActive(st);
                    } else {
                        scaleDownForDeforestation(st, oldArea, oldFlw);
                    }
                }
                if (prevActive.isEmpty()) chunkToOwners.remove(chunkKey);
            }
            List<OwnerKey> prevParked = chunkToParked.get(chunkKey);
            if (prevParked != null) {
                for (int i = prevParked.size() - 1; i >= 0; i--) {
                    OwnerKey oldKey = prevParked.get(i);
                    if (nextByKey.containsKey(oldKey)) continue;
                    prevParked.remove(i);
                    ParkedCrown pk = loadedParked.get(oldKey);
                    if (pk == null) continue;
                    int oldArea = pk.totalArea;
                    int oldFlw = pk.totalFloweringCols;
                    pk.removeChunk(chunkKey);
                    if (pk.totalArea <= 0) {
                        loadedParked.remove(oldKey);
                    } else {
                        scaleDownParkedForDeforestation(pk, oldArea, oldFlw);
                    }
                }
                if (prevParked.isEmpty()) chunkToParked.remove(chunkKey);
            }
        }

        if (nextByKey.isEmpty()) return false;

        boolean nearChunk = isNearChunk(chunkKey, focusX, focusZ);
        boolean changed = false;

        // 2. Update/attach contributions whose owner is ALREADY active (0 new active slots needed!)
        ArrayList<ChunkContribution> newIncoming = null;
        for (ChunkContribution contrib : nextByKey.values()) {
            OwnerState st = activeOwners.get(contrib.key);
            if (st != null) {
                boolean hadChunk = st.chunks.containsKey(chunkKey);
                if (reactivationOnly && hadChunk) continue;
                applyContributionToActive(st, chunkKey, contrib, hadChunk, simTicks, worldRaining, synopticWindSpeed);
                addOwnerToChunkMap(chunkToOwners, chunkKey, contrib.key);
                if (!hadChunk) {
                    // If this active owner also had leftover parked chunks from an earlier partial split, pull them in
                    ParkedCrown leftover = loadedParked.remove(contrib.key);
                    if (leftover != null) {
                        absorbParkedIntoActive(st, leftover, chunkKey, simTicks, worldRaining, synopticWindSpeed);
                    }
                    changed = true;
                }
            } else {
                if (newIncoming == null) newIncoming = new ArrayList<>(nextByKey.size());
                newIncoming.add(contrib);
            }
        }

        if (newIncoming == null || newIncoming.isEmpty()) return changed;

        int newCount = newIncoming.size();
        if (nearChunk) {
            // Near 9x9 chunk: always activate all new owners, then trim exact excess above MAX_ACTIVE_OWNERS
            for (int i = 0; i < newCount; i++) {
                activateNewOwner(chunkKey, newIncoming.get(i), simTicks, worldWetness, worldRaining, synopticWindSpeed);
            }
            if (reactivationOnly) reactivations += newCount;
            changed = true;
            int excess = activeOwners.size() - MAX_ACTIVE_OWNERS;
            if (excess > 0) {
                evictFarthestUnprotected(excess, focusX, focusZ);
            }
            return true;
        }

        // 3. Outer chunk (> 4 chunks from focus): strict group admission with reserved near headroom
        int freeToSoft = Math.max(0, OUTER_SOFT_CAP - activeOwners.size());
        int k = Math.max(0, newCount - freeToSoft);
        if (k == 0) {
            for (int i = 0; i < newCount; i++) {
                activateNewOwner(chunkKey, newIncoming.get(i), simTicks, worldWetness, worldRaining, synopticWindSpeed);
            }
            if (reactivationOnly) reactivations += newCount;
            return true;
        }

        // Compute exact max distance among incoming new owners using full combined repX/repZ.
        // Invariant: newIncoming contains only keys absent from activeOwners (disjoint by step 2 above).
        double maxNewDist = 0.0;
        for (int i = 0; i < newCount; i++) {
            ChunkContribution c = newIncoming.get(i);
            ParkedCrown pk = loadedParked.get(c.key);
            ChunkContribution rep = pk == null ? c : pk.representativeAfterPut(chunkKey, c);
            double d = Math.hypot((double) rep.repX - focusX, (double) rep.repZ - focusZ);
            if (d > maxNewDist) maxNewDist = d;
        }

        double rejectAt = maxNewDist + OUTER_SWAP_HYSTERESIS;
        OwnerState[] victims = mayDisplace(focusX, focusZ, rejectAt)
                ? selectFarthestUnprotectedK(focusX, focusZ, k, rejectAt) : null;
        if (victims != null && victims.length == k) {
            // All remaining unprotected owners are at most as far as the nearest victim.
            // Include the actual newly attached representatives, even after parked-history eviction.
            long upperD2 = squaredDistance(victims[k - 1], focusX, focusZ);
            for (int i = 0; i < victims.length; i++) {
                parkActiveOwner(victims[i]);
            }
            for (int i = 0; i < newCount; i++) {
                OwnerState added = activateNewOwner(chunkKey, newIncoming.get(i), simTicks, worldWetness,
                        worldRaining, synopticWindSpeed);
                upperD2 = Math.max(upperD2, squaredDistance(added, focusX, focusZ));
            }
            // Leave a block of slack for rounding. Never publish this as an exact cached distance.
            postSwapUpper = Math.sqrt(upperD2) + 1.0;
            postSwapEpoch = activeTopologyEpoch;
            if (reactivationOnly) reactivations += newCount;
            return true;
        }

        // Group does not qualify to displace closer active crowns -> keep updated/parked in loadedParked (0 lost state!)
        if (!reactivationOnly) {
            for (int i = 0; i < newCount; i++) {
                upsertParkedContribution(chunkKey, newIncoming.get(i), simTicks, worldWetness, worldRaining, synopticWindSpeed);
            }
        }
        return changed;
    }

    private boolean mayDisplace(int x, int z, double rejectAt) {
        boolean sameFocus = x == cachedFocusX && z == cachedFocusZ;
        if (cachedDistEpoch == activeTopologyEpoch) {
            double upper = sameFocus ? cachedMaxUnprotectedDist
                    : cachedMaxAllDist + Math.hypot((double) x - cachedFocusX, (double) z - cachedFocusZ);
            return rejectAt < upper;
        }
        return !sameFocus || postSwapEpoch != activeTopologyEpoch || rejectAt < postSwapUpper;
    }

    private static long squaredDistance(OwnerState st, int x, int z) {
        long dx = (long) st.repX - x, dz = (long) st.repZ - z;
        return dx * dx + dz * dz;
    }

    private void applyContributionToActive(OwnerState st, long chunkKey, ChunkContribution contrib,
                                           boolean hadChunk, long simTicks, boolean worldRaining,
                                           double synopticWindSpeed) {
        int oldArea = st.totalArea;
        int oldFlw = st.totalFloweringCols;
        st.chunks.put(chunkKey, contrib);
        recomputeActiveGeometry(st);
        int newArea = st.totalArea;
        int newFlw = st.totalFloweringCols;
        if (newArea < oldArea) {
            scaleDownForDeforestation(st, oldArea, oldFlw);
        } else if (newArea > oldArea) {
            int deltaArea = newArea - oldArea;
            int deltaFlw = Math.max(0, newFlw - oldFlw);
            if (!hadChunk) {
                mergeAddedChunkShare(st, oldArea, oldFlw, deltaArea, deltaFlw, simTicks, worldRaining, synopticWindSpeed);
            } else {
                inheritExistingRatio(st, oldArea, oldFlw, deltaArea, deltaFlw);
            }
        }
    }

    private OwnerState activateNewOwner(long chunkKey, ChunkContribution contrib, long simTicks,
                                  double worldWetness, boolean worldRaining, double synopticWindSpeed) {
        OwnerKey key = contrib.key;
        ParkedCrown parked = loadedParked.remove(key);
        OwnerState st = new OwnerState(key, contrib.profile);
        if (parked != null) {
            parked.removeAllFromChunkMap(chunkToParked);
            advanceParkedToTick(parked, simTicks, worldRaining, synopticWindSpeed);
            int prevParkedArea = parked.totalArea;
            int prevParkedFlw = parked.totalFloweringCols;
            boolean hadChunk = parked.hasChunk(chunkKey);
            parked.copyChunksInto(st, chunkToOwners);
            st.chunks.put(chunkKey, contrib);
            addOwnerToChunkMap(chunkToOwners, chunkKey, key);
            st.recomputeGeometry();

            st.primary.copyFrom(parked.primary);
            if (st.petal != null && parked.petal != null) {
                st.petal.copyFrom(parked.petal);
            }
            st.crownWet = parked.crownWet;
            st.lastSimTick = parked.lastSimTick;
            st.stepInitialized = true;

            if (st.totalArea < prevParkedArea && prevParkedArea > 0) {
                scaleDownForDeforestation(st, prevParkedArea, prevParkedFlw);
            } else if (st.totalArea > prevParkedArea && prevParkedArea > 0) {
                int deltaArea = st.totalArea - prevParkedArea;
                int deltaFlw = Math.max(0, st.totalFloweringCols - prevParkedFlw);
                if (!hadChunk) {
                    mergeAddedChunkShare(st, prevParkedArea, prevParkedFlw, deltaArea, deltaFlw,
                            simTicks, worldRaining, synopticWindSpeed);
                } else {
                    inheritExistingRatio(st, prevParkedArea, prevParkedFlw, deltaArea, deltaFlw);
                }
            }
            addActive(st);
            return st;
        }

        st.chunks.put(chunkKey, contrib);
        addOwnerToChunkMap(chunkToOwners, chunkKey, key);
        st.recomputeGeometry();
        restoreOrInitOwner(st, simTicks, worldWetness, worldRaining, synopticWindSpeed);
        addActive(st);
        return st;
    }

    private void absorbParkedIntoActive(OwnerState st, ParkedCrown parked, long alreadyUpdatedChunk,
                                        long simTicks, boolean worldRaining, double synopticWindSpeed) {
        parked.removeAllFromChunkMap(chunkToParked);
        if (parked.hasChunk(alreadyUpdatedChunk)) {
            // Subtract the already-handled chunk's share before merging remaining parked chunks
            ChunkContribution dup = parked.removeChunk(alreadyUpdatedChunk);
            if (dup != null && parked.totalArea <= 0) return;
        }
        if (parked.totalArea <= 0) return;
        long targetTick = Math.max(st.lastSimTick, Math.max(parked.lastSimTick, simTicks));
        advanceParkedToTick(parked, targetTick, worldRaining, synopticWindSpeed);
        int oldArea = st.totalArea;
        int oldFlw = st.totalFloweringCols;
        parked.copyChunksInto(st, chunkToOwners);
        recomputeActiveGeometry(st);
        if (oldArea > 0 && parked.totalArea > 0) {
            CrownSheddingModel.merge(st.primary, oldArea, parked.primary, parked.totalArea, mergeScratch);
            st.primary.copyFrom(mergeScratch);
            if (st.petal != null && parked.petal != null && (oldFlw + parked.totalFloweringCols) > 0) {
                CrownSheddingModel.merge(st.petal, oldFlw, parked.petal, parked.totalFloweringCols, mergeScratch);
                st.petal.copyFrom(mergeScratch);
            }
            st.crownWet = (st.crownWet * oldArea + parked.crownWet * parked.totalArea) / (oldArea + parked.totalArea);
        }
    }

    private void upsertParkedContribution(long chunkKey, ChunkContribution contrib, long simTicks,
                                          double worldWetness, boolean worldRaining, double synopticWindSpeed) {
        OwnerKey key = contrib.key;
        ParkedCrown pk = loadedParked.get(key);
        if (pk == null) {
            // Initialize a temporary OwnerState solely to reuse exact restoreOrInitOwner semantics, without touching activeOwners
            OwnerState tmp = new OwnerState(key, contrib.profile);
            tmp.chunks.put(chunkKey, contrib);
            tmp.recomputeGeometry();
            restoreOrInitOwner(tmp, simTicks, worldWetness, worldRaining, synopticWindSpeed);
            pk = new ParkedCrown(key, tmp.profile, tmp.primaryProfile, tmp.petalProfile,
                    tmp.primary, tmp.petal, tmp.stage, tmp.crownWet, tmp.lastSimTick);
            pk.putChunk(chunkKey, contrib);
            putLoadedParked(pk);
            addOwnerToChunkMap(chunkToParked, chunkKey, key);
            return;
        }
        advanceParkedToTick(pk, simTicks, worldRaining, synopticWindSpeed);
        int oldArea = pk.totalArea;
        int oldFlw = pk.totalFloweringCols;
        boolean hadChunk = pk.hasChunk(chunkKey);
        pk.putChunk(chunkKey, contrib);
        addOwnerToChunkMap(chunkToParked, chunkKey, key);
        int newArea = pk.totalArea;
        int newFlw = pk.totalFloweringCols;
        if (newArea < oldArea && oldArea > 0) {
            scaleDownParkedForDeforestation(pk, oldArea, oldFlw);
        } else if (newArea > oldArea && oldArea > 0) {
            int deltaArea = newArea - oldArea;
            int deltaFlw = Math.max(0, newFlw - oldFlw);
            if (!hadChunk) {
                mergeAddedShareIntoChannels(key, pk.primary, pk.petal, pk.petalProfile,
                        oldArea, oldFlw, deltaArea, deltaFlw, simTicks, worldRaining, synopticWindSpeed);
            } else {
                pk.primary.looseUnits *= (double) newArea / oldArea;
                if (pk.petal != null && oldFlw > 0 && deltaFlw > 0) {
                    pk.petal.looseUnits *= (double) newFlw / oldFlw;
                }
            }
        }
    }

    private void parkActiveOwner(OwnerState st) {
        removeActive(st);
        activeEvictions++;
        for (long ck : st.chunks.keySet()) {
            removeOwnerFromChunkMap(chunkToOwners, ck, st.key);
        }
        ParkedCrown existing = loadedParked.get(st.key);
        if (existing == null) {
            ParkedCrown pk = new ParkedCrown(st.key, st.profile, st.primaryProfile, st.petalProfile,
                    st.primary, st.petal, st.stage, st.crownWet, st.lastSimTick);
            for (var e : st.chunks.long2ObjectEntrySet()) {
                pk.putChunk(e.getLongKey(), e.getValue());
                addOwnerToChunkMap(chunkToParked, e.getLongKey(), st.key);
            }
            putLoadedParked(pk);
        } else {
            long syncTick = Math.max(existing.lastSimTick, st.lastSimTick);
            advanceParkedToTick(existing, syncTick, false, 1.5);
            int prevArea = existing.totalArea;
            int prevFlw = existing.totalFloweringCols;
            CrownSheddingModel.merge(existing.primary, prevArea, st.primary, st.totalArea, mergeScratch);
            existing.primary.copyFrom(mergeScratch);
            if (existing.petal != null && st.petal != null && (prevFlw + st.totalFloweringCols) > 0) {
                CrownSheddingModel.merge(existing.petal, prevFlw, st.petal, st.totalFloweringCols, mergeScratch);
                existing.petal.copyFrom(mergeScratch);
            }
            int combinedArea = prevArea + st.totalArea;
            if (combinedArea > 0) {
                existing.crownWet = (existing.crownWet * prevArea + st.crownWet * st.totalArea) / combinedArea;
            }
            existing.stage = Math.max(existing.stage, st.stage);
            existing.lastSimTick = syncTick;
            for (var e : st.chunks.long2ObjectEntrySet()) {
                existing.putChunk(e.getLongKey(), e.getValue());
                addOwnerToChunkMap(chunkToParked, e.getLongKey(), st.key);
            }
        }
    }

    private void putLoadedParked(ParkedCrown pk) {
        loadedParked.put(pk.key, pk);
        while (loadedParked.size() > MAX_LOADED_PARKED) {
            Iterator<Map.Entry<OwnerKey, ParkedCrown>> it = loadedParked.entrySet().iterator();
            if (!it.hasNext()) break;
            ParkedCrown eldest = it.next().getValue();
            it.remove();
            eldest.removeAllFromChunkMap(chunkToParked);
            parkedEvictions++;
            if (eldest.totalArea > 0) {
                stashDormantShare(eldest.key, eldest.profile, eldest.primaryProfile, eldest.petalProfile,
                        eldest.totalArea, eldest.totalFloweringCols, eldest.stage, eldest.crownWet,
                        eldest.lastSimTick, eldest.primary, eldest.petal);
            }
        }
    }

    /**
     * Moves an unloaded chunk's exact proportional share of every affected owner (both active and
     * loaded-parked) into {@code dormantHistory}, preserving exact conservation across any order.
     */
    void unloadChunk(long chunkKey, long simTicks) {
        List<OwnerKey> activeKeys = chunkToOwners.remove(chunkKey);
        if (activeKeys != null) {
            for (int i = 0, n = activeKeys.size(); i < n; i++) {
                OwnerKey key = activeKeys.get(i);
                OwnerState st = activeOwners.get(key);
                if (st == null) continue;
                ChunkContribution removed = st.chunks.remove(chunkKey);
                if (removed == null) continue;
                int oldArea = st.totalArea;
                int oldFlw = st.totalFloweringCols;
                int removedArea = removed.area;
                int removedFlw = removed.floweringCols;
                if (oldArea <= 0 || removedArea <= 0) {
                    recomputeActiveGeometry(st);
                    if (st.totalArea <= 0) removeActive(st);
                    continue;
                }
                CrownSheddingModel.split(st.primary, oldArea, removedArea, tmpPrimary);
                st.primary.looseUnits = Math.max(0.0, st.primary.looseUnits - tmpPrimary.looseUnits);

                ChannelState petPart = null;
                if (st.petal != null && removedFlw > 0 && oldFlw > 0) {
                    CrownSheddingModel.split(st.petal, oldFlw, removedFlw, tmpPetal);
                    st.petal.looseUnits = Math.max(0.0, st.petal.looseUnits - tmpPetal.looseUnits);
                    petPart = tmpPetal;
                }
                st.lastSimTick = simTicks;
                stashDormantShare(st.key, st.profile, st.primaryProfile, st.petalProfile,
                        removedArea, removedFlw, st.stage, st.crownWet, simTicks, tmpPrimary, petPart);

                recomputeActiveGeometry(st);
                if (st.totalArea <= 0) {
                    removeActive(st);
                }
            }
        }

        List<OwnerKey> parkedKeys = chunkToParked.remove(chunkKey);
        if (parkedKeys != null) {
            for (int i = 0, n = parkedKeys.size(); i < n; i++) {
                OwnerKey key = parkedKeys.get(i);
                ParkedCrown pk = loadedParked.get(key);
                if (pk == null) continue;
                int oldArea = pk.totalArea;
                int oldFlw = pk.totalFloweringCols;
                ChunkContribution removed = pk.removeChunk(chunkKey);
                if (removed == null) continue;
                int removedArea = removed.area;
                int removedFlw = removed.floweringCols;
                if (oldArea <= 0 || removedArea <= 0) {
                    if (pk.totalArea <= 0) loadedParked.remove(key);
                    continue;
                }
                CrownSheddingModel.split(pk.primary, oldArea, removedArea, tmpPrimary);
                pk.primary.looseUnits = Math.max(0.0, pk.primary.looseUnits - tmpPrimary.looseUnits);

                ChannelState petPart = null;
                if (pk.petal != null && removedFlw > 0 && oldFlw > 0) {
                    CrownSheddingModel.split(pk.petal, oldFlw, removedFlw, tmpPetal);
                    pk.petal.looseUnits = Math.max(0.0, pk.petal.looseUnits - tmpPetal.looseUnits);
                    petPart = tmpPetal;
                }
                stashDormantShare(pk.key, pk.profile, pk.primaryProfile, pk.petalProfile,
                        removedArea, removedFlw, pk.stage, pk.crownWet, pk.lastSimTick, tmpPrimary, petPart);

                if (pk.totalArea <= 0) {
                    loadedParked.remove(key);
                }
            }
        }
    }

    /**
     * Advances 1/20 of active owners on their deterministic phase slot ({@code simTicks % 20 == phaseSlot})
     * using a direct double-precision physical wind snapshot (strictly independent of graphics and camera).
     */
    void tickStep(long simTicks, long overworldClock, double rainLevel, boolean overcast,
                  WorldPrecipitationTracker precip, double synopticWindSpeed, PhysicalSampler sampler) {
        int slot = (int) Math.floorMod(simTicks, PHASE_STRIDE);
        ArrayList<OwnerState> bucket = phaseBuckets[slot];
        int bucketSize = bucket.size();
        if (bucketSize == 0) return;
        double daySine = Math.sin(Math.TAU * Math.floorMod(overworldClock, 24_000L) / 24_000.0);
        boolean worldRaining = precip.isRainingNow();
        double rainOnset = precip.onset();

        for (int i = 0; i < bucketSize; i++) {
            OwnerState st = bucket.get(i);
            if (st.totalArea <= 0) continue;
            long dt = st.stepInitialized ? Math.max(0L, simTicks - st.lastSimTick) : PHASE_STRIDE;
            if (dt <= 0L) continue;
            if (!sampler.sampleOwner(st, worldRaining, sampleScratch)) {
                continue;
            }
            st.lastSimTick = simTicks;
            st.stepInitialized = true;

            double ux = sampleScratch[0];
            double uz = sampleScratch[2];
            double hSpeed = Math.hypot(ux, uz);
            double gust = sampleScratch[4];
            double shelter = sampleScratch[5];
            boolean liquidRainAtCrown = sampleScratch[6] > 0.5;

            st.crownWet = WorldPrecipitationTracker.stepLocalCrownWetness(
                    st.crownWet, dt, worldRaining, liquidRainAtCrown, rainLevel,
                    st.skyExposure, synopticWindSpeed, daySine);

            double readiness = CrownSheddingModel.readiness(worldSeed, st.key.stableHash(), simTicks, st.stage);
            double windward = CrownSheddingModel.windwardExposure(
                    st.openE, st.openW, st.openS, st.openN, st.totalArea, ux, uz);

            CrownSheddingModel.stepChannel(
                    st.primary, st.primaryProfile, st.totalArea, dt, readiness,
                    hSpeed, gust, shelter, st.meanDist, windward, st.prominence,
                    st.skyExposure, rainOnset, st.crownWet, overworldClock, overcast);

            if (st.petal != null && st.petalProfile != null) {
                if (st.totalFloweringCols > 0) {
                    double petalReadiness = CrownSheddingModel.readiness(
                            worldSeed ^ 0x415A414C4541L, st.key.stableHash(), simTicks, st.stage);
                    CrownSheddingModel.stepChannel(
                            st.petal, st.petalProfile, st.totalFloweringCols, dt, petalReadiness,
                            hSpeed, gust, shelter, st.meanDist, windward, st.prominence,
                            st.skyExposure, rainOnset, st.crownWet, overworldClock, overcast);
                } else {
                    st.petal.visibleRate = 0.0;
                }
            }
        }
    }

    /** Advances only calm recovery & drying on confirmed night sleep (never multiplies current squall). */
    void onSleepSkip(long skippedTicks, long simTicks, double synopticWindSpeed) {
        if (skippedTicks <= 0L) return;
        double tauDry = WorldPrecipitationTracker.dryingTau(synopticWindSpeed, 0.0);
        double dryFactor = Math.exp(-skippedTicks / tauDry);
        for (OwnerState st : activeOwners.values()) {
            double readiness = CrownSheddingModel.readiness(worldSeed, st.key.stableHash(), simTicks, st.stage);
            CrownSheddingModel.onSleepSkip(st.primary, st.primaryProfile, st.totalArea, skippedTicks, readiness);
            if (st.petal != null && st.petalProfile != null && st.totalFloweringCols > 0) {
                double petReadiness = CrownSheddingModel.readiness(
                        worldSeed ^ 0x415A414C4541L, st.key.stableHash(), simTicks, st.stage);
                CrownSheddingModel.onSleepSkip(st.petal, st.petalProfile, st.totalFloweringCols, skippedTicks, petReadiness);
            }
            st.crownWet *= dryFactor;
            if (st.crownWet < 1e-4) st.crownWet = 0.0;
        }
        for (ParkedCrown pk : loadedParked.values()) {
            advanceParkedToTick(pk, simTicks, false, synopticWindSpeed);
        }
    }

    /** Read-only visual query for current visible shedding rate (events/s across the whole owner). */
    double peekVisibleRate(OwnerKey key, boolean petalChannel) {
        OwnerState st = activeOwners.get(key);
        if (st == null || st.totalArea <= 0) return 0.0;
        if (petalChannel) {
            return st.petal != null && st.totalFloweringCols > 0 ? st.petal.visibleRate : 0.0;
        }
        return st.primary.visibleRate;
    }

    double peekCrownWet(OwnerKey key) {
        OwnerState st = activeOwners.get(key);
        return st == null ? 0.0 : st.crownWet;
    }

    int peekOwnerArea(OwnerKey key, boolean petalChannel) {
        OwnerState st = activeOwners.get(key);
        if (st == null) return 0;
        return petalChannel ? st.totalFloweringCols : st.totalArea;
    }

    OwnerState peekState(OwnerKey key) {
        return activeOwners.get(key);
    }

    private void advanceParkedToTick(ParkedCrown pk, long targetTick, boolean worldRaining, double synopticWindSpeed) {
        long elapsed = Math.max(0L, targetTick - pk.lastSimTick);
        if (elapsed <= 0L) return;
        double rd = CrownSheddingModel.readiness(worldSeed, pk.key.stableHash(), targetTick, pk.stage);
        CrownSheddingModel.onSleepSkip(pk.primary, pk.primaryProfile, pk.totalArea, elapsed, rd);
        if (pk.petal != null && pk.petalProfile != null && pk.totalFloweringCols > 0) {
            double prd = CrownSheddingModel.readiness(
                    worldSeed ^ 0x415A414C4541L, pk.key.stableHash(), targetTick, pk.stage);
            CrownSheddingModel.onSleepSkip(pk.petal, pk.petalProfile, pk.totalFloweringCols, elapsed, prd);
        }
        if (!worldRaining) {
            pk.crownWet *= Math.exp(-elapsed / WorldPrecipitationTracker.dryingTau(synopticWindSpeed, 0.0));
            if (pk.crownWet < 1e-4) pk.crownWet = 0.0;
        }
        pk.lastSimTick = targetTick;
    }

    private void advanceDormantToTick(OwnerKey key, DormantRecord dormant, long targetTick,
                                      boolean worldRaining, double synopticWindSpeed) {
        long elapsed = Math.max(0L, targetTick - dormant.lastSimTick);
        if (elapsed <= 0L) return;
        double rd = CrownSheddingModel.readiness(worldSeed, key.stableHash(), targetTick, dormant.stage);
        CrownSheddingModel.onSleepSkip(dormant.primary, dormant.primaryProfile, dormant.savedArea, elapsed, rd);
        if (dormant.petal != null && dormant.petalProfile != null && dormant.savedFloweringCols > 0) {
            double prd = CrownSheddingModel.readiness(
                    worldSeed ^ 0x415A414C4541L, key.stableHash(), targetTick, dormant.stage);
            CrownSheddingModel.onSleepSkip(dormant.petal, dormant.petalProfile, dormant.savedFloweringCols, elapsed, prd);
        }
        if (!worldRaining) {
            dormant.crownWet *= Math.exp(-elapsed / WorldPrecipitationTracker.dryingTau(synopticWindSpeed, 0.0));
            if (dormant.crownWet < 1e-4) dormant.crownWet = 0.0;
        }
        dormant.lastSimTick = targetTick;
    }

    private void restoreOrInitOwner(OwnerState st, long simTicks, double worldWetness,
                                    boolean worldRaining, double synopticWindSpeed) {
        DormantRecord dormant = dormantHistory.get(st.key);
        if (dormant != null && dormant.savedArea > 0) {
            advanceDormantToTick(st.key, dormant, simTicks, worldRaining, synopticWindSpeed);
            int takeArea = Math.min(st.totalArea, dormant.savedArea);
            CrownSheddingModel.split(dormant.primary, dormant.savedArea, takeArea, st.primary);
            dormant.primary.looseUnits = Math.max(0.0, dormant.primary.looseUnits - st.primary.looseUnits);
            dormant.savedArea -= takeArea;
            if (st.totalArea > takeArea && takeArea > 0) {
                st.primary.looseUnits *= (double) st.totalArea / takeArea;
            }

            if (st.petal != null && st.petalProfile != null && st.totalFloweringCols > 0) {
                if (dormant.petal != null && dormant.savedFloweringCols > 0) {
                    int takeFlw = Math.min(st.totalFloweringCols, dormant.savedFloweringCols);
                    CrownSheddingModel.split(dormant.petal, dormant.savedFloweringCols, takeFlw, st.petal);
                    dormant.petal.looseUnits = Math.max(0.0, dormant.petal.looseUnits - st.petal.looseUnits);
                    dormant.savedFloweringCols -= takeFlw;
                    if (st.totalFloweringCols > takeFlw && takeFlw > 0) {
                        st.petal.looseUnits *= (double) st.totalFloweringCols / takeFlw;
                    }
                } else {
                    double prd = CrownSheddingModel.readiness(
                            worldSeed ^ 0x415A414C4541L, st.key.stableHash(), simTicks, st.stage);
                    st.petal.initEquilibrium(st.petalProfile, st.totalFloweringCols, prd);
                }
            }
            st.crownWet = dormant.crownWet;
            st.lastSimTick = simTicks;
            st.stepInitialized = true;
            if (dormant.savedArea <= 0) {
                dormantHistory.remove(st.key);
            }
            return;
        }

        // Brand-new unseen crown: initialize at equilibrium
        initCount++;
        double readiness = CrownSheddingModel.readiness(worldSeed, st.key.stableHash(), simTicks, st.stage);
        st.primary.initEquilibrium(st.primaryProfile, st.totalArea, readiness);
        if (st.petal != null && st.petalProfile != null && st.totalFloweringCols > 0) {
            double petReadiness = CrownSheddingModel.readiness(
                    worldSeed ^ 0x415A414C4541L, st.key.stableHash(), simTicks, st.stage);
            st.petal.initEquilibrium(st.petalProfile, st.totalFloweringCols, petReadiness);
        }
        st.crownWet = Math.clamp(worldWetness * st.skyExposure, 0.0, 1.0);
        st.lastSimTick = simTicks;
        st.stepInitialized = true;
    }

    private void mergeAddedChunkShare(OwnerState st, int oldArea, int oldFlw,
                                      int deltaArea, int deltaFlw, long simTicks,
                                      boolean worldRaining, double synopticWindSpeed) {
        mergeAddedShareIntoChannels(st.key, st.primary, st.petal, st.petalProfile,
                oldArea, oldFlw, deltaArea, deltaFlw, simTicks, worldRaining, synopticWindSpeed);
    }

    private void mergeAddedShareIntoChannels(OwnerKey key, ChannelState primary, ChannelState petal,
                                             SpeciesWearProfile petalProfile,
                                             int oldArea, int oldFlw, int deltaArea, int deltaFlw,
                                             long simTicks, boolean worldRaining, double synopticWindSpeed) {
        DormantRecord dormant = dormantHistory.get(key);
        if (dormant != null && dormant.savedArea > 0) {
            advanceDormantToTick(key, dormant, simTicks, worldRaining, synopticWindSpeed);
            int takeArea = Math.min(deltaArea, dormant.savedArea);
            CrownSheddingModel.split(dormant.primary, dormant.savedArea, takeArea, tmpPrimary);
            dormant.primary.looseUnits = Math.max(0.0, dormant.primary.looseUnits - tmpPrimary.looseUnits);
            dormant.savedArea -= takeArea;
            CrownSheddingModel.merge(primary, oldArea, tmpPrimary, takeArea, mergeScratch);
            primary.copyFrom(mergeScratch);
            int remArea = deltaArea - takeArea;
            if (remArea > 0 && (oldArea + takeArea) > 0) {
                primary.looseUnits *= (double) (oldArea + deltaArea) / (oldArea + takeArea);
            }

            if (petal != null && deltaFlw > 0) {
                if (dormant.petal != null && dormant.savedFloweringCols > 0) {
                    int takeFlw = Math.min(deltaFlw, dormant.savedFloweringCols);
                    CrownSheddingModel.split(dormant.petal, dormant.savedFloweringCols, takeFlw, tmpPetal);
                    dormant.petal.looseUnits = Math.max(0.0, dormant.petal.looseUnits - tmpPetal.looseUnits);
                    dormant.savedFloweringCols -= takeFlw;
                    CrownSheddingModel.merge(petal, oldFlw, tmpPetal, takeFlw, mergeScratch);
                    petal.copyFrom(mergeScratch);
                    int remFlw = deltaFlw - takeFlw;
                    if (remFlw > 0 && (oldFlw + takeFlw) > 0) {
                        petal.looseUnits *= (double) (oldFlw + deltaFlw) / (oldFlw + takeFlw);
                    }
                } else {
                    inheritPetalRatio(key, petal, petalProfile, oldFlw, deltaFlw, simTicks, 15);
                }
            }
            if (dormant.savedArea <= 0) {
                dormantHistory.remove(key);
            }
            return;
        }
        if (oldArea > 0 && deltaArea > 0) {
            primary.looseUnits *= (double) (oldArea + deltaArea) / oldArea;
        }
        if (petal != null && deltaFlw > 0) {
            inheritPetalRatio(key, petal, petalProfile, oldFlw, deltaFlw, simTicks, 15);
        }
    }

    private void inheritExistingRatio(OwnerState st, int oldArea, int oldFlw, int deltaArea, int deltaFlw) {
        if (oldArea > 0 && deltaArea > 0) {
            st.primary.looseUnits *= (double) (oldArea + deltaArea) / oldArea;
        }
        if (st.petal != null && oldFlw > 0 && deltaFlw > 0) {
            st.petal.looseUnits *= (double) (oldFlw + deltaFlw) / oldFlw;
        }
    }

    private void inheritPetalRatio(OwnerKey key, ChannelState petal, SpeciesWearProfile petalProfile,
                                   int oldFlw, int deltaFlw, long simTicks, int stage) {
        if (petal == null || petalProfile == null || deltaFlw <= 0) return;
        if (oldFlw > 0) {
            petal.looseUnits *= (double) (oldFlw + deltaFlw) / oldFlw;
        } else {
            double prd = CrownSheddingModel.readiness(worldSeed ^ 0x415A414C4541L, key.stableHash(), simTicks, stage);
            petal.initEquilibrium(petalProfile, deltaFlw, prd);
        }
    }

    private void scaleDownForDeforestation(OwnerState st, int oldArea, int oldFlw) {
        if (oldArea > 0 && st.totalArea < oldArea) {
            double frac = (double) st.totalArea / oldArea;
            st.primary.looseUnits *= frac;
            st.primary.visibleRate *= frac;
        }
        if (st.petal != null && oldFlw > 0 && st.totalFloweringCols < oldFlw) {
            if (st.totalFloweringCols <= 0) {
                st.petal.looseUnits = 0.0;
                st.petal.visibleRate = 0.0;
            } else {
                double frac = (double) st.totalFloweringCols / oldFlw;
                st.petal.looseUnits *= frac;
                st.petal.visibleRate *= frac;
            }
        }
    }

    private void scaleDownParkedForDeforestation(ParkedCrown pk, int oldArea, int oldFlw) {
        if (oldArea > 0 && pk.totalArea < oldArea) {
            double frac = (double) pk.totalArea / oldArea;
            pk.primary.looseUnits *= frac;
            pk.primary.visibleRate *= frac;
        }
        if (pk.petal != null && oldFlw > 0 && pk.totalFloweringCols < oldFlw) {
            if (pk.totalFloweringCols <= 0) {
                pk.petal.looseUnits = 0.0;
                pk.petal.visibleRate = 0.0;
            } else {
                double frac = (double) pk.totalFloweringCols / oldFlw;
                pk.petal.looseUnits *= frac;
                pk.petal.visibleRate *= frac;
            }
        }
    }

    private void stashDormantShare(OwnerKey key, LeafVisualProfile profile,
                                   SpeciesWearProfile primaryProfile, SpeciesWearProfile petalProfile,
                                   int area, int flw, int stage, double crownWet, long simTick,
                                   ChannelState priPart, ChannelState petPart) {
        DormantRecord existing = dormantHistory.get(key);
        if (existing == null) {
            dormantHistory.put(key, new DormantRecord(profile, primaryProfile, petalProfile,
                    area, flw, stage, crownWet, simTick, priPart, petPart));
            return;
        }
        long syncTick = Math.max(existing.lastSimTick, simTick);
        advanceDormantToTick(key, existing, syncTick, false, 1.5);
        int oldArea = existing.savedArea;
        CrownSheddingModel.merge(existing.primary, oldArea, priPart, area, mergeScratch);
        existing.primary.copyFrom(mergeScratch);
        existing.savedArea = oldArea + area;
        if (petPart != null && existing.petal != null && flw > 0) {
            CrownSheddingModel.merge(existing.petal, existing.savedFloweringCols, petPart, flw, mergeScratch);
            existing.petal.copyFrom(mergeScratch);
            existing.savedFloweringCols += flw;
        }
        existing.stage = Math.max(existing.stage, stage);
        if (oldArea + area > 0) {
            existing.crownWet = (existing.crownWet * oldArea + crownWet * area) / (oldArea + area);
        }
        existing.lastSimTick = syncTick;
    }

    private void evictFarthestUnprotected(int k, int focusX, int focusZ) {
        OwnerState[] victims = selectFarthestUnprotectedK(focusX, focusZ, k);
        for (int i = 0; i < victims.length; i++) {
            parkActiveOwner(victims[i]);
        }
    }

    OwnerState[] selectFarthestUnprotectedK(int focusX, int focusZ, int k) {
        return selectFarthestUnprotectedK(focusX, focusZ, k, Double.NEGATIVE_INFINITY);
    }

    /**
     * Exact top-K farthest unprotected selection using a 4x4-chunk spatial cell max-heap.
     * Visits cells in descending order of exact corner upper-bound distance and stops as soon as
     * no unvisited cell can enter/tie top-K or beat {@code rejectAt}. Preserves exact
     * {@code activeOwners} ({@link HashMap}) iteration tie-break order on every ambiguous case.
     */
    private OwnerState[] selectFarthestUnprotectedK(int focusX, int focusZ, int k, double rejectAt) {
        int count = activeOwners.size();
        if (k <= 0 || count == 0) return new OwnerState[0];
        ensureSpatialIndex();

        int m = spatialCellCount;
        int cap = Math.min(k, count);
        if (selHeapState.length < cap) {
            int next = Math.max(cap, selHeapState.length << 1);
            selHeapState = new OwnerState[next];
            selHeapDist = new long[next];
            selHeapSeq = new int[next];
        }
        OwnerState[] hState = selHeapState;
        long[] hDist = selHeapDist;
        int[] hSeq = selHeapSeq;

        long[] hd = cellHeapD2;
        int[] hc = cellHeapIdx;
        int[] x0a = cellX0, x1a = cellX1, z0a = cellZ0, z1a = cellZ1;
        for (int i = 0; i < m; i++) {
            long dx0 = Math.abs((long) x0a[i] - focusX);
            long dx1 = Math.abs((long) x1a[i] - focusX);
            long dx = dx0 >= dx1 ? dx0 : dx1;
            long dz0 = Math.abs((long) z0a[i] - focusZ);
            long dz1 = Math.abs((long) z1a[i] - focusZ);
            long dz = dz0 >= dz1 ? dz0 : dz1;
            hd[i] = dx * dx + dz * dz;
            hc[i] = i;
        }
        for (int i = (m >>> 1) - 1; i >= 0; i--) {
            siftDownMaxCell(hd, hc, m, i);
        }

        long rejectSafeD2 = -1L;
        if (rejectAt != Double.NEGATIVE_INFINITY && rejectAt > 1.0 && rejectAt < 1e8) {
            long sf = (long) Math.floor(rejectAt) - 1L;
            if (sf > 0L) rejectSafeD2 = sf * sf;
        }

        int fcx = focusX >> 4;
        int fcz = focusZ >> 4;
        int size = 0;
        int seq = 0;
        long maxAllD2 = 0L;
        long cutTieD2 = -1L;
        long maxUnprotD2 = -1L;
        long maxUnprotHypotBits = 0L;
        boolean maxUnprotHypotAmbig = false;
        boolean earlyRejected = false;

        int hRem = m;
        while (hRem > 0) {
            long cellMaxD2 = hd[0];
            if (size == cap && cellMaxD2 < hDist[0]) break;
            if (rejectSafeD2 >= 0L && cellMaxD2 <= rejectSafeD2
                    && maxUnprotD2 >= 0L && cellMaxD2 < maxUnprotD2
                    && (size < cap || hDist[0] <= rejectSafeD2)) {
                earlyRejected = true;
                break;
            }
            int cellIdx = hc[0];
            hRem--;
            if (hRem > 0) {
                hd[0] = hd[hRem];
                hc[0] = hc[hRem];
                siftDownMaxCell(hd, hc, hRem, 0);
            }
            SpatialCell c = spatialCells[cellIdx];
            long[] posArr = c.positions;
            OwnerState[] ownArr = c.owners;
            int cSize = c.size;
            for (int i = 0; i < cSize; i++) {
                seq++;
                long pos = posArr[i];
                long dx = (pos >> 32) - focusX;
                long dz = (long) (int) pos - focusZ;
                long d2 = dx * dx + dz * dz;
                if (d2 > maxAllD2) maxAllD2 = d2;
                if (size == cap && d2 < hDist[0]) continue;
                OwnerState st = ownArr[i];
                if (isOwnerProtectedChunkCoords(st, fcx, fcz)) continue;

                if (d2 > maxUnprotD2) {
                    maxUnprotD2 = d2;
                    maxUnprotHypotAmbig = false;
                    maxUnprotHypotBits = Double.doubleToRawLongBits(Math.hypot((double) dx, (double) dz));
                } else if (d2 == maxUnprotD2 && !maxUnprotHypotAmbig) {
                    long bits = Double.doubleToRawLongBits(Math.hypot((double) dx, (double) dz));
                    if (bits != maxUnprotHypotBits) maxUnprotHypotAmbig = true;
                }

                if (size < cap) {
                    int idx = size++;
                    hState[idx] = st;
                    hDist[idx] = d2;
                    hSeq[idx] = seq;
                    siftUpMin(hState, hDist, hSeq, idx);
                } else if (d2 > hDist[0]) {
                    long oldRoot = hDist[0];
                    hState[0] = st;
                    hDist[0] = d2;
                    hSeq[0] = seq;
                    siftDownMin(hState, hDist, hSeq, size, 0);
                    if (hDist[0] == oldRoot) {
                        cutTieD2 = oldRoot;
                    }
                } else {
                    cutTieD2 = d2;
                }
            }
        }

        if (earlyRejected) {
            java.util.Arrays.fill(hState, 0, size, null);
            if (!maxUnprotHypotAmbig) {
                cachedDistEpoch = activeTopologyEpoch;
                cachedFocusX = focusX;
                cachedFocusZ = focusZ;
                cachedMaxAllDist = Math.sqrt(maxAllD2);
                cachedMaxUnprotectedDist = Double.longBitsToDouble(maxUnprotHypotBits);
                return new OwnerState[0];
            }
            return resolveMaxOnlyFallback(focusX, focusZ, fcx, fcz, maxAllD2, maxUnprotD2);
        }

        OwnerState[] ordered = new OwnerState[size];
        if (ordDistBuf.length < size) {
            ordDistBuf = new long[Math.max(size, ordDistBuf.length << 1)];
        }
        long[] ordDist = ordDistBuf;
        long minCutD2 = size > 0 ? hDist[0] : 0L;
        boolean internalTied = false;
        boolean kthInternalTie = false;
        long prev = -1L;
        int rem = size;
        for (int out = size - 1; out >= 0; out--) {
            long d = hDist[0];
            if (d == prev) {
                internalTied = true;
                if (out == size - 2) kthInternalTie = true;
            }
            prev = d;
            ordered[out] = hState[0];
            ordDist[out] = d;
            rem--;
            if (rem > 0) {
                hState[0] = hState[rem];
                hDist[0] = hDist[rem];
                hSeq[0] = hSeq[rem];
                siftDownMin(hState, hDist, hSeq, rem, 0);
            }
        }
        java.util.Arrays.fill(hState, 0, size, null);

        boolean kthTied = size == k && k > 0 && (cutTieD2 == minCutD2 || kthInternalTie);
        boolean anyTied = internalTied || kthTied;

        boolean rejected = false;
        boolean kthAmbig = false;
        if (rejectAt != Double.NEGATIVE_INFINITY) {
            if (size < k) {
                rejected = true;
            } else if (!kthTied) {
                rejected = rejectAt >= Math.hypot((double) ordered[k - 1].repX - focusX,
                                                  (double) ordered[k - 1].repZ - focusZ);
            } else {
                double sq = Math.sqrt(minCutD2);
                double hi = Math.nextUp(Math.nextUp(sq));
                double lo = Math.nextDown(Math.nextDown(sq));
                if (rejectAt >= hi) {
                    rejected = true;
                } else if (rejectAt < lo) {
                    rejected = false;
                } else {
                    kthAmbig = true;
                }
            }
        }

        if (kthAmbig || (!rejected && anyTied)) {
            return resolveOrderFallback(ordered, ordDist, focusX, focusZ, fcx, fcz, k, rejectAt,
                    maxAllD2, kthTied);
        }
        if (rejected) {
            if (maxUnprotHypotAmbig) {
                return resolveMaxOnlyFallback(focusX, focusZ, fcx, fcz, maxAllD2, maxUnprotD2);
            }
            cachedDistEpoch = activeTopologyEpoch;
            cachedFocusX = focusX;
            cachedFocusZ = focusZ;
            cachedMaxAllDist = Math.sqrt(maxAllD2);
            cachedMaxUnprotectedDist = size > 0 ? Double.longBitsToDouble(maxUnprotHypotBits) : 0.0;
            return new OwnerState[0];
        }

        cachedDistEpoch = activeTopologyEpoch;
        cachedFocusX = focusX;
        cachedFocusZ = focusZ;
        cachedMaxAllDist = Math.sqrt(maxAllD2);
        cachedMaxUnprotectedDist = size > 0
                ? Math.hypot((double) ordered[0].repX - focusX, (double) ordered[0].repZ - focusZ)
                : 0.0;
        return ordered;
    }

    private OwnerState[] resolveMaxOnlyFallback(int focusX, int focusZ, int fcx, int fcz,
                                                long knownMaxAllD2, long knownMaxUnprotD2) {
        double maxUnp = 0.0;
        for (OwnerState st : activeOwners.values()) {
            long dx = (long) st.repX - focusX;
            long dz = (long) st.repZ - focusZ;
            if (dx * dx + dz * dz != knownMaxUnprotD2) continue;
            if (isOwnerProtectedChunkCoords(st, fcx, fcz)) continue;
            maxUnp = Math.hypot((double) dx, (double) dz);
            break;
        }
        cachedDistEpoch = activeTopologyEpoch;
        cachedFocusX = focusX;
        cachedFocusZ = focusZ;
        cachedMaxAllDist = Math.sqrt(knownMaxAllD2);
        cachedMaxUnprotectedDist = maxUnp;
        return new OwnerState[0];
    }

    private OwnerState[] resolveOrderFallback(OwnerState[] ordered, long[] ordDist,
                                              int focusX, int focusZ, int fcx, int fcz,
                                              int k, double rejectAt, long knownMaxAllD2,
                                              boolean kthTied) {
        int targetLen = ordered.length;
        int numRuns = 0;
        int remaining = 0;
        int i = 0;
        while (i < targetLen) {
            long d = ordDist[i];
            int j = i + 1;
            while (j < targetLen && ordDist[j] == d) j++;
            boolean isCutTail = kthTied && j == targetLen;
            if (j - i >= 2 || isCutTail) {
                if (numRuns == tieRunStart.length) {
                    int next = numRuns << 1;
                    tieRunStart = java.util.Arrays.copyOf(tieRunStart, next);
                    tieRunEnd = java.util.Arrays.copyOf(tieRunEnd, next);
                    tieRunD2 = java.util.Arrays.copyOf(tieRunD2, next);
                }
                tieRunStart[numRuns] = i;
                tieRunEnd[numRuns] = j;
                tieRunD2[numRuns] = d;
                numRuns++;
                remaining += (j - i);
            }
            i = j;
        }

        // Zero-dereference pointer fast paths when all tied owners are already inside ordered[] (!kthTied):
        // compares only HashMap$Node.value references without touching OwnerState fields or protection checks.
        if (!kthTied && numRuns == 1 && tieRunEnd[0] - tieRunStart[0] == 2) {
            int s = tieRunStart[0];
            OwnerState a = ordered[s], b = ordered[s + 1];
            for (OwnerState st : activeOwners.values()) {
                if (st == a) break;
                if (st == b) {
                    ordered[s] = b;
                    ordered[s + 1] = a;
                    break;
                }
            }
        } else if (!kthTied && numRuns == 2
                && tieRunEnd[0] - tieRunStart[0] == 2
                && tieRunEnd[1] - tieRunStart[1] == 2) {
            int s0 = tieRunStart[0], s1 = tieRunStart[1];
            OwnerState a0 = ordered[s0], b0 = ordered[s0 + 1];
            OwnerState a1 = ordered[s1], b1 = ordered[s1 + 1];
            boolean done0 = false, done1 = false;
            for (OwnerState st : activeOwners.values()) {
                if (!done0) {
                    if (st == a0) {
                        done0 = true;
                        if (done1) break;
                        continue;
                    }
                    if (st == b0) {
                        ordered[s0] = b0;
                        ordered[s0 + 1] = a0;
                        done0 = true;
                        if (done1) break;
                        continue;
                    }
                }
                if (!done1) {
                    if (st == a1) {
                        done1 = true;
                        if (done0) break;
                    } else if (st == b1) {
                        ordered[s1] = b1;
                        ordered[s1 + 1] = a1;
                        done1 = true;
                        if (done0) break;
                    }
                }
            }
        } else if (!kthTied && numRuns == 1 && tieRunEnd[0] - tieRunStart[0] == 3) {
            int s = tieRunStart[0];
            OwnerState a = ordered[s], b = ordered[s + 1], c = ordered[s + 2];
            OwnerState f0 = null, f1 = null;
            for (OwnerState st : activeOwners.values()) {
                if (st == a || st == b || st == c) {
                    if (f0 == null) {
                        f0 = st;
                    } else {
                        f1 = st;
                        break;
                    }
                }
            }
            ordered[s] = f0;
            ordered[s + 1] = f1;
            ordered[s + 2] = (a != f0 && a != f1) ? a : ((b != f0 && b != f1) ? b : c);
        } else if (numRuns == 1) {
            int cur = tieRunStart[0];
            int end = tieRunEnd[0];
            long targetD2 = tieRunD2[0];
            for (OwnerState st : activeOwners.values()) {
                long dx = (long) st.repX - focusX;
                long dz = (long) st.repZ - focusZ;
                if (dx * dx + dz * dz != targetD2) continue;
                if (isOwnerProtectedChunkCoords(st, fcx, fcz)) continue;
                ordered[cur++] = st;
                if (cur == end) break;
            }
        } else if (numRuns > 1) {
            long maxTieD2 = tieRunD2[0];
            long minTieD2 = tieRunD2[numRuns - 1];
            int[] rStart = tieRunStart;
            int[] rEnd = tieRunEnd;
            long[] rD2 = tieRunD2;
            for (OwnerState st : activeOwners.values()) {
                long dx = (long) st.repX - focusX;
                long dz = (long) st.repZ - focusZ;
                long d2 = dx * dx + dz * dz;
                if (d2 < minTieD2 || d2 > maxTieD2) continue;
                int g = -1;
                for (int r = 0; r < numRuns; r++) {
                    if (rD2[r] == d2) {
                        g = r;
                        break;
                    }
                }
                if (g < 0 || rStart[g] >= rEnd[g]) continue;
                if (isOwnerProtectedChunkCoords(st, fcx, fcz)) continue;
                ordered[rStart[g]++] = st;
                if (--remaining == 0) break;
            }
        }

        boolean rejected = rejectAt != Double.NEGATIVE_INFINITY && targetLen == k
                && rejectAt >= Math.hypot((double) ordered[k - 1].repX - focusX,
                                          (double) ordered[k - 1].repZ - focusZ);
        cachedDistEpoch = activeTopologyEpoch;
        cachedFocusX = focusX;
        cachedFocusZ = focusZ;
        cachedMaxAllDist = Math.sqrt(knownMaxAllD2);
        cachedMaxUnprotectedDist = targetLen > 0
                ? Math.hypot((double) ordered[0].repX - focusX, (double) ordered[0].repZ - focusZ)
                : 0.0;
        return rejected ? new OwnerState[0] : ordered;
    }

    private static void siftDownMaxCell(long[] d, int[] c, int n, int i) {
        long mvD = d[i];
        int mvC = c[i];
        int half = n >>> 1;
        while (i < half) {
            int ch = (i << 1) + 1;
            int r = ch + 1;
            if (r < n && d[r] > d[ch]) ch = r;
            if (d[ch] <= mvD) break;
            d[i] = d[ch];
            c[i] = c[ch];
            i = ch;
        }
        d[i] = mvD;
        c[i] = mvC;
    }

    /**
     * Exact order-preserving top-K farthest selection: returns the exact same {@code k} owners in the
     * exact same tie-break order (distance descending, then iteration order ascending) as stably sorting
     * all active owners, using an O(N + K log K) primitive min-heap without allocating a full sorted copy.
     */
    static OwnerState[] selectFarthestK(Iterable<OwnerState> owners, int totalSize, int focusX, int focusZ, int k) {
        int cap = Math.min(totalSize, k);
        if (cap <= 0) return new OwnerState[0];
        OwnerState[] hState = new OwnerState[cap];
        long[] hDist = new long[cap];
        int[] hSeq = new int[cap];
        int size = 0;
        int seq = 0;

        for (OwnerState st : owners) {
            long dx = (long) st.repX - focusX;
            long dz = (long) st.repZ - focusZ;
            long d2 = dx * dx + dz * dz;
            if (size < cap) {
                int idx = size++;
                hState[idx] = st;
                hDist[idx] = d2;
                hSeq[idx] = seq;
                siftUpMin(hState, hDist, hSeq, idx);
            } else if (d2 > hDist[0] || (d2 == hDist[0] && seq < hSeq[0])) {
                hState[0] = st;
                hDist[0] = d2;
                hSeq[0] = seq;
                siftDownMin(hState, hDist, hSeq, size, 0);
            }
            seq++;
        }

        OwnerState[] ordered = new OwnerState[size];
        int rem = size;
        for (int out = size - 1; out >= 0; out--) {
            ordered[out] = hState[0];
            rem--;
            if (rem > 0) {
                hState[0] = hState[rem];
                hDist[0] = hDist[rem];
                hSeq[0] = hSeq[rem];
                siftDownMin(hState, hDist, hSeq, rem, 0);
            }
        }
        return ordered;
    }

    private static boolean lowerPriority(long dA, int seqA, long dB, int seqB) {
        return dA < dB || (dA == dB && seqA > seqB);
    }

    private static void siftUpMin(OwnerState[] st, long[] d, int[] seq, int i) {
        OwnerState mvSt = st[i];
        long mvD = d[i];
        int mvSeq = seq[i];
        while (i > 0) {
            int p = (i - 1) >>> 1;
            if (!lowerPriority(mvD, mvSeq, d[p], seq[p])) break;
            st[i] = st[p];
            d[i] = d[p];
            seq[i] = seq[p];
            i = p;
        }
        st[i] = mvSt;
        d[i] = mvD;
        seq[i] = mvSeq;
    }

    private static void siftDownMin(OwnerState[] st, long[] d, int[] seq, int n, int i) {
        OwnerState mvSt = st[i];
        long mvD = d[i];
        int mvSeq = seq[i];
        int half = n >>> 1;
        while (i < half) {
            int c = (i << 1) + 1;
            int r = c + 1;
            if (r < n && lowerPriority(d[r], seq[r], d[c], seq[c])) {
                c = r;
            }
            if (!lowerPriority(d[c], seq[c], mvD, mvSeq)) break;
            st[i] = st[c];
            d[i] = d[c];
            seq[i] = seq[c];
            i = c;
        }
        st[i] = mvSt;
        d[i] = mvD;
        seq[i] = mvSeq;
    }
}
