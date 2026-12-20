package dev.freshgenerator.underground;

import dev.freshgenerator.core.tree.FreshWorldConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

final class WorldClientAcceptanceTest {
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
