package dev.freshgenerator.tree;

import dev.freshgenerator.climate.SnowCover;
import dev.freshgenerator.core.*;
import dev.freshgenerator.core.hydro.*;
import dev.freshgenerator.core.tree.*;
import dev.freshgenerator.forest.ForestWorldMemo;
import dev.freshgenerator.hydrology.HydrologyDensity;
import dev.freshgenerator.landform.LandformDensity;
import dev.freshgenerator.road.RoadNetwork;
import dev.freshgenerator.underground.FreshWorld;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.*;

/** Climate, geology, hydrology and macro-interiority from the world's shared samplers.
 * Slope and lateral light come from the actual rooting site. No chunk is created per tree.
 * Only a live world owns mutable sampler contexts. */
public final class TreeSiteSampler {
    private TreeSiteSampler() {}
    private static final int[][] DIR = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final int[][] LIGHT_PAIRS = {{1, 0}, {0, 1}, {1, 1}, {1, -1}};
    private static final int[] LIGHT_HEIGHTS = {4, 10};
    private static final int[] SKY_GRADIENT_HEIGHTS = {3, 8};
    private static volatile Fields last;

    private record Fields(RandomState state, NoiseBasedChunkGenerator generator, DensitySampler height,
                          DensitySampler temp, DensitySampler moisture, HydroField water,
                          SnowCover.ServerField snow, LandformDensity.World landforms,
                          ForestWorldMemo memo, Craton craton, WeakHashMap<Thread, SamplerContext> workers) {
        SamplerContext context() {
            synchronized (workers) {
                return workers.computeIfAbsent(Thread.currentThread(),
                        unused -> SamplerContext.builder().enableCaches().build());
            }
        }
    }

    public static void clearOnStop() { last = null; }

    public record Climate(double temperature, double moisture) {}

    /** Live physiology and decomposition use the forest's own island-corrected climate.
     * Sample only two fields, without invoking the stand, road, or hydrology planners. */
    public static Climate climate(ServerLevel level, BlockPos soil) {
        return climate((WorldGenLevel) level, soil);
    }

    /** Worldgen-safe overload: on external terrain uses {@code world.getBiome(soil)} instead of
     * {@code ServerLevel.getBiome(soil)} so {@link net.minecraft.server.level.WorldGenRegion} calls never deadlock. */
    public static Climate climate(WorldGenLevel world, BlockPos soil) {
        var level = world.getLevel();
        var gen = level.getChunkSource().getGenerator();
        if (!dev.freshgenerator.underground.FreshWorldSettings.supportsLivingTrees(level, gen)) return new Climate(0, 0);
        if (!FreshWorld.is(gen)) {
            var b = world.getBiome(soil).value();
            double bt = Math.clamp((b.getBaseTemperature() - 0.55) * 1.1, -1.0, 1.0);
            double bm = b.hasPrecipitation() ? 0.25 : -0.55;
            return new Climate(SnowLine.effective(bt, soil.getY()), bm);
        }
        var f = fields(level);
        var ctx = f.context();
        double t = f.temp.sampleValue(ctx, soil.getX(), 0, soil.getZ());
        double m = f.moisture.sampleValue(ctx, soil.getX(), 0, soil.getZ());
        var cfg = dev.freshgenerator.underground.FreshWorldSettings.of(level);
        return new Climate(Double.isFinite(t) ? cfg.snowEffectiveTemperature(t, soil.getY()) : 0,
                Double.isFinite(m) ? Math.clamp(m, -1, 1) : 0);
    }

    private static Fields fields(ServerLevel world) {
        var source = world.getChunkSource();
        var state = source.randomState();
        var f = last;
        if (f != null && f.state == state) return f;
        var noise = (NoiseBasedChunkGenerator) source.getGenerator();
        var settings = noise.generatorSettings().value();
        var df = world.registryAccess().lookupOrThrow(Registries.DENSITY_FUNCTION);
        var hKey = ResourceKey.create(Registries.DENSITY_FUNCTION, Identifier.parse("freshgenerator:highlands_v2/coherent/terrain"));
        var hFn = df.get(hKey).orElseGet(() -> df.getOrThrow(ResourceKey.create(Registries.DENSITY_FUNCTION,
                Identifier.parse("freshgenerator:highlands_v2/coherent/height")))).value();
        var h = state.getSampler(hFn);
        String prefix = "freshgenerator:highlands_v2/landscape/climate/forest_";
        var t = state.getSampler(df.getOrThrow(ResourceKey.create(Registries.DENSITY_FUNCTION, Identifier.parse(prefix + "temperature"))).value());
        var m = state.getSampler(df.getOrThrow(ResourceKey.create(Registries.DENSITY_FUNCTION, Identifier.parse(prefix + "moisture"))).value());
        f = new Fields(state, noise, h, t, m, HydrologyDensity.field(state, settings),
                SnowCover.of(state, settings), LandformDensity.world(state, settings),
                ForestWorldMemo.of(state), FreshWorld.models(world.getSeed()).craton(), new WeakHashMap<>());
        last = f;
        return f;
    }

