package dev.freshgenerator.pack;

import com.google.gson.*;
import dev.freshgenerator.core.LandBiomeRules;
import java.io.IOException;
import java.util.*;

/** The transitional land biomes of the mod (user request 03.12, {@link LandBiomeRules}): built from vanilla blocks, vanilla
 * features and vanilla mobs, as the transitional biomes of Terralith are. Each biome is a native biome with its own climate,
 * colours, mobs and vegetation; its ground is a profile in depth (MATERIALS), not a top block over dirt: the steppe has its
 * carbonate horizon, the semi-desert its caliche, the salt flat its mud and clay under the crust.
 * <p>Sources for the profiles and plants (research summary of 03.12): chestnut soils of the dry steppe with a humus horizon of
 * 25-50 cm and lime from about 1 m (FAO lecture notes, set 8); Calcisols of the semi-deserts with lime within 1 m and a gravel
 * pavement (FAO set 7; Anderson et al. 2002); playas with a salt crust of polygons 0.5-3 m over moist sand and clay (ESSD
 * 2020); the paramo belt of tussock grass, cushions and mossy wet ground on andosols (Luteyn 1999); the dry puna of bunch
 * grass (ichu) and shrubs (tola) over gravel (WWF dry puna); cloud forest with moss and ferns (Helmer 2019). Plants are
 * placed only on blocks they survive on (tag supports_dry_vegetation: grass, dirt, coarse dirt, sand, terracotta, mud, moss).
 * <p>The vegetation of a biome is a set of native placed features; its order is the order every native overworld biome
 * agrees on (a topological order of their lists), so the feature order of the world keeps no cycle. */
public final class LandBiomeCompiler {
    private LandBiomeCompiler() { }

    public static final String P = CoherentSurfaceCompiler.PREFIX;
    public static final String OVERWORLD_TAG = UndergroundCompiler.OVERWORLD_TAG;
    /** Native biome tags the land biomes join (gameplay: animal variants, rabbits, mountains, forests). */
    public static final Map<String, List<String>> TAGS = new TreeMap<>(Map.of(
            "spawns_warm_variant_farm_animals", List.of(LandBiomeRules.SEMI_DESERT, LandBiomeRules.SALT_FLAT, LandBiomeRules.CLOUD_FOREST, LandBiomeRules.VOLCANIC_FIELD,
                    LandBiomeRules.DRY_WOODLAND, LandBiomeRules.MONSOON_FOREST),
            "spawns_cold_variant_farm_animals", List.of(LandBiomeRules.COLD_STEPPE, LandBiomeRules.PARAMO, LandBiomeRules.TUNDRA, LandBiomeRules.MIRE, LandBiomeRules.ARID_HIGHLANDS,
                    LandBiomeRules.ALPINE_HEATH),
            "spawns_warm_variant_frogs", List.of(LandBiomeRules.SEMI_DESERT, LandBiomeRules.CLOUD_FOREST, LandBiomeRules.MONSOON_FOREST),
            "spawns_gold_rabbits", List.of(LandBiomeRules.SEMI_DESERT, LandBiomeRules.SALT_FLAT, LandBiomeRules.DRY_WOODLAND),
            "is_mountain", List.of(LandBiomeRules.ARID_HIGHLANDS, LandBiomeRules.PARAMO, LandBiomeRules.ALPINE_HEATH),
            "is_forest", List.of(LandBiomeRules.CLOUD_FOREST, LandBiomeRules.DRY_WOODLAND, LandBiomeRules.MONSOON_FOREST)));
    public static final Set<String> FILES;
    static {
        Set<String> f = new TreeSet<>();
        for (String id : LandBiomeRules.BIOMES) f.add(VanillaAssets.path("biome", id));
        for (String t : TAGS.keySet()) f.add("data/minecraft/tags/worldgen/biome/" + t + ".json");
        FILES = Collections.unmodifiableSet(f);
    }

