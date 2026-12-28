"""Check the selected Minecraft package against the published 0.9.0 release JAR.

Package and emitted-graph contract only; native measurements are separate
(FreshGenerator-Workspace/caves-0.9.0-2026-11-18, labels v091-*).
"""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
from zipfile import BadZipFile, ZipFile

ROOT = Path(__file__).resolve().parent.parent
VERSION = '1.0.7+Release'
MINECRAFT_VERSION = '26.4.1'
API_FLOORS = {'26.4': '>=0.169.0', '26.4.1': '>=0.170.0'}
CANDIDATE = ROOT / f'build/libs/FreshGenerator-Fabric-{MINECRAFT_VERSION}-{VERSION}.jar'
BASELINE = ROOT.parent / 'FreshGenerator-Workspace/release-0.9.1/baseline-0.9.0-alpha.1.jar'
DIST_BASELINE = ROOT / 'dist/FreshGenerator-Fabric-26.3-0.9.0-alpha.1.jar'
BASELINE_MANIFEST = ROOT / 'scripts/fixtures/baseline-0.9.0-manifest.json'
BASELINE_MANIFEST_SHA = '2bb6ef6de68cdae4d99e6c1847baba940383595c9f88fca17f0cf195112cea71'
BASELINE_ENV = 'FRESHGENERATOR_BASELINE'
BASELINE_SHA = 'ac9423cca905034f83af66564168b52ec428a65f1ece8c0984709fc184e6981c'
P = 'freshgenerator:highlands_v2/'
DATA = 'data/freshgenerator/worldgen/density_function/highlands_v2/'
CLASS = 'dev/freshgenerator/'
MANIFEST = 'freshgenerator-worldgen-manifest.json'
OCEAN = 'data/freshgenerator/worldgen/noise/highlands_v2/ocean/'
KARST_ADDED = ('ramp_local_depth', 'pothole_depth', 'pothole_shift_cross', 'pothole_shift_plan', 'pothole_noise', 'doline_noise', 'junction_sin',
               'plan_a_distance', 'plan_b_distance', 'plan_a_grad2', 'plan_b_grad2', 'plan_a_gx', 'plan_a_gz', 'plan_b_gx', 'plan_b_gz',
               'plan_a_inverse_gradient', 'plan_b_inverse_gradient', 'plan_a_nx', 'plan_a_nz', 'plan_b_nx', 'plan_b_nz',
               'pothole_phase', 'junction_det', 'junction_inverse_det', 'junction_dx', 'junction_dz', 'pothole_junction_noise', 'doline_junction_noise',
               'junction_sin_at') + tuple(f + s for f in ('plan_a', 'plan_b') for s in ('_jgx', '_jgz', '_jgrad2', '_inverse_gradient_at'))
OCEAN_NODES = ('basin_mask', 'deep', 'mount_noise', 'province', 'province_neg', 'raw', 'relief', 'ridge_line', 'ridge_mask', 'size',
               'size_noise', 'trench_line')
ADDED = frozenset({DATA + 'karst/' + n + '.json' for n in KARST_ADDED}
                  | {DATA + 'ocean/' + n + '.json' for n in OCEAN_NODES}
                  | {OCEAN + n + '.json' for n in ('mount', 'province', 'ridge', 'size', 'swell', 'trench')}
                  | {DATA + 'landscape/' + n + '.json' for n in ('coast_cap', 'coast_profile', 'ocean_relief', 'dry_weight', 'dry_floor')}
                  # altitude belts (user request 01.12, audit of 9d73e920): one belt index for the lookup erosion, weirdness and humidity
                  | {DATA + 'landscape/massif/' + n + '.json' for n in ('interior', 'form', 'peaks', 'peaks_noise', 'size', 'size_noise', 'massif',
                                                                     'belt_offset', 'belt_height', 'belt_rough', 'belt_zone', 'belt_abs_w', 'belt_erosion_floor', 'belt_middle',
                                                                     'belt_temperature', 'belt_erosion', 'belt_ridges', 'belt_moisture_in', 'belt_depth', 'routed_erosion', 'routed_ridges')}
                  | {'data/freshgenerator/worldgen/noise/highlands_v2/landscape/' + n + '.json' for n in ('massif_peaks', 'massif_size', 'massif_treeline')}
                  | {DATA + 'landscape/climate/' + n + '.json' for n in ('highland_band', 'highland_moisture_floor', 'highland_moisture_cap', 'highland_moisture', 'boreal_moisture_floor', 'boreal_fringe_floor', 'boreal_moisture',
                                                                         'cold_coast_floor', 'coast_erosion', 'frozen_moisture_cap', 'frozen_moisture', 'frozen_erosion', 'frozen_windswept', 'forest_moisture')}
                  | {'data/freshgenerator/worldgen/structure_set/' + n + '.json' for n in ('ocean_monuments', 'ocean_ruins', 'shipwrecks')}
                  | {CLASS + n for n in ('core/TerrainRepair.class', 'core/OceanFloor.class', 'core/OceanEcology.class',
                                         'core/OceanEcology$Community.class', 'core/OceanEcology$Ground.class', 'ocean/OceanEnvironment.class', 'cave/NativeCarverSwitch.class', 'cave/DebugFields.class', 'forest/ForestEnvironment$MixKey.class')})
CHANGED = frozenset({'data/freshgenerator/worldgen/noise/highlands_v2/karst/doline.json', DATA + 'karst/pothole.json', DATA + 'karst/doline.json', DATA + 'karst/pothole_allow.json', DATA + 'landscape/coast_height.json',
                     DATA + 'landscape/giant.json', DATA + 'landscape/uplift.json', DATA + 'landscape/height_unguarded.json', DATA + 'regions/biome_vegetation.json', DATA + 'regions/biome_temperature.json', DATA + 'coherent/height.json', 'data/freshgenerator/worldgen/material_rule/highlands_v2/biome_surface.json', 'data/freshgenerator/worldgen/material_rule/highlands_v2/under_biome_surface.json', CLASS + 'core/ForestComposition.class', CLASS + 'core/ForestEcology.class', CLASS + 'forest/NativeTreeGrowth.class', CLASS + 'forest/NativeForestPalette.class', DATA + 'landscape/climate/biome_continents.json', 'data/freshgenerator/worldgen/noise_settings/highlands_v2.json', 'data/freshgenerator/worldgen/material_rule/highlands_v2/surface.json', CLASS + 'core/KarstModel.class', CLASS + 'core/GlacialIce.class', CLASS + 'ice/GlacialSurface$Environment.class', CLASS + 'ice/GlacialSurface.class', CLASS + 'forest/ForestEnvironment.class', CLASS + 'core/LandscapeMaterials$Cover.class',
                     CLASS + 'mixin/ForestPlacementMixin.class',
                     # FG-05: these three adapters now delegate world selection to FreshWorld.
                     CLASS + 'mixin/GlacialIcebergMixin.class', CLASS + 'mixin/VillageFarmSupportMixin.class',
                     CLASS + 'village/VillageLakeGuard.class',
                     CLASS + 'core/LandscapeMaterials.class', CLASS + 'mixin/CaveCarverMixin.class', CLASS + 'surface/EcotonePolicy.class',
                     CLASS + 'surface/EcotoneSurfaceRule$1.class', CLASS + 'surface/EcotoneSurfaceRule$2.class',
                     CLASS + 'surface/EcotoneSurfaceRule.class', CLASS + 'village/VillageTerrainModel.class', CLASS + 'core/ForestEcotone.class',
                     CLASS + 'core/ForestEcotone$Pool.class', CLASS + 'core/ForestEcotone$Share.class', 'fabric.mod.json'})


