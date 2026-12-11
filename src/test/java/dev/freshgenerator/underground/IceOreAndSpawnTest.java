package dev.freshgenerator.underground;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.freshgenerator.pack.UndergroundCompiler;
import dev.freshgenerator.pack.VanillaAssets;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import static org.junit.jupiter.api.Assertions.*;

class IceOreAndSpawnTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @Test void exactlyTwelveNativeDuplicatesAreReplacedAndOtherVeinsStay() throws Exception {
        var vanilla = new VanillaAssets();
        var nativeBiome = vanilla.read(VanillaAssets.path("biome", "minecraft:ice_caves")).getAsJsonObject();
        Set<String> ores = new HashSet<>();
        for (var step : nativeBiome.getAsJsonArray("features")) for (var entry : step.getAsJsonArray()) {
            String id = entry.getAsString().replace("minecraft:", "");
            if (id.startsWith("ice_cave_ore_")) ores.add(id);
        }
        var targets = ores.stream().filter(id -> id.matches("ice_cave_ore_(coal|iron|copper|gold|diamond)(_.*)?"))
                .collect(Collectors.toSet());
        assertEquals(12, targets.size());
        assertEquals(targets, GeologyOres.REPLACED.stream().filter(id -> id.startsWith("ice_cave_")).collect(Collectors.toSet()));
        assertTrue(ores.stream().anyMatch(id -> id.contains("lapis")));
        assertTrue(ores.stream().anyMatch(id -> id.contains("redstone")));
    }

    @Test void coldVariantSpawnTagExtendsVanillaWithOnlyTheUpperCave() throws Exception {
        var vanilla = new VanillaAssets();
        var path = "data/minecraft/tags/worldgen/biome/spawns_cold_variants_underground.json";
        var nativeValues = vanilla.read(path).getAsJsonObject().getAsJsonArray("values");
        Set<String> nativeBiomes = new HashSet<>();
        nativeValues.forEach(e -> nativeBiomes.add(e.getAsString()));
        assertTrue(nativeBiomes.contains("minecraft:ice_caves"));
        assertFalse(nativeBiomes.contains("freshgenerator:ice_caves"));

        Map<String, JsonElement> entries = new HashMap<>();
        UndergroundCompiler.apply(entries, vanilla);
        var overlay = entries.get(path).getAsJsonObject();
        assertFalse(overlay.get("replace").getAsBoolean());
        assertEquals(java.util.List.of("freshgenerator:ice_caves"),
                overlay.getAsJsonArray("values").asList().stream().map(JsonElement::getAsString).toList());
        assertFalse(entries.containsKey(VanillaAssets.path("biome", "minecraft:ice_caves")));
    }

    @Test void upperAttachesItsOwnColoursParticlesAndSpawnWeights() throws Exception {
        Map<String, JsonElement> entries = new HashMap<>();
        UndergroundCompiler.apply(entries, new VanillaAssets());
        assertFalse(entries.containsKey(VanillaAssets.path("biome", "minecraft:ice_caves")));
        var upper = entries.get(VanillaAssets.path("biome", "freshgenerator:ice_caves")).getAsJsonObject();
        var a = upper.getAsJsonObject("attributes");
        assertEquals("#1b59a3", upper.getAsJsonObject("effects").get("water_color").getAsString());
        assertEquals("#2364ab", a.get("minecraft:visual/fog_color").getAsString());
        assertEquals("#165094", a.get("minecraft:visual/water_fog_color").getAsString());
        var particle = a.getAsJsonObject("minecraft:visual/ambient_particles").getAsJsonArray("argument").get(0).getAsJsonObject();
        assertEquals(0.0028, particle.get("probability").getAsDouble());
        assertEquals("minecraft:snowflake", particle.getAsJsonObject("particle").get("type").getAsString());
        assertEquals("minecraft:music.overworld.frozen_peaks", a.getAsJsonObject("minecraft:audio/background_music")
                .getAsJsonObject("default").get("sound").getAsString());
        var spawns = a.getAsJsonObject("minecraft:gameplay/natural_mob_spawns").getAsJsonObject("argument").getAsJsonObject("spawns_by_category");
        assertFalse(spawns.has("underground_water_creature"));
        Map<String, JsonObject> mobs = new HashMap<>();
        for (var e : spawns.getAsJsonArray("monster")) {
            var mob = e.getAsJsonObject();
            assertNull(mobs.put(mob.get("type").getAsString(), mob));
        }
        for (var e : Map.of("stray", 75, "frostbite", 15, "skeleton", 15).entrySet()) {
            var mob = mobs.get("minecraft:" + e.getKey());
            assertEquals(e.getValue().intValue(), mob.get("weight").getAsInt());
            assertEquals(e.getKey().equals("frostbite") ? 2 : 4, mob.get("count").getAsInt());
        }
        assertFalse(mobs.containsKey("minecraft:slime"));
        assertFalse(mobs.containsKey("minecraft:drowned"));
    }
}
