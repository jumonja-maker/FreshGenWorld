package dev.freshgenerator;

import dev.freshgenerator.climate.SnowCover;
import dev.freshgenerator.core.Diagnostics;
import dev.freshgenerator.forest.ForestWorldMemo;
import dev.freshgenerator.hydrology.DecorClearance;
import dev.freshgenerator.hydrology.FastChunkFill;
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

    @Test
    void clearAllStaticCachesEmptiesEveryRegisteredCacheSlotAndMap() throws Exception {
        // Populate representative static caches before stopping.
        Diagnostics.warnOnce("server-stop-retention-test", "synthetic message");
        Map<?, ?> treeQueues = (Map<?, ?>) readStatic(TreeDynamicsScheduler.class, "QUEUES");
        treeQueues.put(null, null); // sentinel in the real world map without retaining a fake ServerLevel
        FreshGenerator.clearAllStaticCaches();
        assertTrue(treeQueues.isEmpty(), "TreeDynamicsScheduler retained work after SERVER_STOPPED");

        // Check every explicitly audited single-slot / map cache field.
        record FieldSpec(Class<?> cls, String name) { }
        List<FieldSpec> mustBeNull = List.of(
                new FieldSpec(DecorClearance.class, "lastNoise"),
                new FieldSpec(CoastFormDressing.class, "lastPatch"),
                new FieldSpec(FreshWorld.class, "last"),
                new FieldSpec(HydrologyDensity.class, "lastField"),
                new FieldSpec(LandformDensity.class, "last"),
                new FieldSpec(WarmForestBand.class, "last"),
                new FieldSpec(CaveRoomDensity.class, "lastModel"),
                new FieldSpec(CaveHallDensity.class, "lastModel"),
                new FieldSpec(MaterialRuleOptimizer.class, "lastBands"),
                new FieldSpec(StrataRule.class, "lastStrata"),
                new FieldSpec(IslandBiomes.class, "lastFields"),
                new FieldSpec(IslandBiomes.class, "lastIndex"),
                new FieldSpec(IslandBiomes.class, "lastSpeckle"),
                new FieldSpec(SurfaceDebris.class, "lastPatches"),
                new FieldSpec(SnowCover.class, "lastField"),
                new FieldSpec(ForestWorldMemo.class, "lastMemo"),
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
        assertTrue(((Map<?, ?>) readStatic(RoadNetwork.class, "NETWORKS")).isEmpty(), "RoadNetwork.NETWORKS not cleared");
        assertTrue(((Collection<?>) readStatic(Diagnostics.class, "SEEN")).isEmpty(), "Diagnostics.SEEN not cleared");
        AtomicReferenceArray<?> skyClip = (AtomicReferenceArray<?>) readStatic(FastChunkFill.class, "SKY_CLIP");
        for (int i = 0; i < skyClip.length(); i++) {
            assertNull(skyClip.get(i), "FastChunkFill.SKY_CLIP[" + i + "] not cleared");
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
