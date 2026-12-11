package dev.freshgenerator.pack;

import com.google.gson.*;
import java.util.*;
import static dev.freshgenerator.core.MountainRanges.*;

/** Mountain ranges of the current world (user requests 26.11 and 02.12), see {@link dev.freshgenerator.core.MountainRanges}.
 * Adds the range uplift to {@code landscape/uplift} and scales the older erosion/ridge mountain uplift by the
 * proximity to a range; the snow massifs of the cold cores keep their height. Historical compilers are unchanged. */
public final class MountainRangeCompiler {
    public static final String P = CoherentSurfaceCompiler.PREFIX, L = P + "landscape/", R = L + "range/";
    public static final String SETTINGS = SurfaceOnlyCompiler.SETTINGS;
    public static final Set<String> REPLACED = Set.of(path(L + "uplift"), SETTINGS);
    /** Noises of the range layer (all under landscape/range/). */
    public static final List<String> NOISES = List.of("direction", "bend", "meander", "axis", "activity", "width", "height",
            "wander", "lean", "peaks", "spurs", "gaps", "warp", "valleys", "valley_bend", "cirques");
    private static final Gson G = new Gson();
    private MountainRangeCompiler() { }

    public static void apply(Map<String, JsonElement> output) {
        var staged = new TreeMap<>(Objects.requireNonNull(output));
        if (staged.containsKey(path(R + "uplift"))) throw new IllegalStateException("Range layer already present");
        JsonObject uplift = Objects.requireNonNull(staged.get(path(L + "uplift")), "Missing uplift").getAsJsonObject();
        // Expected after the snow massifs: cache(add(<erosion/ridge mountains>, mul(140, massif))).
        JsonObject sum = uplift.getAsJsonObject("input");
        if (!"minecraft:cache".equals(uplift.get("type").getAsString()) || !"minecraft:add".equals(sum.get("type").getAsString())
                || !sum.getAsJsonObject("right").get("right").getAsString().equals(L + "massif/massif"))
            throw new IllegalStateException("Unexpected uplift: snow massif layer must come first");
        JsonElement old = sum.get("left").deepCopy(), massif = sum.get("right").deepCopy();

        noise(staged, "direction", DIRECTION_OCTAVE, 1);
        noise(staged, "bend", BEND_OCTAVE, 1);
        noise(staged, "meander", MEANDER_OCTAVE, 1);
        noise(staged, "axis", AXIS_OCTAVE, AXIS_OCTAVES);
        noise(staged, "activity", ACTIVITY_OCTAVE, 1);
        noise(staged, "width", WIDTH_OCTAVE, 1);
        noise(staged, "height", HEIGHT_OCTAVE, 1);
        noise(staged, "peaks", PEAK_OCTAVE, 2);
        noise(staged, "wander", WANDER_OCTAVE, 2);
        noise(staged, "lean", LEAN_OCTAVE, 1);
        noise(staged, "spurs", SPUR_OCTAVE, SPUR_OCTAVES);
        noise(staged, "gaps", GAP_OCTAVE, 1);
        noise(staged, "warp", WARP_OCTAVE, 2);
        noise(staged, "valleys", VALLEY_OCTAVE, 2);
        noise(staged, "valley_bend", VALLEY_OCTAVE, 1);
        noise(staged, "cirques", VALLEY_OCTAVE, 1);

        // Exact block coordinates: a clamped gradient is exact from its start (0) outwards, one per side of each axis;
        // its values are limited to +-10^6, so it gives the coordinate / COORDINATE_SCALE (a power of two: exact).
        String x = node(staged, "x", mul(COORDINATE_SCALE, add(coordinate("x", COORDINATE_LIMIT), coordinate("x", -COORDINATE_LIMIT))));
        String z = node(staged, "z", mul(COORDINATE_SCALE, add(coordinate("z", COORDINATE_LIMIT), coordinate("z", -COORDINATE_LIMIT))));
        // Strike of the world: two values of one noise at fixed points, normalised (a function of the seed only).
        String a = node(staged, "direction_a", cache(fixedNoise("direction", DIRECTION_A)));
        String b = node(staged, "direction_b", cache(fixedNoise("direction", DIRECTION_B)));
        String norm = node(staged, "direction_norm", cache(unary("sqrt", add(add(mul(a, a), mul(b, b)), 1e-12))));
        String cos = node(staged, "strike_cos", cache(div(a, norm)));
        String sin = node(staged, "strike_sin", cache(div(b, norm)));
        // Across strike (u, normal to the ranges) and along strike (v), in blocks.
        String u = node(staged, "across", cache(add(mul(cos, x), mul(sin, z))));
        String v = node(staged, "along", cache(sub(mul(cos, z), mul(sin, x))));
        // Phase f = u + bend + meander at the point and at the four finite-difference neighbours (x +- d, z +- d).
        double d = GRADIENT_STEP;
        String f = node(staged, "phase", cache(phase(u, v)));
        String fxp = node(staged, "phase_x_plus", cache(phase(add(u, mul(d, cos)), sub(v, mul(d, sin)))));
        String fxm = node(staged, "phase_x_minus", cache(phase(sub(u, mul(d, cos)), add(v, mul(d, sin)))));
        String fzp = node(staged, "phase_z_plus", cache(phase(add(u, mul(d, sin)), add(v, mul(d, cos)))));
        String fzm = node(staged, "phase_z_minus", cache(phase(sub(u, mul(d, sin)), sub(v, mul(d, cos)))));
        // Axes: the integer level lines of the stripe phase s(f) - level lines of f, open curves, at least
        // AXIS_SPACING / (1 + stripeSlopeMargin()) apart in f. Distance |s - round(s)| / |grad s| in blocks.
        String s0 = node(staged, "stripe", cache(stripe(f)));
        String gx = node(staged, "stripe_gradient_x", cache(div(sub(stripe(fxp), stripe(fxm)), 2 * d)));
        String gz = node(staged, "stripe_gradient_z", cache(div(sub(stripe(fzp), stripe(fzm)), 2 * d)));
        String grad = node(staged, "stripe_gradient", cache(max(unary("sqrt", add(mul(gx, gx), mul(gz, gz))), 1e-9)));
        String index = node(staged, "stripe_index", cache(obj("type", "minecraft:round", "input", s0, "multiple", 1.0)));
        String offset = node(staged, "stripe_offset", cache(unary("abs", sub(s0, index))));
        // The open valley: nothing of a range reaches the midline between two axes, where the row of its noises changes.
        String valley = node(staged, "valley", cache(spline(offset, new double[][]{{VALLEY_FULL, 1, 0}, {VALLEY_OUT, 0, 0}})));
        // Every range reads its own row of the along-strike noises: the same value over its whole cross section.
        String row = node(staged, "row", cache(mul(RANGE_ROW, index)));
        String act = node(staged, "activity", cache(spline(rowNoise("activity", row, v, ACTIVITY_ALONG),
                new double[][]{{ACTIVITY_IN, 0, 0}, {ACTIVITY_FULL, 1, 0}})));
        // Signed distance to the crest (blocks): to the axis, plus the wander of the crest line.
        String side = node(staged, "axis_offset", cache(add(div(sub(s0, index), grad), mul(WANDER, rowNoise("wander", row, v, 1)))));
        String dMain = node(staged, "axis_distance", cache(unary("abs", side)));
        String lean = node(staged, "lean", cache(rowNoise("lean", row, v, LEAN_ALONG)));
        String width = node(staged, "half_width", cache(mul(mul(add(WIDTH_BASE, mul(WIDTH_SPREAD, spline(rowNoise("width", row, v, WIDTH_ALONG),
                new double[][]{{-.5, 0, 0}, {.5, 1, 0}}))), add(TAPER, mul(1 - TAPER, act))),
                add(1.0, mul(LEAN, mul(lean, obj("type", "minecraft:clamp", "min", -1.0, "max", 1.0, "input", mul(1 / LEAN_STEP, side))))))));
        String uMain = node(staged, "main_u", cache(mul(div(dMain, width), add(1.0, mul(SPUR_WARP, noiseRef("spurs"))))));
        String crest = node(staged, "crest", cache(spline(uMain, PROFILE)));
        // Summits, passes and water gaps follow a winding, leaning along-strike coordinate: valleys down both flanks.
        String warped = node(staged, "along_warped", cache(add(add(v, mul(ALONG_WARP, noiseRef("warp"))), mul(TILT, mul(side, lean)))));
        String height = node(staged, "crest_height", cache(mul(add(HEIGHT_BASE, mul(HEIGHT_SPREAD, spline(rowNoise("height", row, v, HEIGHT_ALONG),
                new double[][]{{-.5, 0, 0}, {.5, 1, 0}}))), add(PEAK_LOW, mul(PEAK_SPREAD, spline(rowNoise("peaks", row, warped, 1),
                new double[][]{{-.6, 0, 0}, {.6, 1, 0}}))))));
        // Water gaps: rare, and more frequent where the range stands on a native lowland, whose drainage it dams.
        String regional = node(staged, "regional_height", cache(lattice(L + "native_height", LOWLAND_LATTICE, LOWLAND_BLUR)));
        String lowland = node(staged, "lowland", cache(spline(regional, new double[][]{{LOWLAND_FULL, 1, 0}, {LOWLAND_OUT, 0, 0}})));
        String gaps = node(staged, "gaps", cache(spline(sub(rowNoise("gaps", row, warped, GAP_ALONG), mul(GAP_LOWLAND, lowland)),
                new double[][]{{GAP_FULL, 0, 0}, {GAP_OUT, 1, 0}})));
        // The share of sea in the region ends the range.
        String seaPoint = node(staged, "sea_point", cache(spline(P + "continents", new double[][]{{SEA_FULL, 1, 0}, {SEA_NONE, 0, 0}})));
        String sea = node(staged, "sea", cache(lattice(seaPoint, COAST_LATTICE, COAST_BLUR)));
        String land = node(staged, "land", cache(spline(sea, new double[][]{{SEA_IN, 1, 0}, {SEA_OUT, 0, 0}})));
        // And it rises from the shore no steeper than SHORE_SLOPE.
        JsonObject shore = lattice(P + "continents", SHORE_LATTICE, SHORE_BLUR);
        shore.addProperty("level", SHORE_LEVEL);
        String shoreLimit = node(staged, "shore_limit", cache(max(0.0, mul(SHORE_SLOPE, add(add(node(staged, "shore", cache(shore)), mul(SHORE_WARP, noiseRef("spurs"))), -SHORE_GAP)))));
        String presence = node(staged, "presence", cache(mul(mul(act, gaps), valley)));
        // The character of the range by its climate (MountainRanges: user request 03.12). Weights on a coarse bilinear lattice
        // of the zone temperature, the regional moisture and the absolute crest height: glacial, then arid or humid.
        String zoneT = L + "climate/zone_temperature", moisture = L + "climate/biome_moisture";
        String glacial = node(staged, "climate_glacial", cache(climateLattice(sub(1.0, mul(
                sub(1.0, spline(zoneT, new double[][]{{COLD_FULL, 1, 0}, {COLD_IN, 0, 0}})),
                sub(1.0, mul(spline(add(regional, height), new double[][]{{GLACIAL_IN, 0, 0}, {GLACIAL_FULL, 1, 0}}),
                        spline(zoneT, new double[][]{{WARM_IN, 1, 0}, {WARM_FULL, 0, 0}}))))))));
        String arid = node(staged, "climate_arid", cache(mul(climateLattice(mul(spline(moisture, new double[][]{{DRY_FULL, 1, 0}, {DRY_OUT, 0, 0}}),
                spline(zoneT, new double[][]{{DRY_T_IN, 0, 0}, {DRY_T_FULL, 1, 0}}))), sub(1.0, glacial))));
        String humid = node(staged, "climate_humid", cache(mul(climateLattice(mul(mul(spline(zoneT, new double[][]{{WARM_IN, 0, 0}, {WARM_FULL, 1, 0}}),
                spline(moisture, new double[][]{{HUMID_IN, 0, 0}, {HUMID_FULL, 1, 0}})), spline(zoneT, HUMID_DESERT))), sub(1.0, glacial))));
        // An arid range is a steep front over a long pediment: its envelope blends towards PROFILE_ARID.
        String crestC = node(staged, "crest_climate", cache(add(crest, mul(arid, sub(spline(uMain, PROFILE_ARID), crest)))));
        // The thin apron of a range on a lowland is cut off: a block or two across a flat plain dams its drainage.
        // The crest bends over below the world top (MountainRanges.CREST_KNEE).
        String crestTop = node(staged, "crest_height_capped", cache(sub(spline(add(regional, height), CREST_KNEE), regional)));
        String whole = node(staged, "uplift_whole", cache(min(mul(mul(land, presence), mul(crestTop, crestC)), shoreLimit)));
        String raw = node(staged, "uplift_raw", max(0.0, sub(whole, mul(mul(LOWLAND_TRIM, lowland),
                spline(whole, new double[][]{{LOWLAND_TRIM, 1, 0}, {LOWLAND_TRIM_OUT, 0, 0}})))));
        String near = node(staged, "near_raw", mul(presence, spline(uMain, new double[][]{{NEAR_FULL, 1, 0}, {NEAR_OUT, 0, 0}})));
        String shape = node(staged, "shape", cache(max(0.0, obj("type", "freshgenerator:lattice", "spacing", LATTICE, "interpolation", "cubic", "input", raw))));
        String rangeUplift = node(staged, "uplift", cache(shape));
        String rangeNear = node(staged, "near", cache(obj("type", "minecraft:clamp", "min", 0.0, "max", 1.0,
                "input", obj("type", "freshgenerator:lattice", "spacing", LATTICE, "interpolation", "cubic", "input", near))));
        // Older erosion/ridge mountains: full near a range, OLD_FLOOR away from one.
        String scaled = node(staged, "old_scaled", cache(mul(old, add(OLD_FLOOR, mul(1 - OLD_FLOOR, rangeNear)))));
        // Dissection (MountainRanges): valleys down the flanks, read per point from smooth lattice inputs - the signed
        // distance from the crest in half-widths and the winding along-strike coordinate - so their V and U shapes stay
        // sharp while every noise of the range is evaluated on the lattice only.
        String across = node(staged, "dissect_across", cache(obj("type", "freshgenerator:lattice", "spacing", LATTICE, "interpolation", "cubic",
                "input", div(side, width))));
        String along = node(staged, "dissect_along", cache(obj("type", "freshgenerator:lattice", "spacing", LATTICE, "interpolation", "cubic",
                "input", add(add(warped, mul(VALLEY_SHIFT, rowNoise("valleys", row, warped, VALLEY_ALONG))),
                        mul(VALLEY_BEND, strikeNoise("valley_bend", side, warped, BEND_ACROSS_STRETCH, BEND_ALONG_STRETCH))))));
        String ux = node(staged, "dissect_u", cache(unary("abs", across)));
        // The flanks are shifted by a quarter spacing, set within a few blocks of the crest (where no valley has its head
        // yet): the valleys of the two sides do not meet head to head.
        String shifted = node(staged, "dissect_shifted", cache(add(along, obj("type", "minecraft:clamp", "min", -FLANK_SHIFT, "max", FLANK_SHIFT,
                "input", mul(FLANK_SHIFT * 12, across)))));
        String temperate = node(staged, "climate_temperate", cache(sub(sub(sub(1.0, glacial), arid), humid)));
        // Cirques and troughs are deeper on the shaded side (MountainRanges.ASPECT): the flank whose slope faces north.
        String shade = node(staged, "dissect_shade", cache(add(1 - ASPECT, mul(ASPECT, add(.5, mul(.5, mul(-1.0,
                mul(obj("type", "minecraft:clamp", "min", -1.0, "max", 1.0, "input", mul(12.0, across)), sin))))))));
        JsonObject dValley = distance(shifted, SPACING), dTrib = distance(shifted, SPACING / 2), dTrough = distance(shifted, SPACING * 2);
        // Depth (share of the uplift on the axis) and cross shape of each network, by climate.
        JsonObject mainDepth = add(add(mul(mul(temperate, TEMPERATE_DEPTH), spline(ux, HEAD)), mul(mul(humid, HUMID_DEPTH), spline(ux, HEAD_HUMID))),
                mul(mul(arid, ARID_DEPTH), spline(ux, HEAD)));
        JsonObject mainShape = add(add(mul(temperate, spline(dValley, SHAPE_TEMPERATE)), mul(humid, spline(dValley, SHAPE_HUMID))),
                mul(arid, spline(dValley, SHAPE_ARID)));
        JsonObject tribDepth = add(add(mul(mul(temperate, TEMPERATE_TRIB), spline(ux, HEAD_TRIB)), mul(mul(humid, HUMID_TRIB), spline(ux, HEAD_HUMID))),
                mul(mul(arid, ARID_TRIB), spline(ux, HEAD_TRIB)));
        JsonObject tribShape = add(add(mul(temperate, spline(dTrib, SHAPE_TEMPERATE)), mul(humid, spline(dTrib, SHAPE_HUMID))),
                mul(arid, spline(dTrib, SHAPE_ARID)));
        String cirqueShift = node(staged, "dissect_cirque_shift", cache(obj("type", "freshgenerator:lattice", "spacing", LATTICE, "interpolation", "cubic",
                "input", mul(CIRQUE_JITTER, rowNoise("cirques", row, warped, CIRQUE_ALONG)))));
        JsonObject troughDepth = mul(mul(glacial, GLACIAL_DEPTH), mul(shade, spline(add(ux, cirqueShift), HEAD_GLACIAL)));
        // The riegel under the cirque, in blocks (MountainRanges.RIEGEL).
        JsonObject riegel = mul(mul(glacial, RIEGEL), mul(shade, spline(add(ux, cirqueShift), RIEGEL_HEAD)));
        JsonObject troughShape = spline(dTrough, SHAPE_GLACIAL);
        // A valley floor falls steadily: the regional native ground plus the uplift less its depth. Whatever stands above that
        // floor on the valley axis - the range, the older mountains, a knob of the native ground under the range - is cut
        // through, as antecedent rivers cut what rises across them (second and third forms, 03.12: valleys cut by a share of
        // the range alone ran into native knobs of up to 30 blocks that the range had buried - lakes along the valleys, +22%
        // of the lake area of a range window). Where the uplift is small (the foot) the cut fades out.
        String knobs = node(staged, "dissect_knobs", cache(add(sub(L + "native_height", regional), scaled)));
        JsonObject fade = spline(rangeUplift, new double[][]{{CUT_FADE_OUT, 0, 0}, {CUT_FADE_FULL, 1, 0}});
        JsonObject share = max(max(valleyCut(knobs, rangeUplift, mainDepth, mainShape), valleyCut(knobs, rangeUplift, tribDepth, tribShape)),
                valleyCut(knobs, rangeUplift, troughDepth, troughShape, riegel));
        // Off the ranges nothing of the dissection is evaluated (range_choice on the uplift): computed everywhere it cost a
        // plain 24% of its generation time (bench 03.12, seed 8675309).
        String lowering = node(staged, "dissection", cache(obj("type", "minecraft:range_choice", "input", rangeUplift,
                "min_inclusive", -1.0e6, "max_exclusive", CUT_FADE_OUT, "when_in_range", 0.0, "when_out_of_range", mul(fade, share))));
        // Combine older mountains, mountain range and snow massif without raw linear double-stacking (iter53 A-1 & R2-3):
        // exact identity when only one layer is non-zero, max + 0.35*min where layers overlap (prevents giant+range or
        // massif+range piles from slamming into the world ceiling as flat Y304-306 tabletops), then bent by TOP_KNEE.
        String native_ = L + "native_height";
        String rangeAndOld = node(staged, "combined", cache(add(max(scaled, rangeUplift), mul(0.35, min(scaled, rangeUplift)))));
        JsonObject combinedAll = add(max(massif, rangeAndOld), mul(0.35, min(massif.deepCopy(), rangeAndOld)));
        staged.put(path(L + "uplift"), cache(sub(sub(spline(add(native_, combinedAll), TOP_KNEE), native_), lowering)));

        JsonObject settings = staged.get(SETTINGS).deepCopy().getAsJsonObject();
        settings.getAsJsonArray("debug_functions").add(obj("label", "FG range uplift", "function", rangeUplift));
        settings.getAsJsonArray("debug_functions").add(obj("label", "FG range near", "function", rangeNear));
        settings.getAsJsonArray("debug_functions").add(obj("label", "FG range dissection", "function", lowering));
        staged.put(SETTINGS, settings);
        output.putAll(staged);
    }

