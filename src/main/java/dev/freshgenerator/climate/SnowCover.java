package dev.freshgenerator.climate;

import dev.freshgenerator.core.ForestEcology;
import dev.freshgenerator.core.SnowLine;
import dev.freshgenerator.landform.LandformHeat;
import dev.freshgenerator.tree.DynamicRootySoilBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.material.Fluids;

import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Function;

/** Snow and ice by the snow line (SnowLine, user request 05.12) wherever the game asks a biome for them: the top layer of
 * generation (SnowAndFreezeMixin), snowfall and freezing in the game (ServerLevelBiomeMixin), rain or snow at a place
 * (LevelSnowMixin: fire, wet entities, lightning; the client's weather through ClientLevelSnowMixin), lake ice and the
 * river biomes of the drainage model. Generation still honours the biome precipitation flag. Regional storms have
 * a separate live-only entry point. A world without the zone climate (another generator, the Nether, the
 * End) and a client without the server's data keep the native rule. */
public final class SnowCover {
    private SnowCover() { }
    private static final int SEA_LEVEL = 63;

    /** The zone temperature of a column (NaN: unknown - the native rule decides). */
    public interface Field {
        double temperature(int x, int z);
        default double coolingFactor() { return 1.0; }
        default int snowOffsetBlocks() { return 0; }
        default boolean hasCurveOverride() { return coolingFactor() != 1.0 || snowOffsetBlocks() != 0; }
        default boolean isCold(double t, int x, int y, int z) {
            return hasCurveOverride()
                    ? SnowLine.coldConfigured(t, x, y, z, coolingFactor(), snowOffsetBlocks())
                    : SnowLine.cold(t, x, y, z);
        }
        default double effective(double t, double y) {
            return hasCurveOverride()
                    ? SnowLine.effectiveConfigured(t, y, coolingFactor(), snowOffsetBlocks())
                    : SnowLine.effective(t, y);
        }
        default double threshold(double t, double y) {
            return hasCurveOverride()
                    ? SnowLine.thresholdConfigured(t, y, snowOffsetBlocks())
                    : SnowLine.threshold(t, y);
        }
    }
    /** A level's field, resolved once (LevelSnowMixin). */
    public interface Holder { Field freshgenerator$snowField(); }

    /** The client's fields (set by the client entry point; null on a dedicated server). */
    public static volatile Function<Level, Field> client = level -> null;

    /** The field of a level: the climate of the world on the server, the snow line data of the server on the client. */
    public static Field of(Level level) {
        return level instanceof Holder h ? h.freshgenerator$snowField() : null;
    }
    /** Resolution for LevelSnowMixin. */
    public static Field resolve(Level level) {
        if (level instanceof ServerLevel server) {
            if (!(server.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator noise)) return null;
            return of(server.getChunkSource().randomState(), noise.generatorSettings().value());
        }
        return client.apply(level);
    }
    /** The field of a server level, resolved once with the level (no lock per call: audit of 971f0377). */
    public static ServerField of(ServerLevel level) {
        return of((Level) level) instanceof ServerField f ? f : null;
    }

    private static final Map<RandomState, Optional<ServerField>> FIELDS = new WeakHashMap<>();
    private record LastField(java.lang.ref.WeakReference<RandomState> state, java.lang.ref.WeakReference<ServerField> field, boolean none) { }
    private static volatile LastField lastField;
    public static void clearLast() { lastField = null; }

