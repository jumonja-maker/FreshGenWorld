package dev.freshgenerator.client;

import dev.freshgenerator.client.ChunkCanopyIndex.BlockLookup;
import dev.freshgenerator.client.ChunkCanopyIndex.Entry;
import dev.freshgenerator.client.CrownWearTracker.ChunkContribution;
import dev.freshgenerator.client.CrownWearTracker.OwnerKey;
import dev.freshgenerator.core.climate.CrownSheddingModel;
import dev.freshgenerator.core.climate.WorldPrecipitationTracker;
import dev.freshgenerator.core.tree.TreeSpecies;
import dev.freshgenerator.tree.DynamicBranchBlock;
import dev.freshgenerator.tree.DynamicRootySoilBlock;
import dev.freshgenerator.tree.TreeBlocks;
import dev.freshgenerator.tree.TreeTestFixture;
import dev.freshgenerator.tree.WoodFamily;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies Plan 2.1 Steps 3a, 3b, and 4 on client-side modules:
 * leaning-trunk & border root traversal (47/48, -1/0), dual-trunk Voronoi splitting,
 * understory & roofed-crown detection, two-tier CrownWearTracker (4,097 active owners with zero
 * thrashing, exact chunk load/unload conservation, flowering azalea 2 independent channels),
 * LongRangeCanopyMemory TTL + negative deforested records, and surfaceGrip ordering.
 */
class Plan21CrownOwnershipAndMemoryTest {
    @BeforeAll
    static void setup() {
        TreeTestFixture.initBlocks();
    }

    private static final class SyntheticWorld implements BlockLookup {
        final Map<Long, BlockState> blocks = new HashMap<>();
        final Set<Long> loadedChunks = new HashSet<>();

        void loadChunk(int cx, int cz) { loadedChunks.add(ChunkPos.pack(cx, cz)); }

        void set(int x, int y, int z, BlockState st) {
            blocks.put(BlockPos.asLong(x, y, z), st);
            loadChunk(x >> 4, z >> 4);
        }

        void linkBranches(BlockPos a, BlockPos b, int radius) {
            int dx = b.getX() - a.getX(), dy = b.getY() - a.getY(), dz = b.getZ() - a.getZ();
            Direction d = null;
            for (Direction cand : Direction.values()) {
                if (cand.getStepX() == dx && cand.getStepY() == dy && cand.getStepZ() == dz) { d = cand; break; }
            }
            assertNotNull(d);
            BlockState sa = blocks.getOrDefault(a.asLong(), TreeBlocks.branch(WoodFamily.OAK, false).defaultBlockState()
                    .setValue(DynamicBranchBlock.RADIUS, radius));
            BlockState sb = blocks.getOrDefault(b.asLong(), TreeBlocks.branch(WoodFamily.OAK, false).defaultBlockState()
                    .setValue(DynamicBranchBlock.RADIUS, radius));
            set(a.getX(), a.getY(), a.getZ(), sa.setValue(DynamicBranchBlock.connection(d), true));
            set(b.getX(), b.getY(), b.getZ(), sb.setValue(DynamicBranchBlock.connection(d.getOpposite()), true));
        }

        @Override public boolean isChunkLoaded(int cx, int cz) { return loadedChunks.contains(ChunkPos.pack(cx, cz)); }

        @Override public BlockState getBlockState(int x, int y, int z) {
            if (!isChunkLoaded(x >> 4, z >> 4)) return Blocks.AIR.defaultBlockState();
            return blocks.getOrDefault(BlockPos.asLong(x, y, z), Blocks.AIR.defaultBlockState());
        }

        @Override public int getMinY() { return -64; }
        @Override public int getMaxY() { return 319; }

        @Override public int getMotionBlockingHeight(int x, int z) {
            int top = -65;
            for (var e : blocks.entrySet()) {
                long k = e.getKey();
                if (BlockPos.getX(k) == x && BlockPos.getZ(k) == z && !e.getValue().isAir()) {
                    top = Math.max(top, BlockPos.getY(k));
                }
            }
            return top;
        }

        @Override public int getMotionBlockingNoLeavesHeight(int x, int z) {
            int top = 64;
            for (var e : blocks.entrySet()) {
                long k = e.getKey();
                if (BlockPos.getX(k) == x && BlockPos.getZ(k) == z
                        && !e.getValue().isAir() && !(e.getValue().getBlock() instanceof LeavesBlock)) {
                    top = Math.max(top, BlockPos.getY(k));
                }
            }
            return top;
        }
    }

