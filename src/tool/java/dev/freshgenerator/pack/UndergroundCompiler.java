package dev.freshgenerator.pack;

import com.google.gson.*;
import java.io.IOException;
import java.util.*;

/** The underground and the ocean of the current world (user request 30.11, docs/underworld-ocean-1.0.md): the features in
 * the mod's namespace (each a no-op outside the current world; the mod adds them to the overworld biomes) and the cave
 * biomes of the mod. The biomes are built from the native dripstone caves: the same spawns, ores and steps, without the
 * dripstone, with their own climate, fog, water and music. Nothing native is replaced; the overworld tag only gains the
 * three cave biomes (they belong to the overworld: mineshafts and trial chambers may start in them). */
public final class UndergroundCompiler {
    /** Features with an empty placement: each runs once per chunk and decides itself. */
    public static final List<String> FEATURES = List.of("freshgenerator:geology_ores", "freshgenerator:cave_decor", "freshgenerator:surface_debris");
    public static final List<String> BIOMES = List.of("freshgenerator:ice_caves", "freshgenerator:lava_tubes", "freshgenerator:magma_caves");
    public static final String OVERWORLD_TAG = "data/minecraft/tags/worldgen/biome/is_overworld.json";
    public static final String COLD_SPAWN_TAG = "data/minecraft/tags/worldgen/biome/spawns_cold_variants_underground.json";
    public static final Set<String> FILES;
    static {
        Set<String> f = new TreeSet<>();
        for (String id : FEATURES) { f.add(VanillaAssets.path("feature", id)); f.add(VanillaAssets.path("placed_feature", id)); }
        for (String id : BIOMES) f.add(VanillaAssets.path("biome", id));
        f.add(OVERWORLD_TAG);
        f.add(COLD_SPAWN_TAG);
        FILES = Collections.unmodifiableSet(f);
    }
    private UndergroundCompiler() { }

    public static void apply(Map<String, JsonElement> output, VanillaAssets vanilla) throws IOException {
        for (String p : FILES) if (output.containsKey(p)) throw new IllegalStateException("Underground layer already present: " + p);
        for (String id : FEATURES) {
            JsonObject feature = new JsonObject();
            feature.addProperty("type", id);
            JsonObject placed = new JsonObject();
            placed.addProperty("feature", id);
            placed.add("placement", new JsonArray());
            output.put(VanillaAssets.path("feature", id), feature);
            output.put(VanillaAssets.path("placed_feature", id), placed);
        }
        JsonObject dripstone = vanilla.read(VanillaAssets.path("biome", "minecraft:dripstone_caves")).getAsJsonObject();
        output.put(VanillaAssets.path("biome", "freshgenerator:ice_caves"), ice(dripstone.deepCopy()));
        output.put(VanillaAssets.path("biome", "freshgenerator:lava_tubes"), tubes(dripstone.deepCopy()));
        output.put(VanillaAssets.path("biome", "freshgenerator:magma_caves"), magma(dripstone.deepCopy()));
        output.put(OVERWORLD_TAG, additions(BIOMES));
        // Monster.checkColdVariantSpawnRules otherwise requires an open sky for both stray and frostbite.
        output.put(COLD_SPAWN_TAG, additions(List.of("freshgenerator:ice_caves")));
    }

    private static JsonObject additions(List<String> biomes) {
        JsonObject tag = new JsonObject();
        tag.addProperty("replace", false);
        JsonArray values = new JsonArray();
        for (String id : biomes) values.add(id);
        tag.add("values", values);
        return tag;
    }

    /** Ice caves: under glaciers and frozen massifs. Cold, no lava, no springs, strays among the skeletons, drifting ice
     * crystals in the air. */
    private static JsonObject ice(JsonObject b) {
        climate(b, -0.5, 0.5, true);
        effects(b, "#1b59a3");
        JsonObject a = b.getAsJsonObject("attributes");
        music(a, "minecraft:music.overworld.frozen_peaks");
        a.addProperty("minecraft:visual/fog_color", "#2364ab");
        a.addProperty("minecraft:visual/water_fog_color", "#165094");
        particles(a, "minecraft:snowflake", 0.0028);
        spawns(a, true, false);
        features(b, List.of(), List.of("minecraft:amethyst_geode"), List.of(), List.of(), List.of());
        return b;
    }

    /** Lava tubes: the tunnels of old lava flows under volcanoes. Dry, warm, dark; glow lichen on the basalt. */
    private static JsonObject tubes(JsonObject b) {
        climate(b, 1.0, 0.0, false);
        effects(b, "#3f76e4");
        JsonObject a = b.getAsJsonObject("attributes");
        a.addProperty("minecraft:visual/fog_color", "#4a4440");
        spawns(a, false, false);
        features(b, List.of("minecraft:lake_lava_underground"), List.of(), List.of(), List.of("minecraft:glow_lichen"), List.of());
        return b;
    }