    public static void apply(Map<String, JsonElement> output, VanillaAssets vanilla) throws IOException {
        for (String p : FILES) if (output.containsKey(p)) throw new IllegalStateException("Land biome layer already present: " + p);
        List<String> order = vegetalOrder(vanilla);
        output.put(VanillaAssets.path("biome", LandBiomeRules.VOLCANIC_FIELD), biome(vanilla, "minecraft:savanna", order,
                .9, .25, true, "#5f6b6e", "#8a8a5c", "#7c7b4e", null, null,
                creatures(e("minecraft:rabbit", 4, 2, 3), e("minecraft:goat", 3, 1, 3)),
                List.of("minecraft:glow_lichen", "minecraft:patch_grass_badlands", "minecraft:patch_dead_bush", "minecraft:patch_bush")));
        output.put(VanillaAssets.path("biome", LandBiomeRules.COLD_STEPPE), biome(vanilla, "minecraft:plains", order,
                .35, .25, true, "#3f76e4", "#a9a86a", "#9b9a5c", null, null,
                creatures(e("minecraft:horse", 5, 2, 6), e("minecraft:donkey", 1, 1, 3), e("minecraft:sheep", 12, 4, 4),
                        e("minecraft:rabbit", 6, 2, 3), e("minecraft:cow", 6, 4, 4)),
                List.of("minecraft:glow_lichen", "minecraft:patch_grass_badlands", "minecraft:patch_dry_grass_badlands", "minecraft:patch_bush",
                        "minecraft:flower_default", "minecraft:patch_dead_bush")));
        output.put(VanillaAssets.path("biome", LandBiomeRules.SEMI_DESERT), biome(vanilla, "minecraft:desert", order,
                1.6, .05, false, "#3f76e4", "#b8aa6c", "#a59b5a", null, null,
                creatures(e("minecraft:rabbit", 6, 2, 3), e("minecraft:armadillo", 6, 1, 2), e("minecraft:goat", 1, 1, 2)),
                List.of("minecraft:glow_lichen", "minecraft:patch_grass_badlands", "minecraft:patch_dry_grass_desert", "minecraft:patch_dead_bush_2",
                        "minecraft:patch_bush", "minecraft:patch_cactus_desert")));
        output.put(VanillaAssets.path("biome", LandBiomeRules.SALT_FLAT), biome(vanilla, "minecraft:desert", order,
                1.6, 0, false, "#5ea3b8", "#c4bc8a", "#b3ab7a", "#e9eef2", null,
                creatures(e("minecraft:rabbit", 2, 1, 2)),
                List.of("minecraft:patch_dead_bush")));
        output.put(VanillaAssets.path("biome", LandBiomeRules.ARID_HIGHLANDS), biome(vanilla, "minecraft:savanna", order,
                .7, .1, false, "#3f76e4", "#b5a86b", "#9e955a", null, null,
                creatures(e("minecraft:llama", 5, 2, 4), e("minecraft:rabbit", 4, 2, 3), e("minecraft:goat", 4, 1, 3), e("minecraft:sheep", 4, 2, 3)),
                List.of("minecraft:glow_lichen", "minecraft:patch_grass_badlands", "minecraft:patch_dry_grass_badlands", "minecraft:patch_bush",
                        "minecraft:patch_dead_bush")));
        output.put(VanillaAssets.path("biome", LandBiomeRules.PARAMO), biome(vanilla, "minecraft:meadow", order,
                .45, .9, true, "#3a6a7a", "#93a46a", "#7c9156", "#b9c4c9", "#9fb6cc",
                creatures(e("minecraft:rabbit", 4, 2, 3), e("minecraft:sheep", 6, 2, 4), e("minecraft:frog", 2, 2, 4)),
                List.of("minecraft:glow_lichen", "minecraft:patch_tall_grass", "minecraft:patch_grass_meadow", "minecraft:patch_large_fern",
                        "minecraft:patch_bush", "minecraft:flower_meadow")));
        output.put(VanillaAssets.path("biome", LandBiomeRules.CLOUD_FOREST), biome(vanilla, "minecraft:jungle", order,
                .8, 1.0, true, "#3a7f8f", "#5f9b49", "#4f8a39", "#c2cbcf", "#a4bccf",
                creatures(e("minecraft:parrot", 20, 1, 2), e("minecraft:frog", 4, 2, 4), e("minecraft:chicken", 4, 2, 4), e("minecraft:pig", 4, 2, 4)),
                List.of("minecraft:glow_lichen", "minecraft:trees_jungle", "minecraft:flower_warm", "minecraft:patch_grass_jungle",
                        "minecraft:patch_large_fern", "minecraft:patch_leaf_litter", "minecraft:brown_mushroom_normal", "minecraft:red_mushroom_normal",
                        "minecraft:vines")));
        // Tundra: the open cold edge next to the snow - no snow on it (the summer land), sparse vegetation, rabbits and foxes.
        // Open sunlit biomes omit brown_mushroom_*: without tree canopy shade or podzol, mushrooms placed before sky light
        // break into dropped items on first tick (audit of a36794bd: 145 popped in R1 mire, 70 in R5 mire, 21 in R1 alpine_heath).
        output.put(VanillaAssets.path("biome", LandBiomeRules.TUNDRA), biome(vanilla, "minecraft:taiga", order,
                .18, .45, true, "#3d57d6", "#9aa05f", "#7f8a52", null, null,
                creatures(e("minecraft:rabbit", 8, 2, 3), e("minecraft:fox", 6, 2, 4), e("minecraft:sheep", 4, 2, 4), e("minecraft:wolf", 2, 2, 4)),
                List.of("minecraft:glow_lichen", "minecraft:trees_snowy", "minecraft:patch_grass_badlands", "minecraft:patch_berry_common")));
        // Mire: the boreal bog - dark peaty water, sparse spruce, ferns, berries (lily pads placed by HydroDecor only on
        // unfrozen water: vanilla patch_waterlily had no ice check and left pads on solid ice in cold zones, iter53 A-3).
        output.put(VanillaAssets.path("biome", LandBiomeRules.MIRE), biome(vanilla, "minecraft:taiga", order,
                .22, .9, true, "#4b5a3d", "#7f8f4f", "#6c7c45", null, null,
                creatures(e("minecraft:rabbit", 4, 2, 3), e("minecraft:fox", 4, 2, 4), e("minecraft:frog", 6, 2, 4)),
                List.of("minecraft:glow_lichen", "minecraft:patch_large_fern", "minecraft:trees_snowy", "minecraft:patch_grass_taiga_2",
                        "minecraft:patch_berry_rare")));
        // Alpine heath (Korner 2003 treeline ecotone: krummholz and dwarf-shrub heath above closed forest, below permanent snow;
        // WRB Umbrisol/Cambisol). Exactly one tree feature (trees_snowy) so ForestWorldMemo joins it into ForestEcotone.
        output.put(VanillaAssets.path("biome", LandBiomeRules.ALPINE_HEATH), biome(vanilla, "minecraft:taiga", order,
                .22, .55, true, "#3f76e4", "#8a9a5b", "#6e8a4a", null, null,
                creatures(e("minecraft:goat", 4, 1, 3), e("minecraft:sheep", 8, 2, 4), e("minecraft:rabbit", 6, 2, 3), e("minecraft:fox", 4, 2, 4)),
                List.of("minecraft:glow_lichen", "minecraft:patch_large_fern", "minecraft:trees_snowy", "minecraft:flower_meadow",
                        "minecraft:patch_grass_meadow", "minecraft:patch_bush", "minecraft:patch_berry_common")));
        // Dry woodland (Olson 2001 Biome 12 / Holdridge: Mediterranean woodland/scrub ecotone between forest/plains and savanna;
        // WRB Luvisol/Cambisol). One tree feature (trees_savanna) so ForestEcotone blends oaks from neighbouring forest seamlessly.
        output.put(VanillaAssets.path("biome", LandBiomeRules.DRY_WOODLAND), biome(vanilla, "minecraft:savanna", order,
                1.1, .25, true, "#3f76e4", "#a3b25a", "#8fa044", null, null,
                creatures(e("minecraft:sheep", 8, 2, 4), e("minecraft:horse", 4, 2, 4), e("minecraft:cow", 4, 2, 4),
                        e("minecraft:rabbit", 6, 2, 3), e("minecraft:armadillo", 4, 1, 2), e("minecraft:wolf", 2, 2, 3)),
                List.of("minecraft:glow_lichen", "minecraft:patch_bush", "minecraft:trees_savanna", "minecraft:flower_warm",
                        "minecraft:patch_grass_savanna", "minecraft:patch_dry_grass_badlands", "minecraft:patch_leaf_litter",
                        "minecraft:patch_dead_bush", "minecraft:patch_sugar_cane")));
        // Fen (Rydin & Jeglum, The Biology of Peatlands: minerotrophic lagg collar round swamps and mires; WRB Gleysol).
        // Intermediate water colour bridges #3f76e4 and swamp/mire; one tree feature (trees_plains) for ecotone blending.
        // Lily pads come from ice-aware HydroDecor instead of vanilla patch_waterlily (iter53 A-3, seed 548302917463).
        output.put(VanillaAssets.path("biome", LandBiomeRules.FEN), biome(vanilla, "minecraft:plains", order,
                .55, .85, true, "#507a78", "#6fa35a", "#5d8c46", null, null,
                creatures(e("minecraft:frog", 8, 2, 5), e("minecraft:sheep", 6, 2, 4), e("minecraft:cow", 4, 2, 4),
                        e("minecraft:rabbit", 4, 2, 3), e("minecraft:fox", 3, 2, 4)),
                List.of("minecraft:glow_lichen", "minecraft:patch_tall_grass_2", "minecraft:patch_large_fern", "minecraft:trees_plains",
                        "minecraft:flower_swamp", "minecraft:patch_grass_normal",
                        "minecraft:patch_sugar_cane_swamp", "minecraft:patch_firefly_bush_near_water")));
        // Monsoon / seasonal subtropical forest (Murphy & Lugo 1986; Holdridge; WRB Acrisol): bridges broadleaf forest and dry
        // woodland/savanna into lowland rainforest below cloud forest. One tree feature (trees_sparse_jungle) without a vine wall.
        output.put(VanillaAssets.path("biome", LandBiomeRules.MONSOON_FOREST), biome(vanilla, "minecraft:sparse_jungle", order,
                .88, .85, true, "#3f76e4", "#6db84a", "#4f9a2e", null, null,
                creatures(e("minecraft:parrot", 12, 1, 2), e("minecraft:frog", 4, 2, 4), e("minecraft:chicken", 8, 4, 4),
                        e("minecraft:pig", 8, 4, 4), e("minecraft:cow", 4, 2, 4)),
                List.of("minecraft:glow_lichen", "minecraft:bamboo_light", "minecraft:patch_large_fern", "minecraft:trees_sparse_jungle",
                        "minecraft:patch_bush", "minecraft:flower_warm", "minecraft:patch_grass_jungle", "minecraft:patch_leaf_litter",
                        "minecraft:brown_mushroom_normal", "minecraft:red_mushroom_normal", "minecraft:patch_sugar_cane",
                        "minecraft:patch_firefly_bush_near_water", "minecraft:patch_melon_sparse")));
        // The overworld tag gains the land biomes; the gameplay tags each their members.
        JsonObject overworld = Objects.requireNonNull(output.get(OVERWORLD_TAG), "Missing overworld tag").getAsJsonObject().deepCopy();
        for (String id : LandBiomeRules.BIOMES) overworld.getAsJsonArray("values").add(id);
        output.put(OVERWORLD_TAG, overworld);
        for (Map.Entry<String, List<String>> t : TAGS.entrySet()) {
            JsonObject tag = new JsonObject();
            tag.addProperty("replace", false);
            JsonArray values = new JsonArray();
            for (String id : t.getValue()) values.add(id);
            tag.add("values", values);
            output.put("data/minecraft/tags/worldgen/biome/" + t.getKey() + ".json", tag);
        }
        materials(output);
        // The zone temperature the land rules read (IslandBiomes.ZONE_TEMPERATURE); the regional moisture has its label.
        String settingsPath = SurfaceOnlyCompiler.SETTINGS;
        JsonObject settings = output.get(settingsPath).deepCopy().getAsJsonObject();
        JsonObject label = new JsonObject();
        label.addProperty("label", "FG zone temperature");
        label.addProperty("function", P + "landscape/climate/zone_temperature");
        settings.getAsJsonArray("debug_functions").add(label);
        output.put(settingsPath, settings);
    }

