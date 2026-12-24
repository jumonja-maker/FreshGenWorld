package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.hydro.HydroClimate.Setting;
import dev.freshgenerator.flower.FlowerKind;
import java.util.EnumSet;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static dev.freshgenerator.flower.FlowerKind.*;
import static org.junit.jupiter.api.Assertions.*;

class FlowerPatchesTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @Test void banksHaveGapsAndMoistureFallsAwayFromWater() {
        assertEquals(0, FlowerPatches.coverage(-.6, -.7, true));
        assertTrue(FlowerPatches.coverage(.2, .4, true) < .5);
        assertTrue(FlowerPatches.coverage(.2, .4, true) > FlowerPatches.coverage(.2, .4, false));
        var wet = FlowerPatches.moisture(Setting.TEMPERATE, false, 1, 0);
        var inland = FlowerPatches.moisture(Setting.TEMPERATE, false, 0, 0);
        var margin = FlowerPatches.moisture(Setting.TEMPERATE, false, 4, 0);
        assertTrue(wet > margin && margin > inland);
        assertTrue(FlowerPatches.moisture(Setting.TEMPERATE, true, 0, 0) > inland);
        assertEquals(BLUE_ORCHID, FlowerPatches.select("minecraft:river", wet, .9f, true, .3, .1, .2));
        assertEquals(LILY_OF_THE_VALLEY, FlowerPatches.select("minecraft:river", wet, .4f, true, .3, .1, .2));
        assertNull(FlowerPatches.select("minecraft:forest", .25f, .29f, false, 0, 0, 0));
    }

    @Test void denserCoresKeepClearingsBetweenColonies() {
        assertEquals(0, FlowerPatches.coverage(-.3, .04, false));
        assertTrue(FlowerPatches.coverage(.05, .02, false) < .02);
        assertTrue(FlowerPatches.coverage(.3, .5, false) > .20);
        assertTrue(FlowerPatches.coverage(1, 1, false) < .34);
        assertEquals(PINK_PETALS, FlowerPatches.select("minecraft:cherry_grove", .5f, .52f, false, 0, 0, .1));
        assertEquals(WILDFLOWERS, FlowerPatches.select("minecraft:meadow", .5f, .9f, false, 0, .2, .1));
        for (String id : new String[]{"forest", "swamp", "birch_forest", "river"})
            assertFalse(FlowerPatches.select("minecraft:" + id, .5f, .9f, false, 0, .2, .1).carpet());
        assertFalse(FlowerPatches.select("minecraft:cherry_grove", .9f, .7f, true, 0, .2, .1).carpet());
    }

    @Test void allEighteenWildTypesButNoSpecialFlowers() {
        var seen = EnumSet.noneOf(FlowerKind.class);
        for (var biome : new String[]{"plains", "sunflower_plains", "forest", "flower_forest", "swamp", "cherry_grove"})
            for (float sky : new float[]{.35f, .9f})
                for (int r = -6; r <= 6; r++) for (int g = -5; g <= 5; g++)
                    for (double mix : new double[]{.1, .7})
                        seen.add(FlowerPatches.select("minecraft:" + biome, .5f, sky, false, r / 10., g / 10., mix));
        var expected = EnumSet.of(LILAC, SUNFLOWER, ROSE_BUSH, PEONY, WILDFLOWERS, PINK_PETALS);
        for (var kind : FlowerKind.values()) if (kind.ordinary()) expected.add(kind);
        assertEquals(expected, seen);
    }

    @Test void gradualShoreTransitionRetainsBothSpeciesAndAnInlandFringe() {
        int previous = 101;
        for (int d = 1; d <= 4; d++) {
            float wet = FlowerPatches.moisture(Setting.TEMPERATE, false, d, 0);
            int orchid = 0, bluet = 0, daisy = 0;
            for (int i = 0; i < 100; i++) {
                var k = FlowerPatches.select("minecraft:river", wet, .9f, true, 0, 0, (i + .5) / 100);
                if (k == BLUE_ORCHID) orchid++;
                if (k == AZURE_BLUET) bluet++;
                if (k == OXEYE_DAISY) daisy++;
            }
            assertTrue(orchid > 0 && orchid < previous && bluet > 0);
            assertEquals(d >= 3, daisy > 0);
            previous = orchid;
        }
    }
}
