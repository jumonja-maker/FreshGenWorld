package dev.freshgenerator.client;

import dev.freshgenerator.client.CrownWearTracker.OwnerState;
import dev.freshgenerator.client.CrownWearTracker.OwnerTerrainCache;
import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.climate.ObstacleDeflection;
import dev.freshgenerator.core.climate.RainSpectrum;
import dev.freshgenerator.core.climate.RainSpectrum.Regime;
import dev.freshgenerator.core.climate.WindField;
import dev.freshgenerator.core.climate.WindField.Phase;
import dev.freshgenerator.core.climate.WindField.Wind;
import dev.freshgenerator.core.climate.WorldPrecipitationTracker;
import dev.freshgenerator.tree.DynamicBranchBlock;
import dev.freshgenerator.tree.DynamicRootySoilBlock;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.SplittableRandom;

/**
 * Client-side world-coupled 3D wind driver and synchronized rain-regime controller.
 *
 * <p>Seeded deterministically from the world seed. Maintains collision-free per-chunk {@code 2x2}
 * terrain/canopy/water/climate storage with consumer-split lazy reads, bit-exact separated 8x8 raw-node
 * caches (bilinear nodes keyed by {@code (gx0, gz0)}, 8-element {@code MEAN_RING} keyed by
 * {@code (bx >> 3, bz >> 3)} preserving exact IEEE-754 summation order), per-tick clock/weather snapshots
 * synced at {@code END_LEVEL_TICK} (before particles) and {@code END_CLIENT_TICK} (before crowns), and
 * per-chunk versioned 3D {@code LocalObstacleFlow} caching.
 */
public final class ClientWindState {
    static final int GRID_TTL = 80;
    private static final Logger LOG = LoggerFactory.getLogger("FreshGenerator");
    private static final boolean PERF_COUNTERS_LOG = Boolean.getBoolean("freshgenerator.perfCounters");
    private static final int FLOW_SIZE = 32768; // flat 1-block 3D obstacle/shelter cache
    private static final int FLOW_MASK = FLOW_SIZE - 1;
    private static final int FLOW_TTL = 6; // short TTL so fast sharp gust packets never smear
    private static final int SHELTER_SIZE = 16384; // direct-mapped exact double shelter cache (checked only on flow misses)
    private static final int SHELTER_MASK = SHELTER_SIZE - 1;
    private static final int AMB_SIZE = 8192; // flat 2D half-integer (bx, bz) ambient terrain cache
    private static final int AMB_MASK = AMB_SIZE - 1;
    private static final int NODE_CACHE_SIZE = 4096; // 8x8 raw node caches (64x denser spatial coverage than 1x1)
    private static final int NODE_CACHE_MASK = NODE_CACHE_SIZE - 1;
    private static final int VERSION_MAP_CAP = 65_536;
    private static final int ENV_RADIUS_CHUNKS = 3; // exact +-48 block reach of evaluateAmbient (MEAN_RING & +-32 water)
    private static final int SHELTER_RAY_REACH = 9; // exact 9-block upwind shelter ray reach

    private static final int[][] MEAN_RING = {
            {32, 0}, {-32, 0}, {0, 32}, {0, -32},
            {48, 48}, {-48, 48}, {48, -48}, {-48, -48}
    };

    /** 5x5 near chunk offsets ordered closest-first: ring 0 (1), ring 1 (8, full 33x33 local window), ring 2 (16). */
    private static final int[] NEAR_5X5_DX = {
            0,
            -1, 0, 1, -1, 1, -1, 0, 1,
            -2, -1, 0, 1, 2, -2, 2, -2, 2, -2, 2, -2, -1, 0, 1, 2
    };
    private static final int[] NEAR_5X5_DZ = {
            0,
            -1, -1, -1, 0, 0, 1, 1, 1,
            -2, -2, -2, -2, -2, -1, -1, 0, 0, 1, 1, 2, 2, 2, 2, 2
    };

    private static ClientWindState current;

    // Lightweight lifecycle diagnostic counters (zero allocation; enables deterministic off-mode verification)
    static long diagClientWindConstructions;
    static long diagWindTicks;
    static long diagLeafSyncTicks;
    static long diagCrownWearTicks;
    static long diagCanopyBuilds;
    static long diagCanopyReactivations;
    static long diagLongRangePrunes;
    static long diagDirtyCanopyAdds;
    static long diagRainRegimeEvals;

    static void resetDiagCounters() {
        diagClientWindConstructions = 0;
        diagWindTicks = 0;
        diagLeafSyncTicks = 0;
        diagCrownWearTicks = 0;
        diagCanopyBuilds = 0;
        diagCanopyReactivations = 0;
        diagLongRangePrunes = 0;
        diagDirtyCanopyAdds = 0;
        diagRainRegimeEvals = 0;
    }

    static boolean leavesSimulationAllowed(FreshParticleSettings cfg, ParticleStatus status) {
        return cfg.leavesEnabled() && cfg.leafAmountPercent() > 0 && status != ParticleStatus.MINIMAL;
    }

    static boolean rainSimulationAllowed(FreshParticleSettings cfg, ParticleStatus status) {
        return cfg.physicalRainEnabled() && cfg.rainDensityPercent() > 0 && status != ParticleStatus.MINIMAL;
    }

    static boolean firefliesSimulationAllowed(FreshParticleSettings cfg, ParticleStatus status) {
        return cfg.firefliesEnabled() && cfg.fireflyAmountPercent() > 0 && status != ParticleStatus.MINIMAL;
    }

    static boolean anyAtmosphereSimulationAllowed(FreshParticleSettings cfg, ParticleStatus status) {
        return leavesSimulationAllowed(cfg, status)
                || rainSimulationAllowed(cfg, status)
                || firefliesSimulationAllowed(cfg, status);
    }

    /**
     * Lazily-allocated bundle holding ALL leaf-canopy structures (index, crown wear, long-range memory,
     * queues, dirty canopy set, sweep cursors, RNG). Allocated only while leaf simulation is enabled and
     * nulled on shutdown so backing arrays are reclaimed by GC instead of retaining dead capacity.
     */
    static final class LeafCanopySubsystem {
        final ChunkCanopyIndex canopyIndex = new ChunkCanopyIndex();
        final CrownWearTracker crownWear;
        final LongRangeCanopyMemory longRangeMemory = new LongRangeCanopyMemory();
        final ArrayDeque<Long> pendingIndexQueue = new ArrayDeque<>(256);
        final LongOpenHashSet pendingIndexSet = new LongOpenHashSet(256);
        final LongOpenHashSet dirtyChunks = new LongOpenHashSet(32);
        final CrownSweepController sweepCursors = new CrownSweepController();
        final int[] sweepOffsetBuf = new int[2];
        final SplittableRandom bgRng = new SplittableRandom(0x465245534843524FL);
        boolean coldStart = true;

        LeafCanopySubsystem(long worldSeed) {
            this.crownWear = new CrownWearTracker(worldSeed);
        }

        void enqueueChunkIndex(long chunkKey) {
            if (pendingIndexSet.add(chunkKey)) {
                pendingIndexQueue.addLast(chunkKey);
            }
        }

        void clear() {
            canopyIndex.clear();
            crownWear.clear();
            longRangeMemory.clear();
            pendingIndexQueue.clear();
            pendingIndexSet.clear();
            dirtyChunks.clear();
            sweepCursors.reset();
        }
    }

    /** Per-loaded-chunk 2x2 grid (8-block cells) eliminating direct-mapped hash collisions at 35..67 chunks. */
    private static final class ChunkTerrain {
        final float[] ground = new float[4];
        final float[] canopy = new float[4];
        final float[] water = new float[4];
        final float[] temp = new float[4];
        final float[] humidity = new float[4];
        final short[] ws = new short[4];
        final short[] of = new short[4];
        final boolean[] heightValid = new boolean[4];
        final boolean[] waterValid = new boolean[4];
        final int[] tempStamp = {-1000, -1000, -1000, -1000};
        final int[] humidStamp = {-1000, -1000, -1000, -1000};
        int minY, maxY;

        void invalidateCell(int idx) {
            heightValid[idx] = false;
            waterValid[idx] = false;
            tempStamp[idx] = -1000;
            humidStamp[idx] = -1000;
        }

        void invalidateTempAll() {
            for (int i = 0; i < 4; i++) tempStamp[i] = -1000;
        }

        void invalidateAll() {
            for (int i = 0; i < 4; i++) invalidateCell(i);
        }
    }

    /**
     * Raw 8x8 bilinear corner cache keyed by {@code (gx0, gz0) = (floor((px-4)/8), floor((pz-4)/8))}.
     * Separates event-driven geometry (heights/water, invalidated strictly by {@code envVer}/{@code clearGen})
     * from TTL-tracked climate ({@code temp}/{@code humidity}, refreshed on {@code GRID_TTL}).
     */
    private static final class GridNodeCell {
        long key = Long.MIN_VALUE;
        int envVer;
        int climateMinStamp = -1000;
        int clearGen;
        boolean hasHum;
        int centerMask; // bits 0..3: (0,0), (1,0), (0,1), (1,1)
        final float[] cGround = new float[4];
        final float[] cCanopy = new float[4];
        final float[] cWater = new float[4];
        final float[] cTemp = new float[4];
        final float[] cHumid = new float[4];
        int slopeMask; // bits 0..3=(+2,0), 4..7=(-2,0), 8..11=(0,+2), 12..15=(0,-2)
        final float[] sGround = new float[16];
        int waterMask; // bits 0..3=(+4,0), 4..7=(-4,0), 8..11=(0,+4), 12..15=(0,-4)
        final float[] wWater = new float[16];
    }

    /**
     * Raw 8-element {@code MEAN_RING} cache keyed strictly by {@code (bx >> 3, bz >> 3)} (independent of
     * the 4-block shifted bilinear grid). Purely geometric (heights only, invalidated strictly by
     * {@code envVer}/{@code clearGen}); stores 8 separate raw heights preserving exact IEEE-754 summation order.
     */
    private static final class RingNodeCell {
        long key = Long.MIN_VALUE;
        int envVer;
        int clearGen;
        int mask; // bits 0..7 matching MEAN_RING[0..7]
        final float[] h = new float[8];
    }

    /**
     * Pure per-chunk version tracker for terrain footprint (+-3 chunks) and local obstacle shelter (+-9 blocks).
     * Package-private so JUnit tests verify distant chunk updates never invalidate near-player caches.
     */
    static final class ChunkVersionMap {
        final Long2IntOpenHashMap envVersion = new Long2IntOpenHashMap(512);
        final Long2IntOpenHashMap flowVersion = new Long2IntOpenHashMap(512);

        ChunkVersionMap() {
            envVersion.defaultReturnValue(1);
            flowVersion.defaultReturnValue(1);
        }

        int getEnv(int cx, int cz) {
            return envVersion.isEmpty() ? 1 : envVersion.get(ChunkPos.pack(cx, cz));
        }

        int getFlow(int cx, int cz) {
            return flowVersion.isEmpty() ? 1 : flowVersion.get(ChunkPos.pack(cx, cz));
        }

        void bumpEnvRadius(int ucx, int ucz) {
            for (int dz = -ENV_RADIUS_CHUNKS; dz <= ENV_RADIUS_CHUNKS; dz++) {
                for (int dx = -ENV_RADIUS_CHUNKS; dx <= ENV_RADIUS_CHUNKS; dx++) {
                    long nk = ChunkPos.pack(ucx + dx, ucz + dz);
                    int next = envVersion.get(nk) + 1;
                    if (next <= 0) next = 1;
                    envVersion.put(nk, next);
                }
            }
        }

        void bumpFlowChunk(long ck) {
            int next = flowVersion.get(ck) + 1;
            if (next <= 0) next = 1;
            flowVersion.put(ck, next);
        }

        void markBlockFlowDirty(int bx, int bz, LongOpenHashSet outFlowChunks) {
            int minCx = (bx - SHELTER_RAY_REACH) >> 4;
            int maxCx = (bx + SHELTER_RAY_REACH) >> 4;
            int minCz = (bz - SHELTER_RAY_REACH) >> 4;
            int maxCz = (bz + SHELTER_RAY_REACH) >> 4;
            for (int cz = minCz; cz <= maxCz; cz++) {
                for (int cx = minCx; cx <= maxCx; cx++) {
                    outFlowChunks.add(ChunkPos.pack(cx, cz));
                }
            }
        }

