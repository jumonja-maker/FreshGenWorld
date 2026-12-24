package dev.freshgenerator;

import dev.freshgenerator.surface.EcotoneSurfaceRule;
import net.fabricmc.api.ModInitializer;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;

/** Standalone native registry-driven generator. No third-party generator dependency. */
public final class FreshGenerator implements ModInitializer {
    @Override public void onInitialize() {
        dev.freshgenerator.tree.TreeBlocks.register();
        dev.freshgenerator.tree.PlantedCohorts.initialize();
        dev.freshgenerator.tree.TreeVitality.initialize();
        dev.freshgenerator.tree.CrownMemory.initialize();
        dev.freshgenerator.tree.DeadwoodDecay.initialize();
        dev.freshgenerator.tree.CharredWood.initialize();
        dev.freshgenerator.tree.TreeDynamicsScheduler.register();
        dev.freshgenerator.flower.FlowerLife.register();
        Registry.register(BuiltInRegistries.MATERIAL_RULE_TYPE,Identifier.parse("freshgenerator:ecotone_surface"),EcotoneSurfaceRule.CODEC);
        Registry.register(BuiltInRegistries.MATERIAL_RULE_TYPE,dev.freshgenerator.landform.LandformSurfaceRule.ID,dev.freshgenerator.landform.LandformSurfaceRule.CODEC);
        Registry.register(BuiltInRegistries.MATERIAL_RULE_TYPE,dev.freshgenerator.landform.StrataRule.ID,dev.freshgenerator.landform.StrataRule.CODEC);
        Registry.register(BuiltInRegistries.DENSITY_FUNCTION_TYPE,dev.freshgenerator.hydrology.HydrologyDensity.ID,dev.freshgenerator.hydrology.HydrologyDensity.CODEC);
        Registry.register(BuiltInRegistries.DENSITY_FUNCTION_TYPE,dev.freshgenerator.climate.IslandClimateDensity.ID,dev.freshgenerator.climate.IslandClimateDensity.CODEC);
        Registry.register(BuiltInRegistries.DENSITY_FUNCTION_TYPE,dev.freshgenerator.climate.LatticeDensity.ID,dev.freshgenerator.climate.LatticeDensity.CODEC);
        // Landforms of the current world (user request 26.11): dunes of the sand seas.
        Registry.register(BuiltInRegistries.DENSITY_FUNCTION_TYPE,dev.freshgenerator.landform.DuneDensity.ID,dev.freshgenerator.landform.DuneDensity.CODEC);
        Registry.register(BuiltInRegistries.DENSITY_FUNCTION_TYPE,dev.freshgenerator.landform.LandformDensity.ID,dev.freshgenerator.landform.LandformDensity.CODEC);
        Registry.register(BuiltInRegistries.DENSITY_FUNCTION_TYPE,dev.freshgenerator.landform.CaveRoomDensity.ID,dev.freshgenerator.landform.CaveRoomDensity.CODEC);
        Registry.register(BuiltInRegistries.DENSITY_FUNCTION_TYPE,dev.freshgenerator.landform.CaveHallDensity.ID,dev.freshgenerator.landform.CaveHallDensity.CODEC);
        Registry.register(BuiltInRegistries.DENSITY_FUNCTION_TYPE,dev.freshgenerator.landform.CoastFormDensity.ID,dev.freshgenerator.landform.CoastFormDensity.CODEC);
        // The snow line of the world (user request 05.12): the client gets the zone temperature of each chunk's corners.
        net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry.clientboundPlay().register(dev.freshgenerator.climate.SnowLinePayload.TYPE,
            dev.freshgenerator.climate.SnowLinePayload.CODEC);
        Registry.register(BuiltInRegistries.FEATURE_TYPE,dev.freshgenerator.hydrology.HydroDecor.ID,dev.freshgenerator.hydrology.HydroDecor.CODEC);
        net.fabricmc.fabric.api.biome.v1.BiomeModifications.addFeature(net.fabricmc.fabric.api.biome.v1.BiomeSelectors.foundInOverworld(),
            net.minecraft.world.level.levelgen.GenerationStep.Decoration.VEGETAL_DECORATION,
            net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.PLACED_FEATURE,dev.freshgenerator.hydrology.HydroDecor.ID));
        // Roads between some villages (user request 24.11): after the village pieces, before trees and plants.
        Registry.register(BuiltInRegistries.FEATURE_TYPE,dev.freshgenerator.road.VillageRoads.ID,dev.freshgenerator.road.VillageRoads.CODEC);
        net.fabricmc.fabric.api.biome.v1.BiomeModifications.addFeature(net.fabricmc.fabric.api.biome.v1.BiomeSelectors.foundInOverworld(),
            net.minecraft.world.level.levelgen.GenerationStep.Decoration.SURFACE_STRUCTURES,
            net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.PLACED_FEATURE,dev.freshgenerator.road.VillageRoads.ID));
        // Volcanic vents instead of the native surface lava lakes (user request 26.11): cones in deserts, pits in badlands.
        Registry.register(BuiltInRegistries.FEATURE_TYPE,dev.freshgenerator.volcano.VolcanicVents.ID,dev.freshgenerator.volcano.VolcanicVents.CODEC);
        net.fabricmc.fabric.api.biome.v1.BiomeModifications.addFeature(net.fabricmc.fabric.api.biome.v1.BiomeSelectors.includeByKey(
                net.minecraft.world.level.biome.Biomes.DESERT,net.minecraft.world.level.biome.Biomes.BADLANDS,
                net.minecraft.world.level.biome.Biomes.ERODED_BADLANDS,net.minecraft.world.level.biome.Biomes.WOODED_BADLANDS),
            net.minecraft.world.level.levelgen.GenerationStep.Decoration.LAKES,
            net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.PLACED_FEATURE,dev.freshgenerator.volcano.VolcanicVents.ID));
        // Ores by geology (user request 30.11, docs/underworld-ocean-1.0.md): seams of coal in the basins, copper and gold
        // in the mountains and round volcanoes, diamonds in kimberlite pipes; the native placements of these ores stay off.
        // The voids of each chunk are kept with it (a persistent Fabric attachment): registered before any chunk is read.
        dev.freshgenerator.underground.CaveVoids.register();
        Registry.register(BuiltInRegistries.FEATURE_TYPE,dev.freshgenerator.underground.GeologyOres.ID,dev.freshgenerator.underground.GeologyOres.CODEC);
        net.fabricmc.fabric.api.biome.v1.BiomeModifications.addFeature(net.fabricmc.fabric.api.biome.v1.BiomeSelectors.foundInOverworld(),
            net.minecraft.world.level.levelgen.GenerationStep.Decoration.UNDERGROUND_ORES,
            net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.PLACED_FEATURE,dev.freshgenerator.underground.GeologyOres.ID));
        // The rock of the new caves: hot bottom, ice caves, lava tubes, sulfur halls, doline floors, the workings of the deep
        // dark and the underground rivers of the karst (CaveDecor), after the native cave decoration.
        Registry.register(BuiltInRegistries.FEATURE_TYPE,dev.freshgenerator.underground.CaveDecor.ID,dev.freshgenerator.underground.CaveDecor.CODEC);
        net.fabricmc.fabric.api.biome.v1.BiomeModifications.addFeature(net.fabricmc.fabric.api.biome.v1.BiomeSelectors.foundInOverworld(),
            net.minecraft.world.level.levelgen.GenerationStep.Decoration.UNDERGROUND_DECORATION,
            net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.PLACED_FEATURE,dev.freshgenerator.underground.CaveDecor.ID));
        // Debris of the land (user request 04.12): talus under cliffs, glacial erratics and moraines, hot springs on dormant
        // and extinct volcanoes - before the trees and plants, which then keep off the rock.
        Registry.register(BuiltInRegistries.FEATURE_TYPE,dev.freshgenerator.landform.SurfaceDebris.ID,dev.freshgenerator.landform.SurfaceDebris.CODEC);
        net.fabricmc.fabric.api.biome.v1.BiomeModifications.addFeature(net.fabricmc.fabric.api.biome.v1.BiomeSelectors.foundInOverworld(),
            net.minecraft.world.level.levelgen.GenerationStep.Decoration.LOCAL_MODIFICATIONS,
            net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.PLACED_FEATURE,dev.freshgenerator.landform.SurfaceDebris.ID));
        // Broken generation invariants go to the game log, once each (core Diagnostics; code audit 24.11 K-4).
        dev.freshgenerator.core.Diagnostics.sink=LOG::warn;
        // The first structure start must see the same network as the road planner, including at spawn.
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents.LOAD.register((server, level) -> {
            var chunks = level.getChunkSource();
            var cfg = dev.freshgenerator.underground.FreshWorldSettings.of(level);
            if (cfg.villageRoadsEnabled() && cfg.villageGridEnabled()
                    && chunks.getGenerator() instanceof net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator noise
                    && dev.freshgenerator.underground.FreshWorld.is(noise) && level.structureManager().shouldGenerateStructures())
                dev.freshgenerator.road.RoadNetwork.of(level, noise, chunks.randomState());
        });
        // Release cached world references and queued background work when a server stops so closed worlds are never retained.
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(server -> clearAllStaticCaches());
        LOG.info("One world; regional biome climate, local habitats, drainage network and native snow authority.");
    }

    /** Clears all static per-world/MRU caches across FreshGenerator so closed worlds are never retained in memory. */
    public static void clearAllStaticCaches() {
        dev.freshgenerator.core.hydro.HydroField.clearOnStop();
        dev.freshgenerator.hydrology.HydroBiomes.clearPointMemos();
        dev.freshgenerator.hydrology.HydroIce.clearOnStop();
        dev.freshgenerator.hydrology.FastChunkFill.clearCaches();
        dev.freshgenerator.hydrology.Flat2DSamplerCompiler.clearOnStop();
        dev.freshgenerator.hydrology.HydrologyDensity.clearLast();
        dev.freshgenerator.hydrology.HydroDecor.clearLast();
        dev.freshgenerator.hydrology.DecorClearance.clearLast();
        dev.freshgenerator.hydrology.SeaReach.clearLast();
        dev.freshgenerator.landform.LandformDensity.clearLast();
        dev.freshgenerator.landform.CoastFormDressing.clearLast();
        dev.freshgenerator.landform.LandformHeat.clearOnStop();
        dev.freshgenerator.landform.WarmForestBand.clearLast();
        dev.freshgenerator.landform.CaveRoomDensity.clearLast();
        dev.freshgenerator.landform.CaveHallDensity.clearOnStop();
        dev.freshgenerator.landform.MaterialRuleOptimizer.clearLast();
        dev.freshgenerator.landform.StrataRule.clearLast();
        dev.freshgenerator.landform.IslandBiomes.clearLast();
        dev.freshgenerator.landform.SurfaceDebris.clearLast();
        dev.freshgenerator.climate.SnowCover.clearLast();
        dev.freshgenerator.forest.ForestWorldMemo.clearLast();
        dev.freshgenerator.tree.TreeSiteSampler.clearOnStop();
        dev.freshgenerator.tree.DynamicTreeWorldgen.clearOnStop();
        dev.freshgenerator.tree.TreeFeller.clearCache();
        dev.freshgenerator.tree.TreeDynamicsScheduler.clearOnStop();
        dev.freshgenerator.underground.FreshWorld.clearLast();
        dev.freshgenerator.underground.FreshWorldSettings.clearOnStop();
        dev.freshgenerator.underground.CaveDecor.clearLast();
        dev.freshgenerator.underground.CaveBiomes.clearLast();
        dev.freshgenerator.underground.GeologyOres.clearLast();
        dev.freshgenerator.underground.IceSprings.clearLast();
        dev.freshgenerator.underground.IceLavaCraters.clearLast();
        dev.freshgenerator.underground.UnderLayers.clearLast();
        dev.freshgenerator.surface.EcotoneSurfaceRule.clearOnStop();
        dev.freshgenerator.road.RoadLanterns.clearOnStop();
        dev.freshgenerator.road.RoadNetwork.clearOnStop();
        dev.freshgenerator.core.Diagnostics.clearSeen();
    }
    private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger("FreshGenerator");
}