# 0.10 water on land (docs/hydrology-1.0.md): drainage network terrain, river slice and trench removal.
HYDRO_ADDED = frozenset({DATA + n + '.json' for n in ('coherent/terrain', 'hydrology/biome_ridges', 'hydrology/dry_banks', 'hydrology/ridges_folded_terrain')}
                        | {CLASS + 'mixin/ChunkGeneratorHydrologyMixin.class', CLASS + 'mixin/NoiseChunkHydrologyMixin.class'}
                        # audit 23.11: lake ice per water body, river biomes in /locate, no village on the water
                        | {CLASS + 'mixin/' + n + '.class' for n in ('SnowAndFreezeMixin', 'BiomeSourceRiverMixin', 'VillageWaterMixin',
                                                                     'StructureStateMixin', 'StructureSetsMixin')}
                        # creeks 23.11: water disks stay on the bed and edge of their water
                        | {CLASS + 'mixin/DiskFeatureMixin.class'}
                        # audit 24.11: cached fallback biomes (explorer maps), lake decision in play
                        | {CLASS + 'mixin/ServerLevelBiomeMixin.class'}
                        # speed-up 23.11: per-world memo of the forest adapter's biome and height reads
                        | {CLASS + 'forest/ForestWorldMemo.class', CLASS + 'surface/EcotoneSurfaceRule$Column.class'}
                        | {'data/freshgenerator/worldgen/feature/hydro_decor.json', 'data/freshgenerator/worldgen/placed_feature/hydro_decor.json'})
# code audit 24.11: broken generation invariants reported once instead of a crash; licence texts in the JAR
CODE_AUDIT_ADDED = frozenset({CLASS + 'core/Diagnostics.class', CLASS + 'forest/NativeForestPalette$Ops.class', 'LICENSE_freshgenerator', 'NOTICE_freshgenerator.md',
                              # audit 01.12: waits for another thread's tile or plan without running other chunks' tasks
                              CLASS + 'core/Waits.class', CLASS + 'core/Waits$1.class'})
HYDRO_PACKAGES = (CLASS + 'core/hydro/', CLASS + 'hydrology/')
# 0.10 villages and roads (user request 24.11): adapted village and outpost sets, the road feature and its classes.
ROAD_PACKAGES = (CLASS + 'road/', CLASS + 'core/road/')
ROAD_ADDED = frozenset({'data/freshgenerator/worldgen/structure_set/' + n + '.json' for n in ('villages', 'pillager_outposts')}
                       | {'data/freshgenerator/worldgen/' + r + '/village_roads.json' for r in ('feature', 'placed_feature')}
                       | {CLASS + 'village/' + n + '.class' for n in ('VillageExpansion','VillageExpansion$Limits',
                           'VillageDetails','VillageDetails$Tagged','VillageResidents','VillageDistrict','VillageHousing','VillageFixtures',
                           'VillagePassages')}
                       | {CLASS + 'mixin/' + n + '.class' for n in ('VillageJigsawDepthMixin','VillageJigsawPlotMixin','VillageDetailsMixin','VillageOakMixin','VillageOccupancyMixin')}
                       # code audits 25.11: no native lava lake on a road
                       | {CLASS + 'mixin/RoadLakeMixin.class', CLASS + 'mixin/RoadLanternMixin.class'}
                       # audit 28.11 places: retaining walls of hillside village plots (VillageTerrainPlan.wall)
                       | {CLASS + 'mixin/VillageWallMixin.class'}
                       # user request 28.11: taller ice spikes in the current world
                       | {CLASS + 'mixin/TallIceSpikeMixin.class', CLASS + 'ice/TallIceSpikes.class'}
                       # user request 30.11: underground aquifer pools keep a rim instead of spilling into the cave
                       | {CLASS + 'mixin/CavePoolMixin.class'}
                       # audit 30.11: template palettes fill their block lists safely when villages are planned side by side
                       | {CLASS + 'mixin/TemplatePaletteMixin.class'}
                       # audit 01.12: no village on steep ground, no house over a drop (VillageSite); roads planned ahead
                       | {CLASS + 'village/VillageSite.class', CLASS + 'mixin/RoadAheadMixin.class'}
                       # iter52: keep hillside/edge village farm & trough water watertight without moving crops
                       | {CLASS + 'village/VillageWaterContain.class', CLASS + 'mixin/VillageWaterContainMixin.class'}
                       # user 30.11: the voids of each chunk after its noise, for the cave lakes across chunk borders
                       | {CLASS + 'mixin/CaveVoidsMixin.class'}
                       # user request 26.11: volcanic vents instead of the native surface lava lakes
                       | {'data/freshgenerator/worldgen/' + r + '/volcanic_vent.json' for r in ('feature', 'placed_feature')}
                       | {CLASS + n + '.class' for n in ('volcano/VolcanicVents', 'core/volcano/VolcanicVent', 'core/volcano/VolcanicVent$Kind')})
# World 1.0 (user request 26.11, docs/world-1.0.md): mountain ranges, desert relief, escarpments, volcanoes and craters,
# ecotone borders, the deeper world and its caves. New resources live under their own prefixes; the classes are the
# landform package, their core models and two mixins.
WORLD_PREFIXES = tuple(DATA + p for p in ('landscape/range/', 'landscape/desert/', 'landscape/escarpment/', 'karst/speleo/')) \
    + tuple('data/freshgenerator/worldgen/noise/highlands_v2/' + p for p in ('landscape/range/', 'landscape/desert/', 'landscape/escarpment/', 'karst/speleo/'))
WORLD_ADDED = frozenset({'data/freshgenerator/dimension_type/overworld.json', DATA + 'landscape/pre_landform.json',
                         DATA + 'landscape/relief_shape.json', DATA + 'landscape/climate/frozen_moisture_base.json',
                         DATA + 'landscape/climate/zone_temperature_unstretched.json', DATA + 'landscape/climate/surface_temperature_base.json',
                         DATA + 'landscape/climate/ecotone_noise.json', DATA + 'landscape/climate/local_relief.json',
                         'data/freshgenerator/worldgen/noise/highlands_v2/landscape/climate/ecotone_noise.json'}
                        | {CLASS + 'mixin/ChunkClimateBufferMixin.class'}
                        # user request 29.11: the deep ocean (abyss target floor, read-once root, cut) and monuments on the floor
                        | {DATA + 'ocean/' + n + '.json' for n in ('abyss', 'base', 'cut')}
                        | {CLASS + n + '.class' for n in ('mixin/MonumentFloorMixin', 'mixin/MonumentRoomsMixin', 'ocean/MonumentFloor')}
                        # audit 29.11: mountain ranges keep their raw height above the remap (backbone weight on range uplift)
                        | {DATA + 'landscape/' + n + '.json' for n in ('relief_shape_base', 'relief_shape_range_t')})
WORLD_PACKAGES = (CLASS + 'landform/', CLASS + 'core/Landforms', CLASS + 'core/LandformMaterials', CLASS + 'core/CaveRooms', CLASS + 'core/CaveHalls',
                  CLASS + 'core/DuneField', CLASS + 'core/GradientNoise', CLASS + 'core/MountainRanges',
                  CLASS + 'mixin/DeepWorldMixin', CLASS + 'mixin/DeepLavaMixin', CLASS + 'mixin/DeepStructureMixin',
                  CLASS + 'mixin/BadlandsPillarMixin',
                  # user request 28.11: height distribution of the land (monotonic remap of the raw height)
                  CLASS + 'core/ReliefShape',
                  # user request 08.12: rock strata of steep faces by geological province
                  CLASS + 'core/Strata',
                  # iter49 cleanup (09.12): shared lock-free cell cache for coast-form models
                  CLASS + 'core/CellMemo')
