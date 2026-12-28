package dev.freshgenerator.core.hydro;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HydroLakesMaskReuseTest {
    @Test void alternatingNaturalAndChannelFillsKeepIdenticalDepthAndConnectivity() {
        var m = new HydroModel(new HydroModelTest.Field(
                (x, z) -> Math.abs(x) <= 32 && Math.abs(z) <= 32 ? 80.0 : 160.0,
                (x, z) -> 0.4, 0, 0.2, 0), 42);
        long[] seeds = {HydroModel.node(0, 0)};
        // At Y90 the first column outside the square is already Y100. The same 4225
        // columns exercise both dense and sparse cleanup as the surrounding box grows.
        for (int size : new int[]{129, 545}) {
            int half = size / 2;
            boolean[] channel = new boolean[size * size];
            for (int z = 0; z < size; z++) channel[half + size * z] = true;
            try (var s = new HydroLakes.Search(m, -half, -half, size, size)) {
                s.seen = s.bits = null; // simulate a cold worker regardless of the preceding test
                var plain = HydroLakes.fill(s, seeds, 90, null);
                assertSame(s.seen, s.bits);
                assertEquals(65 * 65, plain.count);
                assertEquals(10.5, plain.depthMean);
                assertEquals(plain.count, plain.deep);

                var split = HydroLakes.fill(s, seeds, 90, channel);
                assertNotSame(s.seen, s.bits);
                assertEquals(64 * 65, split.count);
                assertTrue(split.contains(-32, 0));
                assertTrue(split.contains(32, 0));
                assertFalse(split.contains(0, 0));
                assertTrue(plain.contains(0, 0));

                // Spill at the top forces the bucket search and another fill on the same buffers.
                var high = HydroLakes.highest(s, seeds, 160, 80, null);
                assertEquals(159, high.level);
                assertTrue(high.contains(0, 0));
                var again = HydroLakes.fill(s, seeds, 90, null);
                assertArrayEquals(plain.bits, again.bits);
                assertEquals(plain.depthMean, again.depthMean);
                assertArrayEquals(split.bits, HydroLakes.fill(s, seeds, 90, channel).bits);
                for (int i = 0; i < (size * size + 63) >>> 6; i++) {
                    assertEquals(0L, s.seen[i]);
                    assertEquals(0L, s.bits[i]);
                }
            }
        }
    }
}