    /** The field of a world's climate (null without the zone temperature label: not a FreshGenerator world). */
    public static ServerField of(RandomState state, NoiseGeneratorSettings settings) {
        if (state == null) return null;
        LastField l = lastField;
        if (l != null && l.state.get() == state) {
            if (l.none) return null;
            ServerField sf = l.field.get();
            if (sf != null) return sf;
        }
        synchronized (FIELDS) {
            Optional<ServerField> f = FIELDS.get(state);
            if (f != null) {
                ServerField sf = f.orElse(null);
                lastField = new LastField(new java.lang.ref.WeakReference<>(state), new java.lang.ref.WeakReference<>(sf), sf == null);
                return sf;
            }
        }
        // Do not poison FIELDS with Optional.empty() when settings is null (a later caller with real settings may resolve it).
        if (settings == null) return null;
        return of(state, dev.freshgenerator.cave.DebugFields.find(settings, dev.freshgenerator.landform.IslandBiomes.ZONE_TEMPERATURE));
    }
    /** The same for the zone temperature function of the world's settings (null: none). */
    public static ServerField of(RandomState state, DensityFunction zoneT) {
        if (state == null) return null;
        var cfg = dev.freshgenerator.underground.FreshWorldSettings.of(state);
        if (!cfg.snowLineEnabled()) return null;
        LastField l = lastField;
        if (l != null && l.state.get() == state) {
            if (l.none) return null;
            ServerField sf = l.field.get();
            if (sf != null) return sf;
        }
        synchronized (FIELDS) {
            Optional<ServerField> f = FIELDS.get(state);
            if (f != null) {
                ServerField sf = f.orElse(null);
                lastField = new LastField(new java.lang.ref.WeakReference<>(state), new java.lang.ref.WeakReference<>(sf), sf == null);
                return sf;
            }
        }
        // Compile sampler outside the global FIELDS monitor to avoid cross-lock contention with RandomState under C2ME.
        ServerField built = zoneT == null ? null : new ServerField(state.getSampler(zoneT), cfg.altitudeCoolingPercent(), cfg.snowLineOffsetBlocks());
        ServerField result;
        synchronized (FIELDS) {
            Optional<ServerField> f = FIELDS.get(state);
            if (f == null) {
                f = Optional.ofNullable(built);
                FIELDS.put(state, f);
            }
            result = f.orElse(null);
        }
        lastField = new LastField(new java.lang.ref.WeakReference<>(state), new java.lang.ref.WeakReference<>(result), result == null);
        return result;
    }

    /** The zone temperature of the world at the corners of SnowLine.CELL cells (each read once; a direct-mapped table),
     * bilinear inside: the client gets the same corners (SnowLinePayload) and decides the same. */
    public static final class ServerField implements Field {
        private record Corner(int i, int j, float t) { }
        private static final int BITS = 12, MASK = (1 << BITS) - 1;
        private final dev.freshgenerator.hydrology.Flat2DSamplerCompiler.Float2D zoneT;
        private final int coolingPercent;
        private final int snowOffsetBlocks;
        private final AtomicReferenceArray<Corner> table = new AtomicReferenceArray<>(1 << BITS);
        ServerField(DensitySampler zoneT) { this(zoneT, 100, 0); }
        ServerField(DensitySampler zoneT, int coolingPercent, int snowOffsetBlocks) {
            this.zoneT = dev.freshgenerator.hydrology.Flat2DSamplerCompiler.compileEmptyContext(zoneT);
            this.coolingPercent = coolingPercent;
            this.snowOffsetBlocks = snowOffsetBlocks;
        }
        public int coolingPercent() { return coolingPercent; }
        @Override public double coolingFactor() { return coolingPercent / 100.0; }
        @Override public int snowOffsetBlocks() { return snowOffsetBlocks; }

        /** The zone temperature at the corner (i * CELL, j * CELL). */
        public float corner(int i, int j) {
            int slot = (i * 0x9E3779B1 + j * 0x85EBCA77) >>> (32 - BITS) & MASK;
            Corner c = table.getAcquire(slot);
            if (c != null && c.i == i && c.j == j) return c.t;
            float t = zoneT.sample(i * SnowLine.CELL, j * SnowLine.CELL);
            table.setRelease(slot, new Corner(i, j, t));
            return t;
        }
        @Override public double temperature(int x, int z) {
            int i = Math.floorDiv(x, SnowLine.CELL), j = Math.floorDiv(z, SnowLine.CELL);
            return SnowLine.bilinear(corner(i, j), corner(i + 1, j), corner(i, j + 1), corner(i + 1, j + 1), x, z);
        }
        /** Whether snow lies and still water freezes at the block. */
        public boolean cold(int x, int y, int z) { return isCold(temperature(x, z), x, y, z); }
    }