WORLD_CHANGED = frozenset({DATA + 'karst/' + n + '.json' for n in ('floor_guard', 'level_deep_tube', 'level_main_tube', 'network')}
                           | {DATA + 'landscape/' + n + '.json' for n in ('height_excess', 'height_limited')}
                           # user's world 28.11: inclined cave entrances open to the sky where their roof would be thin
                           | {DATA + 'karst/ramp.json'}
                           # user request 29.11: the sea part of the coastal floor follows the deep ocean (land part unchanged)
                           | {DATA + 'landscape/coastal_floor.json'}
                           | {CLASS + 'mixin/GlacialSurfaceMixin.class'}
                           | {DATA + 'landscape/climate/surface_temperature.json', 'data/minecraft/worldgen/world_preset/normal.json'}
                           | {'data/freshgenerator/worldgen/world_preset/' + n + '.json' for n in ('highlands_v2', 'world')}
                           # Only the dry surface transition on windswept hills, above sea level.
                           | {'data/freshgenerator/worldgen/material_rule/highlands_v2/biome_surface/windswept_hills.json'}
                           # user request 02.12: the floors and walls of the cracks of the rifts, at every depth (first rule)
                           | {'data/freshgenerator/worldgen/material_rule/highlands_v2/material_root.json'})
# The underground and the ocean 1.0 (user request 30.11, docs/underworld-ocean-1.0.md): ores by geology, cave biomes,
# depth tiers, underground water and the ocean. New resources under their own names; the classes are the underground
# package, its pure core models and their mixins.
UNDERGROUND_ADDED = frozenset({'data/freshgenerator/worldgen/' + r + '/' + n + '.json'
                               for r in ('feature', 'placed_feature') for n in ('geology_ores', 'cave_decor', 'surface_debris')}
                              | {'data/minecraft/tags/worldgen/biome/is_overworld.json',
                                 'data/minecraft/tags/worldgen/biome/spawns_cold_variants_underground.json'})
UNDERGROUND_PREFIXES = ('data/freshgenerator/worldgen/biome/',)
# Transitional land biomes from vanilla blocks (user request 03.12, core/LandBiomeRules, LandBiomeCompiler): the biomes share
# the prefix above; the gameplay tags they join and their rules are listed here.
LAND_BIOME_ADDED = frozenset({'data/minecraft/tags/worldgen/biome/' + t + '.json'
                              for t in ('is_forest', 'is_mountain', 'spawns_cold_variant_farm_animals', 'spawns_gold_rabbits',
                                        'spawns_warm_variant_farm_animals', 'spawns_warm_variant_frogs')}
                             | {CLASS + 'core/LandBiomeRules.class'}
                             # fjords (user request 04.12): the drowned troughs of cold high coasts, a pure core model
                             | {CLASS + 'core/Fjords' + s + '.class' for s in ('', '$Fjord', '$Inputs')}
                             # coast forms (user request 04.12): skerries, karst towers, coral reefs and atolls, pure core models
                             | {CLASS + 'core/' + c + '.class' for c in ('CoastForms', 'CoastForms$Inputs', 'CoastForms$OpenSea', 'CoastForms$OpenSea$Ground',
                                                                    'CoastForms$UpliftCorner',
                                                                    'Skerries', 'Skerries$Islet', 'Skerries$Site',
                                                                    'TowerKarst', 'TowerKarst$Province', 'TowerKarst$Tower',
                                                                    'CoralReefs', 'CoralReefs$Atoll', 'CoralReefs$Reef')}
                             # cliffed coasts (user request 08.12): wave-cut benches and sea stacks, a pure core model
                             | {CLASS + 'core/' + c + '.class' for c in ('SeaCliffs', 'SeaCliffs$Site', 'SeaCliffs$Stack')}
                             # the snow line (user request 05.12): snow and ice by zone climate and height, not by biome; the
                             # client draws the server's snow line (corners of each chunk sent with it)
                             | {CLASS + n + '.class' for n in ('core/SnowLine', 'mixin/LevelSnowMixin', 'mixin/PlayerChunkSenderMixin',
                                                               'mixin/client/ClientLevelSnowMixin', 'client/ClientSnow', 'client/FreshGeneratorClient')}
                             # Distant Horizons 3.4.0 compatibility (09.12): compile frozen long-range nodes through the world's compiler
                             | {CLASS + 'mixin/DensityFunctionCompilerMixin.class'}
                             # iter48-50 speed & C2ME safety (09.12): bit-exact SplineFunction, sky-clipped doFill, banded getBaseHeight, material-rule pruning, own-chunk CaveVoids release, 2D Perlin slice, flat 2D DAG compiler, uniform aquifer slab
                             | {CLASS + 'mixin/' + m + '.class' for m in (
                                 'SplineFunctionMixin', 'NoiseBasedAquiferAccessor', 'NoiseBasedChunkGeneratorMixin',
                                 'MaterialRuleContextExtAccessor', 'BiomeConditionMixin', 'NotConditionMixin',
                                 'ConditionRuleMixin', 'SequenceRuleMixin', 'OreVeinRuleMixin', 'CaveVoidsReleaseMixin',
                                 'GradientNoiseAccessor', 'NoiseStackLayerAccessor', 'NoiseStackPerlinMixin',
                                 'NoiseBasedAquiferMixin', 'FreshMixinPlugin', 'DhChunkHashMixin', 'RangeChoiceSamplerAccessor', 'RangeChoiceConstSamplerAccessor',
                                 'RoundSamplerAccessor', 'RoundIntSamplerAccessor', 'ShiftBSamplerAccessor',
                                 'GradientClampedAccessor')})
LAND_BIOME_CHANGED = frozenset({'assets/freshgenerator/lang/' + l + '.json' for l in ('en_us', 'ru_ru')}
                               # the dryness of a hot zone holds on its cool domes too (inverted biomes, 03.12)
                               | {DATA + 'landscape/climate/lookup_moisture.json'}
                               # iter51: four transitional land biomes + cloud_forest join ForestHabitat / ForestEcotone
                               | {CLASS + 'core/ForestHabitat.class'})
UNDERGROUND_PACKAGES = (CLASS + 'underground/', CLASS + 'core/Kimberlite', CLASS + 'core/CoalSeams', CLASS + 'core/Craton',
                        CLASS + 'core/Dolines', CLASS + 'core/LavaTubes',
                        CLASS + 'mixin/GeologyOreMixin', CLASS + 'mixin/CaveBiomeListMixin',
                        CLASS + 'mixin/StructureCaveBiomeMixin')
HYDRO_CHANGED = frozenset({DATA + n + '.json' for n in ('base_offset', 'cave_access/land', 'coherent/surface_density', 'preliminary_surface_level',
                                                         'karst/entrance_allow', 'karst/entrance_deep', 'karst/entrance_depth', 'karst/entrance_flare',
                                                         'karst/ramp_centre', 'karst/ramp_depth', 'karst/roof_guard')}
                          | {CLASS + 'FreshGenerator.class', 'freshgenerator.mixins.json'}
                          # audit 23.11: village grading reads the water level of rivers and lakes
                          | {CLASS + 'village/VillageTerrainPlan.class'})


# 0.10 climate shape (user request 23.11): underground climate follows the surface, meandering climate borders
# (domain-warp layers), island climate over zone temperature and biome moisture.
CLIMATE_WARPS = ('warp_large', 'warp_mid', 'warp_fine', 'warp_detail')
CLIMATE_ADDED = frozenset({DATA + 'landscape/climate/' + w + '_' + a + '.json' for w in CLIMATE_WARPS for a in 'xz'}
                          | {'data/freshgenerator/worldgen/noise/highlands_v2/landscape/climate/' + w + '_' + a + '.json' for w in CLIMATE_WARPS for a in 'xz'}
                          # user 05.12: the altitude cooling reads a height jittered by a local climate noise (no ruled belts)
                          | {DATA + 'landscape/climate/cooling_height.json', 'data/freshgenerator/worldgen/noise/highlands_v2/landscape/climate/cooling_jitter.json'}
                          | {DATA + 'landscape/climate/zone_temperature_local.json', DATA + 'landscape/climate/biome_moisture_local.json',
                             # audit 02.12: the raw coastal biome continentalness, before the ranges raise it
                             DATA + 'landscape/climate/surface_continents_point.json'}
                          # code audit 01.12 (06 2.3): the forest temperature with the island offset
                          | {DATA + 'landscape/climate/forest_temperature.json'}
                          | {DATA + 'landscape/climate/warp_field_' + a + '.json' for a in 'xz'}
                          | {DATA + 'landscape/climate/dither_' + f + '.json' for f in ('temperature', 'moisture')}
                          | {'data/freshgenerator/worldgen/noise/highlands_v2/landscape/climate/' + d + '_' + f + '.json'
                             for d in ('dither_coarse', 'dither_fine', 'dither_detail') for f in 'tm'})
