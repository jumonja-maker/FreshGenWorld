package dev.freshgenerator.client;

import dev.freshgenerator.core.tree.FreshWorldConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.ClosedFileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

final class ModCompatDetectorTest {
    @Test void cliffTreeRecommendationsRespectAnExplicitLivingTreesOptOut() {
        var cliff = ModCompatDetector.detect("clifftree", "CliffTree", "4.1.0", List.of(),
                path -> fail("Known mod should not require resource lookup")).orElseThrow();
        assertEquals(ModCompatDetector.ModGroup.TERRAIN_GENERATOR, cliff.group());
        var mods = List.of(cliff);
        var config = FreshWorldConfig.builder().allowLivingSystemsOnForeignTerrain(false);
        assertEquals("local", ModCompatDetector.status(cliff, config.build(), mods));
        assertEquals(1, ModCompatDetector.applyRecommended(config, mods));
        assertTrue(config.build().yieldTerrainToExternalMod());
        assertFalse(config.build().allowLivingSystemsOnForeignTerrain());
        assertFalse(config.build().yieldStructureSets());
        assertEquals("external", ModCompatDetector.status(cliff, config.build(), mods));
        assertEquals(0, ModCompatDetector.applyRecommended(config, mods));
    }

    @Test void onlyExactOverworldResourceProducesAnAdvisory(@TempDir Path root) throws Exception {
        Path settings = Files.createDirectories(root.resolve("data/minecraft/worldgen/noise_settings"));
        Files.writeString(settings.resolve("amplified.json"), "{}");
        assertTrue(ModCompatDetector.detect("custom", "Custom", "1", List.of(),
                path -> Optional.of(root.resolve(path))).isEmpty());
        Files.writeString(settings.resolve("overworld.json"), "{}");
        var detected = ModCompatDetector.detect("custom", "Custom", "1", List.of(),
                path -> Optional.of(root.resolve(path))).orElseThrow();
        var config = FreshWorldConfig.builder();
        var mods = List.of(detected);
        assertEquals("overworld_resource", ModCompatDetector.status(detected, config.build(), mods));
        assertEquals(0, ModCompatDetector.applyRecommended(config, mods));
        assertTrue(config.build().isIntendedDefault());
    }

    @Test void gameOwnModAndInaccessibleRootsDoNotTriggerRecommendations() {
        for (String id : List.of("minecraft", "freshgenerator", "java", "fabricloader")) {
            assertTrue(ModCompatDetector.detect(id, id, "1", List.of(),
                    path -> fail("Internal mod should not trigger resource lookup")).isEmpty());
        }
        assertTrue(ModCompatDetector.detect("other", "Other", "1", List.of(),
                path -> { throw new ClosedFileSystemException(); }).isEmpty());
    }

    @Test void separateWorldTypeTakesPriorityOverAnAlias() {
        var globe = ModCompatDetector.detect("bigglobe", "Big Globe", "1", List.of("tectonic"),
                path -> Optional.empty()).orElseThrow();
        var config = FreshWorldConfig.builder();
        assertEquals("separate", ModCompatDetector.status(globe, config.build(), List.of(globe)));
        assertEquals(0, ModCompatDetector.applyRecommended(config, List.of(globe)));
        var alias = ModCompatDetector.detect("renamed", "Renamed", "1", List.of("terralith"),
                path -> Optional.empty()).orElseThrow();
        assertEquals(1, ModCompatDetector.applyRecommended(config, List.of(alias)));
        assertTrue(config.build().yieldTerrainToExternalMod());
    }
}
