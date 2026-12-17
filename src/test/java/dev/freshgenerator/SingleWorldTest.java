package dev.freshgenerator;
import com.google.gson.*;
import dev.freshgenerator.pack.*;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipFile;
import static org.junit.jupiter.api.Assertions.*;
class SingleWorldTest {
 private static Map<String,JsonElement> catalog()throws Exception{return WorldgenCatalog.compile(new VanillaAssets());}
 @Test void freshGeneratorReplacesDefaultWithoutAddingAnotherSelectorEntry()throws Exception{var t=catalog().get(WorldgenCatalog.NORMAL_TAG).getAsJsonObject();assertFalse(t.get("replace").getAsBoolean());assertEquals(new JsonArray(),t.get("values"));}
 @Test void nativeNewWorldDefaultUsesTheSameDimensionsAsFreshGenerator()throws Exception{var p=catalog();assertEquals(p.get(VanillaAssets.path("world_preset",WorldgenCatalog.WORLD_ID)),p.get(DefaultWorldCompiler.NORMAL));assertEquals("freshgenerator:highlands_v2",p.get(DefaultWorldCompiler.NORMAL).getAsJsonObject().getAsJsonObject("dimensions").getAsJsonObject("minecraft:overworld").getAsJsonObject("generator").get("settings").getAsString());assertFalse(p.containsKey("data/minecraft/worldgen/noise_settings/overworld.json"),"Existing vanilla save settings must not be overwritten");}
 @Test void currentWorldIncludesEveryDimensionAndTheLatestTerrainImprovements()throws Exception{var f=catalog();var w=f.get(VanillaAssets.path("world_preset",WorldgenCatalog.WORLD_ID));assertEquals(f.get(VanillaAssets.path("world_preset",WorldgenCatalog.CURRENT_SETTINGS)),w);var d=w.getAsJsonObject().getAsJsonObject("dimensions");assertEquals(Set.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end"),d.keySet());assertEquals(WorldgenCatalog.CURRENT_SETTINGS,d.getAsJsonObject("minecraft:overworld").getAsJsonObject("generator").get("settings").getAsString());assertTrue(f.containsKey(CoherentSurfaceCompiler.ROOT+"coherent/height.json"));}
 @Test void onlyAuditedActiveTerrainResourcesChangeAndLegacyResourcesRemainIntact()throws Exception{new EcotoneCompilerTest().onlyThreeExistingResourcesChangeComparedToPublishedTerrainFix();}
 @Test void noOtherSelectionTagReintroducesLegacyModes()throws Exception{var f=catalog();assertEquals(List.of(WorldgenCatalog.NORMAL_TAG),f.keySet().stream().filter(p->p.contains("/tags/worldgen/world_preset/")).toList());String t=f.get(WorldgenCatalog.NORMAL_TAG).toString();for(String n:List.of("balanced","highlands","_v1","_v2"))assertFalse(t.contains(n));}
 @Test void legacyFreshGeneratorNameRemainsTranslated() throws Exception {
  var keys=new java.util.TreeSet<String>();
  keys.add("generator.freshgenerator.world");
  keys.add("generator.freshgenerator.worldgen");
  String prefix="data/freshgenerator/worldgen/biome/";
  for(String file:catalog().keySet()) if(file.startsWith(prefix) && file.endsWith(".json"))
   keys.add("biome.freshgenerator."+file.substring(prefix.length(),file.length()-5).replace('/','.'));
  for(String b:dev.freshgenerator.core.LandBiomeRules.BIOMES)assertTrue(keys.contains("biome."+b.replace(':','.')));
  for(String b:List.of("ice_caves","magma_caves","lava_tubes"))assertTrue(keys.contains("biome.freshgenerator."+b));
  for(String b:TreePackCompiler.BLOCKS)keys.add("block.freshgenerator."+b);
  keys.addAll(List.of(
   "options.freshgenerator.particles",
   "screen.freshgenerator.particles.title",
   "options.freshgenerator.blocks",
   "options.freshgenerator.leaves.enabled",
   "options.freshgenerator.leaves.enabled.tooltip",
   "options.freshgenerator.leaves.amount",
   "options.freshgenerator.leaves.distance",
   "options.freshgenerator.rain.enabled",
   "options.freshgenerator.rain.enabled.tooltip",
   "options.freshgenerator.rain.density",
   "options.freshgenerator.rain.distance",
   "options.freshgenerator.rain.splashes",
   "options.freshgenerator.fireflies.enabled",
   "options.freshgenerator.fireflies.amount",
   "options.freshgenerator.fireflies.distance",
   "options.freshgenerator.reset",
   "worldeditor.freshgenerator.title",
   "worldeditor.freshgenerator.tab.intended",
   "worldeditor.freshgenerator.tab.terrain",
   "worldeditor.freshgenerator.tab.climate",
   "worldeditor.freshgenerator.tab.trees",
   "worldeditor.freshgenerator.tab.villages",
   "worldeditor.freshgenerator.tab.biomes",
   "worldeditor.freshgenerator.tab.compat",
   "worldeditor.freshgenerator.badge.intended",
   "worldeditor.freshgenerator.badge.custom",
   "worldeditor.freshgenerator.reset_intended",
   "worldeditor.freshgenerator.reset_intended.tooltip",
   "worldeditor.freshgenerator.preview.external_terrain",
   "worldeditor.freshgenerator.preview.external_living_on",
   "worldeditor.freshgenerator.preview.external_living_off",
   "worldeditor.freshgenerator.intended.banner_default",
   "worldeditor.freshgenerator.intended.banner_custom",
   "worldeditor.freshgenerator.intended.desc",
   "worldeditor.freshgenerator.intended.apply_btn",
   "worldeditor.freshgenerator.intended.quick_jump",
   "worldeditor.freshgenerator.summary.terrain_yield",
   "worldeditor.freshgenerator.summary.terrain_fg",
   "worldeditor.freshgenerator.summary.climate",
   "worldeditor.freshgenerator.summary.trees_on",
   "worldeditor.freshgenerator.summary.trees_off",
   "worldeditor.freshgenerator.summary.villages",
   "worldeditor.freshgenerator.terrain.yield_warning",
   "worldeditor.freshgenerator.terrain.mountains",
   "worldeditor.freshgenerator.terrain.mountains.tooltip",
   "worldeditor.freshgenerator.terrain.mountain_height",
   "worldeditor.freshgenerator.terrain.mountain_height.tooltip",
   "worldeditor.freshgenerator.terrain.foothills",
   "worldeditor.freshgenerator.terrain.foothills.tooltip",
   "worldeditor.freshgenerator.terrain.relief_contrast",
   "worldeditor.freshgenerator.terrain.relief_contrast.tooltip",
   "worldeditor.freshgenerator.terrain.flooding",
   "worldeditor.freshgenerator.terrain.flooding.tooltip",
   "worldeditor.freshgenerator.terrain.hydrology",
   "worldeditor.freshgenerator.terrain.hydrology.tooltip",
   "worldeditor.freshgenerator.terrain.soft_ceiling",
   "worldeditor.freshgenerator.terrain.soft_ceiling.tooltip",
   "worldeditor.freshgenerator.climate.temp_offset",
   "worldeditor.freshgenerator.climate.temp_offset.tooltip",
   "worldeditor.freshgenerator.climate.moisture_offset",
   "worldeditor.freshgenerator.climate.moisture_offset.tooltip",
   "worldeditor.freshgenerator.climate.zone_scale",
   "worldeditor.freshgenerator.climate.zone_scale.tooltip",
   "worldeditor.freshgenerator.climate.stretch_x",
   "worldeditor.freshgenerator.climate.stretch_x.tooltip",
   "worldeditor.freshgenerator.climate.stretch_z",
   "worldeditor.freshgenerator.climate.stretch_z.tooltip",
   "worldeditor.freshgenerator.climate.cooling_y",
   "worldeditor.freshgenerator.climate.cooling_y.tooltip",
   "worldeditor.freshgenerator.climate.snow_line",
   "worldeditor.freshgenerator.climate.snow_line.tooltip",
   "worldeditor.freshgenerator.trees.enabled",
   "worldeditor.freshgenerator.trees.enabled.tooltip",
   "worldeditor.freshgenerator.trees.height",
   "worldeditor.freshgenerator.trees.height.tooltip",
   "worldeditor.freshgenerator.trees.live_growth",
   "worldeditor.freshgenerator.trees.live_growth.tooltip",
   "worldeditor.freshgenerator.trees.self_seeding",
   "worldeditor.freshgenerator.trees.self_seeding.tooltip",
   "worldeditor.freshgenerator.trees.species_header",
   "worldeditor.freshgenerator.trees.all_100",
   "worldeditor.freshgenerator.trees.all_0",
   "worldeditor.freshgenerator.trees.species_slider.tooltip",
   "worldeditor.freshgenerator.species.oak",
   "worldeditor.freshgenerator.species.dark_oak",
   "worldeditor.freshgenerator.species.birch",
   "worldeditor.freshgenerator.species.poplar",
   "worldeditor.freshgenerator.species.spruce",
   "worldeditor.freshgenerator.species.pine",
   "worldeditor.freshgenerator.species.jungle",
   "worldeditor.freshgenerator.species.acacia",
   "worldeditor.freshgenerator.species.cherry",
   "worldeditor.freshgenerator.species.mangrove",
   "worldeditor.freshgenerator.species.pale_oak",
   "worldeditor.freshgenerator.species.azalea",
   "worldeditor.freshgenerator.villages.size",
   "worldeditor.freshgenerator.villages.size.tooltip",
   "worldeditor.freshgenerator.villages.mode.vanilla",
   "worldeditor.freshgenerator.villages.mode.compact",
   "worldeditor.freshgenerator.villages.mode.intended",
   "worldeditor.freshgenerator.villages.mode.metropolis",
   "worldeditor.freshgenerator.villages.frequency",
   "worldeditor.freshgenerator.villages.frequency.tooltip",
   "worldeditor.freshgenerator.villages.roads",
   "worldeditor.freshgenerator.villages.roads.tooltip",
   "worldeditor.freshgenerator.villages.details",
   "worldeditor.freshgenerator.villages.details.tooltip",
   "worldeditor.freshgenerator.biomes.all",
   "worldeditor.freshgenerator.biomes.geology_ores",
   "worldeditor.freshgenerator.biomes.geology_ores.tooltip",
   "worldeditor.freshgenerator.biomes.snow_system",
   "worldeditor.freshgenerator.biomes.snow_system.tooltip",
   "worldeditor.freshgenerator.biomes.fg_land",
   "worldeditor.freshgenerator.biomes.fg_land.tooltip",
   "worldeditor.freshgenerator.biomes.fg_caves",
   "worldeditor.freshgenerator.biomes.fg_caves.tooltip",
   "worldeditor.freshgenerator.biomes.decor_header",
   "worldeditor.freshgenerator.biomes.search",
   "worldeditor.freshgenerator.biomes.search_hint",
   "worldeditor.freshgenerator.biomes.enable_biome_all",
   "worldeditor.freshgenerator.biomes.clear_all_disabled",
   "worldeditor.freshgenerator.decor.surface_debris",
   "worldeditor.freshgenerator.decor.surface_debris.tooltip",
   "worldeditor.freshgenerator.decor.understory",
   "worldeditor.freshgenerator.decor.understory.tooltip",
   "worldeditor.freshgenerator.decor.ground_flora",
   "worldeditor.freshgenerator.decor.ground_flora.tooltip",
   "worldeditor.freshgenerator.decor.fungi_litter",
   "worldeditor.freshgenerator.decor.fungi_litter.tooltip",
   "worldeditor.freshgenerator.decor.hydro_decor",
   "worldeditor.freshgenerator.decor.hydro_decor.tooltip",
   "worldeditor.freshgenerator.decor.cave_decor",
   "worldeditor.freshgenerator.decor.cave_decor.tooltip",
   "worldeditor.freshgenerator.decor.off_global",
   "worldeditor.freshgenerator.compat.detected_count",
   "worldeditor.freshgenerator.compat.autoconfig",
   "worldeditor.freshgenerator.compat.autoconfig.tooltip",
   "worldeditor.freshgenerator.compat.autoconfig_done",
   "worldeditor.freshgenerator.compat.autoconfig_noop",
   "worldeditor.freshgenerator.compat.yield_terrain",
   "worldeditor.freshgenerator.compat.yield_terrain.tooltip",
   "worldeditor.freshgenerator.compat.living_on_foreign",
   "worldeditor.freshgenerator.compat.living_on_foreign.tooltip",
   "worldeditor.freshgenerator.compat.terrablender",
   "worldeditor.freshgenerator.compat.terrablender.tooltip",
   "worldeditor.freshgenerator.compat.yield_structures",
   "worldeditor.freshgenerator.compat.yield_structures.tooltip",
   "worldeditor.freshgenerator.compat.list_header",
   "worldeditor.freshgenerator.compat.none_detected",
   "worldeditor.freshgenerator.compat.note.terrain",
   "worldeditor.freshgenerator.compat.note.bigglobe",
   "worldeditor.freshgenerator.compat.note.terrablender",
   "worldeditor.freshgenerator.compat.note.naturesspirit",
   "worldeditor.freshgenerator.compat.note.decor_ok",
   "worldeditor.freshgenerator.compat.note.trees",
   "worldeditor.freshgenerator.compat.note.structures",
   "worldeditor.freshgenerator.compat.note.seasons",
   "worldeditor.freshgenerator.compat.note.perf_ok"
  ));
  for(String l:List.of("en_us","ru_ru"))try(var in=getClass().getResourceAsStream("/assets/freshgenerator/lang/"+l+".json")){
   assertNotNull(in);
   var j=JsonParser.parseString(new String(in.readAllBytes(),StandardCharsets.UTF_8)).getAsJsonObject();
   assertEquals(keys,new java.util.TreeSet<>(j.keySet()));
   for(String key:keys)assertFalse(j.get(key).getAsString().isBlank(),l+" "+key);
   assertEquals("FreshGenerator",j.get("generator.freshgenerator.world").getAsString());
   assertEquals("FreshGenWorld",j.get("generator.freshgenerator.worldgen").getAsString());
  }
 }
 @Test void rarityAndOtherModsRegistriesAreNotReplaced()throws Exception{for(String p:catalog().keySet()){if(OceanStructureTest.REVIEWED.contains(p)||HydrologyCompiler.DECOR.contains(p)||VillageStructureCompiler.SETS.contains(p)||VillageStructureCompiler.FEATURES.contains(p)||VolcanicVentCompiler.FILES.contains(p)||UndergroundCompiler.FILES.contains(p)||dev.freshgenerator.pack.LandBiomeCompiler.FILES.contains(p)||TreePackCompiler.FILES.contains(p))continue;assertTrue(p.startsWith("data/freshgenerator/")||p.equals(WorldgenCatalog.NORMAL_TAG)||p.equals(WorldgenCatalog.TERRABLENDER_OVERWORLD_TAG)||p.equals(DefaultWorldCompiler.NORMAL),p);for(String r:List.of("biome","structure","structure_set","placed_feature","feature"))assertFalse(p.contains("/worldgen/"+r+"/"),p);}}
 @Test void catalogIsDeterministicAndPublishedMapCannotBeMutated()throws Exception{var f=catalog();assertEquals(f,catalog());assertThrows(UnsupportedOperationException.class,f::clear);}
}
