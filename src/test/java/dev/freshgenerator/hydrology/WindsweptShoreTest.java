package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.GradientNoise;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WindsweptShoreTest {
    @Test void leavesWaterCliffsAndHighGroundAlone() {
        var noise = new GradientNoise(456);
        for (int x = -64; x < 64; x++) {
            assertEquals(0, WindsweptShore.rise(noise, x, 0, 62, 0));
            assertEquals(0, WindsweptShore.rise(noise, x, 0, 61.99, 0));
            assertEquals(0, WindsweptShore.rise(noise, x, 0, 62.5, .2));
            assertEquals(0, WindsweptShore.rise(noise, x, 0, 66, 0));
        }
    }

    @Test void lowRidgesCrossChunkEdgesWithoutWalls() {
        var noise = new GradientNoise(2759);
        int[] counts = new int[3];
        for (int z = -64; z < 64; z++) for (int x = -64; x < 64; x++) {
            int n = WindsweptShore.rise(noise, x, z, 62.5, .03);
            counts[n]++;
            assertTrue(Math.abs(n - WindsweptShore.rise(noise, x - 1, z, 62.5, .03)) <= 1);
            assertTrue(Math.abs(n - WindsweptShore.rise(noise, x, z - 1, 62.5, .03)) <= 1);
        }
        for (int n : counts) assertTrue(n > 300);
    }
}
