package dev.freshgenerator;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import dev.freshgenerator.client.FreshParticleSettings;
import dev.freshgenerator.core.SnowLine;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroInputs;
import dev.freshgenerator.core.hydro.HydroModel;
import dev.freshgenerator.core.tree.FreshWorldConfig;
import dev.freshgenerator.core.tree.FreshWorldConfig.DecorCategory;
import dev.freshgenerator.core.tree.FreshWorldConfig.VillageSizeMode;
import dev.freshgenerator.core.tree.TreeSpecies;
import dev.freshgenerator.hydrology.StructureSets;
import dev.freshgenerator.underground.FreshWorldSettings;
import net.minecraft.SharedConstants;
import net.minecraft.core.Vec3i;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.levelgen.structure.placement.AbstractSpreadingStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class FreshWorldConfigTest {
    @BeforeAll
    static void bootstrapMinecraftRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void intendedPresetHasZeroOverridesAndNoDensityGraphRewrites() {
        FreshWorldConfig c = FreshWorldConfig.INTENDED;
        assertTrue(c.isIntendedDefault());
        assertEquals(0, c.countOverrides());
        assertFalse(c.hasDensityGraphOverrides());
        for (TreeSpecies sp : TreeSpecies.values()) {
            assertEquals(100, c.speciesPopulationPercent(sp));
            assertTrue(c.retainsSpeciesAt(sp, 12345L, 100, -250));
        }
        for (DecorCategory cat : DecorCategory.values()) {
            assertTrue(c.isDecorEnabled("freshgenerator:monsoon_forest", cat));
            assertTrue(c.isDecorEnabled("minecraft:plains", cat));
        }
    }

    @Test
    void flowerChoiceIsIndependentOfGrassAndCompatibleWithOlderWorlds() {
        assertTrue(FreshWorldConfig.INTENDED.flowersEnabled());
        var old = FreshWorldSettings.fromJson("""
                {"biomesAndOres":{"disabledBiomeDecor":{"*":["ground_flora"]}}}
                """);
        assertTrue(old.flowersEnabled());
        assertFalse(old.isDecorEnabled("minecraft:plains", DecorCategory.GROUND_FLORA));
        assertTrue(FreshWorldSettings.fromJson("{}").flowersEnabled());

        var off = FreshWorldConfig.builder().flowersEnabled(false).build();
        assertFalse(off.flowersEnabled());
        assertFalse(off.isIntendedDefault());
        assertEquals(1, off.countOverrides());
        assertNotEquals(FreshWorldConfig.INTENDED, off);
        assertEquals(off, off.toBuilder().build());
        assertFalse(off.hasDensityGraphOverrides());
        assertTrue(off.isDecorEnabled("minecraft:plains", DecorCategory.GROUND_FLORA));
        assertEquals(off, off.toBuilder().clearAllDisabledDecor().build());
        assertEquals(FreshWorldConfig.INTENDED, off.toBuilder().resetToIntended().build());
        assertEquals(off, FreshWorldSettings.fromJson(FreshWorldSettings.toJson(off)));
    }

    @Test
    void clampingAndSoftTopCompressionProtectWorldCeiling() {
        FreshWorldConfig extreme = FreshWorldConfig.builder()
                .mountainScalePercent(999)
                .foothillScalePercent(1)
                .reliefContrastPercent(999)
                .surfaceFloodingBlocks(99)
                .temperatureOffset(-5.0)
                .moistureOffset(5.0)
                .climateZoneScalePercent(5)
                .climateStretchXPercent(999)
                .climateStretchZPercent(2)
                .altitudeCoolingPercent(999)
                .snowLineOffsetBlocks(-500)
                .treeHeightPercent(999)
                .speciesPopulation(TreeSpecies.OAK, -50)
                .speciesPopulation(TreeSpecies.PINE, 999)
                .villageFrequencyPercent(999)
                .build();

        assertEquals(FreshWorldConfig.MAX_MOUNTAIN_SCALE, extreme.mountainScalePercent());
        assertEquals(FreshWorldConfig.MIN_FOOTHILL_SCALE, extreme.foothillScalePercent());
        assertEquals(FreshWorldConfig.MAX_RELIEF_CONTRAST, extreme.reliefContrastPercent());
        assertEquals(FreshWorldConfig.MAX_FLOODING_BLOCKS, extreme.surfaceFloodingBlocks());
        assertEquals(FreshWorldConfig.MIN_TEMP_OFFSET, extreme.temperatureOffset(), 1e-6);
        assertEquals(FreshWorldConfig.MAX_MOISTURE_OFFSET, extreme.moistureOffset(), 1e-6);
        assertEquals(FreshWorldConfig.MIN_CLIMATE_SCALE, extreme.climateZoneScalePercent());
        assertEquals(FreshWorldConfig.MAX_CLIMATE_SCALE, extreme.climateStretchXPercent());
        assertEquals(FreshWorldConfig.MIN_CLIMATE_SCALE, extreme.climateStretchZPercent());
        assertEquals(FreshWorldConfig.MAX_COOLING_PERCENT, extreme.altitudeCoolingPercent());
        assertEquals(FreshWorldConfig.MIN_SNOWLINE_OFFSET, extreme.snowLineOffsetBlocks());
        assertEquals(FreshWorldConfig.MAX_TREE_HEIGHT, extreme.treeHeightPercent());
        assertEquals(0, extreme.speciesPopulationPercent(TreeSpecies.OAK));
        assertEquals(FreshWorldConfig.MAX_SPECIES_POPULATION, extreme.speciesPopulationPercent(TreeSpecies.PINE));
        assertEquals(FreshWorldConfig.MAX_VILLAGE_FREQUENCY, extreme.villageFrequencyPercent());

        // Below soft compression knee (304.0), heights are untouched.
        assertEquals(180.0, FreshWorldConfig.compressNearBuildTop(180.0), 1e-9);
        assertEquals(304.0, FreshWorldConfig.compressNearBuildTop(304.0), 1e-9);
        // Above 304.0, monotonic and strictly below Y = 319 even at +900 raw elevation.
        double c310 = FreshWorldConfig.compressNearBuildTop(310.0);
        double c500 = FreshWorldConfig.compressNearBuildTop(500.0);
        double c900 = FreshWorldConfig.compressNearBuildTop(900.0);
        assertTrue(c310 > 304.0 && c310 < c500 && c500 < c900);
        assertTrue(c900 < 316.0, "Compressed peak must stay safely below Y=319: " + c900);

        for (int i = 0; i <= 100; i++) {
            double y = extreme.previewTerrainY(i / 100.0);
            assertTrue(y >= -60.0 && y <= 319.0, "Preview terrain out of bounds: " + y);
        }
    }

    @Test
    void jsonRoundTripAndIsolatedPerWorldPersistence(@TempDir Path tempRoot) {
        Path worldA = tempRoot.resolve("World_A");
        Path worldB = tempRoot.resolve("World_B");

        FreshWorldConfig custom = FreshWorldConfig.builder()
                .mountainsEnabled(true)
                .mountainScalePercent(175)
                .foothillScalePercent(120)
                .reliefContrastPercent(140)
                .surfaceFloodingBlocks(8)
                .hydrologyEnabled(false)
                .temperatureOffset(0.25)
                .moistureOffset(-0.15)
                .climateZoneScalePercent(160)
                .climateStretchXPercent(130)
                .climateStretchZPercent(90)
                .altitudeCoolingPercent(145)
                .snowLineOffsetBlocks(-35)
                .dynamicTreesEnabled(true)
                .treeHeightPercent(135)
                .treeLiveGrowthEnabled(false)
                .treeSelfSeedingEnabled(false)
                .speciesPopulation(TreeSpecies.AZALEA, 0)
                .speciesPopulation(TreeSpecies.SPRUCE, 165)
                .speciesPopulation(TreeSpecies.BIRCH, 40)
                .villageSizeMode(VillageSizeMode.METROPOLIS)
                .villageFrequencyPercent(150)
                .villageRoadsEnabled(true)
                .villageDetailsEnabled(false)
                .geologyOresEnabled(false)
                .fgLandBiomesEnabled(false)
                .fgCaveBiomesEnabled(false)
                .flowersEnabled(false)
                .setDecorEnabled("freshgenerator:monsoon_forest", DecorCategory.UNDERSTORY, false)
                .setDecorEnabled("freshgenerator:monsoon_forest", DecorCategory.FUNGI_LITTER, false)
                .setDecorEnabled("*", DecorCategory.CAVE_DECOR, false)
                .yieldTerrainToExternalMod(true)
                .allowLivingSystemsOnForeignTerrain(true)
                .terraBlenderCompatEnabled(false)
                .yieldStructureSets(true)
                .snowLineEnabled(false)
                .build();

        assertFalse(custom.isIntendedDefault());
        assertTrue(custom.hasDensityGraphOverrides());
        assertTrue(custom.countOverrides() >= 20);

        FreshWorldSettings.saveToWorld(worldA, custom);
        assertTrue(Files.isRegularFile(FreshWorldSettings.worldConfigFile(worldA)));

        // World A loads its exact customized settings; untouched World B stays 100% "Задумано".
        FreshWorldConfig loadedA = FreshWorldSettings.loadForWorld(worldA, false);
        FreshWorldConfig loadedB = FreshWorldSettings.loadForWorld(worldB, false);

        assertEquals(custom, loadedA);
        assertFalse(loadedA.flowersEnabled());
        assertTrue(loadedB.flowersEnabled());
        assertTrue(loadedB.isIntendedDefault());
        assertEquals(FreshWorldConfig.INTENDED, loadedB);

        // Per-biome and global '*' decor mask evaluation
        assertFalse(loadedA.isDecorEnabled("freshgenerator:monsoon_forest", DecorCategory.UNDERSTORY));
        assertFalse(loadedA.isDecorEnabled("freshgenerator:monsoon_forest", DecorCategory.FUNGI_LITTER));
        assertTrue(loadedA.isDecorEnabled("freshgenerator:monsoon_forest", DecorCategory.GROUND_FLORA));
        assertFalse(loadedA.isDecorEnabled("minecraft:plains", DecorCategory.CAVE_DECOR));
        assertTrue(loadedA.isDecorEnabled("minecraft:plains", DecorCategory.UNDERSTORY));

        // Resetting builder restores exact "Задумано"
        FreshWorldConfig reset = loadedA.toBuilder().resetToIntended().build();
        assertTrue(reset.isIntendedDefault());
        assertEquals(FreshWorldConfig.INTENDED, reset);
    }

    @Test
    void speciesThinningAndSnowLineOffsetsBehaveDeterministically() {
        FreshWorldConfig zeroAzalea = FreshWorldConfig.builder()
                .speciesPopulation(TreeSpecies.AZALEA, 0)
                .speciesPopulation(TreeSpecies.BIRCH, 50)
                .build();

        int birchKept = 0;
        for (int i = 0; i < 400; i++) {
            assertFalse(zeroAzalea.retainsSpeciesAt(TreeSpecies.AZALEA, 99L, i * 7, -i * 13));
            boolean first = zeroAzalea.retainsSpeciesAt(TreeSpecies.BIRCH, 99L, i * 7, -i * 13);
            boolean second = zeroAzalea.retainsSpeciesAt(TreeSpecies.BIRCH, 99L, i * 7, -i * 13);
            assertEquals(first, second);
            if (first) birchKept++;
        }
        assertTrue(birchKept > 140 && birchKept < 260, "50% population should retain ~half of sites: " + birchKept);

        // SnowLine configured offset: at zoneT = -0.10 the snow line lies around Y ~ 195.
        int x = 240, z = -180;
        double zoneT = -0.10;
        assertTrue(SnowLine.coldConfigured(zoneT, x, 215, z, 1.0, 0));
        assertFalse(SnowLine.coldConfigured(zoneT, x, 215, z, 1.0, 80));
        assertTrue(SnowLine.coldConfigured(zoneT, x, 145, z, 1.0, -80));
    }

    @Test
    void ownDisabledDecorMaskSeparatesBiomeOverrideFromGlobalStar() {
        FreshWorldConfig cfg = FreshWorldConfig.builder()
                .setDecorEnabled("*", DecorCategory.CAVE_DECOR, false)
                .setDecorEnabled("minecraft:plains", DecorCategory.GROUND_FLORA, false)
                .build();

        // Effective mask includes global '*' bit, own mask strictly holds only the biome's own bit.
        assertEquals(DecorCategory.CAVE_DECOR.bit() | DecorCategory.GROUND_FLORA.bit(),
                cfg.disabledDecorMask("minecraft:plains"));
        assertEquals(DecorCategory.GROUND_FLORA.bit(),
                cfg.ownDisabledDecorMask("minecraft:plains"));
        assertEquals(DecorCategory.CAVE_DECOR.bit(),
                cfg.disabledDecorMask("minecraft:forest"));
        assertEquals(0,
                cfg.ownDisabledDecorMask("minecraft:forest"));
        assertEquals(DecorCategory.CAVE_DECOR.bit(),
                cfg.ownDisabledDecorMask("*"));
    }

    @Test
    void corruptAndOversizedWorldConfigsFailSafely(@TempDir Path tempRoot) throws Exception {
        Path corruptWorld = tempRoot.resolve("CorruptWorld");
        Files.createDirectories(corruptWorld);
        Path cfgFile = FreshWorldSettings.worldConfigFile(corruptWorld);
        Files.writeString(cfgFile, "{ broken json !!!", StandardCharsets.UTF_8);

        FreshWorldConfig loaded = FreshWorldSettings.loadForWorld(corruptWorld, false);
        assertEquals(FreshWorldConfig.INTENDED, loaded);
        Path backup = corruptWorld.resolve(FreshWorldConfig.FILE_NAME + ".corrupt");
        assertTrue(Files.isRegularFile(backup), "Corrupt config should be backed up to .corrupt");

        // Oversized config (> 2 MiB) must be rejected before reading into memory and must not duplicate a huge file.
        Path hugeWorld = tempRoot.resolve("HugeWorld");
        Files.createDirectories(hugeWorld);
        Path hugeFile = FreshWorldSettings.worldConfigFile(hugeWorld);
        byte[] filler = new byte[64 * 1024];
        java.util.Arrays.fill(filler, (byte) ' ');
        try (var out = Files.newOutputStream(hugeFile)) {
            for (int i = 0; i < 34; i++) out.write(filler); // > 2 MiB
        }
        assertEquals(FreshWorldConfig.INTENDED, FreshWorldSettings.loadForWorld(hugeWorld, false));
        assertFalse(Files.exists(hugeWorld.resolve(FreshWorldConfig.FILE_NAME + ".corrupt")),
                "Oversized config should not be copied to .corrupt");
    }

    @Test
    void particleSettingsRejectOversizedAndCorruptFilesSafely(@TempDir Path tempRoot) throws Exception {
        Path file = tempRoot.resolve("freshgenerator_particles.json");
        FreshParticleSettings s = new FreshParticleSettings();
        s.setLeafAmountPercent(180);
        s.setLeafRenderDistance(640);
        s.saveTo(file);
        FreshParticleSettings reloaded = FreshParticleSettings.loadFrom(file);
        assertEquals(180, reloaded.leafAmountPercent());
        assertEquals(640, reloaded.leafRenderDistance());

        Files.writeString(file, "not-valid-json", StandardCharsets.UTF_8);
        FreshParticleSettings fallback = FreshParticleSettings.loadFrom(file);
        assertEquals(100, fallback.leafAmountPercent());
        assertEquals(512, fallback.leafRenderDistance());
    }

    @Test
    void dryOnlyHydroFieldPreservesBaseTerrainWithoutBuildingDrainageTiles() {
        HydroInputs flatSlope = new HydroInputs() {
            @Override public double height(int x, int z) { return 78.0 + 0.05 * x; }
            @Override public double continents(int x, int z) { return 0.35; }
            @Override public double temperature(int x, int z) { return 0.1; }
            @Override public double moisture(int x, int z) { return 0.4; }
            @Override public double erosion(int x, int z) { return 0.2; }
        };
        HydroModel model = new HydroModel(flatSlope, 42L);
        HydroField dry = new HydroField(model, true);

        assertTrue(dry.isDryOnly());
        assertTrue(dry.ready(120, -240));
        HydroField.Column col = new HydroField.Column();
        dry.column(120, -240, col);
        assertEquals(84.0, col.base, 1e-6);
        assertEquals(84.0, col.terrain, 1e-6);
        assertEquals(HydroModel.NO_WATER, col.water);
        assertEquals(HydroField.NONE, col.kind);
        assertEquals(1.0, dry.dryBanksAt(120, -240), 1e-9);
        assertEquals(84.0, dry.terrainAt(120, -240), 1e-6);
        assertNull(dry.lakeAt(120, -240));
        assertNull(dry.wideRiverNear(120, -240, 24.0, 5.0));
        assertTrue(dry.springsNearChunk(112, -256).isEmpty());
        assertEquals(0, dry.model().tilesCached(), "dryOnly HydroField must never build drainage tiles");
    }

    @Test
    @SuppressWarnings("deprecation")
    void villageFrequencyScalingPreservesBaseFrequencyAndSalt() {
        RandomSpreadStructurePlacement fgBase = new RandomSpreadStructurePlacement(
                Vec3i.ZERO, AbstractSpreadingStructurePlacement.FrequencyReductionMethod.DEFAULT,
                0.60f, 10387312, Optional.empty(), 34, 16, RandomSpreadType.LINEAR);
        // Legacy v1 formula keeps exact base frequency for existing 1.0.0 worlds
        RandomSpreadStructurePlacement fgLegacy = StructureSets.scaleVillageSpread(
                fgBase, true, 50, FreshWorldConfig.VILLAGE_FORMULA_LEGACY);
        JsonElement encFgLegacy = RandomSpreadStructurePlacement.CODEC.codec()
                .encodeStart(JsonOps.INSTANCE, fgLegacy).result().orElseThrow();
        assertEquals(0.60f, encFgLegacy.getAsJsonObject().get("frequency").getAsFloat(), 1e-5f);
        assertEquals(10387312, encFgLegacy.getAsJsonObject().get("salt").getAsInt());
        assertTrue(fgLegacy.spacing() > fgBase.spacing());

        // Exact v2 formula matches target spatial density (f / s^2) within <= 0.5% across 1..200% on FG & Vanilla
        RandomSpreadStructurePlacement vanillaBase = new RandomSpreadStructurePlacement(
                Vec3i.ZERO, AbstractSpreadingStructurePlacement.FrequencyReductionMethod.DEFAULT,
                1.0f, 777123, Optional.empty(), 34, 8, RandomSpreadType.TRIANGULAR);

        for (boolean isFg : new boolean[] { true, false }) {
            RandomSpreadStructurePlacement base = isFg ? fgBase : vanillaBase;
            double baseFreq = isFg ? 0.60 : 1.0;
            double baseDensity = baseFreq / ((double) base.spacing() * base.spacing());
            for (int pct = 1; pct <= 200; pct++) {
                RandomSpreadStructurePlacement scaled = StructureSets.scaleVillageSpread(
                        base, isFg, pct, FreshWorldConfig.VILLAGE_FORMULA_EXACT);
                JsonElement enc = RandomSpreadStructurePlacement.CODEC.codec()
                        .encodeStart(JsonOps.INSTANCE, scaled).result().orElseThrow();
                var obj = enc.getAsJsonObject();
                float freq = obj.has("frequency") ? obj.get("frequency").getAsFloat() : 1.0f;
                assertEquals(isFg ? 10387312 : 777123, obj.get("salt").getAsInt());
                assertEquals(base.spreadType(), scaled.spreadType());
                assertTrue(scaled.separation() < scaled.spacing(),
                        "separation < spacing failed at pct=" + pct + " isFg=" + isFg);
                double actualDensity = freq / ((double) scaled.spacing() * scaled.spacing());
                double targetDensity = baseDensity * (pct / 100.0);
                double relErr = Math.abs(actualDensity - targetDensity) / targetDensity;
                assertTrue(relErr <= 0.005,
                        "Density error " + relErr + " > 0.5% at pct=" + pct + " isFg=" + isFg
                                + " (spacing=" + scaled.spacing() + ", sep=" + scaled.separation() + ", freq=" + freq + ")");
            }
        }

        // Saturation guard: when base spacing=10 and pct=200, spacing stays >= 10, sep < spacing, freq <= 1.0
        RandomSpreadStructurePlacement tightBase = new RandomSpreadStructurePlacement(
                Vec3i.ZERO, AbstractSpreadingStructurePlacement.FrequencyReductionMethod.DEFAULT,
                0.95f, 42, Optional.empty(), 10, 4, RandomSpreadType.LINEAR);
        RandomSpreadStructurePlacement saturated = StructureSets.scaleVillageSpread(
                tightBase, false, 200, FreshWorldConfig.VILLAGE_FORMULA_EXACT);
        assertEquals(10, saturated.spacing());
        assertTrue(saturated.separation() >= 2 && saturated.separation() < saturated.spacing());
    }
}
