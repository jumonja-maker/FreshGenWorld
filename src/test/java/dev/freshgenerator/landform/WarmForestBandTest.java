package dev.freshgenerator.landform;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The weight of the warm forest band (user decision 04.12: the middle of the table between birch forest and jungle). */
class WarmForestBandTest {
    @Test void weightIsFullAtTheThresholdAndNoneOutside() {
        assertEquals(1, WarmForestBand.weight(WarmForestBand.THRESHOLD), 1e-12);
        assertEquals(1, WarmForestBand.weight(WarmForestBand.THRESHOLD + WarmForestBand.CORE_WARM), 1e-12);
        assertEquals(0, WarmForestBand.weight(WarmForestBand.THRESHOLD + WarmForestBand.FADE_WARM), 1e-12);
        assertEquals(0, WarmForestBand.weight(WarmForestBand.THRESHOLD - WarmForestBand.FADE_COLD), 1e-12);
        assertEquals(0, WarmForestBand.weight(.6), 1e-12);
        assertEquals(0, WarmForestBand.weight(-.4), 1e-12);
        // Falls steadily on both sides: no step at the edges of the core.
        double prev = 1;
        for (double t = WarmForestBand.THRESHOLD; t <= .4; t += .001) { double w = WarmForestBand.weight(t); assertTrue(w <= prev + 1e-12); prev = w; }
        prev = 1;
        for (double t = WarmForestBand.THRESHOLD; t >= 0; t -= .001) { double w = WarmForestBand.weight(t); assertTrue(w <= prev + 1e-12); prev = w; }
        assertTrue(WarmForestBand.concerns("minecraft:birch_forest") && WarmForestBand.concerns("minecraft:bamboo_jungle"));
        assertFalse(WarmForestBand.concerns("minecraft:forest") || WarmForestBand.concerns("minecraft:taiga"));
    }
}
