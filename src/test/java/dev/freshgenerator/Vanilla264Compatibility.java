package dev.freshgenerator;

import com.google.gson.*;

/** Strict normalization between MC 26.3 published dist JARs and MC 26.4 vanilla schema changes:
 * <ul>
 *   <li>{@code minecraft:upscale} (linear X/Y/Z with equal XZ cell size) ↔ {@code minecraft:interpolated}</li>
 *   <li>{@code noise_settings}: removed {@code "default_block": "minecraft:stone"}</li>
 *   <li>{@code material_rule/.../material_root}: trailing {@code minecraft:stone} fallback block</li>
 *   <li>{@code material_rule/.../(biome_surface|under_biome_surface|underground)}: vanilla {@code minecraft:ice_caves} branch</li>
 * </ul>
 * Any other difference still fails the contract assertions. */
final class Vanilla264Compatibility {
    /** Extra vanilla material_rule files cloned per preset in MC 26.4 ({@code ice_cave_bands} + {@code biome_surface/ice_caves}). */
    static final int EXTRA_FILES_PER_PRESET = 2;

    private Vanilla264Compatibility() { }

    static JsonElement normalizePublished263(String path, JsonElement published) {
        JsonElement copy = published.deepCopy();
        if (path.contains("/noise_settings/") && copy.isJsonObject()) {
            JsonObject o = copy.getAsJsonObject();
            if (o.has("default_block") && "minecraft:stone".equals(o.get("default_block").getAsString())) {
                o.remove("default_block");
            }
        }
        return copy;
    }

    private static final java.util.Map<String, String> DEBUG_LABEL_264_TO_263 = java.util.Map.of(
            "Final Density", "N",
            "Temperature", "T",
            "Vegetation", "V",
            "Continents", "C",
            "Erosion", "E",
            "Depth", "D",
            "Ridges", "W",
            "Peaks/Valleys", "PV",
            "Prelim Surface", "PS");

    static JsonElement normalizeCurrent264(String path, JsonElement current) {
        JsonElement copy = rewriteUpscale(current.deepCopy());
        if (path.contains("/material_rule/") && copy.isJsonObject()) {
            stripVanilla264MaterialAdditions(path, copy.getAsJsonObject());
        }
        if (path.contains("/noise_settings/") && copy.isJsonObject()) {
            JsonObject o = copy.getAsJsonObject();
            if (o.has("debug_functions") && o.get("debug_functions").isJsonArray()) {
                for (JsonElement entry : o.getAsJsonArray("debug_functions")) {
                    if (!entry.isJsonObject()) continue;
                    JsonObject eo = entry.getAsJsonObject();
                    String label = str(eo, "label");
                    if (label != null && DEBUG_LABEL_264_TO_263.containsKey(label)) {
                        eo.addProperty("label", DEBUG_LABEL_264_TO_263.get(label));
                    }
                }
            }
        }
        return copy;
    }

    private static JsonElement rewriteUpscale(JsonElement el) {
        if (el.isJsonArray()) {
            JsonArray arr = el.getAsJsonArray();
            for (int i = 0; i < arr.size(); i++) arr.set(i, rewriteUpscale(arr.get(i)));
            return arr;
        }
        if (!el.isJsonObject()) return el;
        JsonObject o = el.getAsJsonObject();
        for (String k : o.keySet().toArray(new String[0])) {
            o.add(k, rewriteUpscale(o.get(k)));
        }
        if (o.has("type") && o.get("type").isJsonPrimitive()
                && "minecraft:upscale".equals(o.get("type").getAsString())
                && o.has("x") && o.has("y") && o.has("z") && o.has("input")) {
            JsonObject x = o.getAsJsonObject("x"), y = o.getAsJsonObject("y"), z = o.getAsJsonObject("z");
            if ("interpolate_linear".equals(x.get("mode").getAsString())
                    && "interpolate_linear".equals(y.get("mode").getAsString())
                    && "interpolate_linear".equals(z.get("mode").getAsString())
                    && x.get("cell_size").getAsInt() == z.get("cell_size").getAsInt()) {
                JsonObject legacy = new JsonObject();
                legacy.addProperty("type", "minecraft:interpolated");
                legacy.addProperty("cell_size_xz", x.get("cell_size").getAsInt());
                legacy.addProperty("cell_size_y", y.get("cell_size").getAsInt());
                legacy.add("input", o.get("input"));
                return legacy;
            }
        }
        return o;
    }

    private static void stripVanilla264MaterialAdditions(String path, JsonObject o) {
        if (!o.has("sequence") || !o.get("sequence").isJsonArray()) return;
        JsonArray seq = o.getAsJsonArray("sequence");
        if (path.endsWith("/material_root.json") && seq.size() >= 1) {
            JsonElement last = seq.get(seq.size() - 1);
            if (last.isJsonObject()) {
                JsonObject lo = last.getAsJsonObject();
                if (lo.size() == 2 && "minecraft:block".equals(str(lo, "type"))
                        && "minecraft:stone".equals(str(lo, "result_state"))) {
                    seq.remove(seq.size() - 1);
                }
            }
        }
        if (path.endsWith("/underground.json") || path.endsWith("/biome_surface.json") || path.endsWith("/under_biome_surface.json")) {
            stripIceCavesCondition(seq);
        }
    }

    private static void stripIceCavesCondition(JsonArray seq) {
        for (int i = seq.size() - 1; i >= 0; i--) {
            JsonElement el = seq.get(i);
            if (!el.isJsonObject()) continue;
            JsonObject o = el.getAsJsonObject();
            if ("minecraft:condition".equals(str(o, "type")) && o.has("if_true") && o.get("if_true").isJsonObject()) {
                JsonObject cond = o.getAsJsonObject("if_true");
                String thenRun = str(o, "then_run");
                if ("minecraft:biome".equals(str(cond, "type")) && "minecraft:ice_caves".equals(str(cond, "biome_is"))
                        && thenRun != null && (thenRun.endsWith("/ice_cave_bands") || thenRun.endsWith("/biome_surface/ice_caves"))) {
                    seq.remove(i);
                    continue;
                }
            }
            if (o.has("sequence") && o.get("sequence").isJsonArray()) {
                stripIceCavesCondition(o.getAsJsonArray("sequence"));
            }
        }
    }

    private static String str(JsonObject o, String key) {
        return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : null;
    }
}
