package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.GradientNoise;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SemiDesertSoilTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @Test void hollowsCollectSoilAndBanksFavourGrassWhileRockShowsThroughOnScarps() {
        var n = new GradientNoise(-959L);
        int grasses = 0, near = 0, arid = 0, cooler = 0, atMinimum = 0;
        for (int z = -300; z < 300; z += 7) for (int x = -300; x < 300; x += 9) {
            var plain = SemiDesertSoil.profile(n, -959L, x, z, .75, 0, 0, 0, false);
            var foot = SemiDesertSoil.profile(n, -959L, x, z, .75, 0, .7, .5, false);
            var slope = SemiDesertSoil.profile(n, -959L, x, z, .75, 1.2, -.7, 0, false);
            var cool = SemiDesertSoil.profile(n, -959L, x, z, .2, 0, 0, 0, false);
            assertEquals(plain, SemiDesertSoil.profile(n, -959L, x, z, .75, 0, 0, 0, false));
            assertSame(Blocks.STONE, slope.top());
            // The lower bound can conceal the difference where the sediment bed is thinnest.
            if (foot.depth() == slope.depth()) {
                assertEquals(3, foot.depth());
                atMinimum++;
            } else assertTrue(foot.depth() > slope.depth());
            if (foot.top() == Blocks.GRASS_BLOCK) near++;
            if (plain.top() == Blocks.GRASS_BLOCK) grasses++;
            if (plain.top() == Blocks.SAND || plain.top() == Blocks.RED_SAND) arid++;
            if (cool.top() == Blocks.SAND || cool.top() == Blocks.RED_SAND) cooler++;
        }
        assertEquals(4, atMinimum); // 4 of 5762 fixed sites round to the three-block minimum
        assertTrue(near > grasses * 3 && grasses > 0);
        assertTrue(arid > cooler * 3 && arid > 0);
    }

    @Test void stableBedAndUnbrokenSoilProfile() {
        var n = new GradientNoise(17);
        for (int j = -4096; j < 4096; j++) {
            var p = SemiDesertSoil.profile(n, 17, j, j*17, .65, .1, 0, 0, j%7==0);
            assertTrue(p.depth() >= 3 && p.depth() <= 9);
            assertTrue(p.cover() >= 1 && p.cover() + p.carbonate() <= p.depth());
            assertSame(p.top(), p.layer(0));
            assertSame(p.rock(), p.layer(p.depth()));
            if (p.top() == Blocks.RED_SAND) assertSame(Blocks.RED_SANDSTONE, p.rock());
            if (p.top() == Blocks.SAND) assertSame(Blocks.SANDSTONE, p.rock());
            if (j%7==0) assertFalse(p.top() == Blocks.RED_SAND || p.top() == Blocks.SAND);
            for (int d = 0; d <= p.depth(); d++) assertFalse(p.layer(d).defaultBlockState().isAir());
        }
        for (var block : new net.minecraft.world.level.block.Block[] {Blocks.AIR, Blocks.WATER, Blocks.LAVA,
                Blocks.IRON_ORE, Blocks.COPPER_ORE, Blocks.DIRT_PATH, Blocks.ROOTED_DIRT, Blocks.OAK_LOG})
            assertFalse(SemiDesertSoil.soil(block));
    }
}