    /** A land biome from a native template: its steps and monsters, with its own climate, colours, creatures and vegetation. */
    private static JsonObject biome(VanillaAssets vanilla, String template, List<String> order, double temperature, double downfall,
                                    boolean precipitation, String water, String grass, String foliage, String fog, String sky,
                                    JsonArray creatures, List<String> vegetation) throws IOException {
        JsonObject b = vanilla.read(VanillaAssets.path("biome", template)).getAsJsonObject().deepCopy();
        b.addProperty("temperature", temperature);
        b.addProperty("downfall", downfall);
        b.addProperty("has_precipitation", precipitation);
        JsonObject effects = new JsonObject();
        effects.addProperty("water_color", water);
        effects.addProperty("grass_color", grass);
        effects.addProperty("foliage_color", foliage);
        b.add("effects", effects);
        JsonObject a = b.getAsJsonObject("attributes");
        if (fog != null) a.addProperty("minecraft:visual/fog_color", fog);
        if (sky != null) a.addProperty("minecraft:visual/sky_color", sky);
        JsonObject spawns = a.getAsJsonObject("minecraft:gameplay/natural_mob_spawns").getAsJsonObject("argument").getAsJsonObject("spawns_by_category");
        spawns.add("creature", creatures);
        JsonArray steps = b.getAsJsonArray("features");
        if (steps.size() != 11) throw new IllegalStateException("Native feature steps changed: " + steps.size());
        List<String> sorted = new ArrayList<>(vegetation);
        for (String f : sorted) if (!order.contains(f)) throw new IllegalStateException("Unknown native vegetation feature: " + f);
        sorted.sort(Comparator.comparingInt(order::indexOf));
        JsonArray veg = new JsonArray();
        for (String f : sorted) veg.add(f);
        steps.set(9, veg);
        // No surface lava lakes on the land of the mod (the vents replace them, docs/volcanic-vents.md).
        JsonArray lakes = new JsonArray();
        for (JsonElement f : steps.get(1).getAsJsonArray()) if (!f.getAsString().equals("minecraft:lake_lava_surface")) lakes.add(f);
        steps.set(1, lakes);
        return b;
    }
    private static JsonObject e(String type, int weight, int min, int max) {
        JsonObject o = new JsonObject();
        o.addProperty("type", type);
        o.addProperty("weight", weight);
        if (min == max) o.addProperty("count", min);
        else {
            JsonObject c = new JsonObject();
            c.addProperty("type", "minecraft:uniform");
            c.addProperty("min_inclusive", min);
            c.addProperty("max_inclusive", max);
            o.add("count", c);
        }
        return o;
    }
    private static JsonArray creatures(JsonObject... entries) {
        JsonArray a = new JsonArray();
        for (JsonObject o : entries) a.add(o);
        return a;
    }

