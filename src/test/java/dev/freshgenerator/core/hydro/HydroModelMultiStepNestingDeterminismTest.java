package dev.freshgenerator.core.hydro;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

/** Regression lock for BUG-C02 (multi-step fill-spill nesting across 3 basins) and BUG-H11 (atomic Group upgrade &
 * VarHandle publication under concurrent 16-thread contention). */
class HydroModelMultiStepNestingDeterminismTest {
    /** Three-basin chain on a tilted continental plateau:
     * pitA (at x=-360, floor ~76, saddle ~84 into pitX) -> pitX (at x=0, floor ~72, saddle ~79 into pitB)
     * -> pitB (at x=+360, floor ~66, outer rim ~91 before falling to sea at x>+1800).
     * Because pitB's outer rim (91) exceeds BOTH pitA's saddle (84) and pitX's saddle (79),
     * all three basins must merge into a single nested lake group at level ~91 regardless of call order or concurrency. */
    private static HydroInputs threeBasinChain() {
        return new HydroInputs() {
            @Override public double height(int x, int z) {
                // High plateau with broad outer rim around 92, falling off cleanly to sea beyond r > 900.
                double dxSea = Math.max(0.0, Math.hypot(x - 100.0, z) - 700.0);
                double base = 93.0 - 0.045 * dxSea;
                // Pit A around (-360, 0): floor ~76
                double dA = ((x + 360.0) * (x + 360.0) + z * (double) z) / (2.0 * 95.0 * 95.0);
                double pA = 18.0 * Math.exp(-dA);
                // Saddle channel between A and X (y ~84): narrow notch along z=0 for x in [-360, 0]
                double sAX = (x >= -360 && x <= 0) ? 9.0 * Math.exp(-(z * (double) z) / (2.0 * 35.0 * 35.0)) : 0.0;
                // Pit X around (0, 0): floor ~72
                double dX = (x * (double) x + z * (double) z) / (2.0 * 95.0 * 95.0);
                double pX = 22.0 * Math.exp(-dX);
                // Saddle channel between X and B (y ~79): lower notch along z=0 for x in [0, 360]
                double sXB = (x >= 0 && x <= 360) ? 14.0 * Math.exp(-(z * (double) z) / (2.0 * 35.0 * 35.0)) : 0.0;
                // Pit B around (+360, 0): floor ~66
                double dB = ((x - 360.0) * (x - 360.0) + z * (double) z) / (2.0 * 110.0 * 110.0);
                double pB = 27.0 * Math.exp(-dB);
                double notch = Math.max(sAX, sXB);
                double h = base - Math.max(Math.max(pA, Math.max(pX, pB)), notch);
                // Tiny deterministic micro-slope so no flat ties exist.
                return h + 0.0007 * ((x * 13 + z * 7) & 31) * 0.01;
            }
            @Override public double continents(int x, int z) { return Math.hypot(x - 100.0, z) < 1100.0 ? 0.35 : -0.35; }
            @Override public double temperature(int x, int z) { return 0.1; }
            @Override public double moisture(int x, int z) { return 0.35; }
            @Override public double erosion(int x, int z) { return 0.0; }
        };
    }

