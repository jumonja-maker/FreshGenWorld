package dev.freshgenerator;

import com.google.gson.*;
import com.mojang.serialization.JsonOps;
import dev.freshgenerator.core.CoastalRelief;
import dev.freshgenerator.core.MountainRanges;
import dev.freshgenerator.pack.*;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.synth.Noise;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import org.junit.jupiter.api.*;
import java.util.*;
import static dev.freshgenerator.core.MountainRanges.*;
import static org.junit.jupiter.api.Assertions.*;

/** Long mountain ranges (user request 02.12): the emitted range graph, evaluated with real noises of the game. The axes
 * are level lines of a phase that grows across strike everywhere, so they never close into rings round a basin. */
class MountainRangeTest {
    static final String R = MountainRangeCompiler.R, P = MountainRangeCompiler.P;
    static Map<String, JsonElement> pack;
    @BeforeAll static void compile() throws Exception {
        SharedConstants.tryDetectVersion(); Bootstrap.bootStrap();
        pack = WorldgenCatalog.compile(new VanillaAssets());
    }

    /** Evaluator of the range graph at one block column with the noises of one seed; other inputs are given. */
    static final class Graph {
        final long seed; final Map<String, Double> given; final Map<String, Noise> noises = new HashMap<>();
        final Map<String, Double> memo = new HashMap<>(); int x, z;
        Graph(long seed, Map<String, Double> given) { this.seed = seed; this.given = given; }
        double at(String id, int x, int z) {
            if (x != this.x || z != this.z) memo.clear();
            this.x = x; this.z = z;
            return ref(id);
        }
        double ref(String id) {
            Double v = given.get(id); if (v != null) return v;
            Double m = memo.get(id); if (m != null) return m;
            double value = eval(Objects.requireNonNull(pack.get(MountainRangeCompiler.path(id)), id));
            memo.put(id, value); return value;
        }
        Noise noise(String id) {
            return noises.computeIfAbsent(id, k -> NormalNoise.DIRECT_CODEC.parse(JsonOps.INSTANCE,
                    Objects.requireNonNull(pack.get(VanillaAssets.path("noise", k)), k)).getOrThrow()
                    .create(RandomSource.create(seed * 31 + k.hashCode())));
        }
        double eval(JsonElement n) {
            if (n.isJsonPrimitive()) return n.getAsJsonPrimitive().isNumber() ? n.getAsDouble() : ref(n.getAsString());
            JsonObject o = n.getAsJsonObject(); String t = o.get("type").getAsString();
            switch (t) {
                case "minecraft:cache": return eval(o.get("input"));
                case "freshgenerator:lattice": {
                    double v = eval(o.get("input"));
                    // A uniform field: the contour of the level is far away, on the side of the value.
                    return o.has("level") ? v > o.get("level").getAsDouble() ? 4096 : -4096 : v;
                }
                case "minecraft:abs": return Math.abs(eval(o.get("input")));
                case "minecraft:square": { double v = eval(o.get("input")); return v * v; }
                case "minecraft:sqrt": return Math.sqrt(eval(o.get("input")));
                case "minecraft:clamp": return Math.clamp(eval(o.get("input")), o.get("min").getAsDouble(), o.get("max").getAsDouble());
                case "minecraft:round": { double m = o.get("multiple").getAsDouble(); return Math.round((float) (eval(o.get("input")) / m)) * m; }
                case "minecraft:gradient": {
                    // GradientFunction (clamp_to_edge) in float, as the game computes it.
                    int from = o.get("from_coordinate").getAsInt(), to = o.get("to_coordinate").getAsInt();
                    float fromValue = o.get("from_value").getAsFloat(), toValue = o.get("to_value").getAsFloat();
                    float factor = (toValue - fromValue) / (float) (to - from);
                    int c = "x".equals(o.get("axis").getAsString()) ? x : "z".equals(o.get("axis").getAsString()) ? z : 0;
                    return fromValue + (float) (Math.clamp(c, Math.min(from, to), Math.max(from, to)) - from) * factor;
                }
                case "minecraft:noise": {
                    double xz = o.get("xz_scale").getAsDouble();
                    double sx = o.has("shift_x") ? eval(o.get("shift_x")) : 0, sz = o.has("shift_z") ? eval(o.get("shift_z")) : 0;
                    return noise(o.get("noise").getAsString()).get(x * xz + sx, 0, z * xz + sz);
                }
                case "minecraft:spline": {
                    JsonObject s = o.getAsJsonObject("spline"); JsonArray pts = s.getAsJsonArray("points");
                    double[][] p = new double[pts.size()][];
                    for (int i = 0; i < p.length; i++) { JsonObject q = pts.get(i).getAsJsonObject();
                        p[i] = new double[]{q.get("location").getAsDouble(), q.get("value").getAsDouble(), q.get("derivative").getAsDouble()}; }
                    return CoastalRelief.spline(p, eval(s.get("coordinate")));
                }
                default: {
                    double a = eval(o.get("left")), b = eval(o.get("right"));
                    return switch (t) { case "minecraft:add" -> a + b; case "minecraft:sub" -> a - b; case "minecraft:mul" -> a * b;
                        case "minecraft:div" -> a / b; case "minecraft:min" -> Math.min(a, b); case "minecraft:max" -> Math.max(a, b);
                        default -> throw new AssertionError(t); };
                }
            }
        }
    }
    /** A temperate zone by default (zone temperature 0.1, regional moisture 0): the temperate valleys of the ranges. */
    static Graph world(long seed) { return new Graph(seed, new HashMap<>(Map.of(P + "continents", .5, L() + "land", 1.0, L() + "native_height", 100.0,
            L() + "climate/zone_temperature", .1, L() + "climate/biome_moisture", 0.0))); }
    static String L() { return P + "landscape/"; }