    /** One order of the vegetation features that every native overworld biome agrees on: a topological order of the
     * precedence their lists give (ties by name). */
    static List<String> vegetalOrder(VanillaAssets vanilla) throws IOException {
        JsonArray overworld = vanilla.read("data/minecraft/tags/worldgen/biome/is_overworld.json").getAsJsonObject().getAsJsonArray("values");
        Map<String, Set<String>> after = new TreeMap<>();
        Map<String, Integer> before = new TreeMap<>();
        for (JsonElement id : overworld) {
            String biome = id.getAsString();
            if (biome.startsWith("#")) continue;
            JsonArray steps = vanilla.read(VanillaAssets.path("biome", biome)).getAsJsonObject().getAsJsonArray("features");
            if (steps.size() <= 9) continue;
            JsonArray veg = steps.get(9).getAsJsonArray();
            for (int i = 0; i < veg.size(); i++) {
                String f = veg.get(i).getAsString();
                after.computeIfAbsent(f, k -> new TreeSet<>());
                before.putIfAbsent(f, 0);
                if (i > 0) {
                    String prev = veg.get(i - 1).getAsString();
                    if (after.get(prev).add(f)) before.merge(f, 1, Integer::sum);
                }
            }
        }
        List<String> order = new ArrayList<>();
        TreeSet<String> ready = new TreeSet<>();
        for (Map.Entry<String, Integer> e : before.entrySet()) if (e.getValue() == 0) ready.add(e.getKey());
        while (!ready.isEmpty()) {
            String f = ready.pollFirst();
            order.add(f);
            for (String g : after.get(f)) if (before.merge(g, -1, Integer::sum) == 0) ready.add(g);
        }
        if (order.size() != before.size()) throw new IllegalStateException("Native vegetation order has a cycle");
        return order;
    }

