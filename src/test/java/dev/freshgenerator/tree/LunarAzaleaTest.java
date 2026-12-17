package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.AzaleaNocturnalCycle;
import dev.freshgenerator.core.tree.TreeSpecies;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class LunarAzaleaTest {

    @Test void naturalAzaleaCrownGlowsWhilePersistentPlayerLeavesStayDark() {
        assertEquals(9, AzaleaNocturnalCycle.crownLightEmission(false, false));
        assertEquals(10, AzaleaNocturnalCycle.crownLightEmission(true, false));
        assertEquals(0, AzaleaNocturnalCycle.crownLightEmission(false, true));
        assertEquals(0, AzaleaNocturnalCycle.crownLightEmission(true, true));
    }

    @Test void saplingNaturalGrowthIsStrictlyNocturnalWhileBonemealWorksAnytime() {
        // Daytime (noon = 6000, morning = 1000, sunset start = 12000)
        for (long dayTick : new long[]{0L, 1000L, 6000L, 11999L, 23600L, 24000L + 6000L}) {
            assertFalse(AzaleaNocturnalCycle.isNocturnalGrowthWindow(dayTick, false), "day=" + dayTick);
            assertFalse(AzaleaNocturnalCycle.canSaplingAdvance(dayTick, false, 15, 0, false), "natural day=" + dayTick);
            assertTrue(AzaleaNocturnalCycle.canSaplingAdvance(dayTick, false, 15, 0, true), "bonemeal day=" + dayTick);
        }
        // Nighttime (dusk = 12500, night = 13000, midnight = 18000, pre-dawn = 23499, multi-day wrap)
        for (long nightTick : new long[]{12500L, 13000L, 18000L, 23499L, 24000L * 7 + 18000L}) {
            assertTrue(AzaleaNocturnalCycle.isNocturnalGrowthWindow(nightTick, false), "night=" + nightTick);
            assertTrue(AzaleaNocturnalCycle.canSaplingAdvance(nightTick, false, 15, 0, false), "open sky night=" + nightTick);
            assertTrue(AzaleaNocturnalCycle.canSaplingAdvance(nightTick, false, 0, 10, false), "torch lit night=" + nightTick);
            assertFalse(AzaleaNocturnalCycle.canSaplingAdvance(nightTick, false, 0, 4, false), "pitch dark cave=" + nightTick);
            assertTrue(AzaleaNocturnalCycle.canSaplingAdvance(nightTick, false, 0, 0, true), "bonemeal cave=" + nightTick);
        }
        // Fixed-time dimensions (Nether/End) never open a nocturnal growth window
        assertFalse(AzaleaNocturnalCycle.isNocturnalGrowthWindow(18000L, true));
        assertFalse(AzaleaNocturnalCycle.canSaplingAdvance(18000L, true, 15, 0, false));
    }

    @Test void daytimeRetryAlignsWakeUpToNightfall() {
        long morning = 2000L;
        int delay = AzaleaNocturnalCycle.ticksUntilGrowthRetry(morning, false, 300);
        long wakeTime = AzaleaNocturnalCycle.timeOfDay(morning + delay);
        assertTrue(wakeTime >= AzaleaNocturnalCycle.NIGHT_START && wakeTime < AzaleaNocturnalCycle.NIGHT_END,
                "Expected wake time in night window, got " + wakeTime);

        int nightDelay = AzaleaNocturnalCycle.ticksUntilGrowthRetry(18000L, false, 500);
        assertEquals(1300, nightDelay);
    }

    @Test void caveAndDaySelfSeedingBlockedAndAntiCarpetEnforcedAt14Blocks() {
        // Pure contract
        assertTrue(AzaleaNocturnalCycle.canSelfSeed(18000L, false, true, true, 0, 1));
        assertFalse(AzaleaNocturnalCycle.canSelfSeed(6000L, false, true, true, 0, 1), "daytime blocked");
        assertFalse(AzaleaNocturnalCycle.canSelfSeed(18000L, false, false, true, 0, 1), "cave parent blocked");
        assertFalse(AzaleaNocturnalCycle.canSelfSeed(18000L, false, true, false, 0, 1), "cave target blocked");
        assertFalse(AzaleaNocturnalCycle.canSelfSeed(18000L, false, true, true, 1, 1), "existing sapling blocked");
        assertFalse(AzaleaNocturnalCycle.canSelfSeed(18000L, false, true, true, 0, 2), "two mature azaleas blocked");

        // Recruitment dispersal ring must be 10..14
        var pattern = TreeRecruitment.pattern(TreeSpecies.AZALEA);
        assertEquals(10, pattern.near());
        assertEquals(14, pattern.far());

        // Block-world neighborhood scan (14-block anti-carpet check)
        TreeTestFixture.initBlocks();
        var w = new TreeTestFixture.MiniWorld(64);
        var spot = new BlockPos(0, 65, 0);
        assertTrue(TreeRecruitment.azaleaNeighborhoodOpen(w.level, spot));

        // Parent mature azalea at distance 12 is allowed (counts as 1 <= MAX_NEARBY_MATURE_AZALEAS)
        var azaleaSoil = DynamicRootySoilBlock.stateFor(Blocks.GRASS_BLOCK.defaultBlockState(), TreeSpecies.AZALEA, 15);
        assertNotNull(azaleaSoil);
        w.blocks.put(spot.east(12).below(), azaleaSoil);
        assertTrue(TreeRecruitment.azaleaNeighborhoodOpen(w.level, spot));

        // A second mature azalea within 14 blocks forbids overcrowding
        w.blocks.put(spot.west(11).below(), azaleaSoil);
        assertFalse(TreeRecruitment.azaleaNeighborhoodOpen(w.level, spot));

        // Remove second mature azalea -> open again; add one young azalea sapling at distance 13 -> blocked
        w.blocks.remove(spot.west(11).below());
        assertTrue(TreeRecruitment.azaleaNeighborhoodOpen(w.level, spot));
        w.blocks.put(spot.north(13), Blocks.AZALEA.defaultBlockState());
        assertFalse(TreeRecruitment.azaleaNeighborhoodOpen(w.level, spot));

        // Flowering azalea sapling at distance 14 also blocks; beyond 14 (15) does not block
        w.blocks.remove(spot.north(13));
        w.blocks.put(spot.south(14), Blocks.FLOWERING_AZALEA.defaultBlockState());
        assertFalse(TreeRecruitment.azaleaNeighborhoodOpen(w.level, spot));
        w.blocks.remove(spot.south(14));
        w.blocks.put(spot.south(15), Blocks.FLOWERING_AZALEA.defaultBlockState());
        assertTrue(TreeRecruitment.azaleaNeighborhoodOpen(w.level, spot));

        // Non-azalea trees do not count against the azalea cap
        var oakSoil = DynamicRootySoilBlock.stateFor(Blocks.GRASS_BLOCK.defaultBlockState(), TreeSpecies.OAK, 15);
        assertNotNull(oakSoil);
        w.blocks.put(spot.west(8).below(), oakSoil);
        assertTrue(TreeRecruitment.azaleaNeighborhoodOpen(w.level, spot));
    }

    @Test void fireflyWindowAndBioluminescentPulseStaySmoothAllNight() {
        assertFalse(AzaleaNocturnalCycle.isFireflyNight(6000L, false));
        assertTrue(AzaleaNocturnalCycle.isFireflyNight(12200L, false));
        assertTrue(AzaleaNocturnalCycle.isFireflyNight(18000L, false));
        assertTrue(AzaleaNocturnalCycle.isFireflyNight(23199L, false));
        assertFalse(AzaleaNocturnalCycle.isFireflyNight(23200L, false));

        for (int i = 0; i < 400; i++) {
            float p = AzaleaNocturnalCycle.fireflyPulse(i * 0.25, 1.23);
            assertTrue(p >= 0.42f - 1e-5f && p <= 1.0f + 1e-5f, "pulse out of range: " + p);
        }

        // Firefly count scales gently with tree growth and never exceeds 5 per mature crown
        assertEquals(0, AzaleaNocturnalCycle.firefliesForCrownSize(0, true));
        assertEquals(0, AzaleaNocturnalCycle.firefliesForCrownSize(12, false));
        assertEquals(1, AzaleaNocturnalCycle.firefliesForCrownSize(12, true));
        assertEquals(2, AzaleaNocturnalCycle.firefliesForCrownSize(45, false));
        assertEquals(3, AzaleaNocturnalCycle.firefliesForCrownSize(120, true));
        assertEquals(4, AzaleaNocturnalCycle.firefliesForCrownSize(240, false));
        assertEquals(5, AzaleaNocturnalCycle.firefliesForCrownSize(240, true));
    }

    @Test void fireflyTextureIsValid32x32RgbaPng() throws IOException {
        Path pngPath = Path.of("src/main/resources/assets/freshgenerator/textures/particle/azalea_firefly.png");
        assertTrue(Files.isRegularFile(pngPath), "Missing azalea_firefly.png");
        byte[] bytes = Files.readAllBytes(pngPath);
        assertTrue(bytes.length > 64);
        // PNG header + 32x32 8-bit RGBA (color type 6)
        assertEquals((byte) 0x89, bytes[0]);
        assertEquals((byte) 'P', bytes[1]);
        assertEquals((byte) 'N', bytes[2]);
        assertEquals((byte) 'G', bytes[3]);
        int width = ((bytes[16] & 0xFF) << 24) | ((bytes[17] & 0xFF) << 16) | ((bytes[18] & 0xFF) << 8) | (bytes[19] & 0xFF);
        int height = ((bytes[20] & 0xFF) << 24) | ((bytes[21] & 0xFF) << 16) | ((bytes[22] & 0xFF) << 8) | (bytes[23] & 0xFF);
        assertEquals(32, width);
        assertEquals(32, height);
        assertEquals(8, bytes[24]); // bit depth
        assertEquals(6, bytes[25]); // RGBA
    }
}
