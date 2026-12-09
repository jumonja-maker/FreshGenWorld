package dev.freshgenerator.pack;

import com.google.gson.*;
import java.util.*;

/** 0.9.1 (user request 20.11): great mountain massifs in the cores of large cold regions.
 * <p>Height follows how deep a place lies inside the cold zone, measured on the zone
 * temperature (a pure noise field, no height dependency, so there is no feedback through
 * altitude cooling). The edge of a snow region gets low hills; a region that is only a small
 * cold dip never gets a great mountain; a large cold region rises to a massif in its middle.
 * The form follows the existing folded ridge field (crests, saddles and valleys between
 * them; native river corridors keep their clearance, as for the giant provinces), with a
 * summit field and a slow size field so that peaks and whole massifs differ in height.
 * Only the land mask is raised; coasts and oceans stay. Outside the cold cores the branch is
 * not evaluated (range_choice).
 * <p>Altitude belts (all mountains; user request 01.12 after the audit of 9d73e920): the native table picks mountain
 * biomes from the erosion and weirdness slices, independent of the real height, and its own vertical order puts the
 * meadow (plateau rows) under the grove (slope rows) - a treeless belt under a forest. The lookup axes (only the
 * classifier, never the terrain) now follow the natural altitude zonation along height contours that rise with the
 * zone temperature ({@link #BELT_OFFSET}): montane forest from {@link #BELT_MONTANE} (middle rows, or the plateau rows
 * that hold forest), in cold columns (lookup T &lt; {@link #T_COLD}) a snowy conifer belt (grove) from
 * {@link #BELT_SLOPE}, the treeline at {@link #BELT_TREE}, above it the alpine belt - meadow where the lookup column is
 * temperate, snowy slopes where it is cold, bare stony peaks where it is warm - and the nival belt (peak rows) from
 * {@link #BELT_PEAK}. */