    /* ---- Ground profiles ---- */

    /** The ground of each land biome by depth below the top (1 = the top block): first in the surface sequence after the
     * landform rules (the volcanic materials of the cones and flows stay theirs). Under water the native rules answer. */
    private static void materials(Map<String, JsonElement> output) {
        String path = VanillaAssets.path("material_rule", P + "surface");
        JsonObject surface = Objects.requireNonNull(output.get(path), "Missing surface rule").getAsJsonObject().deepCopy();
        JsonArray seq = surface.getAsJsonArray("sequence");
        JsonArray mine = new JsonArray();
        mine.add(biomeIs(LandBiomeRules.COLD_STEPPE, coldSteppe()));
        mine.add(biomeIs(LandBiomeRules.SEMI_DESERT, semiDesert()));
        mine.add(biomeIs(LandBiomeRules.SALT_FLAT, saltFlat()));
        mine.add(biomeIs(LandBiomeRules.ARID_HIGHLANDS, aridHighlands()));
        mine.add(biomeIs(LandBiomeRules.PARAMO, paramo()));
        mine.add(biomeIs(LandBiomeRules.CLOUD_FOREST, cloudForest()));
        mine.add(biomeIs(LandBiomeRules.VOLCANIC_FIELD, volcanicField()));
        mine.add(biomeIs(LandBiomeRules.TUNDRA, tundra()));
        mine.add(biomeIs(LandBiomeRules.MIRE, mire()));
        mine.add(biomeIs(LandBiomeRules.ALPINE_HEATH, alpineHeath()));
        mine.add(biomeIs(LandBiomeRules.DRY_WOODLAND, dryWoodland()));
        mine.add(biomeIs(LandBiomeRules.FEN, fen()));
        mine.add(biomeIs(LandBiomeRules.MONSOON_FOREST, monsoonForest()));
        // After the two landform rules (top and below it), before every biome rule.
        JsonArray now = new JsonArray();
        for (int i = 0; i < seq.size(); i++) {
            if (i == 2) now.add(sequence(mine));
            now.add(seq.get(i));
        }
        surface.add("sequence", now);
        output.put(path, surface);
    }