    @Test
    void threeBasinChainProducesIdenticalMergedGroupRegardlessOfQueryOrder() {
        HydroInputs inputs = threeBasinChain();
        int[][] orders = {
                {-360, 0, 360}, // A -> X -> B
                {-360, 360, 0}, // A -> B -> X
                {0, -360, 360}, // X -> A -> B
                {0, 360, -360}, // X -> B -> A
                {360, 0, -360}, // B -> X -> A
                {360, -360, 0}  // B -> A -> X
        };

        double refRim = Double.NaN;
        int refWater = Integer.MIN_VALUE;
        int refMembers = -1;

        for (int[] ord : orders) {
            HydroModel m = new HydroModel(inputs, 202612L);
            long[] pits = new long[3];
            for (int k = 0; k < 3; k++) {
                pits[k] = m.terminal(HydroModel.nodeAt(ord[k], 0));
                assertNotEquals(HydroModel.OCEAN_ID, pits[k], "pit at x=" + ord[k] + " must not be ocean");
            }
            // Query groups strictly in the permutation order.
            for (int k = 0; k < 3; k++) {
                m.decided(m.group(pits[k]));
            }
            long pitA = m.terminal(HydroModel.nodeAt(-360, 0));
            long pitX = m.terminal(HydroModel.nodeAt(0, 0));
            long pitB = m.terminal(HydroModel.nodeAt(360, 0));
            assertTrue(pitA != pitX && pitX != pitB && pitA != pitB, "synthetic terrain must have 3 distinct pits");

            HydroModel.Group gA = m.decided(m.group(pitA));
            HydroModel.Group gX = m.decided(m.group(pitX));
            HydroModel.Group gB = m.decided(m.group(pitB));

            assertEquals(gB.flood.level, gA.flood.level, 1e-6, "pitA rim must match outer pitB rim");
            assertEquals(gB.flood.level, gX.flood.level, 1e-6, "pitX rim must match outer pitB rim");
            assertEquals(m.water(gB), m.water(gA), "pitA water level must match pitB");
            assertEquals(m.water(gB), m.water(gX), "pitX water level must match pitB");
            assertTrue(gA.pits.length >= 3, "merged group must contain all 3 nested pits, got " + gA.pits.length);

            if (Double.isNaN(refRim)) {
                refRim = gB.flood.level;
                refWater = m.water(gB);
                refMembers = gB.pits.length;
            } else {
                assertEquals(refRim, gB.flood.level, 1e-6, "rim level varied with query order");
                assertEquals(refWater, m.water(gB), "water level varied with query order");
                assertEquals(refMembers, gB.pits.length, "member count varied with query order");
            }
        }
    }

    @Test
    void sixteenThreadsConvergeOnIdenticalMergedGroupAndWaterLevel() throws Exception {
        HydroInputs inputs = threeBasinChain();
        HydroModel ref = new HydroModel(inputs, 202612L);
        long refPitA = ref.terminal(HydroModel.nodeAt(-360, 0));
        long refPitX = ref.terminal(HydroModel.nodeAt(0, 0));
        long refPitB = ref.terminal(HydroModel.nodeAt(360, 0));
        int expectedWater = ref.water(ref.decided(ref.group(refPitA)));
        double expectedRim = ref.decided(ref.group(refPitB)).flood.level;

        ExecutorService pool = Executors.newFixedThreadPool(16);
        try {
            for (int trial = 0; trial < 4; trial++) {
                HydroModel m = new HydroModel(inputs, 202612L);
                CyclicBarrier barrier = new CyclicBarrier(16);
                int[] xs = {-360, 0, 360};
                List<Future<double[]>> futures = new ArrayList<>();
                for (int t = 0; t < 16; t++) {
                    final int tid = t;
                    futures.add(pool.submit(() -> {
                        barrier.await();
                        int startX = xs[tid % 3];
                        long pit = m.terminal(HydroModel.nodeAt(startX, 0));
                        HydroModel.Group g = m.decided(m.group(pit));
                        int w = m.water(g);
                        // Also query the other two pits after concurrent publication.
                        HydroModel.Group gA = m.decided(m.group(refPitA));
                        HydroModel.Group gX = m.decided(m.group(refPitX));
                        HydroModel.Group gB = m.decided(m.group(refPitB));
                        return new double[]{g.flood.level, w, gA.flood.level, gX.flood.level, gB.flood.level,
                                m.water(gA), m.water(gX), m.water(gB)};
                    }));
                }
                for (Future<double[]> f : futures) {
                    double[] r = f.get();
                    assertEquals(expectedRim, r[0], 1e-6);
                    assertEquals(expectedWater, (int) r[1]);
                    assertEquals(expectedRim, r[2], 1e-6);
                    assertEquals(expectedRim, r[3], 1e-6);
                    assertEquals(expectedRim, r[4], 1e-6);
                    assertEquals(expectedWater, (int) r[5]);
                    assertEquals(expectedWater, (int) r[6]);
                    assertEquals(expectedWater, (int) r[7]);
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
