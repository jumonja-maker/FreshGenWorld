package dev.freshgenerator.core.hydro;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

/** Sea caves at the foot of coastal cliffs (docs/underworld-ocean-1.0.md section 8). */
class SeaGrottoesTest {
    /** A cliff coast along z: sea floor at Y50 to -x, a cliff of 30 blocks over 5 to +x, a plateau beyond. */
    static final HydroModelTest.Field CLIFF = new HydroModelTest.Field((x, z) -> {
        double edge = 6 * HydroModelTest.noise(3, z / 80.0, 0.5);
        double t = Math.max(0, Math.min(1, (x - edge) / 5.0));
        return 50 + 40 * t * t * (3 - 2 * t) + 2 * HydroModelTest.noise(4, x / 40.0, z / 40.0);
    }, (x, z) -> x < 0 ? -0.3 : 0.1, 0.2, 0, 0);
    /** A sandy coast rising gently: no grotto. */
    static final HydroModelTest.Field BEACH = new HydroModelTest.Field((x, z) -> 50 + 0.15 * x, (x, z) -> x < 60 ? -0.3 : 0.1, 0.2, 0, 0);

    @Test void grottoesOpenAtTheFootOfCliffsUnderARoofOfRock() {
        HydroField field = new HydroField(new HydroModel(CLIFF, 9));
        List<SeaGrottoes.Grotto> list = field.grottoes().in(-100, -3000, 100, 3000);
        assertTrue(list.size() >= 8, "grottoes along 6 km of cliffs: " + list.size());
        for (SeaGrottoes.Grotto g : list) {
            assertTrue(g.length >= SeaGrottoes.MIN_LENGTH, "length " + g.length);
            assertTrue(g.dx > 0.5, "into the cliff (to +x): " + g.dx);
            int water = 0, air = 0;
            for (int z = (int) g.minZ; z <= g.maxZ; z++) for (int x = (int) g.minX; x <= g.maxX; x++) for (int y = 50; y <= 75; y++) {
                int k = g.at(x, y, z, field.terrainAt(x, z));
                if (k == 1) { water++; assertTrue(y <= HydroModel.SEA_WATER, "water only up to the sea surface: " + y); }
                if (k == 2) {
                    air++;
                    assertTrue(y >= HydroModel.SEA_WATER + 1, "air only above it");
                    double ground = field.terrainAt(x, z);
                    // No thin slab hangs over the passage anywhere: where air is cut under the ground, at least the two blocks
                    // of the lip of the arch stay over it (a thinner roof opens to the sky).
                    if (ground > y + 1) assertTrue(ground >= y + 2 - 1e-9 || g.at(x, (int) Math.floor(ground) - 1, z, ground) == 2,
                            "roof at " + x + "," + y + "," + z + ": " + ground);
                }
            }
            assertTrue(water > 30 && air > 30, "a partly flooded passage: " + water + " water, " + air + " air");
        }
    }

    @Test void noGrottoOnAGentleShore() {
        HydroField field = new HydroField(new HydroModel(BEACH, 9));
        assertEquals(0, field.grottoes().in(-100, -2000, 300, 2000).size(), "a gentle shore has no cliff to cut");
    }
}