    // ---- the native rules with the snow line for the temperature --------------------------------------------------

    /** The temperature part: null where the field does not know the place (the native rule decides). The height is the
     * ground's (the top of the column without leaves) where the block lies above it: the crowns of a hilltop forest took
     * snow above a green floor where they reached over the snow line (audit of 971f0377, seed 7710162651633782106 X1590
     * Z11720) - a crown is white where the ground under it is. */
    static Boolean cold(Field field, LevelReader level, BlockPos pos) {
        if (field == null) return null;
        int x = pos.getX(), z = pos.getZ();
        double t = field.temperature(x, z);
        if (Double.isNaN(t)) return null;
        int y = pos.getY();
        if (level != null) y = Math.min(y, ground(level, x, z));
        return field.isCold(t, x, y, z);
    }
    /** Top of the ground of a column: the heightmap without leaves, under the trunk and the branches of a tree standing in
     * it. That heightmap counts logs: the crowns of tall trees took the snow of their trunk tops, up to 32 blocks over a
     * bare floor (audit of d1251369 item 4, seed 2026120540 X2205 Z-502: snow at Y164 over podzol at Y146; 192 of 779
     * snowy crowns of a window). Plants, air and leaves under a branch are passed over; water is ground. */
    private static boolean isLivingTreeWood(BlockState state) {
        return state.getBlock() instanceof dev.freshgenerator.tree.DynamicBranchBlock
                || state.is(Blocks.CREAKING_HEART) || state.is(Blocks.MANGROVE_ROOTS);
    }

    // Only for sampling the snow line. Keep the separate throughfall check conservative:
    // snowfall must never pass through a log roof, mushroom cap or occupied nest.
    private static boolean aboveGround(BlockState state) {
        if (isLivingTreeWood(state) || state.is(Blocks.BEE_NEST) || state.is(Blocks.MUSHROOM_STEM)
                || state.is(Blocks.RED_MUSHROOM_BLOCK) || state.is(Blocks.BROWN_MUSHROOM_BLOCK)) return true;
        // Horizontal beams and bark/stripped building blocks are not standing tree trunks.
        if (!state.hasProperty(BlockStateProperties.AXIS)
                || state.getValue(BlockStateProperties.AXIS) != net.minecraft.core.Direction.Axis.Y) return false;
        return state.is(Blocks.OAK_LOG) || state.is(Blocks.BIRCH_LOG) || state.is(Blocks.SPRUCE_LOG)
                || state.is(Blocks.ACACIA_LOG) || state.is(Blocks.JUNGLE_LOG) || state.is(Blocks.DARK_OAK_LOG)
                || state.is(Blocks.MANGROVE_LOG) || state.is(Blocks.CHERRY_LOG) || state.is(Blocks.PALE_OAK_LOG)
                || state.is(Blocks.POPLAR_LOG);
    }

    private static final ThreadLocal<BlockPos.MutableBlockPos> GROUND_POS = ThreadLocal.withInitial(BlockPos.MutableBlockPos::new);