        void markChunkFlowDirty(int cx, int cz, LongOpenHashSet outFlowChunks) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    outFlowChunks.add(ChunkPos.pack(cx + dx, cz + dz));
                }
            }
        }

        boolean needsCompaction() {
            return envVersion.size() > VERSION_MAP_CAP || flowVersion.size() > VERSION_MAP_CAP;
        }

        void clear() {
            envVersion.clear();
            flowVersion.clear();
        }
    }

    /** Pure scalar lookup for JUnit verification of chunk-edge bilinear interpolation and ring order. */
    @FunctionalInterface
    interface ScalarCellLookup {
        /** Returns cell value or {@code Double.NaN} if the cell's chunk is unloaded. */
        double get(int gx, int gz);
    }

    private final ClientLevel level;
    private final long worldSeed;
    private final WindField wind;
    private final RainSpectrum rainSpectrum;
    private final WorldPrecipitationTracker precipitation = new WorldPrecipitationTracker();
    private LeafCanopySubsystem leafSub;
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos crownCursor = new BlockPos.MutableBlockPos();
    private final double[] deflectScratch = new double[3];
    private final double[] ambientOutScratch = new double[5];
    private final double[] summaryScratch = new double[10];

    // Per-chunk 2x2 terrain storage + localized dirty sets + raw 8x8 node caches
    private final Long2ObjectOpenHashMap<ChunkTerrain> chunkTerrain = new Long2ObjectOpenHashMap<>(512);
    private final GridNodeCell[] gridNodes = new GridNodeCell[NODE_CACHE_SIZE];
    private final RingNodeCell[] ringNodes = new RingNodeCell[NODE_CACHE_SIZE];
    private final ChunkVersionMap versions = new ChunkVersionMap();
    private final LongOpenHashSet dirtyGridCells = new LongOpenHashSet(64);
    private final LongOpenHashSet dirtySnowChunks = new LongOpenHashSet(32);
    private final LongOpenHashSet dirtyEnvChunks = new LongOpenHashSet(32);
    private final LongOpenHashSet dirtyFlowChunks = new LongOpenHashSet(32);

    // Transient 1-entry chunk memo scoped strictly within a single computeTerrainSummary call (never retained!)
    private long transientCtKey = Long.MIN_VALUE;
    private ChunkTerrain transientCt;
    private long transientChKey = Long.MIN_VALUE;
    private LevelChunk transientCh;

    // Flat 2D (bx, bz) ambient terrain cache for particle/rain queries at half-integer coordinates
    private final long[] ambKeys = new long[AMB_SIZE];
    private final int[] ambEnvVer = new int[AMB_SIZE];
    private final int[] ambMinStamp = new int[AMB_SIZE];
    private final boolean[] ambHasHum = new boolean[AMB_SIZE];
    private final double[] ambGround = new double[AMB_SIZE];
    private final double[] ambCanopy = new double[AMB_SIZE];
    private final double[] ambMeanGround = new double[AMB_SIZE];
    private final double[] ambGradX = new double[AMB_SIZE];
    private final double[] ambGradZ = new double[AMB_SIZE];
    private final double[] ambWaterGradX = new double[AMB_SIZE];
    private final double[] ambWaterGradZ = new double[AMB_SIZE];
    private final double[] ambOpenWater = new double[AMB_SIZE];
    private final double[] ambTemp = new double[AMB_SIZE];
    private final double[] ambHumidity = new double[AMB_SIZE];

    // Zero-alloc LocalObstacleFlow (1-block 3D cells) with per-chunk version validation
    private final long[] flowKeys = new long[FLOW_SIZE];
    private final float[] flowUx = new float[FLOW_SIZE];
    private final float[] flowUy = new float[FLOW_SIZE];
    private final float[] flowUz = new float[FLOW_SIZE];
    private final float[] flowGust = new float[FLOW_SIZE];
    private final float[] flowShelter = new float[FLOW_SIZE];
    private final int[] flowStamp = new int[FLOW_SIZE];
    private final int[] flowLocalGen = new int[FLOW_SIZE];
    private final int[] flowEnvGen = new int[FLOW_SIZE];

    // Contiguous 3-long (24-byte, single-cache-line) exact-double upwind-shelter cache for flow misses:
    // [base] = packed BlockPos key, [base+1] = (shelterEpoch << 32) | (flowVer & 0xFFFFFFFFL), [base+2] = raw double bits
    private final long[] shTable = new long[SHELTER_SIZE * 3];
    private int shelterEpoch = 1;

    // Precomputed per-tick integer offsets for upwind shelter rays (bit-exact with Math.round(i * -cos/sin))
    private final int[] shelterRayDx = new int[SHELTER_RAY_REACH + 1];
    private final int[] shelterRayDz = new int[SHELTER_RAY_REACH + 1];
    private int shelterBackDx, shelterBackDz;
    private int shelterRayGen = 1;

    /**
     * Three-contour loaded-chunk sweep cursors (Plan 3.0 § A1):
     * <ul>
     *   <li>Contour 1: synchronous 5x5 neighborhood (rings 0..2).</li>
     *   <li>Contour 2: dedicated rotating near-ring cursor (rings 3..4, 56 chunks), strictly independent
     *       of the 512 build-queue cap so approaching parked forests reactivate within <= 7 ticks.</li>
     *   <li>Contour 3: continuous outer-ring cursor (rings 5..maxR) that evaluates around the live focus
     *       WITHOUT resetting {@code outerRadius} on focus movement (reaches ring 30+ even at 22–80 b/s flight).</li>
     * </ul>
     */
    static final class CrownSweepController {
        static final int NEAR_RING_COUNT = 56; // ring 3 (24) + ring 4 (32)
        static final int[] NEAR_DX = new int[NEAR_RING_COUNT];
        static final int[] NEAR_DZ = new int[NEAR_RING_COUNT];

        static {
            int idx = 0;
            for (int r = 3; r <= 4; r++) {
                int sideLen = 2 * r;
                for (int side = 0; side < 4; side++) {
                    for (int off = 0; off < sideLen; off++) {
                        int dx, dz;
                        switch (side) {
                            case 0 -> { dx = -r + off; dz = -r; }
                            case 1 -> { dx = r; dz = -r + off; }
                            case 2 -> { dx = r - off; dz = r; }
                            default -> { dx = -r; dz = r - off; }
                        }
                        NEAR_DX[idx] = dx;
                        NEAR_DZ[idx] = dz;
                        idx++;
                    }
                }
            }
        }

        int nearIndex;
        int outerRadius = 5;
        int outerSide;
        int outerOffset;

        void reset() {
            nearIndex = 0;
            outerRadius = 5;
            outerSide = 0;
            outerOffset = 0;
        }

        void nextNearOffset(int[] outDxDz) {
            outDxDz[0] = NEAR_DX[nearIndex];
            outDxDz[1] = NEAR_DZ[nearIndex];
            if (++nearIndex >= NEAR_RING_COUNT) nearIndex = 0;
        }

        int nextOuterOffset(int maxR, int[] outDxDz) {
            int clampedMax = Math.max(5, maxR);
            if (outerRadius < 5 || outerRadius > clampedMax) {
                outerRadius = 5;
                outerSide = 0;
                outerOffset = 0;
            }
            int r = outerRadius;
            int sideLen = 2 * r;
            int dx, dz;
            switch (outerSide) {
                case 0 -> { dx = -r + outerOffset; dz = -r; }
                case 1 -> { dx = r; dz = -r + outerOffset; }
                case 2 -> { dx = r - outerOffset; dz = r; }
                default -> { dx = -r; dz = r - outerOffset; }
            }
            outDxDz[0] = dx;
            outDxDz[1] = dz;
            if (++outerOffset >= sideLen) {
                outerOffset = 0;
                if (++outerSide >= 4) {
                    outerSide = 0;
                    if (++outerRadius > clampedMax) {
                        outerRadius = 5;
                    }
                }
            }
            return r;
        }
    }

    // Per-tick level clock/weather/camera snapshot (refreshed at END_LEVEL_TICK before particles and END_CLIENT_TICK before crowns)
    private boolean snapValid;
    private long snapRawClock;
    private double snapRain;
    private double snapThunder;
    private double snapDaySine;
    private double snapDiurnal;
    private boolean snapCamValid;
    private double snapCamX, snapCamY, snapCamZ;

    private Phase phase = Phase.ZERO;
    private Regime cameraRegime = Regime.DRY;
    private double synopticAngle;
    private double synopticSpeed;
    private long simTicks;
    private long lastClockTime;
    private int frames;
    private int cacheClearGen = 1;
    private int summaryMinStamp;

    // Granular diagnostic counters (zero allocation)
    private long terrainHits, terrainMisses, terrainUnloadedLookups;
    private long gridNodeHits, gridNodeMisses, gridNodeClimateRefreshes, ringNodeHits, ringNodeMisses;
    private long ambient2DHits, ambient2DMisses;
    private long crownTerrainHits, crownTerrainMisses;
    private long crownMissNewOwner, crownMissPosChanged, crownMissExpired, crownMissEnvChanged, crownMissFirstHum;
    private long crownShelterHits, crownShelterMisses;
    private long flowHits, flowMisses, flowShelterHits, flowShelterMisses;
    private long flowMissEmpty, flowMissCollision, flowMissVersion, flowMissTtl;
    private long prevFlowH, prevFlowM, prevFlowMEmpty, prevFlowMColl, prevFlowMVer, prevFlowMTtl;
    private long prevShH, prevShM, prevAmbH, prevAmbM, prevGridH, prevGridM, prevGridClim, prevRingH, prevRingM, prevTerrH, prevTerrM;

    private ClientWindState(ClientLevel level, boolean initLeafSubsystem) {
        this.level = level;
        this.worldSeed = resolveWorldSeed(level);
        this.wind = WindField.fromWorldSeed(this.worldSeed);
        this.rainSpectrum = new RainSpectrum(this.wind.seed());
        this.leafSub = initLeafSubsystem ? new LeafCanopySubsystem(this.worldSeed) : null;
        long startClock = Math.max(0L, level.getOverworldClockTime());
        this.simTicks = startClock;
        this.lastClockTime = startClock;
        this.phase = wind.phaseAt(this.simTicks);
        this.synopticAngle = wind.angle(phase.tick());
        this.synopticSpeed = wind.speed(phase.tick());
        updateShelterRayOffsets();
        refreshLevelSnapshot();
        Arrays.fill(ambMinStamp, -1000);
        Arrays.fill(flowStamp, -1000);
        for (int i = 0; i < NODE_CACHE_SIZE; i++) {
            gridNodes[i] = new GridNodeCell();
            ringNodes[i] = new RingNodeCell();
        }
    }

    private void ensureLeafSubsystem() {
        if (this.leafSub == null) {
            this.leafSub = new LeafCanopySubsystem(this.worldSeed);
        }
    }

    private void shutdownLeafSubsystem() {
        LeafFallEngine.clear();
        if (this.leafSub != null) {
            this.leafSub.clear();
            this.leafSub = null;
        }
    }

    private void updateShelterRayOffsets() {
        double dx = -Math.cos(synopticAngle), dz = -Math.sin(synopticAngle);
        boolean changed = false;
        for (int i = 1; i <= SHELTER_RAY_REACH; i++) {
            int rdx = (int) Math.round(i * dx);
            int rdz = (int) Math.round(i * dz);
            if (shelterRayDx[i] != rdx || shelterRayDz[i] != rdz) {
                shelterRayDx[i] = rdx;
                shelterRayDz[i] = rdz;
                changed = true;
            }
        }
        int bdx = -(int) Math.round(2.0 * dx);
        int bdz = -(int) Math.round(2.0 * dz);
        if (shelterBackDx != bdx || shelterBackDz != bdz) {
            shelterBackDx = bdx;
            shelterBackDz = bdz;
            changed = true;
        }
        if (changed) {
            if (++shelterRayGen == 0) shelterRayGen = 1;
            if (++shelterEpoch == 0) shelterEpoch = 1;
        }
    }

    private void refreshLevelSnapshot() {
        long rawClock = level.getOverworldClockTime();
        this.snapRawClock = rawClock;
        this.snapRain = level.getRainLevel(1f);
        this.snapThunder = level.getThunderLevel(1f);
        this.snapDaySine = Math.sin(Math.TAU * Math.floorMod(rawClock, 24_000L) / 24_000.0);
        this.snapDiurnal = 0.88 + 0.22 * WindField.smooth(-0.45, 0.60, this.snapDaySine);
        this.snapValid = true;
        var mc = Minecraft.getInstance();
        if (mc != null && mc.gameRenderer != null) {
            var pos = mc.gameRenderer.mainCamera().position();
            this.snapCamX = pos.x;
            this.snapCamY = pos.y;
            this.snapCamZ = pos.z;
            this.snapCamValid = true;
        }
    }

    private static long resolveWorldSeed(ClientLevel level) {
        var server = Minecraft.getInstance().getSingleplayerServer();
        if (server != null) {
            return server.overworld().getSeed();
        }
        long spawn = level.getLevelData().getRespawnData().pos().asLong();
        return GradientNoise.mix(spawn ^ level.dimension().identifier().hashCode());
    }

    static void register() {
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> reset());
        ClientChunkEvents.CHUNK_LOAD.register((lvl, chunk) -> {
            if (active(lvl)) {
                current.queueChunkDirty(chunk.getPos(), false);
                LeafCanopySubsystem ls = current.leafSub;
                if (ls != null) {
                    ls.enqueueChunkIndex(chunk.getPos().pack());
                }
            }
        });
        ClientChunkEvents.CHUNK_UNLOAD.register((lvl, chunk) -> {
            if (active(lvl)) {
                LeafCanopySubsystem ls = current.leafSub;
                if (ls != null) {
                    ls.canopyIndex.unload(chunk.getPos());
                    ls.crownWear.unloadChunk(chunk.getPos().pack(), current.simTicks);
                }
                current.queueChunkDirty(chunk.getPos(), true);
            }
            LeafFallEngine.onChunkUnload(chunk.getPos());
            AzaleaFireflyEngine.onChunkUnload(chunk.getPos());
        });
        ResourceLoader.get(PackType.CLIENT_RESOURCES).registerReloadListener(
                Identifier.parse("freshgenerator:leaves"),
                (ResourceManagerReloadListener) resources -> {
                    // F3+T clears particle sprites/instances, never resetting physical world climate or crown wear!
                    LeafFallEngine.clearVisualsOnly();
                    PhysicalRainEngine.clear();
                    AzaleaFireflyEngine.clear();
                });
        // Runs immediately after ClientLevel.tick() updates clock/weather and strictly BEFORE ParticleEngine.tick()!
        ClientTickEvents.END_LEVEL_TICK.register(ClientWindState::onEndLevelTick);
        ClientTickEvents.END_CLIENT_TICK.register(ClientWindState::tickClient);
    }

    private static void onEndLevelTick(ClientLevel level) {
        if (active(level)) {
            current.refreshLevelSnapshot();
        }
    }

    /** Called on client main thread when SnowLinePayload updates chunk temperatures. */
    static void onSnowLineUpdated(ClientLevel level, int cx, int cz) {
        if (!active(level)) return;
        long ck = ChunkPos.pack(cx, cz);
        current.dirtySnowChunks.add(ck);
        current.dirtyEnvChunks.add(ck);
    }

    /** Backward-compatible overload conservatively invalidating all wind/canopy caches at {@code pos}. */
    public static void onBlockChanged(ClientLevel level, BlockPos pos) {
        if (!active(level)) return;
        current.queueBlockDirty(pos.getX(), pos.getZ(), current.leafSub != null, true, true);
    }

    /** Filtered block-change notification: avoids nuking canopy index or flow caches on irrelevant block tweaks. */
    public static void onBlockChanged(ClientLevel level, BlockPos pos, BlockState oldState, BlockState newState) {
        if (!active(level)) return;
        boolean canopyDirty = current.leafSub != null && affectsCanopyIndex(level, pos, oldState, newState);
        boolean flowDirty = affectsShelterFlow(level, pos, oldState, newState);
        boolean terrainDirty = ((pos.getX() & 7) == 4 && (pos.getZ() & 7) == 4)
                && affectsTerrainGrid(level, pos, oldState, newState);
        if (canopyDirty || flowDirty || terrainDirty) {
            current.queueBlockDirty(pos.getX(), pos.getZ(), canopyDirty, flowDirty, terrainDirty);
        }
    }

    static boolean affectsCanopyIndex(ClientLevel level, BlockPos pos, BlockState oldState, BlockState newState) {
        if (oldState.is(Blocks.SNOW) || newState.is(Blocks.SNOW)) {
            if (!isCanopyOrWood(oldState) && !isCanopyOrWood(newState)
                    && isFullBlockFast(level, pos, oldState) == isFullBlockFast(level, pos, newState)) {
                // Ignore snow landing on grass/stone during blizzards; only rebuild when sitting on leaves!
                return level != null && level.getBlockState(pos.below()).is(BlockTags.LEAVES);
            }
        }
        if (affectsCanopyIndexPure(oldState, newState)) return true;
        return level != null
                && oldState.getCollisionShape(level, pos).isEmpty() != newState.getCollisionShape(level, pos).isEmpty();
    }

    static boolean affectsCanopyIndexPure(BlockState oldState, BlockState newState) {
        if (oldState.getBlock() == newState.getBlock()) {
            if (newState.getBlock() instanceof LeavesBlock
                    || newState.getBlock() instanceof DynamicBranchBlock
                    || newState.getBlock() instanceof DynamicRootySoilBlock) {
                return true;
            }
            return oldState.canBeReplaced() != newState.canBeReplaced()
                    || oldState.isSolid() != newState.isSolid();
        }
        if (isCanopyOrWood(oldState) || isCanopyOrWood(newState)) return true;
        boolean oldOpen = oldState.isAir() || oldState.canBeReplaced();
        boolean newOpen = newState.isAir() || newState.canBeReplaced();
        if (oldOpen != newOpen) return true;
        return oldState.isSolid() != newState.isSolid();
    }

    private static boolean isCanopyOrWood(BlockState st) {
        return st.getBlock() instanceof LeavesBlock
                || st.getBlock() instanceof DynamicBranchBlock
                || st.getBlock() instanceof DynamicRootySoilBlock
                || st.is(BlockTags.LEAVES)
                || st.is(BlockTags.LOGS);
    }

    private static boolean isFullBlockFast(ClientLevel level, BlockPos pos, BlockState st) {
        if (st.getBlock() instanceof DynamicBranchBlock) {
            return DynamicBranchBlock.radius(st) == 8;
        }
        return st.isCollisionShapeFullBlock(level, pos);
    }

    private static boolean affectsShelterFlow(ClientLevel level, BlockPos pos, BlockState oldState, BlockState newState) {
        if (oldState.getBlock() == newState.getBlock()) {
            if (newState.getBlock() instanceof DynamicBranchBlock) return true;
            if (oldState.getCollisionShape(level, pos).isEmpty() != newState.getCollisionShape(level, pos).isEmpty()) return true;
            return isFullBlockFast(level, pos, oldState) != isFullBlockFast(level, pos, newState);
        }
        if (oldState.is(BlockTags.LEAVES) || newState.is(BlockTags.LEAVES)) return true;
        if (oldState.getBlock() instanceof DynamicBranchBlock || newState.getBlock() instanceof DynamicBranchBlock) return true;
        if (oldState.getCollisionShape(level, pos).isEmpty() != newState.getCollisionShape(level, pos).isEmpty()) return true;
        return isFullBlockFast(level, pos, oldState) != isFullBlockFast(level, pos, newState);
    }

    private static boolean affectsTerrainGrid(ClientLevel level, BlockPos pos, BlockState oldState, BlockState newState) {
        if (oldState.getBlock() == newState.getBlock()) {
            return oldState.isSolid() != newState.isSolid()
                    || oldState.getFluidState().isEmpty() != newState.getFluidState().isEmpty()
                    || oldState.getCollisionShape(level, pos).isEmpty() != newState.getCollisionShape(level, pos).isEmpty();
        }
        return true;
    }

    private void queueBlockDirty(int bx, int bz, boolean canopyDirty, boolean flowDirty, boolean terrainDirty) {
        if (terrainDirty) {
            int gx = bx >> 3, gz = bz >> 3;
            dirtyGridCells.add(packGridKey(gx, gz));
            dirtyEnvChunks.add(ChunkPos.pack(bx >> 4, bz >> 4));
        }
        if (flowDirty) {
            versions.markBlockFlowDirty(bx, bz, dirtyFlowChunks);
        }
        if (canopyDirty) {
            LeafCanopySubsystem ls = this.leafSub;
            if (ls != null) {
                int cx = bx >> 4, cz = bz >> 4;
                if (ls.dirtyChunks.add(ChunkPos.pack(cx, cz))) diagDirtyCanopyAdds++;
                int lx = bx & 15, lz = bz & 15;
                if (lx == 0) { if (ls.dirtyChunks.add(ChunkPos.pack(cx - 1, cz))) diagDirtyCanopyAdds++; }
                else if (lx == 15) { if (ls.dirtyChunks.add(ChunkPos.pack(cx + 1, cz))) diagDirtyCanopyAdds++; }
                if (lz == 0) { if (ls.dirtyChunks.add(ChunkPos.pack(cx, cz - 1))) diagDirtyCanopyAdds++; }
                else if (lz == 15) { if (ls.dirtyChunks.add(ChunkPos.pack(cx, cz + 1))) diagDirtyCanopyAdds++; }
            }
        }
    }

    private void queueChunkDirty(ChunkPos pos, boolean unloading) {
        long ck = pos.pack();
        if (unloading) {
            chunkTerrain.remove(ck);
        } else {
            ChunkTerrain ct = chunkTerrain.get(ck);
            if (ct != null) ct.invalidateAll();
        }
        dirtyEnvChunks.add(ck);
        versions.markChunkFlowDirty(pos.x(), pos.z(), dirtyFlowChunks);
        // 3x3 canopy invalidation preserved ONLY while leaf canopy subsystem is active (Review_RU § 3.B.4)
        LeafCanopySubsystem ls = this.leafSub;
        if (ls != null) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    if (ls.dirtyChunks.add(ChunkPos.pack(pos.x() + dx, pos.z() + dz))) {
                        diagDirtyCanopyAdds++;
                    }
                }
            }
        }
    }

    private void flushDirtyState() {
        if (!dirtyGridCells.isEmpty()) {
            var it = dirtyGridCells.iterator();
            while (it.hasNext()) {
                long key = it.nextLong();
                int gx = (int) (key >>> 32);
                int gz = (int) key;
                ChunkTerrain ct = chunkTerrain.get(ChunkPos.pack(gx >> 1, gz >> 1));
                if (ct != null) {
                    ct.invalidateCell(((gz & 1) << 1) | (gx & 1));
                }
            }
            dirtyGridCells.clear();
        }
        if (!dirtySnowChunks.isEmpty()) {
            var it = dirtySnowChunks.iterator();
            while (it.hasNext()) {
                ChunkTerrain ct = chunkTerrain.get(it.nextLong());
                if (ct != null) ct.invalidateTempAll();
            }
            dirtySnowChunks.clear();
        }
        if (!dirtyEnvChunks.isEmpty()) {
            var it = dirtyEnvChunks.iterator();
            while (it.hasNext()) {
                long ck = it.nextLong();
                versions.bumpEnvRadius(ChunkPos.getX(ck), ChunkPos.getZ(ck));
            }
            dirtyEnvChunks.clear();
        }
        if (!dirtyFlowChunks.isEmpty()) {
            var it = dirtyFlowChunks.iterator();
            while (it.hasNext()) {
                versions.bumpFlowChunk(it.nextLong());
            }
            dirtyFlowChunks.clear();
        }
        if (versions.needsCompaction()) {
            versions.clear();
            Arrays.fill(flowStamp, -1000);
            Arrays.fill(ambMinStamp, -1000);
            cacheClearGen++;
            if (++shelterEpoch == 0) shelterEpoch = 1;
        }
        LeafCanopySubsystem ls = this.leafSub;
        if (ls != null && !ls.dirtyChunks.isEmpty()) {
            ls.canopyIndex.invalidateChunks(ls.dirtyChunks);
            var it = ls.dirtyChunks.iterator();
            while (it.hasNext()) {
                ls.enqueueChunkIndex(it.nextLong());
            }
            ls.dirtyChunks.clear();
        }
    }

    /**
     * Layer-2 sole authoritative canopy indexer & crown reactivator (Plan 3.0 § A1):
     * <ol>
     *   <li>Keeps the immediate 5x5 chunk neighborhood indexed (closest-first: player chunk, then ring 1
     *       covering the 33x33 local window, then ring 2) AND reactivated. On cold start / re-enable from
     *       OFF, shares a single 6-chunk/tick build budget so re-enabling in a loaded forest never freezes
     *       on 25+6 synchronous builds in one tick; once caught up, runs synchronously during steady play.</li>
     *   <li>Dedicated rotating cursor on rings 3..4 (56 chunks, up to 8 reactivations/tick,
     *       strictly independent of {@code pendingIndexQueue.size() < 512}).</li>
     *   <li>Continuous non-resetting outer cursor on rings 5..maxR (64 probes/tick) that reactivates
     *       cached closer chunks and enqueues unindexed chunks without stalling during fast flight.</li>
     *   <li>Drains up to 6 fresh chunk builds/tick from {@code pendingIndexQueue}.</li>
     * </ol>
     */
    private void syncPendingCrowns(Minecraft mc, int focusX, int focusZ) {
        LeafCanopySubsystem ls = this.leafSub;
        if (ls == null) return;
        diagLeafSyncTicks++;
        int fcx = focusX >> 4, fcz = focusZ >> 4;
        var colors = mc.getBlockColors();
        double worldWet = precipitation.wetness();
        boolean worldRain = precipitation.isRainingNow();
        boolean cold = ls.coldStart;
        int remainingColdBudget = 6;
        boolean nearIncomplete = false;

        // 1. Immediate 5x5 near neighborhood ordered closest-first (0,0 -> ring 1 -> ring 2)
        for (int i = 0; i < NEAR_5X5_DX.length; i++) {
            int cx = fcx + NEAR_5X5_DX[i], cz = fcz + NEAR_5X5_DZ[i];
            long ck = ChunkPos.pack(cx, cz);
            ChunkCanopyIndex.Entry entry = ls.canopyIndex.peekEntry(cx, cz);
            if (entry != null) {
                if (entry.count > 0 && ls.crownWear.needsReactivation(ck, entry.contributions)) {
                    ls.crownWear.reactivateChunk(ck, entry.contributions, simTicks, worldWet, worldRain,
                            synopticSpeed, focusX, focusZ);
                    diagCanopyReactivations++;
                }
                continue;
            }
            if (level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false) != null) {
                if (cold && remainingColdBudget <= 0) {
                    nearIncomplete = true;
                    continue;
                }
                ls.pendingIndexSet.remove(ck);
                ls.canopyIndex.ensureIndexed(level, cx, cz, simTicks, false, colors,
                        ls.longRangeMemory, ls.crownWear, ls.bgRng, focusX, focusZ);
                diagCanopyBuilds++;
                if (cold) remainingColdBudget--;
            }
        }
        if (cold && !nearIncomplete) {
            ls.coldStart = false;
        }

        int maxR = Math.max(3, Math.min(68, mc.options.getEffectiveRenderDistance() + 1));

        // 2. Priority inner cursor on rings 3..4 (56 chunks, <= 8 ready reactivations/tick, independent of 512 queue!)
        int nearChecks = CrownSweepController.NEAR_RING_COUNT;
        int nearReactivateBudget = 8;
        while (nearChecks-- > 0 && nearReactivateBudget > 0) {
            ls.sweepCursors.nextNearOffset(ls.sweepOffsetBuf);
            int dx = ls.sweepOffsetBuf[0], dz = ls.sweepOffsetBuf[1];
            if (Math.max(Math.abs(dx), Math.abs(dz)) > maxR) continue;
            int cx = fcx + dx, cz = fcz + dz;
            long ck = ChunkPos.pack(cx, cz);
            ChunkCanopyIndex.Entry entry = ls.canopyIndex.peekEntry(cx, cz);
            if (entry != null) {
                if (entry.count > 0 && ls.crownWear.needsReactivation(ck, entry.contributions)) {
                    ls.crownWear.reactivateChunk(ck, entry.contributions, simTicks, worldWet, worldRain,
                            synopticSpeed, focusX, focusZ);
                    diagCanopyReactivations++;
                    nearReactivateBudget--;
                }
            } else if (ls.pendingIndexQueue.size() < 512 && !ls.pendingIndexSet.contains(ck)
                    && level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false) != null) {
                ls.enqueueChunkIndex(ck);
            }
        }

        // 3. Continuous non-resetting outer cursor on rings 5..maxR (never stalls at ring 22 during flight!)
        if (maxR >= 5) {
            int outerChecks = 64;
            int outerReactivateBudget = 8;
            int outerAttempts = 16;
            while (outerChecks-- > 0) {
                ls.sweepCursors.nextOuterOffset(maxR, ls.sweepOffsetBuf);
                int cx = fcx + ls.sweepOffsetBuf[0], cz = fcz + ls.sweepOffsetBuf[1];
                long ck = ChunkPos.pack(cx, cz);
                ChunkCanopyIndex.Entry entry = ls.canopyIndex.peekEntry(cx, cz);
                if (entry != null) {
                    if (outerReactivateBudget > 0 && outerAttempts > 0
                            && entry.count > 0 && ls.crownWear.needsReactivation(ck, entry.contributions)) {
                        outerAttempts--;
                        if (ls.crownWear.reactivateChunk(ck, entry.contributions, simTicks, worldWet, worldRain,
                                synopticSpeed, focusX, focusZ)) {
                            diagCanopyReactivations++;
                            outerReactivateBudget--;
                        }
                    }
                } else if (ls.pendingIndexQueue.size() < 512 && !ls.pendingIndexSet.contains(ck)
                        && level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false) != null) {
                    ls.enqueueChunkIndex(ck);
                }
            }
        }

        // 4. Strictly budgeted outer-chunk build queue (shares remainingColdBudget on cold start, <= 6/tick steady)
        int buildBudget = cold ? remainingColdBudget : 6;
        int popLimit = 64;
        while (buildBudget > 0 && popLimit-- > 0 && !ls.pendingIndexQueue.isEmpty()) {
            long ck = ls.pendingIndexQueue.removeFirst();
            ls.pendingIndexSet.remove(ck);
            int cx = ChunkPos.getX(ck), cz = ChunkPos.getZ(ck);
            if (ls.canopyIndex.peekEntry(cx, cz) != null) continue;
            if (level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false) != null) {
                ls.canopyIndex.ensureIndexed(level, cx, cz, simTicks, false, colors,
                        ls.longRangeMemory, ls.crownWear, ls.bgRng, focusX, focusZ);
                diagCanopyBuilds++;
                buildBudget--;
            }
        }
    }

    private static void reset() {
        if (current != null) {
            if (current.leafSub != null) {
                current.leafSub.clear();
                current.leafSub = null;
            }
            current.chunkTerrain.clear();
            current.versions.clear();
            current.dirtyGridCells.clear();
            current.dirtySnowChunks.clear();
            current.dirtyEnvChunks.clear();
            current.dirtyFlowChunks.clear();
            current.snapValid = false;
            current.snapCamValid = false;
        }
        LeafFallEngine.clear();
        PhysicalRainEngine.clear();
        AzaleaFireflyEngine.clear();
        current = null;
    }

    /** Immediate settings sync hook called from {@link FreshParticlesScreen} even while paused. */
    static void onSettingsChanged(Minecraft mc) {
        if (mc != null) {
            syncEnabledSubsystems(mc);
        }
    }

    /**
     * Reconciles active subsystems with live settings & vanilla {@link ParticleStatus} BEFORE pause/freeze
     * checks and BEFORE constructing {@link ClientWindState}, guaranteeing zero allocations and zero
     * background work when disabled.
     *
     * @return {@code true} iff at least one atmosphere subsystem is allowed to run in the current Overworld
     */
    static boolean syncEnabledSubsystems(Minecraft mc) {
        ClientLevel level = mc.level;
        if (level == null || level.dimension() != Level.OVERWORLD) {
            if (current != null) reset();
            else {
                LeafFallEngine.clear();
                PhysicalRainEngine.clear();
                AzaleaFireflyEngine.clear();
            }
            return false;
        }
        FreshParticleSettings cfg = FreshParticleSettings.get();
        ParticleStatus status = mc.options.particles().get();
        boolean wantLeaves = leavesSimulationAllowed(cfg, status);
        boolean wantRain = rainSimulationAllowed(cfg, status);
        boolean wantFireflies = firefliesSimulationAllowed(cfg, status);
        if (!wantLeaves && !wantRain && !wantFireflies) {
            if (current != null) {
                reset();
            } else {
                LeafFallEngine.clear();
                PhysicalRainEngine.clear();
                AzaleaFireflyEngine.clear();
            }
            return false;
        }
        if (current != null && current.level != level) {
            reset();
        }
        if (current != null) {
            if (!wantLeaves) {
                current.shutdownLeafSubsystem();
            }
            if (!wantRain) {
                PhysicalRainEngine.clear();
                current.cameraRegime = Regime.DRY;
            }
            if (!wantFireflies) {
                AzaleaFireflyEngine.clear();
            }
        } else {
            if (!wantLeaves) LeafFallEngine.clear();
            if (!wantRain) PhysicalRainEngine.clear();
            if (!wantFireflies) AzaleaFireflyEngine.clear();
        }
        return true;
    }

    private static void tickClient(Minecraft mc) {
        if (!syncEnabledSubsystems(mc)) return;
        if (mc.isPaused()) return;

        ClientLevel level = mc.level;
        FreshParticleSettings cfg = FreshParticleSettings.get();
        ParticleStatus status = mc.options.particles().get();
        boolean wantLeaves = leavesSimulationAllowed(cfg, status);
        boolean wantRain = rainSimulationAllowed(cfg, status);
        boolean wantFireflies = firefliesSimulationAllowed(cfg, status);

        if (current == null) {
            current = new ClientWindState(level, wantLeaves);
            diagClientWindConstructions++;
        }
        var c = current;
        if (wantLeaves) {
            c.ensureLeafSubsystem();
        } else {
            c.shutdownLeafSubsystem();
        }
        c.flushDirtyState();
        if (!level.tickRateManager().runsNormally()) {
            // Frozen ticks (dt == 0): wind phase, precipitation, crown wear, and particle physics stay strictly constant
            return;
        }
        c.frames++;
        c.simTicks++;
        diagWindTicks++;
        // Refresh clock/weather/camera snapshot once for this tick (handles any /time or weather change between END_LEVEL_TICK and END_CLIENT_TICK)
        c.refreshLevelSnapshot();
        long clock = Math.max(0L, c.snapRawClock);
        long clockDelta = clock - c.lastClockTime;
        c.lastClockTime = clock;
        double synSpeed = c.wind.speed(c.simTicks);
        if (clockDelta >= 1000L && clockDelta <= 24_000L && Math.floorMod(clock, 24_000L) < 1500L) {
            c.precipitation.onSleepSkip(clockDelta, synSpeed);
            if (c.leafSub != null) {
                c.leafSub.crownWear.onSleepSkip(clockDelta, c.simTicks, synSpeed);
            }
        }
        c.phase = c.wind.phaseAt(c.simTicks);
        c.synopticAngle = c.wind.angle(c.phase.tick());
        c.synopticSpeed = synSpeed;
        c.updateShelterRayOffsets();
        double daySine = Math.sin(Math.TAU * Math.floorMod(clock, 24_000L) / 24_000.0);
        double rainLevel = c.snapRain;
        c.precipitation.step(1L, rainLevel, synSpeed, daySine);

        if (wantLeaves && c.leafSub != null) {
            int focusX = Mth.floor(c.snapCamX), focusZ = Mth.floor(c.snapCamZ);
            c.syncPendingCrowns(mc, focusX, focusZ);

            // Layer 2: physical crown wear advances strictly BEFORE Layer 3 visual particle rendering,
            // using direct double-precision wind snapshots (zero camera or particle-setting dependence!)
            boolean overcast = rainLevel > 0.25;
            c.leafSub.crownWear.tickStep(c.simTicks, clock, rainLevel, overcast, c.precipitation,
                    synSpeed, c.crownSampler);
            diagCrownWearTicks++;

            if ((c.simTicks & 255L) == 0L) {
                c.leafSub.longRangeMemory.pruneFar(focusX, focusZ, c.simTicks);
                diagLongRangePrunes++;
            }
            LeafFallEngine.tick(mc);
        }

        if (wantRain) {
            c.cameraRegime = c.evaluateRegimeAt(c.snapCamX, c.snapCamY, c.snapCamZ);
            diagRainRegimeEvals++;
            PhysicalRainEngine.tick(mc);
        } else {
            c.cameraRegime = Regime.DRY;
        }

        if (wantFireflies) {
            AzaleaFireflyEngine.tick(mc);
        }

        if (PERF_COUNTERS_LOG && (c.frames % 100 == 0)) {
            c.logPerfDelta();
        }
    }

    private void logPerfDelta() {
        long dFH = flowHits - prevFlowH, dFM = flowMisses - prevFlowM;
        long dFE = flowMissEmpty - prevFlowMEmpty, dFC = flowMissCollision - prevFlowMColl;
        long dFV = flowMissVersion - prevFlowMVer, dFT = flowMissTtl - prevFlowMTtl;
        long dSH = flowShelterHits - prevShH, dSM = flowShelterMisses - prevShM;
        long dAH = ambient2DHits - prevAmbH, dAM = ambient2DMisses - prevAmbM;
        long dGH = gridNodeHits - prevGridH, dGM = gridNodeMisses - prevGridM, dGC = gridNodeClimateRefreshes - prevGridClim;
        long dRH = ringNodeHits - prevRingH, dRM = ringNodeMisses - prevRingM;
        long dTH = terrainHits - prevTerrH, dTM = terrainMisses - prevTerrM;
        prevFlowH = flowHits; prevFlowM = flowMisses;
        prevFlowMEmpty = flowMissEmpty; prevFlowMColl = flowMissCollision;
        prevFlowMVer = flowMissVersion; prevFlowMTtl = flowMissTtl;
        prevShH = flowShelterHits; prevShM = flowShelterMisses;
        prevAmbH = ambient2DHits; prevAmbM = ambient2DMisses;
        prevGridH = gridNodeHits; prevGridM = gridNodeMisses; prevGridClim = gridNodeClimateRefreshes;
        prevRingH = ringNodeHits; prevRingM = ringNodeMisses;
        prevTerrH = terrainHits; prevTerrM = terrainMisses;
        LOG.info("FG_WIND_PERF100 flow={}/{} (empty={} coll={} ver={} ttl={}) sh={}/{} amb={}/{} grid={}/{} (clim={}) ring={}/{} terr={}/{} leafSub={} tickets={}",
                dFH, dFM, dFE, dFC, dFV, dFT, dSH, dSM, dAH, dAM, dGH, dGM, dGC, dRH, dRM, dTH, dTM,
                leafSub != null, LeafFallEngine.ticketSummary());
    }

    /** Zero-allocation physical crown sampler reusing each owner's version-stamped terrain summary. */
    private final CrownWearTracker.PhysicalSampler crownSampler = new CrownWearTracker.PhysicalSampler() {
        @Override
        public boolean sample(int rx, int ry, int rz, double[] out7) {
            return sampleDirectPhysicalInternal(rx, ry, rz, null, precipitation.isRainingNow(), out7);
        }

        @Override
        public boolean sampleOwner(OwnerState st, boolean worldRaining, double[] out7) {
            return sampleDirectPhysicalInternal(st.repX, st.repY, st.repZ, st.terrainCache,
                    worldRaining && st.skyExposure > 1e-4, out7);
        }
    };

    private boolean sampleDirectPhysicalInternal(int rx, int ry, int rz, OwnerTerrainCache ownerCache,
                                                 boolean needRainCheck, double[] out7) {
        if (!RainTrace.loaded(level, rx, rz)) return false;
        int rcx = rx >> 4, rcz = rz >> 4;
        boolean flowPendingDirty = !dirtyFlowChunks.isEmpty() && dirtyFlowChunks.contains(ChunkPos.pack(rcx, rcz));
        int flowVer = versions.getFlow(rcx, rcz);
        double shelter;
        if (!flowPendingDirty && ownerCache != null
                && ownerCache.shelterValid
                && ownerCache.shelterClearGen == cacheClearGen
                && ownerCache.shelterRayGen == shelterRayGen
                && ownerCache.shelterBx == rx && ownerCache.shelterBy == ry && ownerCache.shelterBz == rz
                && ownerCache.shelterFlowVer == flowVer) {
            crownShelterHits++;
            shelter = ownerCache.cachedShelter;
        } else {
            crownShelterMisses++;
            shelter = computeUpwindShelter(rx, ry, rz);
            if (!flowPendingDirty && ownerCache != null) {
                ownerCache.shelterBx = rx;
                ownerCache.shelterBy = ry;
                ownerCache.shelterBz = rz;
                ownerCache.shelterFlowVer = flowVer;
                ownerCache.shelterClearGen = cacheClearGen;
                ownerCache.shelterRayGen = shelterRayGen;
                ownerCache.cachedShelter = shelter;
                ownerCache.shelterValid = true;
            }
        }
        if (shelter <= 0.0) {
            out7[0] = out7[1] = out7[2] = out7[3] = out7[4] = out7[5] = 0.0;
        } else {
            int envVer = versions.getEnv(rcx, rcz);
            evaluateAmbientInto(rx + 0.5, ry + 0.5, rz + 0.5, rx, rz, shelter, envVer, ownerCache, ambientOutScratch);
            out7[0] = ambientOutScratch[0];
            out7[1] = ambientOutScratch[1];
            out7[2] = ambientOutScratch[2];
            out7[3] = ambientOutScratch[3];
            out7[4] = ambientOutScratch[4];
            out7[5] = shelter;
        }
        // StepLocalCrownWetness ignores liquidRainAtCrown whenever !worldRaining or skyExposure <= 1e-4 -> lossless skip!
        out7[6] = (needRainCheck && level.getPrecipitationAt(crownCursor.set(rx, ry, rz)) == Biome.Precipitation.RAIN)
                ? 1.0 : 0.0;
        return true;
    }

    public static boolean active(ClientLevel level) {
        return current != null && current.level == level && level.dimension() == Level.OVERWORLD;
    }

    static boolean hasCameraSnapshot(ClientLevel level) {
        return active(level) && current.snapCamValid;
    }

    static double camX() { return current.snapCamX; }
    static double camY() { return current.snapCamY; }
    static double camZ() { return current.snapCamZ; }

    static boolean hasLeafSubsystem(ClientLevel level) {
        return active(level) && current.leafSub != null;
    }

    static ChunkCanopyIndex canopyIndex(ClientLevel level) {
        return active(level) && current.leafSub != null ? current.leafSub.canopyIndex : null;
    }

    static CrownWearTracker crownWear(ClientLevel level) {
        return active(level) && current.leafSub != null ? current.leafSub.crownWear : null;
    }

    static LongRangeCanopyMemory longRangeMemory(ClientLevel level) {
        return active(level) && current.leafSub != null ? current.leafSub.longRangeMemory : null;
    }

    static long worldSeed(ClientLevel level) {
        return active(level) ? current.worldSeed : 0L;
    }

    static long simTicks(ClientLevel level) {
        return active(level) ? current.simTicks : 0L;
    }

    static double synopticSpeed(ClientLevel level) {
        return active(level) ? current.synopticSpeed : 0.0;
    }

    static double cachedDaySine(ClientLevel level) {
        if (active(level) && current.snapValid) return current.snapDaySine;
        return Math.sin(Math.TAU * Math.floorMod(level.getOverworldClockTime(), 24_000L) / 24_000.0);
    }

    static double cachedRainLevel(ClientLevel level) {
        if (active(level) && current.snapValid) return current.snapRain;
        return level.getRainLevel(1f);
    }

    static WorldPrecipitationTracker precipitation(ClientLevel level) {
        return active(level) ? current.precipitation : null;
    }

    static Phase currentPhase(ClientLevel level) {
        return active(level) ? current.phase : Phase.ZERO;
    }

    static Regime cameraRegime(ClientLevel level) {
        return active(level) ? current.cameraRegime : Regime.DRY;
    }

    static Regime regimeAt(ClientLevel level, double x, double y, double z) {
        if (!active(level)) return Regime.DRY;
        return current.evaluateRegimeAt(x, y, z);
    }

    static double synopticAngle(ClientLevel level) {
        return active(level) ? current.synopticAngle : 0.0;
    }

    static boolean rainingAt(ClientLevel level, int x, int y, int z, BlockPos.MutableBlockPos scratch) {
        if (!active(level) || !current.precipitation.isRainingNow()) return false;
        return level.getPrecipitationAt(scratch.set(x, y, z)) == Biome.Precipitation.RAIN;
    }

    /** Convenience allocation-tolerant accessor returning a {@link Wind} record. */
    public static Wind wind(ClientLevel level, int x, int y, int z) {
        Wind w = windIfKnown(level, x, y, z);
        return w == null ? Wind.CALM : w;
    }

    static Wind windIfKnown(ClientLevel level, int x, int y, int z) {
        if (!active(level) || !RainTrace.loaded(level, x, z)) return null;
        double[] buf = new double[5];
        if (!sampleInto(level, x + 0.5, y + 0.5, z + 0.5, buf)) return null;
        return new Wind(buf[0], buf[1], buf[2], buf[3], buf[4]);
    }

    /**
     * Zero-allocation 3D local wind query including topography, canopy, sea breeze, thermals,
     * squall boost, upwind shelter, and microscale obstacle deflection around trunks/branches/walls.
     *
     * @param out5 length >= 5 receiving {@code [ux, uy, uz, speed, gust]}
     * @return {@code false} if chunk is unloaded or wind state is inactive
     */
    static boolean sampleInto(ClientLevel level, double px, double py, double pz, double[] out5) {
        if (!active(level)) return false;
        int x = Mth.floor(px), y = Mth.floor(py), z = Mth.floor(pz);
        if (!RainTrace.loaded(level, x, z)) return false;
        current.sampleLocalFlow(px, py, pz, x, y, z, 1.0, out5, false);
        return true;
    }

    /**
     * 6-element local wind query preserving upwind shelter at all loaded distances while allowing
     * microscale single-trunk deflection to fade smoothly via {@code deflectWeight in [0, 1]}.
     *
     * @param out6 length >= 6 receiving {@code [ux, uy, uz, speed, gust, shelter]}
     */
    static boolean sampleWithShelterInto(ClientLevel level, double px, double py, double pz,
                                         double deflectWeight, double[] out6) {
        if (!active(level)) return false;
        int x = Mth.floor(px), y = Mth.floor(py), z = Mth.floor(pz);
        if (!RainTrace.loaded(level, x, z)) return false;
        current.sampleLocalFlow(px, py, pz, x, y, z, Math.clamp(deflectWeight, 0.0, 1.0), out6, true);
        return true;
    }

    /**
     * Direct double-precision physical wind snapshot for crown wear & detachment, bypassing the
     * 6-tick float particle flow cache so particle traffic and query order cannot perturb crown physics.
     *
     * @param out6 length >= 6 receiving {@code [ux, uy, uz, speed, gust, shelter]}
     */
    static boolean sampleDirectPhysical(ClientLevel level, double px, double py, double pz, double[] out6) {
        if (!active(level)) return false;
        int x = Mth.floor(px), y = Mth.floor(py), z = Mth.floor(pz);
        if (!RainTrace.loaded(level, x, z)) return false;
        var c = current;
        double shelter = c.computeUpwindShelter(x, y, z);
        if (shelter <= 0.0) {
            out6[0] = out6[1] = out6[2] = out6[3] = out6[4] = out6[5] = 0.0;
            return true;
        }
        int envVer = c.versions.getEnv(x >> 4, z >> 4);
        c.evaluateAmbientInto(px, py, pz, x, z, shelter, envVer, null, c.ambientOutScratch);
        out6[0] = c.ambientOutScratch[0];
        out6[1] = c.ambientOutScratch[1];
        out6[2] = c.ambientOutScratch[2];
        out6[3] = c.ambientOutScratch[3];
        out6[4] = c.ambientOutScratch[4];
        out6[5] = shelter;
        return true;
    }

    /** Fast ambient 3D wind (skips per-block obstacle deflection; used for high-altitude drops). */
    static boolean sampleAmbientInto(ClientLevel level, double px, double py, double pz, double[] out5) {
        if (!active(level)) return false;
        int x = Mth.floor(px), z = Mth.floor(pz);
        if (!RainTrace.loaded(level, x, z)) return false;
        int envVer = current.versions.getEnv(x >> 4, z >> 4);
        current.evaluateAmbientInto(px, py, pz, x, z, 1.0, envVer, null, out5);
        return true;
    }

    /**
     * Evaluates ambient 3D wind even outside loaded chunks so long-range airborne leaves traveling
     * 500–1,000+ blocks do not vanish when crossing an unloaded chunk border. Strictly camera-independent.
     */
    static boolean sampleAmbientUnloadedInto(ClientLevel level, double px, double py, double pz,
                                             double fallbackGroundY, double[] out5) {
        if (!active(level)) return false;
        int x = Mth.floor(px), z = Mth.floor(pz);
        var c = current;
        if (RainTrace.loaded(level, x, z)) {
            int envVer = c.versions.getEnv(x >> 4, z >> 4);
            c.evaluateAmbientInto(px, py, pz, x, z, 1.0, envVer, null, out5);
        } else {
            double rain = c.snapValid ? c.snapRain : level.getRainLevel(1f);
            double thunder = c.snapValid ? c.snapThunder : level.getThunderLevel(1f);
            double preGust = Double.NaN;
            double squallBoost = 0.0;
            if (rain > 0.005) {
                preGust = c.wind.gustAt(c.phase, px, pz);
                squallBoost = c.rainSpectrum.evaluate(c.phase, px, pz, rain, thunder, 0.55, preGust).windBoost();
            }
            double temp = 0.55;
            ClientSnow snow = ClientSnow.of(level);
            if (snow != null) {
                double t = snow.temperature(x, z);
                if (!Double.isNaN(t)) temp = t;
            }
            double daySine, diurnal;
            if (c.snapValid) {
                daySine = c.snapDaySine;
                diurnal = c.snapDiurnal;
            } else {
                long rawClock = level.getOverworldClockTime();
                daySine = Math.sin(Math.TAU * Math.floorMod(rawClock, 24_000L) / 24_000.0);
                diurnal = 0.88 + 0.22 * WindField.smooth(-0.45, 0.60, daySine);
            }
            c.wind.local3DIntoPrecomputed(c.phase, c.synopticAngle, c.synopticSpeed, daySine, diurnal,
                    px, py, pz, fallbackGroundY, fallbackGroundY,
                    0.0, 0.0, fallbackGroundY, 0.0, 0.0, 0.0, temp,
                    rain, thunder, squallBoost, 1.0, preGust, out5);
        }
        return true;
    }

    /** Leading-edge gust-front surge [0..1.35] driving coordinated foliage burst detachment. */
    static double gustSurgeAt(ClientLevel level, double x, double z) {
        if (!active(level)) return 0.0;
        return current.wind.gustSurgeAt(current.phase, x, z);
    }

    /** Traces backwards upwind along the curved WindField streamline for long-range leaf arrivals. */
    static boolean traceUpwind(ClientLevel level, double x, double z, double distanceBlocks, double[] out4) {
        if (!active(level)) return false;
        var c = current;
        double rain = c.snapValid ? c.snapRain : level.getRainLevel(1f);
        double thunder = c.snapValid ? c.snapThunder : level.getThunderLevel(1f);
        c.wind.traceUpwind(c.phase, x, z, distanceBlocks, rain, thunder, out4);
        return true;
    }

    private Regime evaluateRegimeAt(double x, double y, double z) {
        double rain = snapValid ? snapRain : level.getRainLevel(1f);
        if (rain <= 0.005) return Regime.DRY;
        double thunder = snapValid ? snapThunder : level.getThunderLevel(1f);
        double humidity = 0.55;
        int bx = Mth.floor(x), by = Mth.floor(y), bz = Mth.floor(z);
        if (RainTrace.loaded(level, bx, bz)) {
            Biome biome = level.getBiome(cursor.set(bx, by, bz)).value();
            if (!biome.hasPrecipitation()) humidity = 0.25;
            else humidity = Math.clamp(0.45 + 0.25 * biome.getBaseTemperature(), 0.2, 0.95);
        }
        double gust = wind.gustAt(phase, x, z);
        return rainSpectrum.evaluate(phase, x, z, rain, thunder, humidity, gust);
    }

    private void sampleLocalFlow(double px, double py, double pz, int x, int y, int z,
                                 double deflectWeight, double[] out, boolean writeShelter) {
        long key = BlockPos.asLong(x, y, z);
        long mix = GradientNoise.mix(key);
        int slot = (int) mix & FLOW_MASK;
        int cx = x >> 4, cz = z >> 4;
        int localGen = versions.getFlow(cx, cz);
        int envGen = versions.getEnv(cx, cz);
        double ux, uy, uz, gust, shelter;
        if (flowKeys[slot] == key && flowLocalGen[slot] == localGen && flowEnvGen[slot] == envGen
                && frames - flowStamp[slot] < FLOW_TTL) {
            flowHits++;
            ux = flowUx[slot];
            uy = flowUy[slot];
            uz = flowUz[slot];
            gust = flowGust[slot];
            shelter = flowShelter[slot];
        } else {
            flowMisses++;
            if (PERF_COUNTERS_LOG) {
                if (flowStamp[slot] == -1000) flowMissEmpty++;
                else if (flowKeys[slot] != key) flowMissCollision++;
                else if (flowLocalGen[slot] != localGen || flowEnvGen[slot] != envGen) flowMissVersion++;
                else flowMissTtl++;
            }
            boolean flowPendingDirty = !dirtyFlowChunks.isEmpty() && dirtyFlowChunks.contains(ChunkPos.pack(cx, cz));
            int shBase = ((int) mix & SHELTER_MASK) * 3;
            long shMeta = ((long) shelterEpoch << 32) | (localGen & 0xFFFFFFFFL);
            if (!flowPendingDirty && shTable[shBase] == key && shTable[shBase + 1] == shMeta) {
                flowShelterHits++;
                shelter = Double.longBitsToDouble(shTable[shBase + 2]);
            } else {
                flowShelterMisses++;
                shelter = computeUpwindShelter(x, y, z);
                if (!flowPendingDirty) {
                    shTable[shBase] = key;
                    shTable[shBase + 1] = shMeta;
                    shTable[shBase + 2] = Double.doubleToRawLongBits(shelter);
                }
            }
            if (shelter <= 0.0) {
                ux = uy = uz = gust = 0.0;
            } else {
                // Passes already-fetched envGen to avoid redundant versions.getEnv lookup!
                evaluateAmbientInto(x + 0.5, y + 0.5, z + 0.5, x, z, shelter, envGen, null, ambientOutScratch);
                ux = ambientOutScratch[0];
                uy = ambientOutScratch[1];
                uz = ambientOutScratch[2];
                gust = ambientOutScratch[4];
            }
            flowKeys[slot] = key;
            flowUx[slot] = (float) ux;
            flowUy[slot] = (float) uy;
            flowUz[slot] = (float) uz;
            flowGust[slot] = (float) gust;
            flowShelter[slot] = (float) shelter;
            flowStamp[slot] = frames;
            flowLocalGen[slot] = localGen;
            flowEnvGen[slot] = envGen;
        }

        if (shelter <= 0.0) {
            out[0] = out[1] = out[2] = out[3] = out[4] = 0.0;
            if (writeShelter) out[5] = 0.0;
            return;
        }

        // Apply continuous sub-block potential-flow deflection around any obstacle immediately ahead
        if (deflectWeight > 1e-3) {
            double horiz = Math.hypot(ux, uz);
            if (horiz > 0.25) {
                applyObstacleDeflection(px, py, pz, ux, uy, uz, horiz, deflectScratch);
                if (deflectWeight >= 0.999) {
                    ux = deflectScratch[0];
                    uy = deflectScratch[1];
                    uz = deflectScratch[2];
                } else {
                    ux = ux + (deflectScratch[0] - ux) * deflectWeight;
                    uy = uy + (deflectScratch[1] - uy) * deflectWeight;
                    uz = uz + (deflectScratch[2] - uz) * deflectWeight;
                }
            }
        }

        out[0] = ux;
        out[1] = uy;
        out[2] = uz;
        out[3] = Math.sqrt(ux * ux + uy * uy + uz * uz);
        out[4] = gust;
        if (writeShelter) out[5] = shelter;
    }

    /**
     * Exact zero-allocation bilinear interpolation across 4 cell corners with zero-division guard
     * ({@code sumW > 1e-6}) and nearest-valid fallback at unloaded edges. Returns {@code Double.NaN}
     * iff all 4 corners are invalid.
     */
    static double bilinear4(double tx, double tz,
                            boolean v00, double a00, boolean v10, double a10,
                            boolean v01, double a01, boolean v11, double a11) {
        double w00 = (1.0 - tx) * (1.0 - tz);
        double w10 = tx * (1.0 - tz);
        double w01 = (1.0 - tx) * tz;
        double w11 = tx * tz;
        double sumW = 0.0, acc = 0.0;
        if (v00) { sumW += w00; acc += a00 * w00; }
        if (v10) { sumW += w10; acc += a10 * w10; }
        if (v01) { sumW += w01; acc += a01 * w01; }
        if (v11) { sumW += w11; acc += a11 * w11; }
        if (sumW > 1e-6) return acc / sumW;

        double bestD2 = Double.POSITIVE_INFINITY;
        double bestVal = Double.NaN;
        if (v00) {
            double d2 = tx * tx + tz * tz;
            if (d2 < bestD2) { bestD2 = d2; bestVal = a00; }
        }
        if (v10) {
            double d2 = (1.0 - tx) * (1.0 - tx) + tz * tz;
            if (d2 < bestD2) { bestD2 = d2; bestVal = a10; }
        }
        if (v01) {
            double d2 = tx * tx + (1.0 - tz) * (1.0 - tz);
            if (d2 < bestD2) { bestD2 = d2; bestVal = a01; }
        }
        if (v11) {
            double d2 = (1.0 - tx) * (1.0 - tx) + (1.0 - tz) * (1.0 - tz);
            if (d2 < bestD2) { bestVal = a11; }
        }
        return bestVal;
    }

    /** Pure helper for JUnit tests verifying chunk-edge slope, water contrast, and ring order. */
    static double bilinearScalar(double px, double pz, ScalarCellLookup lookup) {
        double fx = (px - 4.0) / 8.0;
        double fz = (pz - 4.0) / 8.0;
        int gx0 = Mth.floor(fx), gz0 = Mth.floor(fz);
        double tx = fx - gx0, tz = fz - gz0;
        double a00 = lookup.get(gx0, gz0);
        double a10 = lookup.get(gx0 + 1, gz0);
        double a01 = lookup.get(gx0, gz0 + 1);
        double a11 = lookup.get(gx0 + 1, gz0 + 1);
        return bilinear4(tx, tz, !Double.isNaN(a00), a00, !Double.isNaN(a10), a10,
                !Double.isNaN(a01), a01, !Double.isNaN(a11), a11);
    }

    /**
     * Pure reference-compatible evaluator combining raw 8x8 bilinear nodes + separate 8-element
     * {@code MEAN_RING} array (preserving exact IEEE-754 summation order). Used in unit parity tests.
     */
    static double meanGroundWithRingNodes(boolean centerValid, double groundY, int ringMask, float[] ringH) {
        double sumH = centerValid ? groundY : 0.0;
        int validH = centerValid ? 1 : 0;
        for (int k = 0; k < 8; k++) {
            if ((ringMask & (1 << k)) != 0) {
                sumH += ringH[k];
                validH++;
            }
        }
        return validH > 0 ? sumH / validH : groundY;
    }

    private void clearTransientChunkMemo() {
        transientCtKey = Long.MIN_VALUE;
        transientCt = null;
        transientChKey = Long.MIN_VALUE;
        transientCh = null;
    }

    private LevelChunk getChunkTransient(int cx, int cz) {
        long ck = ChunkPos.pack(cx, cz);
        if (ck == transientChKey) return transientCh;
        LevelChunk ch = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
        transientChKey = ck;
        transientCh = ch;
        return ch;
    }

    private ChunkTerrain ensureHeight(int gx, int gz) {
        int cx = gx >> 1, cz = gz >> 1;
        int idx = ((gz & 1) << 1) | (gx & 1);
        long ck = ChunkPos.pack(cx, cz);
        ChunkTerrain ct;
        if (ck == transientCtKey) {
            ct = transientCt;
        } else {
            ct = chunkTerrain.get(ck);
            transientCtKey = ck;
            transientCt = ct;
        }
        if (ct != null && ct.heightValid[idx]) {
            terrainHits++;
            return ct;
        }
        LevelChunk ch = getChunkTransient(cx, cz);
        if (ch == null) {
            terrainUnloadedLookups++;
            if (ct != null) {
                chunkTerrain.remove(ck);
                transientCt = null;
            }
            return null;
        }
        terrainMisses++;
        if (ct == null) {
            ct = new ChunkTerrain();
            chunkTerrain.put(ck, ct);
            transientCtKey = ck;
            transientCt = ct;
        }
        int sx = (gx << 3) + 4, sz = (gz << 3) + 4;
        int mbnl = ch.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, sx, sz);
        int mb = ch.getHeight(Heightmap.Types.MOTION_BLOCKING, sx, sz);
        ct.ground[idx] = mbnl;
        ct.canopy[idx] = Math.max(mbnl, mb);
        ct.ws[idx] = (short) ch.getHeight(Heightmap.Types.WORLD_SURFACE, sx, sz);
        ct.of[idx] = (short) ch.getHeight(Heightmap.Types.OCEAN_FLOOR, sx, sz);
        ct.minY = ch.getMinY();
        ct.maxY = ch.getMaxY();
        ct.heightValid[idx] = true;
        return ct;
    }

    private double ensureWater(ChunkTerrain ct, int gx, int gz, int idx) {
        if (ct.waterValid[idx]) {
            return ct.water[idx];
        }
        int ws = ct.ws[idx], of = ct.of[idx], minY = ct.minY;
        boolean isWater = false;
        if (ws >= minY && ws > of) {
            LevelChunk ch = getChunkTransient(gx >> 1, gz >> 1);
            if (ch != null) {
                int sx = (gx << 3) + 4, sz = (gz << 3) + 4;
                if (ch.getFluidState(cursor.set(sx, ws, sz)).is(FluidTags.WATER)) {
                    isWater = true;
                } else if (ws - 1 >= minY && ch.getFluidState(cursor.set(sx, ws - 1, sz)).is(FluidTags.WATER)) {
                    BlockState topSt = ch.getBlockState(cursor.set(sx, ws, sz));
                    if (!topSt.is(BlockTags.ICE) && !isFullBlockFast(level, cursor, topSt)) {
                        isWater = true;
                    }
                }
            }
        }
        ct.water[idx] = isWater ? 1.0f : 0.0f;
        ct.waterValid[idx] = true;
        return ct.water[idx];
    }

    private double ensureTemp(ChunkTerrain ct, int gx, int gz, int idx) {
        if (frames - ct.tempStamp[idx] < GRID_TTL) {
            if (ct.tempStamp[idx] < summaryMinStamp) summaryMinStamp = ct.tempStamp[idx];
            return ct.temp[idx];
        }
        int sx = (gx << 3) + 4, sz = (gz << 3) + 4;
        double t = Double.NaN;
        ClientSnow snow = ClientSnow.of(level);
        if (snow != null) {
            t = snow.temperature(sx, sz);
        }
        if (Double.isNaN(t)) {
            int sampleY = Math.clamp((int) ct.ground[idx], ct.minY, ct.maxY);
            Biome biome = level.getBiome(cursor.set(sx, sampleY, sz)).value();
            t = biome.getBaseTemperature();
            ct.humidity[idx] = !biome.hasPrecipitation() ? 0.25f
                    : (float) Math.clamp(0.45 + 0.25 * biome.getBaseTemperature(), 0.2, 0.95);
            ct.humidStamp[idx] = frames;
        }
        ct.temp[idx] = (float) t;
        ct.tempStamp[idx] = frames;
        return ct.temp[idx];
    }

    private double ensureHumidity(ChunkTerrain ct, int gx, int gz, int idx) {
        if (frames - ct.humidStamp[idx] < GRID_TTL) {
            if (ct.humidStamp[idx] < summaryMinStamp) summaryMinStamp = ct.humidStamp[idx];
            return ct.humidity[idx];
        }
        int sx = (gx << 3) + 4, sz = (gz << 3) + 4;
        int sampleY = Math.clamp((int) ct.ground[idx], ct.minY, ct.maxY);
        Biome biome = level.getBiome(cursor.set(sx, sampleY, sz)).value();
        ct.humidity[idx] = !biome.hasPrecipitation() ? 0.25f
                : (float) Math.clamp(0.45 + 0.25 * biome.getBaseTemperature(), 0.2, 0.95);
        ct.humidStamp[idx] = frames;
        return ct.humidity[idx];
    }

    private void populateSlopeQuad(int qx, int qz, int baseOff, GridNodeCell gc) {
        int mask = 0;
        ChunkTerrain c00 = ensureHeight(qx, qz);
        if (c00 != null) { mask |= 1; gc.sGround[baseOff] = c00.ground[((qz & 1) << 1) | (qx & 1)]; }
        ChunkTerrain c10 = ensureHeight(qx + 1, qz);
        if (c10 != null) { mask |= 2; gc.sGround[baseOff + 1] = c10.ground[((qz & 1) << 1) | ((qx + 1) & 1)]; }
        ChunkTerrain c01 = ensureHeight(qx, qz + 1);
        if (c01 != null) { mask |= 4; gc.sGround[baseOff + 2] = c01.ground[(((qz + 1) & 1) << 1) | (qx & 1)]; }
        ChunkTerrain c11 = ensureHeight(qx + 1, qz + 1);
        if (c11 != null) { mask |= 8; gc.sGround[baseOff + 3] = c11.ground[(((qz + 1) & 1) << 1) | ((qx + 1) & 1)]; }
        gc.slopeMask |= (mask << baseOff);
    }

    private void populateWaterQuad(int qx, int qz, int baseOff, GridNodeCell gc) {
        int mask = 0;
        ChunkTerrain c00 = ensureHeight(qx, qz);
        if (c00 != null) { mask |= 1; gc.wWater[baseOff] = (float) ensureWater(c00, qx, qz, ((qz & 1) << 1) | (qx & 1)); }
        ChunkTerrain c10 = ensureHeight(qx + 1, qz);
        if (c10 != null) { mask |= 2; gc.wWater[baseOff + 1] = (float) ensureWater(c10, qx + 1, qz, ((qz & 1) << 1) | ((qx + 1) & 1)); }
        ChunkTerrain c01 = ensureHeight(qx, qz + 1);
        if (c01 != null) { mask |= 4; gc.wWater[baseOff + 2] = (float) ensureWater(c01, qx, qz + 1, (((qz + 1) & 1) << 1) | (qx & 1)); }
        ChunkTerrain c11 = ensureHeight(qx + 1, qz + 1);
        if (c11 != null) { mask |= 8; gc.wWater[baseOff + 3] = (float) ensureWater(c11, qx + 1, qz + 1, (((qz + 1) & 1) << 1) | ((qx + 1) & 1)); }
        gc.waterMask |= (mask << baseOff);
    }

    private GridNodeCell ensureGridNodes(int gx0, int gz0, boolean needHumidity) {
        long gKey = packGridKey(gx0, gz0);
        int slot = (int) GradientNoise.mix(gKey) & NODE_CACHE_MASK;
        GridNodeCell gc = gridNodes[slot];
        int gEnvVer = versions.getEnv(gx0 >> 1, gz0 >> 1);
        boolean geomValid = gc.key == gKey && gc.clearGen == cacheClearGen && gc.envVer == gEnvVer;
        if (geomValid && frames - gc.climateMinStamp < GRID_TTL && (!needHumidity || gc.hasHum)) {
            gridNodeHits++;
            return gc;
        }
        int savedMin = summaryMinStamp;
        summaryMinStamp = frames;

        if (geomValid) {
            // Geometry (36 heights + 20 waters) is strictly event-valid; refresh ONLY the 4 center climate cells!
            gridNodeClimateRefreshes++;
            int cm = gc.centerMask;
            if ((cm & 1) != 0) {
                ChunkTerrain c00 = ensureHeight(gx0, gz0);
                if (c00 != null) {
                    int i00 = ((gz0 & 1) << 1) | (gx0 & 1);
                    gc.cTemp[0] = (float) ensureTemp(c00, gx0, gz0, i00);
                    if (needHumidity) gc.cHumid[0] = (float) ensureHumidity(c00, gx0, gz0, i00);
                }
            }
            if ((cm & 2) != 0) {
                ChunkTerrain c10 = ensureHeight(gx0 + 1, gz0);
                if (c10 != null) {
                    int i10 = ((gz0 & 1) << 1) | ((gx0 + 1) & 1);
                    gc.cTemp[1] = (float) ensureTemp(c10, gx0 + 1, gz0, i10);
                    if (needHumidity) gc.cHumid[1] = (float) ensureHumidity(c10, gx0 + 1, gz0, i10);
                }
            }
            if ((cm & 4) != 0) {
                ChunkTerrain c01 = ensureHeight(gx0, gz0 + 1);
                if (c01 != null) {
                    int i01 = (((gz0 + 1) & 1) << 1) | (gx0 & 1);
                    gc.cTemp[2] = (float) ensureTemp(c01, gx0, gz0 + 1, i01);
                    if (needHumidity) gc.cHumid[2] = (float) ensureHumidity(c01, gx0, gz0 + 1, i01);
                }
            }
            if ((cm & 8) != 0) {
                ChunkTerrain c11 = ensureHeight(gx0 + 1, gz0 + 1);
                if (c11 != null) {
                    int i11 = (((gz0 + 1) & 1) << 1) | ((gx0 + 1) & 1);
                    gc.cTemp[3] = (float) ensureTemp(c11, gx0 + 1, gz0 + 1, i11);
                    if (needHumidity) gc.cHumid[3] = (float) ensureHumidity(c11, gx0 + 1, gz0 + 1, i11);
                }
            }
            gc.climateMinStamp = summaryMinStamp;
            gc.hasHum = needHumidity;
            summaryMinStamp = Math.min(savedMin, gc.climateMinStamp);
            return gc;
        }

        gridNodeMisses++;
        int cMask = 0;
        ChunkTerrain c00 = ensureHeight(gx0, gz0);
        if (c00 != null) {
            int i00 = ((gz0 & 1) << 1) | (gx0 & 1);
            cMask |= 1;
            gc.cGround[0] = c00.ground[i00];
            gc.cCanopy[0] = c00.canopy[i00];
            gc.cWater[0] = (float) ensureWater(c00, gx0, gz0, i00);
            gc.cTemp[0] = (float) ensureTemp(c00, gx0, gz0, i00);
            if (needHumidity) gc.cHumid[0] = (float) ensureHumidity(c00, gx0, gz0, i00);
        }
        ChunkTerrain c10 = ensureHeight(gx0 + 1, gz0);
        if (c10 != null) {
            int i10 = ((gz0 & 1) << 1) | ((gx0 + 1) & 1);
            cMask |= 2;
            gc.cGround[1] = c10.ground[i10];
            gc.cCanopy[1] = c10.canopy[i10];
            gc.cWater[1] = (float) ensureWater(c10, gx0 + 1, gz0, i10);
            gc.cTemp[1] = (float) ensureTemp(c10, gx0 + 1, gz0, i10);
            if (needHumidity) gc.cHumid[1] = (float) ensureHumidity(c10, gx0 + 1, gz0, i10);
        }
        ChunkTerrain c01 = ensureHeight(gx0, gz0 + 1);
        if (c01 != null) {
            int i01 = (((gz0 + 1) & 1) << 1) | (gx0 & 1);
            cMask |= 4;
            gc.cGround[2] = c01.ground[i01];
            gc.cCanopy[2] = c01.canopy[i01];
            gc.cWater[2] = (float) ensureWater(c01, gx0, gz0 + 1, i01);
            gc.cTemp[2] = (float) ensureTemp(c01, gx0, gz0 + 1, i01);
            if (needHumidity) gc.cHumid[2] = (float) ensureHumidity(c01, gx0, gz0 + 1, i01);
        }
        ChunkTerrain c11 = ensureHeight(gx0 + 1, gz0 + 1);
        if (c11 != null) {
            int i11 = (((gz0 + 1) & 1) << 1) | ((gx0 + 1) & 1);
            cMask |= 8;
            gc.cGround[3] = c11.ground[i11];
            gc.cCanopy[3] = c11.canopy[i11];
            gc.cWater[3] = (float) ensureWater(c11, gx0 + 1, gz0 + 1, i11);
            gc.cTemp[3] = (float) ensureTemp(c11, gx0 + 1, gz0 + 1, i11);
            if (needHumidity) gc.cHumid[3] = (float) ensureHumidity(c11, gx0 + 1, gz0 + 1, i11);
        }
        gc.centerMask = cMask;
        gc.slopeMask = 0;
        populateSlopeQuad(gx0 + 2, gz0, 0, gc);
        populateSlopeQuad(gx0 - 2, gz0, 4, gc);
        populateSlopeQuad(gx0, gz0 + 2, 8, gc);
        populateSlopeQuad(gx0, gz0 - 2, 12, gc);
        gc.waterMask = 0;
        populateWaterQuad(gx0 + 4, gz0, 0, gc);
        populateWaterQuad(gx0 - 4, gz0, 4, gc);
        populateWaterQuad(gx0, gz0 + 4, 8, gc);
        populateWaterQuad(gx0, gz0 - 4, 12, gc);

        gc.key = gKey;
        gc.envVer = gEnvVer;
        gc.climateMinStamp = summaryMinStamp;
        gc.clearGen = cacheClearGen;
        gc.hasHum = needHumidity;
        summaryMinStamp = Math.min(savedMin, gc.climateMinStamp);
        return gc;
    }

    private RingNodeCell ensureRingNodes(int rx, int rz) {
        long rKey = packGridKey(rx, rz);
        int slot = (int) GradientNoise.mix(rKey) & NODE_CACHE_MASK;
        RingNodeCell rc = ringNodes[slot];
        int rEnvVer = versions.getEnv(rx >> 1, rz >> 1);
        if (rc.key == rKey && rc.clearGen == cacheClearGen && rc.envVer == rEnvVer) {
            ringNodeHits++;
            return rc;
        }
        ringNodeMisses++;

        int mask = 0;
        int bxBase = rx << 3, bzBase = rz << 3;
        for (int k = 0; k < 8; k++) {
            int rgx = (bxBase + MEAN_RING[k][0]) >> 3;
            int rgz = (bzBase + MEAN_RING[k][1]) >> 3;
            ChunkTerrain rct = ensureHeight(rgx, rgz);
            if (rct != null) {
                mask |= (1 << k);
                rc.h[k] = rct.ground[((rgz & 1) << 1) | (rgx & 1)];
            }
        }
        rc.key = rKey;
        rc.envVer = rEnvVer;
        rc.clearGen = cacheClearGen;
        rc.mask = mask;
        return rc;
    }

    /** Direct consumer-split fallback used only for rare sub-ULP edge shifts across power-of-2 boundaries. */
    private double sampleGroundBilinearDirect(double px, double pz) {
        double fx = (px - 4.0) / 8.0;
        double fz = (pz - 4.0) / 8.0;
        int gx0 = Mth.floor(fx), gz0 = Mth.floor(fz);
        double tx = fx - gx0, tz = fz - gz0;
        ChunkTerrain c00 = ensureHeight(gx0, gz0);
        ChunkTerrain c10 = ensureHeight(gx0 + 1, gz0);
        ChunkTerrain c01 = ensureHeight(gx0, gz0 + 1);
        ChunkTerrain c11 = ensureHeight(gx0 + 1, gz0 + 1);
        int i00 = ((gz0 & 1) << 1) | (gx0 & 1);
        int i10 = ((gz0 & 1) << 1) | ((gx0 + 1) & 1);
        int i01 = (((gz0 + 1) & 1) << 1) | (gx0 & 1);
        int i11 = (((gz0 + 1) & 1) << 1) | ((gx0 + 1) & 1);
        return bilinear4(tx, tz,
                c00 != null, c00 != null ? c00.ground[i00] : 0.0,
                c10 != null, c10 != null ? c10.ground[i10] : 0.0,
                c01 != null, c01 != null ? c01.ground[i01] : 0.0,
                c11 != null, c11 != null ? c11.ground[i11] : 0.0);
    }

    private double sampleWaterBilinearDirect(double px, double pz) {
        double fx = (px - 4.0) / 8.0;
        double fz = (pz - 4.0) / 8.0;
        int gx0 = Mth.floor(fx), gz0 = Mth.floor(fz);
        double tx = fx - gx0, tz = fz - gz0;
        ChunkTerrain c00 = ensureHeight(gx0, gz0);
        ChunkTerrain c10 = ensureHeight(gx0 + 1, gz0);
        ChunkTerrain c01 = ensureHeight(gx0, gz0 + 1);
        ChunkTerrain c11 = ensureHeight(gx0 + 1, gz0 + 1);
        int i00 = ((gz0 & 1) << 1) | (gx0 & 1);
        int i10 = ((gz0 & 1) << 1) | ((gx0 + 1) & 1);
        int i01 = (((gz0 + 1) & 1) << 1) | (gx0 & 1);
        int i11 = (((gz0 + 1) & 1) << 1) | ((gx0 + 1) & 1);
        return bilinear4(tx, tz,
                c00 != null, c00 != null ? ensureWater(c00, gx0, gz0, i00) : 0.0,
                c10 != null, c10 != null ? ensureWater(c10, gx0 + 1, gz0, i10) : 0.0,
                c01 != null, c01 != null ? ensureWater(c01, gx0, gz0 + 1, i01) : 0.0,
                c11 != null, c11 != null ? ensureWater(c11, gx0 + 1, gz0 + 1, i11) : 0.0);
    }

    /**
     * Computes exact 10-value ambient terrain summary into {@code out10}:
     * {@code [groundY, canopyTopY, meanGroundY, gradX, gradZ, waterGradX, waterGradZ, openWater, temp, humidity]}.
     * Uses separated raw 8x8 bilinear nodes + 8-element {@code MEAN_RING} cache while performing exact
     * per-point bilinear interpolation and exact IEEE-754 summation order (0 ULP deviation!).
     */
    private void computeTerrainSummary(double px, double pz, int bx, int bz, boolean needHumidity, double[] out10) {
        summaryMinStamp = frames;
        clearTransientChunkMemo();
        try {
            double fx = (px - 4.0) / 8.0;
            double fz = (pz - 4.0) / 8.0;
            int gx0 = Mth.floor(fx), gz0 = Mth.floor(fz);
            double tx = fx - gx0, tz = fz - gz0;

            GridNodeCell gc = ensureGridNodes(gx0, gz0, needHumidity);
            RingNodeCell rc = ensureRingNodes(bx >> 3, bz >> 3);
            summaryMinStamp = Math.min(summaryMinStamp, gc.climateMinStamp);

            // 1. Center bilinear (exact per-point tx, tz!)
            int cm = gc.centerMask;
            boolean v00 = (cm & 1) != 0, v10 = (cm & 2) != 0, v01 = (cm & 4) != 0, v11 = (cm & 8) != 0;
            double w00 = (1.0 - tx) * (1.0 - tz);
            double w10 = tx * (1.0 - tz);
            double w01 = (1.0 - tx) * tz;
            double w11 = tx * tz;

            double sumW = 0.0, g = 0.0, ca = 0.0, wa = 0.0, tmp = 0.0, hum = 0.0;
            if (v00) { sumW += w00; g += gc.cGround[0] * w00; ca += gc.cCanopy[0] * w00; wa += gc.cWater[0] * w00; tmp += gc.cTemp[0] * w00; if (needHumidity) hum += gc.cHumid[0] * w00; }
            if (v10) { sumW += w10; g += gc.cGround[1] * w10; ca += gc.cCanopy[1] * w10; wa += gc.cWater[1] * w10; tmp += gc.cTemp[1] * w10; if (needHumidity) hum += gc.cHumid[1] * w10; }
            if (v01) { sumW += w01; g += gc.cGround[2] * w01; ca += gc.cCanopy[2] * w01; wa += gc.cWater[2] * w01; tmp += gc.cTemp[2] * w01; if (needHumidity) hum += gc.cHumid[2] * w01; }
            if (v11) { sumW += w11; g += gc.cGround[3] * w11; ca += gc.cCanopy[3] * w11; wa += gc.cWater[3] * w11; tmp += gc.cTemp[3] * w11; if (needHumidity) hum += gc.cHumid[3] * w11; }

            double groundY, canopyTopY, openWater, temp, localHumidity;
            boolean centerValid;
            if (sumW > 1e-6) {
                double inv = 1.0 / sumW;
                groundY = g * inv;
                canopyTopY = ca * inv;
                openWater = wa * inv;
                temp = tmp * inv;
                localHumidity = needHumidity ? hum * inv : 0.55;
                centerValid = true;
            } else {
                int bestCorner = -1;
                double bestD2 = Double.POSITIVE_INFINITY;
                if (v00) { double d2 = tx * tx + tz * tz; if (d2 < bestD2) { bestD2 = d2; bestCorner = 0; } }
                if (v10) { double d2 = (1.0 - tx) * (1.0 - tx) + tz * tz; if (d2 < bestD2) { bestD2 = d2; bestCorner = 1; } }
                if (v01) { double d2 = tx * tx + (1.0 - tz) * (1.0 - tz); if (d2 < bestD2) { bestD2 = d2; bestCorner = 2; } }
                if (v11) { double d2 = (1.0 - tx) * (1.0 - tx) + (1.0 - tz) * (1.0 - tz); if (d2 < bestD2) { bestCorner = 3; } }
                if (bestCorner >= 0) {
                    groundY = gc.cGround[bestCorner];
                    canopyTopY = gc.cCanopy[bestCorner];
                    openWater = gc.cWater[bestCorner];
                    temp = gc.cTemp[bestCorner];
                    localHumidity = needHumidity ? gc.cHumid[bestCorner] : 0.55;
                    centerValid = true;
                } else {
                    groundY = 64.0;
                    canopyTopY = 64.0;
                    openWater = 0.0;
                    temp = 0.55;
                    localHumidity = 0.55;
                    centerValid = false;
                }
            }

            // 2. Terrain slope dH/dx, dH/dz over +-16 blocks (exact sub-ULP tx/tz per shifted point!)
            int sm = gc.slopeMask;
            double fxP16 = ((px + 16.0) - 4.0) / 8.0;
            double hxPlus = Mth.floor(fxP16) == gx0 + 2
                    ? bilinear4(fxP16 - (gx0 + 2), tz, (sm & 1) != 0, gc.sGround[0], (sm & 2) != 0, gc.sGround[1], (sm & 4) != 0, gc.sGround[2], (sm & 8) != 0, gc.sGround[3])
                    : sampleGroundBilinearDirect(px + 16.0, pz);
            double fxM16 = ((px - 16.0) - 4.0) / 8.0;
            double hxMinus = Mth.floor(fxM16) == gx0 - 2
                    ? bilinear4(fxM16 - (gx0 - 2), tz, (sm & 16) != 0, gc.sGround[4], (sm & 32) != 0, gc.sGround[5], (sm & 64) != 0, gc.sGround[6], (sm & 128) != 0, gc.sGround[7])
                    : sampleGroundBilinearDirect(px - 16.0, pz);
            double gradX = slopeGradient(!Double.isNaN(hxPlus), hxPlus, !Double.isNaN(hxMinus), hxMinus, centerValid, groundY);

            double fzP16 = ((pz + 16.0) - 4.0) / 8.0;
            double hzPlus = Mth.floor(fzP16) == gz0 + 2
                    ? bilinear4(tx, fzP16 - (gz0 + 2), (sm & 256) != 0, gc.sGround[8], (sm & 512) != 0, gc.sGround[9], (sm & 1024) != 0, gc.sGround[10], (sm & 2048) != 0, gc.sGround[11])
                    : sampleGroundBilinearDirect(px, pz + 16.0);
            double fzM16 = ((pz - 16.0) - 4.0) / 8.0;
            double hzMinus = Mth.floor(fzM16) == gz0 - 2
                    ? bilinear4(tx, fzM16 - (gz0 - 2), (sm & 4096) != 0, gc.sGround[12], (sm & 8192) != 0, gc.sGround[13], (sm & 16384) != 0, gc.sGround[14], (sm & 32768) != 0, gc.sGround[15])
                    : sampleGroundBilinearDirect(px, pz - 16.0);
            double gradZ = slopeGradient(!Double.isNaN(hzPlus), hzPlus, !Double.isNaN(hzMinus), hzMinus, centerValid, groundY);

            // 3. Mean elevation over valid points of MEAN_RING in exact original summation order
            double meanGroundY = meanGroundWithRingNodes(centerValid, groundY, rc.mask, rc.h);

            // 4. Coastal sea/lake breeze water contrast over +-32 blocks (exact sub-ULP tx/tz!)
            int wm = gc.waterMask;
            double fxP32 = ((px + 32.0) - 4.0) / 8.0;
            double wxPlus = Mth.floor(fxP32) == gx0 + 4
                    ? bilinear4(fxP32 - (gx0 + 4), tz, (wm & 1) != 0, gc.wWater[0], (wm & 2) != 0, gc.wWater[1], (wm & 4) != 0, gc.wWater[2], (wm & 8) != 0, gc.wWater[3])
                    : sampleWaterBilinearDirect(px + 32.0, pz);
            double fxM32 = ((px - 32.0) - 4.0) / 8.0;
            double wxMinus = Mth.floor(fxM32) == gx0 - 4
                    ? bilinear4(fxM32 - (gx0 - 4), tz, (wm & 16) != 0, gc.wWater[4], (wm & 32) != 0, gc.wWater[5], (wm & 64) != 0, gc.wWater[6], (wm & 128) != 0, gc.wWater[7])
                    : sampleWaterBilinearDirect(px - 32.0, pz);
            double waterGradX = waterContrast(!Double.isNaN(wxPlus), wxPlus, !Double.isNaN(wxMinus), wxMinus, centerValid, openWater);

            double fzP32 = ((pz + 32.0) - 4.0) / 8.0;
            double wzPlus = Mth.floor(fzP32) == gz0 + 4
                    ? bilinear4(tx, fzP32 - (gz0 + 4), (wm & 256) != 0, gc.wWater[8], (wm & 512) != 0, gc.wWater[9], (wm & 1024) != 0, gc.wWater[10], (wm & 2048) != 0, gc.wWater[11])
                    : sampleWaterBilinearDirect(px, pz + 32.0);
            double fzM32 = ((pz - 32.0) - 4.0) / 8.0;
            double wzMinus = Mth.floor(fzM32) == gz0 - 4
                    ? bilinear4(tx, fzM32 - (gz0 - 4), (wm & 4096) != 0, gc.wWater[12], (wm & 8192) != 0, gc.wWater[13], (wm & 16384) != 0, gc.wWater[14], (wm & 32768) != 0, gc.wWater[15])
                    : sampleWaterBilinearDirect(px, pz - 32.0);
            double waterGradZ = waterContrast(!Double.isNaN(wzPlus), wzPlus, !Double.isNaN(wzMinus), wzMinus, centerValid, openWater);

            out10[0] = groundY;
            out10[1] = canopyTopY;
            out10[2] = meanGroundY;
            out10[3] = gradX;
            out10[4] = gradZ;
            out10[5] = waterGradX;
            out10[6] = waterGradZ;
            out10[7] = openWater;
            out10[8] = temp;
            out10[9] = localHumidity;
        } finally {
            clearTransientChunkMemo();
        }
    }

    private void evaluateAmbientInto(double px, double py, double pz, int bx, int bz, double shelter,
                                     int envVer, OwnerTerrainCache ownerCache, double[] out5) {
        double rain = snapValid ? snapRain : level.getRainLevel(1f);
        boolean needHumidity = rain > 0.005;
        double groundY, canopyTopY, meanGroundY, gradX, gradZ, waterGradX, waterGradZ, openWater, temp, localHumidity;

        boolean halfInt = (px == bx + 0.5 && pz == bz + 0.5);

        if (ownerCache != null && halfInt) {
            if (ownerCache.valid && ownerCache.clearGen == cacheClearGen
                    && ownerCache.bx == bx && ownerCache.bz == bz
                    && ownerCache.envVer == envVer
                    && frames - ownerCache.minStamp < GRID_TTL
                    && (!needHumidity || ownerCache.hasHumidity)) {
                crownTerrainHits++;
                groundY = ownerCache.groundY;
                canopyTopY = ownerCache.canopyTopY;
                meanGroundY = ownerCache.meanGroundY;
                gradX = ownerCache.gradX;
                gradZ = ownerCache.gradZ;
                waterGradX = ownerCache.waterGradX;
                waterGradZ = ownerCache.waterGradZ;
                openWater = ownerCache.openWater;
                temp = ownerCache.temp;
                localHumidity = ownerCache.humidity;
            } else {
                crownTerrainMisses++;
                if (!ownerCache.valid || ownerCache.clearGen != cacheClearGen) crownMissNewOwner++;
                else if (ownerCache.bx != bx || ownerCache.bz != bz) crownMissPosChanged++;
                else if (ownerCache.envVer != envVer) crownMissEnvChanged++;
                else if (frames - ownerCache.minStamp >= GRID_TTL) crownMissExpired++;
                else if (needHumidity && !ownerCache.hasHumidity) crownMissFirstHum++;

                computeTerrainSummary(px, pz, bx, bz, needHumidity, summaryScratch);
                groundY = ownerCache.groundY = summaryScratch[0];
                canopyTopY = ownerCache.canopyTopY = summaryScratch[1];
                meanGroundY = ownerCache.meanGroundY = summaryScratch[2];
                gradX = ownerCache.gradX = summaryScratch[3];
                gradZ = ownerCache.gradZ = summaryScratch[4];
                waterGradX = ownerCache.waterGradX = summaryScratch[5];
                waterGradZ = ownerCache.waterGradZ = summaryScratch[6];
                openWater = ownerCache.openWater = summaryScratch[7];
                temp = ownerCache.temp = summaryScratch[8];
                localHumidity = ownerCache.humidity = summaryScratch[9];
                ownerCache.bx = bx;
                ownerCache.bz = bz;
                ownerCache.envVer = envVer;
                ownerCache.minStamp = summaryMinStamp;
                ownerCache.clearGen = cacheClearGen;
                ownerCache.hasHumidity = needHumidity;
                ownerCache.valid = true;
            }
        } else if (halfInt) {
            long xzKey = packGridKey(bx, bz);
            int slot = (int) GradientNoise.mix(xzKey) & AMB_MASK;
            if (ambKeys[slot] == xzKey && ambEnvVer[slot] == envVer
                    && frames - ambMinStamp[slot] < GRID_TTL
                    && (!needHumidity || ambHasHum[slot])) {
                ambient2DHits++;
                groundY = ambGround[slot];
                canopyTopY = ambCanopy[slot];
                meanGroundY = ambMeanGround[slot];
                gradX = ambGradX[slot];
                gradZ = ambGradZ[slot];
                waterGradX = ambWaterGradX[slot];
                waterGradZ = ambWaterGradZ[slot];
                openWater = ambOpenWater[slot];
                temp = ambTemp[slot];
                localHumidity = ambHumidity[slot];
            } else {
                ambient2DMisses++;
                computeTerrainSummary(px, pz, bx, bz, needHumidity, summaryScratch);
                groundY = ambGround[slot] = summaryScratch[0];
                canopyTopY = ambCanopy[slot] = summaryScratch[1];
                meanGroundY = ambMeanGround[slot] = summaryScratch[2];
                gradX = ambGradX[slot] = summaryScratch[3];
                gradZ = ambGradZ[slot] = summaryScratch[4];
                waterGradX = ambWaterGradX[slot] = summaryScratch[5];
                waterGradZ = ambWaterGradZ[slot] = summaryScratch[6];
                openWater = ambOpenWater[slot] = summaryScratch[7];
                temp = ambTemp[slot] = summaryScratch[8];
                localHumidity = ambHumidity[slot] = summaryScratch[9];
                ambKeys[slot] = xzKey;
                ambEnvVer[slot] = envVer;
                ambMinStamp[slot] = summaryMinStamp;
                ambHasHum[slot] = needHumidity;
            }
        } else {
            computeTerrainSummary(px, pz, bx, bz, needHumidity, summaryScratch);
            groundY = summaryScratch[0];
            canopyTopY = summaryScratch[1];
            meanGroundY = summaryScratch[2];
            gradX = summaryScratch[3];
            gradZ = summaryScratch[4];
            waterGradX = summaryScratch[5];
            waterGradZ = summaryScratch[6];
            openWater = summaryScratch[7];
            temp = summaryScratch[8];
            localHumidity = summaryScratch[9];
        }

        double thunder = snapValid ? snapThunder : level.getThunderLevel(1f);
        double preGust = Double.NaN;
        double squallBoost = 0.0;
        if (needHumidity) {
            preGust = wind.gustAt(phase, px, pz);
            squallBoost = rainSpectrum.evaluate(phase, px, pz, rain, thunder, localHumidity, preGust).windBoost();
        }
        double daySine, diurnal;
        if (snapValid) {
            daySine = snapDaySine;
            diurnal = snapDiurnal;
        } else {
            long rawClock = level.getOverworldClockTime();
            daySine = Math.sin(Math.TAU * Math.floorMod(rawClock, 24_000L) / 24_000.0);
            diurnal = 0.88 + 0.22 * WindField.smooth(-0.45, 0.60, daySine);
        }
        wind.local3DIntoPrecomputed(phase, synopticAngle, synopticSpeed, daySine, diurnal,
                px, py, pz, groundY, meanGroundY, gradX, gradZ,
                canopyTopY, waterGradX, waterGradZ, openWater, temp,
                rain, thunder, squallBoost, shelter, preGust, out5);
    }

    static double slopeGradient(boolean plusValid, double hPlus, boolean minusValid, double hMinus,
                                boolean centerValid, double hCenter) {
        if (plusValid && minusValid) return (hPlus - hMinus) / 32.0;
        if (plusValid && centerValid) return (hPlus - hCenter) / 16.0;
        if (minusValid && centerValid) return (hCenter - hMinus) / 16.0;
        return 0.0;
    }

    static double waterContrast(boolean plusValid, double wPlus, boolean minusValid, double wMinus,
                                boolean centerValid, double wCenter) {
        if (plusValid && minusValid) return (wPlus - wMinus) * 0.5;
        if (plusValid && centerValid) return (wPlus - wCenter) * 0.5;
        if (minusValid && centerValid) return (wCenter - wMinus) * 0.5;
        return 0.0;
    }

    private static long packGridKey(int gx, int gz) {
        return ((long) gx << 32) ^ (gz & 0xFFFFFFFFL);
    }

    private double computeUpwindShelter(int x, int y, int z) {
        int selfCx = x >> 4, selfCz = z >> 4;
        LevelChunk selfChunk = level.getChunkSource().getChunk(selfCx, selfCz, ChunkStatus.FULL, false);
        if (selfChunk == null) return 0.0;
        int minY = selfChunk.getMinY(), maxY = selfChunk.getMaxY();
        int secCount = selfChunk.getSectionsCount();
        boolean roofAbove = y < selfChunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
        boolean solidRoof = false;
        int leaves = 0;

        if (roofAbove) {
            int lx = x & 15, lz = z & 15;
            int curSecIdx = -1;
            LevelChunkSection curSec = null;
            boolean curAir = true;
            for (int i = 1; i <= 10; i++) {
                int py = y + i;
                if (py > maxY) break;
                if (py < minY) continue;
                int secIdx = selfChunk.getSectionIndex(py);
                if (secIdx != curSecIdx) {
                    curSecIdx = secIdx;
                    curSec = (secIdx >= 0 && secIdx < secCount) ? selfChunk.getSection(secIdx) : null;
                    curAir = (curSec == null || curSec.hasOnlyAir());
                }
                if (curAir) {
                    // Fast-skip consecutive air blocks inside a guaranteed empty section
                    int nextSecY = ((py >> 4) + 1) << 4;
                    i = nextSecY - y - 1;
                    continue;
                }
                BlockState st = curSec.getBlockState(lx, py & 15, lz);
                if (st.isAir()) continue;
                if (st.is(BlockTags.LEAVES)) {
                    leaves++;
                } else if (st.getBlock() instanceof DynamicBranchBlock) {
                    // Exact full-block equivalence: DynamicBranchBlock fills 16x16x16 iff radius == 8 (roots max 6)
                    if (DynamicBranchBlock.radius(st) == 8) {
                        solidRoof = true;
                        break;
                    }
                } else if (st.isCollisionShapeFullBlock(level, cursor.set(x, py, z))) {
                    solidRoof = true;
                    break;
                }
            }
        }

        // Upwind horizontal ray (1..9 blocks) using precomputed per-tick integer offsets & direct section reads
        boolean solidWall = false;
        int wallDist = 10;
        if (y >= minY && y <= maxY) {
            int ySecIdx = selfChunk.getSectionIndex(y);
            int ly = y & 15;
            int hCx = selfCx, hCz = selfCz;
            LevelChunk hChunk = selfChunk;
            LevelChunkSection hSec = (ySecIdx >= 0 && ySecIdx < secCount) ? selfChunk.getSection(ySecIdx) : null;
            boolean hAir = (hSec == null || hSec.hasOnlyAir());
            for (int i = 1; i <= SHELTER_RAY_REACH; i++) {
                int ax = x + shelterRayDx[i], az = z + shelterRayDz[i];
                int cx = ax >> 4, cz = az >> 4;
                if (cx != hCx || cz != hCz) {
                    hChunk = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
                    hCx = cx;
                    hCz = cz;
                    if (hChunk == null) {
                        hSec = null;
                        hAir = true;
                        break;
                    }
                    hSec = (ySecIdx >= 0 && ySecIdx < hChunk.getSectionsCount()) ? hChunk.getSection(ySecIdx) : null;
                    hAir = (hSec == null || hSec.hasOnlyAir());
                }
                if (hChunk == null) break;
                if (hAir) continue;
                BlockState st = hSec.getBlockState(ax & 15, ly, az & 15);
                if (st.isAir()) continue;
                if (st.is(BlockTags.LEAVES)) {
                    leaves++;
                } else if (st.getBlock() instanceof DynamicBranchBlock) {
                    int r = DynamicBranchBlock.radius(st);
                    if (r >= 6) {
                        solidWall = true;
                        wallDist = i;
                        break;
                    } else if (r >= 3) {
                        leaves++;
                    }
                } else if (st.isCollisionShapeFullBlock(level, cursor.set(ax, y, az))) {
                    solidWall = true;
                    wallDist = i;
                    break;
                }
            }
        }

        // Sealed indoor room check (solid roof + upwind wall)
        if (solidRoof && solidWall) return 0.0;
        // Open porch / deep cave check: if solid roof and walls on downwind side too -> sealed
        if (solidRoof) {
            int bx = x + shelterBackDx, bz = z + shelterBackDz;
            int bcx = bx >> 4, bcz = bz >> 4;
            LevelChunk bch = (bcx == selfCx && bcz == selfCz) ? selfChunk
                    : level.getChunkSource().getChunk(bcx, bcz, ChunkStatus.FULL, false);
            if (bch != null) {
                BlockState bst = bch.getBlockState(cursor.set(bx, y, bz));
                if (isFullBlockFast(level, cursor, bst)) {
                    return 0.0;
                }
            }
            return 0.25;
        }
        double factor = 1.0;
        if (solidWall) {
            // Leeward wake shelter behind a wall/trunk: stronger right behind the wall, recovers by 9 blocks
            factor *= 0.14 + 0.56 * WindField.smooth(1.0, 9.0, wallDist);
        }
        if (leaves > 0) {
            factor *= Math.clamp(Math.pow(0.80, leaves), 0.24, 0.90);
        }
        return factor;
    }

    private void applyObstacleDeflection(double px, double py, double pz,
                                         double ux, double uy, double uz, double horiz, double[] out3) {
        double dirX = ux / horiz, dirZ = uz / horiz;
        int by = Mth.floor(py);

        // Probe 1 and 2 blocks downwind along horizontal wind direction
        for (int step = 1; step <= 2; step++) {
            double probeX = px + dirX * (step * 0.95);
            double probeZ = pz + dirZ * (step * 0.95);
            int ox = Mth.floor(probeX), oz = Mth.floor(probeZ);
            LevelChunk ch = level.getChunkSource().getChunk(ox >> 4, oz >> 4, ChunkStatus.FULL, false);
            if (ch == null) break;
            BlockState st = ch.getBlockState(cursor.set(ox, by, oz));
            double perm = blockPermeability(st, ox, by, oz);
            double blockage = 1.0 - perm;
            if (blockage <= 0.15) continue;

            double halfSize = blockHalfSize(st);
            double cx = ox + 0.5, cz = oz + 0.5;
            double toX = cx - px, toZ = cz - pz;
            double dist = Math.hypot(toX, toZ);
            if (dist < 1e-4) {
                toX = dirX;
                toZ = dirZ;
                dist = halfSize;
            }
            double obsNx = toX / dist, obsNz = toZ / dist;

            // Probe left/right clearance & lateral offset along incoming flow's left perpendicular (-dirZ, dirX)
            double windLeftX = -dirZ, windLeftZ = dirX;
            double leftOpen = probePermeability(ox + (int) Math.round(windLeftX), by, oz + (int) Math.round(windLeftZ));
            double rightOpen = probePermeability(ox - (int) Math.round(windLeftX), by, oz - (int) Math.round(windLeftZ));
            double upOpen = probePermeability(ox, by + 1, oz);

            // Sub-block lateral position relative to obstacle center along flow left perpendicular
            double lateralOffset = (px - cx) * windLeftX + (pz - cz) * windLeftZ;
            ObstacleDeflection.deflect(ux, uy, uz, obsNx, obsNz, blockage, dist, halfSize,
                    leftOpen, rightOpen, upOpen, lateralOffset, out3);
            return;
        }
        out3[0] = ux;
        out3[1] = uy;
        out3[2] = uz;
    }

    private double probePermeability(int x, int y, int z) {
        LevelChunk ch = level.getChunkSource().getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false);
        if (ch == null) return 0.5;
        return blockPermeability(ch.getBlockState(cursor.set(x, y, z)), x, y, z);
    }

    private double blockPermeability(BlockState st, int x, int y, int z) {
        if (st.isAir() || st.canBeReplaced()) return ObstacleDeflection.AIR_PERMEABILITY;
        if (st.getBlock() instanceof DynamicBranchBlock) {
            return ObstacleDeflection.permeabilityForBranchRadius(DynamicBranchBlock.radius(st));
        }
        if (st.is(BlockTags.LEAVES)) return ObstacleDeflection.LEAVES_PERMEABILITY;
        if (st.is(BlockTags.FENCES) || st.is(BlockTags.WALLS) || st.is(BlockTags.FENCE_GATES)) {
            return ObstacleDeflection.FENCE_PERMEABILITY;
        }
        if (st.isCollisionShapeFullBlock(level, cursor.set(x, y, z))) {
            return ObstacleDeflection.SOLID_PERMEABILITY;
        }
        return 0.28;
    }

    private static double blockHalfSize(BlockState st) {
        if (st.getBlock() instanceof DynamicBranchBlock) {
            return ObstacleDeflection.halfSizeForBranchRadius(DynamicBranchBlock.radius(st));
        }
        if (st.is(BlockTags.FENCES) || st.is(BlockTags.WALLS)) return 0.25;
        return 0.5;
    }

    static void clearCaches() {
        if (current != null) {
            current.chunkTerrain.clear();
            Arrays.fill(current.ambMinStamp, -1000);
            Arrays.fill(current.flowStamp, -1000);
            current.cacheClearGen++;
            if (++current.shelterEpoch == 0) current.shelterEpoch = 1;
            current.snapValid = false;
            current.snapCamValid = false;
        }
    }
}
