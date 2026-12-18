package dev.freshgenerator.core.hydro;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BackwaterBankTest {
    // The first hollow is shallow enough to be crossed by a river. Beyond its sill the second, deeper
    // hollow contains a lake. Its backwater holds the stream above the floor of the first depression.
    private static HydroField twoHollows() {
        var land = new HydroModelTest.Field((x, z) -> {
            double h = x < 0 ? 94.8 - .035 * x : x < 150 ? 94.8 + .028 * x
                    : x < 400 ? 99 - .07 * (x - 150) : x < 650 ? 81.5 + .07 * (x - 400) : 99 - .04 * (x - 650);
            return Math.min(155 - .05 * Math.hypot(x, z), h + .043 * Math.abs(z));
        }, (x, z) -> .4 - Math.hypot(x, z) / 3000, 0, .1, 0);
        return new HydroField(new HydroModel(land, 42));
    }

    @Test void backedUpRiverHasContinuousBanksWithoutWalls() {
        var field = twoHollows();
        var c = new HydroField.Column();
        var n = new HydroField.Column();
        int wet = 0, low = 0;
        for (int x = -96; x < 96; x++) for (int z = -64; z < 64; z++) {
            field.column(x, z, c);
            if (c.wet()) {
                wet++;
                if (c.base < c.water - 2) low++;
            }
            assertTrue(c.terrain <= c.base + HydroField.MAX_BANK_RISE);
            assertTrue(c.terrain <= field.maxTerrainBoundBox(x, z, x, z));
            for (int d = 0; d < 4; d++) {
                field.column(x + (d == 0 ? -1 : d == 1 ? 1 : 0), z + (d == 2 ? -1 : d == 3 ? 1 : 0), n);
                if (n.wet()) continue;
                if (c.wet()) assertTrue(n.terrain > c.water, "water runs sideways out of its channel");
                else assertTrue(Math.abs(Math.ceil(c.terrain) - Math.ceil(n.terrain)) <= 1, "dry bank wall");
            }
        }
        assertTrue(wet >= 1146 && wet <= 1180, "the original channel's wet footprint survives: " + wet);
        assertTrue(low > 0, "the test must cover a river held above both banks");
    }

    @Test void lowBankRisesToTheWaterlineAndTapersIntoTheForest() {
        // Lowest bank observed in the player's 96x96 sample at -2908 29764.
        double base = 93.8537368774414;
        double shelf = HydroField.backwaterBank(base, 98, 1);
        assertTrue(shelf > 98 && shelf <= 99);
        double previous = shelf;
        for (int d = 2; d <= 14; d++) {
            double h = Math.max(base, HydroField.backwaterBank(base, 98, d));
            assertTrue(h <= previous && previous - h < 0.5);
            previous = h;
        }
        assertEquals(base, previous);
    }
}
