package dev.freshgenerator.client;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class FreshParticleSettingsTest {

    @Test void defaultsRoundTripAndClampOutOfRangeValues(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("freshgenerator_particles.json");
        FreshParticleSettings s = FreshParticleSettings.loadFrom(file);
        assertTrue(s.leavesEnabled());
        assertEquals(100, s.leafAmountPercent());
        assertEquals(256, s.leafRenderDistance());
        assertTrue(s.physicalRainEnabled());
        assertEquals(100, s.rainDensityPercent());
        assertEquals(28, s.rainRenderDistance());
        assertTrue(s.rainSplashesEnabled());
        assertTrue(s.firefliesEnabled());
        assertEquals(100, s.fireflyAmountPercent());
        assertEquals(84, s.fireflyRenderDistance());

        s.setLeavesEnabled(false);
        s.setLeafAmountPercent(999);
        s.setLeafRenderDistance(5);
        s.setPhysicalRainEnabled(false);
        s.setRainDensityPercent(140);
        s.setRainRenderDistance(18);
        s.setRainSplashesEnabled(false);
        s.setFirefliesEnabled(true);
        s.setFireflyAmountPercent(60);
        s.setFireflyRenderDistance(48);
        s.saveTo(file);

        assertTrue(Files.isRegularFile(file));
        FreshParticleSettings loaded = FreshParticleSettings.loadFrom(file);
        assertFalse(loaded.leavesEnabled());
        assertEquals(FreshParticleSettings.MAX_LEAF_AMOUNT, loaded.leafAmountPercent());
        assertEquals(FreshParticleSettings.MIN_LEAF_DISTANCE, loaded.leafRenderDistance());
        assertFalse(loaded.physicalRainEnabled());
        assertEquals(140, loaded.rainDensityPercent());
        assertEquals(18, loaded.rainRenderDistance());
        assertFalse(loaded.rainSplashesEnabled());
        assertTrue(loaded.firefliesEnabled());
        assertEquals(60, loaded.fireflyAmountPercent());
        assertEquals(48, loaded.fireflyRenderDistance());

        loaded.resetDefaults();
        assertTrue(loaded.leavesEnabled());
        assertEquals(100, loaded.leafAmountPercent());
        assertEquals(256, loaded.leafRenderDistance());
        assertTrue(loaded.physicalRainEnabled());
    }
}
