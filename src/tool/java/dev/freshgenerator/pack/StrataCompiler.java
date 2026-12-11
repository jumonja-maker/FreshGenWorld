package dev.freshgenerator.pack;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Map;

/** The rock strata of steep faces (user request 08.12, core/Strata, landform/StrataRule): one rule in the material root
 * that wraps the surface branch (its soil, snow, sand, badlands bands and landform rock stay; the bare stone it lays on
 * steep ground takes the strata) and paints the skin under it, before the underground rules. */
public final class StrataCompiler {
    private StrataCompiler() { }
    public static final String P = CoherentSurfaceCompiler.PREFIX;
    public static final String TERRAIN = P + "coherent/terrain",
            ZONE_TEMPERATURE = P + "landscape/climate/zone_temperature",
            BIOME_MOISTURE = P + "landscape/climate/biome_moisture";

    public static void apply(Map<String, JsonElement> output) {
        String rootPath = VanillaAssets.path("material_rule", P + "material_root");
        if (!output.containsKey(rootPath)) return;
        JsonObject root = output.get(rootPath).deepCopy().getAsJsonObject();
        JsonArray sequence = root.getAsJsonArray("sequence");
        int surface = -1;
        for (int i = 0; i < sequence.size(); i++)
            if (sequence.get(i).toString().contains("minecraft:above_preliminary_surface")) surface = i;
        if (surface < 0) throw new IllegalStateException("The material root has no surface branch");
        for (JsonElement e : sequence)
            if (e.isJsonObject() && "freshgenerator:strata".equals(e.getAsJsonObject().has("type") ? e.getAsJsonObject().get("type").getAsString() : ""))
                throw new IllegalStateException("Strata already present");
        JsonObject rule = new JsonObject();
        rule.addProperty("type", "freshgenerator:strata");
        rule.addProperty("terrain", TERRAIN);
        rule.addProperty("temperature", ZONE_TEMPERATURE);
        rule.addProperty("moisture", BIOME_MOISTURE);
        rule.add("over", sequence.get(surface));
        JsonArray updated = new JsonArray();
        for (int i = 0; i < sequence.size(); i++) updated.add(i == surface ? rule : sequence.get(i));
        root.add("sequence", updated);
        output.put(rootPath, root);
    }
}
