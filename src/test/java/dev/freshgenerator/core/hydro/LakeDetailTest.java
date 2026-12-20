package dev.freshgenerator.core.hydro;

import dev.freshgenerator.core.GradientNoise;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LakeDetailTest {
    @Test void hollowWidthDependsOnItsNodeOnlyInLargeBasins() {
        double base = HydroShore.HW0 + HydroShore.HW_D * 3;
        int wider = 0, narrower = 0;
        for (int i = -80; i <= 80; i++) {
            long n = HydroModel.node(i, -7);
            assertEquals(base, HydroShore.hollowWidth(9, n, 3, 0));
            double width = HydroShore.hollowWidth(9, n, 3, 1);
            assertEquals(width, HydroShore.hollowWidth(9, n, 3, 1));
            assertTrue(width >= base * .8 && width <= base * 1.2);
            assertTrue(HydroShore.hollowWidth(9, n, 7, 1) <= HydroShore.HW0 + HydroShore.HW_D * 7);
            if (width > base * 1.06) wider++;
            if (width < base * .94) narrower++;
        }
        assertTrue(wider > 20 && narrower > 20);
    }

    @Test void shallowDepressionsPreserveShoreChannelAndDeepLake() {
        var noise = new GradientNoise(42);
        long[] bits = new long[128];
        Arrays.fill(bits, -1L);
        for (int i = 0; i < bits.length; i++) bits[i] &= ~(1L << 32);
        var lake = new HydroLakes.Mask(-32, -64, 64, 128, 67, bits, 8064, 3, 2, 4000);
        var deep = new HydroLakes.Mask(-32, -64, 64, 128, 67, bits, 8064, 8, 3.25, 6000);
        double bed = 65.4;
        int changed = 0;
        for (int x = -32; x < 32; x++) for (int z = -64; z < 64; z++) {
            if (!lake.contains(x,z)) continue;
            double after = HydroField.shallowLakeFloor(lake,noise,x,z,bed);
            assertTrue(after <= bed && after >= bed - .9);
            if (x == -32 || x == 31 || z == -64 || z == 63 || Math.abs(x) == 1) assertEquals(bed,after);
            if (Math.ceil(after) < Math.ceil(bed)) changed++;
            assertEquals(bed, HydroField.shallowLakeFloor(deep,noise,x,z,bed));
            assertEquals(66.5, HydroField.shallowLakeFloor(lake,noise,x,z,66.5));
            assertEquals(63, HydroField.shallowLakeFloor(lake,noise,x,z,63));
        }
        assertTrue(changed > 100 && changed < 4000);
    }
}
