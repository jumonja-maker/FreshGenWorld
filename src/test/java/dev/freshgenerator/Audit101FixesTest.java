package dev.freshgenerator;

import dev.freshgenerator.climate.SnowCover;
import dev.freshgenerator.client.FreshWorldEditorScreen;
import dev.freshgenerator.client.FreshWorldUiBridge;
import dev.freshgenerator.core.SnowLine;
import dev.freshgenerator.core.hydro.HydroClimate;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroInputs;
import dev.freshgenerator.core.hydro.HydroModel;
import dev.freshgenerator.core.tree.FreshWorldConfig;
import dev.freshgenerator.ice.GlacialSurface;
import dev.freshgenerator.tree.TreeSiteSampler;
import dev.freshgenerator.underground.FreshWorldSettings;
import dev.freshgenerator.village.VillageTerrainPlan;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Targeted regression suite covering the 1.0.1 audit fixes (#01-#16).
 */
class Audit101FixesTest {
    @BeforeAll
    static void bootstrapMinecraftRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    // ---- #01 Dedicated server template adoption (NTFS-safe, strict JSON, never overwrites) ----

    @Test
    void dedicatedTemplateAdoptionIsAtomicSafeAndNeverOverwritesPersonalConfig(@TempDir Path dir) throws Exception {
        Path world = dir.resolve("world");
        Files.createDirectories(world);
        Path template = dir.resolve("freshgenerator_world_default.json");

        // Missing template -> NO_TEMPLATE
        assertEquals(FreshWorldSettings.AdoptResult.NO_TEMPLATE,
                FreshWorldSettings.adoptDedicatedTemplateIfNew(world, template));
        assertFalse(Files.exists(FreshWorldSettings.worldConfigFile(world)));

        // Invalid templates (blank, JSON array, JSON primitive, invalid syntax)
        for (String bad : List.of("", "   ", "[]", "123", "\"hello\"", "{bad")) {
            Files.writeString(template, bad, StandardCharsets.UTF_8);
            assertEquals(FreshWorldSettings.AdoptResult.INVALID_TEMPLATE,
                    FreshWorldSettings.adoptDedicatedTemplateIfNew(world, template),
                    "Bad template should be rejected: " + bad);
            assertFalse(Files.exists(FreshWorldSettings.worldConfigFile(world)),
                    "Rejected template must not create world config");
            try (var stream = Files.list(world)) {
                assertEquals(0, stream.count(), "Rejected template must leave zero temp files behind");
            }
        }

        // Strict villageSpreadFormulaVersion parsing: fractional 1.5 and out-of-range values never silently truncate to 1
        assertEquals(FreshWorldConfig.VILLAGE_FORMULA_EXACT,
                FreshWorldSettings.fromJson("{\"villages\":{\"villageSpreadFormulaVersion\":1.5}}", FreshWorldConfig.VILLAGE_FORMULA_EXACT)
                        .villageSpreadFormulaVersion());
        assertEquals(FreshWorldConfig.VILLAGE_FORMULA_LEGACY,
                FreshWorldSettings.fromJson("{\"villages\":{\"villageSpreadFormulaVersion\":1.5}}", FreshWorldConfig.VILLAGE_FORMULA_LEGACY)
                        .villageSpreadFormulaVersion());
        assertEquals(FreshWorldConfig.VILLAGE_FORMULA_EXACT,
                FreshWorldSettings.fromJson("{\"villages\":{\"villageSpreadFormulaVersion\":2}}", FreshWorldConfig.VILLAGE_FORMULA_LEGACY)
                        .villageSpreadFormulaVersion());
        assertEquals(FreshWorldConfig.VILLAGE_FORMULA_LEGACY,
                FreshWorldSettings.fromJson("{\"villages\":{\"villageSpreadFormulaVersion\":99}}", FreshWorldConfig.VILLAGE_FORMULA_LEGACY)
                        .villageSpreadFormulaVersion());

        // Valid template without explicit formulaVersion -> adopted as v2 (EXACT)
        Files.writeString(template,
                "{\"terrain\":{\"mountainScalePercent\":145},\"villages\":{\"villageFrequencyPercent\":75}}",
                StandardCharsets.UTF_8);
        assertEquals(FreshWorldSettings.AdoptResult.ADOPTED,
                FreshWorldSettings.adoptDedicatedTemplateIfNew(world, template));
        Path target = FreshWorldSettings.worldConfigFile(world);
        assertTrue(Files.isRegularFile(target));
        FreshWorldConfig loaded = FreshWorldSettings.loadForWorld(world, true);
        assertEquals(145, loaded.mountainScalePercent());
        assertEquals(75, loaded.villageFrequencyPercent());
        assertEquals(FreshWorldConfig.VILLAGE_FORMULA_EXACT, loaded.villageSpreadFormulaVersion());

        // Existing personal config must NEVER be overwritten even if template changes
        String personalBytes = Files.readString(target, StandardCharsets.UTF_8);
        Files.writeString(template, "{\"terrain\":{\"mountainScalePercent\":200}}", StandardCharsets.UTF_8);
        assertEquals(FreshWorldSettings.AdoptResult.ALREADY_EXISTS,
                FreshWorldSettings.adoptDedicatedTemplateIfNew(world, template));
        assertEquals(personalBytes, Files.readString(target, StandardCharsets.UTF_8));

        // Existing corrupt config in world must ALSO never be overwritten by adoption
        Path worldCorrupt = dir.resolve("world_corrupt");
        Files.createDirectories(worldCorrupt);
        Path corruptTarget = FreshWorldSettings.worldConfigFile(worldCorrupt);
        Files.writeString(corruptTarget, "{corrupt-user-file", StandardCharsets.UTF_8);
        assertEquals(FreshWorldSettings.AdoptResult.ALREADY_EXISTS,
                FreshWorldSettings.adoptDedicatedTemplateIfNew(worldCorrupt, template));
        assertEquals("{corrupt-user-file", Files.readString(corruptTarget, StandardCharsets.UTF_8));

        // Legacy 1.0.0 world config without villageSpreadFormulaVersion loads as v1 (LEGACY)
        Path legacyWorld = dir.resolve("legacy_world");
        Files.createDirectories(legacyWorld);
        Files.writeString(FreshWorldSettings.worldConfigFile(legacyWorld),
                "{\"villages\":{\"villageFrequencyPercent\":50}}", StandardCharsets.UTF_8);
        FreshWorldConfig legacyCfg = FreshWorldSettings.loadForWorld(legacyWorld, false);
        assertEquals(50, legacyCfg.villageFrequencyPercent());
        assertEquals(FreshWorldConfig.VILLAGE_FORMULA_LEGACY, legacyCfg.villageSpreadFormulaVersion());
    }

    // ---- #02 CaveHallDensity GC leak check without calling clearOnStop() ----

    @Test
    void caveHallDensityModelHasNoThreadLocalsOrStaticRetainersAndReleasesOnGc() throws Exception {
        Class<?> densityClass = Class.forName("dev.freshgenerator.landform.CaveHallDensity");
        for (Field f : densityClass.getDeclaredFields()) {
            assertNotEquals("BOUND", f.getName(), "Legacy static BOUND map must be removed");
            assertNotEquals("lastModel", f.getName(), "Legacy static lastModel cache must be removed");
        }
        Class<?> modelClass = Class.forName("dev.freshgenerator.landform.CaveHallDensity$Model");
        for (Field f : modelClass.getDeclaredFields()) {
            assertNotEquals(ThreadLocal.class, f.getType(),
                    "CaveHallDensity.Model must not hold instance ThreadLocal field: " + f.getName());
        }

        // Construct a real Model, invoke worker() from a long-lived alive thread, drop all strong refs,
        // and confirm GC collects Model WITHOUT calling clearOnStop()!
        HydroInputs flat = new HydroInputs() {
            @Override public double height(int x, int z) { return 70.0; }
            @Override public double continents(int x, int z) { return 0.3; }
            @Override public double temperature(int x, int z) { return 0.0; }
            @Override public double moisture(int x, int z) { return 0.0; }
            @Override public double erosion(int x, int z) { return 0.0; }
        };
        HydroField field = new HydroField(new HydroModel(flat, 7L, true), true);
        Constructor<?> ctor = modelClass.getDeclaredConstructors()[0];
        ctor.setAccessible(true);
        Method workerMethod = modelClass.getDeclaredMethod("worker");
        workerMethod.setAccessible(true);

        ReferenceQueue<Object> queue = new ReferenceQueue<>();
        WeakReference<Object> weakModel;
        CountDownLatch touched = new CountDownLatch(1);
        CountDownLatch releaseThread = new CountDownLatch(1);
        Thread longLivedWorker;
        {
            Object model = ctor.newInstance(
                    null, field, null, null, null, null, null, null, null, null, null, null, null, null, null, false, null);
            weakModel = new WeakReference<>(model, queue);
            Object[] holder = new Object[] { model };
            longLivedWorker = new Thread(() -> {
                try {
                    assertNotNull(workerMethod.invoke(holder[0]));
                } catch (Throwable t) {
                    throw new RuntimeException(t);
                } finally {
                    holder[0] = null;
                    touched.countDown();
                }
                try {
                    releaseThread.await(15, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) { }
            }, "fg-leak-check-worker");
            longLivedWorker.start();
            assertTrue(touched.await(5, TimeUnit.SECONDS));
            model = null;
        }

        try {
            boolean collected = false;
            for (int i = 0; i < 30 && !collected; i++) {
                System.gc();
                if (queue.remove(100) != null || weakModel.get() == null) {
                    collected = true;
                }
            }
            assertTrue(collected, "CaveHallDensity.Model must be GC-reclaimed even while worker thread stays alive and clearOnStop() is not called");
        } finally {
            releaseThread.countDown();
            longLivedWorker.join(5000);
        }
    }

    // ---- #03 Dry-only HydroModel setting() exactness (0 tiles) + strict concurrent tile cap ----

    @Test
    void dryOnlyHydroModelMatchesSampleNodeSettingExactlyWithZeroTilesAndRespectsConcurrentTileCap() throws Exception {
        HydroInputs varied = new HydroInputs() {
            @Override public double height(int x, int z) { return 72.0 + 45.0 * Math.sin(x * 0.0021) + 38.0 * Math.cos(z * 0.0019); }
            @Override public double continents(int x, int z) { return 0.35 + 0.35 * Math.sin((x + z) * 0.0013); }
            @Override public double temperature(int x, int z) { return Math.sin(x * 0.0031) * 0.9; }
            @Override public double moisture(int x, int z) { return Math.cos(z * 0.0027) * 0.9; }
            @Override public double erosion(int x, int z) { return Math.sin((x - z) * 0.0017) * 0.8; }
        };

        HydroModel dryModel = new HydroModel(varied, 99123L, true);
        assertTrue(dryModel.isDryOnly());
        HydroModel wetRef = new HydroModel(varied, 99123L, false);
        HydroField dryField = new HydroField(new HydroModel(varied, 99123L, false), true);
        assertTrue(dryField.model().isDryOnly(), "HydroField(model, true) must coerce model to dryOnly");

        // 4,096 distinct macro nodes across climates — exact match with full wet HydroModel.setting() and 0 tiles built
        int checked = 0;
        int distinctMask = 0;
        for (int ix = -32; ix < 32; ix++) {
            for (int iz = -32; iz < 32; iz++) {
                int nx = ix * 3;
                int nz = iz * 3;
                long key = ((long) nx << 32) | (nz & 0xffffffffL);
                HydroClimate.Setting expected = wetRef.setting(key);
                HydroClimate.Setting actual = dryModel.setting(key);
                assertEquals(expected, actual, "Mismatch at node (" + nx + "," + nz + ")");
                HydroClimate.Setting fieldSetting = dryField.settingAt(nx * HydroModel.SPACING, nz * HydroModel.SPACING);
                assertEquals(expected, fieldSetting);
                distinctMask |= 1 << actual.ordinal();
                checked++;
            }
        }
        assertEquals(4096, checked);
        assertTrue(Integer.bitCount(distinctMask) >= 3, "Test must exercise multiple climate settings, got mask=" + distinctMask);
        assertEquals(0, dryModel.tilesCached(), "Dry-only setting() must NEVER build full drainage tiles");
        assertEquals(0, dryField.model().tilesCached(), "Dry-only HydroField.settingAt() must NEVER build full drainage tiles");

        // Concurrent tile cap check: direct tile() calls on dryOnly model never exceed MAX_MODEL_TILES (2048)
        HydroModel capModel = new HydroModel(varied, 555L, true);
        Method tileMethod = HydroModel.class.getDeclaredMethod("tile", long.class);
        tileMethod.setAccessible(true);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Void>> tasks = new ArrayList<>();
            for (int t = 0; t < 8; t++) {
                final int tid = t;
                tasks.add(() -> {
                    for (int k = 0; k < 310; k++) {
                        int ni = (tid * 400 + k) * HydroModel.TILE;
                        int nj = ((tid * 31 + k) & 15) * HydroModel.TILE;
                        long nodeKey = ((long) ni << 32) | (nj & 0xffffffffL);
                        assertNotNull(tileMethod.invoke(capModel, nodeKey));
                        int size = capModel.tilesCached();
                        assertTrue(size <= 2048, "HydroModel dryOnly tile cache overflowed cap: " + size);
                    }
                    return null;
                });
            }
            for (Future<Void> f : pool.invokeAll(tasks)) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }
        assertTrue(capModel.tilesCached() <= 2048, "Final tile cache exceeded 2048: " + capModel.tilesCached());
    }

    // ---- #04 Recreate path resolution & tempDir-bound RecreateTransfer ----

    @Test
    void recreatePathResolutionAndTransferTokenHandleEdgeCases(@TempDir Path savesDir) throws Exception {
        // Normal world: <saves>/MyWorld/datapacks -> <saves>/MyWorld
        Path normalWorld = savesDir.resolve("MyWorld");
        Files.createDirectories(normalWorld.resolve("datapacks"));
        Files.writeString(normalWorld.resolve("level.dat"), "stub", StandardCharsets.UTF_8);
        assertEquals(normalWorld, FreshWorldSettings.resolveWorldRootFromRecreatePath(normalWorld.resolve("datapacks")));

        // World literally named "datapacks":
        // Case A: <saves>/datapacks (level.dat inside it, none in savesDir) -> <saves>/datapacks
        Path namedDatapacks = savesDir.resolve("datapacks");
        Files.createDirectories(namedDatapacks.resolve("datapacks"));
        Files.writeString(namedDatapacks.resolve("level.dat"), "stub", StandardCharsets.UTF_8);
        assertEquals(namedDatapacks, FreshWorldSettings.resolveWorldRootFromRecreatePath(namedDatapacks));
        // Case B: <saves>/datapacks/datapacks -> <saves>/datapacks
        assertEquals(namedDatapacks, FreshWorldSettings.resolveWorldRootFromRecreatePath(namedDatapacks.resolve("datapacks")));

        // Root path (getFileName() == null) must never throw NPE
        Path root = savesDir.getRoot();
        if (root != null) {
            assertEquals(root, FreshWorldSettings.resolveWorldRootFromRecreatePath(root));
        }
        assertNull(FreshWorldSettings.resolveWorldRootFromRecreatePath(null));

        // RecreateTransfer tempDir binding
        FreshWorldConfig cfg = FreshWorldConfig.builder().mountainScalePercent(170).build();
        Path tempA = savesDir.resolve("tempA");
        Path tempB = savesDir.resolve("tempB");
        FreshWorldUiBridge.RecreateTransfer.clear();
        FreshWorldUiBridge.RecreateTransfer.setPending(tempA, cfg);
        assertNull(FreshWorldUiBridge.RecreateTransfer.consumeIfMatching(tempB),
                "Mismatched tempDir must NOT consume pending recreate config");
        assertNull(FreshWorldUiBridge.RecreateTransfer.consumeIfMatching(tempA),
                "Mismatched attempt must clear stale pending entry");

        FreshWorldUiBridge.RecreateTransfer.setPending(tempA, cfg);
        assertEquals(cfg, FreshWorldUiBridge.RecreateTransfer.consumeIfMatching(tempA));
        assertNull(FreshWorldUiBridge.RecreateTransfer.consumeIfMatching(tempA), "Must consume once");

        // Null tempDir (vanilla world with no custom datapacks) matches null only
        FreshWorldUiBridge.RecreateTransfer.setPending(null, cfg);
        assertEquals(cfg, FreshWorldUiBridge.RecreateTransfer.consumeIfMatching(null));
        FreshWorldUiBridge.RecreateTransfer.setPending(null, cfg);
        FreshWorldUiBridge.RecreateTransfer.clear();
        assertNull(FreshWorldUiBridge.RecreateTransfer.consumeIfMatching(null));
    }

    // ---- #11 GlacialSurface & TreeSiteSampler snowMargin respect SnowCover.Field curve overrides ----

    @Test
    void glacialAndTreeSnowMarginHonorCustomSnowCurveAndMatchDefaultZeroUlp() throws Exception {
        SnowCover.Field defaultField = (x, z) -> -0.10;
        SnowCover.Field higherSnowLine = new SnowCover.Field() {
            @Override public double temperature(int x, int z) { return -0.10; }
            @Override public double coolingFactor() { return 0.50; }
            @Override public int snowOffsetBlocks() { return 40; }
        };
        SnowCover.Field lowerSnowLine = new SnowCover.Field() {
            @Override public double temperature(int x, int z) { return -0.10; }
            @Override public double coolingFactor() { return 1.80; }
            @Override public int snowOffsetBlocks() { return -35; }
        };

        // Check TreeSiteSampler.snowMargin
        double treeDef = TreeSiteSampler.snowMargin(defaultField, 120, 140, -80, -112, 319);
        double treeHigh = TreeSiteSampler.snowMargin(higherSnowLine, 120, 140, -80, -112, 319);
        double treeLow = TreeSiteSampler.snowMargin(lowerSnowLine, 120, 140, -80, -112, 319);
        assertTrue(treeHigh > treeDef + 30.0,
                "Higher snow line / weaker cooling must push snow margin upward: high=" + treeHigh + " def=" + treeDef);
        assertTrue(treeLow < treeDef - 25.0,
                "Lower snow line / stronger cooling must lower snow margin: low=" + treeLow + " def=" + treeDef);
        assertEquals(96.0, TreeSiteSampler.snowMargin(null, 120, 140, -80, -112, 319));

        // Check GlacialSurface$Environment.snowMargin(SnowCover.Field, int, int, double) via reflection
        Class<?> fieldClass = Class.forName("dev.freshgenerator.ice.GlacialSurface$Environment");
        Method glacialMargin = fieldClass.getDeclaredMethod("snowMargin", SnowCover.Field.class, int.class, int.class, double.class);
        glacialMargin.setAccessible(true);

        double gDef = (double) glacialMargin.invoke(null, defaultField, 120, -80, 180.0);
        double expectedDefaultY = Math.floor(180.0) + 1 + SnowLine.EDGE * SnowLine.edge(120, -80);
        double expectedDefault = SnowLine.threshold(-0.10, expectedDefaultY)
                - (SnowLine.effective(-0.10, expectedDefaultY) + SnowLine.PATCH * SnowLine.patch(120, -80));
        assertEquals(expectedDefault, gDef, 0.0, "Default snowMargin must match SnowLine with 0 ULP drift");

        double gHigh = (double) glacialMargin.invoke(null, higherSnowLine, 120, -80, 180.0);
        double gLow = (double) glacialMargin.invoke(null, lowerSnowLine, 120, -80, 180.0);
        assertTrue(gHigh < gDef, "Higher snow line must make glacial frost margin less snowy at Y=180");
        assertTrue(gLow > gDef, "Lower snow line must make glacial frost margin snowier at Y=180");
    }

    // ---- #12 VillageTerrainPlan.wall obeys villageDetailsEnabled ----

    @Test
    void villageTerrainPlanEmptyReturnsNullWall() {
        assertNull(VillageTerrainPlan.EMPTY.wall(0, 70, 0));
    }

    // ---- #15 External terrain preview subtitle matches all 8 combinations of the 3 flags ----

    @Test
    void externalPreviewSubtitleCoversAllEightFlagCombinations() {
        for (boolean yield : new boolean[] { false, true }) {
            for (boolean foreignLiving : new boolean[] { false, true }) {
                for (boolean dynTrees : new boolean[] { false, true }) {
                    FreshWorldConfig cfg = FreshWorldConfig.builder()
                            .yieldTerrainToExternalMod(yield)
                            .allowLivingSystemsOnForeignTerrain(foreignLiving)
                            .dynamicTreesEnabled(dynTrees)
                            .build();
                    String key = FreshWorldEditorScreen.externalPreviewSubtitleKey(cfg);
                    String expected = (foreignLiving && dynTrees)
                            ? "worldeditor.freshgenerator.preview.external_living_on"
                            : "worldeditor.freshgenerator.preview.external_living_off";
                    assertEquals(expected, key,
                            "Mismatch for yield=" + yield + " foreign=" + foreignLiving + " dynTrees=" + dynTrees);
                }
            }
        }
        assertEquals("worldeditor.freshgenerator.preview.external_living_off",
                FreshWorldEditorScreen.externalPreviewSubtitleKey(null));
    }
}
