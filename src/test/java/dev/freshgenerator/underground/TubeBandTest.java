package dev.freshgenerator.underground;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TubeBandTest {
    @Test void ceilingIsSharedAndShallowCrumbsAreExcluded() {
        assertNull(CaveBiomes.tubeBand(null, 60));
        assertNull(CaveBiomes.tubeBand(new double[]{54,58}, 60.99));
        assertArrayEquals(new double[]{49,53}, CaveBiomes.tubeBand(new double[]{54,58}, 61));
        assertArrayEquals(new double[]{49,62}, CaveBiomes.tubeBand(new double[]{54,58}, 98));
    }
}
