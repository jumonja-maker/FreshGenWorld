package dev.freshgenerator.core.hydro;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HydroPitInletTest {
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
