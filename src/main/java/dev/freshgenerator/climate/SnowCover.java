package dev.freshgenerator.climate;

import dev.freshgenerator.core.SnowLine;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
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
 * river biomes of the drainage model. The temperature of the biome no longer decides; whether a biome has precipitation
 * at all (deserts, savannas, badlands) still does. A world without the zone climate (another generator, the Nether, the
 * End) and a client without the server's data keep the native rule. */
public final class SnowCover {
    private SnowCover() { }
    private static final int SEA_LEVEL = 63;

    /** The zone temperature of a column (NaN: unknown - the native rule decides). */
    public interface Field { double temperature(int x, int z); }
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
        ServerField built = zoneT == null ? null : new ServerField(state.getSampler(zoneT));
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
        private final AtomicReferenceArray<Corner> table = new AtomicReferenceArray<>(1 << BITS);
        ServerField(DensitySampler zoneT) { this.zoneT = dev.freshgenerator.hydrology.Flat2DSamplerCompiler.compileEmptyContext(zoneT); }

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
        public boolean cold(int x, int y, int z) { return SnowLine.cold(temperature(x, z), x, y, z); }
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
        return SnowLine.cold(t, x, y, z);
    }
    /** Top of the ground of a column: the heightmap without leaves, under the trunk and the branches of a tree standing in
     * it. That heightmap counts logs: the crowns of tall trees took the snow of their trunk tops, up to 32 blocks over a
     * bare floor (audit of d1251369 item 4, seed 2026120540 X2205 Z-502: snow at Y164 over podzol at Y146; 192 of 779
     * snowy crowns of a window). Plants, air and leaves under a branch are passed over; water is ground. */
    static int ground(LevelReader level, int x, int z) {
        int top = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos(x, top - 1, z);
        if (!level.getBlockState(p).is(BlockTags.LOGS)) return top;
        for (int y = top - 2, low = Math.max(level.getMinY(), top - TRUNK_SCAN); y >= low; y--) {
            p.setY(y);
            var state = level.getBlockState(p);
            if (state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES)) continue;
            if (!state.getFluidState().isEmpty() || state.isSolid()) return y + 1;
        }
        return top;
    }
    /** Blocks a trunk is followed down (the tallest native trees stand about 30 blocks; giant spruces of the mod more). */
    static final int TRUNK_SCAN = 48;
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
        if (!level.isInsideBuildHeight(pos.getY()) || level.getBrightness(LightLayer.BLOCK, pos) >= 10) return false;
        var state = level.getBlockState(pos);
        return (state.isAir() || state.is(Blocks.SNOW)) && Blocks.SNOW.defaultBlockState().canSurvive(level, pos);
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
            cold = Double.isNaN(t) ? null : SnowLine.effective(t, pos.getY()) < SnowLine.threshold(t, pos.getY());
        } else cold = cold(field, level, pos);
        if (cold == null) return vanilla;
        if (!cold) return false;
        if (!level.isInsideBuildHeight(pos.getY()) || level.getBrightness(LightLayer.BLOCK, pos) >= 10) return false;
        if (!level.getFluidState(pos).is(Fluids.WATER) || !(level.getBlockState(pos).getBlock() instanceof LiquidBlock)) return false;
        if (!edges) return true;
        return !(level.isWaterAt(pos.west()) && level.isWaterAt(pos.east()) && level.isWaterAt(pos.north()) && level.isWaterAt(pos.south()));
    }
}