CLIMATE_PACKAGES = (CLASS + 'climate/', CLASS + 'core/IslandClimate', CLASS + 'core/NodeTable')
# World-coupled 3D wind, free falling leaves/needles, and multi-spectrum physical rain (26.4).
# Archived clouds/sky/weather-fronts/audio remain strictly excluded outside src/.
LEAVES_WIND_TEXTURES = {
    **{'assets/freshgenerator/textures/particle/' + n + '.png': 16 for n in (
        'leaf_broad', 'leaf_oval', 'leaf_small', 'leaf_petal', 'falling_needle')},
    'assets/freshgenerator/textures/particle/azalea_firefly.png': 32,
    'assets/freshgenerator/textures/weather/raindrops.png': 128,
}
# Server-side wildflower cohort placement & dispersal using native vanilla flower blocks (no 3D flower models/assets).
FLOWER_PACKAGES = (CLASS + 'flower/',)
FLOWER_REQUIRED = {CLASS + name + '.class' for name in ('flower/FlowerKind', 'flower/FlowerLife')}
LEAVES_WIND_CLIENT_MIXINS = (
    'ClientLevelRainSplashMixin', 'CreateWorldScreenMixin', 'FallingParticlesLeavesBlockMixin',
    'OptionsScreenParticlesMixin', 'ParticleEngineRejectMixin',
    'WeatherEffectRendererMixin', 'WeatherRenderStateMixin',
    'WorldCreationUiStateMixin', 'WorldListEntryRecreateMixin', 'WorldTypeEntryMixin',
)
WORLD_EDITOR_CLIENT_PREFIXES = (
    CLASS + 'client/FreshWorldEditorScreen',
    CLASS + 'client/FreshWorldPresetEditor',
    CLASS + 'client/FreshWorldUiBridge',
    CLASS + 'client/ModCompatDetector',
)
WORLD_EDITOR_ADDED = frozenset({
    'data/terrablender/tags/dimension_type/overworld_regions.json',
    CLASS + 'forest/ForestEnvironment$1.class',
    CLASS + 'mixin/DedicatedServerTemplateMixin.class',
    CLASS + 'mixin/MinecraftServerWorldConfigMixin.class',
    CLASS + 'mixin/TerraBlenderCompatMixin.class',
    CLASS + 'mixin/VillageWaterMixin$1.class',
})
# 26.4.1: fit bamboo and garden patches, finalize centre-chunk support during FEATURES.
SUPPORT_MIXINS = ('BambooGrowthMixin', 'GardenPatchMixin', 'VegetationSupportMixin', 'VillagePileMixin', 'MineshaftRoofMixin',
                  'GeodeFloodMixin', 'BadlandsBandAccessor', 'CliffTemplateCacheMixin')
SUPPORT_ADDED = frozenset(CLASS + 'mixin/' + name + '.class' for name in SUPPORT_MIXINS) | frozenset({
    CLASS + 'compat/CliffTemplateCache.class',
    # Forest placements reserve the predicted crown before writing any blocks.
    CLASS + 'forest/CrownCompetition.class',
    CLASS + 'forest/CrownCompetition$Anchor.class',
    CLASS + 'forest/CrownCompetition$Guide.class',
    CLASS + 'forest/CrownCompetition$Rival.class',
})
LEAVES_WIND_ADDED = frozenset(
    set(LEAVES_WIND_TEXTURES)
    | {CLASS + 'mixin/client/' + n + '.class' for n in LEAVES_WIND_CLIENT_MIXINS}
    | {CLASS + 'core/climate/' + n + '.class' for n in (
        'CrownSheddingModel', 'CrownSheddingModel$1', 'CrownSheddingModel$ChannelState',
        'CrownSheddingModel$DiurnalMode', 'CrownSheddingModel$SpeciesWearProfile',
        'LeafAerodynamics', 'LeafAerodynamics$Profile', 'LeafAerodynamics$SpeciesPhysics', 'LeafAerodynamics$WetCrown',
        'ObstacleDeflection',
        'RainSpectrum', 'RainSpectrum$Regime',
        'WindField', 'WindField$Phase', 'WindField$TickParams', 'WindField$Wind',
        'WorldPrecipitationTracker')}
    | {CLASS + 'client/' + n + '.class' for n in (
        'AerodynamicLeafParticle', 'AerodynamicLeafParticle$1',
        'AzaleaFireflyEngine', 'AzaleaFireflyEngine$1',
        'AzaleaFireflyEngine$ChunkAnchors', 'AzaleaFireflyEngine$CrownAnchor',
        'AzaleaFireflyEngine$CrownShape', 'AzaleaFireflyEngine$FireflyEntry',
        'AzaleaFireflyParticle',
        'ChunkCanopyIndex', 'ChunkCanopyIndex$BlockLookup', 'ChunkCanopyIndex$BuildScratch', 'ChunkCanopyIndex$Entry',
        'ChunkCanopyIndex$LevelBlockLookup', 'ChunkCanopyIndex$OwnerCluster',
        'ChunkCanopyIndex$Pick', 'ChunkCanopyIndex$SupportAnchor',
        'ClientWindState', 'ClientWindState$1', 'ClientWindState$ChunkTerrain',
        'ClientWindState$ChunkVersionMap', 'ClientWindState$CrownSweepController',
        'ClientWindState$GridNodeCell', 'ClientWindState$LeafCanopySubsystem', 'ClientWindState$RingNodeCell',
        'ClientWindState$ScalarCellLookup',
        'CrownWearTracker', 'CrownWearTracker$1', 'CrownWearTracker$ChunkContribution',
        'CrownWearTracker$DormantRecord', 'CrownWearTracker$OwnerKey',
        'CrownWearTracker$OwnerState', 'CrownWearTracker$OwnerStatus',
        'CrownWearTracker$OwnerTerrainCache', 'CrownWearTracker$ParkedCrown', 'CrownWearTracker$PhysicalSampler',
        'CrownWearTracker$SpatialCell',
        'FreshManagedParticle',
        'FreshParticleSettings', 'FreshParticlesScreen', 'FreshParticlesScreen$IntSlider', 'FreshWeatherState',
        'LeafFallEngine', 'LeafFallEngine$1', 'LeafFallEngine$Column', 'LeafFallEngine$Ticket',
        'LeafFallEngine$UpwindSourceDecision',
        'LeafHorizon', 'LeafHorizon$Target',
        'LeafVisualProfile', 'LeafVisualProfile$Shape',
        'LongRangeCanopyMemory', 'LongRangeCanopyMemory$1', 'LongRangeCanopyMemory$ChunkSummary',
        'LongRangeCanopyMemory$SourceKind', 'LongRangeCanopyMemory$TrajectoryKind',
        'PhysicalRainEngine', 'PhysicalRainEngine$1', 'PhysicalRainRenderer', 'RainTrace', 'RainTrace$Cells')}
)
CLIMATE_CHANGED = frozenset({DATA + 'landscape/climate/' + n + '.json' for n in ('regional_temperature', 'regional_vegetation', 'zone_temperature', 'biome_moisture',
                                                                                    'altitude_cooling', 'surface_continents')})
