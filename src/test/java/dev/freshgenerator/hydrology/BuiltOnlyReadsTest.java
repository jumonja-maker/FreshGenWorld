package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroInputs;
import dev.freshgenerator.core.hydro.HydroModel;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

/** The readers on the server thread build no drainage model (AGENTS.md; code review 01.12): the search of a cave biome
 * reads the density of the world built-only (HydrologyDensity.readBuiltOnly), and a column counts as built only with the
 * tiles of its neighbours and off the deep sea floor, whose columns build the canyons (HydroBiomes.readable). */
class BuiltOnlyReadsTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    /** A strip of land between two deep seas (x < -300, x > 900), rising to a ridge at x = 300: every river runs down to
     * a sea (an endless slope grows the catchments of one tile past any memory). */
    record Coast() implements HydroInputs {
        public double height(int x, int z) { return x < -300 || x > 900 ? 30 : 77 + 0.05 * (300 - Math.abs(x - 300)); }
        public double continents(int x, int z) { return x < -300 || x > 900 ? -0.6 : 0.3; }
        public double temperature(int x, int z) { return 0.3; }
        public double moisture(int x, int z) { return 0.2; }
        public double erosion(int x, int z) { return 0; }
    }

    @Test void theSearchThreadBuildsNoModel() {
        HydroField field = new HydroField(new HydroModel(new Coast(), 7));
        HydrologyDensity.Sampler terrain = new HydrologyDensity.Sampler(field, false, null), banks = new HydrologyDensity.Sampler(field, true, null);
        boolean was = HydrologyDensity.readBuiltOnly(true);
        try {
            assertFalse(was);
            // Unbuilt land: the ground before the rivers, the banks as away from water, nothing of the model built.
            assertEquals(field.model().terrain().at(40, 40), terrain.sampleValue(null, 40, 12, 40), 1e-4);
            assertEquals(1f, banks.sampleValue(null, 40, 12, 40));
            assertFalse(field.ready(40, 40));
            assertEquals(0, field.model().tilesCached(), "lattice tiles built on the search thread");
            // Another thread reads the model as ever (and builds it).
            float other = CompletableFuture.supplyAsync(() -> terrain.sampleValue(null, 40, 12, 40)).join();
            assertEquals((float) field.terrainAt(40, 40), other, 1e-4);
            assertTrue(field.ready(40, 40));
            // Built now: the next place the search thread looks for reads the carved ground (each place starts afresh).
            HydrologyDensity.readBuiltOnly(true);
            assertTrue(HydroBiomes.readable(field, 40, 40));
            assertEquals((float) field.terrainAt(40, 40), terrain.sampleValue(null, 40, 12, 40), 1e-4);
        } finally {
            HydrologyDensity.readBuiltOnly(false);
        }
        assertFalse(HydrologyDensity.readBuiltOnly(false), "still built-only after the search");
    }

    @Test void aColumnIsReadableOnlyWithItsNeighboursBuilt() {
        HydroField field = new HydroField(new HydroModel(new Coast(), 11));
        field.column(64, 64, new HydroField.Column());
        assertTrue(field.ready(64, 64) && field.ready(127, 0) && !field.ready(128, 0) && !field.ready(64, -1));
        assertTrue(HydroBiomes.readable(field, 64, 64));
        // On the border of the tile the containment of a dry column reads the next tile.
        assertFalse(HydroBiomes.readable(field, 127, 64), "a neighbour in an unbuilt tile");
        assertFalse(HydroBiomes.readable(field, 64, 0), "a neighbour in an unbuilt tile");
        field.column(128 + 64, 64, new HydroField.Column());
        assertTrue(HydroBiomes.readable(field, 127, 64));
        assertFalse(HydroBiomes.readable(field, 300, 64), "a column of an unbuilt tile");
    }

    @Test void theDeepSeaFloorIsNeverReadable() {
        HydroField field = new HydroField(new HydroModel(new Coast(), 13));
        // Build the tiles of the deep sea west of the coast and of the land: the columns of the deep floor still build the
        // canyons when evaluated.
        for (int x = -640; x < -128; x += 128) field.column(x + 64, 64, new HydroField.Column());
        assertTrue(field.ready(-450, 64) && field.ready(-200, 64));
        assertFalse(HydroBiomes.readable(field, -450, 64), "a column of the deep sea floor");
        assertTrue(HydroBiomes.readable(field, -200, 64), "land of a built tile");
        // Beside the deep floor (the foot of the cliff of the coast), too: its containment reads the floor.
        var ground = field.model().terrain();
        double deep = HydroModel.SEA_LEVEL - dev.freshgenerator.core.hydro.SeaCanyons.FADE_NONE;
        int cliff = Integer.MIN_VALUE;
        for (int x = -330; x < -270 && cliff == Integer.MIN_VALUE; x++) if (ground.at(x, 64) >= deep && ground.at(x - 1, 64) < deep) cliff = x;
        assertNotEquals(Integer.MIN_VALUE, cliff, "no cliff");
        assertFalse(HydroBiomes.readable(field, cliff, 64), "beside the deep floor at " + cliff);
    }

    @Test void landWithoutTheRiverLayerKeepsItsBiome() {
        // fromColumn without rivers (null) is the land the cave layer reads: no river biome over a wide river.
        @SuppressWarnings("unchecked") net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> plains =
                (net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>) (net.minecraft.core.Holder<?>) net.minecraft.core.Holder.direct("plains");
        HydroField.Column c = new HydroField.Column();
        c.base = 70; c.terrain = 66; c.water = 68; c.kind = HydroField.RIVER; c.width = 12;
        assertSame(plains, HydroBiomes.fromColumn((qx, qy, qz) -> plains, c, 0, 17, 0, null, 100));
        assertSame(plains, HydroBiomes.landAbove((qx, qy, qz) -> plains, 0, 17, 0, 70, false, null, null));
    }
}
