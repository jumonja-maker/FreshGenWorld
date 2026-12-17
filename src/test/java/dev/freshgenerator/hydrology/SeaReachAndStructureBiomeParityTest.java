package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.CoastForms;
import dev.freshgenerator.core.CoralReefs;
import dev.freshgenerator.core.hydro.BaseTerrain;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroInputs;
import dev.freshgenerator.core.hydro.HydroModel;
import dev.freshgenerator.landform.LandformDensity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Regression lock for BUG-C03: SeaReach.open returns false on NO_WATER, CoastForms.atollRing covers underwater coral
 * rings (zone 2) without misclassifying them as dry land biome MOTU, and HydroField.playaAt matches full column playa. */
class SeaReachAndStructureBiomeParityTest {
    @Test
    void seaReachOpenIsFalseOnDryInlandFalseBeachAndTrueOnlyOnOpenSea() {
        HydroInputs inlandPlateau = new HydroInputs() {
            @Override public double height(int x, int z) { return x < -1500 ? 40.0 : 95.0; }
            @Override public double continents(int x, int z) { return x < -1500 ? -0.5 : 0.4; }
            @Override public double temperature(int x, int z) { return 0.3; }
            @Override public double moisture(int x, int z) { return 0.1; }
            @Override public double erosion(int x, int z) { return 0.0; }
        };
        SeaReach reach = SeaReach.forTerrain(new BaseTerrain(inlandPlateau));
        // Dry upland at Y95, >200m from any water
        assertEquals(SeaReach.NO_WATER, reach.reach(500, 500));
        assertFalse(reach.open(500, 500), "NO_WATER inland point must never report open sea");
        assertTrue(reach.open(-2000, 0), "actual ocean must report open sea");
    }

    @Test
    void coastFormsAtollRingCoversZone2CoralReefWhileIslandStaysMotuOnlyOnZone1() {
        // Warm deep open ocean so CoralReefs spawns real atolls deterministically.
        CoastForms.Inputs warmOcean = new CoastForms.Inputs() {
            @Override public double shore(int x, int z) { return -400.0; }
            @Override public double zone(int x, int z) { return 0.85; }
            @Override public double ground(int x, int z) { return 34.0; }
            @Override public double moisture(int x, int z) { return 0.2; }
            @Override public double karst(int x, int z) { return -1.0; }
        };
        CoastForms forms = new CoastForms(202612L, warmOcean);
        CoralReefs reefs = new CoralReefs(202612L);

        int zone1Hits = 0, zone2Hits = 0;
        for (int z = -4096; z <= 4096 && (zone1Hits < 20 || zone2Hits < 20); z += 16) {
            for (int x = -4096; x <= 4096 && (zone1Hits < 20 || zone2Hits < 20); x += 16) {
                int az = reefs.atollZone(x, z, warmOcean);
                if (az == 1) {
                    zone1Hits++;
                    assertEquals(CoastForms.MOTU, forms.island(x, z), "zone 1 motu must be MOTU island");
                    assertTrue(forms.atollRing(x, z), "zone 1 motu must be in atollRing");
                } else if (az == 2) {
                    zone2Hits++;
                    assertEquals(CoastForms.NONE, forms.island(x, z),
                            "underwater coral ring zone 2 must NOT become dry land biome MOTU");
                    assertTrue(forms.atollRing(x, z),
                            "underwater coral ring zone 2 must be flagged by atollRing to reject marine structures");
                }
            }
        }
        assertTrue(zone1Hits > 0, "expected at least one atoll zone 1 motu sample");
        assertTrue(zone2Hits > 0, "expected at least one atoll zone 2 coral ring sample");
    }

    @Test
    void hydroFieldPlayaAtMatchesColumnPlayaOnDrySaltFlatBasin() {
        HydroInputs aridIsland = new HydroInputs() {
            @Override public double height(int x, int z) {
                double r = Math.hypot(x - 128.0, z - 64.0);
                double island = 63.0 + 70.0 * Math.pow(Math.max(0.0, 1.0 - r / 1600.0), 1.1) - 25.0 * Math.max(0.0, r / 1600.0 - 1.0);
                double pit = 28.0 * Math.exp(-(r * r) / (2.0 * 110.0 * 110.0));
                return island - pit;
            }
            @Override public double continents(int x, int z) { return 0.45 - 0.70 * Math.hypot(x - 128.0, z - 64.0) / 1600.0; }
            @Override public double temperature(int x, int z) { return 0.95; }
            @Override public double moisture(int x, int z) { return -0.75; }
            @Override public double erosion(int x, int z) { return 0.2; }
        };
        HydroField field = new HydroField(new HydroModel(aridIsland, 4242L));
        HydroField.Column col = new HydroField.Column();
        int playaPoints = 0;
        // First pass: cold-tile playaAt must NOT force full query-tile river/lake builds and must match full column playa.
        int[] coldPlaya = new int[25 * 25];
        int idx = 0;
        for (int z = -32; z <= 160; z += 8) {
            for (int x = 32; x <= 224; x += 8) {
                coldPlaya[idx++] = field.playaAt(x, z);
            }
        }
        assertFalse(field.ready(128, 64), "cold playaAt must not build full HydroField query tiles");
        idx = 0;
        for (int z = -32; z <= 160; z += 8) {
            for (int x = 32; x <= 224; x += 8) {
                field.column(x, z, col);
                assertEquals(col.playa, coldPlaya[idx++], "cold playaAt must match full column playa at (" + x + "," + z + ")");
                assertEquals(col.playa, field.playaAt(x, z), "warm playaAt must match full column playa at (" + x + "," + z + ")");
                if (col.playa != HydroModel.NO_WATER) playaPoints++;
            }
        }
        assertTrue(playaPoints > 10, "expected dry salt_flat playa cells in arid basin, got " + playaPoints);
    }
}