MC264_PRESETS = ('balanced_v1', 'balanced_v2', 'highlands_v1', 'highlands_v2')
MC264_ADDED = frozenset(
    {CLASS + 'mixin/CompileSeedAccessor.class', CLASS + 'mixin/RandomStateFrostMixin.class'}
    | {f'data/freshgenerator/worldgen/material_rule/{p}/{f}'
     for p in MC264_PRESETS for f in ('biome_surface/ice_caves.json', 'ice_cave_bands.json')}
)
MC264_CHANGED = frozenset(
    {'META-INF/MANIFEST.MF',
     CLASS + 'mixin/GlacialMaterialMixin.class',
     CLASS + 'mixin/NoiseChunkVillageMixin.class',
     CLASS + 'mixin/VillageTerrainMixin.class',
     DATA + 'coherent/native_cave_body.json',
     DATA + 'karst/body.json',
     'data/freshgenerator/worldgen/material_rule/highlands_v2/underground.json'}
    | {f'data/freshgenerator/worldgen/density_function/{p}/{f}'
       for p in MC264_PRESETS for f in ('caves/noodle.json', 'chunk_surface_level.json', 'ore_vein/mask.json', 'ore_vein/toggle.json')}
    | {f'data/freshgenerator/worldgen/density_function/{p}/final_density.json' for p in ('balanced_v1', 'balanced_v2', 'highlands_v1')}
    | {f'data/freshgenerator/worldgen/material_rule/{p}/{f}'
       for p in ('balanced_v1', 'balanced_v2', 'highlands_v1') for f in ('biome_surface.json', 'material_root.json', 'under_biome_surface.json', 'underground.json')}
    | {f'data/freshgenerator/worldgen/noise_settings/{p}.json' for p in ('balanced_v1', 'balanced_v2', 'highlands_v1')}
)


def require(condition, message):
    if not condition:
        raise AssertionError(message)


# The project only adds wood, surface roots, and the soil beneath a living tree.
TREE_PACKAGES = tuple(CLASS + prefix for prefix in ('tree/', 'core/tree/', 'client/tree/', 'core/ForestStandModel'))
TREE_NATIVE_WOOD = ('oak', 'dark_oak', 'birch', 'poplar', 'spruce', 'jungle', 'acacia',
                    'cherry', 'mangrove', 'pale_oak')
TREE_FAMILIES = TREE_NATIVE_WOOD + ('azalea',)
TREE_WOOD_IDS = {name for f in TREE_FAMILIES for name in (f + '_branch', 'stripped_' + f + '_branch', f + '_root')}
TREE_BLOCKS = TREE_WOOD_IDS | {'rooty_soil'}
TREE_TAG_ROOT = 'data/minecraft/tags/block/'
TREE_TAGS = {TREE_TAG_ROOT + t + '.json' for t in ('logs', 'logs_that_burn', 'mineable/axe', 'mineable/shovel',
              *(f + '_logs' for f in TREE_NATIVE_WOOD))}
TREE_ASSET_PREFIXES = ('assets/freshgenerator/blockstates/', 'assets/freshgenerator/models/block/tree/')
TREE_SKINS = ('template', *TREE_NATIVE_WOOD, *('stripped_' + f for f in TREE_NATIVE_WOOD))
TREE_ROOT_SKINS = ('template', *(f for f in TREE_NATIVE_WOOD if f != 'mangrove'))
TREE_ASSETS = {TREE_ASSET_PREFIXES[0] + b + '.json' for b in TREE_BLOCKS} | {
    TREE_ASSET_PREFIXES[1] + f'{skin}_{piece}_r{r}.json'
    for skin in TREE_SKINS for piece, radii in (('core', range(1, 9)), ('sleeve', range(1, 8)), ('cut', range(3, 9)))
    for r in radii} | {
    TREE_ASSET_PREFIXES[1] + f'{skin}_{piece}_r{r}.json'
    for skin in TREE_ROOT_SKINS for piece in ('root_core', 'root_sleeve')
    for r in range(1, 7)}
TREE_ADDED = TREE_TAGS | TREE_ASSETS | {CLASS + "mixin/" + name + ".class" for name in (
    "LivingSaplingMixin", "LivingAzaleaMixin", "AzaleaCrownLightMixin", "LivingFallenTreeMixin", "LivingWorldTreeMixin",
    "PaleHeartSupportMixin", "PaleResinSupportMixin",
    "DeadwoodReplacementMixin", "ProtoDeadwoodReplacementMixin", "LivingTreeFireMixin", "LivingTreeLightningMixin", "LivingTreeDestructionMixin")}
TREE_CHANGED = {CLASS + 'FreshGenerator.class', 'assets/freshgenerator/lang/en_us.json', 'assets/freshgenerator/lang/ru_ru.json'}


def validate_tree_resources(names, decode):
    """Check the registered family's files and every emitted model reference against the archive itself."""
    def walk(obj):
        if isinstance(obj, dict):
            for k, v in obj.items():
                yield k, v
                yield from walk(v)
        elif isinstance(obj, list):
            for v in obj:
                yield from walk(v)

    for n in TREE_ASSETS:
        asset = decode(n)
        for k, v in walk(asset):
            if k in ('parent', 'model') and isinstance(v, str) and v.startswith('freshgenerator:'):
                target = 'assets/freshgenerator/models/' + v.split(':', 1)[1] + '.json'
                require(target in names, f'Unknown model {v} in {n}')
            if k == 'textures':
                require(all(isinstance(t, str) and (t.startswith('#') or t.startswith('minecraft:block/')) for t in v.values()),
                        f'Non-native tree texture in {n}')
        if n.startswith(TREE_ASSET_PREFIXES[0]) and not n.endswith('rooty_soil.json'):
            require(isinstance(asset.get('multipart'), list) and len(asset['multipart']) >= 6, f'Incomplete tree geometry in {n}')
    # Expand additive tags. Vanilla still supplies its own entries at resource reload.
    tag_values = {}
    for n in TREE_TAGS:
        tag = decode(n)
        require(tag.get('replace', False) is False and isinstance(tag.get('values'), list), f'Tree tag must extend vanilla: {n}')
        tag_values[n[len(TREE_TAG_ROOT):-5]] = tag['values']

    def members(tag, active=()):
        require(tag not in active, f'Cyclic tree tag {tag}')
        result = set()
        for entry in tag_values.get(tag, []):
            key = entry if isinstance(entry, str) else entry['id']
            if key.startswith('#minecraft:'):
                result |= members(key.split(':',1)[1], active+(tag,))
            else:
                result.add(key)
        return result

    for tag in ('logs', 'logs_that_burn', 'mineable/axe'):
        require({'freshgenerator:'+b for b in TREE_WOOD_IDS} <= members(tag), f'Wood missing from {tag}')
    require('freshgenerator:rooty_soil' in members('mineable/shovel'), 'Root soil is not shovel mineable')
    for f in TREE_FAMILIES:
        name = 'oak' if f == 'azalea' else f
        require({'freshgenerator:'+f+'_branch', 'freshgenerator:stripped_'+f+'_branch'} <= members(name+'_logs'),
                f'Missing native family tag for {f}')
    for lang in ('ru_ru', 'en_us'):
        tr = decode(f'assets/freshgenerator/lang/{lang}.json')
        prefix = 'data/freshgenerator/worldgen/biome/'
        missing = sorted(key for n in names if n.startswith(prefix) and n.endswith('.json')
                         for key in ['biome.freshgenerator.' + n[len(prefix):-5].replace('/', '.')]
                         if not isinstance(tr.get(key), str) or not tr[key].strip())
        require(not missing, f'Missing biome names for {lang}: {missing}')
        require(all(tr.get('block.freshgenerator.'+b) for b in TREE_BLOCKS), f'Missing tree names for {lang}')


