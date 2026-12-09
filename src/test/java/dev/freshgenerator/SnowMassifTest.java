package dev.freshgenerator;

import com.google.gson.*;
import dev.freshgenerator.pack.*;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** 0.9.1 (user request): great massifs in the cores of large cold regions; the altitude belts of all mountains. */
class SnowMassifTest {
    static final String P = SnowMassifCompiler.P, L = SnowMassifCompiler.L, M = SnowMassifCompiler.M, CL = L + "climate/";
    static Map<String, JsonElement> pack;
    @BeforeAll static void compile() throws Exception { pack = WorldgenCatalog.compile(new VanillaAssets()); KarstCaveTest.pack = pack; }

    static double massif(double zoneT, double ridges, double land, double peaks, double size) {
        var v = new HashMap<String, Double>();
        v.put(L + "climate/zone_temperature", zoneT); v.put(P + "ridges_folded", ridges); v.put(L + "land", land);
        v.put("noise:" + L + "massif_peaks", peaks); v.put("noise:" + L + "massif_size", size);
        return KarstCaveTest.eval(new JsonPrimitive(M + "massif"), v);
    }
    @Test void massifGrowsWithTheDepthOfTheColdRegion() {
        // User request 28.11 (SnowLandsCompiler): the massif starts just outside the frozen line of the table.
        assertEquals(0, massif(-.43, .95, 1, 1, 1), 0, "nothing outside the frozen edge");
        assertTrue(massif(-.45, .95, 1, 1, 1) * SnowMassifCompiler.HEIGHT < 12, "low hills at the snow line");
        assertEquals(0, massif(.3, .95, 1, 1, 1), 0, "nothing in warm land");
        double previous = 0;
        for (double t = -.435; t >= -1; t -= .02) { double m = massif(t, .95, 1, 1, 1); assertTrue(m >= previous - 1e-12, "deeper is never lower t=" + t); previous = m; }
        // User request 28.11 (SnowLandsCompiler): the massif starts at the frozen line - hills and ridges along the edge.
        double edge = massif(-.55, .95, 1, 1, 1) * SnowMassifCompiler.HEIGHT;
        double core = massif(-.9, .95, 1, 1, 1) * SnowMassifCompiler.HEIGHT;
        assertTrue(edge > 30 && edge < .75 * core, "the frozen margin gets hills and ridges, lower than the cold core: " + edge + " / " + core);
        assertTrue(massif(-.44, .95, 1, 1, 1) * SnowMassifCompiler.HEIGHT < 8, "low hills right at the frozen line");
        assertTrue(massif(-.9, .95, 1, 1, 1) * SnowMassifCompiler.HEIGHT > 140, "a large cold core gets a great massif");
    }
    @Test void massifKeepsRiversCoastsAndVariety() {
        assertEquals(0, massif(-.9, -.97, 1, 1, 1), 1e-12, "native river corridors stay free");
        assertEquals(0, massif(-.9, .95, 0, 1, 1), 1e-12, "only land rises");
        assertTrue(massif(-.9, .95, 1, 1, 1) > 1.5 * massif(-.9, .95, 1, -1, 1), "summits differ");
        assertTrue(massif(-.9, .95, 1, 1, 1) > 1.4 * massif(-.9, .95, 1, 1, -1), "whole massifs differ");
        assertTrue(massif(-.9, .95, 1, 1, 1) > 2 * massif(-.9, -.6, 1, 1, 1), "crests stand above the slopes");
    }

