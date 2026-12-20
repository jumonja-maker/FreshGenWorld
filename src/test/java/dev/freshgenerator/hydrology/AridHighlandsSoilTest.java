package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.hydro.BaseTerrain;
import dev.freshgenerator.core.hydro.HydroInputs;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AridHighlandsSoilTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @Test void slopeAndWaterChangeCoverWithoutMovingTheRockProvince() {
        var noise = new GradientNoise(17291L);
        int turf = 0, bankTurf = 0, gravel = 0, rock = 0, count = 0;
        for (int x = -256; x <= 256; x += 7) for (int z = -256; z <= 256; z += 9) {
            count++;
            var plain = AridHighlandsSoil.profile(noise, x, 190, z, .12, 0, .65, 0);
            var bank = AridHighlandsSoil.profile(noise, x, 190, z, .12, .65, .65, .8);
            var scree = AridHighlandsSoil.profile(noise, x, 190, z, .62, 0, .65, 0);
            var cliff = AridHighlandsSoil.profile(noise, x, 190, z, 1.25, -.5, .65, 0);
            assertEquals(plain, AridHighlandsSoil.profile(noise, x, 190, z, .12, 0, .65, 0));
            assertSame(cliff.rock(), cliff.top());
            assertSame(plain.rock(), cliff.rock());
            assertTrue(bank.depth() > cliff.depth());
            if (plain.top() == Blocks.GRASS_BLOCK) turf++;
            if (bank.top() == Blocks.GRASS_BLOCK) bankTurf++;
            if (scree.top() == Blocks.GRAVEL) gravel++;
            if (scree.top() == scree.rock()) rock++;
            for (var p : new AridHighlandsSoil.Profile[]{plain, bank, scree, cliff}) {
                assertTrue(p.depth() >= 2 && p.depth() <= 8);
                assertSame(p.top(), p.layer(0));
                assertSame(p.rock(), p.layer(p.depth()));
                for (int k = 1; k <= p.depth(); k++) {
                    assertNotSame(Blocks.GRAVEL, p.layer(k));
                    assertFalse(p.layer(k).defaultBlockState().isAir());
                }
            }
        }
        assertTrue(bankTurf > turf && turf > 0);
        assertTrue(gravel > count / 10 && rock > 0);
    }

    @Test void negativeChunkBordersShareSlopeCurvatureAndClimate() {
        var terrain = new BaseTerrain(new HydroInputs() {
            public double height(int x, int z) { return 190 + x * .32 + .002 * x * z + .01 * z * z; }
            public double continents(int x, int z) { return 0; }
            public double temperature(int x, int z) { return .4 + .001 * x; }
            public double moisture(int x, int z) { return -.2 + .001 * z; }
            public double erosion(int x, int z) { return 0; }
        });
        var nw = new MountainRelief(terrain, -32, -16);
        var east = new MountainRelief(terrain, -16, -16);
        var south = new MountainRelief(terrain, -32, 0);
        for (int j = 0; j <= 16; j++) {
            assertEquals(nw.slope(16, j), east.slope(0, j));
            assertEquals(nw.hollow(16, j), east.hollow(0, j));
            assertEquals(nw.moisture(16, j), east.moisture(0, j));
            assertEquals(nw.moisture(j, 16), south.moisture(j, 0));
            assertEquals(nw.dry(16, j), east.dry(0, j));
            assertEquals(nw.slope(j, 16), south.slope(j, 0));
            assertEquals(nw.hollow(j, 16), south.hollow(j, 0));
            assertEquals(nw.dry(j, 16), south.dry(j, 0));
        }
        assertEquals(.08, nw.hollow(5, 6), 1e-10);
    }

    @Test void profileStopsAtVoidsWaterOresAndSpecialSurfaces() {
        for (var block : new Block[]{Blocks.AIR, Blocks.CAVE_AIR, Blocks.WATER, Blocks.LAVA, Blocks.IRON_ORE,
                Blocks.DIRT_PATH, Blocks.ICE, Blocks.ROOTED_DIRT, Blocks.ACACIA_LOG, Blocks.SAND})
            assertFalse(AridHighlandsSoil.replaceable(block));
    }

    @Test void mesaRimKeepsPatchesOfSodOnBenchesAndLeavesUnrelatedMountainsAlone() {
        int bare = 0, thin = 0, turf = 0;
        for (long seed : new long[]{17291, -942113, 7085068125429345954L}) {
            var noise = DecorClearance.noiseOf(seed);
            for (int x = -256; x <= 256; x += 7) for (int z = -256; z <= 256; z += 9) {
                assertEquals(-1, MesaRim.cover(noise, x, z, 1.4, -.5, 0));
                assertEquals(-1, MesaRim.cover(noise, x, z, .1, .2, .06));
                assertEquals(0, MesaRim.cover(noise, x, z, .88, 1, .8));
                int flat = MesaRim.cover(noise, x, z, .1, 0, .8);
                assertTrue(flat >= MesaRim.cover(noise, x, z, .55, 0, .8));
                if (flat == 0) bare++;
                if (flat == 1) thin++;
                if (flat == 2) turf++;
            }
        }
        assertTrue(bare > 0 && thin > 0 && turf > bare);
    }

    @Test void rillsAreShallowAndHaveADownhillOutlet() {
        var noise = new GradientNoise(58391);
        for (int gradient : new int[]{-3, -1, 0, 1, 3}) {
            var terrain = new BaseTerrain(new HydroInputs() {
                public double height(int x, int z) { return 200.25 + gradient * x; }
                public double continents(int x, int z) { return 0; }
                public double temperature(int x, int z) { return .6; }
                public double moisture(int x, int z) { return -.4; }
                public double erosion(int x, int z) { return 0; }
            });
            int cut = 0, intact = 0;
            for (int z = -128; z < 128; z++) {
                int depth = MesaRim.incision(terrain, noise, 0, 200, z, .2);
                assertTrue(depth >= 0 && depth <= 2);
                if (depth > 0) {
                    assertTrue(terrain.at(-Integer.signum(gradient), z) < 200 - depth);
                    cut++;
                } else intact++;
            }
            assertEquals(Math.abs(gradient) > 1, cut > 0);
            assertTrue(intact > 0);
        }
    }
}
