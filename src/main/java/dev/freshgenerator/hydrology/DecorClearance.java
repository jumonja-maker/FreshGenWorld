package dev.freshgenerator.hydrology;

import dev.freshgenerator.climate.SnowCover;
import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.hydro.BaseTerrain;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.tree.FreshWorldConfig;
import dev.freshgenerator.core.tree.FreshWorldConfig.DecorCategory;
import dev.freshgenerator.road.RoadNetwork;
import dev.freshgenerator.underground.FreshWorldSettings;
import dev.freshgenerator.village.VillageTerrainPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Shared chunk-scoped context and lazy village/road clearance for world micro-decorations
 * (WaterCoastDecor and BiomeMicroDecor). Writes only own columns; avoids uncached noise-biome
 * re-evaluation by reading stored biomes within the loaded 3x3 WorldGenRegion and lazily caching
 * column ground heights. */
public final class DecorClearance {
    private record SeededNoise(long seed, GradientNoise noise) { }
    private static volatile SeededNoise lastNoise;
    private static final int UNCOMPUTED = Integer.MIN_VALUE + 1;

    static GradientNoise noiseOf(long seed) {
        long s = seed ^ 0x576f_726c_6444L;
        SeededNoise ln = lastNoise;
        if (ln != null && ln.seed == s) return ln.noise;
        GradientNoise n = new GradientNoise(s);
        lastNoise = new SeededNoise(s, n);
        return n;
    }

    public static void clearLast() { lastNoise = null; }

    final WorldGenLevel level;
    final ChunkAccess chunk;
    final NoiseBasedChunkGenerator generator;
    final RandomState state;
    final FreshWorldConfig worldConfig;
    final HydroField field;
    final BaseTerrain terrain;
    final SnowCover.ServerField snow;
    final GradientNoise noise;
    final long seed;
    final int x0, z0;
    final BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();

    /** Lazy per-column surfaceGround cache for own 16x16 columns (UNCOMPUTED until queried). */
    private final int[] groundCache = new int[256];
    /** 4x4 chunk surface biome summary (unique IDs): singleBiomeId != null when all 16 points share one biome. */
    final String[] probeBiomes;
    final String singleBiomeId;

    private List<BoundingBox> villages;
    private List<double[]> roads;

