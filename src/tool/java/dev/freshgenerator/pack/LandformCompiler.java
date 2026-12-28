package dev.freshgenerator.pack;

import com.google.gson.*;
import java.util.*;

/** Rare large landforms (user request 26.11): volcanoes, impact craters and rifts ({@link dev.freshgenerator.core.Landforms})
 * applied over the finished dry-land height, before the drainage network: rivers, lakes (calderas, old craters, grabens),
 * climate and materials all see them. The cracks of the rifts (user request 02.12) are cut after the network, into the
 * solid ground of the surface density, where the network's field is dry.
 * <p>Escarpments (user request 26.11, "I did not see big waterfalls"): the drainage model makes a big waterfall only
 * where a river crosses a cliff in the ground (elsewhere a step is capped at 3 + width blocks and the rest runs as
 * riffles). In escarpment regions (a slow mask, ~25% of the land) the ground above a regional contour (Y88-128) is
 * raised by 16-30 blocks, with the sharpest rises on the highest drops: the contour becomes a cliff band - a plateau
 * edge, a cliff belt on a mountain flank, a mesa rim in the desert - and rivers that cross it fall over it. */
public final class LandformCompiler {
    public static final String P = CoherentSurfaceCompiler.PREFIX, L = P + "landscape/";
    public static final String LABEL = "FG landforms";
    public static final Set<String> REPLACED = Set.of(path(L + "dry_floor"), SurfaceOnlyCompiler.SETTINGS);
    private LandformCompiler() { }