    /** Lookup temperature of the pack: zone temperature minus the altitude cooling (with the hot-zone relief). */
    static double lookupT(double zoneT, double h) {
        double t = Math.clamp((h - LandscapeBiomeCompiler.COOLING_START) / (LandscapeBiomeCompiler.COOLING_END - LandscapeBiomeCompiler.COOLING_START), 0, 1);
        double s = Math.clamp((zoneT - ClimateShapeCompiler.HOT_T0) / (ClimateShapeCompiler.HOT_T1 - ClimateShapeCompiler.HOT_T0), 0, 1);
        double relief = 1 - ClimateShapeCompiler.HOT_RELIEF * s * s * (3 - 2 * s);
        return Math.clamp(zoneT - LandscapeBiomeCompiler.MAX_COOLING * t * t * t * (t * (6 * t - 15) + 10) * relief, -1, 1);
    }
    /** Inputs of the belt nodes: zone temperature, surface height, router erosion and weirdness before the belts, the
     * lookup humidity before the belts and the treeline noise; the lookup temperature follows the altitude cooling
     * (lookup T = zone T when {@code cooled} is false, as for the contour tests). */
    static Map<String, Double> inputs(double zoneT, double h, double erosion, double ridges, double moisture, boolean cooled, double rough) {
        var v = new HashMap<String, Double>();
        v.put(CL + "zone_temperature", zoneT); v.put(P + "coherent/height", h);
        v.put(CL + "coast_erosion", erosion); v.put(P + "ridges", ridges);
        double t = cooled ? lookupT(zoneT, h) : zoneT;
        v.put(CL + "surface_temperature", t); v.put(M + "belt_temperature", t);
        v.put(M + "belt_moisture_in", moisture); v.put("noise:" + L + SnowMassifCompiler.BELT_NOISE, rough);
        return v;
    }
    /** {lookup erosion, lookup weirdness, lookup humidity, lookup temperature} at the surface. */
    static double[] lookup(Map<String, Double> v) {
        return new double[]{KarstCaveTest.eval(new JsonPrimitive(M + "belt_erosion"), v), KarstCaveTest.eval(new JsonPrimitive(M + "belt_ridges"), v),
                KarstCaveTest.eval(new JsonPrimitive(CL + "frozen_moisture"), v), v.get(CL + "surface_temperature")};
    }
    static double[] belt(double zoneT, double h, double erosion, double ridges) {
        var v = inputs(zoneT, h, erosion, ridges, 0, false, 0);
        return new double[]{KarstCaveTest.eval(new JsonPrimitive(M + "belt_erosion"), v), KarstCaveTest.eval(new JsonPrimitive(M + "belt_ridges"), v)};
    }
    /** The belt humidity itself (before the dry shift of the frozen core, SnowLandsCompiler). */
    static double beltMoisture(double zoneT, double h, double m) {
        return KarstCaveTest.eval(new JsonPrimitive(CL + "frozen_moisture_base"), inputs(zoneT, h, .1, -.3, m, false, 0));
    }
    /** Native row of an erosion value: 0 peaks, 1 slopes, 2 the rows below. */
    static int row(double e) { return e < -.78 ? 0 : e < -.375 ? 1 : 2; }

