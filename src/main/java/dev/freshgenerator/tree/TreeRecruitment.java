package dev.freshgenerator.tree;

import dev.freshgenerator.core.ForestEcology;
import dev.freshgenerator.core.ForestHabitat;
import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.tree.AzaleaNocturnalCycle;
import dev.freshgenerator.core.tree.TreeSpecies;
import dev.freshgenerator.landform.LandformHeat;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** A parent gets a single dispersal attempt. Suitability belongs to the destination and is
 * shared by all parents, all species and all generations. Trying again tomorrow cannot turn
 * an unsuitable meadow into a forest, but light and real shoreline changes can open a niche. */
final class TreeRecruitment {
    private TreeRecruitment() {}
    private static final int GUARD = 6;

    record Pattern(int near, int far, int clearance, int sky) {}

    static Pattern pattern(TreeSpecies species) {
        return switch (species) {
            case OAK -> new Pattern(6, 10, 5, 11);
            case DARK_OAK, PALE_OAK -> new Pattern(6, 9, 5, 9);
            case BIRCH -> new Pattern(7, 16, 4, 13);
            case POPLAR -> new Pattern(6, 15, 4, 12);
            case SPRUCE -> new Pattern(5, 11, 4, 9);
            case PINE -> new Pattern(7, 14, 5, 13);
            case JUNGLE -> new Pattern(6, 11, 5, 10);
            case ACACIA -> new Pattern(8, 13, 6, 13);
            case CHERRY -> new Pattern(6, 16, 5, 12);
            case MANGROVE -> new Pattern(5, 12, 4, 11);
            case AZALEA -> new Pattern(AzaleaNocturnalCycle.DISPERSAL_MIN_RADIUS,
                    AzaleaNocturnalCycle.DISPERSAL_MAX_RADIUS, 5, 11);
        };
    }

    /** Fraction of ground columns that could support an additional seedling, before local
     * competition. Open habitat limits apply even after an unlimited number of attempts. */
    static double capacity(String biome) {
        var habitat = ForestHabitat.forBiome(biome);
        if (habitat == null) return switch (biome) {
            case "freshgenerator:mire" -> .014;
            case "freshgenerator:cold_steppe", "freshgenerator:tundra",
                 "freshgenerator:paramo", "freshgenerator:arid_highlands",
                 "freshgenerator:semi_desert" -> .0008;
            default -> 0;
        };
        return switch (habitat) {
            case WOODLAND, CLOSED_FOREST, TROPICAL_CANOPY -> .72;
            case MANGROVE, WETLAND -> .44;
            case SPARSE_TROPICAL, OPEN_GROVE -> .10;
            case ALPINE_EDGE -> .017;
            case DRY_SAVANNA -> .011;
            case GRASSLAND, DRY_SCRUB -> .0025;
            case COLD_OPEN -> .001;
        };
    }

    /** Altitude-adjusted forest temperature, moisture and real bank water all come from
     * the destination. These are only wild establishment preferences, never planting rules. */
    static double affinity(TreeSpecies species, double temperature, double moisture, boolean bank) {
        double warm = Math.clamp((temperature + .15) / .42, 0, 1);
        double temperate = Math.clamp((temperature + .55) / .46, 0, 1);
        double cool = Math.clamp((.65 - temperature) / .58, 0, 1);
        double wet = bank ? 1 : Math.clamp((moisture + .65) / .8, 0, 1);
        return switch (species) {
            case MANGROVE -> bank ? warm : 0;
            case JUNGLE -> warm * wet;
            case ACACIA -> warm * (1 - .36 * wet);
            case PINE -> cool * (.90 - .18 * wet);
            case SPRUCE -> cool * (.34 + .66 * wet);
            case BIRCH -> (.15 + .85 * cool) * (.46 + .54 * wet);
            case POPLAR -> (.38 + .62 * temperate) * (bank ? 1 : .42 * wet);
            case AZALEA, DARK_OAK, PALE_OAK -> temperate * wet;
            case OAK -> temperate * (.4 + .6 * wet);
            // Wild cherries keep the old upper bound on recruitment. Deep frost, hot
            // lowlands, drought and saturated banks favour other species. A stream
            // can partly offset local dryness without turning a floodplain into a grove.
            case CHERRY -> {
                double mild = Math.clamp((temperature + .49) / .25, 0, 1)
                        * Math.clamp((.62 - temperature) / .40, 0, 1);
                double supply = Math.clamp((moisture + .55 + (bank ? .20 : 0)) / .46, 0, 1);
                yield temperate * (.4 + .6 * wet) * mild * supply * (bank ? .82 : 1);
            }
        };
    }

