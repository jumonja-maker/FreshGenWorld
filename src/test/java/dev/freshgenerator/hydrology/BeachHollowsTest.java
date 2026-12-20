package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroInputs;
import dev.freshgenerator.core.hydro.HydroModel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BeachHollowsTest {
    private record Shelf(double low, int end) implements HydroInputs {
        public double height(int x, int z) { return x == 0 && z >= 0 && z <= end ? low : 63; }
        public double continents(int x, int z) { return 0; }
        public double temperature(int x, int z) { return 0; }
        public double moisture(int x, int z) { return 0; }
        public double erosion(int x, int z) { return 0; }
        HydroField field() { return new HydroField(new HydroModel(this, 7), true); }
    }

    @Test void onlySmallClosedShallowsAcrossChunkBorders() {
        var probe = new BeachHollows();
        var pocket = new Shelf(59.75, 4).field();
        assertTrue(probe.closed(pocket, -1, 0));
        assertTrue(probe.closed(pocket, 1, 3));
        assertFalse(probe.closed(pocket, 4, 0));
        assertFalse(probe.closed(new Shelf(59, 4).field(), 1, 0));
        assertFalse(probe.closed(new Shelf(60, 32).field(), 0, 0));
        assertFalse(probe.closed(new Shelf(61, Integer.MAX_VALUE).field(), 0, 0));
    }
}
