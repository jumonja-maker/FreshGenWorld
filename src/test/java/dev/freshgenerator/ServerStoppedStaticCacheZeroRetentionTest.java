package dev.freshgenerator;

import dev.freshgenerator.climate.SnowCover;
import dev.freshgenerator.core.Diagnostics;
import dev.freshgenerator.forest.ForestWorldMemo;
import dev.freshgenerator.hydrology.DecorClearance;
import dev.freshgenerator.hydrology.FastChunkFill;
import dev.freshgenerator.hydrology.Flat2DSamplerCompiler;
import dev.freshgenerator.hydrology.HydroBiomes;
import dev.freshgenerator.hydrology.HydroDecor;
import dev.freshgenerator.hydrology.HydroIce;
import dev.freshgenerator.hydrology.HydrologyDensity;
import dev.freshgenerator.hydrology.SeaReach;
import dev.freshgenerator.landform.CaveHallDensity;
import dev.freshgenerator.landform.CaveRoomDensity;
import dev.freshgenerator.landform.CoastFormDressing;
import dev.freshgenerator.landform.IslandBiomes;
import dev.freshgenerator.landform.LandformDensity;
import dev.freshgenerator.landform.LandformHeat;
import dev.freshgenerator.landform.MaterialRuleOptimizer;
import dev.freshgenerator.landform.StrataRule;
import dev.freshgenerator.landform.SurfaceDebris;
import dev.freshgenerator.landform.WarmForestBand;
import dev.freshgenerator.road.RoadLanterns;
import dev.freshgenerator.road.RoadNetwork;
import dev.freshgenerator.surface.EcotoneSurfaceRule;
import dev.freshgenerator.tree.DynamicTreeWorldgen;
import dev.freshgenerator.tree.TreeDynamicsScheduler;
import dev.freshgenerator.tree.TreeFeller;
import dev.freshgenerator.tree.TreeSiteSampler;
import dev.freshgenerator.underground.CaveBiomes;
import dev.freshgenerator.underground.CaveDecor;
import dev.freshgenerator.underground.FreshWorld;
import dev.freshgenerator.underground.GeologyOres;
import dev.freshgenerator.underground.IceLavaCraters;
import dev.freshgenerator.underground.IceSprings;
import dev.freshgenerator.underground.UnderLayers;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReferenceArray;

import static org.junit.jupiter.api.Assertions.*;

/** Regression lock for BUG-M01: FreshGenerator.clearAllStaticCaches() (wired to SERVER_STOPPED) releases all static
 * MRU/per-world cache slots and maps so closed worlds, RandomStates, HydroFields, and GradientNoises are never retained. */
class ServerStoppedStaticCacheZeroRetentionTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }
    private static Object readStatic(Class<?> cls, String fieldName) throws Exception {
        Field f = cls.getDeclaredField(fieldName);
        f.setAccessible(true);
        return f.get(null);
    }

    @SuppressWarnings("unchecked")
    @Test
    void clearAllStaticCachesEmptiesEveryRegisteredCacheSlotAndMap() throws Exception {
        // Populate representative static & per-worker caches before stopping so clearing is genuinely exercised.
        Diagnostics.warnOnce("server-stop-retention-test", "synthetic message");
        Map<Object, Object> treeQueues = (Map<Object, Object>) readStatic(TreeDynamicsScheduler.class, "QUEUES");
        treeQueues.put(null, null);
        var decorNoiseMethod = DecorClearance.class.getDeclaredMethod("noiseOf", long.class);
        decorNoiseMethod.setAccessible(true);
        assertNotNull(decorNoiseMethod.invoke(null, 42L));
        assertNotNull(readStatic(DecorClearance.class, "lastNoise"), "precondition: DecorClearance.lastNoise populated");
        Map<Object, Object> strataModels = (Map<Object, Object>) readStatic(StrataRule.class, "MODELS");
        strataModels.put(12345L, new dev.freshgenerator.core.Strata(12345L));
        assertFalse(strataModels.isEmpty(), "precondition: StrataRule.MODELS populated");
        Map<Object, Object> structCache = (Map<Object, Object>) readStatic(Flat2DSamplerCompiler.class, "STRUCT_CACHE");
        structCache.put(999, List.of());
        assertFalse(structCache.isEmpty(), "precondition: Flat2DSamplerCompiler.STRUCT_CACHE populated");
        AtomicLong lanternFailures = (AtomicLong) readStatic(RoadLanterns.class, "FAILURES");
        lanternFailures.incrementAndGet();
        assertEquals(1L, RoadLanterns.failures(), "precondition: RoadLanterns.FAILURES populated");
        Map<Object, Object> hydroPointMemos = (Map<Object, Object>) readStatic(HydroBiomes.class, "POINT_MEMOS");
        hydroPointMemos.put(Thread.currentThread(), new Object());
        assertFalse(hydroPointMemos.isEmpty(), "precondition: HydroBiomes.POINT_MEMOS populated");
        ThreadLocal<?> roadCacheTl = (ThreadLocal<?>) readStatic(DynamicTreeWorldgen.class, "roadsByWorker");
        Object roadCacheSample = roadCacheTl.get();
        assertNotNull(roadCacheSample, "precondition: DynamicTreeWorldgen.roadsByWorker populated");
        Map<?, ?> roadCaches = (Map<?, ?>) readStatic(DynamicTreeWorldgen.class, "ROAD_CACHES");
        assertFalse(roadCaches.isEmpty(), "precondition: DynamicTreeWorldgen.ROAD_CACHES populated");
        ThreadLocal<?> hydroScratchTl = (ThreadLocal<?>) readStatic(HydroDecor.class, "SCRATCH");
        Object hydroScratchSample = hydroScratchTl.get();
        assertNotNull(hydroScratchSample, "precondition: HydroDecor.SCRATCH populated");
        Map<?, ?> hydroScratches = (Map<?, ?>) readStatic(HydroDecor.class, "SCRATCHES");
        assertFalse(hydroScratches.isEmpty(), "precondition: HydroDecor.SCRATCHES populated");

        FreshGenerator.clearAllStaticCaches();
        assertTrue(treeQueues.isEmpty(), "TreeDynamicsScheduler retained work after SERVER_STOPPED");
        assertTrue(strataModels.isEmpty(), "StrataRule.MODELS not cleared");
        assertTrue(structCache.isEmpty(), "Flat2DSamplerCompiler.STRUCT_CACHE not cleared");
        assertTrue(((Map<?, ?>) readStatic(Flat2DSamplerCompiler.class, "CACHE")).isEmpty(), "Flat2DSamplerCompiler.CACHE not cleared");
        assertEquals(0L, RoadLanterns.failures(), "RoadLanterns.FAILURES not reset");
        assertTrue(hydroPointMemos.isEmpty(), "HydroBiomes.POINT_MEMOS not cleared");
        assertTrue(roadCaches.isEmpty(), "DynamicTreeWorldgen.ROAD_CACHES not cleared");
        assertTrue(hydroScratches.isEmpty(), "HydroDecor.SCRATCHES not cleared");
        // Verify captured worker buffers themselves were wiped too.
        Field prf = roadCacheSample.getClass().getDeclaredField("pieceRegion");
        prf.setAccessible(true);
        assertNull(((java.lang.ref.WeakReference<?>) prf.get(roadCacheSample)).get(), "RoadCache.pieceRegion not cleared");
        Field rpf = roadCacheSample.getClass().getDeclaredField("regionPieces");
        rpf.setAccessible(true);
        assertTrue(((List<?>) rpf.get(roadCacheSample)).isEmpty(), "RoadCache.regionPieces not cleared");
        Field cf = hydroScratchSample.getClass().getDeclaredField("cols");
        cf.setAccessible(true);
        assertNull(cf.get(hydroScratchSample), "HydroDecor.Scratch.cols not cleared");

        // Check every explicitly audited single-slot / map cache field.
        record FieldSpec(Class<?> cls, String name) { }
        List<FieldSpec> mustBeNull = List.of(
                new FieldSpec(DecorClearance.class, "lastNoise"),
                new FieldSpec(CoastFormDressing.class, "lastPatch"),
                new FieldSpec(FreshWorld.class, "last"),
                new FieldSpec(HydrologyDensity.class, "lastField"),
                new FieldSpec(HydroBiomes.class, "lastRivers"),
                new FieldSpec(LandformDensity.class, "last"),
                new FieldSpec(WarmForestBand.class, "last"),
                new FieldSpec(CaveRoomDensity.class, "lastModel"),
                new FieldSpec(MaterialRuleOptimizer.class, "lastBands"),
                new FieldSpec(StrataRule.class, "lastStrata"),
                new FieldSpec(IslandBiomes.class, "lastFields"),
                new FieldSpec(IslandBiomes.class, "lastIndex"),
                new FieldSpec(IslandBiomes.class, "lastSpeckle"),
                new FieldSpec(SurfaceDebris.class, "lastPatches"),
                new FieldSpec(SnowCover.class, "lastField"),
                new FieldSpec(ForestWorldMemo.class, "lastMemo"),
                new FieldSpec(TreeSiteSampler.class, "last"),
                new FieldSpec(TreeFeller.class, "lastWork"),
                new FieldSpec(CaveBiomes.class, "lastHolders"),
                new FieldSpec(Class.forName("dev.freshgenerator.underground.GeologyOres$Ores"), "last"),
                new FieldSpec(GeologyOres.class, "replaced"),
                new FieldSpec(IceSprings.class, "lookup"),
                new FieldSpec(IceLavaCraters.class, "last"),
                new FieldSpec(UnderLayers.class, "last"),
                new FieldSpec(FastChunkFill.class, "lastSkyClip"),
                new FieldSpec(FastChunkFill.class, "lastHeightCache"),
                new FieldSpec(RoadNetwork.class, "lastNetwork")
        );
        for (FieldSpec spec : mustBeNull) {
            assertNull(readStatic(spec.cls, spec.name),
                    spec.cls.getSimpleName() + "." + spec.name + " retained a reference after SERVER_STOPPED");
        }

        // Check static maps/sets/arrays that must be empty after SERVER_STOPPED.
        AtomicReferenceArray<?> caveNoises = (AtomicReferenceArray<?>) readStatic(CaveDecor.class, "NOISES");
        for (int i = 0; i < caveNoises.length(); i++) {
            assertNull(caveNoises.get(i), "CaveDecor.NOISES[" + i + "] not cleared");
        }
        AtomicReferenceArray<?> seaReachLast = (AtomicReferenceArray<?>) readStatic(SeaReach.class, "LAST");
        for (int i = 0; i < seaReachLast.length(); i++) {
            assertNull(seaReachLast.get(i), "SeaReach.LAST[" + i + "] not cleared");
        }
        AtomicReferenceArray<?> debrisClimate = (AtomicReferenceArray<?>) readStatic(SurfaceDebris.class, "LAST_CLIMATE");
        for (int i = 0; i < debrisClimate.length(); i++) {
            assertNull(debrisClimate.get(i), "SurfaceDebris.LAST_CLIMATE[" + i + "] not cleared");
        }
        assertTrue(((Map<?, ?>) readStatic(CaveHallDensity.class, "MODELS")).isEmpty(), "CaveHallDensity.MODELS not cleared");
        assertTrue(((Map<?, ?>) readStatic(RoadNetwork.class, "NETWORKS")).isEmpty(), "RoadNetwork.NETWORKS not cleared");
        assertTrue(((Collection<?>) readStatic(Diagnostics.class, "SEEN")).isEmpty(), "Diagnostics.SEEN not cleared");
        AtomicReferenceArray<?> skyClip = (AtomicReferenceArray<?>) readStatic(FastChunkFill.class, "SKY_CLIP");
        for (int i = 0; i < skyClip.length(); i++) {
            assertNull(skyClip.get(i), "FastChunkFill.SKY_CLIP[" + i + "] not cleared");
        }

        // Verify HydroLakes pooled FillScratch buffers are cleared on SERVER_STOPPED.
        Class<?> hydroLakes = Class.forName("dev.freshgenerator.core.hydro.HydroLakes");
        for (Object sc : (Collection<?>) readStatic(hydroLakes, "SCRATCHES")) {
            Field bitsF = sc.getClass().getDeclaredField("bits");
            bitsF.setAccessible(true);
            assertNull(bitsF.get(sc), "HydroLakes.FillScratch.bits retained buffer after SERVER_STOPPED");
        }

        // Verify referenced classes' clear methods are all safely idempotent on repeated calls.
        assertDoesNotThrow(() -> {
            HydroBiomes.clearPointMemos();
            HydroIce.clearOnStop();
            LandformHeat.clearOnStop();
            TreeSiteSampler.clearOnStop();
            DynamicTreeWorldgen.clearOnStop();
            TreeFeller.clearCache();
            TreeDynamicsScheduler.clearOnStop();
            EcotoneSurfaceRule.clearOnStop();
            FreshGenerator.clearAllStaticCaches();
        });

        // Sanity check that no non-final static field on the 4 newly-wired classes holds a non-null cache.
        for (Class<?> cls : List.of(DecorClearance.class, CoastFormDressing.class, FreshWorld.class)) {
            for (Field f : cls.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) && !Modifier.isFinal(f.getModifiers())) {
                    f.setAccessible(true);
                    assertNull(f.get(null), cls.getSimpleName() + "." + f.getName() + " must be null after clear");
                }
            }
        }
    }
}
