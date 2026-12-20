package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.hydro.HydroField;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LakeDepositsTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @Test void seededPatchesKeepMostGravelAndExcludeShallowsAndChannels() {
        var noise = DecorClearance.noiseOf(-1393061599873916609L);
        var other = DecorClearance.noiseOf(245796727436974097L);
        var c = new HydroField.Column();
        c.water = 95;
        int selected = 0, grouped = 0, different = 0;
        for (int x = -64; x < 64; x++) for (int z = -64; z < 64; z++) {
            c.kind = HydroField.LAKE;
            c.width = 0;
            c.terrain = 91;
            if (!LakeDeposits.patch(c, noise, x, z)) continue;
            selected++;
            if (LakeDeposits.patch(c, noise, x + 1, z) || LakeDeposits.patch(c, noise, x, z - 1)) grouped++;
            if (!LakeDeposits.patch(c, other, x, z)) different++;
            c.terrain = Math.nextUp(91.0);
            assertFalse(LakeDeposits.patch(c, noise, x, z));
            c.terrain = 75;
            assertTrue(LakeDeposits.patch(c, noise, x, z));
            c.width = 4;
            assertFalse(LakeDeposits.patch(c, noise, x, z));
            c.width = 0;
            for (int kind : new int[]{HydroField.NONE, HydroField.RIVER, HydroField.POOL, HydroField.DRY}) {
                c.kind = kind;
                assertFalse(LakeDeposits.patch(c, noise, x, z));
            }
        }
        assertTrue(selected > 500 && selected < 5000);
        assertTrue(grouped > .8 * selected && different > .5 * selected);
    }

    @Test void onlyBareSubmergedGravelChangesAndIntermediateSlopesKeepIt() {
        var bed = Blocks.GRAVEL.defaultBlockState();
        var water = Blocks.WATER.defaultBlockState();
        assertTrue(LakeDeposits.exposedGravel(bed, water));
        assertFalse(LakeDeposits.exposedGravel(Blocks.SAND.defaultBlockState(), water));
        assertFalse(LakeDeposits.exposedGravel(bed, water.setValue(LiquidBlock.LEVEL, 2)));
        assertFalse(LakeDeposits.exposedGravel(bed, Blocks.SEAGRASS.defaultBlockState()));
        assertFalse(LakeDeposits.exposedGravel(bed, Blocks.AIR.defaultBlockState()));
        assertSame(Blocks.CLAY, LakeDeposits.cover(.36));
        assertNull(LakeDeposits.cover(.45));
        assertSame(Blocks.STONE, LakeDeposits.cover(.60));
    }
}
