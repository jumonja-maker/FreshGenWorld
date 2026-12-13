package dev.freshgenerator.hydrology;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Regression contracts for HillsideSprings watertight basin invariants and custom-biome endemic geometry. */
final class SpringsAndEndemicDecorTest {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static long pack(int x, int z) { return ((long) x << 32) | (z & 0xffffffffL); }

    @Test void hillsideSpringWatertightBasinRejectsAnyMissingCardinalRimBlock() {
        Set<Long> water = Set.of(pack(5, 5), pack(6, 5), pack(7, 5), pack(6, 6));
        Set<Long> rim = new HashSet<>();
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (long w : water) {
            int x = (int) (w >> 32), z = (int) w;
            for (int[] d : dirs) {
                long nk = pack(x + d[0], z + d[1]);
                if (!water.contains(nk)) rim.add(nk);
            }
        }
        assertTrue(HillsideSprings.isWatertightBasin(water, rim));
        assertFalse(HillsideSprings.isWatertightBasin(Set.of(), rim));
        for (long r : rim) {
            Set<Long> leaky = new HashSet<>(rim);
            leaky.remove(r);
            assertFalse(HillsideSprings.isWatertightBasin(water, leaky),
                    "Removing any single cardinal rim block must fail watertight check");
        }
    }

    @Test void saltFlatPolygonalRimFormsDeterministicSparseCellularSeams() {
        int seams = 0;
        int total = 0;
        for (int z = -40; z < 40; z++) for (int x = -40; x < 40; x++) {
            double r1 = BiomeMicroDecor.polygonalRim(1234567L, x, z, 11.0);
            double r2 = BiomeMicroDecor.polygonalRim(1234567L, x, z, 11.0);
            assertEquals(r1, r2, 1e-12);
            assertTrue(r1 >= 0.0 && r1 <= 1.0);
            total++;
            if (r1 <= 0.12) seams++;
        }
        double share = (double) seams / total;
        assertTrue(share > 0.10 && share < 0.35, "Salt flat polygonal seams should form sparse natural polygons: " + share);
    }
}
