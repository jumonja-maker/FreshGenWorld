package dev.freshgenerator;

import dev.freshgenerator.core.SnowLine;
import dev.freshgenerator.core.tree.FreshWorldConfig;
import dev.freshgenerator.core.tree.FreshWorldConfig.DecorCategory;
import dev.freshgenerator.core.tree.FreshWorldConfig.VillageSizeMode;
import dev.freshgenerator.core.tree.TreeSpecies;
import dev.freshgenerator.underground.FreshWorldSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class FreshWorldConfigTest {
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
}