def baseline_bytes(baseline=None):
    """Verify the exact bytes that will be opened. A bad override must never silently fall back."""
    if baseline is None:
        baseline = os.environ.get(BASELINE_ENV)
    paths = (Path(baseline),) if baseline is not None else (DIST_BASELINE, BASELINE)
    for path in paths:
        if path.is_file():
            data = path.read_bytes()
            digest = hashlib.sha256(data).hexdigest()
            require(digest == BASELINE_SHA,
                    f'Wrong 0.9.0 baseline JAR at {path}. Expected SHA-256 {BASELINE_SHA}, got {digest}.')
            return data
    searched = ', '.join(map(str, paths))
    raise FileNotFoundError(f'Missing 0.9.0-alpha.1 baseline JAR. Checked {searched}. '
                            f'Pass --baseline PATH or set {BASELINE_ENV} to a file with SHA-256 {BASELINE_SHA}.')


def baseline_contract(baseline=None):
    """The pinned manifest is only for clean checkouts. A supplied or discovered JAR must pass SHA validation."""
    if baseline is not None or BASELINE_ENV in os.environ or DIST_BASELINE.exists() or BASELINE.exists():
        with ZipFile(io.BytesIO(baseline_bytes(baseline))) as z:
            return dict(source_sha256=BASELINE_SHA,
                        entries={n: hashlib.sha256(z.read(n)).hexdigest() for n in z.namelist() if not n.endswith('/')},
                        metadata=json.loads(z.read('fabric.mod.json')),
                        coast=json.loads(z.read(DATA + 'landscape/coast_height.json')),
                        depth=json.loads(z.read(DATA + 'ecotone/biome_depth.json')))
    data = BASELINE_MANIFEST.read_bytes()
    require(hashlib.sha256(data).hexdigest() == BASELINE_MANIFEST_SHA, 'Damaged baseline manifest')
    contract = json.loads(data)
    require(contract['source_sha256'] == BASELINE_SHA, 'Baseline manifest refers to another release')
    return contract


def validate_leaves_wind(archive, names):
    """Ensure only leaves+wind remain (no leftover atmosphere runtime, shaders, or weather audio)."""
    leftover = {n for n in names if n.startswith((
        CLASS + 'climate/Weather', CLASS + 'climate/Atmosphere',
        CLASS + 'climate/Horizon', CLASS + 'climate/ClientHorizon', CLASS + 'climate/StormLightning',
        CLASS + 'climate/FreshAtmosphereConfig', 'assets/freshgenerator/shaders/',
        'assets/freshgenerator/sounds/', 'assets/freshgenerator/textures/environment/'))
        or n == 'assets/freshgenerator/sounds.json'}
    require(not leftover, f'Archived atmosphere files leaked into JAR: {sorted(leftover)}')
    config = json.loads(archive.read('freshgenerator.mixins.json'))
    require(config.get('package') == 'dev.freshgenerator.mixin', 'Unexpected mixin package')
    common = set(config['mixins'])
    client = set(config['client'])
    missing_client = {'client.' + n for n in LEAVES_WIND_CLIENT_MIXINS} - client
    require(not missing_client, f'Missing client mixins: {sorted(missing_client)}')
    for name in SUPPORT_MIXINS:
        require(config['mixins'].count(name) == 1, f'Missing or duplicate terrain support hook: {name}')
    require(not (common & client), 'Mixins registered twice across logical sides')
    require(not any(n.startswith('client.') for n in common | set(config.get('server', ()))),
            'Client-only mixin on the dedicated server')


def validate_textures(archive):
    for name, size in LEAVES_WIND_TEXTURES.items():
        png = archive.read(name)
        w, h = (size, size) if isinstance(size, int) else size
        dims = w.to_bytes(4, 'big') + h.to_bytes(4, 'big')
        require(png.startswith(b'\x89PNG\r\n\x1a\n\0\0\0\rIHDR' + dims + b'\x08\x06')
                and png.endswith(b'IEND\xaeB`\x82') and b'IDAT' in png, f'Invalid RGBA texture: {name}')


# JVM 25 ClassFile constant pool. Only the UTF-8 name referenced by this_class
# is needed. Compare its original bytes to the ASCII paths used by this project.
_CP_SIZE = {3: 4, 4: 4, 5: 8, 6: 8, 8: 2, 9: 4, 10: 4, 11: 4, 12: 4,
            15: 3, 16: 2, 17: 4, 18: 4, 19: 2, 20: 2}


def check_class_name(name, data):
    error = f'Malformed Java 25 class: {name}'
    require(len(data) >= 10 and data[:8] == b'\xca\xfe\xba\xbe\x00\x00\x00\x45', error)
    count = int.from_bytes(data[8:10], 'big')
    index, pos = 1, 10
    classes, strings = {}, {}
    while index < count:
        require(pos + 3 <= len(data), error)
        tag = data[pos]
        pos += 1
        if tag in (1, 7):
            value = int.from_bytes(data[pos:pos + 2], 'big')
            pos += 2
            if tag == 7:
                classes[index] = value
            else:
                strings[index] = (pos, pos + value)
                pos += value
        else:
            require(tag in _CP_SIZE, error)
            pos += _CP_SIZE[tag]
            if tag in (5, 6):  # long and double reserve the following slot
                index += 1
        index += 1
    require(index == count and pos + 14 <= len(data), error)
    this_class = int.from_bytes(data[pos + 2:pos + 4], 'big')
    name_index = classes.get(this_class)
    require(name_index in strings, error)
    start, end = strings[name_index]
    require(data[start:end] == name[:-6].encode('utf-8'), f'Wrong this_class for {name}')


def class_manifest(build_dir):
    '''Fingerprint compiler outputs, never classes extracted from the candidate.'''
    expected = {}
    for source_set in ('main', 'core'):
        root = build_dir / 'classes/java' / source_set
        files = sorted(root.rglob('*.class'))
        require(files, f'Missing compiled {source_set} classes under {root}. Build first or pass --build-dir.')
        for file in files:
            name = file.relative_to(root).as_posix()
            require(name not in expected, f'Duplicate compiled class: {name}')
            expected[name] = hashlib.sha256(file.read_bytes()).hexdigest()
    return expected


def validate_runtime(archive, entries, build_dir):
    expected = class_manifest(build_dir)
    actual = {name for name in entries if name.endswith('.class')}
    require(actual == expected.keys(), f'Compiled class inventory mismatch: {sorted(actual ^ expected.keys())}')
    for name, digest in expected.items():
        check_class_name(name, archive.read(name))
        require(entries[name] == digest, f'Compiled bytecode mismatch: {name}')

    metadata = json.loads(archive.read('fabric.mod.json'))
    targets = [name for group in metadata['entrypoints'].values() for name in group]
    for config in metadata['mixins']:
        rules = json.loads(archive.read(config))
        hooks = [hook for side in ('mixins', 'client', 'server') for hook in rules.get(side, ())]
        require(len(hooks) == len(set(hooks)), f'Duplicate mixin in {config}')
        targets.extend(f"{rules['package']}.{hook}" for hook in hooks)
        if 'plugin' in rules:
            targets.append(rules['plugin'])
        trusted = build_dir / 'resources/main' / config
        require(rules == json.loads(trusted.read_text(encoding='utf-8')), f'Changed loader rules: {config}')
    for name in targets:
        require(name.replace('.', '/') + '.class' in actual, f'Missing loader target: {name}')
    return expected


