package dev.freshgenerator.pack;

import com.google.gson.*;
import java.util.*;
import static dev.freshgenerator.core.ReliefShape.*;

/** Height distribution of the land (user request 28.11), see {@link dev.freshgenerator.core.ReliefShape}: the soft
 * ceiling ({@code landscape/height_excess}, {@code landscape/height_limited}) reads the remapped raw height
 * {@code landscape/relief_shape} instead of {@code landscape/height_raw}. Historical compilers are unchanged. */
public final class ReliefShapeCompiler {
    public static final String P = CoherentSurfaceCompiler.PREFIX, L = P + "landscape/", SHAPE = L + "relief_shape";
    public static final Set<String> REWIRED = Set.of(path(L + "height_excess"), path(L + "height_limited"));
    private ReliefShapeCompiler() { }

    public static void apply(Map<String, JsonElement> output) {
        var staged = new TreeMap<>(Objects.requireNonNull(output));
        if (staged.containsKey(path(SHAPE))) throw new IllegalStateException("Relief shape already present");
        for (String p : REWIRED) Objects.requireNonNull(staged.get(p), "Missing " + p);
        JsonArray points = new JsonArray();
        for (double[] p : POINTS) {
            JsonObject o = new JsonObject();
            o.addProperty("location", p[0]); o.addProperty("value", p[1]); o.addProperty("derivative", p[2]);
            points.add(o);
        }
        JsonObject spline = new JsonObject();
        spline.addProperty("coordinate", L + "height_raw");
        spline.add("points", points);
        JsonObject shape = new JsonObject();
        shape.addProperty("type", "minecraft:spline");
        shape.add("spline", spline);
        // Range belts keep their backbone: shape + keep x max(0, raw - shape) (ReliefShape.apply(h, uplift)).
        String range = L + "range/uplift";
        Objects.requireNonNull(staged.get(path(range)), "Missing " + range + " (MountainRangeCompiler runs first)");
        staged.put(path(SHAPE + "_base"), cacheOf(shape));
        JsonObject t = new JsonObject();
        t.addProperty("type", "minecraft:clamp");
        t.add("input", bin("mul", bin("sub", new JsonPrimitive(range), new JsonPrimitive(RANGE_KEEP_LOW)), new JsonPrimitive(1 / (RANGE_KEEP_FULL - RANGE_KEEP_LOW))));
        t.addProperty("min", 0.0); t.addProperty("max", 1.0);
        staged.put(path(SHAPE + "_range_t"), cacheOf(t));
        String rt = SHAPE + "_range_t";
        JsonElement keep = bin("mul", bin("mul", new JsonPrimitive(rt), new JsonPrimitive(rt)), bin("sub", new JsonPrimitive(3.0), bin("mul", new JsonPrimitive(2.0), new JsonPrimitive(rt))));
        JsonElement lowered = bin("max", bin("sub", new JsonPrimitive(L + "height_raw"), new JsonPrimitive(SHAPE + "_base")), new JsonPrimitive(0.0));
        staged.put(path(SHAPE), cacheOf(bin("add", new JsonPrimitive(SHAPE + "_base"), bin("mul", keep, lowered))));
        // Current-world soft ceiling (iter53 A-1 & R2-3): safety-only hyperbolic cap starting at CEILING_KNEE (302) with
        // CEILING_ROOM (11 -> strict asymptote < Y313), so real peaks up to Y302 keep full single-stage TOP_KNEE relief
        // with zero double-flattening while extreme piles keep headroom below Y319.
        staged.put(path(L + "height_excess"), cacheOf(bin("max", bin("sub", new JsonPrimitive(SHAPE), new JsonPrimitive(CEILING_KNEE)), new JsonPrimitive(0.0))));
        // Preserve the shelf and the upper envelope. Match value and slope at the
        // deep-water knee and approach the limit without creating a flat abyss.
        JsonElement depth = bin("max", new JsonPrimitive(0.0),
                bin("sub", new JsonPrimitive(FLOOR_KNEE), new JsonPrimitive(SHAPE)));
        JsonElement bottom = bin("sub", bin("max", new JsonPrimitive(FLOOR_KNEE),
                bin("min", new JsonPrimitive(SHAPE), new JsonPrimitive(CEILING_KNEE))),
                bin("mul", new JsonPrimitive(FLOOR_ROOM),
                        bin("div", depth, bin("add", new JsonPrimitive(FLOOR_ROOM), depth))));
        staged.put(path(L + "height_limited"), cacheOf(bin("add", bottom,
                bin("mul", new JsonPrimitive(CEILING_ROOM),
                        bin("div", new JsonPrimitive(L + "height_excess"),
                                bin("add", new JsonPrimitive(CEILING_ROOM), new JsonPrimitive(L + "height_excess")))))));
        output.putAll(staged);
    }
    /** Current-world upper envelope knee and headroom above it (strict ceiling = CEILING_KNEE + CEILING_ROOM = 313). */
    public static final double FLOOR_KNEE = -38.0, FLOOR_ROOM = 34.0;
    public static final double CEILING_KNEE = 302.0, CEILING_ROOM = 11.0;

    private static JsonObject cacheOf(JsonElement input) {
        JsonObject c = new JsonObject(); c.addProperty("type", "minecraft:cache"); c.add("input", input); return c;
    }
    private static JsonObject bin(String op, JsonElement a, JsonElement b) {
        JsonObject o = new JsonObject(); o.addProperty("type", "minecraft:" + op); o.add("left", a); o.add("right", b); return o;
    }
    /** Deep copy with every string equal to {@code from} replaced by {@code to}. */
    static JsonElement rename(JsonElement e, String from, String to) {
        if (e.isJsonPrimitive()) return e.getAsJsonPrimitive().isString() && e.getAsString().equals(from) ? new JsonPrimitive(to) : e.deepCopy();
        if (e.isJsonArray()) { JsonArray a = new JsonArray(); for (JsonElement c : e.getAsJsonArray()) a.add(rename(c, from, to)); return a; }
        if (e.isJsonObject()) { JsonObject o = new JsonObject(); for (var m : e.getAsJsonObject().entrySet()) o.add(m.getKey(), rename(m.getValue(), from, to)); return o; }
        return e.deepCopy();
    }
    public static String path(String id) { return VanillaAssets.path("density_function", id); }
}
