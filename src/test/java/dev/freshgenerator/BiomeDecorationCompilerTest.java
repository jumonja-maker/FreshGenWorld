package dev.freshgenerator;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.freshgenerator.pack.VanillaAssets;
import dev.freshgenerator.pack.WorldgenCatalog;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static dev.freshgenerator.core.LandBiomeRules.*;
import static org.junit.jupiter.api.Assertions.*;

class BiomeDecorationCompilerTest {
    private static Map<String, JsonElement> pack;

    @BeforeAll static void compile() throws Exception {
        pack = WorldgenCatalog.compile(new VanillaAssets());
    }

    private static JsonObject biome(String id) {
        return pack.get(VanillaAssets.path("biome", id)).getAsJsonObject();
    }

    private static List<String> features(String id, int step) {
        return biome(id).getAsJsonArray("features").get(step).getAsJsonArray().asList().stream()
                .map(JsonElement::getAsString).toList();
    }

    private static List<String> spawns(String id, String category) {
        return biome(id).getAsJsonObject("attributes").getAsJsonObject("minecraft:gameplay/natural_mob_spawns")
                .getAsJsonObject("argument").getAsJsonObject("spawns_by_category").getAsJsonArray(category)
                .asList().stream().map(e -> e.getAsJsonObject().get("type").getAsString()).toList();
    }

    @Test void groundCoverIsNotDoubledByNativeMeadowGrassFlowersOrBamboo() {
        for (String id : BIOMES) {
            if (id.equals(CLOUD_FOREST)) continue;
            for (String feature : features(id, 9)) {
                assertFalse(feature.startsWith("minecraft:flower_") || feature.startsWith("minecraft:bamboo_")
                        || feature.startsWith("minecraft:patch_grass_") || feature.startsWith("minecraft:patch_dry_grass_")
                        || feature.startsWith("minecraft:patch_tall_grass") || feature.equals("minecraft:patch_leaf_litter"),
                        id + " still contains " + feature);
            }
        }
        assertTrue(features(CLOUD_FOREST, 9).containsAll(Set.of("minecraft:patch_grass_jungle", "minecraft:patch_leaf_litter",
                "minecraft:patch_large_fern", "minecraft:vines")));
    }

    @Test void treeEntrancesAndWaterEdgeFeaturesRemainAvailable() {
        Map<String, String> trees = Map.of(CLOUD_FOREST, "trees_jungle", MONSOON_FOREST, "trees_sparse_jungle",
                FEN, "trees_plains", MIRE, "trees_snowy", TUNDRA, "trees_snowy",
                ALPINE_HEATH, "trees_snowy", DRY_WOODLAND, "trees_savanna");
        for (String id : BIOMES) {
            List<String> actual = features(id, 9).stream().filter(f -> f.startsWith("minecraft:trees_")).toList();
            assertEquals(trees.containsKey(id) ? List.of("minecraft:" + trees.get(id)) : List.of(), actual, id);
        }
        assertTrue(features(FEN, 9).contains("minecraft:patch_sugar_cane_swamp"));
        assertFalse(features(FEN, 9).contains("minecraft:patch_firefly_bush_near_water"));
        assertTrue(features(DRY_WOODLAND, 9).contains("minecraft:patch_sugar_cane"));
        assertTrue(features(MONSOON_FOREST, 9).contains("minecraft:patch_sugar_cane"));
    }

    @Test void desertTemplatesKeepOresButTheSaltCrustHasNoPlantsOrWells() throws Exception {
        var desert = VanillaAssets.path("biome", "minecraft:desert");
        var nativeSteps = new VanillaAssets().read(desert).getAsJsonObject().getAsJsonArray("features");
        assertFalse(pack.containsKey(desert));
        for (String id : List.of(SALT_FLAT, SEMI_DESERT)) {
            assertFalse(features(id, 4).contains("minecraft:desert_well"));
            assertFalse(features(id, 1).contains("minecraft:lake_lava_surface"));
            assertEquals(nativeSteps.get(6), biome(id).getAsJsonArray("features").get(6));
        }
        assertTrue(features(SALT_FLAT, 9).isEmpty());
        assertTrue(features(SEMI_DESERT, 9).contains("minecraft:patch_cactus_desert"));
    }

    @Test void fenHasCoolLivestockAndTemperateFrogs() {
        assertTrue(spawns(FEN, "creature").containsAll(Set.of("minecraft:frog", "minecraft:cow")));
        for (String tag : List.of("cold_variant_farm_animals", "warm_variant_farm_animals", "warm_variant_frogs", "cold_variant_frogs")) {
            var delta = pack.get("data/minecraft/tags/worldgen/biome/spawns_" + tag + ".json");
            boolean hasFen = delta != null && delta.getAsJsonObject().getAsJsonArray("values").asList().stream()
                    .anyMatch(id -> FEN.equals(id.getAsString()));
            assertEquals(tag.equals("cold_variant_farm_animals"), hasFen, tag);
        }
    }

    @Test void dryTubesOmitDrownedAndKeepOrdinaryCaveSpawns() {
        List<String> monsters = spawns("freshgenerator:lava_tubes", "monster");
        assertFalse(monsters.contains("minecraft:drowned"));
        assertTrue(monsters.containsAll(Set.of("minecraft:zombie", "minecraft:skeleton")));
    }

    @Test void emittedHazeDistinguishesVolcanicHabitats() {
        assertAsh(VOLCANIC_FIELD, "#9c9b98", "minecraft:ash", .003);
        assertAsh("freshgenerator:lava_tubes", "#4a4440", "minecraft:ash", .002);
        assertAsh("freshgenerator:magma_caves", "#5c2d1c", "minecraft:white_ash", .012);
    }

    private static void assertAsh(String id, String fog, String particle, double probability) {
        var attributes = biome(id).getAsJsonObject("attributes");
        assertEquals(fog, attributes.get("minecraft:visual/fog_color").getAsString());
        var particles = attributes.getAsJsonObject("minecraft:visual/ambient_particles");
        assertEquals("append", particles.get("modifier").getAsString());
        var item = particles.getAsJsonArray("argument").get(0).getAsJsonObject();
        assertEquals(particle, item.getAsJsonObject("particle").get("type").getAsString());
        assertEquals(probability, item.get("probability").getAsDouble());
    }
}
