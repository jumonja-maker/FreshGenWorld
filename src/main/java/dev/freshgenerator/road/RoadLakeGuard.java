package dev.freshgenerator.road;

import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.hydrology.HydrologyDensity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;

/** No native lava lake on a village road (code audits 25.11 Fable K-04/M-03, Opus KO-03, OpenAI: paths led straight
 * into lava pools - seed 314159265 X3136..3141 Z-2312, 7 places on 56.7 km of roads; the planner reads the drainage
 * model's ground, and the lakes come from a decoration step before the road is drawn). The whole lake is skipped, as
 * for village plots (VillageLakeGuard), where its bounds (origin + [-8,7] X/Z, [-4,3] Y) reach the surface within MARGIN
 * blocks of a road's line or bridges. Roads are pure functions of the seed: the same answer in any generation order. */
public final class RoadLakeGuard {
    private RoadLakeGuard() { }
    static final int MARGIN = 3;
    /** The current world's settings (compared by key: no identifier string per spring attempt). */
    private static final net.minecraft.resources.ResourceKey<net.minecraft.world.level.levelgen.NoiseGeneratorSettings> WORLD =
            net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.NOISE_SETTINGS,
                    net.minecraft.resources.Identifier.parse("freshgenerator:highlands_v2"));

    /** The native surface lava lake (`lake_lava_surface`) is off in the current world: volcanic vents take its place in
     * deserts and badlands (VolcanicVents, user request 26.11). Lava lakes underground stay native. */
    public static boolean surfaceLakeOff(WorldGenLevel level, ChunkGenerator generator, net.minecraft.world.level.levelgen.placement.PlacedFeature placed) {
        if (!(generator instanceof NoiseBasedChunkGenerator noise)) return false;
        String id = level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.PLACED_FEATURE).getResourceKey(placed)
                .map(k -> k.identifier().toString()).orElse("");
        if (!id.equals("minecraft:lake_lava_surface")) return false;
        return HydrologyDensity.field(level.getLevel().getChunkSource().randomState(), noise.generatorSettings().value()) != null;
    }

    /** Whether a native underground lava lake would open to the sky in the current world (audit 29.11, user: "are the
     * lava lakes that were to vanish still there in other biomes?"): the surface lava lake is off (surfaceLakeOff), but
     * the underground one is placed only five blocks under the ground at its origin, and on a slope or a valley side its
     * air part (up to origin + 3) breached the ground - open pools of lava at the foot of savanna slopes, seed 314159265
     * X-156 Y64 Z231, three such pools in 4 km2. The lake is skipped where the surface over its bounds (origin +
     * [-8,7] X/Z) comes within one block of its top; lakes deeper in the rock stay native. */
    public static boolean opensToSky(WorldGenLevel level, ChunkGenerator generator, BlockPos at) {
        if (!(generator instanceof NoiseBasedChunkGenerator noise) || !noise.generatorSettings().is(WORLD)) return false;
        int top = at.getY() + 3;
        // The ground of the drainage model, not the height maps of the chunks round the lake (code audit 01.12 M-5: a
        // neighbour decorated first counted its trees as ground, and the lake stayed where the ground was low).
        HydroField field = HydrologyDensity.field(level.getLevel().getChunkSource().randomState(), noise.generatorSettings().value());
        HydroField.Column c = field == null ? null : new HydroField.Column();
        for (int dz = -8; dz <= 7; dz += 5) for (int dx = -8; dx <= 7; dx += 5) {
            int x = at.getX() + dx, z = at.getZ() + dz;
            double surface;
            if (c != null) { field.column(x, z, c); surface = Math.ceil(c.terrain); }
            else surface = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG, x, z);
            if (surface <= top + 2) return true;
        }
        return false;
    }

    /** Whether a native lava lake or lava spring at a block would lie in the lush caves of the current world: the garden
     * halls and the rock round them hold water and a forest (CaveHalls), and the native lava pools and falls of the
     * lush caves stood in them (audit 01.12, seed 2718281828: four lava pools of 16-127 blocks in lush pockets at Y22-28)
     * - lava among the azaleas would also set the forest on fire. */
    public static boolean inLush(WorldGenLevel level, ChunkGenerator generator, BlockPos at) {
        if (!(generator instanceof NoiseBasedChunkGenerator noise) || !noise.generatorSettings().is(WORLD)) return false;
        if (level.getBiome(at).is(net.minecraft.world.level.biome.Biomes.LUSH_CAVES)) return true;
        // A lake reaches 8 blocks round its origin: none whose box comes into a garden hall either (its edge opened into
        // the hall from beyond the lush rock, review 01.12).
        var halls = dev.freshgenerator.landform.CaveHallDensity.model(level.getLevel().getChunkSource().randomState(), noise.generatorSettings().value());
        if (halls == null) return false;
        for (var h : halls.all(at.getX(), at.getZ(), 12))
            if (h.kind == dev.freshgenerator.core.CaveHalls.Kind.GARDEN && h.near(at.getX(), at.getY(), at.getZ(), 12)) return true;
        return false;
    }

    /** Whether a native spring would open where it must not: a lava spring in the lush caves (inLush), a water spring in a
     * garden hall or in the shaft of a skylight (a dozen springs in the walls and domes of a hall flooded its forest floor
     * with hundreds of blocks of running water, washing away its plants, audit 01.12). The placed feature decides (its
     * feature, spring_lava_overworld, is not named as the placement is: review 01.12). */
    public static boolean springOff(WorldGenLevel level, ChunkGenerator generator, net.minecraft.world.level.levelgen.placement.PlacedFeature placed, BlockPos at) {
        if (!(generator instanceof NoiseBasedChunkGenerator noise) || !noise.generatorSettings().is(WORLD)) return false;
        String id = level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.PLACED_FEATURE).getResourceKey(placed)
                .map(k -> k.identifier().toString()).orElse("");
        if (id.equals("minecraft:spring_lava")) return inLush(level, generator, at);
        if (!id.equals("minecraft:spring_water")) return false;
        var halls = dev.freshgenerator.landform.CaveHallDensity.model(level.getLevel().getChunkSource().randomState(), noise.generatorSettings().value());
        if (halls == null) return false;
        for (var h : halls.all(at.getX(), at.getZ(), dev.freshgenerator.core.CaveHalls.SKY_REACH)) {
            if (h.kind != dev.freshgenerator.core.CaveHalls.Kind.GARDEN) continue;
            if (h.near(at.getX(), at.getY(), at.getZ(), 4)) return true;
            if (h.hasSky() && h.fromSky(at.getX() + 0.5, at.getZ() + 0.5) < dev.freshgenerator.core.CaveHalls.SKY_REACH + 2 && at.getY() > h.floor0) return true;
        }
        return false;
    }

    /** Whether a native spring or lava lake at (x, z) would open in the wall of a rift of the current world (within
     * margin blocks beyond its walls; a lava lake reaches 8 blocks round its origin). The wall is a fresh cut 100-200
     * blocks high through the rock: the springs set into it and the lava lakes it laid open poured down it without end
     * (audit 26.11 Opus N-4, code KO-06: 227 blocks of spring water and 26 of lava in 15 s, seed 7391827364 X-8001
     * Z1690; a lava spring at Y13 beside the water of the rift floor, seed 248163264 X-6827 Z5512). Lava lakes deep in
     * the rock elsewhere stay native. */
    public static boolean inRiftWall(WorldGenLevel level, ChunkGenerator generator, BlockPos at, double margin) {
        if (!(generator instanceof NoiseBasedChunkGenerator noise)) return false;
        var landforms = dev.freshgenerator.landform.LandformDensity.world(level.getLevel().getChunkSource().randomState(),
                noise.generatorSettings().value());
        return landforms != null && landforms.nearRift(at.getX(), at.getZ(), margin);
    }
    /** Whether a native spring at (x, z) would open in the bowl of a crater or on a karst tower (LandformDensity.World.springFree). */
    public static boolean inFreshWall(WorldGenLevel level, ChunkGenerator generator, BlockPos at) {
        if (!(generator instanceof NoiseBasedChunkGenerator noise)) return false;
        var landforms = dev.freshgenerator.landform.LandformDensity.world(level.getLevel().getChunkSource().randomState(),
                noise.generatorSettings().value());
        return landforms != null && landforms.springFree(at.getX(), at.getZ());
    }

    /** Whether a native spring at a position of the current world would sit in ice: in or against packed, blue or plain
     * ice (user's world 28.11, seed -7619043456018333048 X5722 Y158 Z-10117: the native spring takes packed ice as rock,
     * and the taller ice spikes of the current world and their pillars got springs set into them - water poured out of
     * the spikes, 645 blocks in 20 s from one of them; glacier faces likewise). A spring is ground water coming out of
     * rock; ice holds none. */
    public static boolean inIce(WorldGenLevel level, ChunkGenerator generator, BlockPos at) {
        if (!(generator instanceof NoiseBasedChunkGenerator noise) || !noise.generatorSettings().is(WORLD)) return false;
        if (level.getBlockState(at).is(net.minecraft.tags.BlockTags.ICE)) return true;
        for (var d : net.minecraft.core.Direction.values())
            if (level.getBlockState(at.relative(d)).is(net.minecraft.tags.BlockTags.ICE)) return true;
        return false;
    }

    public static boolean permit(WorldGenLevel level, ChunkGenerator generator, BlockPos origin) {
        if (!(level instanceof WorldGenRegion region) || !(generator instanceof NoiseBasedChunkGenerator noise)) return true;
        ServerLevel server = region.getLevel();
        if (!server.structureManager().shouldGenerateStructures()) return true;
        RandomState state = server.getChunkSource().randomState();
        HydroField field = HydrologyDensity.field(state, noise.generatorSettings().value());
        if (field == null) return true;
        HydroField.Column c = new HydroField.Column();
        field.column(origin.getX(), origin.getZ(), c);
        if (origin.getY() + 3 < c.terrain - 8) return true; // a buried lake stays under the road
        return !nearRoad(server, noise, state, field, origin.getX() - 8 - MARGIN, origin.getZ() - 8 - MARGIN, origin.getX() + 7 + MARGIN, origin.getZ() + 7 + MARGIN);
    }

    /** Whether a road's line or bridge reaches into a block box. A failure of the planner here counts as no road (code
     * audit 01.12 M-6: an error of its pool came out of the lake step as a crash of feature placement; VillageRoads skips
     * the chunk's roads the same way). */
    static boolean nearRoad(ServerLevel server, NoiseBasedChunkGenerator noise, RandomState state, HydroField field, int x0, int z0, int x1, int z1) {
        RoadNetwork roads = RoadNetwork.of(server, noise, state);
        if (roads == null) return false;
        try {
            for (int cx = x0 >> 4; cx <= x1 >> 4; cx++)
                for (int cz = z0 >> 4; cz <= z1 >> 4; cz++)
                    for (RoadNetwork.Road road : roads.roadsAt(state, field, cx, cz))
                        if (road.line().crosses(x0, z0, x1, z1)) return true;
        } catch (RuntimeException e) {
            dev.freshgenerator.core.Diagnostics.warnOnce("road-guard", "FreshGenerator: village roads unknown beside a lake or an ice spike (" + e + ")");
        }
        return false;
    }

    /** Ice spikes and ice patches keep off the roads and bridges of the current world (audit 01.12, seed 1341870483470475
     * X-7485 Z3712-3721: spikes of the same generation step stood on both ends of a boardwalk, three blocks up from its
     * deck; on a path they broke it off). The feature is not placed where its reach round its origin comes onto a road's
     * line or bridge - the road walked round the spikes. Roads are pure functions of the seed: the same answer in any
     * generation order. */
    public static boolean iceSpikeOff(WorldGenLevel level, ChunkGenerator generator, net.minecraft.world.level.levelgen.placement.PlacedFeature placed, BlockPos at) {
        if (!(level instanceof WorldGenRegion region) || !(generator instanceof NoiseBasedChunkGenerator noise) || !noise.generatorSettings().is(WORLD)) return false;
        String id = placed.feature().unwrapKey().map(k -> k.identifier().toString()).orElse("");
        int r = id.equals("minecraft:ice_spike") ? SPIKE_REACH : id.equals("minecraft:ice_patch") ? PATCH_REACH : 0;
        if (r == 0) return false;
        ServerLevel server = region.getLevel();
        if (!server.structureManager().shouldGenerateStructures()) return false;
        RandomState state = server.getChunkSource().randomState();
        HydroField field = HydrologyDensity.field(state, noise.generatorSettings().value());
        if (field == null) return false;
        return nearRoad(server, noise, state, field, at.getX() - r, at.getZ() - r, at.getX() + r, at.getZ() + r);
    }
    /** Reach of an ice spike round its origin (its widest body, 5 blocks, and a margin) and of an ice patch (a disk). */
    static final int SPIKE_REACH = 7, PATCH_REACH = 4;
}
