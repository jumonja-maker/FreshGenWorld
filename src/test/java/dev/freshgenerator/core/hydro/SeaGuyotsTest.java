package dev.freshgenerator.core.hydro;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

/** Guyots of the abyssal plain (docs/underworld-ocean-1.0.md section 8). */
class SeaGuyotsTest {
    /** A deep ocean at Y-25 with a gentle swell. */
    static final HydroModelTest.Field ABYSS = new HydroModelTest.Field((x, z) -> -25 + 3 * HydroModelTest.noise(8, x / 300.0, z / 300.0),
            (x, z) -> -0.8, 0.2, 0, 0);

    @Test void guyotsAreFlatToppedMountainsOfTheDeepFloor() {
        SeaGuyots sg = new SeaGuyots(ABYSS, new BaseTerrain(ABYSS), 3);
        BaseTerrain t = new BaseTerrain(ABYSS);
        List<SeaGuyots.Guyot> list = sg.in(-20000, -20000, 20000, 20000);
        assertTrue(list.size() >= 20, "guyots on 1600 km2 of abyss: " + list.size());
        for (SeaGuyots.Guyot g : list.subList(0, Math.min(12, list.size()))) {
            assertTrue(g.level >= 24 && g.level <= 40, "summit 23-39 blocks under the sea: " + g.level);
            // The plateau: flat within its undulation.
            for (double r = 0; r < g.plateau * 0.8 - SeaGuyots.BREAK; r += 3) for (int k = 0; k < 8; k++) {
                double a = k * Math.PI / 4, x = g.x + Math.cos(a) * r, z = g.z + Math.sin(a) * r;
                double h = sg.floor((int) Math.floor(x), (int) Math.floor(z), t.at(x, z));
                assertEquals(g.level, h, 1.3, "flat summit at r=" + r);
            }
            // The flanks fall to the plain without walls: no step of 3 blocks between neighbours along a radius.
            for (int k = 0; k < 16; k++) {
                double a = k * Math.PI / 8, prev = Double.NaN;
                for (double r = 0; r < g.base * 1.3; r += 1) {
                    int x = (int) Math.floor(g.x + Math.cos(a) * r), z = (int) Math.floor(g.z + Math.sin(a) * r);
                    double h = sg.floor(x, z, t.at(x, z));
                    if (!Double.isNaN(prev)) assertTrue(Math.abs(h - prev) < 2.8, "step " + (prev - h) + " at r=" + r + " of a guyot at " + g.x + "," + g.z);
                    prev = h;
                }
                assertTrue(prev < -15, "back on the plain at its foot: " + prev);
            }
        }
    }

    /** The field of the water model carries the guyots - the noise fill takes its ground from it - and on the open sea it
     * equals the floor the monuments read (HydroModel.seaFloor): a min in the field dropped every guyot while the monuments
     * still stood on their plateaus (audit 01.12 K-1). */
    @Test void theFieldStandsOnTheGuyotsTheMonumentsRead() {
        HydroModel model = new HydroModel(ABYSS, 3);
        HydroField field = new HydroField(model);
        HydroField.Column c = new HydroField.Column();
        List<SeaGuyots.Guyot> list = model.guyots().in(-8000, -8000, 8000, 8000);
        assertFalse(list.isEmpty(), "no guyot on 256 km2 of abyss");
        for (SeaGuyots.Guyot g : list.subList(0, Math.min(4, list.size()))) {
            field.column((int) Math.floor(g.x), (int) Math.floor(g.z), c);
            assertEquals(g.level, c.terrain, 1.3, "the plateau of the guyot at " + g.x + "," + g.z + " in the field");
        }
        int raised = 0;
        for (int z = -4000; z <= 4000; z += 41) for (int x = -4000; x <= 4000; x += 37) {
            field.column(x, z, c);
            double floor = model.seaFloor(x, z, model.terrain().at(x, z));
            assertEquals(floor, c.terrain, 1e-9, "the field and the monuments' floor at " + x + "," + z);
            if (c.terrain > c.base + 1) raised++;
        }
        assertTrue(raised > 0, "no guyot raised the field");
    }

    @Test void noGuyotNearLandOrOnTheShelf() {
        HydroModelTest.Field shelf = new HydroModelTest.Field((x, z) -> 40 + 2 * HydroModelTest.noise(8, x / 300.0, z / 300.0), (x, z) -> -0.3, 0.2, 0, 0);
        SeaGuyots sg = new SeaGuyots(shelf, new BaseTerrain(shelf), 3);
        assertEquals(0, sg.in(-20000, -20000, 20000, 20000).size(), "the shelf has none");
        HydroModelTest.Field island = new HydroModelTest.Field((x, z) -> Math.hypot(x, z) < 600 ? 70 : -25, (x, z) -> -0.8, 0.2, 0, 0);
        SeaGuyots si = new SeaGuyots(island, new BaseTerrain(island), 3);
        for (SeaGuyots.Guyot g : si.in(-20000, -20000, 20000, 20000))
            assertTrue(Math.hypot(g.x, g.z) > 600 + g.base, "no guyot on the island's flank: " + g.x + "," + g.z);
    }
}