    /** Cold steppe (kastanozem): grass with patches of bare coarse soil and a gravel pavement, a dark topsoil of two blocks,
     * coarse subsoil, a carbonate horizon of calcite lenses about a metre down, then weathered rock (andesite) over the
     * rock. No loose blocks below the top: gravel there hung over cave voids opened after the surface rules (review of
     * 03.12: 36 in a window of 128). Steep: rock and scree. */
    private static JsonObject coldSteppe() {
        return profile(sequence(steep(block("minecraft:stone"), loose("minecraft:gravel")),
                        noise("minecraft:surface", -.12, .12, block("minecraft:coarse_dirt")),
                        noise("minecraft:gravel", .75, 9, loose("minecraft:gravel")),
                        block("minecraft:grass_block")),
                List.of(layer(2, block("minecraft:dirt")), layer(3, block("minecraft:coarse_dirt")),
                        layer(5, sequence(noise("minecraft:calcite", .1, 9, block("minecraft:calcite")), block("minecraft:coarse_dirt"))),
                        layer(7, sequence(noise("minecraft:gravel", -.2, 9, block("minecraft:andesite")), block("minecraft:stone")))));
    }
    /** Tundra (cryosol): grass and sedge with patches of moss and lichen-coloured coarse soil; the stone polygons of the
     * permafrost - a net of gravel along the cracks of a fine noise (its narrow band round zero draws polygons of 6-15 blocks).
     * Below: a thin dark soil, the grey gleyed layer (coarse soil) over the frozen gravel and stone. Steep: rock. */
    private static JsonObject tundra() {
        return profile(sequence(steep(block("minecraft:stone"), loose("minecraft:gravel")),
                        // Cracks of a noise of about 16 blocks: a net of polygons (a broader noise drew long gravel channels).
                        noise("minecraft:ice", -.05, .05, loose("minecraft:gravel")),
                        noise("minecraft:powder_snow", .40, 9, block("minecraft:moss_block")),
                        noise("minecraft:packed_ice", .55, 9, block("minecraft:coarse_dirt")),
                        block("minecraft:grass_block")),
                List.of(layer(1, block("minecraft:dirt")), layer(3, block("minecraft:coarse_dirt")),
                        layer(6, sequence(noise("minecraft:gravel", -.1, 9, loose("minecraft:gravel")), block("minecraft:stone")))));
    }
    /** Mire (histosol): a moss carpet over peat - moss, mud in the wet hollows, a little grass and podzol on the hummocks; peat
     * (mud) three blocks deep, a clay seal under it. Steep: soil, not rock (a bog has no cliffs). */
    private static JsonObject mire() {
        // Hollows and hummocks of a few blocks (noises of 16 and 64 blocks): the broad "surface" and "calcite" noises drew
        // fields of bare mud 90 blocks long and a kilometre without moss (audit of ef0fbd02).
        return profile(sequence(noise("minecraft:ice", -9, -.45, block("minecraft:mud")),
                        noise("minecraft:powder_snow", .62, 9, block("minecraft:podzol")),
                        noise("minecraft:ice", .55, 9, block("minecraft:grass_block")),
                        block("minecraft:moss_block")),
                List.of(layer(3, block("minecraft:mud")), layer(4, block("minecraft:clay")), layer(6, block("minecraft:dirt"))));
    }
    /** Semi-desert (calcisol): coarse grey soil with sand patches, a gravel pavement and sparse grass; caliche (calcite) at
     * the third and fourth block, sandstone of the old fans below. Steep: rock. */
    private static JsonObject semiDesert() {
        return profile(sequence(steep(block("minecraft:stone"), loose("minecraft:gravel")),
                        noise("minecraft:surface", .40, 9, loose("minecraft:sand")),
                        noise("minecraft:surface", -9, -.65, loose("minecraft:red_sand")),
                        noise("minecraft:gravel", .70, 9, loose("minecraft:gravel")),
                        noise("minecraft:surface", -.08, .08, block("minecraft:grass_block")),
                        block("minecraft:coarse_dirt")),
                List.of(layer(1, sequence(noise("minecraft:surface", .40, 9, loose("minecraft:sand")), block("minecraft:coarse_dirt"))),
                        layer(3, sequence(noise("minecraft:calcite", -.5, 9, block("minecraft:calcite")), block("minecraft:coarse_dirt"))),
                        layer(6, block("minecraft:sandstone"))));
    }
    /** Salt flat (playa): a crust of calcite with the grey-white grain of diorite along the zero lines of a fine noise (the
     * ridges of the salt polygons; white terracotta read as pink dots, first form 03.12), moist mud under it, clay, then
     * sand. Flat by nature: no steep rule. */
    private static JsonObject saltFlat() {
        return profile(sequence(noise("minecraft:surface_swamp", -.08, .08, block("minecraft:diorite")), block("minecraft:calcite")),
                List.of(layer(2, block("minecraft:mud")), layer(4, block("minecraft:clay")), layer(7, loose("minecraft:sand"))));
    }
    /** Arid highlands (puna, alpine steppe of dry ranges): gravel and coarse soil with tufts of bunch grass, rock on the
     * steep; coarse regolith and scree gravel below. */
    private static JsonObject aridHighlands() {
        return profile(sequence(steep(block("minecraft:stone"), block("minecraft:andesite")),
                        noise("minecraft:surface", -.22, .22, block("minecraft:grass_block")),
                        noise("minecraft:gravel", .55, 9, loose("minecraft:gravel")),
                        block("minecraft:coarse_dirt")),
                List.of(layer(2, block("minecraft:coarse_dirt")), layer(4, block("minecraft:andesite"))));
    }
    /** Paramo: tussock grass with cushions of moss and podzol, dark andosol, volcanic ash (tuff) below. Steep: rock. */
    private static JsonObject paramo() {
        return profile(sequence(steep(block("minecraft:stone"), block("minecraft:mossy_cobblestone")),
                        noise("minecraft:surface", -9, -.32, block("minecraft:moss_block")),
                        noise("minecraft:surface", .42, 9, block("minecraft:podzol")),
                        block("minecraft:grass_block")),
                List.of(layer(3, block("minecraft:dirt")), layer(5, block("minecraft:tuff"))));
    }
    /** Cloud forest: grass and moss carpets, podzol under the dense crowns, deep dirt with clay pockets. Steep: mossy rock. */
    private static JsonObject cloudForest() {
        return profile(sequence(steep(block("minecraft:stone"), block("minecraft:mossy_cobblestone")),
                        noise("minecraft:surface", -9, -.25, block("minecraft:moss_block")),
                        noise("minecraft:surface", .40, 9, block("minecraft:podzol")),
                        block("minecraft:grass_block")),
                List.of(layer(1, block("minecraft:rooted_dirt")), layer(3, block("minecraft:dirt")),
                        layer(5, sequence(noise("minecraft:calcite", .3, 9, block("minecraft:clay")), block("minecraft:dirt")))));
    }
    /** Volcanic field outside the volcanic materials of the landforms (old ash plains round the cones): ash (coarse soil and
     * tuff) with sparse grass, tuff below, basalt deeper. */
    private static JsonObject volcanicField() {
        return profile(sequence(steep(block("minecraft:tuff"), block("minecraft:basalt")),
                        noise("minecraft:surface", .2, 9, block("minecraft:coarse_dirt")),
                        noise("minecraft:surface", -9, -.3, block("minecraft:tuff")),
                        block("minecraft:grass_block")),
                List.of(layer(2, block("minecraft:coarse_dirt")), layer(5, block("minecraft:tuff")), layer(8, block("minecraft:basalt"))));
    }
    /** Alpine heath (WRB Umbrisol / Cambisol, Korner 2003): muted mountain turf with podzol, moss cushions and coarse scree,
     * dark acidic topsoil over rocky colluvium and weathered andesite. No polar permafrost gravel nets. */
    private static JsonObject alpineHeath() {
        return profile(sequence(steep(block("minecraft:stone"), loose("minecraft:gravel")),
                        noise("minecraft:powder_snow", .48, 9, block("minecraft:moss_block")),
                        noise("minecraft:surface", .36, 9, block("minecraft:podzol")),
                        noise("minecraft:packed_ice", .52, 9, block("minecraft:coarse_dirt")),
                        block("minecraft:grass_block")),
                List.of(layer(2, block("minecraft:dirt")), layer(3, block("minecraft:coarse_dirt")),
                        layer(6, sequence(noise("minecraft:gravel", -.15, 9, block("minecraft:andesite")), block("minecraft:stone")))));
    }
    /** Dry woodland (WRB Luvisol / Cambisol, Olson 2001 Biome 12): warm olive turf with coarse-soil patches on crests,
     * clay/terracotta-enriched subsoil horizon (no zebra stripes) over weathered granite and stone. */
    private static JsonObject dryWoodland() {
        return profile(sequence(steep(block("minecraft:stone"), loose("minecraft:gravel")),
                        noise("minecraft:surface", .28, 9, block("minecraft:coarse_dirt")),
                        block("minecraft:grass_block")),
                List.of(layer(2, block("minecraft:dirt")),
                        layer(4, sequence(noise("minecraft:calcite", .35, 9, block("minecraft:clay")),
                                noise("minecraft:gravel", .55, 9, block("minecraft:terracotta")), block("minecraft:coarse_dirt"))),
                        layer(6, sequence(noise("minecraft:gravel", -.2, 9, block("minecraft:granite")), block("minecraft:stone")))));
    }
    /** Fen (WRB Gleysol / shallow Histosol, Rydin & Jeglum): lush sedge turf with mud only in small wet hollows and moss
     * cushions, dark wet topsoil over a gleyed clay seal. */
    private static JsonObject fen() {
        return profile(sequence(steep(block("minecraft:dirt"), block("minecraft:coarse_dirt")),
                        noise("minecraft:ice", -9, -.55, block("minecraft:mud")),
                        noise("minecraft:powder_snow", .58, 9, block("minecraft:moss_block")),
                        block("minecraft:grass_block")),
                List.of(layer(2, sequence(noise("minecraft:ice", -9, -.25, block("minecraft:mud")), block("minecraft:dirt"))),
                        layer(4, block("minecraft:clay")), layer(6, block("minecraft:dirt"))));
    }
    /** Monsoon forest (WRB Acrisol, Murphy & Lugo 1986): deep lush turf with podzol and rooted soil under the canopy,
     * fertile topsoil over an argic clay/terracotta subsoil and weathered rock. */
    private static JsonObject monsoonForest() {
        return profile(sequence(steep(block("minecraft:stone"), block("minecraft:mossy_cobblestone")),
                        noise("minecraft:surface", .42, 9, block("minecraft:podzol")),
                        noise("minecraft:powder_snow", .52, 9, block("minecraft:rooted_dirt")),
                        block("minecraft:grass_block")),
                List.of(layer(2, block("minecraft:dirt")),
                        layer(5, sequence(noise("minecraft:calcite", .20, 9, block("minecraft:clay")),
                                noise("minecraft:gravel", .50, 9, block("minecraft:terracotta")), block("minecraft:dirt"))),
                        layer(7, sequence(noise("minecraft:gravel", -.25, 9, block("minecraft:andesite")), block("minecraft:stone")))));
    }