    static boolean suitable(long seed, int x, int z, double local, double surrounding, double affinity) {
        if (local <= 0 || affinity <= 0) return false;
        // A forest fringe extends only one short step into a meadow. Its influence
        // depends on the biome mosaic, never on last generation's new tree positions.
        double edge = Math.clamp(surrounding - local, -.8, .8);
        double limit = local + (edge > 0 ? .018 : .50) * edge;
        double patch = ForestEcology.noise(seed ^ 0x2473a881L, x / 29., z / 29.);
        return GradientNoise.unit(seed ^ 0x63dace15L, x, z) < limit * (.82 + .42 * patch) * affinity;
    }

    private static String biome(ServerLevel level, BlockPos p) {
        return level.getBiome(p).unwrapKey().map(k -> k.identifier().toString()).orElse("");
    }

    // Local seed fall is unchanged in 15 attempts out of 16. The other attempt
    // models a fruit carried a little farther into an open gap, never an extra roll.
    static int cherryDistance(int draw) {
        return draw < 5 ? 12 + draw : 6 + draw % 5;
    }

    static boolean disperse(ServerLevel level, BlockPos soil, TreeSpecies species, RandomSource random) {
        boolean azalea = species == TreeSpecies.AZALEA;
        if (azalea && (!AzaleaNocturnalCycle.isNocturnalGrowthWindow(
                level.getOverworldClockTime(), level.dimensionType().hasFixedTime())
                || !level.canSeeSky(soil.above()))) {
            return false;
        }
        var plan = pattern(species);
        double angle = random.nextDouble() * (Math.PI * 2);
        boolean cherry = species == TreeSpecies.CHERRY;
        int distance = cherry ? cherryDistance(random.nextInt(80)) : plan.near + random.nextInt(plan.far - plan.near + 1);
        boolean carried = cherry && distance > 10;
        var target = soil.offset((int)Math.round(Math.cos(angle) * distance), 0,
                (int)Math.round(Math.sin(angle) * distance));
        // The guard plus two blocks for biome sampling spans at most two chunks on
        // either axis. An unloaded neighbour must not look like an apparent gap.
        int radius = azalea ? AzaleaNocturnalCycle.ANTI_CARPET_RADIUS : GUARD + 2;
        int step = azalea ? radius : 2 * radius;
        for (int dx = -radius; dx <= radius; dx += step) {
            for (int dz = -radius; dz <= radius; dz += step) {
                var q = target.offset(dx, 0, dz);
                if (!level.hasChunkAt(q) || !level.getWorldBorder().isWithinBounds(q)) return false;
            }
        }
        BlockPos spot = null;
        for (int dy = 3; dy >= -3; dy--) {
            var g = target.above(dy);
            var state = level.getBlockState(g);
            if ((state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.PODZOL) || state.is(Blocks.MOSS_BLOCK)
                    || state.is(Blocks.PALE_MOSS_BLOCK) || state.is(Blocks.DIRT)
                    || species == TreeSpecies.MANGROVE && state.is(Blocks.MUD))
                    && level.isInsideBuildHeight(g.above(2)) && level.getBlockState(g.above()).isAir()) {
                spot = g.above();
                break;
            }
        }
        if (spot == null || level.getBrightness(LightLayer.SKY, spot) < (carried ? 14 : plan.sky)) return false;
        if (azalea && !level.canSeeSky(spot)) return false;
        if (carried && !level.getBlockState(spot.above()).isAir()) return false;
        double local = capacity(biome(level, spot));
        if (local == 0) return false;
        double surrounding = .25 * (capacity(biome(level, spot.north(GUARD))) + capacity(biome(level, spot.south(GUARD)))
                + capacity(biome(level, spot.west(GUARD))) + capacity(biome(level, spot.east(GUARD))));
        if (!suitable(level.getSeed(), spot.getX(), spot.getZ(), local, surrounding, 1)) return false;
        var climate = TreeSiteSampler.climate(level, spot.below());
        boolean bank = nearWater(level, spot);
        if (!suitable(level.getSeed(), spot.getX(), spot.getZ(), local, surrounding,
                affinity(species, climate.temperature(), climate.moisture(), bank))) return false;
        BlockState sapling = TreeSaplings.saplingBlock(species).defaultBlockState();
        if (!sapling.canSurvive(level, spot) || !clear(level, spot, carried ? GUARD : plan.clearance)
                || (azalea && !azaleaNeighborhoodOpen(level, spot))
                || LandformHeat.hotInGame(level, level.getChunkSource().getGenerator(), spot)) return false;
        // Pine and spruce share the same native sapling. Start the actual juvenile here
        // if germination by biome would silently change the parent's species.
        if (TreeSaplings.species(level, spot, sapling) != species)
            return LiveTreeGrowthRuntime.plant(level, spot, species, false);
        if (!level.setBlock(spot, sapling, Block.UPDATE_ALL)) return false;
        // Azalea has no native random tick. Schedule its next nocturnal growth wake-up.
        if (azalea) {
            int delay = AzaleaNocturnalCycle.ticksUntilGrowthRetry(
                    level.getOverworldClockTime(), level.dimensionType().hasFixedTime(), random.nextInt(1601));
            level.scheduleTick(spot, sapling.getBlock(), Math.max(600, delay));
        }
        return true;
    }

    /** Keeps azalea rare: rejects self-seeding if any azalea sapling or more than one mature azalea exists within 14 blocks. */
    static boolean azaleaNeighborhoodOpen(BlockGetter level, BlockPos spot) {
        int r = AzaleaNocturnalCycle.ANTI_CARPET_RADIUS;
        int rSq = r * r;
        int matureAzaleas = 0;
        var p = new BlockPos.MutableBlockPos();
        for (int dz = -r; dz <= r; dz++) {
            for (int dx = -r; dx <= r; dx++) {
                if (dx * dx + dz * dz > rSq) continue;
                for (int dy = -6; dy <= 8; dy++) {
                    p.set(spot.getX() + dx, spot.getY() + dy, spot.getZ() + dz);
                    var s = level.getBlockState(p);
                    if (s.isAir()) continue;
                    if (s.is(Blocks.AZALEA) || s.is(Blocks.FLOWERING_AZALEA)) return false;
                    if (s.getBlock() instanceof DynamicRootySoilBlock && DynamicRootySoilBlock.species(s) == TreeSpecies.AZALEA) {
                        if (++matureAzaleas > AzaleaNocturnalCycle.MAX_NEARBY_MATURE_AZALEAS) return false;
                    }
                }
            }
        }
        return true;
    }

    static boolean nearWater(BlockGetter level, BlockPos spot) {
        var p = new BlockPos.MutableBlockPos();
        for (int dz = -3; dz <= 3; dz++) for (int dx = -3; dx <= 3; dx++) {
            if (dx * dx + dz * dz > 9) continue;
            for (int dy = -2; dy <= 0; dy++) {
                p.set(spot.getX() + dx, spot.getY() + dy, spot.getZ() + dz);
                // A waterlogged leaf, root or fence is not itself a bank.
                if (RootWater.pool(level.getBlockState(p))) return true;
            }
        }
        return false;
    }

    static boolean clear(BlockGetter level, BlockPos spot, int clearance) {
        var p = new BlockPos.MutableBlockPos();
        for (int dz = -GUARD; dz <= GUARD; dz++) for (int dx = -GUARD; dx <= GUARD; dx++) {
            boolean inner = Math.abs(dx) <= clearance && Math.abs(dz) <= clearance;
            for (int dy = -3; dy <= 4; dy++) {
                p.set(spot.getX() + dx, spot.getY() + dy, spot.getZ() + dz);
                var s = level.getBlockState(p);
                if (s.isAir()) continue;
                if (PlayerBuildGuard.isArtificial(s)) return false;
                // RoadPainter uses dirt paths (covered by the build guard) or exposed
                // gravel on every axis. Never run the road planner in a random tick.
                if (s.is(Blocks.GRAVEL) && level.getBlockState(p.above()).isAir()) return false;
                if (inner && (s.getBlock() instanceof DynamicRootySoilBlock || s.getBlock() instanceof DynamicBranchBlock
                        || s.is(BlockTags.LOGS) || s.is(BlockTags.SAPLINGS) || s.is(Blocks.MANGROVE_PROPAGULE)
                        || s.is(Blocks.AZALEA) || s.is(Blocks.FLOWERING_AZALEA))) return false;
            }
        }
        return true;
    }
}
