package dev.freshgenerator.core.hydro;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HydroPitInletTest {
    @Test void twoHighPitsShareOneTailAfterMeetingAtTheSameLevel() {
        var stem = new HydroOutlet(new double[]{0,0,0,0,0,0}, new double[]{0,2,4,6,8,10}, 1.6,
                new int[]{142,141,141,141,141,141,140,139,139,138,137}, 1);
        var branch = new HydroOutlet(new double[]{6,4,2,0,0,0,0,0}, new double[]{2,2,2,2,4,6,8,10}, 1.6,
                new int[]{144,144,143,143,142,141,141,140,140,140,139,138,138,137,137}, 1);
        var pool = new HydroOutlet(new double[]{0,6}, new double[]{10,2}, 1.6, new int[]{137}, 1);
        for (var order : java.util.List.of(java.util.List.of(stem, branch, pool), java.util.List.of(pool, branch, stem))) {
            var paths = new java.util.ArrayList<>(order);
            HydroOutlet.joinInflows(paths);
            assertSame(stem, paths.get(order.indexOf(stem)));
            assertSame(pool, paths.get(order.indexOf(pool)));
            HydroOutlet joined = paths.get(1);
            assertEquals(6, joined.length);
            double[] meeting = new double[5], receiver = new double[5];
            joined.evaluate(0, 2, meeting);
            stem.evaluate(0, 2, receiver);
            assertEquals(141, meeting[1]);
            assertEquals(receiver[1], meeting[1]);
            joined.evaluate(0, 6, meeting);
            assertEquals(0, meeting[2], "there is no second downstream bed");
        }
    }

    @Test void wetDonorContinuesAcrossAPitWithNoOutgoingReach() {
        HydroModel model = new HydroModel(HydroModelTest.rugged(1), 1);
        long pit = HydroModel.node(-21, 20);
        assertEquals(HydroModel.PIT, model.receiver(pit));
        assertEquals(HydroModel.BASIN_FLAG, model.down(pit));
        assertNull(model.reach(pit));
        HydroModel.Group basin = model.basinOf(pit);
        HydroOutlet[] inlets = model.inlets(basin);
        assertEquals(1, inlets.length);
        HydroOutlet inlet = inlets[0];
        assertEquals(model.x(pit), inlet.bx);
        assertEquals(model.z(pit), inlet.bz);
        assertTrue(basin.mask.contains((int) inlet.ax, (int) inlet.az));
        assertArrayEquals(new int[]{model.water(basin)}, inlet.water);
        // The shore and the pit touch diagonally. A player needs water across a face.
        assertEquals(1, Math.abs(inlet.ax - inlet.bx));
        assertEquals(1, Math.abs(inlet.az - inlet.bz));
        double[] sample = new double[5];
        inlet.evaluate(inlet.ax, inlet.bz, sample);
        assertEquals(1, sample[2]);
        assertTrue(sample[0] <= sample[1]);
    }

    @Test void upperPitDrainsTowardTheLowerShoreWithoutAnArtificialDropAtTheJunction() {
        HydroModel model = new HydroModel(HydroModelTest.rugged(1), 1);
        long pit = HydroModel.node(-21, 20);
        HydroReach donor = model.reach(model.mainDonor(pit));
        int x = model.x(pit), z = model.z(pit);
        HydroModel.Group basin = model.basinOf(pit);
        // Keep the real tributary and its valley. Move the receiving shore farther
        // down that valley to exercise a second, lower pool in the same basin.
        int low = model.water(basin) - 12;
        basin.water = low;
        basin.mask = new HydroLakes.Mask(x + 22, z - 12, 1, 1, low, new long[]{1}, 1);
        int top = donor.waterLevel(model, donor.length);
        assertTrue(top > low);
        HydroOutlet inlet = HydroOutlet.inlet(model, basin, donor);
        assertNotNull(inlet);
        assertEquals(x, inlet.ax);
        assertEquals(z, inlet.az);
        assertEquals(top, inlet.water[0]);
        assertEquals(low, inlet.water[inlet.water.length - 1]);
        for (int i = 1; i < inlet.water.length; i++) {
            int drop = inlet.water[i - 1] - inlet.water[i];
            assertTrue(drop >= 0 && drop <= 1, "drop " + drop + " at " + i);
        }
        basin.mask = new HydroLakes.Mask(x + 1, z, 1, 1, top, new long[]{1}, 1);
        assertNull(HydroOutlet.inlet(model, basin, donor), "already connected by a face");
    }
}
