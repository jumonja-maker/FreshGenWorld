package dev.freshgenerator.pack;

import com.google.gson.*;
import java.util.*;

/** Snow lands (user request 28.11: "the snow biome became flat - bring back the mountains, the ridges, the ice spike
 * fields and a wide spread of heights").
 * <p>Measured before the change on the user's world (seed -7619043456018333048, 32 km window, step 128): the snowy biomes
 * cover 11.5% of the land, 40% of them snowy plains at a median Y90 with half the roughness of the other snow land
 * (5.0 against 7.8 blocks per 32); ice spikes 0.9% of the snowy land. Two causes:
 * <ul>
 * <li><b>Relief.</b> The snow massif ({@link SnowMassifCompiler}) rose only from zone temperature -0.50 and reached
 * a quarter of its height at about -0.62; the snowy plains lie at -0.46...-0.55, at the edge of the frozen belt, and
 * stayed flat. The massif now starts at the frozen line ({@link #EDGE}) and climbs faster ({@link #INTERIOR}): hills
 * and ridges along the frozen edge, mountains inside. Its form is unchanged - crests on the folded ridge field with
 * the native river corridors kept free, no closed hollows of its own.</li>
 * <li><b>Ice spikes.</b> The native table puts ice spikes into the frozen column at humidity below -0.35 where the
 * weirdness is positive; the selection humidity of the snowy plains was -0.13...+0.09. Polar lowlands are cold
 * deserts: in the frozen core ({@link #COLD_FULL}) the dry part of the selection humidity (below {@link #DRY_TOP}) is
 * lowered by {@link #DRY_SHIFT}; the moist part (snowy taiga) is untouched. The shift is a monotonic function of the
 * humidity (no reordering of the rows).</li>
 * </ul> */
public final class SnowLandsCompiler {
    public static final String P = CoherentSurfaceCompiler.PREFIX, L = P + "landscape/", M = L + "massif/", C = L + "climate/";
    /** Zone temperature where the massif starts. The snowy lowlands of the user's world lie at zone T -0.44...-0.53
     * (10th-90th percentile; the surface is colder by the altitude cooling and the dither), so the massif starts just
     * outside the frozen line of the table (-0.45). */
    public static final double EDGE = -.435;
    /** Massif interior over the zone temperature {zone T, interior, derivative}: 0.3 at -0.48 (hills and ridges of
     * 10-50 blocks by the crest form), 0.42 at -0.50, 0.62 at -0.60, full at the old core -0.85. Monotonic. */
    public static final double[][] INTERIOR = {{-.85, 1, 0}, {-.60, .62, -1.6}, {-.50, .42, -2.4}, {EDGE, 0, 0}};
    /** Frozen core for the dry shift: surface temperature where it starts and where it is full - beyond the band of the
     * boreal fringe floor (-0.47...-0.452), which keeps the snowy taiga at the frozen edge. */
    public static final double COLD_OUT = -.47, COLD_FULL = -.50;
    /** Humidity below which the shift is full and from which it is zero: the snowy taiga column of the table starts at
     * +0.1 and is untouched. */
    public static final double DRY_FULL = -.04, DRY_TOP = .10;
    /** Shift of the dry selection humidity in the frozen core. */
    public static final double DRY_SHIFT = .32;
    public static final Set<String> REWIRED = Set.of(path(M + "interior"), path(M + "massif"), path(C + "frozen_moisture"));
    private static final Gson G = new Gson();
    private SnowLandsCompiler() { }

    public static void apply(Map<String, JsonElement> output) {
        var staged = new TreeMap<>(Objects.requireNonNull(output));
        if (staged.containsKey(path(C + "frozen_moisture_base"))) throw new IllegalStateException("Snow lands already present");
        for (String p : REWIRED) Objects.requireNonNull(staged.get(p), "Missing " + p);
        // Massif from the frozen line.
        staged.put(path(M + "interior"), cache(spline(L + "climate/zone_temperature", INTERIOR)));
        JsonObject massif = staged.get(path(M + "massif")).deepCopy().getAsJsonObject();
        JsonObject choice = massif.getAsJsonObject("input");
        if (!"minecraft:range_choice".equals(choice.get("type").getAsString())) throw new IllegalStateException("Unexpected massif");
        choice.addProperty("max_exclusive", EDGE);
        staged.put(path(M + "massif"), massif);
        // Dry frozen core: the selection humidity below DRY_TOP goes down by up to DRY_SHIFT.
        staged.put(path(C + "frozen_moisture_base"), staged.get(path(C + "frozen_moisture")).deepCopy());
        String base = C + "frozen_moisture_base";
        JsonObject cold = spline(C + "surface_temperature", new double[][]{{COLD_FULL, 1, 0}, {COLD_OUT, 0, 0}});
        JsonObject dry = spline(base, new double[][]{{DRY_FULL, 1, 0}, {DRY_TOP, 0, 0}});
        staged.put(path(C + "frozen_moisture"), cache(obj("type", "minecraft:add", "left", base,
                "right", obj("type", "minecraft:mul", "left", -DRY_SHIFT, "right", obj("type", "minecraft:mul", "left", cold, "right", dry)))));
        output.putAll(staged);
    }

    static JsonObject spline(String coordinate, double[][] points) {
        JsonArray list = new JsonArray();
        for (double[] p : points) list.add(obj("location", p[0], "value", p[1], "derivative", p[2]));
        return obj("type", "minecraft:spline", "spline", obj("coordinate", coordinate, "points", list));
    }
    public static String path(String id) { return VanillaAssets.path("density_function", id); }
    private static JsonElement e(Object o) { return o instanceof JsonElement j ? j.deepCopy() : G.toJsonTree(o); }
    private static JsonObject obj(Object... p) { var o = new JsonObject(); for (int i = 0; i < p.length; i += 2) o.add((String) p[i], e(p[i + 1])); return o; }
    private static JsonObject cache(Object a) { return obj("type", "minecraft:cache", "input", a); }
}