    @Test void leaningDynamicTrunkAcrossBorders47_48AndNeg1_0ResolvesToSameRoot() {
        for (int borderX : new int[]{48, 0}) {
            SyntheticWorld w = new SyntheticWorld();
            int rootX = borderX - 2; // chunk 2 (x=46) or chunk -1 (x=-2)
            BlockState rootState = DynamicRootySoilBlock.stateFor(Blocks.GRASS_BLOCK.defaultBlockState(), TreeSpecies.OAK, 14);
            w.set(rootX, 64, 5, rootState);
            // Leaning branch chain climbing from (rootX, 65) across borderX into (borderX + 1, 70)
            w.linkBranches(new BlockPos(rootX, 65, 5), new BlockPos(rootX, 66, 5), 6);
            w.linkBranches(new BlockPos(rootX, 66, 5), new BlockPos(rootX + 1, 66, 5), 5);
            w.linkBranches(new BlockPos(rootX + 1, 66, 5), new BlockPos(rootX + 1, 67, 5), 5);
            w.linkBranches(new BlockPos(rootX + 1, 67, 5), new BlockPos(borderX, 67, 5), 4);
            w.linkBranches(new BlockPos(borderX, 67, 5), new BlockPos(borderX, 68, 5), 4);
            w.linkBranches(new BlockPos(borderX, 68, 5), new BlockPos(borderX + 1, 68, 5), 3);

            BlockState leaf = Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 2);
            for (int x = rootX; x <= borderX + 2; x++) {
                w.set(x, 69, 5, leaf);
            }
            int cxLeft = (borderX - 1) >> 4;
            int cxRight = borderX >> 4;
            Entry eLeft = ChunkCanopyIndex.buildPure(w, cxLeft, 0, 100L);
            Entry eRight = ChunkCanopyIndex.buildPure(w, cxRight, 0, 100L);

            assertEquals(1, eLeft.clusters.length);
            assertEquals(1, eRight.clusters.length);
            assertEquals(eLeft.clusters[0].key, eRight.clusters[0].key,
                    "Leaning tree crossing border " + (borderX - 1) + "/" + borderX + " must resolve to identical OwnerKey");
            assertEquals(OwnerKey.KIND_ROOT_TREE, eLeft.clusters[0].key.kind());
            assertEquals(rootX, eLeft.clusters[0].key.x());
            assertEquals(64, eLeft.clusters[0].key.y());
            assertEquals(14, eLeft.clusters[0].stage);
        }
    }

    @Test void twoTouchingOaksSplitByDistinctRootsAndUnderstoryAndRoofedTreesWork() {
        SyntheticWorld w = new SyntheticWorld();
        BlockState oakRoot = DynamicRootySoilBlock.stateFor(Blocks.GRASS_BLOCK.defaultBlockState(), TreeSpecies.OAK, 15);
        // Oak A at x=3, z=5; Oak B at x=11, z=5
        w.set(3, 64, 5, oakRoot);
        w.linkBranches(new BlockPos(3, 65, 5), new BlockPos(3, 66, 5), 6);
        w.linkBranches(new BlockPos(3, 66, 5), new BlockPos(3, 67, 5), 5);
        w.set(11, 64, 5, oakRoot);
        w.linkBranches(new BlockPos(11, 65, 5), new BlockPos(11, 66, 5), 6);
        w.linkBranches(new BlockPos(11, 66, 5), new BlockPos(11, 67, 5), 5);

        // Continuous touching leaf bridge from x=2 to x=12
        BlockState oakLeaf = Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 3);
        for (int x = 2; x <= 12; x++) {
            w.set(x, 68, 5, oakLeaf);
        }
        // Understory azalea separated by 4 air blocks below Oak A (y=63? place at y=74 above or oak at 75 -> use y=60/75!)
        // Place distinct understory cluster at x=3..4, z=10 (top oak at y=78, understory birch at y=70, gap=7 air blocks)
        w.set(3, 78, 10, oakLeaf);
        w.set(4, 78, 10, oakLeaf);
        BlockState birchLeaf = Blocks.BIRCH_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 2);
        w.set(3, 70, 10, birchLeaf);
        w.set(4, 70, 10, birchLeaf);

        // Roofed oak at x=13, z=12 (stone roof at y=75 over oak leaf at y=71)
        w.set(13, 75, 12, Blocks.STONE.defaultBlockState());
        w.set(13, 71, 12, oakLeaf);

        Entry e = ChunkCanopyIndex.buildPure(w, 0, 0, 100L);
        var clusterA = e.clusterAtLocal(3, 5);
        var clusterB = e.clusterAtLocal(11, 5);
        assertNotNull(clusterA);
        assertNotNull(clusterB);
        assertNotEquals(clusterA.key, clusterB.key, "Two touching oaks must split into two distinct OwnerKeys");
        assertEquals(3, clusterA.key.x());
        assertEquals(11, clusterB.key.x());

        // Check understory cluster detected with skyExposure == 0.35 AND mapped on underClusterAtLocal/underTopYAtLocal
        boolean foundUnderstory = false;
        for (var c : e.clusters) {
            if (c.understory && c.profile == LeafVisualProfile.BIRCH) {
                foundUnderstory = true;
                assertEquals(WorldPrecipitationTracker.UNDERSTORY_SKY_EXPOSURE, c.skyExposure, 1e-4);
            }
        }
        assertTrue(foundUnderstory, "Understory canopy separated by >=3 air blocks must be detected");
        var underCol = e.underClusterAtLocal(3, 10);
        assertNotNull(underCol, "Two-tier column must expose understory cluster directly");
        assertEquals(LeafVisualProfile.BIRCH, underCol.profile);
        assertEquals(70, e.underTopYAtLocal(3, 10));
        assertNull(e.underClusterAtLocal(3, 5), "Single-tier column must have null understory cluster");
        assertEquals(Integer.MIN_VALUE, e.underTopYAtLocal(3, 5));

        // Check roofed oak has skyExposure == 0.0
        var roofed = e.clusterAtLocal(13, 12);
        assertNotNull(roofed);
        assertEquals(0.0f, roofed.skyExposure, 1e-5f);

        // Check Entry.removeAt keeps colCluster and liveCount synced
        int before = e.count;
        int idxToRemove = -1;
        for (int i = 0; i < e.count; i++) {
            int p = e.xz[i] & 0xFF;
            if ((p >>> 4) == 13 && (p & 15) == 12) { idxToRemove = i; break; }
        }
        assertTrue(idxToRemove >= 0);
        e.removeAt(idxToRemove);
        assertEquals(before - 1, e.count);
        assertNull(e.clusterAtLocal(13, 12));
        assertEquals(0, roofed.liveCount);
    }

    @Test void crownWearTrackerNoThrashingAt4097OwnersExactConservationAndTwoAzaleaChannels() {
        CrownWearTracker tracker = new CrownWearTracker(42L);
        WorldPrecipitationTracker precip = new WorldPrecipitationTracker();
        precip.step(1L, 0.0, 4.0, 0.5);

        // 1. 4,097 active owners -> ZERO active evictions, ZERO re-initializations!
        for (int i = 0; i < 4097; i++) {
            OwnerKey key = new OwnerKey(OwnerKey.KIND_ROOT_TREE, i * 8, (short) 64, 0, (byte) LeafVisualProfile.OAK.ordinal());
            long ck = ChunkPos.pack(i, 0);
            tracker.updateChunk(ck, List.of(contrib(key, LeafVisualProfile.OAK, 16, 0, i * 8, 72, 0)),
                    1L, 0.0, false, 4.0, 0, 0);
        }
        assertEquals(4097, tracker.activeCount());
        assertEquals(0, tracker.activeEvictions());
        assertEquals(4097, tracker.initCount());
        // Read-only visual queries across all 4,097 owners never evict or re-initialize
        for (int i = 0; i < 4097; i++) {
            OwnerKey key = new OwnerKey(OwnerKey.KIND_ROOT_TREE, i * 8, (short) 64, 0, (byte) LeafVisualProfile.OAK.ordinal());
            tracker.peekVisibleRate(key, false);
        }
        assertEquals(4097, tracker.activeCount());
        assertEquals(4097, tracker.initCount());

        // 2. Exact conservation across load -> squall -> partial/full unload -> reload in reversed order
        CrownWearTracker t2 = new CrownWearTracker(777L);
        OwnerKey oakKey = new OwnerKey(OwnerKey.KIND_ROOT_TREE, 0, (short) 64, 0, (byte) LeafVisualProfile.OAK.ordinal());
        long cA = ChunkPos.pack(0, 0), cB = ChunkPos.pack(1, 0);
        t2.updateChunk(cA, List.of(contrib(oakKey, LeafVisualProfile.OAK, 10, 0, 0, 72, 0)), 1L, 0.0, false, 4.0, 0, 0);
        t2.updateChunk(cB, List.of(contrib(oakKey, LeafVisualProfile.OAK, 10, 0, 16, 72, 0)), 1L, 0.0, false, 4.0, 0, 0);
        // Run 400 ticks of squall (20 updates of 20 ticks each)
        for (long tick = 2L; tick <= 401L; tick++) {
            t2.tickStep(tick, 6000L, 0.0, false, precip, 7.0, (x, y, z, out7) -> {
                out7[0] = 7.0; out7[1] = 0; out7[2] = 0; out7[3] = 7.0; out7[4] = 0.2; out7[5] = 1.0; out7[6] = 0.0;
                return true;
            });
        }
        double wornUnits = t2.peekState(oakKey).primary.looseUnits;
        double wornWear = t2.peekState(oakKey).primary.wear;
        assertTrue(wornWear > 0.05 && wornUnits < CrownSheddingModel.eqUnits(
                CrownSheddingModel.SpeciesWearProfile.OAK, 20,
                CrownSheddingModel.readiness(777L, oakKey.stableHash(), 401L, 12)));

        // Unload B then A, then reload B then A at the SAME simTick (401) -> exact 0.000 conservation!
        t2.unloadChunk(cB, 401L);
        assertEquals(wornUnits * 0.5, t2.peekState(oakKey).primary.looseUnits, 1e-9);
        t2.unloadChunk(cA, 401L);
        assertNull(t2.peekState(oakKey));
        assertEquals(1, t2.dormantCount());

        t2.updateChunk(cB, List.of(contrib(oakKey, LeafVisualProfile.OAK, 10, 0, 16, 72, 0)), 401L, 0.0, false, 4.0, 0, 0);
        t2.updateChunk(cA, List.of(contrib(oakKey, LeafVisualProfile.OAK, 10, 0, 0, 72, 0)), 401L, 0.0, false, 4.0, 0, 0);
        assertEquals(wornUnits, t2.peekState(oakKey).primary.looseUnits, 1e-9, "Unload/reload must conserve exact looseUnits");
        assertEquals(wornWear, t2.peekState(oakKey).primary.wear, 1e-9);

        // Loading a brand-new 3rd neighbor chunk C must NOT rejuvenate worn tree (r & wear stay identical!)
        double ratioBefore = t2.peekState(oakKey).primary.looseUnits / 20.0;
        t2.updateChunk(ChunkPos.pack(0, 1), List.of(contrib(oakKey, LeafVisualProfile.OAK, 10, 0, 0, 72, 16)), 401L, 0.0, false, 4.0, 0, 0);
        assertEquals(ratioBefore, t2.peekState(oakKey).primary.looseUnits / 30.0, 1e-9, "Neighbor load must not rejuvenate tree");
        assertEquals(wornWear, t2.peekState(oakKey).primary.wear, 1e-9);

        // 3. Flowering azalea: two strictly independent channels (nighttime petal shedding leaves leaf history identical to plain azalea!)
        CrownWearTracker azTracker = new CrownWearTracker(999L);
        OwnerKey flwKey = new OwnerKey(OwnerKey.KIND_ROOT_TREE, 10, (short) 64, 10, (byte) LeafVisualProfile.AZALEA.ordinal());
        OwnerKey plainKey = new OwnerKey(OwnerKey.KIND_ROOT_TREE, 10, (short) 64, 10, (byte) LeafVisualProfile.AZALEA.ordinal());
        CrownWearTracker plainTracker = new CrownWearTracker(999L);

        azTracker.updateChunk(ChunkPos.pack(0, 0), List.of(contrib(flwKey, LeafVisualProfile.FLOWERING_AZALEA, 20, 10, 10, 70, 10)),
                1L, 0.0, false, 2.0, 0, 0);
        plainTracker.updateChunk(ChunkPos.pack(0, 0), List.of(contrib(plainKey, LeafVisualProfile.AZALEA, 20, 0, 10, 70, 10)),
                1L, 0.0, false, 2.0, 0, 0);

        // Gentle nocturnal breeze (uEff = 2.0): strips AZALEA_PETAL (baseCrit 1.05), leaves AZALEA leaf (baseCrit 2.95) untouched!
        for (long tick = 2L; tick <= 601L; tick++) {
            CrownWearTracker.PhysicalSampler breeze = (x, y, z, out7) -> {
                out7[0] = 2.0; out7[1] = 0; out7[2] = 0; out7[3] = 2.0; out7[4] = 0.0; out7[5] = 1.0; out7[6] = 0.0;
                return true;
            };
            azTracker.tickStep(tick, 18_000L, 0.0, false, precip, 2.0, breeze);
            plainTracker.tickStep(tick, 18_000L, 0.0, false, precip, 2.0, breeze);
        }
        var flwSt = azTracker.peekState(flwKey);
        var plainSt = plainTracker.peekState(plainKey);
        assertTrue(flwSt.petal.wear > 0.05, "Nocturnal breeze must wear petal channel independently");
        assertEquals(plainSt.primary.looseUnits, flwSt.primary.looseUnits, 1e-12,
                "Petal shedding must NOT deplete flowering azalea's independent leaf pool!");
        assertEquals(plainSt.primary.wear, flwSt.primary.wear, 1e-12);
    }

    private static ChunkContribution contrib(OwnerKey key, LeafVisualProfile prof, int area, int flw, int x, int y, int z) {
        return new ChunkContribution(key, prof, area, flw, 12, x, y, z, 4.0f, 0f, area, 0f, 0f, 1.0f, 0.0f);
    }

    @Test void longRangeMemoryNegativeRecordsBeatNeighborsAndTtlDoesNotExtendOnRead() {
        LongRangeCanopyMemory mem = new LongRangeCanopyMemory();
        // Forest in chunk (10, 0) and neighbors (9, 0), (11, 0)
        mem.record(9, 0, LeafVisualProfile.BIRCH, 0xff80a755, null, 0, 1.0f, 0.6f, 80, 100L);
        mem.record(10, 0, LeafVisualProfile.BIRCH, 0xff80a755, null, 0, 1.0f, 0.6f, 80, 100L);
        mem.record(11, 0, LeafVisualProfile.BIRCH, 0xff80a755, null, 0, 1.0f, 0.6f, 80, 100L);
        assertNotNull(mem.lookupNear(160, 0, 150L));

        // Player deforests chunk (10, 0) -> negative record MUST block 3x3 neighbor fallback!
        mem.record(10, 0, null, 0, null, 0, 0f, 0f, 64, 200L);
        assertTrue(mem.isConfirmedEmpty(160, 0, 250L));
        assertNull(mem.lookupNear(160, 0, 250L), "Negative record on exact chunk must override 3x3 neighbor forest");

        // Freshness decays between 18,000 and 36,000 ticks; reads never extend recordedSimTick!
        var neighbor = mem.lookupNear(144, 0, 100L + 18_000L);
        assertNotNull(neighbor);
        assertEquals(1.0, neighbor.freshness(100L + 18_000L), 1e-9);
        assertEquals(0.5, neighbor.freshness(100L + 27_000L), 1e-9);
        // Repeated read at 27,000 must not prevent expiration at 36,000!
        assertNotNull(mem.lookupNear(144, 0, 100L + 27_000L));
        assertNull(mem.lookupNear(144, 0, 100L + 36_000L));

        // Bounded LRU cap <= 6,144
        LongRangeCanopyMemory lru = new LongRangeCanopyMemory();
        for (int i = 0; i < 6500; i++) {
            lru.record(i, 0, LeafVisualProfile.OAK, 0xff489624, null, 0, 1.0f, 0.5f, 75, i);
        }
        assertEquals(LongRangeCanopyMemory.MAX_CHUNKS, lru.size());
    }

    @Test void terrainGridHelpersAndSurfaceGripOrdering() {
        // Coastal waterContrast preserves full [-0.5, +0.5] scale
        assertEquals(0.5, ClientWindState.waterContrast(true, 1.0, true, 0.0, true, 0.5), 1e-12);
        assertEquals(0.5, ClientWindState.waterContrast(true, 1.0, false, 0.0, true, 0.0), 1e-12);
        assertEquals(0.0, ClientWindState.waterContrast(false, 1.0, false, 0.0, false, 0.0), 1e-12);

        // One-sided slopeGradient when a neighbor is unloaded
        assertEquals(0.5, ClientWindState.slopeGradient(true, 80.0, true, 64.0, true, 72.0), 1e-12);
        assertEquals(0.5, ClientWindState.slopeGradient(true, 80.0, false, 0.0, true, 72.0), 1e-12);

        // Surface grip hierarchy: ice < stone < grass < moss/podzol < mud/roots
        double ice = AerodynamicLeafParticle.surfaceGrip(Blocks.ICE.defaultBlockState());
        double stone = AerodynamicLeafParticle.surfaceGrip(Blocks.STONE.defaultBlockState());
        double grass = AerodynamicLeafParticle.surfaceGrip(Blocks.GRASS_BLOCK.defaultBlockState());
        double moss = AerodynamicLeafParticle.surfaceGrip(Blocks.MOSS_BLOCK.defaultBlockState());
        double mud = AerodynamicLeafParticle.surfaceGrip(Blocks.MUD.defaultBlockState());
        assertTrue(ice < stone && stone < grass && grass < moss && moss < mud,
                "Expected ice < stone < grass < moss < mud, got " + ice + "," + stone + "," + grass + "," + moss + "," + mud);
    }

    @Test void primitiveRootWalkStartMemoAndRoofedEarlyExitMatchExactSemantics() {
        SyntheticWorld w = new SyntheticWorld();
        // Root at exact origin (0, 0, 0) -> tests 0L BlockPos key in fastutil LongOpenHashSet / Long2ObjectOpenHashMap!
        BlockState oakRoot = DynamicRootySoilBlock.stateFor(Blocks.GRASS_BLOCK.defaultBlockState(), TreeSpecies.OAK, 13);
        w.set(0, 0, 0, oakRoot);
        w.linkBranches(new BlockPos(0, 1, 0), new BlockPos(0, 2, 0), 6);
        w.linkBranches(new BlockPos(0, 2, 0), new BlockPos(0, 3, 0), 5);
        BlockState oakLeaf = Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 2);
        // 5 columns sharing the exact same starting branch (0, 3, 0) -> exercises startMemo hits!
        w.set(0, 4, 0, oakLeaf);
        w.set(1, 3, 0, oakLeaf);
        w.set(-1, 3, 0, oakLeaf);
        w.set(0, 3, 1, oakLeaf);
        w.set(0, 3, -1, oakLeaf);

        // 2-block thick roof (stone at y=75 and y=74, air at y=73..72, leaf at y=71) -> still detected!
        w.set(6, 75, 6, Blocks.STONE.defaultBlockState());
        w.set(6, 74, 6, Blocks.STONE.defaultBlockState());
        w.set(6, 71, 6, oakLeaf);

        // Solid terrain (3 solid blocks: y=75, 74, 73) over buried leaf at y=70 -> stops early, not treated as open roof
        w.set(10, 75, 10, Blocks.GRASS_BLOCK.defaultBlockState());
        w.set(10, 74, 10, Blocks.DIRT.defaultBlockState());
        w.set(10, 73, 10, Blocks.STONE.defaultBlockState());
        w.set(10, 70, 10, oakLeaf);

        ChunkCanopyIndex.BuildScratch reusable = new ChunkCanopyIndex.BuildScratch();
        Entry e1 = ChunkCanopyIndex.buildPure(w, 0, 0, 100L, reusable);
        Entry e2 = ChunkCanopyIndex.buildPure(w, 0, 0, 100L, new ChunkCanopyIndex.BuildScratch());
        assertTrue(reusable.rootMemoHits > 0, "Shared branch support must hit startMemo");

        var originCluster = e1.clusterAtLocal(0, 0);
        assertNotNull(originCluster);
        assertEquals(OwnerKey.KIND_ROOT_TREE, originCluster.key.kind());
        assertEquals(0, originCluster.key.x());
        assertEquals(0, originCluster.key.y());
        assertEquals(0, originCluster.key.z());
        assertEquals(13, originCluster.stage);

        // Reusable scratch must produce bit-identical results to fresh scratch
        assertEquals(e2.count, e1.count);
        assertEquals(e2.clusters.length, e1.clusters.length);
        assertEquals(e2.contributions, e1.contributions);

        // 2-block roof detected with skyExposure == 0; solid 3-block terrain stops early
        assertNotNull(e1.clusterAtLocal(6, 6));
        assertEquals(0.0f, e1.clusterAtLocal(6, 6).skyExposure, 1e-6f);
        assertNull(e1.clusterAtLocal(10, 10), "3-block solid terrain should not scan underground for surface leaves");
    }

    @Test void phaseBucketsStayInSyncAcrossTrimAndDryRainSkipIsBitExact() {
        // 1. Verify phase buckets stay strictly synchronized through outer parking, farthest-first swap evictions, and unloads
        CrownWearTracker tracker = new CrownWearTracker(1234L);
        WorldPrecipitationTracker precip = new WorldPrecipitationTracker();
        precip.step(1L, 0.0, 5.0, 0.5);

        // Load farthest-first so closer chunks genuinely displace farther ones into loadedParked
        int count = CrownWearTracker.MAX_ACTIVE_OWNERS + 120;
        for (int i = count - 1; i >= 0; i--) {
            OwnerKey key = new OwnerKey(OwnerKey.KIND_ROOT_TREE, i * 16, (short) 64, 0, (byte) LeafVisualProfile.OAK.ordinal());
            tracker.updateChunk(ChunkPos.pack(i, 0), List.of(contrib(key, LeafVisualProfile.OAK, 12, 0, i * 16, 72, 0)),
                    1L, 0.0, false, 5.0, 0, 0);
        }
        assertTrue(tracker.activeCount() <= CrownWearTracker.MAX_ACTIVE_OWNERS);
        assertEquals(tracker.activeCount(), tracker.bucketTotalCount(), "Phase buckets must stay exact after evictions");
        assertTrue(tracker.activeEvictions() > 0, "Closer chunks approaching a full tracker must evict farthest crowns");
        assertTrue(tracker.parkedCount() > 0, "Evicted loaded crowns must move into loadedParked (not dormantHistory)");
        assertEquals(0, tracker.dormantCount(), "Loaded evicted crowns must not pollute unloaded dormantHistory");

        // Unload 50 near chunks and verify bucket sync
        for (int i = 0; i < 50; i++) {
            tracker.unloadChunk(ChunkPos.pack(i, 0), 2L);
        }
        assertEquals(tracker.activeCount(), tracker.bucketTotalCount(), "Phase buckets must stay exact after unloads");

        // 2. Verify skipping liquidRainAtCrown when !worldRaining is 100% bit-exact with querying it
        CrownWearTracker tSkip = new CrownWearTracker(555L);
        CrownWearTracker tFull = new CrownWearTracker(555L);
        WorldPrecipitationTracker pDry = new WorldPrecipitationTracker();
        pDry.step(1L, 0.0, 6.0, 0.4);
        OwnerKey key = new OwnerKey(OwnerKey.KIND_ROOT_TREE, 8, (short) 64, 8, (byte) LeafVisualProfile.BIRCH.ordinal());
        tSkip.updateChunk(ChunkPos.pack(0, 0), List.of(contrib(key, LeafVisualProfile.BIRCH, 20, 0, 8, 72, 8)),
                1L, 0.75, false, 6.0, 0, 0);
        tFull.updateChunk(ChunkPos.pack(0, 0), List.of(contrib(key, LeafVisualProfile.BIRCH, 20, 0, 8, 72, 8)),
                1L, 0.75, false, 6.0, 0, 0);

        for (long tick = 2L; tick <= 201L; tick++) {
            tSkip.tickStep(tick, 6000L, 0.0, false, pDry, 6.0, new CrownWearTracker.PhysicalSampler() {
                @Override public boolean sample(int x, int y, int z, double[] out7) { return false; }
                @Override public boolean sampleOwner(CrownWearTracker.OwnerState st, boolean worldRaining, double[] out7) {
                    assertFalse(worldRaining);
                    out7[0] = 6.5; out7[1] = 0; out7[2] = 1.2; out7[3] = 6.6; out7[4] = 0.3; out7[5] = 0.9; out7[6] = 0.0;
                    return true;
                }
            });
            tFull.tickStep(tick, 6000L, 0.0, false, pDry, 6.0, (x, y, z, out7) -> {
                out7[0] = 6.5; out7[1] = 0; out7[2] = 1.2; out7[3] = 6.6; out7[4] = 0.3; out7[5] = 0.9; out7[6] = 1.0;
                return true;
            });
        }
        var s1 = tSkip.peekState(key);
        var s2 = tFull.peekState(key);
        assertEquals(Double.doubleToLongBits(s2.crownWet), Double.doubleToLongBits(s1.crownWet));
        assertEquals(Double.doubleToLongBits(s2.primary.looseUnits), Double.doubleToLongBits(s1.primary.looseUnits));
        assertEquals(Double.doubleToLongBits(s2.primary.wear), Double.doubleToLongBits(s1.primary.wear));
        assertEquals(Double.doubleToLongBits(s2.primary.visibleRate), Double.doubleToLongBits(s1.primary.visibleRate));
    }

    @Test void edgeSlopeCounterexamplePerChunkFlowIsolationAndBlockChangeFilter() {
        // 1. Exact Review_RU § 3.D counterexample: X=28 (gx=3) -> 96.0, X=36 (gx=4) -> unloaded (NaN), gx<=2 -> 64.0
        ClientWindState.ScalarCellLookup edgeLookup = (gx, gz) -> {
            if (gx >= 4) return Double.NaN;
            if (gx == 3) return 96.0;
            return 64.0;
        };
        double px = 16.5, pz = 4.0;
        double hCenter = ClientWindState.bilinearScalar(px, pz, edgeLookup);
        double hPlus = ClientWindState.bilinearScalar(px + 16.0, pz, edgeLookup);
        double hMinus = ClientWindState.bilinearScalar(px - 16.0, pz, edgeLookup);
        double gradX = ClientWindState.slopeGradient(!Double.isNaN(hPlus), hPlus, !Double.isNaN(hMinus), hMinus,
                !Double.isNaN(hCenter), hCenter);
        assertEquals(96.0, hPlus, 1e-12);
        assertEquals(64.0, hMinus, 1e-12);
        assertEquals(1.0, gradX, 1e-12, "Chunk-edge slope must equal exact 1.0 (not 0.4375!)");

        // 2. Per-chunk version isolation: distant updates at (50, 50) never invalidate (0, 0)!
        ClientWindState.ChunkVersionMap versions = new ClientWindState.ChunkVersionMap();
        assertEquals(1, versions.getEnv(0, 0));
        assertEquals(1, versions.getFlow(0, 0));

        versions.bumpEnvRadius(50, 50);
        assertEquals(1, versions.getEnv(0, 0), "Distant chunk env update must NOT invalidate chunk (0, 0)");
        assertEquals(2, versions.getEnv(47, 53), "Chunk within +-3 env footprint must invalidate");
        assertEquals(1, versions.getEnv(46, 50), "Chunk outside +-3 env footprint must stay valid");

        it.unimi.dsi.fastutil.longs.LongOpenHashSet flowDirty = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        versions.markBlockFlowDirty(15, 5, flowDirty); // near east border of chunk (0, 0) -> touches (0,0) and (1,0), NOT (-1,0) or (2,0)
        var it = flowDirty.iterator();
        while (it.hasNext()) versions.bumpFlowChunk(it.nextLong());
        assertEquals(2, versions.getFlow(0, 0));
        assertEquals(2, versions.getFlow(1, 0), "East neighbor within 9 blocks must invalidate");
        assertEquals(1, versions.getFlow(-1, 0), "West neighbor >9 blocks away must NOT invalidate");
        assertEquals(1, versions.getFlow(2, 0), "Far east neighbor must NOT invalidate");

        // 3. Block-change canopy filter ignores non-structural water/air/grass transitions but catches leaves/branches/roofs
        assertFalse(ClientWindState.affectsCanopyIndexPure(Blocks.AIR.defaultBlockState(), Blocks.WATER.defaultBlockState()));
        assertFalse(ClientWindState.affectsCanopyIndexPure(Blocks.GRASS_BLOCK.defaultBlockState(), Blocks.DIRT.defaultBlockState()));
        assertTrue(ClientWindState.affectsCanopyIndexPure(
                Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 2),
                Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 3)));
        assertTrue(ClientWindState.affectsCanopyIndexPure(Blocks.AIR.defaultBlockState(), Blocks.STONE.defaultBlockState()));
    }

    @Test void selectFarthestKMatchesStableFullSortWithExactTieOrder() {
        java.util.ArrayList<CrownWearTracker.OwnerState> owners = new java.util.ArrayList<>(5000);
        java.util.SplittableRandom rng = new java.util.SplittableRandom(0xC0FFEE1234L);
        for (int i = 0; i < 5000; i++) {
            // Deliberately create many duplicate distances (grid of +-30 steps) to stress tie-break stability
            int rx = rng.nextInt(-30, 31) * 8;
            int rz = rng.nextInt(-30, 31) * 8;
            OwnerKey key = new OwnerKey(OwnerKey.KIND_ROOT_TREE, i, (short) 64, i, (byte) LeafVisualProfile.OAK.ordinal());
            CrownWearTracker.OwnerState st = new CrownWearTracker.OwnerState(key, LeafVisualProfile.OAK);
            st.repX = rx;
            st.repZ = rz;
            owners.add(st);
        }
        int focusX = 16, focusZ = -24, k = 280;
        CrownWearTracker.OwnerState[] fast = CrownWearTracker.selectFarthestK(owners, owners.size(), focusX, focusZ, k);

        java.util.ArrayList<CrownWearTracker.OwnerState> ref = new java.util.ArrayList<>(owners);
        ref.sort((a, b) -> {
            long da = (long) (a.repX - focusX) * (a.repX - focusX) + (long) (a.repZ - focusZ) * (a.repZ - focusZ);
            long db = (long) (b.repX - focusX) * (b.repX - focusX) + (long) (b.repZ - focusZ) * (b.repZ - focusZ);
            return Long.compare(db, da);
        });
        assertEquals(k, fast.length);
        for (int i = 0; i < k; i++) {
            assertSame(ref.get(i), fast[i], "selectFarthestK diverged from stable full sort at index " + i);
        }
    }

    @Test void dynamicBranchFullBlockEquivalenceAndSeparatedGridRingSummationOrder() {
        // 1. DynamicBranchBlock full-cube check holds IFF radius == 8 (roots max radius 6 never full)
        var branch = TreeBlocks.branch(WoodFamily.OAK, false);
        for (int r = 1; r <= 8; r++) {
            for (int mask : new int[]{0, 1, 15, 63}) {
                BlockState st = branch.nodeState(r, false, mask);
                boolean fullShape = net.minecraft.world.level.block.Block.isShapeFullBlock(
                        st.getCollisionShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, BlockPos.ZERO));
                assertEquals(r == 8, fullShape, "Branch radius=" + r + " mask=" + mask + " full-block mismatch");
            }
        }
        var root = TreeBlocks.root(WoodFamily.OAK);
        for (int r = 1; r <= 6; r++) {
            for (int mask : new int[]{0, 1, 61, 63}) {
                BlockState st = root.nodeState(r, false, mask);
                boolean fullShape = net.minecraft.world.level.block.Block.isShapeFullBlock(
                        st.getCollisionShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, BlockPos.ZERO));
                assertFalse(fullShape, "Surface root radius=" + r + " mask=" + mask + " must never be full block");
            }
        }

        // 2. Slope sub-cell interpolation inside one 8x8 cell (X=4.5 -> 65.0, X=7.5 -> 71.0)
        ClientWindState.ScalarCellLookup slope = (gx, gz) -> (gx == 1) ? 80.0 : 64.0;
        assertEquals(65.0, ClientWindState.bilinearScalar(4.5, 4.5, slope), 1e-12);
        assertEquals(71.0, ClientWindState.bilinearScalar(7.5, 4.5, slope), 1e-12);

        // 3. Exact Review_RU § 3 ring summation order parity (must NOT pre-sum ring before adding center!)
        // Reproduce Probe.java: center groundY with 3 corners + 8 ring heights -> exact IEEE-754 bit match
        double g3 = ClientWindState.bilinear4(0.0625, 0.0625, true, 64.0, true, 80.0, true, 64.0, false, 0.0);
        float[] ring = {41f, 52f, 43f, 59f, 47f, 53f, 49f, 45f};
        double refSum = g3;
        for (float v : ring) refSum += v;
        double expected = refSum / 9.0;
        double actual = ClientWindState.meanGroundWithRingNodes(true, g3, 0xFF, ring);
        assertEquals(Double.doubleToLongBits(expected), Double.doubleToLongBits(actual),
                "meanGroundWithRingNodes must preserve exact IEEE-754 summation order (0 ULP)");
    }

    @Test void denseForest57x57ZeroPingPongZeroParkedLossesAndApproach72Of72() {
        // 57x57 chunks = 3,249 chunks x 8 crowns/chunk = 25,992 crowns (exact PlanCheck + approach.txt benchmark)
        final int half = 28;
        final int perChunk = 8;
        CrownWearTracker tracker = new CrownWearTracker(98765L);
        Map<Long, List<ChunkContribution>> worldChunks = new HashMap<>(3400);

        for (int cz = -half; cz <= half; cz++) {
            for (int cx = -half; cx <= half; cx++) {
                long ck = ChunkPos.pack(cx, cz);
                java.util.ArrayList<ChunkContribution> list = new java.util.ArrayList<>(perChunk);
                for (int k = 0; k < perChunk; k++) {
                    int wx = (cx << 4) + (k & 3) * 4 + 1;
                    int wz = (cz << 4) + ((k >>> 2) & 1) * 8 + 2;
                    OwnerKey key = new OwnerKey(OwnerKey.KIND_ROOT_TREE, wx, (short) 64, wz, (byte) LeafVisualProfile.OAK.ordinal());
                    list.add(contrib(key, LeafVisualProfile.OAK, 12, 0, wx, 74, wz));
                }
                worldChunks.put(ck, list);
                tracker.updateChunk(ck, list, 1L, 0.0, false, 4.0, 0, 0);
            }
        }

        // Exact conservation across activeOwners + loadedParked = 25,992 with ZERO losses and ZERO dormant overflow!
        assertEquals(25_992, tracker.activeCount() + tracker.parkedCount(),
                "All 25,992 loaded crowns must be preserved across activeOwners + loadedParked");
        assertEquals(0, tracker.dormantCount(), "Loaded forest must keep dormantHistory clean for unloaded chunks");
        assertEquals(0, tracker.parkedEvictions());
        assertEquals(tracker.activeCount(), tracker.bucketTotalCount());

        // Stationary 200-tick repeated reactivation sweep over the entire forest must cause ZERO ping-pong evictions!
        // First do one stabilizing pass at (0, 0) in increasing radius order
        for (int r = 0; r <= half; r++) {
            for (int cz = -r; cz <= r; cz++) {
                for (int cx = -r; cx <= r; cx++) {
                    if (Math.max(Math.abs(cx), Math.abs(cz)) != r) continue;
                    long ck = ChunkPos.pack(cx, cz);
                    tracker.reactivateChunk(ck, worldChunks.get(ck), 10L, 0.0, false, 4.0, 0, 0);
                }
            }
        }
        long evictionsBefore = tracker.activeEvictions();
        long reactivationsBefore = tracker.reactivations();
        for (int tick = 1; tick <= 200; tick++) {
            int r = 3 + (tick % (half - 2));
            for (int d = -r; d <= r; d++) {
                long ck1 = ChunkPos.pack(d, r);
                long ck2 = ChunkPos.pack(r, d);
                tracker.reactivateChunk(ck1, worldChunks.get(ck1), 10L + tick, 0.0, false, 4.0, 0, 0);
                tracker.reactivateChunk(ck2, worldChunks.get(ck2), 10L + tick, 0.0, false, 4.0, 0, 0);
            }
        }
        assertEquals(evictionsBefore, tracker.activeEvictions(),
                "Stationary focus must have ZERO ping-pong evictions across 200 ticks");
        assertEquals(reactivationsBefore, tracker.reactivations());

        // Approach scenario (24, 25, 26 chunks away): all 72 crowns in 3x3 around focus MUST become active!
        for (int targetCx : new int[]{24, 25, 26}) {
            int fx = targetCx * 16 + 8;
            int fz = 8;
            int activeIn3x3 = 0;
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    long ck = ChunkPos.pack(targetCx + dx, dz);
                    List<ChunkContribution> list = worldChunks.get(ck);
                    tracker.reactivateChunk(ck, list, 300L + targetCx, 0.0, false, 4.0, fx, fz);
                    for (ChunkContribution c : list) {
                        if (tracker.peekState(c.key()) != null) activeIn3x3++;
                    }
                }
            }
            assertEquals(72, activeIn3x3, "Approaching chunk " + targetCx + " must reactivate 72/72 crowns");
            assertTrue(tracker.activeCount() <= CrownWearTracker.MAX_ACTIVE_OWNERS);
            assertEquals(tracker.activeCount(), tracker.bucketTotalCount());
            assertEquals(25_992, tracker.activeCount() + tracker.parkedCount());
        }
    }

    @Test void parkedReplacementCannotEvictUsingTheOldCloserPosition() {
        checkParkedReplacement(400, 402, 0, false);
        checkParkedReplacement(400, 401, 0, false); // equality at the 48-block margin
    }

    @Test void parkedReplacementCanEnterUsingTheNewCloserPosition() {
        checkParkedReplacement(402, 400, 0, true);
        checkParkedReplacement(402, 400, 6, true); // replaced chunk is in extraChunks
    }

    @Test void parkedReplacementKeepsTheOtherChunksWhenChoosingTheRepresentative() {
        checkParkedReplacement(402, 402, 12, true);
        checkParkedReplacement(402, 402, 10, true); // equal area, smaller X wins
    }

    private static void checkParkedReplacement(int oldX, int newX, int adjacentArea, boolean admit) {
        CrownWearTracker tracker = new CrownWearTracker(17L);
        LeafVisualProfile oak = LeafVisualProfile.OAK;
        // Fill all but one outer slot with crowns strictly closer than the victim at X = -449.
        int remaining = CrownWearTracker.OUTER_SOFT_CAP - 1;
        for (int cx = -20; cx < 20; cx++) {
            for (int cz = -20; cz < 20; cz++) {
                var batch = new java.util.ArrayList<ChunkContribution>();
                for (int j = 0; j < 10 && remaining > 0; j++, remaining--) {
                    int x = cx * 16 + 4 + 2 * (j % 5), z = cz * 16 + 4 + 8 * (j / 5);
                    var key = new OwnerKey(OwnerKey.KIND_ROOT_TREE, x, (short) 64, z, (byte) oak.ordinal());
                    batch.add(contrib(key, oak, 12, 0, x, 78, z));
                }
                tracker.updateChunk(ChunkPos.pack(cx, cz), batch, 0, 0, false, 5, 0, 0);
            }
        }
        var victim = new OwnerKey(OwnerKey.KIND_ROOT_TREE, -449, (short) 64, 0, (byte) oak.ordinal());
        tracker.updateChunk(ChunkPos.pack(-449 >> 4, 0), List.of(contrib(victim, oak, 12, 0, -449, 78, 0)),
                1, 0, false, 5, 0, 0);
        var key = new OwnerKey(OwnerKey.KIND_ROOT_TREE, 401, (short) 64, 0, (byte) oak.ordinal());
        long chunk = ChunkPos.pack(25, 0);
        if (adjacentArea > 0) {
            tracker.updateChunk(ChunkPos.pack(24, 0), List.of(contrib(key, oak, adjacentArea, 0, 399, 78, 0)),
                    2, 0, false, 5, -8, 0);
        }
        tracker.updateChunk(chunk, List.of(contrib(key, oak, 20, 0, oldX, 78, 0)), 3, 0, false, 5, -8, 0);
        assertEquals(CrownWearTracker.OwnerStatus.PARKED_LOADED, tracker.statusOf(key));
        assertEquals(0, tracker.activeEvictions());

        var replacement = List.of(contrib(key, oak, 10, 0, newX, 78, 0));
        tracker.updateChunk(chunk, replacement, 4, 0, false, 5, 0, 0);
        assertEquals(admit, tracker.peekState(key) != null);
        assertEquals(!admit, tracker.peekState(victim) != null);
        assertEquals(admit ? 1 : 0, tracker.activeEvictions());
        assertEquals(CrownWearTracker.OUTER_SOFT_CAP, tracker.activeCount());
        assertEquals(1, tracker.parkedCount());
        if (!admit) {
            assertFalse(tracker.reactivateChunk(chunk, replacement, 5, 0, false, 5, 0, 0));
            assertTrue(tracker.reactivateChunk(chunk, replacement, 6, 0, false, 5, 1, 0));
        }
        var active = tracker.peekState(key);
        assertEquals(adjacentArea >= 10 ? 399 : newX, active.repX);
        assertEquals(10 + adjacentArea, active.totalArea);
        assertEquals(1, tracker.activeEvictions());
    }

    @Test void multiChunkDeforestationPreservesUnloadedDormantShareAndFlightCursorsReachRing30() {
        // 1. Multi-chunk flowering azalea spanning chunk X (unloaded -> dormant) and chunk Y (loaded & parked)
        CrownWearTracker tracker = new CrownWearTracker(54321L);
        WorldPrecipitationTracker precip = new WorldPrecipitationTracker();
        precip.step(1L, 0.0, 6.0, 0.5);
        OwnerKey azKey = new OwnerKey(OwnerKey.KIND_ROOT_TREE, 15, (short) 64, 8, (byte) LeafVisualProfile.AZALEA.ordinal());
        long cX = ChunkPos.pack(0, 0);
        long cY = ChunkPos.pack(1, 0);
        ChunkContribution contribX = contrib(azKey, LeafVisualProfile.FLOWERING_AZALEA, 10, 6, 12, 70, 8);
        ChunkContribution contribY = contrib(azKey, LeafVisualProfile.FLOWERING_AZALEA, 10, 4, 18, 70, 8);
        tracker.updateChunk(cX, List.of(contribX), 1L, 0.0, false, 6.0, 0, 0);
        tracker.updateChunk(cY, List.of(contribY), 1L, 0.0, false, 6.0, 0, 0);

        // Apply wind wear to BOTH primary and petal channels
        for (long t = 2L; t <= 401L; t++) {
            tracker.tickStep(t, 18_000L, 0.0, false, precip, 6.0, (x, y, z, out7) -> {
                out7[0] = 6.0; out7[1] = 0; out7[2] = 0; out7[3] = 6.0; out7[4] = 0.2; out7[5] = 1.0; out7[6] = 0.0;
                return true;
            });
        }
        double expectedPrimaryWear = tracker.peekState(azKey).primary.wear;
        double expectedPetalWear = tracker.peekState(azKey).petal.wear;
        double expectedPrimaryUnitsX = tracker.peekState(azKey).primary.looseUnits * 0.5;
        double expectedPetalUnitsX = tracker.peekState(azKey).petal.looseUnits * 0.6;
        assertTrue(expectedPrimaryWear > 0.01 && expectedPetalWear > 0.05);

        // Unload chunk X -> X's share goes to dormantHistory; Y stays loaded
        tracker.unloadChunk(cX, 401L);
        assertEquals(1, tracker.dormantCount());
        // Deforest chunk Y (updateChunk with empty list) -> Y vanishes cleanly, X's dormant share MUST survive!
        tracker.updateChunk(cY, List.of(), 401L, 0.0, false, 6.0, 0, 0);
        assertNull(tracker.peekState(azKey));
        assertEquals(1, tracker.dormantCount(), "Deforesting loaded chunk Y must NOT wipe unloaded chunk X history!");

        // Reload chunk X -> restores exact primary AND petal wear/units from dormantHistory!
        tracker.updateChunk(cX, List.of(contribX), 401L, 0.0, false, 6.0, 0, 0);
        var restored = tracker.peekState(azKey);
        assertNotNull(restored);
        assertEquals(expectedPrimaryWear, restored.primary.wear, 1e-9);
        assertEquals(expectedPetalWear, restored.petal.wear, 1e-9);
        assertEquals(expectedPrimaryUnitsX, restored.primary.looseUnits, 1e-9);
        assertEquals(expectedPetalUnitsX, restored.petal.looseUnits, 1e-9);

        // 2. Continuous outer cursor reaches ring 30 under fast flight (22, 40, 80 b/s) without stalling at ring 22!
        int[] buf = new int[2];
        for (double speedBlocksPerSec : new double[]{22.0, 40.0, 80.0}) {
            ClientWindState.CrownSweepController sweep = new ClientWindState.CrownSweepController();
            int maxRingReached = 0;
            for (int tick = 0; tick < 80; tick++) {
                // Simulate focus flying east at speedBlocksPerSec (irrelevant to outer cursor progress!)
                for (int step = 0; step < 64; step++) {
                    int r = sweep.nextOuterOffset(30, buf);
                    if (r > maxRingReached) maxRingReached = r;
                }
            }
            assertEquals(30, maxRingReached, "Outer sweep must reach ring 30 during " + speedBlocksPerSec + " b/s flight");
        }

        // Near ring 3..4 cursor visits all 56 unique offsets cleanly in 56 steps (<= 7 ticks at 8 reactivations/tick)
        ClientWindState.CrownSweepController nearSweep = new ClientWindState.CrownSweepController();
        Set<Long> nearVisited = new HashSet<>();
        for (int i = 0; i < ClientWindState.CrownSweepController.NEAR_RING_COUNT; i++) {
            nearSweep.nextNearOffset(buf);
            int ring = Math.max(Math.abs(buf[0]), Math.abs(buf[1]));
            assertTrue(ring == 3 || ring == 4);
            nearVisited.add(ChunkPos.pack(buf[0], buf[1]));
        }
        assertEquals(56, nearVisited.size());
    }

    @Test void upwindLoadedQuietGuardMovingPriorityBudgetAndManagedParticleMarker() {
        // 1. Loaded quiet / parked / unknown / unindexed / empty chunks NEVER fall back to LongRangeCanopyMemory or EDGE_APPROX
        assertEquals(LeafFallEngine.UpwindSourceDecision.LIVE_EMIT,
                LeafFallEngine.classifyUpwindSource(true, true, true, true, CrownWearTracker.OwnerStatus.ACTIVE_EMITTING));
        assertEquals(LeafFallEngine.UpwindSourceDecision.SUPPRESS_LOADED,
                LeafFallEngine.classifyUpwindSource(true, true, true, true, CrownWearTracker.OwnerStatus.ACTIVE_QUIET));
        assertEquals(LeafFallEngine.UpwindSourceDecision.SUPPRESS_LOADED,
                LeafFallEngine.classifyUpwindSource(true, true, true, true, CrownWearTracker.OwnerStatus.PARKED_LOADED));
        assertEquals(LeafFallEngine.UpwindSourceDecision.SUPPRESS_LOADED,
                LeafFallEngine.classifyUpwindSource(true, true, true, true, CrownWearTracker.OwnerStatus.UNKNOWN));
        assertEquals(LeafFallEngine.UpwindSourceDecision.SUPPRESS_LOADED,
                LeafFallEngine.classifyUpwindSource(true, false, false, false, CrownWearTracker.OwnerStatus.UNKNOWN));
        assertEquals(LeafFallEngine.UpwindSourceDecision.SUPPRESS_LOADED,
                LeafFallEngine.classifyUpwindSource(true, true, false, false, CrownWearTracker.OwnerStatus.UNKNOWN));
        assertEquals(LeafFallEngine.UpwindSourceDecision.FALLBACK_UNLOADED,
                LeafFallEngine.classifyUpwindSource(false, false, false, false, CrownWearTracker.OwnerStatus.UNKNOWN));

        // 2. Moving-window priority budget preserves stationary 96, returns unused priority slots, and reserves >= 32
        assertEquals(96, LeafFallEngine.regularSweepBudget(0));
        assertEquals(76, LeafFallEngine.regularSweepBudget(20));
        assertEquals(32, LeafFallEngine.regularSweepBudget(64));
        assertEquals(32, LeafFallEngine.regularSweepBudget(96));

        // Vertical drift >= 4 blocks marks column stale even when X/Z unchanged
        LeafFallEngine.Column col = new LeafFallEngine.Column();
        col.x = 10; col.z = 20; col.lastSurveyY = 64;
        assertFalse(LeafFallEngine.isColumnStale(col, 10, 67, 20));
        assertTrue(LeafFallEngine.isColumnStale(col, 10, 68, 20));
        assertTrue(LeafFallEngine.isColumnStale(col, 10, 60, 20));

        // 3. Managed particle marker interface implemented by both FreshGenerator particle classes
        assertTrue(FreshManagedParticle.class.isAssignableFrom(AerodynamicLeafParticle.class));
        assertTrue(FreshManagedParticle.class.isAssignableFrom(AzaleaFireflyParticle.class));
    }

    @Test void densePositionsFollowMovedRepresentativesSwapRemovalUnloadAndReset() {
        var tracker = new CrownWearTracker(17L);
        for (int origin : new int[]{0, -29_998_000, 29_998_000}) {
            long first = ChunkPos.pack((origin >> 4) - 13, origin >> 4);
            long next = ChunkPos.pack((origin >> 4) - 12, origin >> 4);
            long right = ChunkPos.pack((origin >> 4) + 12, origin >> 4);
            var a = new OwnerKey((byte) 0, origin - 193, (short) 64, origin, (byte) 1);
            var b = new OwnerKey((byte) 0, origin + 195, (short) 64, origin, (byte) 1);
            var left = contrib(a, LeafVisualProfile.BIRCH, 8, 0, origin - 197, 78, origin);
            tracker.updateChunk(first, List.of(left), 0, 0, false, 5, origin, origin);
            assertEquals(a, tracker.selectFarthestUnprotectedK(origin, origin, 1)[0].key);
            tracker.updateChunk(right, List.of(contrib(b, LeafVisualProfile.BIRCH, 8, 0,
                    origin + 195, 78, origin)), 1, 0, false, 5, origin, origin);
            assertEquals(a, tracker.selectFarthestUnprotectedK(origin, origin, 1)[0].key);
            tracker.updateChunk(next, List.of(contrib(a, LeafVisualProfile.BIRCH, 12, 0,
                    origin - 190, 78, origin)), 2, 0, false, 5, origin, origin);
            assertEquals(b, tracker.selectFarthestUnprotectedK(origin, origin, 1)[0].key);
            tracker.unloadChunk(next, 3);
            assertEquals(a, tracker.selectFarthestUnprotectedK(origin, origin, 1)[0].key);
            tracker.updateChunk(first, List.of(), 4, 0, false, 5, origin, origin);
            assertEquals(b, tracker.selectFarthestUnprotectedK(origin, origin, 1)[0].key);
            tracker.updateChunk(first, List.of(left), 5, 0, false, 5, origin, origin);
            assertEquals(a, tracker.selectFarthestUnprotectedK(origin, origin, 1)[0].key);
            tracker.clear();
            assertEquals(0, tracker.selectFarthestUnprotectedK(origin, origin, 1).length);
        }
    }

    @Test void denseAdmissionKeepsStrictMarginTieOrderAndProtectedBurst() throws Exception {
        var tracker = new CrownWearTracker(23L);
        int remaining = CrownWearTracker.OUTER_SOFT_CAP - 4;
        for (int cx = -9; cx <= 9 && remaining > 0; cx++) {
            for (int cz = -9; cz <= 9 && remaining > 0; cz++) {
                if (cx == 0 && cz == 0) continue;
                var batch = new java.util.ArrayList<ChunkContribution>();
                for (int i = 0; i < 48 && remaining > 0; i++, remaining--) {
                    int x = 16 * cx + i % 8, z = 16 * cz + i / 8;
                    var key = new OwnerKey((byte) 0, x, (short) 64, z, (byte) 1);
                    batch.add(contrib(key, LeafVisualProfile.BIRCH, 9, 0, x, 78, z));
                }
                tracker.updateChunk(ChunkPos.pack(cx, cz), batch, 0, 0, false, 5, 0, 0);
            }
        }
        for (int x : new int[]{500, -400, 400, 300}) {
            var key = new OwnerKey((byte) 0, x, (short) 64, 0, (byte) 1);
            tracker.updateChunk(ChunkPos.pack(x >> 4, 0),
                    List.of(contrib(key, LeafVisualProfile.BIRCH, 10, 0, x, 78, 0)), 1, 0, false, 5, 0, 0);
        }
        assertEquals(CrownWearTracker.OUTER_SOFT_CAP, tracker.activeCount());
        var expected = tracker.selectFarthestUnprotectedK(0, 0, 4);
        // The middle pair ties. The closest victim is exactly 48 blocks farther on the first attempt.
        for (int limit : new int[]{252, 251}) {
            var group = new java.util.ArrayList<ChunkContribution>();
            for (int i = 0; i < 4; i++) {
                var key = new OwnerKey((byte) 0, 252 - i, (short) 64, 0, (byte) 1);
                group.add(contrib(key, LeafVisualProfile.BIRCH, 10, 0, limit - i, 78, 0));
            }
            tracker.updateChunk(ChunkPos.pack(15, 0), group, 2, 0, false, 5, 0, 0);
            assertEquals(limit == 252 ? 0 : 4, tracker.activeEvictions());
        }
        var field = CrownWearTracker.class.getDeclaredField("loadedParked");
        field.setAccessible(true);
        assertEquals(java.util.Arrays.stream(expected).map(st -> st.key).toList(),
                List.copyOf(((Map<?, ?>) field.get(tracker)).keySet()));
        // After the swap, all remaining eligible owners are within 300 of the original focus.
        // Move west: the eastern crowns are now 426 away and the west group must enter.
        long west = ChunkPos.pack(-435 >> 4, 0);
        var westKey = new OwnerKey((byte) 0, -435, (short) 64, 0, (byte) 1);
        var far = List.of(contrib(westKey, LeafVisualProfile.BIRCH, 10, 0, -435, 78, 0));
        tracker.updateChunk(west, far, 3, 0, false, 5, 0, 0);
        assertTrue(tracker.needsReactivation(west, far));
        assertTrue(tracker.reactivateChunk(west, far, 4, 0, false, 5, -175, 0));
        assertFalse(tracker.needsReactivation(west, far));
        assertEquals(5, tracker.activeEvictions());
        // All of the incoming near group is attached before trimming, briefly exceeding 16,384.
        var near = new java.util.ArrayList<ChunkContribution>();
        for (int i = 0; i < 400; i++) {
            int x = i & 15, z = (i >> 4) & 15;
            var key = new OwnerKey((byte) 0, x, (short) (64 + (i >> 8)), z, (byte) 1);
            near.add(contrib(key, LeafVisualProfile.BIRCH, 8, 0, x, 78, z));
        }
        tracker.updateChunk(ChunkPos.pack(0, 0), near, 5, 0, false, 5, 0, 0);
        assertEquals(CrownWearTracker.MAX_ACTIVE_OWNERS, tracker.activeCount());
        assertEquals(21, tracker.activeEvictions());
        assertFalse(tracker.needsReactivation(ChunkPos.pack(0, 0), near));
        assertEquals(tracker.activeCount(), tracker.bucketTotalCount());
    }

    @Test void selectFarthestUnprotectedKBitExactWithMultiChunkLShapeAndBlockPrecisionFocus() throws Exception {
        // 1. L-shaped crown (4,5), (5,5), (5,4): bbox hits (4,4) inside focus (0,0) +-4, but NO real chunk is protected!
        OwnerKey lKey = new OwnerKey(OwnerKey.KIND_ROOT_TREE, 80, (short) 65, 80, (byte) LeafVisualProfile.BIRCH.ordinal());
        CrownWearTracker.OwnerState lUncomputed = new CrownWearTracker.OwnerState(lKey, LeafVisualProfile.BIRCH);
        CrownWearTracker.OwnerState lComputed = new CrownWearTracker.OwnerState(lKey, LeafVisualProfile.BIRCH);
        for (int[] cell : new int[][]{{4, 5}, {5, 5}, {5, 4}}) {
            ChunkContribution cc = contrib(lKey, LeafVisualProfile.BIRCH, 8, 0, cell[0] * 16 + 4, 76, cell[1] * 16 + 4);
            lUncomputed.chunks.put(ChunkPos.pack(cell[0], cell[1]), cc);
            lComputed.chunks.put(ChunkPos.pack(cell[0], cell[1]), cc);
        }
        lComputed.recomputeGeometry();

        // Focus (0,0) -> chunk (0,0): protected box [-4..4]x[-4..4] overlaps bbox at (4,4) ONLY, real chunks outside -> FALSE
        assertFalse(CrownWearTracker.isOwnerProtected(lUncomputed, 0, 0));
        assertFalse(CrownWearTracker.isOwnerProtected(lComputed, 0, 0));
        // Focus (16,0) -> chunk (1,0): (5,4) has dx=4, dz=4 -> TRUE
        assertTrue(CrownWearTracker.isOwnerProtected(lUncomputed, 16, 0));
        assertTrue(CrownWearTracker.isOwnerProtected(lComputed, 16, 0));
        // Focus (-16,0) -> chunk (-1,0): bbox disjoint (minCx=4 > 3) -> fast-reject FALSE
        assertFalse(CrownWearTracker.isOwnerProtected(lUncomputed, -16, 0));
        assertFalse(CrownWearTracker.isOwnerProtected(lComputed, -16, 0));
        // Empty owner -> FALSE
        assertFalse(CrownWearTracker.isOwnerProtected(new CrownWearTracker.OwnerState(lKey, LeafVisualProfile.BIRCH), 0, 0));

        // 2. Block-level focus precision inside the SAME chunk (0,0): X=0 vs X=15 flips -200 vs +210!
        CrownWearTracker blockTracker = new CrownWearTracker(77L);
        OwnerKey leftKey = new OwnerKey(OwnerKey.KIND_ROOT_TREE, -200, (short) 64, 0, (byte) LeafVisualProfile.OAK.ordinal());
        OwnerKey rightKey = new OwnerKey(OwnerKey.KIND_ROOT_TREE, 210, (short) 64, 0, (byte) LeafVisualProfile.OAK.ordinal());
        blockTracker.updateChunk(ChunkPos.pack(-13, 0),
                List.of(contrib(leftKey, LeafVisualProfile.OAK, 10, 0, -200, 74, 0)), 1L, 0.0, false, 4.0, 0, 0);
        blockTracker.updateChunk(ChunkPos.pack(13, 0),
                List.of(contrib(rightKey, LeafVisualProfile.OAK, 10, 0, 210, 74, 0)), 1L, 0.0, false, 4.0, 0, 0);
        assertEquals(rightKey, blockTracker.selectFarthestUnprotectedK(0, 0, 1)[0].key);
        assertEquals(leftKey, blockTracker.selectFarthestUnprotectedK(15, 0, 1)[0].key);

        // 3. Exhaustive parity against naive full scan + stable sort on mixed 1-chunk, multi-chunk, L-shape, and tied owners
        CrownWearTracker tracker = new CrownWearTracker(20261217L);
        for (int cx = -12; cx <= 12; cx++) {
            for (int cz = -12; cz <= 12; cz++) {
                java.util.ArrayList<ChunkContribution> cs = new java.util.ArrayList<>(6);
                for (int j = 0; j < 4; j++) {
                    int bx = (cx << 4) + (j & 1) * 8 + 2;
                    int bz = (cz << 4) + ((j >>> 1) & 1) * 8 + 2;
                    OwnerKey k = new OwnerKey(OwnerKey.KIND_ROOT_TREE, bx, (short) 64, bz, (byte) LeafVisualProfile.BIRCH.ordinal());
                    // Force frequent distance ties by quantizing repX/repZ on j==0
                    int rx = (j == 0) ? (cx << 4) : bx;
                    int rz = (j == 0) ? (cz << 4) : bz;
                    cs.add(contrib(k, LeafVisualProfile.BIRCH, 16, 0, rx, 75, rz));
                }
                // Add multi-chunk crown spanning (cx,cz) and (cx+1,cz) on even coords
                if ((cx & 1) == 0 && (cz & 1) == 0 && cx < 12) {
                    OwnerKey mk = new OwnerKey(OwnerKey.KIND_ROOT_TREE, (cx << 4) + 15, (short) 64, (cz << 4) + 8, (byte) LeafVisualProfile.OAK.ordinal());
                    cs.add(contrib(mk, LeafVisualProfile.OAK, 12, 0, (cx << 4) + 14, 78, (cz << 4) + 8));
                }
                if ((cx & 1) != 0 && (cz & 1) == 0 && cx > -12) {
                    OwnerKey mk = new OwnerKey(OwnerKey.KIND_ROOT_TREE, ((cx - 1) << 4) + 15, (short) 64, (cz << 4) + 8, (byte) LeafVisualProfile.OAK.ordinal());
                    cs.add(contrib(mk, LeafVisualProfile.OAK, 10, 0, (cx << 4) + 2, 78, (cz << 4) + 8));
                }
                tracker.updateChunk(ChunkPos.pack(cx, cz), cs, 1L, 0.0, false, 4.0, 0, 0);
            }
        }
        // Inject the exact L-shaped owner into the tracker too
        for (int[] cell : new int[][]{{4, 5}, {5, 5}, {5, 4}}) {
            tracker.updateChunk(ChunkPos.pack(cell[0], cell[1]),
                    List.of(contrib(lKey, LeafVisualProfile.BIRCH, 9, 0, cell[0] * 16 + 4, 76, cell[1] * 16 + 4)),
                    2L, 0.0, false, 4.0, 0, 0);
        }

        var activeField = CrownWearTracker.class.getDeclaredField("activeOwners");
        activeField.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<OwnerKey, CrownWearTracker.OwnerState> activeMap =
                (Map<OwnerKey, CrownWearTracker.OwnerState>) activeField.get(tracker);
        var maxAllField = CrownWearTracker.class.getDeclaredField("cachedMaxAllDist");
        maxAllField.setAccessible(true);
        var maxUnprotField = CrownWearTracker.class.getDeclaredField("cachedMaxUnprotectedDist");
        maxUnprotField.setAccessible(true);

        int[] focusXs = {-192, -65, -1, 0, 1, 7, 15, 16, 80, 185};
        int[] focusZs = {-128, -1, 0, 12, 16, 96};
        int[] ks = {1, 2, 8, 17, 64, 5000};
        for (int fx : focusXs) {
            for (int fz : focusZs) {
                for (int k : ks) {
                    CrownWearTracker.OwnerState[] actual = tracker.selectFarthestUnprotectedK(fx, fz, k);
                    double actualMaxAll = maxAllField.getDouble(tracker);
                    double actualMaxUnprot = maxUnprotField.getDouble(tracker);

                    // Naive exact reference: direct chunk-key iteration + full stable sort preserving map iteration order
                    java.util.ArrayList<CrownWearTracker.OwnerState> unprot = new java.util.ArrayList<>();
                    long refMaxAllD2 = 0L;
                    for (CrownWearTracker.OwnerState st : activeMap.values()) {
                        long dx = (long) st.repX - fx;
                        long dz = (long) st.repZ - fz;
                        long d2 = dx * dx + dz * dz;
                        if (d2 > refMaxAllD2) refMaxAllD2 = d2;
                        boolean prot = false;
                        for (long ck : st.chunks.keySet()) {
                            if (CrownWearTracker.isNearChunk(ck, fx, fz)) {
                                prot = true;
                                break;
                            }
                        }
                        if (!prot) unprot.add(st);
                    }
                    unprot.sort((a, b) -> {
                        long da = (long) (a.repX - fx) * (a.repX - fx) + (long) (a.repZ - fz) * (a.repZ - fz);
                        long db = (long) (b.repX - fx) * (b.repX - fx) + (long) (b.repZ - fz) * (b.repZ - fz);
                        return Long.compare(db, da);
                    });
                    int expectedLen = Math.min(k, unprot.size());
                    assertEquals(expectedLen, actual.length, "Length mismatch at (" + fx + "," + fz + ") k=" + k);
                    for (int i = 0; i < expectedLen; i++) {
                        assertSame(unprot.get(i), actual[i], "Order mismatch at (" + fx + "," + fz + ") k=" + k + " idx=" + i);
                    }
                    double expectedMaxAll = Math.sqrt(refMaxAllD2);
                    double expectedMaxUnprot = expectedLen > 0
                            ? Math.hypot((double) unprot.get(0).repX - fx, (double) unprot.get(0).repZ - fz)
                            : 0.0;
                    assertEquals(Double.doubleToLongBits(expectedMaxAll), Double.doubleToLongBits(actualMaxAll));
                    assertEquals(Double.doubleToLongBits(expectedMaxUnprot), Double.doubleToLongBits(actualMaxUnprot));
                }
            }
        }
    }

    @Test void spatialIndexMaintainsCellMigrationTieFastPathsEarlyRejectAndBorderCoords() throws Exception {
        CrownWearTracker tracker = new CrownWearTracker(4242L);
        var cellMapField = CrownWearTracker.class.getDeclaredField("spatialCellMap");
        cellMapField.setAccessible(true);
        var cellCountField = CrownWearTracker.class.getDeclaredField("spatialCellCount");
        cellCountField.setAccessible(true);
        var activeField = CrownWearTracker.class.getDeclaredField("activeOwners");
        activeField.setAccessible(true);
        var maxAllField = CrownWearTracker.class.getDeclaredField("cachedMaxAllDist");
        maxAllField.setAccessible(true);
        var maxUnprotField = CrownWearTracker.class.getDeclaredField("cachedMaxUnprotectedDist");
        maxUnprotField.setAccessible(true);
        var sel4 = CrownWearTracker.class.getDeclaredMethod("selectFarthestUnprotectedK", int.class, int.class, int.class, double.class);
        sel4.setAccessible(true);

        // 1. Lazy: no spatial index allocated before the first eviction search
        OwnerKey mover = new OwnerKey(OwnerKey.KIND_ROOT_TREE, 63, (short) 64, 10, (byte) LeafVisualProfile.OAK.ordinal());
        long c3 = ChunkPos.pack(3, 0);
        long c4 = ChunkPos.pack(4, 0);
        tracker.updateChunk(c3, List.of(contrib(mover, LeafVisualProfile.OAK, 10, 0, 63, 74, 10)), 1L, 0.0, false, 4.0, 0, 0);
        assertNull(cellMapField.get(tracker));

        // 2. Trigger lazy build and verify migration across 64-block spatial cell boundary (repX 63 -> 65 -> back to 63 -> empty)
        tracker.selectFarthestUnprotectedK(-200, 0, 1);
        assertNotNull(cellMapField.get(tracker));
        assertEquals(1, cellCountField.getInt(tracker));
        // Add larger contribution in chunk 4 (repX=65, cell cx=1) -> migrates out of cell cx=0 and compacts empty cell!
        tracker.updateChunk(c4, List.of(contrib(mover, LeafVisualProfile.OAK, 20, 0, 65, 74, 10)), 2L, 0.0, false, 4.0, 0, 0);
        assertEquals(1, cellCountField.getInt(tracker));
        assertSame(tracker.peekState(mover), tracker.selectFarthestUnprotectedK(-200, 0, 1)[0]);
        assertEquals(Double.doubleToLongBits(Math.hypot(265.0, 10.0)), Double.doubleToLongBits(maxUnprotField.getDouble(tracker)));
        // Unload chunk 4 -> migrates back to cell cx=0; unload chunk 3 -> 0 cells
        tracker.unloadChunk(c4, 3L);
        assertEquals(1, cellCountField.getInt(tracker));
        assertSame(tracker.peekState(mover), tracker.selectFarthestUnprotectedK(-200, 0, 1)[0]);
        assertEquals(Double.doubleToLongBits(Math.hypot(263.0, 10.0)), Double.doubleToLongBits(maxUnprotField.getDouble(tracker)));
        tracker.unloadChunk(c3, 4L);
        assertEquals(0, cellCountField.getInt(tracker));
        tracker.clear();
        assertNull(cellMapField.get(tracker));

        // 3. Exercise every tie-resolution branch (1 pair, 2 pairs, 1 triple, cut tie, multi-run, earlyReject) + world border
        for (int origin : new int[]{0, 29_998_000, -29_998_000}) {
            CrownWearTracker t = new CrownWearTracker(9001L + origin);
            // Distance 200: 1 pair (top); Distance 180: 1 triple; Distance 150: 1 pair; Distance 120: 4-way cut tie; Distance 90: unique
            int[][] pts = {
                    {200, 0}, {-200, 0},
                    {180, 0}, {-180, 0}, {0, 180},
                    {150, 0}, {0, -150},
                    {120, 0}, {-120, 0}, {0, 120}, {0, -120},
                    {90, 0}, {0, 0} // (0,0) protected around origin!
            };
            for (int i = 0; i < pts.length; i++) {
                int rx = origin + pts[i][0], rz = origin + pts[i][1];
                OwnerKey k = new OwnerKey(OwnerKey.KIND_ROOT_TREE, rx, (short) 64, rz, (byte) (i & 3));
                t.updateChunk(ChunkPos.pack(rx >> 4, rz >> 4),
                        List.of(contrib(k, LeafVisualProfile.BIRCH, 12, 0, rx, 76, rz)), 1L, 0.0, false, 4.0, origin, origin);
            }
            @SuppressWarnings("unchecked")
            Map<OwnerKey, CrownWearTracker.OwnerState> activeMap =
                    (Map<OwnerKey, CrownWearTracker.OwnerState>) activeField.get(t);
            java.util.ArrayList<CrownWearTracker.OwnerState> ref = new java.util.ArrayList<>();
            long refMaxAllD2 = 0L;
            for (CrownWearTracker.OwnerState st : activeMap.values()) {
                long dx = (long) st.repX - origin, dz = (long) st.repZ - origin;
                long d2 = dx * dx + dz * dz;
                if (d2 > refMaxAllD2) refMaxAllD2 = d2;
                if (!CrownWearTracker.isOwnerProtected(st, origin, origin)) ref.add(st);
            }
            ref.sort((a, b) -> {
                long da = (long) (a.repX - origin) * (a.repX - origin) + (long) (a.repZ - origin) * (a.repZ - origin);
                long db = (long) (b.repX - origin) * (b.repX - origin) + (long) (b.repZ - origin) * (b.repZ - origin);
                return Long.compare(db, da);
            });
            double expectedMaxAll = Math.sqrt(refMaxAllD2);
            double expectedMaxUnprot = Math.hypot((double) ref.get(0).repX - origin, (double) ref.get(0).repZ - origin);

            // k=1 (cut tie on pair), k=2 (1 pair fast path), k=4 (1 pair + cut tie), k=5 (pair + triple),
            // k=7 (pair + triple + pair), k=9 (multi-run + cut tie), k=12 (all unprotected), k=20 (> eligible)
            for (int k : new int[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 20}) {
                for (double rj : new double[]{Double.NEGATIVE_INFINITY, 100.0, 120.0, 179.999999, 180.0, 195.0, 250.0}) {
                    CrownWearTracker.OwnerState[] out = (CrownWearTracker.OwnerState[]) sel4.invoke(t, origin, origin, k, rj);
                    int expLen = Math.min(k, ref.size());
                    boolean expRej = rj != Double.NEGATIVE_INFINITY
                            && (expLen < k || rj >= Math.hypot((double) ref.get(k - 1).repX - origin, (double) ref.get(k - 1).repZ - origin));
                    if (expRej) {
                        assertEquals(0, out.length, "Expected reject at origin=" + origin + " k=" + k + " rj=" + rj);
                    } else {
                        assertEquals(expLen, out.length);
                        for (int i = 0; i < expLen; i++) {
                            assertSame(ref.get(i), out[i], "Mismatch at origin=" + origin + " k=" + k + " rj=" + rj + " i=" + i);
                        }
                    }
                    assertEquals(Double.doubleToLongBits(expectedMaxAll), Double.doubleToLongBits(maxAllField.getDouble(t)));
                    assertEquals(Double.doubleToLongBits(expectedMaxUnprot), Double.doubleToLongBits(maxUnprotField.getDouble(t)));
                }
            }
        }
    }

    @Test void localVerticalWindowPreservesGroundIsLipschitzSmoothAndHasNoHighAltitudeDeadZone() {
        int[] out = new int[2];
        int[] prev = new int[2];

        // 1. Exact reference table for canopyTop = 80 (single tier, minY = -112)
        int[][] expectedTable = {
                {66, 23}, {72, 17}, {76, 13}, {80, 9},
                {81, 10}, {87, 16}, {88, 17}, {89, 17}, {136, 17}, {220, 17}
        };
        for (int[] row : expectedTable) {
            int camY = row[0], expectedCount = row[1];
            assertTrue(LeafFallEngine.computeLocalVerticalBounds(-112, camY, 80, 80, Integer.MIN_VALUE, out));
            assertEquals(expectedCount, out[1] - out[0] + 1, "Block count mismatch at camY=" + camY);
        }

        // 2. Low tree on ground (canopyTop = 70, camY = 66): strictly preserves old 58..70 (13 blocks, NOT 17!)
        assertTrue(LeafFallEngine.computeLocalVerticalBounds(-112, 66, 70, 70, Integer.MIN_VALUE, out));
        assertEquals(58, out[0]);
        assertEquals(70, out[1]);

        // 3. Exhaustive check across >44,000 combinations: negative Y, minY boundary, single-tier & two-tier gaps 3..20
        int checked = 0;
        int[] canopyTops = {-112, -108, -100, -64, -50, -10, 0, 15, 64, 70, 80, 95, 120, 180, 250, 310};
        int[] underGaps = {Integer.MIN_VALUE, 3, 5, 10, 12, 16, 20};
        for (int canopyTop : canopyTops) {
            for (int gap : underGaps) {
                int underTopY = gap == Integer.MIN_VALUE ? Integer.MIN_VALUE : canopyTop - gap;
                if (underTopY != Integer.MIN_VALUE && underTopY < -112) continue;
                int expectedHighTarget = LeafFallEngine.HIGH_CANOPY_DEPTH;
                if (underTopY != Integer.MIN_VALUE) {
                    expectedHighTarget = Math.min(LeafFallEngine.MAX_UNDERSTORY_DEPTH,
                            Math.max(LeafFallEngine.HIGH_CANOPY_DEPTH, (canopyTop - underTopY) + LeafFallEngine.UNDERSTORY_EXTRA_DEPTH));
                }
                boolean havePrev = false;
                for (int camY = -120; camY <= 325; camY++) {
                    boolean ok = LeafFallEngine.computeLocalVerticalBounds(-112, camY, canopyTop, canopyTop, underTopY, out);
                    int low = out[0], high = out[1];
                    checked++;
                    if (camY <= canopyTop) {
                        // Strict bit-exact match with old formula on and below canopyTop
                        int oldLow = Math.max(-112, camY - 8);
                        int oldHigh = Math.min(canopyTop, camY + 40);
                        assertEquals(oldHigh >= oldLow, ok);
                        assertEquals(oldLow, low);
                        assertEquals(oldHigh, high);
                    } else {
                        // Above canopyTop: NEVER a dead zone at any altitude (even +200..+400 blocks above!)
                        assertTrue(ok, "Dead zone above canopyTop=" + canopyTop + " at camY=" + camY);
                        assertEquals(canopyTop, high);
                        if (camY - canopyTop >= expectedHighTarget - 8) {
                            assertEquals(Math.max(-112, canopyTop - expectedHighTarget), low);
                        }
                    }
                    if (havePrev) {
                        assertTrue(Math.abs(low - prev[0]) <= 1,
                                "Discontinuity in low at canopyTop=" + canopyTop + " gap=" + gap + " camY=" + camY
                                        + ": " + prev[0] + " -> " + low);
                        assertTrue(Math.abs(high - prev[1]) <= 1,
                                "Discontinuity in high at canopyTop=" + canopyTop + " gap=" + gap + " camY=" + camY
                                        + ": " + prev[1] + " -> " + high);
                    }
                    prev[0] = low;
                    prev[1] = high;
                    havePrev = true;
                }
            }
        }
        assertTrue(checked > 35_000, "Expected exhaustive vertical sweep, checked=" + checked);

        // 4. Non-leaf fallback (canopyTopY == MIN_VALUE): preserves exact old MOTION_BLOCKING behavior
        assertFalse(LeafFallEngine.computeLocalVerticalBounds(-112, 136, 64, Integer.MIN_VALUE, Integer.MIN_VALUE, out));
        assertTrue(LeafFallEngine.computeLocalVerticalBounds(-112, 66, 64, Integer.MIN_VALUE, Integer.MIN_VALUE, out));
        assertEquals(58, out[0]);
        assertEquals(64, out[1]);
    }

    @Test void canopyIndex256SlotTopYHasNoScratchAliasingHandlesSnowRoofUnderstoryAndRemoveAt() {
        // Build Chunk A (snow-capped leaf at (2,2) Y=80, roofed leaf at (5,5) Y=74 under stone Y=78,
        // understory at (2,2) Y=68) and Chunk B (leaf only at (9,9) Y=71) sharing the SAME BuildScratch!
        BlockState oakLeaf = Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 2);
        BlockState birchLeaf = Blocks.BIRCH_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 2);
        BlockState snow = Blocks.SNOW.defaultBlockState();
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState dirt = Blocks.DIRT.defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();

        ChunkCanopyIndex.BuildScratch sharedScratch = new ChunkCanopyIndex.BuildScratch();

        Map<Long, BlockState> worldA = new HashMap<>();
        worldA.put(BlockPos.asLong(2, 64, 2), dirt);
        worldA.put(BlockPos.asLong(2, 68, 2), birchLeaf); // understory (12-block gap below 80)
        worldA.put(BlockPos.asLong(2, 80, 2), oakLeaf);
        worldA.put(BlockPos.asLong(2, 81, 2), snow);      // snow cap above leaf
        worldA.put(BlockPos.asLong(5, 64, 5), dirt);
        worldA.put(BlockPos.asLong(5, 74, 5), oakLeaf);   // roofed crown beneath solid stone roof
        worldA.put(BlockPos.asLong(5, 78, 5), stone);

        Map<Long, BlockState> worldB = new HashMap<>();
        worldB.put(BlockPos.asLong(25, 64, 9), dirt);
        worldB.put(BlockPos.asLong(25, 71, 9), birchLeaf);

        ChunkCanopyIndex.BlockLookup lookupA = mapLookup(worldA, -64, 319);
        ChunkCanopyIndex.BlockLookup lookupB = mapLookup(worldB, -64, 319);
        ChunkCanopyIndex.BlockLookup lookupEmpty = mapLookup(Map.of(), -64, 319);

        ChunkCanopyIndex.Entry entryA = ChunkCanopyIndex.buildPure(lookupA, 0, 0, 1L, sharedScratch);
        ChunkCanopyIndex.Entry entryB = ChunkCanopyIndex.buildPure(lookupB, 1, 0, 2L, sharedScratch);
        ChunkCanopyIndex.Entry entryEmpty = ChunkCanopyIndex.buildPure(lookupEmpty, 2, 0, 3L, sharedScratch);

        // Zero BuildScratch aliasing between chunks!
        assertNotSame(entryA.topY, entryB.topY);
        assertEquals(256, entryA.topY.length);
        assertEquals(256, entryB.topY.length);
        assertEquals(256, entryEmpty.topY.length);

        assertEquals(80, entryA.upperTopYAtLocal(2, 2)); // snow cap stripped -> exact leaf Y=80
        assertEquals(68, entryA.underTopYAtLocal(2, 2)); // understory preserved
        assertEquals(74, entryA.upperTopYAtLocal(5, 5)); // roofed leaf found below stone Y=78
        assertEquals(Integer.MIN_VALUE, entryA.upperTopYAtLocal(9, 9));

        // Chunk B must NOT inherit Chunk A's stale heights at (2,2) or (5,5)!
        assertEquals(Integer.MIN_VALUE, entryB.upperTopYAtLocal(2, 2));
        assertEquals(Integer.MIN_VALUE, entryB.upperTopYAtLocal(5, 5));
        assertEquals(71, entryB.upperTopYAtLocal(9, 9));
        assertEquals(0, entryEmpty.count);
        assertEquals(Integer.MIN_VALUE, entryEmpty.upperTopYAtLocal(2, 2));

        // Exhaustive removeAt synchronization across a full 256-column chunk in varied deletion patterns
        Map<Long, BlockState> fullChunk = new HashMap<>();
        for (int dz = 0; dz < 16; dz++) {
            for (int dx = 0; dx < 16; dx++) {
                int y = 65 + ((dx * 7 + dz * 13) % 40);
                fullChunk.put(BlockPos.asLong(dx, y, dz), oakLeaf);
            }
        }
        ChunkCanopyIndex.BlockLookup fullLookup = mapLookup(fullChunk, -64, 319);
        java.util.SplittableRandom rng = new java.util.SplittableRandom(0xBEEF256L);
        for (int trial = 0; trial < 16; trial++) {
            ChunkCanopyIndex.Entry e = ChunkCanopyIndex.buildPure(fullLookup, 0, 0, 10L + trial, sharedScratch);
            assertEquals(256, e.count);
            while (e.count > 0) {
                int delIdx = (trial == 0) ? 0 : (trial == 1 ? e.count - 1 : rng.nextInt(e.count));
                int packed = e.xz[delIdx] & 0xFF;
                int ddx = packed >>> 4, ddz = packed & 15;
                e.removeAt(delIdx);
                assertEquals(Integer.MIN_VALUE, e.upperTopYAtLocal(ddx, ddz));
                for (int i = 0; i < e.count; i++) {
                    int p = e.xz[i] & 0xFF;
                    int x = p >>> 4, z = p & 15;
                    int expectedY = 65 + ((x * 7 + z * 13) % 40);
                    assertEquals(expectedY, e.topYForEntry(i, x, z));
                    assertEquals(expectedY, e.upperTopYAtLocal(x, z));
                }
            }
        }
    }

    @Test void windChunkVersionMapEmptyFastPathAndOwnerShelterCacheIsolation() {
        ClientWindState.ChunkVersionMap vm = new ClientWindState.ChunkVersionMap();
        // Empty fast path returns default version 1 without populating maps
        assertEquals(1, vm.getEnv(0, 0));
        assertEquals(1, vm.getEnv(-123, 456));
        assertEquals(1, vm.getFlow(0, 0));
        assertEquals(1, vm.getFlow(999, -888));
        assertTrue(vm.envVersion.isEmpty());
        assertTrue(vm.flowVersion.isEmpty());

        // Bumping env radius affects only +-3 chunks; flow version stays empty fast path
        vm.bumpEnvRadius(10, 20);
        assertEquals(2, vm.getEnv(10, 20));
        assertEquals(2, vm.getEnv(7, 17));
        assertEquals(2, vm.getEnv(13, 23));
        assertEquals(1, vm.getEnv(6, 20));
        assertEquals(1, vm.getEnv(14, 20));
        assertTrue(vm.flowVersion.isEmpty());
        assertEquals(1, vm.getFlow(10, 20));

        // Block edit near chunk border marks exact +-9 block flow reach
        it.unimi.dsi.fastutil.longs.LongOpenHashSet dirtyFlow = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        vm.markBlockFlowDirty(16, 16, dirtyFlow); // reaches [7..25] => chunks 0..1 on both axes
        assertTrue(dirtyFlow.contains(ChunkPos.pack(0, 0)));
        assertTrue(dirtyFlow.contains(ChunkPos.pack(1, 0)));
        assertTrue(dirtyFlow.contains(ChunkPos.pack(0, 1)));
        assertTrue(dirtyFlow.contains(ChunkPos.pack(1, 1)));
        assertFalse(dirtyFlow.contains(ChunkPos.pack(2, 1)));
        assertFalse(dirtyFlow.contains(ChunkPos.pack(-1, 0)));

        for (long ck : dirtyFlow) vm.bumpFlowChunk(ck);
        assertEquals(2, vm.getFlow(1, 1));
        assertEquals(2, vm.getFlow(0, 0));
        assertEquals(1, vm.getFlow(2, 1));

        // Clear restores empty fast path on both maps
        vm.clear();
        assertTrue(vm.envVersion.isEmpty());
        assertTrue(vm.flowVersion.isEmpty());
        assertEquals(1, vm.getEnv(10, 20));
        assertEquals(1, vm.getFlow(1, 1));

        // OwnerTerrainCache keeps stationary shelter cache fields isolated from terrain fields
        CrownWearTracker.OwnerTerrainCache otc = new CrownWearTracker.OwnerTerrainCache();
        assertFalse(otc.valid);
        assertFalse(otc.shelterValid);
        otc.valid = true;
        otc.bx = 32; otc.bz = 48; otc.envVer = 5; otc.clearGen = 2; otc.minStamp = 100;
        otc.shelterValid = true;
        otc.shelterBx = 32; otc.shelterBy = 74; otc.shelterBz = 48;
        otc.shelterFlowVer = 3; otc.shelterClearGen = 2; otc.shelterRayGen = 7;
        otc.cachedShelter = 0.625;
        // Invalidating terrain summary leaves shelter state untouched, and vice versa
        otc.valid = false;
        assertTrue(otc.shelterValid);
        assertEquals(0.625, otc.cachedShelter);
        assertEquals(74, otc.shelterBy);
        assertEquals(7, otc.shelterRayGen);
    }

    @Test void subsystemGatingCoversAllEightToggleCombinationsSlidersAndMinimalStatus() {
        FreshParticleSettings cfg = new FreshParticleSettings();
        net.minecraft.server.level.ParticleStatus[] statuses = net.minecraft.server.level.ParticleStatus.values();
        int[] percents = {0, 100, 300};

        for (boolean leavesOn : new boolean[]{false, true}) {
            for (boolean rainOn : new boolean[]{false, true}) {
                for (boolean firefliesOn : new boolean[]{false, true}) {
                    for (int leafPct : percents) {
                        for (int rainPct : new int[]{0, 100}) {
                            for (int ffPct : new int[]{0, 100}) {
                                cfg.setLeavesEnabled(leavesOn);
                                cfg.setLeafAmountPercent(leafPct);
                                cfg.setPhysicalRainEnabled(rainOn);
                                cfg.setRainDensityPercent(rainPct);
                                cfg.setFirefliesEnabled(firefliesOn);
                                cfg.setFireflyAmountPercent(ffPct);
                                for (var st : statuses) {
                                    boolean notMin = st != net.minecraft.server.level.ParticleStatus.MINIMAL;
                                    boolean expL = leavesOn && leafPct > 0 && notMin;
                                    boolean expR = rainOn && rainPct > 0 && notMin;
                                    boolean expF = firefliesOn && ffPct > 0 && notMin;
                                    assertEquals(expL, ClientWindState.leavesSimulationAllowed(cfg, st));
                                    assertEquals(expR, ClientWindState.rainSimulationAllowed(cfg, st));
                                    assertEquals(expF, ClientWindState.firefliesSimulationAllowed(cfg, st));
                                    assertEquals(expL || expR || expF,
                                            ClientWindState.anyAtmosphereSimulationAllowed(cfg, st));
                                }
                            }
                        }
                    }
                }
            }
        }

        // Lazy LeafCanopySubsystem starts in coldStart mode, deduplicates queue entries, and clears cleanly
        ClientWindState.LeafCanopySubsystem sub = new ClientWindState.LeafCanopySubsystem(1337L);
        assertTrue(sub.coldStart);
        assertNotNull(sub.canopyIndex);
        assertNotNull(sub.crownWear);
        assertNotNull(sub.longRangeMemory);
        long ck1 = ChunkPos.pack(2, 3);
        sub.enqueueChunkIndex(ck1);
        sub.enqueueChunkIndex(ck1);
        assertEquals(1, sub.pendingIndexQueue.size());
        assertEquals(1, sub.pendingIndexSet.size());
        sub.dirtyChunks.add(ck1);
        sub.clear();
        assertTrue(sub.pendingIndexQueue.isEmpty());
        assertTrue(sub.pendingIndexSet.isEmpty());
        assertTrue(sub.dirtyChunks.isEmpty());
        assertEquals(0, sub.crownWear.activeCount());
    }

    private static ChunkCanopyIndex.BlockLookup mapLookup(Map<Long, BlockState> blocks, int minY, int maxY) {
        return new ChunkCanopyIndex.BlockLookup() {
            @Override public boolean isChunkLoaded(int cx, int cz) { return true; }
            @Override public BlockState getBlockState(int x, int y, int z) {
                return blocks.getOrDefault(BlockPos.asLong(x, y, z), Blocks.AIR.defaultBlockState());
            }
            @Override public int getMinY() { return minY; }
            @Override public int getMaxY() { return maxY; }
            @Override public int getMotionBlockingHeight(int x, int z) {
                int top = minY - 1;
                for (var e : blocks.entrySet()) {
                    long p = e.getKey();
                    if (BlockPos.getX(p) == x && BlockPos.getZ(p) == z && !e.getValue().isAir()) {
                        int y = BlockPos.getY(p);
                        if (y > top) top = y;
                    }
                }
                return top;
            }
            @Override public int getMotionBlockingNoLeavesHeight(int x, int z) {
                int top = minY - 1;
                for (var e : blocks.entrySet()) {
                    long p = e.getKey();
                    if (BlockPos.getX(p) == x && BlockPos.getZ(p) == z
                            && !e.getValue().isAir() && LeafVisualProfile.natural(e.getValue()) == null) {
                        int y = BlockPos.getY(p);
                        if (y > top) top = y;
                    }
                }
                return top;
            }
        };
    }
}