    public static void apply(Map<String, JsonElement> output) {
        var staged = new TreeMap<>(Objects.requireNonNull(output));
        String floor = path(L + "dry_floor");
        JsonElement old = Objects.requireNonNull(staged.get(floor), "Dry land must come first").deepCopy();
        if (staged.containsKey(path(L + "pre_landform"))) throw new IllegalStateException("Landforms already present");
        staged.put(path(L + "pre_landform"), old);
        String e = L + "escarpment/";
        for (String[] n : new String[][]{{"mask", "-11"}, {"level", "-10"}, {"drop", "-9"}}) {
            JsonObject noise = new JsonObject();
            noise.addProperty("base_octave", Integer.parseInt(n[1])); noise.addProperty("octave_count", 1); noise.addProperty("base_amplitude", 1.0);
            if (staged.putIfAbsent(VanillaAssets.path("noise", e + n[0]), noise) != null) throw new IllegalStateException("Escarpment noise exists");
        }
        staged.put(path(e + "mask"), cache(mul(spline(noiseRef(e + "mask"), new double[][]{{.15, 0, 0}, {.32, 1, 0}}), L + "land")));
        staged.put(path(e + "level"), cache(add(88.0, mul(40.0, spline(noiseRef(e + "level"), new double[][]{{-.5, 0, 0}, {.5, 1, 0}})))));
        staged.put(path(e + "drop"), cache(add(16.0, mul(14.0, spline(noiseRef(e + "drop"), new double[][]{{-.5, 0, 0}, {.5, 1, 0}})))));
        // Dry country takes a sharp scarp with a talus apron below it (mesas, buttes, cuesta fronts); humid country the
        // same uplift as a smooth rise with no wall (audits 26.11 Opus N-1/KO-01: every hill above the level became a
        // round "cake" ringed by a vertical wall 16-30 blocks high in the forest). Both profiles are monotone in the
        // original height: no closed hollows.
        JsonObject hot = spline(L + "climate/zone_temperature", new double[][]{{ARID_T0, 0, 0}, {ARID_T1, 1, 0}});
        JsonObject dry = add(1.0, mul(-1.0, spline(L + "climate/biome_moisture", new double[][]{{ARID_M0, 0, 0}, {ARID_M1, 1, 0}})));
        staged.put(path(e + "arid"), cache(obj("type", "minecraft:clamp", "min", 0.0, "max", 1.0,
                "input", obj("type", "freshgenerator:lattice", "spacing", 32, "interpolation", "cubic", "input", mul(hot, dry)))));
        JsonObject p = sub(L + "pre_landform", e + "level");
        double b = ESCARP_HALF_BAND;
        JsonObject sharp = spline(p, new double[][]{{-b - 9, 0, 0}, {-b - 5, 0.05, 0.02}, {-b - 2, 0.17, 0.06}, {-b, TALUS, 0.15}, {b, 1, 0}});
        // A low dry scarp crossing one corner of a 4x4 terrain cell produced
        // rectangular shelves with single exposed stone columns at the corners.
        // Round the lip into the existing talus. Keep the high waterfall faces,
        // the foot of the slope and the plateau beyond the lip at their old levels.
        JsonObject rounded = spline(p, new double[][]{{-b - 9, 0, 0}, {-b - 5, .05, .02},
                {-b - 2, .17, .06}, {0, .55, .25}, {2.25, 1, 0}});
        JsonObject low = spline(e + "drop", new double[][]{{17, 1, 0}, {21, 0, 0}});
        JsonObject dryProfile = add(sharp, mul(low, sub(rounded, sharp)));
        // The smooth rise follows the regional contour (the original height on a cubic lattice of 32 blocks), not the
        // shape of each hill: a band of the local height was only ~15 blocks wide on a hill of slope 1.6 and a rise
        // of 28 blocks over it stood as the same ringed "cake" (audit 26.11 Opus N-6, code KO-07: seed 20261126 X6054
        // Z8360). Weathered humid scarps are lower, too.
        JsonObject regional = sub(obj("type", "freshgenerator:lattice", "spacing", 32, "interpolation", "cubic", "input", L + "pre_landform"), e + "level");
        JsonObject gentle = mul(HUMID_DROP, spline(regional, new double[][]{{-SMOOTH_HALF, 0, 0}, {SMOOTH_HALF, 1, 0}}));
        JsonObject profile = add(gentle, mul(e + "arid", sub(dryProfile, gentle)));
        // Taper escarpment uplift smoothly off high alpine summits (iter53 A-1): leaves all Y88..210 cliff bands and
        // plateaus untouched while keeping h + 30*fade strictly monotonic (min slope +0.54) and strictly below Y312.
        staged.put(path(e + "top_fade"), cache(spline(L + "pre_landform", new double[][]{{ESCARP_FADE_LOW, 1, 0}, {ESCARP_FADE_OUT, 0, 0}})));
        JsonObject raised = add(L + "pre_landform", mul(e + "mask", mul(e + "drop", mul(profile, e + "top_fade"))));
        staged.put(path(e + "height"), cache(range(e + "mask", 1.0e-4, 2.0, raised, L + "pre_landform")));
        JsonObject landforms = new JsonObject();
        landforms.addProperty("type", "freshgenerator:landforms");
        landforms.addProperty("height", e + "height");
        // The aridity of the climate at a rift site: a fissure of a dry plateau (user request 02.12).
        landforms.addProperty("arid", e + "arid");
        // The forms of the coasts and the karst (user request 04.12, core/CoastForms): fjords cut in, karst towers, skerries,
        // coral reefs and atolls raised - with the landforms, before the drainage model reads the ground (its sea fills the
        // fjords and the lagoons, its rivers go round the towers).
        JsonObject forms = new JsonObject();
        forms.addProperty("type", "freshgenerator:coast_forms");
        forms.add("height", landforms);
        forms.addProperty("shore", L + "range/shore");
        forms.addProperty("zone", L + "climate/zone_temperature");
        forms.addProperty("moisture", L + "climate/biome_moisture");
        JsonObject wrapped = new JsonObject();
        wrapped.addProperty("type", "minecraft:cache");
        wrapped.add("input", forms);
        staged.put(floor, wrapped);
        // The cracks of the rifts (a fissure, the ends of a gorge; user request 02.12) are narrower than the terrain grid
        // of 4 blocks and the drainage lattice: the solid ground follows the carved ground of the drainage model with the
        // cracks cut into it where the model's dry-bank mask is dry (Landforms.crackGround). HydrologyCompiler rewires the
        // ground read here (coherent/height) to the carved ground, as for the rest of the surface density.
        String densityPath = path(P + "coherent/surface_density");
        if (staged.containsKey(densityPath)) {
            JsonElement density = staged.get(densityPath).deepCopy();
            if (replaceRef(density, P + "coherent/height", fissure(P + "coherent/height")) != 1)
                throw new IllegalStateException("The surface density reads the ground once");
            staged.put(densityPath, density);
        }
        // Ground cover of the landforms first in the surface sequence (passes elsewhere): the floor block and the
        // blocks under it, never under deep water.
        String surfacePath = VanillaAssets.path("material_rule", P + "surface");
        if (staged.containsKey(surfacePath)) {
            JsonObject surface = staged.get(surfacePath).deepCopy().getAsJsonObject();
            JsonArray sequence = surface.getAsJsonArray("sequence");
            JsonArray updated = new JsonArray();
            // Not limited to dry floors: the rule itself passes under water except on seamounts and drowned flanks of
            // volcanic islands.
            updated.add(condition("minecraft:on_floor", rule(true)));
            updated.add(condition("minecraft:under_floor", rule(false)));
            sequence.forEach(updated::add);
            surface.add("sequence", updated);
            staged.put(surfacePath, surface);
        }
        // The floors and walls of the cracks first in the whole material sequence: their floor lies far under the
        // preliminary surface, below which the surface sequence does not run (it passes at once away from the cracks).
        String rootPath = VanillaAssets.path("material_rule", P + "material_root");
        if (staged.containsKey(rootPath)) {
            JsonObject root = staged.get(rootPath).deepCopy().getAsJsonObject();
            JsonArray sequence = root.getAsJsonArray("sequence");
            JsonArray updated = new JsonArray();
            updated.add(cracks());
            sequence.forEach(updated::add);
            root.add("sequence", updated);
            staged.put(rootPath, root);
        }
        JsonObject settings = staged.get(SurfaceOnlyCompiler.SETTINGS).deepCopy().getAsJsonObject();
        JsonObject debug = new JsonObject();
        debug.addProperty("label", LABEL);
        debug.addProperty("function", L + "dry_floor");
        settings.getAsJsonArray("debug_functions").add(debug);
        staged.put(SurfaceOnlyCompiler.SETTINGS, settings);
        output.putAll(staged);
    }
    /** Half of the original height band over which an escarpment rises (blocks). Along a river the original ground
     * falls slowly (0.03-0.2 blocks per block), and a 1.2-block band spread the rise over 6-40 blocks of channel: a
     * ramp of riffles, not a fall (seed 31337, 12 x 12 km: 105 streams crossed escarpments, 12 falls of 12+ blocks).
     * A 0.5-block band keeps the face within the steep-face rule of the drainage model (HydroReach.FACE_*). */
    public static final double ESCARP_HALF_BAND = 0.25;
    /** Share of the drop below the cliff that the talus apron carries (the cliff is the rest). */
    public static final double TALUS = 0.35;
    /** Half of the regional height band of the smooth rise in humid country, and its share of the drop. */
    public static final double SMOOTH_HALF = 20, HUMID_DROP = 0.6;
    /** High-altitude taper for escarpment uplift (iter53 A-1): full escarpments through Y175, monotone taper to zero by
     * Y265 (min d(h + 30*fade)/dh = +0.50) so alpine summits >= Y265 suffer zero negative slope or ceiling push. */
    public static final double ESCARP_FADE_LOW = 175.0, ESCARP_FADE_OUT = 265.0;
    /** Aridity: zone temperature ARID_T0 -> ARID_T1 times dryness of the biome moisture ARID_M0 -> ARID_M1. */
    public static final double ARID_T0 = 0.15, ARID_T1 = 0.35, ARID_M0 = -0.25, ARID_M1 = 0.05;
    private static final Gson G = new Gson();
    private static JsonElement el(Object o) { return o instanceof JsonElement j ? j.deepCopy() : G.toJsonTree(o); }
    private static JsonObject o(Object... p) { var r = new JsonObject(); for (int i = 0; i < p.length; i += 2) r.add((String) p[i], el(p[i + 1])); return r; }
    private static JsonObject add(Object a, Object b) { return o("type", "minecraft:add", "left", a, "right", b); }
    private static JsonObject sub(Object a, Object b) { return o("type", "minecraft:sub", "left", a, "right", b); }
    private static JsonObject mul(Object a, Object b) { return o("type", "minecraft:mul", "left", a, "right", b); }
    private static JsonObject cache(Object a) { return o("type", "minecraft:cache", "input", a); }
    private static JsonObject obj(Object... p) { return o(p); }
    private static JsonObject noiseRef(String id) { return o("type", "minecraft:noise", "noise", id, "xz_scale", 1.0, "y_scale", 0.0); }
    private static JsonObject range(Object input, double min, double max, Object in, Object out) {
        return o("type", "minecraft:range_choice", "input", input, "min_inclusive", min, "max_exclusive", max, "when_in_range", in, "when_out_of_range", out);
    }
    private static JsonObject spline(Object coordinate, double[][] points) {
        JsonArray list = new JsonArray();
        for (double[] p : points) list.add(o("location", p[0], "value", p[1], "derivative", p[2]));
        return o("type", "minecraft:spline", "spline", o("coordinate", coordinate, "points", list));
    }
    private static JsonObject rule(boolean top) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "freshgenerator:landform_surface");
        o.addProperty("height", L + "dry_floor");
        o.addProperty("top", top);
        return o;
    }
    /** The rule of the floors and walls of the cracks (at every depth; it passes at once away from them). It reads the
     * carved ground of the drainage model (HydrologyCompiler.TERRAIN, which that compiler adds later) and its dry-bank
     * mask, as the cut itself does. */
    private static JsonObject cracks() {
        JsonObject o = rule(false);
        o.addProperty("cracks", true);
        o.addProperty("terrain", P + "coherent/terrain");
        o.addProperty("dry_banks", P + "hydrology/dry_banks");
        return o;
    }
    /** The ground with the cracks of the rifts cut in where the drainage field is dry (freshgenerator:landforms, output
     * fissure, over the landform height of this pack). */
    static JsonObject fissure(String terrain) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "freshgenerator:landforms");
        o.addProperty("height", L + "dry_floor");
        o.addProperty("output", "fissure");
        o.addProperty("terrain", terrain);
        o.addProperty("dry_banks", P + "hydrology/dry_banks");
        return o;
    }
    /** Replaces every string reference equal to from in the tree by a copy of to; returns how many. */
    private static int replaceRef(JsonElement e, String from, JsonElement to) {
        int n = 0;
        if (e.isJsonObject()) {
            for (var entry : e.getAsJsonObject().entrySet()) {
                JsonElement v = entry.getValue();
                if (v.isJsonPrimitive() && v.getAsJsonPrimitive().isString() && v.getAsString().equals(from)) { entry.setValue(to.deepCopy()); n++; }
                else n += replaceRef(v, from, to);
            }
        } else if (e.isJsonArray()) {
            JsonArray a = e.getAsJsonArray();
            for (int i = 0; i < a.size(); i++) {
                JsonElement v = a.get(i);
                if (v.isJsonPrimitive() && v.getAsJsonPrimitive().isString() && v.getAsString().equals(from)) { a.set(i, to.deepCopy()); n++; }
                else n += replaceRef(v, from, to);
            }
        }
        return n;
    }
    private static JsonObject condition(String test, JsonObject then) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "minecraft:condition");
        o.addProperty("if_true", test);
        o.add("then_run", then);
        return o;
    }
    public static String path(String id) { return VanillaAssets.path("density_function", id); }
}