    /** The native 26.3 overworld table at mid and far inland (MultiNoiseBiomeSourceParameterLists.OVERWORLD, dumped in a
     * lab) for the rows the belts aim at; null where a point keeps its native row (below the montane belt, warm column). */
    static String biome(double[] q) {
        double e = q[0], w = q[1], m = q[2], t = q[3], aw = Math.abs(w);
        int c = t < -.45 ? 0 : t < -.15 ? 1 : t < .2 ? 2 : t < .55 ? 3 : 4, hm = m < -.35 ? 0 : m < -.1 ? 1 : m < .1 ? 2 : m < .3 ? 3 : 4;
        boolean pos = w >= 0;
        String row = e < -.78 && aw >= .5667 && aw < .7667 ? "peak" : e >= -.78 && e < -.375 && aw >= .4 && aw < .5667 ? "slope"
                : e >= -.375 && e < -.2225 && aw >= .4 && aw < .9333 ? "plateau" : e >= .05 && e < .45 ? "middle" : null;
        if (row == null) return null;
        String[][] plateauNeg = {{"snowy_plains", "snowy_plains", "snowy_plains", "snowy_taiga", "snowy_taiga"}, {"meadow", "meadow", "forest", "taiga", "old_growth_spruce_taiga"},
                {"meadow", "meadow", "meadow", "meadow", "pale_garden"}, {"savanna_plateau", "savanna_plateau", "forest", "forest", "jungle"}, {"badlands", "badlands", "badlands", "wooded_badlands", "wooded_badlands"}};
        String[][] plateauPos = {{"ice_spikes", "snowy_plains", "snowy_plains", "snowy_taiga", "snowy_taiga"}, {"cherry_grove", "meadow", "meadow", "meadow", "old_growth_pine_taiga"},
                {"cherry_grove", "cherry_grove", "forest", "birch_forest", "pale_garden"}, plateauNeg[3], {"eroded_badlands", "eroded_badlands", "badlands", "wooded_badlands", "wooded_badlands"}};
        String[][] middleNeg = {{"snowy_plains", "snowy_plains", "snowy_plains", "snowy_taiga", "taiga"}, {"plains", "plains", "forest", "taiga", "old_growth_spruce_taiga"},
                {"flower_forest", "plains", "forest", "birch_forest", "dark_forest"}, {"savanna", "savanna", "forest", "jungle", "jungle"}, {"desert", "desert", "desert", "desert", "desert"}};
        String[][] middlePos = {{"ice_spikes", "snowy_plains", "snowy_taiga", "snowy_taiga", "taiga"}, {"dappled_forest", "plains", "forest", "taiga", "old_growth_pine_taiga"},
                {"sunflower_plains", "plains", "forest", "old_growth_birch_forest", "dark_forest"}, {"savanna", "savanna", "plains", "sparse_jungle", "bamboo_jungle"}, middleNeg[4]};
        return switch (row) {
            case "peak" -> c <= 2 ? (pos ? "frozen_peaks" : "jagged_peaks") : c == 3 ? "stony_peaks" : "badlands";
            case "slope" -> c <= 2 ? (hm <= 1 ? "snowy_slopes" : "grove") : (pos ? plateauPos : plateauNeg)[c][hm];
            case "plateau" -> (pos ? plateauPos : plateauNeg)[c][hm];
            default -> (pos ? middlePos : middleNeg)[c][hm];
        };
    }
    static final Set<String> TREES = Set.of("forest", "birch_forest", "old_growth_birch_forest", "dark_forest", "flower_forest", "taiga", "old_growth_spruce_taiga",
            "old_growth_pine_taiga", "dappled_forest", "pale_garden", "grove", "cherry_grove", "jungle", "sparse_jungle", "bamboo_jungle", "snowy_taiga", "wooded_badlands");
    static final Set<String> ALPINE = Set.of("meadow", "snowy_slopes", "jagged_peaks", "frozen_peaks", "stony_peaks");
    static final Set<String> SNOWY = Set.of("grove", "snowy_slopes", "jagged_peaks", "frozen_peaks", "snowy_plains", "snowy_taiga", "ice_spikes");
    /** Surface height of a belt contour in a zone (belt height = H + offset). */
    static double contour(double belt, double zoneT) {
        return belt - KarstCaveTest.eval(new JsonPrimitive(M + "belt_offset"), Map.of(CL + "zone_temperature", zoneT));
    }