    DecorClearance(WorldGenLevel level, NoiseBasedChunkGenerator generator, RandomState state,
                   HydroField field, SnowCover.ServerField snow, int x0, int z0) {
        this.level = level;
        this.chunk = level.getChunk(x0 >> 4, z0 >> 4);
        this.generator = generator;
        this.state = state;
        this.worldConfig = FreshWorldSettings.of(state);
        this.field = field;
        this.terrain = field.model().terrain();
        this.snow = snow;
        this.seed = level.getSeed();
        this.noise = noiseOf(seed);
        this.x0 = x0;
        this.z0 = z0;
        Arrays.fill(groundCache, UNCOMPUTED);
        int[] offsets = {0, 5, 10, 15};
        ArrayList<String> unique = new ArrayList<>(4);
        int minY = level.getMinY();
        for (int oz : offsets) for (int ox : offsets) {
            int px = x0 + ox, pz = z0 + oz;
            int py = Math.max(minY, chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, ox, oz) + 1);
            String id = biomeId(level.getBiome(at.set(px, py, pz)));
            if (!unique.contains(id)) unique.add(id);
        }
        this.probeBiomes = unique.toArray(new String[0]);
        this.singleBiomeId = unique.size() == 1 ? unique.get(0) : null;
    }

    boolean own(int x, int z) { return x >= x0 && x < x0 + 16 && z >= z0 && z < z0 + 16; }

    void invalidateGroundCache() { Arrays.fill(groundCache, UNCOMPUTED); }

    BlockState get(int x, int y, int z) {
        if (own(x, z)) return chunk.getBlockState(at.set(x, y, z));
        return level.getBlockState(at.set(x, y, z));
    }

    void set(int x, int y, int z, BlockState s) {
        if (own(x, z)) {
            level.setBlock(at.set(x, y, z), s, 2);
            groundCache[((z - z0) << 4) | (x - x0)] = UNCOMPUTED;
        }
    }

    Holder<Biome> biome(int x, int y, int z) { return level.getBiome(at.set(x, y, z)); }

    /** Fast biome ID for own column (uses singleBiomeId shortcut when the chunk is uniform). */
    String ownBiomeId(int x, int y, int z) {
        if (singleBiomeId != null) return singleBiomeId;
        return biomeId(level.getBiome(at.set(x, y, z)));
    }

    static String biomeId(Holder<Biome> b) { return b.unwrapKey().map(k -> k.identifier().toString()).orElse(""); }

    /** Fast stored biome lookup safe within the 3x3 loaded WorldGenRegion (within 16 blocks of this chunk). */
    Holder<Biome> regionBiome(int x, int y, int z) {
        int cx = Math.clamp(x, x0 - 15, x0 + 30);
        int cz = Math.clamp(z, z0 - 15, z0 + 30);
        return level.getBiome(at.set(cx, y, cz));
    }

    boolean anyProbeBiome(java.util.function.Predicate<String> pred) {
        if (singleBiomeId != null) return pred.test(singleBiomeId);
        for (String id : probeBiomes) if (pred.test(id)) return true;
        return false;
    }

    boolean decorEnabled(String biomeId, DecorCategory category) {
        return worldConfig.isDecorEnabled(biomeId, category);
    }

    boolean decorEnabledAt(int x, int y, int z, DecorCategory category) {
        if (worldConfig.disabledDecorByBiome().isEmpty()) return true;
        return worldConfig.isDecorEnabled(ownBiomeId(x, y, z), category);
    }

    boolean anyProbeDecorEnabled(DecorCategory category) {
        if (worldConfig.disabledDecorByBiome().isEmpty()) return true;
        if (singleBiomeId != null) return worldConfig.isDecorEnabled(singleBiomeId, category);
        for (String id : probeBiomes) {
            if (worldConfig.isDecorEnabled(id, category)) return true;
        }
        return false;
    }

    double model(int x, int z) { return terrain.at(x, z); }

    double slope(int x, int z) {
        double gx = (terrain.at(x + 2, z) - terrain.at(x - 2, z)) / 4.0;
        double gz = (terrain.at(x, z + 2) - terrain.at(x, z - 2)) / 4.0;
        return Math.hypot(gx, gz);
    }

    /** Local height minus mean of 4 cardinal + 4 diagonal points at radius r: negative in hollows, positive on ridges. */
    double concavity(int x, int z, int r) {
        int d = Math.max(1, (int) Math.round(r * 0.7071));
        double ring = terrain.at(x + r, z) + terrain.at(x - r, z) + terrain.at(x, z + r) + terrain.at(x, z - r)
                + terrain.at(x + d, z + d) + terrain.at(x + d, z - d) + terrain.at(x - d, z + d) + terrain.at(x - d, z - d);
        return terrain.at(x, z) - ring / 8.0;
    }

    double zoneTemperature(int x, int z) {
        if (snow != null) {
            double t = snow.temperature(x, z);
            if (!Double.isNaN(t)) return t;
        }
        return 0.2;
    }

    boolean freezes(int x, int y, int z) {
        if (snow != null) return snow.cold(x, y, z);
        return biome(x, y, z).value().coldEnoughToSnow(at.set(x, y, z), level.getSeaLevel());
    }

    /** Deterministic uniform [0, 1) value for a column/key. */
    double unit(long salt, long a, long b) { return GradientNoise.unit(seed ^ salt, a, b); }

    /** Deterministic smooth patch noise in [-1, 1] at scale blocks. */
    double patch(double x, double z, double scale, double offX, double offZ) {
        return noise.fractal(x + offX, z + offZ, scale, 2);
    }

    /** Top solid natural ground block in an own column (looking through air, leaves, logs, snow layers and plants),
     * or Integer.MIN_VALUE if under water/lava or non-natural/structure surface. Lazily cached per column. */
    int surfaceGround(int x, int z) {
        if (own(x, z)) {
            int idx = ((z - z0) << 4) | (x - x0);
            int cached = groundCache[idx];
            if (cached != UNCOMPUTED) return cached;
            int computed = scanSurfaceGround(x, z);
            groundCache[idx] = computed;
            return computed;
        }
        return scanSurfaceGround(x, z);
    }

    private int scanSurfaceGround(int x, int z) {
        // Use already-primed WORLD_SURFACE_WG during FEATURES so treeless chunks never trigger a full
        // chunk scan to prime MOTION_BLOCKING_NO_LEAVES, while 64-block descent still clears tall canopies.
        int top = own(x, z)
                ? chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x - x0, z - z0)
                : level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z) - 1;
        int floor = Math.max(level.getMinY() + 1, top - 64);
        for (int y = top; y >= floor; y--) {
            BlockState s = get(x, y, z);
            if (s.isAir()) continue;
            if (!s.getFluidState().isEmpty()) return Integer.MIN_VALUE;
            if (isOverstory(s)) continue;
            return isNaturalGround(s) ? y : Integer.MIN_VALUE;
        }
        return Integer.MIN_VALUE;
    }

    static boolean isOverstory(BlockState s) {
        return s.is(BlockTags.LEAVES) || s.is(BlockTags.LOGS) || s.is(Blocks.SNOW)
                || s.canBeReplaced() || s.is(Blocks.VINE) || s.is(Blocks.MOSS_CARPET)
                || s.is(Blocks.PALE_MOSS_CARPET) || s.is(Blocks.LEAF_LITTER)
                || s.is(Blocks.WILDFLOWERS) || s.is(Blocks.CACTUS) || s.is(Blocks.CACTUS_FLOWER)
                || s.is(Blocks.SUGAR_CANE) || s.is(Blocks.BAMBOO) || s.is(Blocks.SWEET_BERRY_BUSH)
                || s.is(Blocks.BUSH) || s.is(Blocks.FIREFLY_BUSH) || s.is(Blocks.RED_SHRUB)
                || s.is(Blocks.SHORT_DRY_GRASS) || s.is(Blocks.TALL_DRY_GRASS) || s.is(Blocks.DEAD_BUSH)
                || s.is(Blocks.FERN) || s.is(Blocks.LARGE_FERN) || s.is(Blocks.SHORT_GRASS) || s.is(Blocks.TALL_GRASS)
                || s.is(Blocks.AZALEA) || s.is(Blocks.FLOWERING_AZALEA) || s.is(Blocks.SHELF_MUSHROOM)
                || s.is(Blocks.BROWN_MUSHROOM) || s.is(Blocks.RED_MUSHROOM) || s.is(Blocks.BROWN_MUSHROOM_BLOCK)
                || s.is(Blocks.RED_MUSHROOM_BLOCK) || s.is(Blocks.MUSHROOM_STEM) || s.is(Blocks.BEE_NEST);
    }

    static boolean isNaturalGround(BlockState s) {
        return s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.DIRT) || s.is(Blocks.COARSE_DIRT)
                || s.is(Blocks.PODZOL) || s.is(Blocks.ROOTED_DIRT) || s.is(Blocks.MOSS_BLOCK) || s.is(Blocks.PALE_MOSS_BLOCK)
                || s.is(Blocks.MYCELIUM) || s.is(Blocks.MUD) || s.is(Blocks.PACKED_MUD)
                || s.is(Blocks.CLAY) || s.is(Blocks.SAND) || s.is(Blocks.RED_SAND)
                || s.is(Blocks.GRAVEL) || s.is(Blocks.SANDSTONE) || s.is(Blocks.RED_SANDSTONE)
                || s.is(Blocks.STONE) || s.is(Blocks.ANDESITE) || s.is(Blocks.DIORITE)
                || s.is(Blocks.GRANITE) || s.is(Blocks.TUFF) || s.is(Blocks.BASALT)
                || s.is(Blocks.BLACKSTONE) || s.is(Blocks.SMOOTH_BASALT)
                || s.is(Blocks.CALCITE) || s.is(Blocks.SNOW_BLOCK) || s.is(BlockTags.TERRACOTTA);
    }

    static boolean isSoil(BlockState s) {
        return s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.DIRT) || s.is(Blocks.COARSE_DIRT)
                || s.is(Blocks.PODZOL) || s.is(Blocks.ROOTED_DIRT) || s.is(Blocks.MOSS_BLOCK) || s.is(Blocks.PALE_MOSS_BLOCK)
                || s.is(Blocks.MUD) || s.is(Blocks.MYCELIUM);
    }

    static boolean isArtificial(BlockState s) {
        if (s.isAir()) return false;
        Block b = s.getBlock();
        return s.is(BlockTags.PLANKS) || s.is(BlockTags.FENCES) || s.is(BlockTags.DOORS)
                || s.is(BlockTags.STAIRS) || s.is(BlockTags.SLABS) || s.is(BlockTags.WALLS)
                || s.is(BlockTags.RAILS) || s.is(BlockTags.STONE_BRICKS) || s.is(BlockTags.WOOL)
                || b == Blocks.DIRT_PATH || b == Blocks.FARMLAND || b == Blocks.SMOOTH_SANDSTONE
                || b == Blocks.TORCH || b == Blocks.WALL_TORCH || b == Blocks.LANTERN
                || b == Blocks.CHEST || b == Blocks.CRAFTING_TABLE || b == Blocks.HAY_BLOCK;
    }

    boolean nearArtificial(int x, int y, int z) {
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++)
            for (int dy = 0; dy <= 1; dy++)
                if (isArtificial(get(x + dx, y + dy, z + dz))) return true;
        return false;
    }

    /** Clears fragile ground cover (short/tall grass, ferns, wildflowers, snow layers) before placing a solid ground block. */
    void clearSoftAbove(int x, int y, int z) {
        for (int k = 1; k <= 2; k++) {
            BlockState s = get(x, y + k, z);
            if (s.isAir() || !s.getFluidState().isEmpty()) return;
            if (s.getBlock() instanceof dev.freshgenerator.tree.DynamicBranchBlock || s.is(BlockTags.LOGS)) return;
            if (s.canBeReplaced() || s.getBlock() instanceof net.minecraft.world.level.block.DoublePlantBlock
                    || s.is(Blocks.SNOW) || s.is(Blocks.MOSS_CARPET) || s.is(Blocks.PALE_MOSS_CARPET)
                    || s.is(Blocks.LEAF_LITTER) || s.is(Blocks.WILDFLOWERS) || s.is(BlockTags.FLOWERS)
                    || s.is(Blocks.FERN) || s.is(Blocks.SHORT_GRASS) || s.is(Blocks.BUSH)
                    || s.is(Blocks.SHORT_DRY_GRASS) || s.is(Blocks.TALL_DRY_GRASS) || s.is(Blocks.DEAD_BUSH)
                    || s.is(Blocks.RED_SHRUB) || s.is(Blocks.SWEET_BERRY_BUSH) || s.is(Blocks.FIREFLY_BUSH)) {
                set(x, y + k, z, Blocks.AIR.defaultBlockState());
            } else {
                return;
            }
        }
    }

    /** True when (x, z) is clear of villages (by villageMargin) and planned roads (by roadMargin beyond road half-width). */
    boolean clear(int x, int z, double villageMargin, double roadMargin) {
        for (BoundingBox b : villages()) {
            if (x >= b.minX() - villageMargin && x <= b.maxX() + villageMargin
                    && z >= b.minZ() - villageMargin && z <= b.maxZ() + villageMargin) return false;
        }
        if (roadMargin > 0) {
            for (double[] p : roadPoints()) {
                if (Math.hypot(x + 0.5 - p[0], z + 0.5 - p[1]) < p[2] + roadMargin) return false;
            }
        }
        return true;
    }

    /** True when (x, z) lies on the outer sunlit verge of a planned road (between half+0.8 and half+2.4),
     * outside any village. */
    boolean onRoadVerge(int x, int z) {
        List<double[]> pts = roadPoints();
        if (pts.isEmpty()) return false;
        double minD = Double.POSITIVE_INFINITY;
        for (double[] p : pts) {
            double d = Math.hypot(x + 0.5 - p[0], z + 0.5 - p[1]) - p[2];
            if (d < minD) minD = d;
        }
        if (minD < 0.8 || minD > 2.4) return false;
        for (BoundingBox b : villages()) {
            if (x >= b.minX() - 4 && x <= b.maxX() + 4 && z >= b.minZ() - 4 && z <= b.maxZ() + 4) return false;
        }
        return true;
    }

    boolean hasRoadsNearChunk() { return !roadPoints().isEmpty(); }

    private List<BoundingBox> villages() {
        if (villages != null) return villages;
        villages = new ArrayList<>();
        if (level instanceof WorldGenRegion region && region.getLevel().structureManager().shouldGenerateStructures()) {
            int cx = x0 >> 4, cz = z0 >> 4;
            ChunkPos center = new ChunkPos(cx, cz);
            var registry = region.getLevel().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.STRUCTURE);
            Set<net.minecraft.world.level.levelgen.structure.StructureStart> starts = null;
            boolean missingRefChunk = false;
            // Fast 3x3 STRUCTURE_REFERENCES lookup: any village piece within <= 16 blocks overlaps at least one of the 9 chunks.
            for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                ChunkAccess rc = region.getChunk(cx + di, cz + dj, net.minecraft.world.level.chunk.status.ChunkStatus.STRUCTURE_REFERENCES, false);
                if (rc == null) { missingRefChunk = true; continue; }
                var refs = rc.getAllReferences();
                if (refs.isEmpty()) continue;
                for (var entry : refs.entrySet()) {
                    var structure = entry.getKey();
                    var key = registry.getResourceKey(structure);
                    if (key.isEmpty() || !VillageTerrainPlan.villageId(key.get().identifier().toString())) continue;
                    for (long packed : entry.getValue()) {
                        int sx = ChunkPos.getX(packed), sz = ChunkPos.getZ(packed);
                        if (Math.abs(sx - cx) > 8 || Math.abs(sz - cz) > 8) continue;
                        ChunkAccess sc = region.getChunk(sx, sz, net.minecraft.world.level.chunk.status.ChunkStatus.STRUCTURE_STARTS, false);
                        if (sc == null) continue;
                        var start = sc.getStartForStructure(structure);
                        if (start == null || start.getPieces().isEmpty()) continue;
                        if (starts == null) starts = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
                        starts.add(start);
                    }
                }
            }
            if (starts != null) {
                for (var start : starts) {
                    int sx = start.getChunkPos().getMinBlockX(), sz = start.getChunkPos().getMinBlockZ();
                    boolean oversized = false;
                    for (var p : start.getPieces()) {
                        var b = p.getBoundingBox();
                        if (b.minX() < sx - 96 || b.maxX() > sx + 96 || b.minZ() < sz - 96 || b.maxZ() > sz + 96) {
                            oversized = true; break;
                        }
                    }
                    if (oversized) continue;
                    for (var piece : start.getPieces()) {
                        if (piece instanceof net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece pool
                                && pool.isCloseToChunk(center, 48)) {
                            villages.add(pool.getBoundingBox());
                        }
                    }
                }
            } else if (missingRefChunk) {
                var manager = region.getLevel().structureManager().forWorldGenRegion(region);
                for (var piece : VillageTerrainPlan.villagePieces(region, manager, center)) {
                    if (piece.isCloseToChunk(center, 48)) villages.add(piece.getBoundingBox());
                }
            }
        }
        return villages;
    }

    private List<double[]> roadPoints() {
        if (roads != null) return roads;
        roads = new ArrayList<>();
        if (!level.getLevel().structureManager().shouldGenerateStructures()) return roads;
        RoadNetwork network = RoadNetwork.of(level.getLevel(), generator, state);
        if (network == null) return roads;
        Set<Long> seen = new HashSet<>();
        int cx = x0 >> 4, cz = z0 >> 4;
        try {
            for (RoadNetwork.Road r : network.roadsNear(state, field, cx, cz, 12)) {
                var line = r.line();
                if (!seen.add(line.id)) continue;
                for (int i = 0; i < line.length(); i++) {
                    if (line.x[i] > x0 - 12 && line.x[i] < x0 + 28 && line.z[i] > z0 - 12 && line.z[i] < z0 + 28) {
                        roads.add(new double[]{line.x[i], line.z[i], line.half[i]});
                    }
                }
            }
        } catch (RuntimeException e) {
            dev.freshgenerator.core.Diagnostics.warnOnce("decor-roads", "FreshGenerator: roads unavailable to micro-decor (" + e + ")");
        }
        return roads;
    }

    /** Share of land (model ground >= 63) on rings 48 and 96 blocks around (x, z): low on open ocean coasts. */
    double coastShelter(int x, int z) {
        if (field.deltaAt(x, z) != null) return 1.0;
        int land = 0, total = 0;
        for (int r : new int[]{48, 96}) {
            for (int k = 0; k < 12; k++) {
                double a = k * (Math.PI / 6.0);
                total++;
                if (terrain.at(x + Math.cos(a) * r, z + Math.sin(a) * r) >= 63.0) land++;
            }
        }
        return (double) land / total;
    }

    static Direction horizontalDir(double u) {
        return switch ((int) (u * 4) & 3) {
            case 0 -> Direction.NORTH;
            case 1 -> Direction.EAST;
            case 2 -> Direction.SOUTH;
            default -> Direction.WEST;
        };
    }
}
