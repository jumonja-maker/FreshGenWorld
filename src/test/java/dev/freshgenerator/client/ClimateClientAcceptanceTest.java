package dev.freshgenerator.client;

import dev.freshgenerator.core.tree.FreshWorldConfig;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class ClimateClientAcceptanceTest {
    @BeforeAll static void initialize() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void physicalRainNeverWrapsOppositeColumnsOrClaimsTheNextChunk() {
        for (double cam : new double[]{-256.01, -.01, 0, 15.99, 16, 29_999_980.99}) {
            int origin = (int) Math.floor(cam);
            var positions = new java.util.HashSet<Integer>();
            for (int x = -19; x <= 19; x++) for (int z = -19; z <= 19; z++) {
                int index = PhysicalRainEngine.splashIndex(origin + x, origin + z, cam, cam);
                if (Math.abs(x) > 18 || Math.abs(z) > 18) assertEquals(-1, index);
                else assertTrue(index >= 0 && positions.add(index));
            }
            assertEquals(37 * 37, positions.size());
        }
    }

    @Test void allEditorTabsFitEvenOnTheOldCrashWidth() {
        for (int width : new int[]{320, 352, 388, 389, 390, 391, 400, 480}) {
            for (int label : new int[]{40, 85, 140, 320}) {
                int count = FreshWorldEditorScreen.EditorTab.values().length;
                int columns = FreshWorldEditorScreen.tabColumns(width - 12, label, 240, count);
                assertTrue(columns > 0 && columns <= count);
                int tab = (width - 12 - (columns - 1) * 2) / columns;
                int left = (width - (tab + 2) * columns + 2) / 2;
                assertTrue(left >= 0 && left + (columns - 1) * (tab + 2) + tab <= width);
                assertTrue(24 + 20 * Math.ceilDiv(count, columns) + 60 <= 210);
            }
        }
    }

    @Test void detectedModIsNotProofOfSuccessfulInjection() {
        var tb = new ModCompatDetector.DetectedMod("terrablender", "TerraBlender", "1",
                ModCompatDetector.ModGroup.BIOME_MOD, "unused");
        var bio = new ModCompatDetector.DetectedMod("biomesoplenty", "BOP", "1",
                ModCompatDetector.ModGroup.BIOME_MOD, "unused");
        var enabled = FreshWorldConfig.builder().terraBlenderCompatEnabled(true).build();
        var disabled = FreshWorldConfig.builder().terraBlenderCompatEnabled(false).build();
        var external = FreshWorldConfig.builder().terraBlenderCompatEnabled(true).yieldTerrainToExternalMod(true).build();
        for (var mod : List.of(tb, bio)) {
            assertEquals("tb_off", ModCompatDetector.status(mod, disabled, List.of(tb, bio)));
            assertEquals("tb_pending", ModCompatDetector.status(mod, enabled, List.of(tb, bio)));
            assertEquals("tb_external", ModCompatDetector.status(mod, external, List.of(tb, bio)));
        }
        assertEquals("tb_missing", ModCompatDetector.status(bio, enabled, List.of(bio)));
    }

    @Test void visualRangeAndScanRadiusAgreeAcrossChunkEdges() {
        for (int range = 24; range <= 96; range++) {
            for (int cam = -17; cam <= 17; cam++) {
                for (int sign : new int[]{-1, 1}) {
                    int offset = Math.abs(((cam + sign * range) >> 4) - (cam >> 4));
                    assertTrue(offset <= AzaleaFireflyEngine.scanRadius(range));
                }
            }
            assertTrue(AzaleaFireflyParticle.distanceFade(range - 1f, range) > 0);
            assertEquals(0f, AzaleaFireflyParticle.distanceFade(range, range));
            assertEquals(0f, AzaleaFireflyParticle.distanceFade(range + 1f, range));
        }
        assertEquals(6, AzaleaFireflyEngine.scanRadius(96));
        assertTrue(AzaleaFireflyParticle.distanceFade(92, 96) > 0);
    }

    @Test void settingsDraftRestoresAllValuesAndPreservesAnOccupiedPath(@TempDir Path temp) throws Exception {
        var cfg = new FreshParticleSettings();
        var file = temp.resolve("particle.json");
        var keep = temp.resolve("particle.json.tmp");
        Files.writeString(keep, "do not replace");
        for (int n : new int[]{24, 83, 84, 85, 88, 96}) {
            cfg.setFireflyRenderDistance(n);
            cfg.setRainSplashesEnabled((n & 1) != 0);
            assertTrue(cfg.trySaveTo(file));
            String snapshot = cfg.snapshot();
            cfg.resetDefaults();
            cfg.restore(snapshot);
            assertEquals(snapshot, cfg.snapshot());
            assertEquals(snapshot, FreshParticleSettings.loadFrom(file).snapshot());
        }
        assertEquals("do not replace", Files.readString(keep));
        Path blocked = Files.createDirectory(temp.resolve("blocked"));
        Files.writeString(blocked.resolve("marker"), "retained");
        assertFalse(cfg.trySaveTo(blocked));
        assertEquals("retained", Files.readString(blocked.resolve("marker")));
    }

    @Test void openSkyOrCachedSurfaceCrownNeverClassifiesAsDarkCave() {
        assertTrue(AzaleaFireflyEngine.classifySurfaceCrown(true, 0, false));
        assertTrue(AzaleaFireflyEngine.classifySurfaceCrown(false, 0, true));
        assertTrue(AzaleaFireflyEngine.classifySurfaceCrown(false, 4, false));
        assertFalse(AzaleaFireflyEngine.classifySurfaceCrown(false, 3, false));
        assertFalse(AzaleaFireflyEngine.classifySurfaceCrown(false, 0, false));
        assertFalse(AzaleaFireflyEngine.shouldReclassifyCaveAnchor(39, 0));
        assertTrue(AzaleaFireflyEngine.shouldReclassifyCaveAnchor(40, 0));
        assertEquals(7.0, AzaleaFireflyEngine.crownMergeRadius(), 1e-9);
    }

    @Test void rainHitsTheFirstSurfaceRatherThanTheVoxelEntry() {
        double h = 8.0 / 9;
        assertEquals(Double.POSITIVE_INFINITY,
                RainTrace.surfaceEntry(0, 1, .5, .97, .5, .1, -.035, 0, h, h, h, h));
        assertEquals((.97 - h) / .42,
                RainTrace.surfaceEntry(0, 1, .5, .97, .5, .1, -.42, 0, h, h, h, h), 1e-10);
        // Flat horizontal path through a high diagonal ridge. Both ends are above water.
        assertEquals(.25, RainTrace.surfaceEntry(0, 1, 0, .75, .5, 1, 0, 0, 1, 0, 0, 1), 1e-10);
        assertEquals(.25, RainTrace.surfaceEntry(0, 1, 1, .75, .5, -1, 0, 0, 1, 0, 0, 1), 1e-10);
        assertEquals(.3, RainTrace.surfaceEntry(.3, .7, -.3, .1, .2, 1, 0, 0, h, h, h, h), 1e-10);
        // Plane h(x,z) = .1 + .4*x + .25*z crossed with opposite winds.
        for (int sign : new int[]{-1, 1}) {
            double x = sign > 0 ? 0 : 1;
            double expected = (1 - (.1 + .4 * x + .25 * .2)) / (1 + .4 * sign + .25 * .5);
            assertEquals(expected, RainTrace.surfaceEntry(0, 1, x, 1, .2, sign, -1, .5, .1, .5, .35, .75), 1e-10);
        }
    }
}