    @Test void mountainBiomesFollowTheNaturalAltitudeOrder() {
        // User request 01.12 (audit of 9d73e920, seed 2882621773566059 X600 Z2400): meadow at Y120-164 under the grove of
        // Y165-209. Uphill: forest, (snowy conifer belt), the treeline, alpine meadow or snowy slopes, rock and snow.
        // Never a treeless alpine biome under a forest, never a forest above an alpine one, never snow under a snow-free
        // biome; meadow only above the treeline.
        int checked = 0;
        for (double zone : new double[]{-.8, -.5, -.3, -.15, 0, .15, .35, .6}) {
            double meadowFrom = contour(SnowMassifCompiler.BELT_TREE - SnowMassifCompiler.ROUGH_K * 1.01, zone);
            for (double m : new double[]{-.6, -.25, 0, .4})
                for (double w : new double[]{-.8, -.45, -.15, .12, .45, .85})
                    for (double e : new double[]{-.9, -.3, .3})
                        for (double rough : new double[]{-1, .7}) {
                            boolean alpineSeen = false, snowSeen = false;
                            String last = null;
                            // From above the montane ecotone (its contour moves by ROUGH_K x noise since 05.12).
                            for (double h = SnowMassifCompiler.BELT_MONTANE + SnowMassifCompiler.ROUGH_K * 1.01; h <= 300; h += 2) {
                                String b = biome(lookup(inputs(zone, h, e, w, m, true, rough)));
                                if (b == null) continue;
                                checked++;
                                String at = "zone=" + zone + " m=" + m + " w=" + w + " e=" + e + " rough=" + rough + " h=" + h + " " + last + " -> " + b;
                                if (alpineSeen) assertFalse(TREES.contains(b), "forest above an alpine belt: " + at);
                                if (snowSeen && lookupT(zone, h) < .2) assertTrue(SNOWY.contains(b), "snow-free above snow: " + at);
                                if (b.equals("meadow")) assertTrue(h >= meadowFrom, "meadow below the treeline: " + at);
                                alpineSeen |= ALPINE.contains(b) && !b.equals("stony_peaks");
                                snowSeen |= SNOWY.contains(b);
                                last = b;
                            }
                        }
        }
        assertTrue(checked > 30_000, "points checked: " + checked);
    }
    @Test void auditWindowGetsForestUnderTheGroveAndSlopesAboveIt() {
        // Seed 2882621773566059 X750 Z2150..2600: zone T -0.10..-0.18, humidity -0.05, weirdness 0.06..0.56, erosion -0.32..-0.56.
        for (double h = 120; h < 165; h += 1) assertEquals("forest", biome(lookup(inputs(-.15, h, -.35, .3, -.05, true, 0))), "montane forest h=" + h);
        for (double h = 170; h < SnowMassifCompiler.BELT_TREE - 1; h += 1) assertEquals("grove", biome(lookup(inputs(-.15, h, -.45, .45, -.05, true, 0))), "conifer belt h=" + h);
        for (double h = SnowMassifCompiler.BELT_TREE + 1; h < SnowMassifCompiler.BELT_PEAK - 1; h += 1)
            assertEquals("snowy_slopes", biome(lookup(inputs(-.15, h, -.45, .45, .15, true, 0))), "alpine belt h=" + h);
        assertEquals("frozen_peaks", biome(lookup(inputs(-.15, 220, -.45, .45, .15, true, 0))));
        // Seed -1859047596434672 X-1577..-1187 Z-1500 (summit Y161-197, zone T 0.15-0.19, humidity -0.13..-0.16, weirdness
        // 0.6-0.87): cherry grove in the hollows and snowy slopes around them. Now: the montane belt of a warm-temperate zone.
        for (double h = 160; h < 200; h += 1) {
            String b = biome(lookup(inputs(.17, h, -.5, .8, -.15, true, 0)));
            assertTrue(TREES.contains(b) && !SNOWY.contains(b), "warm-temperate summit: forest, no snow h=" + h + " " + b);
        }
    }
    /** First height of the alpine belt (treeless) and of the snow (snowy biome) for a humid mountain of a zone. */
    static double[] firstAlpineAndSnow(double zone) {
        double alpine = Double.NaN, snow = Double.NaN;
        for (double h = SnowMassifCompiler.BELT_MONTANE; h <= 320 && (Double.isNaN(alpine) || Double.isNaN(snow)); h += .5) {
            String b = biome(lookup(inputs(zone, h, -.45, -.45, 0, true, 0)));
            if (b == null) continue;
            if (Double.isNaN(alpine) && ALPINE.contains(b)) alpine = h;
            if (Double.isNaN(snow) && Set.of("grove", "snowy_slopes", "jagged_peaks", "frozen_peaks").contains(b)) snow = h;
        }
        return new double[]{alpine, snow};
    }
    @Test void warmMountainsHaveAHigherTreelineAndSnowLine() {
        // Replaces "warm mountains keep their rock peaks" (0.9.1 R7/R8: the peak contour of warm mountains 55 blocks lower,
        // stony_peaks from Y157 and snowy peaks from ~Y170 under a temperate treeline of Y212 - audit of 9d73e920). In nature
        // the treeline and the snow line climb from boreal to temperate to tropical mountains; here every contour climbs
        // with the zone temperature (BELT_OFFSET) and the snow comes from the lookup column, which only cools uphill.
        double lastAlpine = 0, lastSnow = 0;
        for (double zone = -.8; zone <= .45; zone += .05) {
            double[] f = firstAlpineAndSnow(zone);
            assertTrue(f[0] >= lastAlpine - 1e-9, "treeline lower in a warmer zone " + zone + ": " + f[0] + " < " + lastAlpine);
            if (!Double.isNaN(f[1])) { assertTrue(f[1] >= lastSnow - 1e-9, "snow line lower in a warmer zone " + zone); lastSnow = f[1]; }
            lastAlpine = f[0];
        }
        double temperate = firstAlpineAndSnow(-.2)[0], warm = firstAlpineAndSnow(.35)[0];
        assertTrue(warm >= temperate + 20, "warm treeline " + warm + " above the temperate one " + temperate);
        // No bare rock or snow at the height of the temperate forest in a warm zone (the 0.9.1 warm shift put stony_peaks at Y157).
        for (double h = 150; h < 200; h += 1) {
            String b = biome(lookup(inputs(.4, h, -.9, .65, -.2, true, 0)));
            assertFalse(b != null && ALPINE.contains(b), "warm mountain at forest height h=" + h + ": " + b);
        }
        // Hot mountains keep their rock: above the treeline, where the lookup column stays warm, the peak rows give stony_peaks.
        double tl = contour(SnowMassifCompiler.BELT_TREE, .65);
        assertEquals("stony_peaks", biome(lookup(inputs(.65, tl + 2, -.4, .5, -.3, true, 0))), "hot summit above the treeline");
        assertNotEquals("stony_peaks", biome(lookup(inputs(.65, tl - 8, -.4, .5, -.3, true, 0))), "hot flank below the treeline");
    }
    @Test void beltRowsNeverReturnDownhillAsTheSurfaceRises() {
        // Audit R8 D-01: with fixed regional inputs a higher surface must not switch the peak belt off again.
        for (double zone = -.9; zone <= .6; zone += .05) for (double e = -1; e <= .6; e += .2) for (double w : new double[]{.35, .5, .65, -.8}) {
            int last = 2;
            for (double h = 100; h <= 300; h += 1) {
                int r = row(belt(zone, h, e, w)[0]);
                assertTrue(r <= last, "row rose back at h=" + h + " zone=" + zone + " e=" + e + " w=" + w);
                last = r;
            }
        }
    }
    @Test void beltsFollowHeightContoursForAnyErosion() {
        // Audit R7 BIO-02 witnesses (seed 0): jagged_peaks | pale_garden at Y151, snowy_slopes | cherry_grove at Y169.7.
        assertEquals(2, row(belt(-.2, 151.53, -.3805, -.6395)[0]), "no jagged peaks at forest height");
        assertEquals(2, row(belt(-.2, 151.53, -.37, -.649)[0]));
        double[] a = belt(-.2, 169.71, -.3767, .4972), b = belt(-.2, 169.71, -.3741, .4996);
        assertEquals(row(a[0]), row(b[0]), "one height, one belt"); assertEquals(a[1], b[1], 1e-9);
        double slope = SnowMassifCompiler.BELT_SLOPE, tree = SnowMassifCompiler.BELT_TREE, peak = SnowMassifCompiler.BELT_PEAK;
        for (double w : new double[]{.45, .55, .65, .8, -.5, -.7}) for (double e = -1; e <= 1; e += .05) {
            // Cold column (lookup T -0.3): middle rows, then the slope rows (snowy conifer belt and alpine snowy slopes), then peaks.
            for (double h : new double[]{SnowMassifCompiler.BELT_MONTANE + .01, 140, slope - .01}) {
                double[] r = belt(-.3, h, e, w);
                assertTrue(r[0] >= SnowMassifCompiler.E_MIDDLE_LO && r[0] <= SnowMassifCompiler.E_MIDDLE_HI, "montane middle rows h=" + h + " e=" + e);
            }
            for (double h : new double[]{slope + .01, tree - .01, tree + .01, peak - .01}) {
                double[] r = belt(-.3, h, e, w);
                assertEquals(1, row(r[0]), "slope rows h=" + h + " e=" + e);
                assertEquals(Math.signum(w) * SnowMassifCompiler.W_HIGH, r[1], 1e-6, "slopes, not peaks, on the slope rows");
            }
            for (double h : new double[]{peak + .01, 240}) {
                double[] r = belt(-.3, h, e, w);
                assertEquals(0, row(r[0]), "peak belt h=" + h + " e=" + e);
                assertEquals(Math.signum(w) * SnowMassifCompiler.W_PEAK, r[1], 1e-6, "peak band, sign kept");
            }
            // Temperate column (lookup T 0; its contours 7.5 blocks higher): no slope rows below the treeline, the meadow
            // (plateau rows, negative weirdness) above it.
            for (double h : new double[]{140, contour(slope, 0) + 10, contour(tree, 0) - .01}) assertEquals(2, row(belt(0, h, e, w)[0]), "temperate montane h=" + h);
            double[] meadow = belt(0, contour(tree, 0) + .01, e, w);
            assertEquals(SnowMassifCompiler.E_PLATEAU, meadow[0], 1e-9); assertEquals(-SnowMassifCompiler.W_HIGH, meadow[1], 1e-9);
            // Cold regions: the same contours 25 blocks lower.
            assertEquals(1, row(belt(-.8, slope + .01 - 25, e, w)[0]), "cold slope belt e=" + e);
        }
        // Below the montane belt (as since R7): the floor keeps the slope and peak rows away, the valley band untouched.
        assertEquals(-.37, belt(-.8, 100, -.95, .7)[0], 1e-9, "cold lowland: low erosion lifted out of the mountain rows");
        assertEquals(-.95, belt(-.8, 100, -.95, .03)[0], 1e-9, "valley band below the montane belt untouched");
        assertEquals(-.37, belt(-.2, 90, -.85, -.27)[0], 1e-9, "low weirdness band: no grove at forest height (R7, seed 123456789 X-7493)");
        for (double w : new double[]{.051, .06, .087, -.072}) assertEquals(-.37, belt(-.8, 70, -.5, w)[0], 1e-9, "low slice edge |W|=" + w);
        assertEquals(.6, belt(-.2, 100, .6, .5)[0], 1e-9, "high erosion below the belts untouched");
        assertEquals(.5, belt(-.2, 100, .6, .5)[1], 1e-9, "lowland weirdness untouched");
    }
    @Test void treelineIsAnEcotone() {
        // The treeline moves with a 64/32-block noise (ROUGH_K blocks per unit): tongues of forest, alpine patches.
        double tree = SnowMassifCompiler.BELT_TREE, temperate = contour(tree, 0);
        // Noise above 0 lowers the treeline (the belt height is raised by ROUGH_K x noise), noise below 0 raises it.
        assertEquals(1, row(lookup(inputs(-.3, tree - 3, -.5, .5, 0, false, .5))[0]), "cold: alpine slope rows 3 blocks under the plain contour");
        assertEquals(SnowMassifCompiler.E_SLOPE, lookup(inputs(-.3, tree - 3, -.5, .5, 0, false, .5))[0], 1e-9);
        assertEquals(SnowMassifCompiler.E_SLOPE, lookup(inputs(-.3, tree - 3, -.5, .5, 0, false, 0))[0], 1e-9, "cold: still the conifer belt (slope rows)");
        assertEquals(SnowMassifCompiler.M_ALPINE, lookup(inputs(-.3, tree - 3, -.5, .5, .2, false, .5))[2], 1e-9, "cold: alpine (dry) humidity there");
        assertEquals(.2, lookup(inputs(-.3, tree - 3, -.5, .5, .2, false, 0))[2], 1e-9, "cold: conifer belt humidity without the noise");
        double[] meadow = lookup(inputs(0, temperate - 3, -.5, .5, 0, false, .5));
        assertEquals(SnowMassifCompiler.E_PLATEAU, meadow[0], 1e-9, "temperate: meadow plateau rows 3 blocks under the plain contour");
        assertEquals(-SnowMassifCompiler.W_HIGH, meadow[1], 1e-9);
        // (humidity -0.35 + M_RAIN = -0.15: still the dry column, so the cherry grove of the plateau rows)
        double[] forest = lookup(inputs(0, temperate + 3, -.5, .5, -.35, false, -.5));
        assertEquals(SnowMassifCompiler.E_PLATEAU, forest[0], 1e-9, "noise below 0 keeps the forest higher (dry: cherry plateau rows)");
        assertEquals(SnowMassifCompiler.W_HIGH, forest[1], 1e-9);
        // The band where the noise is read is wider than the noise can move the contours: the belts agree at its edges.
        double band = SnowMassifCompiler.ROUGH_BAND;
        for (double rough : new double[]{-1.2, 1.2}) {
            assertEquals(2, row(belt(-.3, SnowMassifCompiler.BELT_SLOPE - band - .01, -.5, .5)[0]), "below the band: montane middle rows");
            assertEquals(2, row(lookup(inputs(-.3, SnowMassifCompiler.BELT_SLOPE - band - .01, -.5, .5, 0, false, rough))[0]), "below the band: montane");
            assertEquals(0, row(lookup(inputs(-.3, SnowMassifCompiler.BELT_PEAK + band + .01, -.5, .5, 0, false, rough))[0]), "above the band: peaks");
        }
    }
    @Test void alpineAndMontaneHumidityKeepTheirColumns() {
        // Montane belt: a dry place rises by M_RAIN up to the forest column; the driest keeps its open land; moist places stay.
        for (double m = -1; m <= 1; m += .05) {
            double mont = beltMoisture(0, 140, m);
            if (m >= SnowMassifCompiler.M_MONTANE) assertEquals(m, mont, 1e-9, "moist montane untouched m=" + m);
            else assertEquals(Math.min(m + SnowMassifCompiler.M_RAIN, SnowMassifCompiler.M_MONTANE), mont, 1e-9, "orographic rain m=" + m);
            assertEquals(m, beltMoisture(.4, 160, m), 1e-9, "warm column keeps its humidity m=" + m);
            assertEquals(m, beltMoisture(-.6, 140, m), 1e-9, "frozen column keeps its humidity m=" + m);
            assertEquals(m, beltMoisture(0, 100, m), 1e-9, "below the montane belt untouched m=" + m);
            // Alpine belt: dry columns (meadow, snowy slopes; never grove or pale garden).
            assertEquals(Math.min(m, SnowMassifCompiler.M_ALPINE), beltMoisture(0, contour(SnowMassifCompiler.BELT_TREE, 0) + 5, m), 1e-9, "alpine humidity m=" + m);
            assertEquals(m, beltMoisture(0, contour(SnowMassifCompiler.BELT_PEAK, 0) + 15, m), 1e-9, "nival belt untouched m=" + m);
        }
    }
    static double[] routed(double zoneT, double h, double erosion, double ridges, double depthBlocks) {
        var v = inputs(zoneT, h, erosion, ridges, 0, false, 0);
        v.put(P + "erosion", erosion); v.put(P + "coherent/depth_blocks", depthBlocks);
        return new double[]{KarstCaveTest.eval(new JsonPrimitive(M + "routed_erosion"), v), KarstCaveTest.eval(new JsonPrimitive(M + "routed_ridges"), v)};
    }
    @Test void beltsFadeWithDepthLikeTheOtherLookupAxes() {
        // Audit R8 D-02: deep cave biomes and the aquifer dry guard read the raw E/W again below the surface band.
        double[] surface = belt(.1, 230, .7, -.9), top = routed(.1, 230, .7, -.9, 0), deep = routed(.1, 230, .7, -.9, 128);
        assertEquals(surface[0], top[0], 1e-9); assertEquals(surface[1], top[1], 1e-9);
        assertEquals(.7, deep[0], 1e-9, "deep erosion is the raw field (aquifer exclusion input)");
        assertEquals(-.9, deep[1], 1e-9, "deep weirdness is the raw field");
        double prev = top[0];
        for (double d = 0; d <= 80; d += 2) {
            double e = routed(.1, 230, .7, -.9, d)[0];
            assertTrue(e >= prev - 1e-9, "monotone fade at depth " + d); prev = e;
        }
    }
    @Test void beltOffsetRisesWithWarmth() {
        // Fritsch-Carlson on each piece: the offset never rises again toward warmer zones (the belts never fall).
        double prev = Double.POSITIVE_INFINITY;
        for (double zone = -1; zone <= 1; zone += .002) {
            double o = KarstCaveTest.eval(new JsonPrimitive(M + "belt_offset"), Map.of(CL + "zone_temperature", zone));
            assertTrue(o <= prev + 1e-9, "offset rises at zone " + zone); prev = o;
        }
        assertEquals(25, KarstCaveTest.eval(new JsonPrimitive(M + "belt_offset"), Map.of(CL + "zone_temperature", -.7)), 1e-9);
        assertEquals(0, KarstCaveTest.eval(new JsonPrimitive(M + "belt_offset"), Map.of(CL + "zone_temperature", -.3)), 1e-9);
        assertEquals(-25, KarstCaveTest.eval(new JsonPrimitive(M + "belt_offset"), Map.of(CL + "zone_temperature", .5)), 1e-9);
    }
    @Test void upliftAddsTheMassifOnce() {
        // The older mountains sit behind the range node old_scaled since the valleys cut them (03.12).
        String s = pack.get(SnowMassifCompiler.path(L + "uplift")).toString() + pack.get(SnowMassifCompiler.path(L + "range/old_scaled")).toString();
        assertTrue(s.contains("\"" + M + "massif\"") && s.contains("\"" + L + "giant\""), s);
    }
}