    @Test void blockCoordinatesAreExact() {
        Graph g = world(1);
        for (int c : new int[]{0, 1, -1, 31, -33, 4097, -12345, 987654, -987655, 16_000_001, -16_777_215, 29_999_999}) {
            assertEquals((float) c, (float) g.at(R + "x", c, 7), 0, "x " + c);
            assertEquals((float) c, (float) g.at(R + "z", 7, c), 0, "z " + c);
        }
    }
    @Test void strikeIsAUnitVectorOfTheSeed() {
        Set<Long> directions = new HashSet<>();
        for (long seed = 1; seed <= 40; seed++) {
            Graph g = world(seed);
            double c = g.at(R + "strike_cos", 5, 9), s = g.at(R + "strike_sin", 5, 9);
            assertEquals(1, Math.hypot(c, s), 1e-6, "unit strike, seed " + seed);
            assertEquals(c, g.at(R + "strike_cos", -70000, 123456), 0, "one strike in the whole world");
            directions.add(Math.round(Math.toDegrees(Math.atan2(s, c)) / 30));
        }
        assertTrue(directions.size() >= 8, "strikes of 40 seeds spread over the compass: " + directions);
    }
    @Test void phaseGrowsAcrossStrikeEverywhereSoTheAxesNeverCloseIntoRings() {
        assertTrue(MountainRanges.phaseFoldMargin() < .6, "bend and meander may tilt the phase by " + MountainRanges.phaseFoldMargin());
        for (long seed : new long[]{656023301501852L, -1859047596434672L, 42}) {
            Graph g = world(seed);
            double c = g.at(R + "strike_cos", 0, 0), s = g.at(R + "strike_sin", 0, 0), min = Double.MAX_VALUE;
            for (int i = -60; i <= 60; i++) for (int j = -60; j <= 60; j++) {
                int x = i * 1024 + 37 * j, z = j * 1024 - 11 * i;
                double f0 = g.at(R + "phase", x, z), f1 = g.at(R + "phase", (int) Math.round(x + 64 * c), (int) Math.round(z + 64 * s));
                min = Math.min(min, (f1 - f0) / 64);
            }
            assertTrue(min > .35, "seed " + seed + ": the phase must grow across strike, least slope " + min);
        }
    }
    @Test void axesAndBeltsReadOnlyThePhaseAndTheAlongStrikeCoordinate() {
        // A noise of the phase alone has level lines of the phase as its zero lines: open curves, never rings.
        int axisReads = 0;
        for (var e : pack.entrySet()) {
            if (!e.getKey().contains("/landscape/range/") || !e.getKey().contains("/density_function/")) continue;
            for (JsonObject noise : noises(e.getValue())) {
                String id = noise.get("noise").getAsString(), name = id.substring(R.length());
                if (Set.of("spurs", "warp").contains(name)) { assertEquals(1.0, noise.get("xz_scale").getAsDouble(), name); continue; }
                assertEquals(0.0, noise.get("xz_scale").getAsDouble(), name + " ignores the block position");
                assertEquals(0.0, noise.get("y_scale").getAsDouble(), name);
                Set<String> across = refs(noise.get("shift_x")), along = refs(noise.get("shift_z"));
                switch (name) {
                    case "axis" -> {
                        axisReads++;
                        assertTrue(noise.get("shift_z").isJsonPrimitive() && noise.get("shift_z").getAsJsonPrimitive().isNumber(), "axis row is fixed");
                        assertTrue(across.size() == 1 && across.iterator().next().startsWith(R + "phase"), "axis reads one phase: " + across);
                    }
                    case "direction" -> assertTrue(across.isEmpty() && along.isEmpty(), "strike from fixed points");
                    // The bend of the valleys down the flanks (03.12): the distance from the crest across, the passes' coordinate along.
                    case "valley_bend" -> assertTrue(across.equals(Set.of(R + "axis_offset")) && along.equals(Set.of(R + "along_warped")), name + " " + across + along);
                    case "bend", "meander" -> {
                        Set<String> strike = Set.of(R + "across", R + "along", R + "strike_cos", R + "strike_sin");
                        assertTrue(strike.containsAll(across) && strike.containsAll(along), name + " " + across + along);
                    }
                    default -> {
                        // Activity, width, height, summits, wander, lean and gaps: the row of the range and the along-strike coordinate only.
                        assertEquals(Set.of(R + "row"), across, name + " reads the row of its range");
                        assertTrue(Set.of(Set.of(R + "along"), Set.of(R + "along_warped")).contains(along), name + " " + along);
                    }
                }
            }
        }
        assertEquals(5, axisReads, "stripe phase and four neighbours of its gradient");
        assertEquals(Set.of(R + "stripe_index"), refs(pack.get(MountainRangeCompiler.path(R + "row"))), "one row per range");
    }
    @Test void rangesRunForTensOfKilometresAndWaterGapsAreRare() {
        // Along strike (one row per range) the activity stays on for long runs; gap cores are a few per 100 km.
        Graph g = world(656023301501852L);
        Noise act = g.noise(R + "activity"), gaps = g.noise(R + "gaps");
        List<Double> runs = new ArrayList<>(); int gapCores = 0; double length = 0;
        for (int k = 0; k < 40; k++) {
            double row = (k - 20) * RANGE_ROW, run = 0; boolean inGap = false;
            for (double v = 0; v < 400_000; v += 64) {
                double a = CoastalRelief.spline(new double[][]{{ACTIVITY_IN, 0, 0}, {ACTIVITY_FULL, 1, 0}}, act.get(row, 0, v / ACTIVITY_ALONG));
                if (a >= .5) run += 64; else if (run > 0) { runs.add(run); run = 0; }
                boolean gap = gaps.get(row, 0, v / GAP_ALONG) < (GAP_FULL + GAP_OUT) / 2;
                if (gap && !inGap) gapCores++;
                inGap = gap;
            }
            if (run > 0) runs.add(run);
            length += 400_000;
        }
        runs.sort(null);
        double median = runs.get(runs.size() / 2), share = runs.stream().mapToDouble(Double::doubleValue).sum() / length;
        // Belts run on for tens of kilometres along strike; seas and water gaps cut them further.
        assertTrue(median > 15_000 && median < 90_000, "median active run " + median);
        assertTrue(share > .6 && share < .95, "active share of the strike " + share);
        double perHundredKm = gapCores / (length / 100_000);
        assertTrue(perHundredKm > .5 && perHundredKm < 6, "water gaps per 100 km of range: " + perHundredKm);
    }
    @Test void neighbouringRangesStayKilometresApartSoNoTwinRangesEncloseATrough() {
        assertTrue(MountainRanges.stripeSlopeMargin() < .45, "stripe spacing modulation " + MountainRanges.stripeSlopeMargin());
        // Walk across strike: every axis carries a range; consecutive axes are never closer than about 3.5 km.
        for (long seed : new long[]{656023301501852L, -1740700711831291L, 1691630830430811L}) {
            Graph g = world(seed);
            double c = g.at(R + "strike_cos", 0, 0), s = g.at(R + "strike_sin", 0, 0);
            List<Double> axes = new ArrayList<>(); double previous = Double.MAX_VALUE; boolean falling = false;
            for (int t = -200_000; t <= 200_000; t += 16) {
                int x = (int) Math.round(t * c + 3000 * -s), z = (int) Math.round(t * s + 3000 * c);
                double d = g.at(R + "axis_distance", x, z);
                if (d > previous && falling && previous < 24) axes.add((double) t);
                falling = d < previous; previous = d;
            }
            assertTrue(axes.size() > 30, "axes crossed: " + axes.size());
            double least = Double.MAX_VALUE, sum = 0;
            for (int i = 1; i < axes.size(); i++) { double gap = axes.get(i) - axes.get(i - 1); least = Math.min(least, gap); sum += gap; }
            double mean = sum / (axes.size() - 1);
            assertTrue(least > 3500, "seed " + seed + ": neighbouring ranges " + least + " blocks apart");
            assertTrue(mean > 6000 && mean < 11_000, "seed " + seed + ": mean spacing " + mean);
        }
    }
    @Test void theRangeAndItsBeltAreGoneMidwayBetweenTwoAxes() {
        // The row of the along-strike noises changes at the midline between two axes: nothing may be left of the range there.
        for (long seed : new long[]{656023301501852L, 1341870483470475L, -3491845339535130L}) {
            Graph g = world(seed); int open = 0;
            for (int i = -60; i < 60; i++) for (int j = -60; j < 60; j++) {
                int x = i * 401 + 17 * j, z = j * 397 - 13 * i;
                double offset = g.at(R + "stripe_offset", x, z);
                assertTrue(offset <= .5 + 1e-6, "offset " + offset);
                if (offset < VALLEY_OUT) continue;
                open++;
                assertEquals(0, g.at(R + "uplift_raw", x, z), 0, "range at the midline, seed " + seed + " " + x + "," + z);
                assertEquals(0, g.at(R + "near_raw", x, z), 0, "belt at the midline, seed " + seed + " " + x + "," + z);
            }
            assertTrue(open > 100, "midline points " + open);
        }
    }
    @Test void theRangesAloneCloseNoBasins() {
        // Drainage of the range relief on flat land: fill every depression to its spill; the ranges may hold none of the
        // closed basins that the drainage model turns into lakes (rings, twin ranges, pits in the gaps) and hardly a hollow
        // on the flanks.
        for (long seed : new long[]{656023301501852L, 1341870483470475L}) for (double land : new double[]{100, 64}) {
            Graph g = world(seed); g.given.put(L() + "native_height", land);
            int n = 260, step = 48; double[] h = new double[n * n]; double top = 0;
            for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) { h[j * n + i] = g.at(R + "uplift_raw", (i - n / 2) * step, (j - n / 2) * step); top = Math.max(top, h[j * n + i]); }
            assertTrue(top > 80, "a range crosses the window: " + top);
            double[] fill = flood(h, n); boolean[] seen = new boolean[n * n]; int[] stack = new int[n * n]; int deep = 0, body = 0, largest = 0; double worst = 0;
            for (int q = 0; q < h.length; q++) {
                if (h[q] > 5) body++;
                double d = fill[q] - h[q]; worst = Math.max(worst, d);
                if (d <= 2) continue;
                deep++;
                if (seen[q]) continue;
                int size = 0, k = 0; stack[k++] = q; seen[q] = true;
                while (k > 0) {
                    int c = stack[--k]; size++;
                    for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                        int ni = c % n + di, nj = c / n + dj; if (ni < 0 || nj < 0 || ni >= n || nj >= n) continue;
                        int p = nj * n + ni; if (!seen[p] && fill[p] - h[p] > 2) { seen[p] = true; stack[k++] = p; }
                    }
                }
                largest = Math.max(largest, size);
            }
            String what = "seed " + seed + " land " + land + ": " + deep + " of " + body + " points of the ranges in hollows deeper than 2 blocks, largest " + largest * step * step + " blocks2, deepest " + worst;
            assertTrue(deep < .01 * body, what);
            assertTrue(largest * step * step < 100_000, what);
        }
    }
    /** Priority flood from the window edge: the level every point is filled to. */
    private static double[] flood(double[] h, int n) {
        double[] fill = new double[n * n]; Arrays.fill(fill, Double.NaN);
        var queue = new PriorityQueue<double[]>(Comparator.comparingDouble(a -> a[0]));
        for (int i = 0; i < n; i++) for (int q : new int[]{i, (n - 1) * n + i, i * n, i * n + n - 1}) if (Double.isNaN(fill[q])) { fill[q] = h[q]; queue.add(new double[]{h[q], q}); }
        while (!queue.isEmpty()) {
            double[] e = queue.poll(); int q = (int) e[1], i = q % n, j = q / n;
            for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                int ni = i + di, nj = j + dj; if (ni < 0 || nj < 0 || ni >= n || nj >= n) continue;
                int p = nj * n + ni; if (!Double.isNaN(fill[p])) continue;
                fill[p] = Math.max(e[0], h[p]); queue.add(new double[]{fill[p], p});
            }
        }
        return fill;
    }
    @Test void waterGapsOpenWhereARangeStandsOnALowland() {
        Graph g = world(7);
        double low = 0, high = 0; int n = 0;
        for (int i = 0; i < 4000; i++) {
            int x = i * 389 - 700_000, z = i * 211 - 300_000;
            g.given.put(L() + "native_height", 64.0); g.memo.clear(); low += g.at(R + "gaps", x, z) < .5 ? 1 : 0;
            g.given.put(L() + "native_height", 100.0); g.memo.clear(); high += g.at(R + "gaps", x, z) < .5 ? 1 : 0;
            n++;
        }
        assertTrue(low > 3 * high, "gaps on lowlands " + low / n + ", on uplands " + high / n);
        assertTrue(high / n < .03, "gaps stay rare on uplands: " + high / n);
    }
    @Test void theThinApronOfARangeIsCutOffOnALowland() {
        // A block or two of foothills across a flat plain is a sill that dams its drainage; the mountain keeps its height.
        Graph g = world(656023301501852L); int thin = 0, high = 0;
        for (int i = 0; i < 6000; i++) {
            int x = i * 389 - 700_000, z = i * 211 - 300_000;
            for (double land : new double[]{64, 71, 100}) {
                g.given.put(L() + "native_height", land); g.memo.clear();
                double whole = g.at(R + "uplift_whole", x, z), raw = g.at(R + "uplift_raw", x, z);
                double lowland = CoastalRelief.spline(new double[][]{{LOWLAND_FULL, 1, 0}, {LOWLAND_OUT, 0, 0}}, land);
                double trim = LOWLAND_TRIM * lowland * CoastalRelief.spline(new double[][]{{LOWLAND_TRIM, 1, 0}, {LOWLAND_TRIM_OUT, 0, 0}}, whole);
                assertEquals(Math.max(0, whole - trim), raw, 1e-6, "point " + x + "," + z + " land " + land);
                if (land == 64 && whole > 0 && whole <= LOWLAND_TRIM) { thin++; assertEquals(0, raw, 0); }
                if (whole >= LOWLAND_TRIM_OUT) { high++; assertEquals(whole, raw, 0, "a range keeps its height on a lowland"); }
                if (land == 100) assertEquals(whole, raw, 0, "uplands keep their foothills");
            }
        }
        assertTrue(thin > 100 && high > 1000, "thin aprons " + thin + ", mountains " + high);
        // The trimmed foot never falls inward: the uplift still grows with the uplift of the whole range.
        double previous = 0;
        for (double whole = 0; whole <= 40; whole += .25) {
            double raw = Math.max(0, whole - LOWLAND_TRIM * CoastalRelief.spline(new double[][]{{LOWLAND_TRIM, 1, 0}, {LOWLAND_TRIM_OUT, 0, 0}}, whole));
            assertTrue(raw >= previous - 1e-12, "the trim makes the foot fall at " + whole);
            previous = raw;
        }
    }
    @Test void waterGapsAreValleysNotSlots() {
        // The sides of a gap through a crest of the mean height: no walls (a band of 0.24 cut slots steeper than 2).
        Graph g = world(656023301501852L); Noise gaps = g.noise(R + "gaps");
        double crest = HEIGHT_BASE + HEIGHT_SPREAD / 2, steepest = 0;
        for (int k = 0; k < 20; k++) {
            double previous = Double.NaN;
            for (double v = 0; v < 200_000; v += 16) {
                double f = CoastalRelief.spline(new double[][]{{GAP_FULL, 0, 0}, {GAP_OUT, 1, 0}}, gaps.get(k * RANGE_ROW, 0, v / GAP_ALONG));
                if (!Double.isNaN(previous)) steepest = Math.max(steepest, Math.abs(f - previous) / 16 * crest);
                previous = f;
            }
        }
        // Two octaves of the warp, each at most this steep: the winding coordinate does not fold back on itself.
        double warp = 2 * ALONG_WARP * 2 * Math.PI * MAX_SLOPE / Math.pow(2, -WARP_OCTAVE);
        assertTrue(warp < 1, "the warp of the along-strike coordinate: " + warp);
        assertTrue(steepest * (1 + warp) < 1.5, "sides of the water gaps: " + steepest + " x " + (1 + warp));
    }
    @Test void crossProfileFallsMonotonicallyToWideFoothills() {
        double previous = Double.MAX_VALUE;
        for (double u = 0; u <= 3; u += .01) {
            double v = CoastalRelief.spline(PROFILE, u);
            assertTrue(v <= previous + 1e-12, "profile rises at " + u);
            previous = v;
        }
        assertEquals(1, CoastalRelief.spline(PROFILE, 0), 1e-12);
        assertTrue(CoastalRelief.spline(PROFILE, 1.4) >= .03, "foothills reach past 1.4 half-widths");
        assertEquals(0, CoastalRelief.spline(PROFILE, 1.65), 1e-12, "and end before the valley between the ranges");
    }
    @Test void saddlesStayFarAboveTheLowland() {
        // The lowest crest above the land: the low end of the height field times the lowest saddle factor.
        assertTrue(HEIGHT_BASE * PEAK_LOW >= 60, "saddles at least 60 blocks above the land");
        double typical = HEIGHT_BASE + HEIGHT_SPREAD / 2;
        assertTrue(PEAK_SPREAD * typical >= 30 && PEAK_SPREAD * typical <= 55, "pass depth below the summits " + PEAK_SPREAD * typical);
    }
    @Test void rangesEndAtTheSeaAndPassOverInlandDips() {
        Graph g = world(1);
        g.given.put(P + "continents", SEA_FULL - .01);
        assertEquals(0, g.at(R + "land", 0, 0), 1e-9, "no range over the open sea");
        assertEquals(0, g.at(R + "shore_limit", 0, 0), 1e-9, "nor on its shore");
        // A dip of the continentalness inside the land (the beach band) is not a coast: the range passes over it.
        g.given.put(P + "continents", -.13); g.memo.clear();
        assertEquals(1, g.at(R + "land", 1, 0), 1e-9, "a dip inside the land is not a coast");
        assertTrue(g.at(R + "shore_limit", 1, 0) > 1000, "and no shore limits the range over it");
        g.given.put(P + "continents", .2); g.memo.clear();
        assertEquals(1, g.at(R + "land", 2, 0), 1e-9, "full ranges inland");
        assertTrue(SEA_FULL < SEA_NONE && SEA_NONE < -.11 && SHORE_LEVEL >= -.19 && SHORE_LEVEL <= -.15, "sea below the beach band, the shore at the capped sea floor");
        assertTrue(SEA_IN > 0 && SEA_OUT > 2 * SEA_IN && SEA_OUT < .5, "the fade spans a share of the square of the sea");
        assertTrue(SHORE_SLOPE <= 1 && SHORE_GAP > 0, "no walls at the shore: " + SHORE_SLOPE);
    }

    /** Iteration 53 (A-1): TOP_KNEE + ReliefShape + height_limited + escarpment high-fade stay strictly monotonic with
     * real summit relief (>= 0.45 slope around raw 310, >= 0.25 around raw 350; zero double-flattening below Y298) while
     * remaining strictly below Y313 with build headroom below Y319. */
    @Test void summitEnvelopeKeepsPositiveSlopeAndWorldCeilingHeadroom() {
        double prevTop = Double.NEGATIVE_INFINITY, prevFinal = Double.NEGATIVE_INFINITY;
        double at305 = 0, at315 = 0, at345 = 0, at355 = 0;
        for (double raw = 180; raw <= 550; raw += 1) {
            double tk = CoastalRelief.spline(TOP_KNEE, raw);
            assertTrue(tk > prevTop, "TOP_KNEE flattened at raw=" + raw);
            prevTop = tk;
            double rs = dev.freshgenerator.core.ReliefShape.apply(tk);
            double ex = Math.max(0, rs - ReliefShapeCompiler.CEILING_KNEE);
            double hl = Math.min(rs, ReliefShapeCompiler.CEILING_KNEE) + ReliefShapeCompiler.CEILING_ROOM * ex / (ReliefShapeCompiler.CEILING_ROOM + ex);
            if (raw == 305) at305 = hl;
            if (raw == 315) at315 = hl;
            if (raw == 345) at345 = hl;
            if (raw == 355) at355 = hl;
            double fade = CoastalRelief.spline(new double[][]{{LandformCompiler.ESCARP_FADE_LOW, 1, 0}, {LandformCompiler.ESCARP_FADE_OUT, 0, 0}}, hl);
            double withMaxEsc = hl + 30.0 * fade;
            assertTrue(withMaxEsc > prevFinal, "summit + max escarpment flattened or inverted at raw=" + raw);
            assertTrue(withMaxEsc < 313.0, "must leave headroom below Y319: " + withMaxEsc);
            prevFinal = withMaxEsc;
        }
        assertTrue((at315 - at305) / 10.0 >= 0.45, "summit slope around raw=310 too flat: " + (at315 - at305) / 10.0);
        assertTrue((at355 - at345) / 10.0 >= 0.25, "extreme summit slope around raw=350 too flat: " + (at355 - at345) / 10.0);
        // Check fen and mire omit vanilla patch_waterlily (iter53 A-3: lily pads placed only by ice-aware HydroDecor).
        for (String id : List.of(dev.freshgenerator.core.LandBiomeRules.FEN, dev.freshgenerator.core.LandBiomeRules.MIRE)) {
            String json = pack.get(VanillaAssets.path("biome", id)).toString();
            assertFalse(json.contains("patch_waterlily"), id + " must not use ice-blind vanilla patch_waterlily");
        }
    }

    private static List<JsonObject> noises(JsonElement e) {
        List<JsonObject> out = new ArrayList<>();
        if (e.isJsonObject()) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("type") && "minecraft:noise".equals(o.get("type").getAsString())) out.add(o);
            for (var m : o.entrySet()) out.addAll(noises(m.getValue()));
        } else if (e.isJsonArray()) for (JsonElement c : e.getAsJsonArray()) out.addAll(noises(c));
        return out;
    }
    private static Set<String> refs(JsonElement e) {
        Set<String> out = new TreeSet<>();
        if (e == null) return out;
        if (e.isJsonPrimitive()) { if (e.getAsJsonPrimitive().isString()) out.add(e.getAsString()); }
        else if (e.isJsonObject()) for (var m : e.getAsJsonObject().entrySet()) { if (!m.getKey().equals("type")) out.addAll(refs(m.getValue())); }
        else if (e.isJsonArray()) for (JsonElement c : e.getAsJsonArray()) out.addAll(refs(c));
        return out;
    }
}