    /** A ground profile: the top block (on the floor, not under water) and the layers below it (each to a depth). */
    private static JsonObject profile(JsonObject top, List<JsonObject> layers) {
        JsonArray seq = new JsonArray();
        seq.add(cond("minecraft:on_floor", cond("minecraft:not_underwater", top)));
        for (JsonObject l : layers) seq.add(l);
        return obj("type", "minecraft:sequence", "sequence", seq);
    }
    /** A layer of the profile: stone depth up to depth + 1 (the top block has depth 1, so a layer reaches depth blocks below
     * it), above the water floor rules. */
    private static JsonObject layer(int depth, JsonObject rule) {
        JsonObject d = obj("type", "minecraft:stone_depth", "offset", depth, "add_surface_depth", false, "secondary_depth_range", 0, "surface_type", "floor");
        return cond(d, cond("minecraft:not_underwater", rule));
    }
    /** A block that falls (gravel, sand): stone where it would roof a cave (on a ceiling), as the native sand and gravel rules
     * do (review of 03.12: gravel of the profiles over cave voids, 36 in a window of 128). */
    private static JsonObject loose(String id) {
        String rock = id.equals("minecraft:sand") ? "minecraft:sandstone" : id.equals("minecraft:red_sand") ? "minecraft:red_sandstone" : "minecraft:stone";
        return sequence(cond("minecraft:on_ceiling", block(rock)), block(id));
    }
    private static JsonObject steep(JsonObject rock, JsonObject scree) {
        return cond(obj("type", "minecraft:steep"), sequence(noise("minecraft:gravel", .3, 9, scree), rock));
    }
    private static JsonObject noise(String noise, double min, double max, JsonObject then) {
        return cond(obj("type", "minecraft:noise_threshold", "noise", noise, "min_threshold", min, "max_threshold", max), then);
    }
    private static JsonObject biomeIs(String id, JsonObject then) {
        JsonArray ids = new JsonArray();
        ids.add(id);
        return cond(obj("type", "minecraft:biome", "biome_is", ids), then);
    }
    private static JsonObject block(String id) { return obj("type", "minecraft:block", "result_state", id); }
    private static JsonObject sequence(JsonObject... rules) {
        JsonArray a = new JsonArray();
        for (JsonObject r : rules) a.add(r);
        return obj("type", "minecraft:sequence", "sequence", a);
    }
    private static JsonObject sequence(JsonArray rules) { return obj("type", "minecraft:sequence", "sequence", rules); }
    private static JsonObject cond(Object condition, JsonObject then) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "minecraft:condition");
        o.add("if_true", condition instanceof String s ? new JsonPrimitive(s) : (JsonElement) condition);
        if (then != null) o.add("then_run", then);
        return o;
    }
    private static JsonObject obj(Object... p) {
        JsonObject o = new JsonObject();
        for (int i = 0; i < p.length; i += 2) {
            Object v = p[i + 1];
            if (v instanceof JsonElement j) o.add((String) p[i], j);
            else if (v instanceof Number n) o.addProperty((String) p[i], n);
            else if (v instanceof Boolean b) o.addProperty((String) p[i], b);
            else o.addProperty((String) p[i], String.valueOf(v));
        }
        return o;
    }
}
