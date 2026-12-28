package dev.freshgenerator.core.hydro;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CoastalBanksTest {
    private record Backshore(boolean ocean, boolean open, boolean dry, double bed, double rim) implements HydroInputs {
        public double height(int x, int z) {
            return (x == -16 || x == -12) && (z == 0 || open && z > 0) ? bed : rim;
        }
        public boolean coastalBank(int x, int z) { return ocean; }
        public boolean seaFree(int x, int z) { return dry; }
        public double continents(int x, int z) { return -.19; }
        public double temperature(int x, int z) { return .1; }
        public double moisture(int x, int z) { return 0; }
        public double erosion(int x, int z) { return 0; }
    }

    @Test void backshoreIgnoresOneRoundingStepButProtectsRealIncisions() {
        var bank = new CoastalBanks(new BaseTerrain(new Backshore(true, false, false, 54, 68)), 7);
        var reference = column(54);
        bank.backshore(-16, 0, reference);
        assertTrue(reference.terrain > 58);
        for (double h : new double[]{Math.nextDown(54d), Math.nextUp(54d)}) {
            var c = column(54);
            c.terrain = h;
            bank.backshore(-16, 0, c);
            assertEquals(reference.terrain, c.terrain, Math.ulp(h));
        }
        for (double h : new double[]{Math.nextDown(Math.nextDown(54d)), 53.9}) {
            var c = column(54);
            c.terrain = h;
            bank.backshore(-16, 0, c);
            assertEquals(h, c.terrain);
        }
    }

    @Test void roundsStrandedShelfCellsWithoutClosingInletsOrDrainingDeepPools() {
        for (var site : new Backshore[]{
                new Backshore(true, false, false, 61.1, 65),
                new Backshore(true, false, false, 54, 68),
                new Backshore(true, true, false, 54, 68),
                new Backshore(false, false, false, 54, 68),
                new Backshore(true, false, true, 54, 68),
                new Backshore(true, false, false, 54, 78)}) {
            var ground = new BaseTerrain(site);
            var banks = new CoastalBanks(ground, 7);
            var reverse = new CoastalBanks(ground, 7);
            double[] values = new double[13];
            for (int x = -20; x <= -8; x++) {
                var c = column(ground.at(x, 0));
                banks.backshore(x, 0, c);
                values[x+20] = c.terrain;
                if (!site.ocean || site.open || site.dry || site.rim > 70 || c.base == site.rim)
                    assertEquals(c.base, c.terrain);
                else if (x == -16 && site.bed > 60) assertTrue(c.terrain > 63 && c.terrain < site.rim);
                else if (x == -16) assertTrue(c.terrain > 58 && c.terrain < 62);
            }
            for (int x = -8; x >= -20; x--) {
                var c = column(ground.at(x, 0));
                reverse.backshore(x, 0, c);
                assertEquals(values[x+20], c.terrain);
            }
            var outlet = column(site.bed);
            outlet.wetDistance = 5;
            banks.backshore(-16, 0, outlet);
            assertEquals(site.bed, outlet.terrain);
        }
    }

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

    @Test void onlyAnIsolatedSeaLevelCornerIsSubmerged() {
        // The centre and its four neighbours on the terrain grid at (-652, 940).
        // A high diagonal raises the first diagonal neighbour above the waterline.
        record Inlet(boolean coast, boolean diagonal, boolean rift) implements HydroInputs {
            public double height(int x, int z) {
                if (x == 0 && z == 0) return 62.039284;
                if (x == 0) return z < 0 ? 58.119232 : 54.59224;
                if (z == 0) return x < 0 ? 56.148685 : 58.038063;
                return diagonal && x == 4 && z == -4 ? 87 : 55;
            }
            public boolean coastalBank(int x, int z) { return coast; }
            public boolean riftShore(int x, int z) { return rift; }
            public double continents(int x, int z) { return -.19; }
            public double temperature(int x, int z) { return .1; }
            public double moisture(int x, int z) { return 0; }
            public double erosion(int x, int z) { return 0; }
        }
        for (int i = 0; i < 8; i++) {
            var ground = new BaseTerrain(new Inlet(i != 1, i == 2, i == 3));
            var c = column(ground.at(0, 0));
            switch (i) {
                case 4 -> c.wetDistance = 6;
                case 5 -> c.hold = 66;
                case 6 -> c.seaFree = true;
                case 7 -> c.kind = HydroField.LAKE;
            }
            new CoastalBanks(ground, 98).shallows(0, 0, c);
            if (i == 0) assertEquals(62, Math.ceil(c.terrain));
            else assertEquals(c.base, c.terrain);
        }
    }
}