    /** f = u + BEND n_bend(u / BEND_ACROSS, v / BEND_ALONG) + MEANDER n_meander(...). */
    private static JsonObject phase(Object u, Object v) {
        return add(add(u, mul(BEND, strikeNoise("bend", u, v, BEND_ACROSS, BEND_ALONG))),
                mul(MEANDER, strikeNoise("meander", u, v, MEANDER_ACROSS, MEANDER_ALONG)));
    }
    /** The stripe phase s = f / AXIS_SPACING + AXIS_SHIFT + AXIS_MODULATION n(f / AXIS_STRETCH): a function of the phase
     * alone (one row of the axis noise), growing with f; its integers are the range axes. */
    private static JsonObject stripe(Object f) {
        return add(add(mul(1 / AXIS_SPACING, f), AXIS_SHIFT), mul(AXIS_MODULATION, shiftedNoise("axis", mul(1 / AXIS_STRETCH, f), 0.0)));
    }
    /** A noise on the row of a range: a function of the along-strike coordinate (stretched by {@code along}). */
    private static JsonObject rowNoise(String name, Object row, Object v, double along) {
        return shiftedNoise(name, row, along == 1 ? v : mul(1 / along, v));
    }
    /** A noise in strike coordinates: stretched by {@code across} across strike and {@code along} along it. */
    private static JsonObject strikeNoise(String name, Object across, Object along, double stretchAcross, double stretchAlong) {
        return shiftedNoise(name, mul(1 / stretchAcross, across), mul(1 / stretchAlong, along));
    }
    /** A noise read at (shiftX, 0, shiftZ) of its own space, independent of the block position. */
    private static JsonObject shiftedNoise(String name, Object shiftX, Object shiftZ) {
        JsonObject o = obj("type", "minecraft:noise", "noise", R + name, "xz_scale", 0.0, "y_scale", 0.0);
        o.add("shift_x", e(shiftX));
        o.add("shift_z", e(shiftZ));
        return o;
    }
    private static JsonObject fixedNoise(String name, double[] at) { return shiftedNoise(name, at[0], at[1]); }
    /** The block coordinate / COORDINATE_SCALE on one side of the origin: 0 at the origin, exact (float) out to +-limit,
     * clamped beyond. */
    private static JsonObject coordinate(String axis, int limit) {
        return obj("type", "minecraft:gradient", "axis", axis, "from_coordinate", 0, "to_coordinate", limit,
                "from_value", 0.0, "to_value", (double) limit / COORDINATE_SCALE);
    }