    /** The hot bottom of the world: lava pools and lava springs, ash in the air, a red-brown haze. */
    private static JsonObject magma(JsonObject b) {
        climate(b, 2.0, 0.0, false);
        effects(b, "#3f76e4");
        JsonObject a = b.getAsJsonObject("attributes");
        music(a, "minecraft:music.overworld.deep_dark");
        a.addProperty("minecraft:visual/fog_color", "#5c2d1c");
        particles(a, "minecraft:white_ash", 0.012);
        spawns(a, false, true);
        features(b, List.of("minecraft:lake_lava_underground"), List.of("minecraft:amethyst_geode"), List.of(), List.of(), List.of("minecraft:spring_lava"));
        return b;
    }

    private static void climate(JsonObject b, double temperature, double downfall, boolean precipitation) {
        b.addProperty("temperature", temperature);
        b.addProperty("downfall", downfall);
        b.addProperty("has_precipitation", precipitation);
    }
    private static void effects(JsonObject b, String water) {
        JsonObject e = new JsonObject();
        e.addProperty("water_color", water);
        b.add("effects", e);
    }
    private static void music(JsonObject attributes, String sound) {
        JsonObject d = new JsonObject();
        d.addProperty("max_delay", 24000);
        d.addProperty("min_delay", 12000);
        d.addProperty("sound", sound);
        JsonObject m = new JsonObject();
        m.add("default", d);
        attributes.add("minecraft:audio/background_music", m);
    }
    private static void particles(JsonObject attributes, String particle, double probability) {
        JsonObject type = new JsonObject();
        type.addProperty("type", particle);
        JsonObject one = new JsonObject();
        one.add("particle", type);
        one.addProperty("probability", probability);
        JsonArray list = new JsonArray();
        list.add(one);
        JsonObject p = new JsonObject();
        p.add("argument", list);
        p.addProperty("modifier", "append");
        attributes.add("minecraft:visual/ambient_particles", p);
    }

    /** The native cave spawns of dripstone caves: strays instead of most skeletons in the cold; no slimes and no glow
     * squid in any of the three biomes; no drowned in the ice caves and on the hot bottom (in the dry lava tubes they
     * stay in the list but find no water to spawn in). Code audit 01.12 (06 2.16): the comment now says what the code
     * does. */
    private static void spawns(JsonObject attributes, boolean cold, boolean hot) {
        JsonObject spawns = attributes.getAsJsonObject("minecraft:gameplay/natural_mob_spawns").getAsJsonObject("argument").getAsJsonObject("spawns_by_category");
        JsonArray monsters = spawns.getAsJsonArray("monster"), kept = new JsonArray();
        for (JsonElement e : monsters) {
            String type = e.getAsJsonObject().get("type").getAsString();
            if (type.equals("minecraft:slime") || type.equals("minecraft:drowned") && (cold || hot)) continue;
            if (cold && type.equals("minecraft:skeleton")) {
                JsonObject stray = e.getAsJsonObject().deepCopy();
                stray.addProperty("type", "minecraft:stray");
                stray.addProperty("weight", 75);
                kept.add(stray);
                JsonObject frostbite = stray.deepCopy();
                frostbite.addProperty("type", "minecraft:frostbite");
                frostbite.addProperty("weight", 15);
                frostbite.addProperty("count", 2);
                kept.add(frostbite);
                JsonObject skeleton = e.getAsJsonObject().deepCopy();
                skeleton.addProperty("weight", 15);
                kept.add(skeleton);
                continue;
            }
            kept.add(e);
        }
        spawns.add("monster", kept);
        spawns.remove("underground_water_creature");
    }

    /** The steps of the native list, with the given lakes, local modifications, underground decoration, vegetation and
     * springs; ores, structures and the top layer stay. Every list is a subsequence of the
     * native one, so the feature order of the world keeps no cycle. */
    private static void features(JsonObject b, List<String> lakes, List<String> local, List<String> decoration, List<String> vegetal,
                                 List<String> springs) {
        JsonArray steps = b.getAsJsonArray("features");
        if (steps.size() != 11) throw new IllegalStateException("Native feature steps changed: " + steps.size());
        subset(steps, 1, lakes);
        subset(steps, 2, local);
        subset(steps, 7, decoration);
        subset(steps, 9, vegetal);
        subset(steps, 8, springs);
    }
    private static void subset(JsonArray steps, int step, List<String> keep) {
        JsonArray old = steps.get(step).getAsJsonArray(), now = new JsonArray();
        for (JsonElement e : old) if (keep.contains(e.getAsString())) now.add(e);
        if (now.size() != keep.size()) throw new IllegalStateException("Feature missing in native step " + step + ": " + keep);
        steps.set(step, now);
    }
}
