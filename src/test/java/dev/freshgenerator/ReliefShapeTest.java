package dev.freshgenerator;

import com.google.gson.*;
import dev.freshgenerator.core.ReliefShape;
import dev.freshgenerator.pack.*;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Height distribution of the land (user request 28.11): monotonic remap of the raw land height. */
class ReliefShapeTest {
    static final String L = ReliefShapeCompiler.L;
    static Map<String, JsonElement> pack;
    @BeforeAll static void compile() throws Exception { pack = WorldgenCatalog.compile(new VanillaAssets()); KarstCaveTest.pack = pack; }

    static double shaped(double raw) { return shaped(raw, 0); }
    static double shaped(double raw, double rangeUplift) {
        return KarstCaveTest.eval(new JsonPrimitive(ReliefShapeCompiler.SHAPE), new HashMap<>(Map.of(L + "height_raw", raw, L + "range/uplift", rangeUplift)));
    }

    @Test void remapIsStrictlyMonotonicSoItMakesNoHollow() {
        double previous = Double.NEGATIVE_INFINITY;
        for (double h = -120; h <= 340; h += .25) {
            double v = ReliefShape.apply(h);
            assertTrue(v > previous, "not increasing at " + h);
            previous = v;
        }
    }
    @Test void coastsAndSeaLevelLowlandsKeepTheirHeight() {
        for (double h = -112; h <= ReliefShape.IDENTITY_TOP; h += .5) assertEquals(h, ReliefShape.apply(h), 1e-9, "at " + h);
    }
    @Test void foothillShelvesGoDownAndSummitsUp() {
        // The user's meadow at Y136 (footslope of a ridge) and the measured percentiles of the land.
        assertTrue(ReliefShape.apply(136) < 118 && ReliefShape.apply(136) > 108, "shelf " + ReliefShape.apply(136));
        assertTrue(ReliefShape.apply(96) < 90, "p75");
        assertTrue(ReliefShape.apply(160) < 150, "p95");
        assertTrue(ReliefShape.apply(213) > 215, "p99 summits higher");
        assertTrue(ReliefShape.apply(260) > 265, "high summits higher");
        // Flanks get steeper but stay within 1.6 blocks per block of the old relief.
        for (double h = 40; h < 320; h += .5) {
            double d = (ReliefShape.apply(h + .5) - ReliefShape.apply(h)) / .5;
            assertTrue(d > .55 && d < 1.6, "derivative " + d + " at " + h);
        }
    }
    @Test void rangeBeltsKeepTheirBackboneAndSummitsStayRaised() {
        // Audit 29.11: the lowered shelves broke the ranges apart (seed 314159265: largest massif above Y130 13.4 -> 5.4 km2).
        for (double h = 40; h <= 330; h += .5) {
            assertEquals(ReliefShape.apply(h), ReliefShape.apply(h, 0), 1e-12, "outside a range at " + h);
            assertEquals(Math.max(h, ReliefShape.apply(h)), ReliefShape.apply(h, 60), 1e-9, "range axis at " + h);
            assertEquals(ReliefShape.apply(h, 25), shaped(h, 25), 1e-3, "pack in a belt at " + h);
        }
        double previous = Double.NEGATIVE_INFINITY;
        for (double h = 40; h <= 330; h += .25) { double v = ReliefShape.apply(h, 30); assertTrue(v > previous, "monotone in a belt at " + h); previous = v; }
    }
    @Test void deepOceanRetainsReliefBelowFormerClampAndClearanceAboveBedrock() {
        double last = -73;
        for (double y : new double[]{-420, -180, -112, -94, -80, -70, -60, -52, -49, -48, -42, -38, -37, -31, 0, 62}) {
            double actual = KarstCaveTest.eval(new JsonPrimitive(L + "height_limited"),
                    new HashMap<>(Map.of(ReliefShapeCompiler.SHAPE, y)));
            assertTrue(actual > last && actual > -72, "lost depth or plateau at " + y);
            if (y >= -38) assertEquals(y, actual, 1.e-6);
            last = actual;
        }
    }

    @Test void packEvaluatesTheSameRemapAndTheCeilingReadsIt() {
        for (double h : new double[]{30, 63, 66, 80, 96, 120, 136, 160, 190, 213, 250, 290, 330})
            assertEquals(ReliefShape.apply(h), shaped(h), 1e-3, "at " + h);
        for (String n : List.of("height_excess", "height_limited")) {
            String json = pack.get(ReliefShapeCompiler.path(L + n)).toString();
            assertTrue(json.contains(ReliefShapeCompiler.SHAPE), n + " reads the remap");
            assertFalse(json.contains("\"" + L + "height_raw\""), n + " no longer reads the raw height");
        }
    }
}
