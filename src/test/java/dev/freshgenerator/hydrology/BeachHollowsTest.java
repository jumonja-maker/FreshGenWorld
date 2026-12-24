package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroInputs;
import dev.freshgenerator.core.hydro.HydroModel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BeachHollowsTest {
    private record Shelf(double low, int end, boolean shore) implements HydroInputs {
        Shelf(double low, int end) { this(low, end, false); }
        public boolean coastalBank(int x, int z) { return shore && z < 0; }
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

    @Test void waterCanSpanTwoAquiferCellsOnlyInsideABoundedDepression() {
        var closed = new Shelf(55, 8).field();
        var search = BeachHollows.basinSearch();
        assertTrue(search.enclosedSurface(closed, -1, 0));
        assertTrue(search.enclosedSurface(closed, 1, 7));
        assertFalse(search.enclosedSurface(closed, 4, 0));
        assertFalse(BeachHollows.basinSearch().enclosedSurface(new Shelf(49, 8).field(), 0, 0));
        assertFalse(BeachHollows.basinSearch().enclosedSurface(new Shelf(57, Integer.MAX_VALUE).field(), 0, 0));
    }

    @Test void dryTurfOnlyClosesTinyRoundingPockets() {
        var probe = new BeachHollows();
        assertTrue(probe.closed(new Shelf(61.97, 0).field(), 0, 0, true));
        assertFalse(probe.closed(new Shelf(62.03, 0).field(), 0, 0, true));
        // Two low lattice nodes four blocks apart give five consecutive water cells.
        var five = new Shelf(61.97, 4).field();
        assertFalse(probe.closed(five, 0, 0, true));
        assertTrue(probe.closed(five, 0, 0));
        var deeper = new Shelf(61.5, 0).field();
        assertFalse(probe.closed(deeper, 0, 0, true));
        assertTrue(probe.closed(deeper, 0, 0));
    }

    @Test void mixedBackshoreUsesOneDecisionAcrossAReachBoundary() {
        var probe = new BeachHollows();
        var edge = new Shelf(61.5, 4, true).field();
        assertTrue(probe.backshore(edge, 0, -1));
        assertTrue(probe.backshore(edge, 0, 4));
        assertFalse(probe.backshore(new Shelf(61.5, 4).field(), 0, 4));
        assertFalse(probe.backshore(new Shelf(60.5, 4, true).field(), 0, 4));
        assertFalse(probe.backshore(new Shelf(61.5, Integer.MAX_VALUE, true).field(), 0, 4));
    }

    @Test void onlyRoundingDepthExtendsAcrossAWideSandBar() {
        var probe = BeachHollows.marginSearch();
        var bar = new Shelf(61.875, 96).field();
        assertFalse(probe.closed(bar, 0, 0));
        assertTrue(probe.margin(bar, 0, 0));
        assertTrue(probe.margin(bar, 0, 96));
        assertFalse(probe.margin(new Shelf(61.75, 96).field(), 0, 0));
        assertFalse(probe.margin(new Shelf(61.875, 400).field(), 0, 0));
        assertFalse(probe.margin(new Shelf(61.875, Integer.MAX_VALUE).field(), 0, 16));
    }

    @Test void mixedMarginKeepsItsOwnDepthAndAreaLimits() {
        var probe = BeachHollows.marginSearch();
        assertTrue(probe.margin(new Shelf(60.875, 4).field(), 0, 0));
        assertFalse(probe.margin(new Shelf(60, 4).field(), 0, 0));
        assertFalse(probe.margin(new Shelf(60.875, 64).field(), 0, 0));
    }
}