    private static void noise(Map<String, JsonElement> out, String name, int octave, int count) {
        if (out.putIfAbsent(VanillaAssets.path("noise", R + name), obj("base_octave", octave, "octave_count", count, "base_amplitude", 1.0)) != null)
            throw new IllegalStateException("Range noise exists: " + name);
    }
    private static String node(Map<String, JsonElement> out, String name, JsonElement value) {
        if (out.putIfAbsent(path(R + name), value) != null) throw new IllegalStateException("Range node exists: " + name);
        return R + name;
    }
    /** A climate weight read from a coarse bilinear lattice (stays within the node values: no overshoot past 0..1). */
    private static JsonObject climateLattice(Object input) {
        return obj("type", "freshgenerator:lattice", "spacing", CLIMATE_LATTICE, "blur", CLIMATE_BLUR, "input", input);
    }
    /** The cut of one valley network at a point: its cross shape times what stands above the floor of its valleys (the
     * knobs above the regional ground plus depth x uplift), the knob part weighted in with the depth (no cut of the crest
     * above the valley heads). */
    private static JsonObject valleyCut(String knobs, String uplift, JsonObject depth, JsonObject shape) {
        JsonObject inValley = obj("type", "minecraft:clamp", "min", 0.0, "max", 1.0, "input", mul(1 / CUT_HEAD, depth));
        JsonObject excess = max(0.0, add(mul(inValley, knobs), mul(depth, uplift)));
        return mul(shape, excess);
    }
    /** The same, less a step in blocks (the riegel of a glacial trough). */
    private static JsonObject valleyCut(String knobs, String uplift, JsonObject depth, JsonObject shape, JsonObject step) {
        JsonObject inValley = obj("type", "minecraft:clamp", "min", 0.0, "max", 1.0, "input", mul(1 / CUT_HEAD, depth));
        JsonObject excess = max(0.0, sub(add(mul(inValley, knobs), mul(depth, uplift)), step));
        return mul(shape, excess);
    }
    /** Distance to the nearest valley axis of a network (axes every spacing blocks of the along coordinate): 0 on the
     * axis, 1 on the spur midway to the next one. */
    private static JsonObject distance(String along, double spacing) {
        JsonObject t = mul(1.0 / spacing, along);
        return mul(2.0, unary("abs", sub(t, obj("type", "minecraft:round", "input", t, "multiple", 1.0))));
    }
    /** A field read from a lattice of nodes averaged over a square of (2 blur + 1) nodes (smooth, regional). */
    private static JsonObject lattice(String input, int spacing, int blur) {
        return obj("type", "freshgenerator:lattice", "spacing", spacing, "interpolation", "cubic", "blur", blur, "input", input);
    }
    private static JsonObject noiseRef(String name) {
        return obj("type", "minecraft:noise", "noise", R + name, "xz_scale", 1.0, "y_scale", 0.0);
    }
    static JsonObject spline(Object coordinate, double[][] points) {
        JsonArray list = new JsonArray();
        for (double[] p : points) list.add(obj("location", p[0], "value", p[1], "derivative", p[2]));
        return obj("type", "minecraft:spline", "spline", obj("coordinate", e(coordinate), "points", list));
    }
    public static String path(String id) { return VanillaAssets.path("density_function", id); }
    private static JsonElement e(Object o) { return o instanceof JsonElement j ? j.deepCopy() : G.toJsonTree(o); }
    static JsonObject obj(Object... p) { var o = new JsonObject(); for (int i = 0; i < p.length; i += 2) o.add((String) p[i], e(p[i + 1])); return o; }
    private static JsonObject unary(String type, Object a) { return obj("type", "minecraft:" + type, "input", a); }
    private static JsonObject add(Object a, Object b) { return obj("type", "minecraft:add", "left", a, "right", b); }
    private static JsonObject sub(Object a, Object b) { return obj("type", "minecraft:sub", "left", a, "right", b); }
    private static JsonObject mul(Object a, Object b) { return obj("type", "minecraft:mul", "left", a, "right", b); }
    private static JsonObject div(Object a, Object b) { return obj("type", "minecraft:div", "left", a, "right", b); }
    private static JsonObject min(Object a, Object b) { return obj("type", "minecraft:min", "left", a, "right", b); }
    private static JsonObject max(Object a, Object b) { return obj("type", "minecraft:max", "left", a, "right", b); }
    private static JsonObject cache(Object a) { return obj("type", "minecraft:cache", "input", a); }
}
