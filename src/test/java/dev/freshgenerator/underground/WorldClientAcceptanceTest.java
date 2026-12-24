package dev.freshgenerator.underground;

import dev.freshgenerator.core.tree.FreshWorldConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

final class WorldClientAcceptanceTest {
    @Test void firstStartLocksOnlyTheOptedOutWorld(@TempDir Path root) throws IOException {
        var off = FreshWorldConfig.builder().flowersEnabled(false).build();
        Path world = root.resolve("world");
        Path marker = world.resolve("freshgenerator_flowers.disabled");
        assertTrue(FreshWorldSettings.saveToWorld(world, off));
        assertFalse(FreshWorldSettings.loadForWorld(world, false).flowersEnabled());
        assertFalse(Files.exists(marker), "Previewing the draft must not lock the world");
        assertFalse(FreshWorldSettings.loadForServer(world, false).flowersEnabled());
        assertTrue(Files.isRegularFile(marker));

        var on = FreshWorldConfig.builder().yieldTerrainToExternalMod(true).build();
        assertFalse(FreshWorldSettings.saveToWorld(world, on));
        Path json = FreshWorldSettings.worldConfigFile(world);
        Files.writeString(json, FreshWorldSettings.toJson(on));
        assertEquals(on.toBuilder().flowersEnabled(false).build(), FreshWorldSettings.loadForServer(world, true));
        Files.delete(json);
        assertFalse(FreshWorldSettings.loadForServer(world, false).flowersEnabled());
        assertTrue(FreshWorldSettings.loadForServer(root.resolve("another"), false).flowersEnabled());
    }

    @Test void serverTemplateOptOutSurvivesAChangeOfDefaults(@TempDir Path root) throws IOException {
        Path world = root.resolve("dedicated");
        Path template = root.resolve(FreshWorldSettings.SERVER_DEFAULT_TEMPLATE);
        Files.writeString(template, FreshWorldSettings.toJson(FreshWorldConfig.builder().flowersEnabled(false).build()));
        assertEquals(FreshWorldSettings.AdoptResult.ADOPTED, FreshWorldSettings.adoptDedicatedTemplateIfNew(world, template));
        assertFalse(FreshWorldSettings.loadForServer(world, true).flowersEnabled());
        Files.writeString(template, FreshWorldSettings.toJson(FreshWorldConfig.INTENDED));
        assertEquals(FreshWorldSettings.AdoptResult.ALREADY_EXISTS, FreshWorldSettings.adoptDedicatedTemplateIfNew(world, template));
        assertFalse(FreshWorldSettings.loadForServer(world, true).flowersEnabled());
    }

    @Test void blockedDestinationLeavesTheOriginalIntactThenPermitsRetry(@TempDir Path root) throws IOException {
        var cfg = FreshWorldConfig.builder().yieldTerrainToExternalMod(true).build();
        Path file = root.resolve(FreshWorldConfig.FILE_NAME);
        Path marker = Files.createDirectory(file).resolve("marker");
        Files.writeString(marker, "keep");
        assertFalse(FreshWorldSettings.saveToWorld(root, cfg));
        assertEquals("keep", Files.readString(marker));
        Files.move(file, root.resolve("unblocked"));
        assertTrue(FreshWorldSettings.saveToWorld(root, cfg));
        assertEquals(cfg, FreshWorldSettings.loadForWorld(root, false));
        byte[] expected = Files.readAllBytes(file);
        assertFalse(FreshWorldSettings.saveValidated(file, "bad output", payload -> false));
        assertArrayEquals(expected, Files.readAllBytes(file));
        assertTrue(FreshWorldSettings.saveToWorld(root, FreshWorldConfig.INTENDED));
        assertEquals(FreshWorldConfig.INTENDED, FreshWorldSettings.loadForWorld(root, false));
    }

    @Test void nonAtomicFallbackOnFailureRestoresPriorContent(@TempDir Path root) throws IOException {
        Path target = root.resolve("target");
        Files.writeString(target, "before");
        Path temp = root.resolve("missing");
        assertThrows(IOException.class, () -> FreshWorldSettings.replaceWithBackup(temp, target));
        assertEquals("before", Files.readString(target));
        Files.writeString(temp, "after");
        FreshWorldSettings.replaceWithBackup(temp, target);
        assertEquals("after", Files.readString(target));
        try (var files = Files.list(root)) {
            assertEquals(1, files.count());
        }
    }
}