def validate(candidate=CANDIDATE, baseline=None, build_dir=ROOT / 'build', minecraft_version=MINECRAFT_VERSION):
    build_dir = Path(build_dir)
    candidate = Path(candidate)
    contract = baseline_contract(baseline)
    old, old_meta = contract['entries'], contract['metadata']
    old = {k: v for k, v in old.items() if k != MANIFEST}
    old_coast, old_depth = contract['coast'], contract['depth']
    if not candidate.is_file():
        raise FileNotFoundError(f'Missing candidate JAR at {candidate}. Build the mod or pass --candidate PATH.')
    with ZipFile(candidate) as z:
        names = [n for n in z.namelist() if not n.endswith('/')]
        require(len(names) == len(set(names)), 'Duplicate ZIP entries')
        new = {n: hashlib.sha256(z.read(n)).hexdigest() for n in names}
        require(not set(old) - set(new), f'Unexpected removals: {sorted(set(old) - set(new))}')
        added = set(new) - set(old)
        hydro_classes = {n for n in added if n.startswith(HYDRO_PACKAGES + CLIMATE_PACKAGES + ROAD_PACKAGES) and n.endswith('.class')}
        require(any(n.endswith('core/road/RoadRouter.class') for n in hydro_classes) and any(n.endswith('road/VillageRoads.class') for n in hydro_classes),
                'Village roads missing')
        require(any(n.endswith('core/hydro/HydroModel.class') for n in hydro_classes), 'Drainage model missing')
        require(any(n.endswith('core/IslandClimate.class') for n in hydro_classes), 'Island climate model missing')
        expected_added = ADDED | HYDRO_ADDED | CLIMATE_ADDED | CODE_AUDIT_ADDED | ROAD_ADDED | WORLD_ADDED
        world = {n for n in added if n.startswith(WORLD_PREFIXES) or (n.startswith(WORLD_PACKAGES) and n.endswith('.class'))}
        underground = {n for n in added if n.startswith(UNDERGROUND_PREFIXES) or (n.startswith(UNDERGROUND_PACKAGES) and n.endswith('.class'))}
        require(any(n.endswith('underground/GeologyOres.class') for n in underground), 'Underground layers missing')
        require(any(n.endswith('landform/LandformDensity.class') for n in world) and any(n.endswith('karst/speleo/network.json') for n in world),
                'World 1.0 layers missing')
        require(CLASS + 'landform/CaveHallDensity$StateHolder.class' in world, 'Missing CaveHallDensity$StateHolder')
        tree_classes = {n for n in added if n.startswith(TREE_PACKAGES) and n.endswith('.class')}
        require(all(CLASS + n + '.class' in tree_classes for n in ('tree/TreeBlocks', 'tree/DynamicBranchBlock',
                'tree/DynamicSurfaceRootBlock', 'tree/DynamicRootySoilBlock', 'core/tree/TreeGrowthSolver',
                'tree/DynamicTreeWorldgen', 'tree/DynamicDeadwood', 'client/tree/TreeColors')), 'Living tree runtime incomplete')
        world_editor_client = {n for n in added if n.startswith(WORLD_EDITOR_CLIENT_PREFIXES) and n.endswith('.class')}
        require(CLASS + 'client/FreshWorldEditorScreen.class' in world_editor_client
                and CLASS + 'client/FreshWorldPresetEditor.class' in world_editor_client,
                'Interactive FreshGenWorld editor screen missing')
        expected_added = expected_added | UNDERGROUND_ADDED | LAND_BIOME_ADDED | MC264_ADDED | TREE_ADDED | tree_classes
        require(CLASS + 'underground/FloodedGeode.class' in underground, 'Missing ocean geode support')
        expected_added |= SUPPORT_ADDED | LEAVES_WIND_ADDED | WORLD_EDITOR_ADDED | world_editor_client
        flowers = {n for n in added if n.startswith(FLOWER_PACKAGES) and n.endswith('.class')}
        require(FLOWER_REQUIRED <= flowers, f'Missing flower runtime: {sorted(FLOWER_REQUIRED - flowers)}')
        expected_added |= flowers
        require(added - hydro_classes - world - underground == expected_added, f'Unreviewed additions: {sorted((added - hydro_classes - world - underground) ^ expected_added)}')
        validate_leaves_wind(z, names)
        validate_textures(z)
        changed = {n for n in set(old) & set(new) if old[n] != new[n]}
        expected_changed = CHANGED | HYDRO_CHANGED | CLIMATE_CHANGED | WORLD_CHANGED | LAND_BIOME_CHANGED | MC264_CHANGED | TREE_CHANGED
        require(changed == expected_changed, f'Unreviewed or missing changes: {sorted(changed ^ expected_changed)}')
        decode = lambda n: json.loads(z.read(n))
        for entry in ('IceLavaCraters', 'IceCraterDecor', 'IceDecor', 'IceSprings', 'UnderLayers$IceBand'):
            require(CLASS + 'underground/' + entry + '.class' in new, 'Missing ice cave runtime: ' + entry)
        require('data/minecraft/worldgen/biome/ice_caves.json' not in new, 'The deep ice cave must use the game biome')
        require(decode('data/minecraft/tags/worldgen/biome/spawns_cold_variants_underground.json') ==
                {'replace': False, 'values': ['freshgenerator:ice_caves']},
                'Enable cold variants underground in the upper ice cave while retaining the native biome tag')
        upper = decode('data/freshgenerator/worldgen/biome/ice_caves.json')
        monster = upper['attributes']['minecraft:gameplay/natural_mob_spawns']['argument']['spawns_by_category']['monster']
        weights = {entry['type']: (entry['weight'], entry['count']) for entry in monster}
        require(weights.get('minecraft:frostbite') == (15, 2) and weights.get('minecraft:stray') == (75, 4)
                and 'minecraft:slime' not in weights, 'Invalid upper ice cave spawns')
        require(decode(DATA + 'landscape/coast_profile.json') == old_coast, 'Original coastal profile must be kept verbatim')
        coast = decode(DATA + 'landscape/coast_height.json')['input']
        require(coast == {'type': 'minecraft:min', 'left': P + 'landscape/coast_profile', 'right': P + 'landscape/coast_cap'},
                'Coastal height must read the profile once, limited by the ceiling only')
        cap = json.dumps(decode(DATA + 'landscape/coast_cap.json'))
        require('65.0' in cap and P + 'landscape/coast_rock' in cap and P + 'continents' in cap, 'Coastal ceiling inputs')
        giant = json.dumps(decode(DATA + 'landscape/giant.json'))
        require(all(s in giant for s in (P + 'ridges_folded', P + 'landscape/land', P + 'landscape/province', P + 'landscape/giant_noise', '-0.65', '-0.95', '0.3')),
                'Giant uplift: regional base, wide valley clearance and broad ridge window')
        require(decode(DATA + 'ecotone/biome_depth.json') == old_depth, 'A11 deferred: biome depth stays exactly 0.9.0')
        local_depth = P + 'karst/ramp_local_depth'
        ramp = decode(DATA + 'karst/ramp_depth.json')['input']
        require(ramp['type'] == 'minecraft:range_choice' and ramp['input'] == local_depth
                and ramp['max_exclusive'] == 24 and ramp['when_out_of_range'] == local_depth,
                'Deep galleries must retain their local ramp depth')
        projected = json.dumps(ramp['when_in_range'])
        require('shift_x' in projected and 'shift_z' in projected and P + 'karst/ramp_cross' in projected,
                'Shallow entrance depth must follow the gallery axis')
        pothole = json.dumps(decode(DATA + 'karst/pothole.json'))
        require(P + 'karst/pothole_shift_cross' in pothole and P + 'karst/pothole_shift_plan' in pothole, 'Pothole pitches not wired')
        choice = decode(DATA + 'karst/pothole.json')['left']['left']['left']
        require(choice['type'] == 'minecraft:range_choice' and choice['input'] == P + 'karst/pothole_noise'
                and 'pothole_shift' not in json.dumps(choice['when_in_range']), 'Pitch geometry must be evaluated only near pothole sites')
        shift = decode(DATA + 'karst/pothole_shift_cross.json')
        # Update 19.11 (C1): the helix phase follows absolute height (320 - Y), shared by all columns of a shaft.
        require(shift['type'] == 'minecraft:spline' and shift['spline']['coordinate'] == P + 'karst/pothole_phase', 'Pitches follow one phase')
        require(decode(DATA + 'karst/pothole_phase.json') == {'type': 'minecraft:sub', 'left': 320.0, 'right': 'minecraft:y'}, 'Absolute helix phase')
        points = shift['spline']['points']
        require(points[0] == {'location': 0.0, 'value': 0.0, 'derivative': 0.0} and points[1]['location'] >= 8, 'Helix starts above the build height')
        require(P + 'karst/junction_sin_at' in pothole and P + 'karst/junction_dx' in pothole, 'Shaft judged and placed at the junction point')
        require(points[-1]['location'] >= 330 and max(abs(p['value']) for p in points) <= 4.5 * 1.25 + 1e-6, 'Winding covers the shaft, bounded swing')
        require(decode(DATA + 'karst/pothole_depth.json') == {'type': 'minecraft:sub', 'left': P + 'coherent/terrain', 'right': 'minecraft:y'}, 'Depth below the carved surface')
        terrain = decode(DATA + 'coherent/terrain.json')
        require(terrain['type'] == 'freshgenerator:hydrology' and terrain['base'] == P + 'landscape/dry_floor', 'Drainage terrain over the ground')
        require(decode(DATA + 'hydrology/dry_banks.json').get('output') == 'dry_banks', 'Dry-bank mask')
        offset = json.dumps(decode(DATA + 'base_offset.json'))
        require(P + 'hydrology/ridges_folded_terrain' in offset and '"' + P + 'ridges_folded"' not in offset, 'Native river trench removed from the terrain spline')
        settings = decode('data/freshgenerator/worldgen/noise_settings/highlands_v2.json')
        require(settings['noise_router']['ridges'] == P + 'hydrology/biome_ridges', 'Native river slice removed from the biome table')
        require(any(d['label'] == 'FreshGenerator hydrology' for d in settings['debug_functions']), 'Hydrology binding label')
        villages = decode('data/freshgenerator/worldgen/structure_set/villages.json')['placement']
        # audit 01.12: about half the native villages (34 chunks with a chance of 0.6 per cell), at least 272 blocks apart
        require(villages['spacing'] >= 34 and villages['separation'] >= 16 and villages.get('frequency', 1) <= 0.6
                and villages['salt'] == 10387312, 'Fewer villages without clusters, native salt')
        outposts = decode('data/freshgenerator/worldgen/structure_set/pillager_outposts.json')['placement']
        require(outposts['exclusion_zone']['other_set'] == 'freshgenerator:villages', 'Outposts keep clear of the adapted villages')
        for name in ('coherent/surface_density', 'preliminary_surface_level', 'karst/roof_guard'):
            text = json.dumps(decode(DATA + name + '.json'))
            require(P + 'coherent/terrain' in text and P + 'coherent/height"' not in text, f'{name} follows the carved terrain')
        for name in ('karst/entrance_allow', 'karst/pothole_allow'):
            require(P + 'hydrology/dry_banks' in json.dumps(decode(DATA + name + '.json')), f'{name} keeps clear of water')
        for axis, name in (('temperature', 'surface_temperature'), ('vegetation', 'frozen_moisture')):
            require(decode(DATA + 'regions/biome_' + axis + '.json') == {'type': 'minecraft:cache', 'input': P + 'landscape/climate/' + name},
                    f'Underground biome {axis} follows the surface')
        for name, output in (('zone_temperature', 'temperature'), ('biome_moisture', 'moisture')):
            island = decode(DATA + 'landscape/climate/' + name + '.json')['input']
            require(island['type'] == 'freshgenerator:island_climate' and island['output'] == output and island['height'] == P + 'landscape/native_height',
                    f'Island climate over {name} (climate-independent land)')
        for axis in 'xz':
            lattice = decode(DATA + 'landscape/climate/warp_field_' + axis + '.json')['input']
            text = json.dumps(lattice)
            require(lattice['type'] == 'freshgenerator:lattice' and 8 <= lattice['spacing'] <= 32
                    and all(P + 'landscape/climate/' + w + '_' + axis in text for w in CLIMATE_WARPS), f'Warp field {axis}: layers on a fine lattice')
        for name, local in (('temperature', 'zone_temperature_local'), ('moisture', 'biome_moisture_local')):
            dither = decode(DATA + 'landscape/climate/dither_' + name + '.json')['input']
            require(dither['type'] == 'freshgenerator:lattice' and 8 <= dither['spacing'] <= 32, f'Ecotone dither of {name} on a fine lattice')
            # World 1.0: the desert stretch wraps the zone temperature; the dithered field is its unstretched input.
            carrier = 'zone_temperature_unstretched' if local == 'zone_temperature_local' else local
            require(P + 'landscape/climate/dither_' + name in json.dumps(decode(DATA + 'landscape/climate/' + carrier + '.json')),
                    f'Zone {name} carries the ecotone dither')
        for name in ('regional_temperature', 'regional_vegetation'):
            text = json.dumps(decode(DATA + 'landscape/climate/' + name + '.json'))
            require(all(P + 'landscape/climate/warp_field_' + a in text for a in 'xz') and P + 'landscape/climate/warp_x' in text, f'{name} warp layers')
        meta = decode('fabric.mod.json'); old_meta['version'] = VERSION
        # 0.9.1 release: only the player-facing description changes besides the version.
        require(meta.get('description', '').startswith(f'Natural world generation for Minecraft {minecraft_version}: great snow massifs'), 'Release description')
        old_meta['description'] = meta.get('description')
        # The snow line (user request 05.12): a client entry point receives the server's snow line for the weather.
        old_meta['entrypoints'] = dict(old_meta['entrypoints'], client=['dev.freshgenerator.client.FreshGeneratorClient'])
        old_meta['depends'] = dict(old_meta['depends'], **{'minecraft': minecraft_version, 'fabric-api': API_FLOORS[minecraft_version]})
        require(meta == old_meta, 'Unexpected mod metadata changes')
        require(MANIFEST not in new, 'Build-only manifest inside game JAR')
        classes = validate_runtime(z, new, build_dir)
        manifest = json.loads((build_dir / 'generated/worldgen' / MANIFEST).read_text(encoding='utf8'))
        require(manifest['minecraft'] == minecraft_version, 'Generated pack targets another Minecraft version')
        data = {n: h for n, h in new.items() if n.startswith('data/')}
        require(manifest['generated_sha256'] == data and manifest['generated_entries'] == len(data), 'Manifest inventory differs')
        require(manifest['default_world_preset'] == 'minecraft:normal', 'Default world selection changed')
        validate_tree_resources(set(names), decode)
        return dict(version=VERSION, minecraft=minecraft_version, sha256=hashlib.sha256(candidate.read_bytes()).hexdigest(), generated_resources=len(data),
                    compiled_class_manifest=classes,
                    added=sorted(expected_added), hydrology_classes=sorted(hydro_classes), changed=sorted(expected_changed),
                    scope='Package and emitted graph contract; native measurements are separate')