public final class SnowMassifCompiler {
    public static final String P = CoherentSurfaceCompiler.PREFIX, L = P + "landscape/", M = L + "massif/";
    /** Zone temperature where the massif starts (just inside the snow line) and where it is full. */
    public static final double T_EDGE = -.50, T_CORE = -.85;
    /** Full massif height in blocks (before the native smooth height ceiling). */
    public static final double HEIGHT = 140;
    /** Share of the massif that is a regional highland base; the rest follows the crests. */
    public static final double BASE = .30;
    public static final int PEAK_OCTAVE = -7, SIZE_OCTAVE = -9;
    /** Altitude belts: contours of the belt height, the surface height (coherent/height) plus the zone offset
     * {@link #BELT_OFFSET} (in temperate zones the belt height is the surface height). Montane forest from the surface
     * height BELT_MONTANE (no meadow or cherry plateau rows below the treeline); in cold lookup columns a snowy conifer
     * belt (grove) from BELT_SLOPE; the treeline BELT_TREE; the nival peak rows from BELT_PEAK. Each switch is a
     * contour: one height, one belt, for any erosion and weirdness. */
    public static final double BELT_MONTANE = 110, BELT_SLOPE = 168, BELT_TREE = 194, BELT_PEAK = 212;
    /** Offset of the belt height over the zone temperature {zone T, blocks, derivative}: cold regions 25 blocks lower (as
     * since 0.9.1), and the treeline and the snow line climb with warmth: 15 blocks higher at zone T 0.15, 25 from 0.35
     * on (in nature the treeline climbs from ~1 km in boreal to ~2 km in temperate and 3.5-4 km in tropical mountains;
     * the forest model's own treeline, ForestEcology.altitude, gives 205-221 for broadleaf and dry woodland at T 0.15-0.55).
     * Monotonic (Fritsch-Carlson on each piece). Replaces the warm peak shift of 0.9.1 R7/R8, which lowered
     * the peak contour of warm mountains by 55 blocks: bare stony_peaks from Y157 and snowy peaks from ~Y170 under a
     * temperate treeline of Y212 (audit 9d73e920: the treeline of warm mountains lay below the temperate one). */
    public static final double[][] BELT_OFFSET = {{-.62, 25, 0}, {-.48, 0, 0}, {-.15, 0, 0}, {.15, -15, -50}, {.35, -25, 0}};
    /** Columns of the native table on the lookup temperature: cold (snowy slopes and grove in the slope rows, snow on the
     * conifer belt) below T_COLD, temperate up to T_WARM (meadow and cherry in the plateau rows), warm from T_WARM
     * (plateau woodland, stony_peaks). */
    public static final double T_COLD = -.15, T_WARM = .2, T_HOT = .55;
    /** Row targets on the lookup erosion: the peak rows, the slope rows, the plateau rows (far and mid inland with |W| in
     * the high band) and the middle rows (forest, taiga, birch, dark forest by humidity; clear of the windswept and
     * swamp rows above 0.45). */
    public static final double E_PEAK = -.9, E_SLOPE = -.6, E_PLATEAU = -.3, E_MIDDLE_LO = .06, E_MIDDLE_HI = .44;
    /** Humidity cap of the alpine belt (the dry columns of the table, below -0.1): meadow in the plateau rows of both
     * the cold and the temperate column, snowy slopes (not grove) in the slope rows. Cap of the forest column (0.1) for
     * the montane forest below the snow line where the dither of the lowland borders puts a point into the cold column. */
    public static final double M_ALPINE = -.12, M_FOREST = .09;
    /** Upper edge of the dry humidity columns of the table (the forest column starts here). */
    public static final double M_DRY = -.1;
    /** Montane humidity (temperate and cold lookup columns, from BELT_MONTANE to the treeline): mountains are wetter than
     * the plain below (orographic rain). A dry lookup humidity rises by M_RAIN, up to the forest column of the table
     * (M_MONTANE, as the highland band of 0.9.1 R4): the moderately dry montane belt is forest, not the open plains or
     * the snowy slopes of the dry columns; the driest keeps its open land (plains, dappled forest, cherry grove).
     * The frozen column (polar) and the warm one (savanna, woodland) keep their humidity. */
    public static final double M_MONTANE = -.05, M_RAIN = .2, T_FROZEN = -.45;
    /** Contours as ecotones, not ruled lines (user request 26.11): the snowy conifer belt, the treeline and the nival line
     * move by ROUGH_K blocks per unit of a two-octave noise (TREELINE_OCTAVE: 64 and 32 blocks; about +-10 blocks; with +-5
     * the snowy slopes and the treeline followed the straight contours of planar flanks in teeth, user 05.12) - tongues
     * of forest up the hollows, alpine patches down the spurs. The noise is read only within ROUGH_BAND blocks of these
     * contours (ROUGH_BAND above ROUGH_K times the largest noise, so the belts agree at the band edges).
     * <p>The contours read the noise of the altitude cooling itself (LandscapeBiomeCompiler: cooling_height = height +
     * COOLING_JITTER x the same noise): one local climate - a cold hollow is colder and its belts lie lower, a warm spur the
     * other way. With a noise of their own (massif_treeline, still defined for the published resource set) the two
     * switches of the belts met in any combination: a warm spot of the cooling in the conifer belt next to a cold spot of
     * the contours in the alpine belt put islands of temperate montane forest 30-40 blocks across into the snowy slopes at
     * one height (audit of d1251369 item 1, seed -583920117 X-280 Z-884, Y175-182). */
    public static final double ROUGH_K = 16, ROUGH_BAND = 20;
    public static final int TREELINE_OCTAVE = -6;
    /** The noise of the contours: the altitude cooling's (LandscapeBiomeCompiler.COOLING_OCTAVE, one octave of 64 blocks). */
    public static final String BELT_NOISE = "climate/cooling_jitter";
    /** Erosion floor below the montane belt (just above the slope row, native -0.375) and the |weirdness| over which it
     * fades in (valley band |W| &lt; 0.05 untouched there). */
    public static final double FLOOR_E = -.37, W_FLOOR_IN = .05, W_FLOOR_FULL = .0502;
    /** |weirdness| of the native "high" band (slopes and plateaus, PV about 0.44) and of the peak band (PV 1). */
    public static final double W_HIGH = .48, W_PEAK = 2 / 3.0;
    public static final String SETTINGS = SurfaceOnlyCompiler.SETTINGS, CL = L + "climate/";
    /** Lookup lerps that share the surface/deep weight. */
    public static final List<String> LOOKUP_LERPS = List.of(P + "regions/biome_temperature", P + "regions/biome_vegetation", CL + "biome_continents");
    public static final Set<String> REPLACED = Set.of(path(L + "uplift"), SETTINGS, path(P + "regions/biome_temperature"),
            path(P + "regions/biome_vegetation"), path(CL + "biome_continents"), path(CL + "frozen_moisture"));
    private static final Gson G = new Gson();
    private SnowMassifCompiler() { }