    static int ground(LevelReader level, int x, int z) {
        int top = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        if (top <= level.getMinY()) return top;
        BlockPos.MutableBlockPos p = GROUND_POS.get().set(x, top - 1, z);
        net.minecraft.world.level.chunk.ChunkAccess chunk = level instanceof Level l
                ? l.getChunkSource().getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false) : null;
        BlockState topState = chunk != null ? chunk.getBlockState(p) : level.getBlockState(p);
        if (!aboveGround(topState)) return top;
        for (int y = top - 2, low = Math.max(level.getMinY(), top - TRUNK_SCAN); y >= low; y--) {
            p.setY(y);
            var state = chunk != null ? chunk.getBlockState(p) : level.getBlockState(p);
            if (aboveGround(state) || state.is(BlockTags.LEAVES)) continue;
            if (!state.getFluidState().isEmpty() || state.isSolid()) return y + 1;
        }
        return top;
    }
    /** Blocks a trunk is followed down (the tallest native trees stand about 30 blocks; giant spruces of the mod more). */
    static final int TRUNK_SCAN = 64;
    /** Biome.getPrecipitationAt: none without precipitation, else snow where it is cold. */
    public static Biome.Precipitation precipitation(Field field, LevelReader level, Biome biome, BlockPos pos, Biome.Precipitation vanilla) {
        Boolean cold = cold(field, level, pos);
        if (cold == null) return vanilla;
        if (!biome.hasPrecipitation()) return Biome.Precipitation.NONE;
        return cold ? Biome.Precipitation.SNOW : Biome.Precipitation.RAIN;
    }
    /** Biome.shouldSnow: the native conditions (in the world, dark, air or snow, snow can stay) where it snows. */
    public static boolean shouldSnow(Field field, Biome biome, LevelReader level, BlockPos pos, boolean vanilla) {
        Boolean cold = cold(field, level, pos);
        if (cold == null) return vanilla;
        if (!cold || !biome.hasPrecipitation()) return false;
        return canHoldSnow(level, pos);
    }

    private static boolean canHoldSnow(LevelReader level, BlockPos pos) {
        if (!level.isInsideBuildHeight(pos.getY()) || level.getBrightness(LightLayer.BLOCK, pos) >= 10) return false;
        var state = level.getBlockState(pos);
        if ((!state.isAir() && !state.is(Blocks.SNOW)) || !Blocks.SNOW.defaultBlockState().canSurvive(level, pos)) return false;
        // Use the same retention map in the freeze feature and in weather ticks. Otherwise the
        // first snowfall paints every exposed leaf white again. Leave player hedges untouched.
        if (level instanceof WorldGenLevel world) {
            BlockPos support = pos.below();
            BlockState leaf = level.getBlockState(support);
            if (naturalLeaf(leaf)) return holdsSnow(world.getSeed(), pos.getX(), pos.getZ(),
                    leaf.is(Blocks.SPRUCE_LEAVES), leaf.getValue(LeavesBlock.DISTANCE),
                    level.getBlockState(support.below()));
        }
        return true;
    }
    private static final net.minecraft.resources.ResourceKey<Biome> STONY_SHORE = net.minecraft.resources.ResourceKey.create(
            net.minecraft.core.registries.Registries.BIOME, net.minecraft.resources.Identifier.withDefaultNamespace("stony_shore"));
    private static boolean lakeBiome(net.minecraft.core.Holder<Biome> b) {
        return !b.is(net.minecraft.tags.BiomeTags.IS_OCEAN) && !b.is(net.minecraft.tags.BiomeTags.IS_BEACH) && !b.is(STONY_SHORE);
    }
    /** Biome.shouldFreeze: the native conditions (in the world, dark, a still water source; with edges, not inside open
     * water) where it is cold. */
    public static boolean shouldFreeze(Field field, LevelReader level, BlockPos pos, boolean edges, boolean vanilla) {
        // The sea keeps the native rule: its frozen biomes leave open leads (the frozen temperature modifier); by the snow
        // line the cold seas froze into one sheet with a dotted edge on the threshold (audit of 971f0377, seed 2026120540
        // X-2400 Z1250).
        // A lake at the sea level cut off from the sea is a lake: it froze in bands by the sea's rule (audit of d1251369
        // item 10, seed 4417733 X562 Z1764: 17% of its surface ice, X491 Z1828 28%). Such water stands under the biome of
        // the land round it (CoastBiomes: pockets are land), the sea under an ocean or a beach.
        boolean pocket = pos.getY() == SEA_LEVEL - 1 && field != null && pos.getY() < SEA_LEVEL && lakeBiome(level.getBiome(pos));
        if (pos.getY() < SEA_LEVEL && !pocket) return vanilla;
        // Such a lake freezes by the snow line without its patch and edge noises (the smooth zone temperature alone): with
        // them it froze into scattered floes, 4-8 thousand blocks of a sheet of 140 thousand (audits of c3dd6c0b, seed
        // 4417733 X700 Z4450) - a lake freezes as a whole, or open toward its warm side along a smooth line.
        Boolean cold;
        if (pocket) {
            double t = field.temperature(pos.getX(), pos.getZ());
            cold = Double.isNaN(t) ? null : field.effective(t, pos.getY()) < field.threshold(t, pos.getY());
        } else cold = cold(field, level, pos);
        if (cold == null) return vanilla;
        if (!cold) return false;
        if (!level.isInsideBuildHeight(pos.getY()) || level.getBrightness(LightLayer.BLOCK, pos) >= 10) return false;
        if (!level.getFluidState(pos).is(Fluids.WATER) || !(level.getBlockState(pos).getBlock() instanceof LiquidBlock)) return false;
        if (!edges) return true;
        return !(level.isWaterAt(pos.west()) && level.isWaterAt(pos.east()) && level.isWaterAt(pos.north()) && level.isWaterAt(pos.south()));
    }

    // ---- bidirectional forest-canopy snow microclimate (Pomeroy & Schmidt 1993) ----------------------------------

    private static final int SNOW_WRITE = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static final int[][] SHELTER_DIRS = {{3, 0}, {-3, 0}, {0, 3}, {0, -3}};

    private static boolean naturalLeaf(BlockState state) {
        return state.getBlock() instanceof LeavesBlock && !state.getValue(LeavesBlock.PERSISTENT);
    }

    // Branch-proximal foliage and layered boughs retain snow better than unsupported tips.
    // Wind scours neighbouring leaves together. No per-block RNG or chunk-local coordinates.
    static boolean holdsSnow(long seed, int x, int z, boolean spruce, int distance, BlockState under) {
        if (distance >= 7) return false;
        double wind = 0.5 + 0.35 * ForestEcology.noise(seed ^ 0x540F_C417L, x / 3.6, z / 3.6)
                          + 0.15 * ForestEcology.noise(seed ^ 0x540F_791BL, x / 1.9, z / 1.9);
        boolean supported = naturalLeaf(under) || isLivingTreeWood(under) || under.is(BlockTags.LOGS);
        double retention = (spruce ? 0.68 : 0.59) - 0.075 * (distance - 1) - (supported ? 0 : 0.09);
        return wind < retention;
    }

    // Denser foliage intercepts a larger share, with no abrupt switch to bare ground at
    // three spruce leaves. Snow shed by the exposed tips contributes to the floor below.
    static int floorLayers(long seed, int x, int z, double frostMargin, int spruce, int other, boolean retained) {
        if (spruce + other == 0) return 0;
        double patch = 0.5 + 0.34 * ForestEcology.noise(seed ^ 0x540F_C011L, x / 5.5, z / 5.5)
                           + 0.16 * ForestEcology.noise(seed ^ 0x540F_31BFL, x / 2.7, z / 2.7);
        double frost = Math.clamp(frostMargin / 0.16, 0, 1);
        double throughfall = (0.82 + 0.11 * frost) / (1.0 + 0.30 * spruce + 0.09 * other);
        if (!retained) throughfall += 0.09;
        if (patch > throughfall) return 0;
        return frost > 0.65 && throughfall - patch > 0.42 ? 2 : 1;
    }

    /** Snow below a crown and in sheltered forest gaps, after the native freeze feature. */
    public static void modulateCanopySnow(WorldGenLevel level, ChunkGenerator generator, BlockPos origin) {
        ServerLevel server = level.getLevel();
        ServerField field = of(server);
        if (field == null) return;

        int x0 = origin.getX() & ~15, z0 = origin.getZ() & ~15;
        // Skip warm chunks before evaluating individual columns.
        if (!anyColdProbe(level, field, x0, z0)) return;

        long seed = level.getSeed();
        var p = new BlockPos.MutableBlockPos();
        var belowPos = new BlockPos.MutableBlockPos();

        for (int dx = 0; dx < 16; dx++) {
            int x = x0 + dx;
            for (int dz = 0; dz < 16; dz++) {
                int z = z0 + dz;
                int topM = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
                int topG = ground(level, x, z);
                if (topG <= level.getMinY() + 1 || topG >= level.getMaxY() - 2) continue;

                double t = field.temperature(x, z);
                if (Double.isNaN(t) || !field.isCold(t, x, topG, z)) continue;

                p.set(x, topG, z);
                if (!level.getBiome(p).value().hasPrecipitation()) continue;
                if (LandformHeat.hot(server, generator, p)) continue;

                double frostMargin = field.threshold(t, topG) - field.effective(t, topG);
                if (topM > topG + 1) {
                    coverFloor(level, p, belowPos, topM, frostMargin, false);
                } else {
                    // Open clearing or forest gap: gentle wind-sheltered snowdrifts (LAYERS 2..3) near tree walls.
                    if (frostMargin < 0.05) continue;
                    BlockState at = level.getBlockState(p);
                    if (!at.is(Blocks.SNOW) || at.getValue(SnowLayerBlock.LAYERS) != 1) continue;
                    belowPos.set(x, topG - 1, z);
                    BlockState below = level.getBlockState(belowPos);
                    if (!isNaturalDriftBase(below)) continue;

                    int shelter = 0;
                    for (int[] dir : SHELTER_DIRS) {
                        int sx = x + dir[0], sz = z + dir[1];
                        if (!dev.freshgenerator.tree.DynamicTreeWorldgen.canReadTerrain(level, sx >> 4, sz >> 4)) continue;
                        int sm = level.getHeight(Heightmap.Types.MOTION_BLOCKING, sx, sz);
                        if (sm >= topG + 4 && level.getBlockState(belowPos.set(sx, sm - 1, sz)).is(BlockTags.LEAVES)) {
                            shelter++;
                        }
                    }
                    if (shelter == 0) continue;
                    double driftNoise = 0.5 + 0.5 * ForestEcology.noise(seed ^ 0x540F_D817L, x / 8.5, z / 8.5);
                    double depthScore = 0.45 * driftNoise + 0.25 * Math.min(2, shelter) + Math.min(0.45, frostMargin * 1.8);
                    int layers = depthScore > 1.02 ? 3 : depthScore > 0.62 ? 2 : 1;
                    if (layers > 1) {
                        level.setBlock(p, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, layers), SNOW_WRITE);
                    }
                }
            }
        }
    }

    // A neighbour can grow into a decorated chunk after its snow feature ran. Revisit just
    // the top leaves actually written across that boundary, never a loaded or saved FULL chunk.
    public static void lateCrown(WorldGenRegion region, Map<BlockPos, BlockState> writes) {
        var center = region.getCenter();
        ServerField field = of(region.getLevel());
        if (field == null) return;
        BlockPos.MutableBlockPos scan = new BlockPos.MutableBlockPos();
        // A tree may cross into at most eight other chunks. Ask each chunk for its
        // persisted status once per tree rather than once per leaf.
        int seen = 0, decorated = 0;
        for (var entry : writes.entrySet()) {
            BlockPos leaf = entry.getKey();
            int x = leaf.getX(), z = leaf.getZ(), cx = x >> 4, cz = z >> 4;
            if ((cx == center.x() && cz == center.z()) || !naturalLeaf(entry.getValue())) continue;
            int dx = cx - center.x(), dz = cz - center.z();
            if (Math.abs(dx) > 1 || Math.abs(dz) > 1) continue;
            int bit = 1 << ((dx + 1) * 3 + dz + 1);
            if ((seen & bit) == 0) {
                seen |= bit;
                var chunk = region.getChunk(cx, cz, ChunkStatus.EMPTY, false);
                if (chunk != null && chunk.getPersistedStatus() == ChunkStatus.FEATURES) decorated |= bit;
            }
            if ((decorated & bit) == 0) continue;
            int y = leaf.getY() + 1;
            if (y != region.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z)
                    || !region.isInsideBuildHeight(y) || !region.ensureCanWrite(leaf)) continue;
            int floor = ground(region, x, z);
            double t = field.temperature(x, z);
            if (floor <= region.getMinY() + 1 || y <= floor + 1 || !field.isCold(t, x, floor, z)) continue;
            var top = leaf.above();
            var generator = region.getLevel().getChunkSource().getGenerator();
            if (region.getBlockState(top).isAir()
                    && shouldSnow(field, region.getBiome(top).value(), region, top, false)
                    && !LandformHeat.hot(region.getLevel(), generator, top))
                region.setBlock(top, Blocks.SNOW.defaultBlockState(), SNOW_WRITE);
            var p = new BlockPos(x, floor, z);
            if (region.getBiome(p).value().hasPrecipitation() && !LandformHeat.hot(region.getLevel(), generator, p))
                coverFloor(region, p, scan, y, field.threshold(t, floor) - field.effective(t, floor), true);
        }
    }

    /** -1 protects an existing floor below a roof or an unknown column; 0 is a natural dry pocket. */
    static int underCrown(LevelReader level, BlockPos floor, BlockPos.MutableBlockPos scan,
                          int top, long seed, double frostMargin) {
        if (top <= floor.getY() + 1 || top - floor.getY() > TRUNK_SCAN) return -1;
        int spruce = 0, other = 0;
        for (int y = floor.getY() + 1; y < top; y++) {
            var s = level.getBlockState(scan.set(floor.getX(), y, floor.getZ()));
            if (s.isAir() || s.is(Blocks.SNOW)) continue;
            if (!s.getFluidState().isEmpty()) return -1;
            if (naturalLeaf(s)) {
                if (s.is(Blocks.SPRUCE_LEAVES)) spruce++;
                else other++;
            } else if (!isLivingTreeWood(s)) return -1;
        }
        if (spruce + other == 0) return -1;
        boolean retained = level.getBlockState(scan.setY(top)).is(Blocks.SNOW);
        return floorLayers(seed, floor.getX(), floor.getZ(), frostMargin, spruce, other, retained);
    }

    private static void coverFloor(WorldGenLevel level, BlockPos p, BlockPos.MutableBlockPos scan,
                                   int top, double frostMargin, boolean late) {
        coverFloor(level, p, scan, top, frostMargin, late, 8);
    }

    private static void coverFloor(WorldGenLevel level, BlockPos p, BlockPos.MutableBlockPos scan,
                                   int top, double frostMargin, boolean late, int cap) {
        var at = level.getBlockState(p);
        if (!at.isAir() && !(late && at.is(Blocks.SNOW) && at.getValue(SnowLayerBlock.LAYERS) <= 3)) return;
        var below = level.getBlockState(scan.set(p.getX(), p.getY() - 1, p.getZ()));
        if (!isNaturalDriftBase(below) || !canReceiveCanopySnow(level, p, below)) return;
        int layers = Math.min(cap, underCrown(level, p, scan, top, level.getSeed(), frostMargin));
        if (layers < 0) return;
        if (level instanceof ServerLevel server)
            layers = Math.min(layers, server.getGameRules().get(GameRules.MAX_SNOW_ACCUMULATION_HEIGHT));
        if (layers <= 0 && at.isAir()) return;
        scan.setY(p.getY() - 1);
        placeSnowLayer(level, p, scan, below, layers);
    }

    /** In-game snow uses the same foliage and ground checks as generation under vanilla weather. */
    public static void tickCanopyThroughfall(ServerLevel level, BlockPos column) {
        if (!level.isRaining()) return;
        if (level.getRandom().nextFloat() >= 0.35f) return;
        ServerField field = of(level);
        if (field == null) return;
        int x = column.getX(), z = column.getZ();
        int topM = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
        int topG = ground(level, x, z);
        if (topM <= topG + 1 || topG <= level.getMinY() + 1 || topG >= level.getMaxY() - 2) return;

        double t = field.temperature(x, z);
        if (Double.isNaN(t) || !field.isCold(t, x, topG, z)) return;
        BlockPos groundPos = new BlockPos(x, topG, z);
        if (!level.getBiome(groundPos).value().hasPrecipitation()) return;
        if (LandformHeat.hotInGame(level, level.getChunkSource().getGenerator(), groundPos)) return;

        coverFloor(level, groundPos, new BlockPos.MutableBlockPos(), topM,
                field.threshold(t, topG) - field.effective(t, topG), false, 8);
    }

    private static boolean anyColdProbe(WorldGenLevel level, ServerField field, int x0, int z0) {
        int[][] pts = {{x0 + 8, z0 + 8}, {x0, z0}, {x0 + 15, z0}, {x0, z0 + 15}, {x0 + 15, z0 + 15},
                {x0 + 8, z0}, {x0 + 8, z0 + 15}, {x0, z0 + 8}, {x0 + 15, z0 + 8}};
        for (int[] pt : pts) {
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, pt[0], pt[1]);
            double t = field.temperature(pt[0], pt[1]);
            if (!Double.isNaN(t) && field.isCold(t, pt[0], y + 24, pt[1])) return true;
        }
        return false;
    }

    private static boolean canReceiveCanopySnow(WorldGenLevel level, BlockPos pos, BlockState below) {
        if (!below.getFluidState().isEmpty() || below.is(Blocks.DIRT_PATH) || below.is(Blocks.FARMLAND)
                || below.is(Blocks.ICE) || below.is(Blocks.PACKED_ICE) || below.is(Blocks.BLUE_ICE)) {
            return false;
        }
        if (level.getBrightness(LightLayer.BLOCK, pos) >= 10) return false;
        return Blocks.SNOW.defaultBlockState().canSurvive(level, pos);
    }

    private static boolean isNaturalDriftBase(BlockState below) {
        return below.is(Blocks.GRASS_BLOCK) || below.is(Blocks.DIRT) || below.is(Blocks.PODZOL)
                || below.is(Blocks.COARSE_DIRT) || below.is(Blocks.ROOTED_DIRT) || below.is(Blocks.SNOW_BLOCK)
                || below.is(Blocks.MOSS_BLOCK) || below.is(Blocks.MYCELIUM) || below.is(BlockTags.BASE_STONE_OVERWORLD)
                || below.getBlock() instanceof DynamicRootySoilBlock;
    }

    private static void placeSnowLayer(WorldGenLevel level, BlockPos pos, BlockPos belowPos, BlockState below, int layers) {
        boolean snowy = layers > 0;
        var target = snowy ? Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, layers)
                : Blocks.AIR.defaultBlockState();
        if (!level.setBlock(pos, target, SNOW_WRITE)) return;
        if (below.hasProperty(BlockStateProperties.SNOWY) && below.getValue(BlockStateProperties.SNOWY) != snowy) {
            level.setBlock(belowPos, below.setValue(BlockStateProperties.SNOWY, snowy), SNOW_WRITE);
        } else if (below.getBlock() instanceof DynamicRootySoilBlock) {
            var substrate = below.getValue(DynamicRootySoilBlock.SUBSTRATE);
            if (substrate == DynamicRootySoilBlock.Substrate.GRASS || substrate == DynamicRootySoilBlock.Substrate.SNOWY_GRASS) {
                var next = snowy ? DynamicRootySoilBlock.Substrate.SNOWY_GRASS : DynamicRootySoilBlock.Substrate.GRASS;
                if (next != substrate) level.setBlock(belowPos, below.setValue(DynamicRootySoilBlock.SUBSTRATE, next), SNOW_WRITE);
            }
        }
    }
}