    private static boolean supportsGround(WorldGenLevel world,net.minecraft.world.level.block.state.BlockState s) {
        if(dev.freshgenerator.forest.CrownCompetition.ignoresCover(world,s))return false;
        return !s.isAir() && !s.canBeReplaced() && !s.is(BlockTags.LOGS) && !s.is(BlockTags.LEAVES)
                && !s.is(Blocks.SNOW) && !s.is(Blocks.CREAKING_HEART) && s.getFluidState().isEmpty();
    }

    /** Local slope rather than heightmap tops: a giant crown above a sapling is not a hill,
     * and steep mountainsides above y+5 must scan up out of rock rather than clamping inside it. */
    private static int ground(WorldGenLevel l, BlockPos.MutableBlockPos p, int x, int y, int z) {
        int hi = Math.min(l.getMaxY() - 1, y + 10), lo = Math.max(l.getMinY(), y - 9);
        int top = y + 5;
        while (top < hi && supportsGround(l,l.getBlockState(p.set(x, top, z)))) top++;
        for (int h = Math.min(hi, top); h >= lo; h--) {
            var s = l.getBlockState(p.set(x, h, z));
            if (supportsGround(l,s) && s.isFaceSturdy(l, p, Direction.UP) && !supportsGround(l,l.getBlockState(p.set(x, h + 1, z)))) return h;
        }
        return y - 9;
    }

    private static double dist(HydroField water, HydroField.Column c, int x, int z) {
        water.column(x, z, c);
        return c.wet() ? 0 : Math.min(32, c.wetDistance);
    }

    public static double snowMargin(SnowCover.Field snow, int x, int y, int z, int lo, int hi) {
        if (snow == null) return 96;
        double t = snow.temperature(x, z);
        if (!Double.isFinite(t)) return 96;
        // Same predicate as SnowLine.cold / SnowCover.Field.isCold, with the horizontal noise sampled once for the search.
        double off = SnowLine.EDGE * SnowLine.edge(x, z), patch = SnowLine.PATCH * SnowLine.patch(x, z);
        if (snow.effective(t, hi + off) + patch >= snow.threshold(t, hi + off)) return hi + 96 - y;
        while (lo < hi) {
            int mid = lo + ((hi - lo) >>> 1);
            double h = mid + off;
            if (snow.effective(t, h) + patch < snow.threshold(t, h)) hi = mid;
            else lo = mid + 1;
        }
        return lo - y;
    }

