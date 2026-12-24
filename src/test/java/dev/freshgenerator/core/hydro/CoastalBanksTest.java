package dev.freshgenerator.core.hydro;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CoastalBanksTest {
    // A flat terrace on one side of a four-block cell, a shelf on the other.
    private record Bluff(boolean ocean, boolean rotate) implements HydroInputs {
        public double height(int x, int z) { return (rotate ? z : x) < -12 ? 69 : 54; }
        public boolean coastalBank(int x, int z) { return ocean; }
        public double continents(int x, int z) { return -.19; }
        public double temperature(int x, int z) { return .1; }
        public double moisture(int x, int z) { return 0; }
        public double erosion(int x, int z) { return 0; }
    }

    private record Beach(double land, boolean ocean, boolean rotate) implements HydroInputs {
        public double height(int x, int z) { return (rotate ? z : x) < -12 ? land : 48; }
        public boolean coastalBank(int x, int z) { return ocean; }
        public double continents(int x, int z) { return -.19; }
        public double temperature(int x, int z) { return .1; }
        public double moisture(int x, int z) { return 0; }
        public double erosion(int x, int z) { return 0; }
    }

    @Test void lowBeachesGradeIntoWaterWithAVariableRunAcrossCellEdges() {
        for (boolean rotate : new boolean[]{true, false}) {
            var ground = new BaseTerrain(new Beach(64, true, rotate));
            var bank = new CoastalBanks(ground, 83579);
            var reverse = new CoastalBanks(ground, 83579);
            var heights = new double[128];
            for (int i = 0; i < heights.length; i++) {
                double previous = 62;
                for (int p : new int[]{-12, -8, 0, 12}) {
                    int x = rotate ? i - 64 : p, z = rotate ? p : i - 64;
                    var c = column(48);
                    bank.shallows(x, z, c);
                    assertTrue(c.terrain >= 48 && c.terrain < previous);
                    if (p == -12) assertTrue(c.terrain > 59);
                    if (p == -8) heights[i] = c.terrain;
                    if (p == 12) assertEquals(48, c.terrain);
                    previous = c.terrain;
                }
            }
            assertTrue(java.util.Arrays.stream(heights).mapToInt(v -> (int) v).distinct().count() >= 2);
            for (int i = heights.length - 1; i >= 0; i--) {
                var c = column(48);
                reverse.shallows(rotate ? i - 64 : -8, rotate ? -8 : i - 64, c);
                assertEquals(heights[i], c.terrain);
            }
        }
    }

    @Test void aPocketGridBoundaryDoesNotCutThroughTheInshoreRamp() {
        var beach = new HydroInputs() {
            public double height(int x, int z) { return x < -12 ? 64 : 52; }
            public boolean coastalBank(int x, int z) { return true; }
            public boolean openShelf(int x, int z) { return z >= -4; }
            public double continents(int x, int z) { return -.19; }
            public double temperature(int x, int z) { return .1; }
            public double moisture(int x, int z) { return 0; }
            public double erosion(int x, int z) { return 0; }
        };
        var bank = new CoastalBanks(new BaseTerrain(beach), 83579);
        var left = column(52);
        var right = column(52);
        bank.shallows(-12, -5, left);
        bank.shallows(-12, -4, right);
        assertTrue(left.terrain > 59 && Math.abs(left.terrain - right.terrain) < 1);
        var deep = column(52);
        bank.shallows(0, -5, deep);
        assertEquals(52, deep.terrain);
    }

    @Test void leavesCliffsInlandBasinsChannelsAndDeepWaterAlone() {
        for (Beach site : new Beach[]{new Beach(82,true,false), new Beach(64,false,false)}) {
            var c = column(48);
            new CoastalBanks(new BaseTerrain(site), 98).shallows(-12, 0, c);
            assertEquals(48, c.terrain);
        }
        var coast = new CoastalBanks(new BaseTerrain(new Beach(64, true, false)), 98);
        for (int i = 0; i < 9; i++) {
            var c = column(48);
            switch (i) {
                case 0 -> c.water = 62;
                case 1 -> c.kind = HydroField.RIVER;
                case 2 -> c.kind = HydroField.LAKE;
                case 3 -> c.terrain++;
                case 4 -> c.seaFree = true;
                case 5 -> c.playa = 57;
                case 6 -> c.wetDistance = 6;
                case 7 -> c.base = c.terrain = CoastalBanks.SHELF_BOTTOM;
                case 8 -> c.base = c.terrain = 62;
            }
            double before = c.terrain;
            coast.shallows(-12, 0, c);
            assertEquals(before, c.terrain);
        }
    }

    private static HydroField.Column column(double h) {
        var c = new HydroField.Column();
        c.base = c.terrain = h;
        return c;
    }

    @Test void roundsBothDirectionsAndKeepsTheWaterlineAcrossNegativeChunkEdges() {
        for (boolean rotate : new boolean[]{true, false}) {
            var ground = new BaseTerrain(new Bluff(true, rotate));
            var bank = new CoastalBanks(ground, 83579);
            var reverse = new CoastalBanks(ground, 83579);
            var heights = new double[128];
            for (int i = 0; i < heights.length; i++) {
                int x = rotate ? i - 64 : -16, z = rotate ? -16 : i - 64;
                var c = column(ground.at(x, z));
                bank.apply(x, z, c);
                assertTrue(c.terrain >= 63 && c.terrain < c.base);
                heights[i] = c.terrain;
            }
            assertTrue(java.util.Arrays.stream(heights).mapToInt(v -> (int) v).distinct().count() >= 3);
            for (int i = heights.length - 1; i >= 0; i--) {
                for (int p = -24; p <= -8; p++) {
                    int x = rotate ? i - 64 : p, z = rotate ? p : i - 64;
                    var c = column(ground.at(x, z));
                    reverse.apply(x, z, c);
                    assertEquals(c.base < 63, c.terrain < 63);
                    if (p == -16) assertEquals(heights[i], c.terrain);
                    if (p <= -24 || c.base < 63) assertEquals(c.base, c.terrain);
                }
            }
        }
    }

    @Test void preservesEnclosedWaterChannelsHighCliffsAndDrySinks() {
        var pocket = new CoastalBanks(new BaseTerrain(new Bluff(false, false)), 45);
        var ocean = new CoastalBanks(new BaseTerrain(new Bluff(true, false)), 45);
        var shore = column(69);
        pocket.apply(-16, 0, shore);
        assertEquals(69, shore.terrain);
        ocean.apply(-16, 0, shore);
        assertTrue(shore.terrain < 69);
        for (int i = 0; i < 9; i++) {
            var c = column(69);
            switch (i) {
                case 0 -> c.water = 67;
                case 1 -> c.kind = HydroField.RIVER;
                case 2 -> c.kind = HydroField.LAKE;
                case 3 -> c.kind = HydroField.DRY;
                case 4 -> c.seaFree = true;
                case 5 -> c.playa = 69;
                case 6 -> c.wetDistance = 6;
                case 7 -> c.base = c.terrain = CoastalBanks.TOP;
                case 8 -> c.terrain = 63;
            }
            double before = c.terrain;
            ocean.apply(-16, 0, c);
            assertEquals(before, c.terrain);
        }
    }
}
