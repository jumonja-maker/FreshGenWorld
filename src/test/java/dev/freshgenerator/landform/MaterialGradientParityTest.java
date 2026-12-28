package dev.freshgenerator.landform;

import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource.XoroshiroPositionalRandomFactory;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.material.MaterialRuleContext;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.*;

class MaterialGradientParityTest {
    private static MaterialRuleContext context() {
        return new MaterialRuleContext(null, null, new DensityVolume(16, 432, 16, 0, -112, 0),
                null, null, Set.of());
    }

    @Test void sameFirstFloatAcrossSeedsCoordinatesAndZeroState() {
        var c = context();
        var coords = new SplittableRandom(0x6183AC520L);
        for (long seed : new long[]{0, 1, -1, Long.MIN_VALUE, Long.MAX_VALUE, 6393229714630212995L}) {
            var factory = new XoroshiroRandomSource(seed).forkPositional();
            var gradient = MaterialRuleOptimizer.Gradient.create(c, 0, 8, factory);
            assertNotNull(gradient);
            for (int i = 0; i < 8192; i++) {
                int x = coords.nextInt(), y = coords.nextInt(-112, 320), z = coords.nextInt();
                assertEquals(Float.floatToRawIntBits(factory.at(x, y, z).nextFloat()),
                        Float.floatToRawIntBits(gradient.firstFloat(x, y, z)));
            }
        }
        var zero = new XoroshiroPositionalRandomFactory(0, 0);
        var gradient = MaterialRuleOptimizer.Gradient.create(c, -1, 1, zero);
        assertNotNull(gradient);
        assertEquals(zero.at(0, 0, 0).nextFloat(), gradient.firstFloat(0, 0, 0));
    }

    @Test void sameVerticalThresholdsInBothDirectionsAndAfterRepeatedTests() {
        var c = context();
        var factory = new XoroshiroPositionalRandomFactory(105L, -537L);
        for (int[] band : new int[][]{{0, 8}, {-112, -107}, {-110, 319}, {45, 45}, {40, 20}}) {
            int lo = band[0], hi = band[1];
            var gradient = MaterialRuleOptimizer.Gradient.create(c, lo, hi, factory);
            assertNotNull(gradient);
            for (int i = 0; i < 864; i++) {
                int y = i < 432 ? i - 112 : 751 - i;
                c.updateY(0, 0, 0, y);
                boolean expected = y <= lo || y < hi && factory.at(0, y, 0).nextFloat() < Mth.map(y, lo, hi, 1.0, 0.0);
                assertEquals(expected, gradient.test());
                assertEquals(expected, gradient.test());
            }
        }
    }

    @Test void alternatingOutsideAndInsideTheGradientNeverReusesAStaleDecision() {
        var c = context();
        var factory = new XoroshiroPositionalRandomFactory(17L, -31L);
        var gradient = MaterialRuleOptimizer.Gradient.create(c, 0, 8, factory);
        assertNotNull(gradient);
        for (int y : new int[]{1, 319, 7, -112, 0, 5, 8, 4, 0, 1, 8, 7}) {
            c.updateY(0, 0, 0, y);
            boolean expected = y <= 0 || y < 8 && factory.at(0, y, 0).nextFloat() < Mth.map(y, 0, 8, 1.0, 0.0);
            assertEquals(expected, gradient.test());
            assertEquals(expected, gradient.test());
        }
    }

    @Test void leavesCustomFactoryOnOriginalPath() {
        var custom = new XoroshiroPositionalRandomFactory(12L, 30L) {};
        assertNull(MaterialRuleOptimizer.Gradient.create(context(), 0, 8, custom));
    }
}
