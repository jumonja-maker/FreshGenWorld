package dev.freshgenerator.underground;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The places of the hot bottom the biome search answers (CaveSpot.safe -> CaveDecor.hotFloorSafe) never get lava or
 * magma from the dressing of its floor (CaveDecor.hotFloor), whatever the random value of the block. */
class CaveDecorHotFloorTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @Test void aSafeFloorGetsNoLavaAndNoMagma() {
        int safe = 0;
        for (long seed : new long[]{0, 7, 42, 2718281828L, -3491845339535130L}) {
            for (int z = -600; z < 600; z += 7) for (int x = -600; x < 600; x += 7) {
                if (!CaveDecor.hotFloorSafe(seed, x, z)) continue;
                safe++;
                for (double u : new double[]{0, 0.1, 0.25, 0.5, 0.75, 0.9, 0.999999}) {
                    int k = CaveDecor.hotFloor(seed, x, z, u);
                    assertNotEquals(CaveDecor.FLOOR_LAVA, k, "lava on a safe floor at " + x + " " + z);
                    assertNotEquals(CaveDecor.FLOOR_MAGMA, k, "magma on a safe floor at " + x + " " + z);
                }
            }
        }
        assertTrue(safe > 1000, "almost no safe floor: " + safe);
    }
}