    public static void apply(Map<String, JsonElement> output) {
        var staged = new TreeMap<>(Objects.requireNonNull(output));
        if (staged.containsKey(path(M + "massif"))) throw new IllegalStateException("Snow massif layer already present");
        JsonObject uplift = Objects.requireNonNull(staged.get(path(L + "uplift")), "Missing uplift").getAsJsonObject();
        if (!"minecraft:cache".equals(uplift.get("type").getAsString())) throw new IllegalStateException("Unexpected uplift");
        noise(staged, "massif_peaks", PEAK_OCTAVE, 2); noise(staged, "massif_size", SIZE_OCTAVE, 1); noise(staged, "massif_treeline", TREELINE_OCTAVE, 2);
        String zone = L + "climate/zone_temperature", ridges = P + "ridges_folded";
        // 0 at the edge, 1 in the cold core (cubic, zero slope at both ends).
        node(staged, "interior", cache(spline(zone, new double[][]{{T_CORE, 1, 0}, {T_EDGE, 0, 0}})));
        // Crest form as for the giant provinces: valley clearance times base + crest share.
        node(staged, "form", cache(mul(smooth(-.95, -.10, ridges), add(BASE, mul(1 - BASE, smooth(-.65, .95, ridges))))));
        node(staged, "peaks", cache(add(.70, mul(.60, smooth(-.20, .80, M + "peaks_noise")))));
        node(staged, "peaks_noise", cache(noiseRef("massif_peaks")));
        node(staged, "size", cache(add(.60, mul(.40, smooth(-.50, .50, M + "size_noise")))));
        node(staged, "size_noise", cache(noiseRef("massif_size")));
        JsonElement body = mul(mul(L + "land", M + "interior"), mul(M + "form", mul(M + "peaks", M + "size")));
        node(staged, "massif", cache(obj("type", "minecraft:range_choice", "input", zone, "min_inclusive", -2.0, "max_exclusive", T_EDGE,
                "when_in_range", body, "when_out_of_range", 0.0)));
        staged.put(path(L + "uplift"), cache(add(uplift.get("input").deepCopy(), mul(HEIGHT, M + "massif"))));
        // Altitude belts on the lookup axes (only the classifier, never the terrain). Belt height = H + offset(zone T):
        // lower in cold regions, higher in warm ones. The rows follow height contours and the column of the lookup
        // temperature, which already holds the altitude cooling: a column only gets colder uphill, so the belts never
        // return downhill.
        JsonObject settings = staged.get(SETTINGS).deepCopy().getAsJsonObject();
        JsonObject router = settings.getAsJsonObject("noise_router");
        String erosion = router.get("erosion").getAsString(), ridgesIn = router.get("ridges").getAsString();
        String ts = CL + "surface_temperature";
        node(staged, "belt_offset", cache(spline(zone, BELT_OFFSET)));
        node(staged, "belt_height", cache(add(P + "coherent/height", M + "belt_offset")));
        String bh = M + "belt_height", h = P + "coherent/height";
        // The belt of a column, 0..4: below the montane belt (surface height below BELT_MONTANE), montane forest, snowy
        // conifer belt (from BELT_SLOPE; the cold column only), alpine (from the treeline), nival (from BELT_PEAK). The
        // three upper contours are ecotones (ROUGH_K x noise, read only near them). One node for the erosion, the
        // weirdness and the humidity: they switch together.
        node(staged, "belt_rough", cache(add(bh, mul(ROUGH_K, noiseRef(BELT_NOISE)))));
        String rough = M + "belt_rough";
        // The montane contour is an ecotone too (user 05.12: forest below Y110 and the montane rows above met in a ruled
        // line across the flanks, seed -583920117 X110 Z-470); the noise is read only within ROUGH_BAND of it.
        JsonObject montane = range(h, -1.0e6, BELT_MONTANE - ROUGH_BAND, 0.0, range(h, BELT_MONTANE + ROUGH_BAND, 1.0e6, 1.0,
                range(add(h, mul(ROUGH_K, noiseRef(BELT_NOISE))), -1.0e6, BELT_MONTANE, 0.0, 1.0)));
        node(staged, "belt_zone", cache(range(montane, -1.0, .5, 0.0, range(bh, -1.0e6, BELT_SLOPE - ROUGH_BAND, 1.0,
                range(bh, BELT_PEAK + ROUGH_BAND, 1.0e6, 4.0, range(rough, -1.0e6, BELT_SLOPE, 1.0, range(rough, -1.0e6, BELT_TREE, 2.0,
                        range(rough, -1.0e6, BELT_PEAK, 3.0, 4.0))))))));
        String belt = M + "belt_zone";
        node(staged, "belt_abs_w", cache(obj("type", "minecraft:abs", "input", ridgesIn)));
        // Below the montane belt (as since R7): the erosion is kept above the slope and peak rows (no frozen peaks or
        // snowy slopes at the height of the surrounding forest), from the edge of the native valley slice up (own audit
        // 21.11: a fade over |W| 0.05..0.1 left grove and snowy slopes below Y90).
        node(staged, "belt_erosion_floor", cache(add(-1, mul(1 + FLOOR_E, spline(M + "belt_abs_w", new double[][]{{W_FLOOR_IN, 0, 0}, {W_FLOOR_FULL, 1, 0}})))));
        // Middle rows: forest, birch, taiga and dark forest by humidity.
        node(staged, "belt_middle", cache(obj("type", "minecraft:clamp", "input", erosion, "min", E_MIDDLE_LO, "max", E_MIDDLE_HI)));
        // The snow line of the upper belts is the lookup temperature T_COLD before the ecotone dither of the lowland
        // borders (EcotoneBorderCompiler, later in the chain): on a summit plateau the dither left snow islands in the
        // forest. Near that line the rows are chosen so that both columns of the table give the same biome (forest,
        // grove, meadow, snowy slopes), whichever side the dither puts the point on.
        node(staged, "belt_temperature", Objects.requireNonNull(staged.get(path(ts)), "Missing lookup temperature").deepCopy());
        String tb = M + "belt_temperature";
        String middle = M + "belt_middle";
        // Montane forest (belts 1 and 2). Audit 9d73e920 (seed 2882621773566059, X600 Z2400): the plateau rows put meadow
        // on 90-98% of the flanks at Y120-164 (0.1-2 trunks per 1000 columns) under the grove of Y165-209.
        // Warm column: the native rows, without the slope and peak rows (savanna plateau, forest, jungle). Temperate and
        // cold columns: the middle rows (forest, birch, dark forest; taiga in the cold column), and on the driest ground
        // of the temperate column with positive weirdness the plateau rows - the cherry grove (the plateau rows would
        // also hold the meadow and, humid, the pale garden). Belt 2 above the snow line: the slope rows (grove) - the
        // snowy conifer belt. The montane humidity (below) moves the moderately dry belt into the forest columns; the
        // cherry test reads the lookup humidity itself (at the dry/forest column edge both rows give forest).
        // Warm column: its native rows without the slope and peak rows; in the hot column (T_HOT, desert in the middle
        // rows) the slope rows - badlands, wooded and eroded badlands on hot mountains, no desert on their flanks (before,
        // the warm peak contour put badlands and stony peaks there from Y157; the native rows would add desert).
        JsonObject warmE = range(ts, T_HOT, 1.0e6, E_SLOPE, obj("type", "minecraft:max", "left", erosion, "right", FLOOR_E));
        JsonObject temperateE = range(ridgesIn, 0.0, 1.0e6, range(CL + "frozen_moisture", -1.0e6, M_DRY, E_PLATEAU, middle), middle);
        JsonObject montaneE = range(ts, T_WARM, 1.0e6, warmE, range(ts, T_COLD, T_WARM, temperateE, middle));
        // Warm column in belt 2: the slope rows as since 0.9.1 (plateau woodland: savanna plateau, forest, jungle,
        // badlands) - the native middle rows would add desert on hot flanks.
        JsonObject coniferE = range(ts, T_WARM, 1.0e6, E_SLOPE, range(tb, -1.0e6, T_COLD, E_SLOPE,
                range(ts, T_COLD, T_WARM, temperateE.deepCopy(), middle)));
        // Alpine belt (3): meadow (plateau rows, negative weirdness, dry humidity: meadow in both columns) below the snow
        // line, snowy slopes (slope rows) above it, bare stony peaks (peak rows) in the warm column. Nival belt (4): the
        // peak rows.
        JsonObject alpineE = range(ts, T_WARM, 1.0e6, E_PEAK, range(tb, -1.0e6, T_COLD, E_SLOPE, E_PLATEAU));
        node(staged, "belt_erosion", cache(range(belt, -1.0, .5, obj("type", "minecraft:max", "left", erosion, "right", M + "belt_erosion_floor"),
                range(belt, .5, 1.5, montaneE, range(belt, 1.5, 2.5, coniferE, range(belt, 2.5, 3.5, alpineE, E_PEAK))))));
        // Weirdness: the high band (slopes, plateaus) keeps its sign (snowy slopes or grove either way; plateau forest
        // needs a positive one, the alpine meadow a negative one), the peak band keeps its sign (jagged or frozen peaks).
        JsonObject temperateW = range(ridgesIn, 0.0, 1.0e6, range(CL + "frozen_moisture", -1.0e6, M_DRY, W_HIGH, ridgesIn), ridgesIn);
        JsonObject montaneW = range(ts, T_WARM, 1.0e6, range(ts, T_HOT, 1.0e6, sign(ridgesIn, W_HIGH), ridgesIn), range(ts, T_COLD, T_WARM, temperateW, ridgesIn));
        JsonObject coniferW = range(ts, T_WARM, 1.0e6, sign(ridgesIn, W_HIGH), range(tb, -1.0e6, T_COLD, sign(ridgesIn, W_HIGH),
                range(ts, T_COLD, T_WARM, temperateW.deepCopy(), ridgesIn)));
        JsonObject alpineW = range(ts, T_WARM, 1.0e6, sign(ridgesIn, W_PEAK), range(tb, -1.0e6, T_COLD, sign(ridgesIn, W_HIGH), -W_HIGH));
        node(staged, "belt_ridges", cache(range(belt, -1.0, .5, ridgesIn, range(belt, .5, 1.5, montaneW,
                range(belt, 1.5, 2.5, coniferW, range(belt, 2.5, 3.5, alpineW, sign(ridgesIn, W_PEAK)))))));
        // Lookup humidity of the belts. Montane: dry places wetter, up to the forest column, in the temperate and cold
        // columns (orographic rain; M_RAIN, M_MONTANE); below the snow line of belt 2 a dithered cold column stays in the
        // forest column (no taiga: it snows from Y160). Alpine: dry columns (meadow in both columns of the table below the
        // snow line, snowy slopes above it, never grove). The forest model reads the same lookup humidity
        // (forest_moisture), so the trees agree with the belt. Below the montane belt the humidity is not touched.
        String lookupMoisture = path(CL + "frozen_moisture");
        node(staged, "belt_moisture_in", Objects.requireNonNull(staged.get(lookupMoisture), "Missing lookup humidity").deepCopy());
        String in = M + "belt_moisture_in";
        JsonObject lifted = range(in, -1.0e6, M_MONTANE, obj("type", "minecraft:min", "left", add(in, M_RAIN), "right", M_MONTANE), in);
        JsonObject montaneM = range(ts, T_FROZEN, T_WARM, lifted, in);
        JsonObject coniferM = range(ts, T_FROZEN, T_WARM, range(tb, T_COLD, 1.0e6, range(ts, -1.0e6, T_COLD,
                obj("type", "minecraft:min", "left", lifted.deepCopy(), "right", M_FOREST), lifted.deepCopy()), lifted.deepCopy()), in);
        JsonObject alpineM = range(ts, -1.0e6, T_WARM, obj("type", "minecraft:min", "left", in, "right", M_ALPINE), in);
        staged.put(lookupMoisture, cache(range(belt, .5, 1.5, montaneM, range(belt, 1.5, 2.5, coniferM, range(belt, 2.5, 3.5, alpineM, in)))));
        // Audit R8 D-02: temperature, humidity and continentalness return to their native fields 24..64
        // blocks below the surface (the lookup lerp); the belt E/W did not, so a surface belt switched
        // deep cave biomes (deep_dark, sulfur caves) while the aquifer dry guard read the raw erosion.
        // E/W now fade the same way to the raw fields, the ones the aquifer exclusion reads; the belt
        // chain is not evaluated where the weight is 0 (deep) and the raw one not where it is 1 (surface).
        JsonObject vegetation = staged.get(path(P + "regions/biome_vegetation")).getAsJsonObject();
        if (!"minecraft:lerp".equals(vegetation.get("type").getAsString())) throw new IllegalStateException("Unexpected lookup vegetation");
        node(staged, "belt_depth", cache(vegetation.get("alpha").deepCopy()));
        // The temperature, humidity and continentalness lerps carry the same weight inline; they read
        // the shared cached node instead (the weight is computed once per position, not four times).
        for (String lookup : LOOKUP_LERPS) {
            JsonObject lerp = staged.get(path(lookup)).deepCopy().getAsJsonObject();
            if (!"minecraft:lerp".equals(lerp.get("type").getAsString()) || !lerp.get("alpha").equals(vegetation.get("alpha")))
                throw new IllegalStateException("Unexpected lookup weight " + lookup);
            lerp.addProperty("alpha", M + "belt_depth");
            staged.put(path(lookup), lerp);
        }
        node(staged, "routed_erosion", cache(depthFade(M + "belt_erosion", P + "erosion")));
        node(staged, "routed_ridges", cache(depthFade(M + "belt_ridges", ridgesIn)));
        router.addProperty("erosion", M + "routed_erosion");
        router.addProperty("ridges", M + "routed_ridges");
        // Audit R8 O-02: the debug E/W show the raw fields; add the inputs the biome lookup really uses.
        JsonArray debug = settings.getAsJsonArray("debug_functions");
        debug.add(obj("label", "FG lookup E", "function", M + "routed_erosion"));
        debug.add(obj("label", "FG lookup W", "function", M + "routed_ridges"));
        staged.put(SETTINGS, settings);
        output.putAll(staged);
    }
    /** Surface value near the surface, native value from 64 blocks down, the lookup lerp between. */
    private static JsonObject depthFade(String surface, String deep) {
        return range(M + "belt_depth", -1.0e6, 1.0e-9, surface,
                range(M + "belt_depth", 1 - 1.0e-9, 1.0e6, deep,
                        obj("type", "minecraft:lerp", "alpha", M + "belt_depth", "first", surface, "second", deep)));
    }
    /** The value with the sign of the weirdness (zero counts as positive, as the native variant split). */
    private static JsonObject sign(String ridges, double value) {
        return range(ridges, 0.0, 1.0e6, value, -value);
    }
    private static JsonObject range(Object input, double min, double max, Object in, Object out) {
        return obj("type", "minecraft:range_choice", "input", input, "min_inclusive", min, "max_exclusive", max, "when_in_range", in, "when_out_of_range", out);
    }
    private static void noise(Map<String, JsonElement> out, String name, int octave, int count) {
        // 26.3 noise parameters (as the other landscape noises).
        if (out.putIfAbsent(VanillaAssets.path("noise", L + name), obj("base_octave", octave, "octave_count", count, "base_amplitude", 1.0)) != null)
            throw new IllegalStateException("Massif noise exists: " + name);
    }
    private static void node(Map<String, JsonElement> out, String name, JsonElement value) {
        if (out.putIfAbsent(path(M + name), value) != null) throw new IllegalStateException("Massif node exists: " + name);
    }
    private static JsonObject noiseRef(String name) { return obj("type", "minecraft:noise", "noise", L + name, "xz_scale", 1.0, "y_scale", 0.0); }
    /** Cubic smoothstep of a referenced value between lo and hi. */
    static JsonObject smooth(double lo, double hi, String value) {
        JsonObject t = obj("type", "minecraft:clamp", "input", mul(add(value, -lo), 1 / (hi - lo)), "min", 0.0, "max", 1.0);
        return mul(mul(t, t.deepCopy()), add(3.0, mul(-2.0, t.deepCopy())));
    }
    private static JsonObject spline(String coordinate, double[][] points) {
        JsonArray list = new JsonArray();
        for (double[] p : points) list.add(obj("location", p[0], "value", p[1], "derivative", p[2]));
        return obj("type", "minecraft:spline", "spline", obj("coordinate", coordinate, "points", list));
    }
    public static String path(String id) { return VanillaAssets.path("density_function", id); }
    private static JsonElement e(Object o) { return o instanceof JsonElement j ? j : G.toJsonTree(o); }
    private static JsonObject obj(Object... p) { var o = new JsonObject(); for (int i = 0; i < p.length; i += 2) o.add((String) p[i], e(p[i + 1])); return o; }
    private static JsonObject add(Object a, Object b) { return obj("type", "minecraft:add", "left", a, "right", b); }
    private static JsonObject mul(Object a, Object b) { return obj("type", "minecraft:mul", "left", a, "right", b); }
    private static JsonObject cache(Object a) { return obj("type", "minecraft:cache", "input", a); }
}
