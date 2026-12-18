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
        assertEquals(512, s.leafRenderDistance());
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
        assertEquals(512, loaded.leafRenderDistance());
        assertTrue(loaded.physicalRainEnabled());
    }

    @Test void effectiveParticleCapStrictlyRespectsMinimalDisabledAndZeroPercent() {
        // MINIMAL particle status (baseCap == 0) must ALWAYS produce 0 even at 300%
        assertEquals(0, FreshParticleSettings.effectiveParticleCap(0, true, 100));
        assertEquals(0, FreshParticleSettings.effectiveParticleCap(0, true, 300));
        // Disabled toggle or 0% slider always produces 0
        assertEquals(0, FreshParticleSettings.effectiveParticleCap(6000, false, 100));
        assertEquals(0, FreshParticleSettings.effectiveParticleCap(6000, true, 0));
        assertEquals(0, FreshParticleSettings.effectiveParticleCap(96, false, 200));
        assertEquals(0, FreshParticleSettings.effectiveParticleCap(96, true, 0));
        // Active scaling preserves minimum 1 when baseCap > 0 and percent > 0
        assertEquals(1, FreshParticleSettings.effectiveParticleCap(10, true, 1));
        assertEquals(6000, FreshParticleSettings.effectiveParticleCap(6000, true, 100));
        assertEquals(18000, FreshParticleSettings.effectiveParticleCap(6000, true, 300));
        assertEquals(40, FreshParticleSettings.effectiveParticleCap(40, true, 100));
    }
}