if __name__ == '__main__':
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--minecraft-version', choices=API_FLOORS, default=MINECRAFT_VERSION)
    p.add_argument('--candidate', type=Path, help='Built mod (defaults to the selected target in build/libs)')
    p.add_argument('--baseline', type=Path, help=f'Published 0.9.0-alpha.1 JAR. Defaults to {BASELINE_ENV}, '
                   f'then dist/{DIST_BASELINE.name}, then the sibling FreshGenerator-Workspace baseline, then the pinned manifest. '
                   f'Required SHA-256 {BASELINE_SHA}.')
    p.add_argument('--build-dir', type=Path, default=ROOT / 'build',
                   help='Trusted Gradle output tree for this candidate (classes, loader rules and worldgen).')
    p.add_argument('--output', type=Path)
    a = p.parse_args()
    try:
        candidate = a.candidate or a.build_dir / f'libs/FreshGenerator-Fabric-{a.minecraft_version}-{VERSION}.jar'
        r = validate(candidate, a.baseline, a.build_dir, a.minecraft_version)
    except (OSError, AssertionError, BadZipFile, ValueError, KeyError) as exc:
        p.error(str(exc))
    if a.output: a.output.parent.mkdir(parents=True, exist_ok=True); a.output.write_text(json.dumps(r, indent=2) + '\n')
    print(json.dumps(r, indent=2))