    private static double roadProximity(ServerLevel server, Fields f, int x, int z, boolean worldgen) {
        if (f.water == null || !server.structureManager().shouldGenerateStructures() || RoadNetwork.isPlanning()) return 0.0;
        RoadNetwork net = RoadNetwork.of(server, f.generator, f.state);
        if (net == null) return 0.0;
        // Never block the live server tick thread (sapling growth / bonemeal) on uncached village/road planning.
        // World generation must see the same plan, even when scheduled on the server thread.
        var roads = !worldgen && server.getServer().isSameThread()
                ? net.cachedRoadsAt(f.state, x >> 4, z >> 4)
                : net.roadsAt(f.state, f.water, x >> 4, z >> 4);
        if (roads.isEmpty()) return 0.0;
        double minDist2 = 24.0 * 24.0;
        for (var road : roads) {
            var line = road.line();
            if (!line.touches(x - 24, z - 24, x + 24, z + 24)) continue;
            for (int i = 0; i < line.x.length; i += 2) {
                double dx = line.x[i] - x, dz = line.z[i] - z;
                double d2 = dx * dx + dz * dz;
                if (d2 < minDist2) minDist2 = d2;
            }
        }
        if (minDist2 >= 24.0 * 24.0) return 0.0;
        double d = Math.sqrt(minDist2);
        double t = Math.clamp((24.0 - d) / 18.0, 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    /** Fast stand query without chunk reads. Pass the height difference in blocks from ForestEcology.Site. */
    public static ForestStandModel.State sampleStand(ServerLevel server, int x, int y, int z, String biome,
                                                     double slope, double convexityBlocks) {
        return sampleStand(server, x, y, z, biome, slope, convexityBlocks, false);
    }

    public static ForestStandModel.State sampleStand(ServerLevel server, int x, int y, int z, String biome,
                                                     double slope, double convexityBlocks, boolean worldgen) {
        var f = fields(server);
        var ctx = f.context();
        double t = f.temp.sampleValue(ctx, x, 0, z), m = f.moisture.sampleValue(ctx, x, 0, z);
        if (!Double.isFinite(t)) t = 0;
        if (!Double.isFinite(m)) m = 0;
        double wd = Double.POSITIVE_INFINITY, above = Double.POSITIVE_INFINITY;
        if (f.water != null) {
            var c = new HydroField.Column();
            f.water.column(x, z, c);
            wd = c.wet() ? 0 : c.wetDistance;
            int wy = c.wet() ? c.water : c.nearWater;
            if (wy != HydroModel.NO_WATER) above = y - wy;
        }
        double margin = snowMargin(f.snow, x, y, z, server.getMinY(), server.getMaxY());
        double cratonW = f.craton.weight(x, z);
        double karstW = f.landforms == null ? 0.0 : Math.clamp((f.landforms.karst(x, z) - Landforms.KARST) / 0.45, 0.0, 1.0);
        double disturb = f.landforms == null ? 0.0 : f.landforms.ecologicalDisturbance(x, z);
        double interior = f.memo.macroInteriority(f.state, f.generator, f.water, x, z, worldgen);
        double road = roadProximity(server, f, x, z, true);
        return ForestStandModel.evaluate(new ForestStandModel.Inputs(server.getSeed(), x, y, z, biome,
                Math.max(0.0, slope), ForestStandModel.convexityFromBlocks(convexityBlocks), t, m, margin, wd, above,
                0.0, cratonW, karstW, disturb, interior, road));
    }

    public static TreeSiteForces sample(WorldGenLevel world, BlockPos origin, TreeSpecies species, boolean giant) {
        return sample(world, origin, species, giant, Set.of(), Set.of());
    }

    /** Do not mistake the tree being replayed for an environmental competitor at its own site. */
    public static TreeSiteForces sample(WorldGenLevel world, BlockPos origin, TreeSpecies species, boolean giant,
                                        Set<BlockPos> ownWood, Set<BlockPos> ownLeaves) {
        return sample(world, origin, species, giant, ownWood, ownLeaves, null, null);
    }

    static TreeSiteForces forecast(WorldGenLevel world, BlockPos origin, TreeSpecies species, String biome){
        return sample(world, origin, species, false, Set.of(), Set.of(), biome, null);
    }

    static TreeSiteForces forecastCave(WorldGenLevel world, BlockPos origin, TreeSpecies species, String biome,
                                       java.util.function.IntBinaryOperator floorAt){
        return sample(world, origin, species, false, Set.of(), Set.of(), biome, floorAt);
    }

    private static TreeSiteForces sample(WorldGenLevel world, BlockPos origin, TreeSpecies species, boolean giant,
                                         Set<BlockPos> ownWood, Set<BlockPos> ownLeaves, String forecastBiome,
                                         java.util.function.IntBinaryOperator caveFloor) {
        var server = world.getLevel();
        var gen = server.getChunkSource().getGenerator();
        var cfg = dev.freshgenerator.underground.FreshWorldSettings.of(server);
        if (!FreshWorld.is(gen)) {
            return sampleForeignTerrain(world, origin, species, giant, ownWood, ownLeaves, cfg);
        }
        var f = fields(server);
        var ctx = f.context();
        var p = new BlockPos.MutableBlockPos();
        int x = origin.getX(), y = origin.getY() - 1, z = origin.getZ();
        long seed = world.getSeed();
        var biome = forecastBiome!=null ? forecastBiome : world.getBiome(origin).unwrapKey().map(k -> k.identifier().toString()).orElse("minecraft:plains");
        double t = f.temp.sampleValue(ctx, x, 0, z), m = f.moisture.sampleValue(ctx, x, 0, z);
        if (!Double.isFinite(t)) t = 0;
        if (!Double.isFinite(m)) m = 0;
        double wd = Double.POSITIVE_INFINITY, above = Double.POSITIVE_INFINITY, wx = 0, wz = 0;
        var c = new HydroField.Column();
        if (f.water != null) {
            f.water.column(x, z, c);
            wd = c.wet() ? 0 : c.wetDistance;
            int wy = c.wet() ? c.water : c.nearWater;
            if (wy != HydroModel.NO_WATER) above = y - wy;
            if (wd <= 10) {
                wx = dist(f.water, c, x - 4, z) - dist(f.water, c, x + 4, z);
                wz = dist(f.water, c, x, z - 4) - dist(f.water, c, x, z + 4);
            }
        }
        // The sea and the shallow channels in its fringe are native water, not river columns.
        if (forecastBiome==null && species == TreeSpecies.MANGROVE && biome.equals("minecraft:mangrove_swamp")) {
            int depth = 0;
            while (depth < 4 && world.getBlockState(p.set(x, y + depth + 1, z)).getFluidState().is(FluidTags.WATER)) depth++;
            if (depth > 0) { wd = 0; above = -depth; }
        }
        int[] ground = new int[4];
        double skyX = 0, skyZ = 0, covered = 0;
        boolean worldgen = world instanceof net.minecraft.server.level.WorldGenRegion;
        double interior = species == TreeSpecies.CHERRY && biome.equals("minecraft:cherry_grove")
                ? f.memo.cherryInteriority(f.state, f.generator, f.water, x, z, worldgen)
                : f.memo.macroInteriority(f.state, f.generator, f.water, x, z, worldgen);
        for (int i = 0; i < 4; i++) {
            int dx = DIR[i][0], dz = DIR[i][1], sx = x + 4 * dx, sz = z + 4 * dz;
            int g;
            if(forecastBiome!=null){
                if(caveFloor!=null){
                    g=ground[i]=caveFloor.applyAsInt(sx,sz);
                }else{
                    double h=f.height.sampleValue(ctx,sx,0,sz);
                    g=ground[i]=Double.isFinite(h)?(int)Math.ceil(h)-1:y;
                }
            }else{
                if (!DynamicTreeWorldgen.canReadTerrain(world, sx >> 4, sz >> 4)) { ground[i] = y; continue; }
                g = ground[i] = ground(world, p, sx, y, sz);
                var surface = world.getBlockState(p.set(sx, g + 1, sz));
                if (surface.getFluidState().is(FluidTags.WATER) && g + 1 >= y - 6 && wd > 4) {
                    wd = 4;
                    int w = g + 1;
                    while (w < y + 2 && world.getBlockState(p.set(sx, w + 1, sz)).getFluidState().is(FluidTags.WATER)) w++;
                    above = y - w;
                    wx = dx;
                    wz = dz;
                }
            }
            // During FEATURES a neighbouring crown can already extend into this chunk, or be absent
            // until the next feature. Predict shade from the same gap field on both sides of the seam.
            // Live growth subsequently follows the actual canopy and measured skylight below.
            double shade = 0;
            if (worldgen) {
                shade = predictedShade(seed, sx, sz, biome, interior, g - y);
            } else for (int h : LIGHT_HEIGHTS) {
                p.set(sx, Math.min(world.getMaxY(), y + h), sz);
                if (ownWood.contains(p) || ownLeaves.contains(p)) continue;
                var canopy = world.getBlockState(p);
                if (canopy.is(BlockTags.LEAVES) || canopy.is(BlockTags.LOGS) || !canopy.canBeReplaced() && !canopy.isAir()) shade += .5;
            }
            covered += shade;
            skyX -= shade * dx;
            skyZ -= shade * dz;
        }
        // Real-time phototropism on live ServerLevel: sample signed opposite LightLayer.SKY gradients
        // so growing saplings visibly lean toward forest canopy gaps, cliff clearings, or windows.
        // On a flat open platform both sides read SKY=15, producing an exact 0.0 delta.
        if (!worldgen && world instanceof ServerLevel liveServer) {
            double lightX = 0, lightZ = 0;
            var qPos = new BlockPos.MutableBlockPos();
            var qNeg = new BlockPos.MutableBlockPos();
            for (int[] pair : LIGHT_PAIRS) {
                int dx = pair[0], dz = pair[1];
                boolean diag = dx != 0 && dz != 0;
                int dist = diag ? 4 : 5;
                double invLen = diag ? 0.70710678 : 1.0;
                double w = diag ? 0.28 : 0.42;
                int px = x + dx * dist, pz = z + dz * dist;
                int nx = x - dx * dist, nz = z - dz * dist;
                if (!liveServer.hasChunkAt(qPos.set(px, y, pz)) || !liveServer.hasChunkAt(qNeg.set(nx, y, nz))) continue;
                for (int h : SKY_GRADIENT_HEIGHTS) {
                    int sy = Math.min(liveServer.getMaxY() - 1, y + h);
                    qPos.set(px, sy, pz);
                    qNeg.set(nx, sy, nz);
                    int lp = externalSky(liveServer, qPos, ownWood, ownLeaves);
                    int ln = externalSky(liveServer, qNeg, ownWood, ownLeaves);
                    double diff = (lp - ln) / 15.0;
                    lightX += diff * dx * invLen * w;
                    lightZ += diff * dz * invLen * w;
                }
            }
            skyX += lightX;
            skyZ += lightZ;
        }
        double gx = (ground[0] - ground[1]) / 8., gz = (ground[2] - ground[3]) / 8.;
        // Macro-relief convexity from the continuous terrain envelope at ±16 blocks (matching ForestEnvironment),
        // so a single 1-block grass bump on a flat plain never misclassifies a tree as an exposed ridge crest.
        double h0 = f.height.sampleValue(ctx, x, 0, z);
        // The same envelope is available during forecasting, generation and live growth, even
        // when the neighbouring chunks cannot be read. Keep the original sum for convexity.
        var east = f.height.sampleValue(ctx, x + 16, 0, z);
        var west = f.height.sampleValue(ctx, x - 16, 0, z);
        var south = f.height.sampleValue(ctx, x, 0, z + 16);
        var north = f.height.sampleValue(ctx, x, 0, z - 16);
        double hAvg = (east + west + south + north) * .25;
        double windGx = Double.isFinite(hAvg) ? ((double) east - west) / 32.0 : 0.0;
        double windGz = Double.isFinite(hAvg) ? ((double) south - north) / 32.0 : 0.0;
        double rawConvex = Double.isFinite(h0) && Double.isFinite(hAvg) ? h0 - hAvg
                : y - (ground[0] + ground[1] + ground[2] + ground[3]) * .25;
        double convex = ForestStandModel.convexityFromBlocks(rawConvex);
        double aquifer = 0;
        if (forecastBiome==null && wd > 6 && (convex < -.15 || m < -.23)) {
            for (int h = 2; h <= 9 && y - h >= world.getMinY(); h++) {
                var s = world.getBlockState(p.set(x, y - h, z));
                if (s.getFluidState().is(FluidTags.WATER)) {
                    aquifer = .45 + .5 * (9 - h) / 7.;
                    break;
                }
            }
        }
        double waterRef = Double.isFinite(above) ? y - above : world.getSeaLevel();
        var habitat = ForestHabitat.forBiome(biome);
        var fam = ForestHabitat.familyForBiome(biome);
        if (habitat == null) habitat = ForestHabitat.WOODLAND;
        if (fam == null) fam = switch (species) {
            case SPRUCE, PINE -> ForestEcology.Family.CONIFER;
            case JUNGLE, MANGROVE -> ForestEcology.Family.TROPICAL;
            case ACACIA -> ForestEcology.Family.DRY_WOODLAND;
            default -> ForestEcology.Family.TEMPERATE;
        };
        double cratonW = f.craton.weight(x, z);
        double karstW = f.landforms == null ? 0.0 : Math.clamp((f.landforms.karst(x, z) - Landforms.KARST) / 0.45, 0.0, 1.0);
        double disturb = f.landforms == null ? 0.0 : f.landforms.ecologicalDisturbance(x, z);
        double road = roadProximity(server, f, x, z, worldgen);

        double shore = Math.max(0, 1 - Math.min(28, wd) / 28);
        // Couple continuous macro forest-edge distance with local canopy-gap light vector so borders ramp cleanly.
        double edge = Math.clamp(Math.max(0.85 * (1.0 - interior), Math.hypot(skyX, skyZ)), 0.0, 1.0);
        double slopeMag = Math.hypot(gx, gz);
        var site = new ForestEcology.Site(y, waterRef, slopeMag, rawConvex, t, m, shore, edge);
        var prof = ForestGrowth.sample(seed ^ 0x6F7265737445434FL, x, z, fam, site, habitat);
        double competition = Math.clamp(prof.competition() * .72 + .28 * covered / 4, 0, 1);
        double margin = snowMargin(f.snow, x, y, z, world.getMinY(), world.getMaxY());

        ForestStandModel.State stand = ForestStandModel.evaluate(new ForestStandModel.Inputs(
                seed, x, y, z, biome, slopeMag, convex, t, m, margin, wd, above, aquifer,
                cratonW, karstW, disturb, interior, road));

        return TreeSiteForces.of(new TreeSiteForces.Site(seed, x, y, z, biome, gx, gz, convex, t, m, margin, wd, above,
                aquifer, competition, prof.exposure(), skyX, skyZ, wx, wz, giant ? 1 : prof.cohort(), stand, windGx, windGz),
                giant, cfg.treeHeightScale());
    }

    static double predictedShade(long seed, int x, int z, String biome, double interior, int rise) {
        double cover = ForestStandModel.forestCoverWeight(biome);
        double canopy = cover * (1.0 - ForestStandModel.canopyGap(seed, x, z, interior));
        double rock = 0;
        for (int height : LIGHT_HEIGHTS) if (rise >= height) rock += 0.5;
        return rock + (1.0 - rock) * canopy;
    }

    /** A lateral probe below our own crown must not steer the next replay away from that crown.
     * Only undo shade if this tree is the sole cover. A neighbour or roof keeps its real lighting. */
    private static int externalSky(ServerLevel level, BlockPos.MutableBlockPos probe,
                                   Set<BlockPos> wood, Set<BlockPos> leaves) {
        int light = level.getBrightness(LightLayer.SKY, probe);
        if (light == 15 || wood.isEmpty()) return light;
        int x = probe.getX(), y = probe.getY(), z = probe.getZ();
        int end = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x, z);
        if (end - y > TreeVoxelGraph.MAX_Y + 1) return light;
        boolean self = false;
        for (int h = y; h < end; h++) {
            probe.set(x, h, z);
            if (wood.contains(probe) || leaves.contains(probe)) self = true;
            else if (!level.getBlockState(probe).isAir()) return light;
        }
        return self ? 15 : light;
    }

    /** Safe fallback site sampler when running living trees on external terrain generators (Tectonic / Terralith / Vanilla). */
    private static TreeSiteForces sampleForeignTerrain(WorldGenLevel world, BlockPos origin, TreeSpecies species,
                                                       boolean giant, Set<BlockPos> ownWood, Set<BlockPos> ownLeaves,
                                                       FreshWorldConfig cfg) {
        var p = new BlockPos.MutableBlockPos();
        int x = origin.getX(), y = origin.getY() - 1, z = origin.getZ();
        long seed = world.getSeed();
        var biomeHolder = world.getBiome(origin);
        String biome = biomeHolder.unwrapKey().map(k -> k.identifier().toString()).orElse("minecraft:plains");
        double t = Math.clamp((biomeHolder.value().getBaseTemperature() - 0.55) * 1.1, -1.0, 1.0);
        double m = biomeHolder.value().hasPrecipitation() ? 0.25 : -0.55;
        double wd = Double.POSITIVE_INFINITY, above = Double.POSITIVE_INFINITY, wx = 0, wz = 0;
        int[] ground = new int[4];
        double skyX = 0, skyZ = 0, covered = 0;
        boolean worldgen = world instanceof net.minecraft.server.level.WorldGenRegion;
        int originCx = x >> 4, originCz = z >> 4;
        for (int i = 0; i < 4; i++) {
            int dx = DIR[i][0], dz = DIR[i][1], sx = x + 4 * dx, sz = z + 4 * dz;
            if (!DynamicTreeWorldgen.canReadTerrain(world, sx >> 4, sz >> 4)) { ground[i] = y; continue; }
            int g = ground[i] = ground(world, p, sx, y, sz);
            if (world.getBlockState(p.set(sx, g + 1, sz)).getFluidState().is(FluidTags.WATER) && g + 1 >= y - 6 && wd > 4) {
                wd = 4;
                above = Math.max(0, y - (g + 1));
                wx = dx;
                wz = dz;
            }
            if (worldgen && ((sx >> 4) != originCx || (sz >> 4) != originCz)) continue;
            double shade = 0;
            for (int h : LIGHT_HEIGHTS) {
                p.set(sx, Math.min(world.getMaxY(), y + h), sz);
                if (ownWood.contains(p) || ownLeaves.contains(p)) continue;
                var canopy = world.getBlockState(p);
                if (canopy.is(BlockTags.LEAVES) || canopy.is(BlockTags.LOGS) || (!canopy.canBeReplaced() && !canopy.isAir())) shade += .5;
            }
            covered += shade;
            skyX -= shade * dx;
            skyZ -= shade * dz;
        }
        double gx = (ground[0] - ground[1]) / 8.0, gz = (ground[2] - ground[3]) / 8.0;
        double rawConvex = y - (ground[0] + ground[1] + ground[2] + ground[3]) * 0.25;
        double convex = ForestStandModel.convexityFromBlocks(rawConvex);
        double slopeMag = Math.hypot(gx, gz);
        var habitat = ForestHabitat.forBiome(biome);
        var fam = ForestHabitat.familyForBiome(biome);
        if (habitat == null) habitat = ForestHabitat.WOODLAND;
        if (fam == null) fam = switch (species) {
            case SPRUCE, PINE -> ForestEcology.Family.CONIFER;
            case JUNGLE, MANGROVE -> ForestEcology.Family.TROPICAL;
            case ACACIA -> ForestEcology.Family.DRY_WOODLAND;
            default -> ForestEcology.Family.TEMPERATE;
        };
        double interior = ForestStandModel.forestCoverWeight(biome) >= 0.75 ? 0.62 : 0.28;
        double shore = Math.max(0.0, 1.0 - Math.min(28.0, wd) / 28.0);
        double edge = Math.clamp(Math.max(0.85 * (1.0 - interior), Math.hypot(skyX, skyZ)), 0.0, 1.0);
        var ecoSite = new ForestEcology.Site(y, world.getSeaLevel(), slopeMag, rawConvex, t, m, shore, edge);
        var prof = ForestGrowth.sample(seed ^ 0x6F7265737445434FL, x, z, fam, ecoSite, habitat);
        double competition = Math.clamp(prof.competition() * .72 + .28 * covered / 4.0, 0.0, 1.0);
        double margin = biomeHolder.value().getBaseTemperature() < 0.15f ? 12.0 : 96.0;
        ForestStandModel.State stand = ForestStandModel.evaluate(new ForestStandModel.Inputs(
                seed, x, y, z, biome, slopeMag, convex, t, m, margin, wd, above, 0.0,
                FreshWorld.models(seed).craton().weight(x, z), 0.0, 0.0, interior, 0.0));
        return TreeSiteForces.of(new TreeSiteForces.Site(seed, x, y, z, biome, gx, gz, convex, t, m, margin, wd, above,
                0.0, competition, prof.exposure(), skyX, skyZ, wx, wz, giant ? 1.0 : prof.cohort(), stand),
                giant, cfg.treeHeightScale());
    }

    /** External sky light reaching just above a living tree's own growing shoot apex (ignoring own wood/leaves). */
    public static int crownApexSkyLight(ServerLevel level, BlockPos origin, Set<BlockPos> ownWood, Set<BlockPos> ownLeaves) {
        var probe = crownApex(level, origin, ownWood, ownLeaves);
        return level.hasChunkAt(probe) ? level.getBrightness(LightLayer.SKY, probe) : 15;
    }

    static BlockPos crownApex(ServerLevel level, BlockPos origin, Set<BlockPos> ownWood, Set<BlockPos> ownLeaves) {
        int maxY = origin.getY();
        int apexX = origin.getX(), apexZ = origin.getZ();
        for (BlockPos p : ownWood) {
            if (p.getY() > maxY) {
                maxY = p.getY();
                apexX = p.getX();
                apexZ = p.getZ();
            }
        }
        var probe = new BlockPos.MutableBlockPos(apexX, Math.min(level.getMaxY() - 1, maxY + 1), apexZ);
        int limit = Math.min(level.getMaxY() - 1, maxY + 6);
        while (probe.getY() < limit && (ownWood.contains(probe) || ownLeaves.contains(probe))) {
            probe.move(Direction.UP);
        }
        return probe;
    }
}
