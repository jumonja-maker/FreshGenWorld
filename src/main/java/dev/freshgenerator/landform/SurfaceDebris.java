package dev.freshgenerator.landform;

import com.mojang.serialization.MapCodec;
import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.Landforms;
import dev.freshgenerator.core.hydro.BaseTerrain;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.hydrology.HydrologyDensity;
import dev.freshgenerator.hydrology.BeachHollows;
import dev.freshgenerator.hydrology.SeaReach;
import dev.freshgenerator.core.hydro.HydroModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BiomeTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.feature.Feature;

import java.util.ArrayList;
import java.util.List;

/** The debris of the land (user request 04.12: "what is missing that fits the world without a claim"):
 * <ul>
 * <li><b>Talus</b> under cliffs: a cone of broken rock at the foot of every steep wall of the mountains, gorges and
 * calderas - gravel, cobble and andesite, mossy in humid land, tuff and basalt on volcanoes - longer under higher walls,
 * with single blocks fallen off at the very foot. Treeless and flowerless: nothing grows on it.</li>
 * <li><b>Moraines</b>: low arcs of gravel, rubble and coarse soil, convex downhill, where a glacier once ended.</li>
 * <li><b>Hot springs</b> on the flanks of dormant and extinct volcanoes: a cascade of travertine (calcite) terraces, each
 * a shallow pool held by its rim, the highest over a vent of magma that bubbles.</li></ul>
 * The glacial erratics of the first version (boulders of granite, diorite and andesite, on the ground and on the moraines)
 * are gone (user 04.12: a stone tower of a big erratic, granite cubes among the ice spikes - "it looks silly and catches the
 * eye too much"); the talus and the moraines stay.
 * Every shape (cliff, ridge, cascade) is a pure function of the seed and of the model ground (BaseTerrain, the
 * carved ground of the drainage model): a chunk writes only its own columns, so a ridge or a cascade across chunk borders
 * is whole whatever the order of generation. The real blocks of the chunk only say where the ground is and what lies on
 * it. A no-op outside the current world. */
public record SurfaceDebris() implements Feature {
    public static final Identifier ID = Identifier.parse("freshgenerator:surface_debris");
    public static final MapCodec<SurfaceDebris> CODEC = MapCodec.unit(new SurfaceDebris());
    @Override public MapCodec<SurfaceDebris> codec() { return CODEC; }

    // ---- talus ------------------------------------------------------------------------------------------------------
    /** A wall: the ground rises at least WALL_STEP per block over a block (about 50 degrees) and at least WALL_MIN over the
     * next WALL_RUN blocks; the foot is the column below it. */
    static final double WALL_STEP = 1.2, WALL_MIN = 8;
    static final int WALL_RUN = 12, TALUS_SCAN = 16;
    /** The cone reaches TALUS_SHARE of the wall's height from its foot (2..TALUS_MAX blocks); the ground under it is gentle. */
    static final double TALUS_SHARE = 0.4, TALUS_GENTLE = 0.45, TALUS_FLAT = 0.6;
    static final int TALUS_MAX = 15;
    /** A foot with the ground GULLY blocks behind it higher by GULLY_RISE lies in a gully: no talus. */
    static final int GULLY = 6;
    static final double GULLY_RISE = 3;
    // ---- moraines -------------------------------------------------------------------------------------------------------
    /** Glaciated land: zone temperature below COLD_FULL fully, none above COLD_NONE; high ground counts as colder (the
     * glaciers of the mountains reached lower than the cold zones). */
    static final double COLD_NONE = -0.08, COLD_FULL = -0.30, HIGH_FROM = 150, HIGH_FULL = 210;
    static final int MORAINE_CELL = 176;
    static final double MORAINE_CHANCE = 0.30;
    // ---- hot springs ---------------------------------------------------------------------------------------------------
    static final int SPRING_POOLS_MIN = 3, SPRING_POOLS_MAX = 6;
    /** Hot springs down to the edge of the frozen zone (Iceland, Kamchatka): the cold zones were left without any (audit of
     * ef0fbd02: 2 cascades on 4 seeds, a dormant volcano of seed 5551234 at T -0.20 lost all three). Below it the pools
     * would freeze over. */
    static final double SPRING_COLD = -0.40, RIM = 1.6;
    static final int RIM_STAND = 1;

    @Override public boolean place(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin) {
        if (!(generator instanceof NoiseBasedChunkGenerator noise)) return false;
        NoiseGeneratorSettings settings = noise.generatorSettings().value();
        RandomState state = level.getLevel().getChunkSource().randomState();
        dev.freshgenerator.core.tree.FreshWorldConfig cfg = dev.freshgenerator.underground.FreshWorldSettings.of(state);
        if (!cfg.isDecorEnabled("*", dev.freshgenerator.core.tree.FreshWorldConfig.DecorCategory.SURFACE_DEBRIS)) return false;
        HydroField field = HydrologyDensity.field(state, settings);
        if (field == null) return false;
        if (!cfg.disabledDecorByBiome().isEmpty()) {
            int x0 = origin.getX() & ~15, z0 = origin.getZ() & ~15;
            int centerY = Math.max(level.getMinY(), level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x0 + 8, z0 + 8));
            String centerBiome = level.getBiome(new BlockPos(x0 + 8, centerY, z0 + 8))
                    .unwrapKey().map(k -> k.identifier().toString()).orElse("");
            if (!cfg.isDecorEnabled(centerBiome, dev.freshgenerator.core.tree.FreshWorldConfig.DecorCategory.SURFACE_DEBRIS)) {
                return false;
            }
        }
        boolean shore = cfg.isDecorEnabled("minecraft:beach", dev.freshgenerator.core.tree.FreshWorldConfig.DecorCategory.SURFACE_DEBRIS);
        boolean any = shore && BeachHollows.levelMargin(level, origin.getX() & ~15, origin.getZ() & ~15,
                field, state, settings, noise.getBiomeSource());
        Context c = new Context(level, state, settings, field, origin);
        c.noise = noise; c.random = state;
        any |= c.hotSprings();
        if (cfg.isDecorEnabled("freshgenerator:mire", dev.freshgenerator.core.tree.FreshWorldConfig.DecorCategory.SURFACE_DEBRIS))
            any |= c.bogPools();
        any |= c.oxbows();
        any |= c.riverDeposits();
        any |= c.tidalFlats();
        any |= c.arches();
        any |= c.oases();
        any |= c.talus();
        any |= c.glacial();
        any |= c.landslides();
        // The cover of the coast forms (skerries, karst towers, reefs, atolls).
        any |= CoastFormDressing.dress(level, noise, state, settings, c.x0, c.z0);
        if (shore) any |= BeachMargins.dress(c);
        return any;
    }

    /** The work of one chunk. */
    private record ClimateSamplers(DensitySampler zoneT, DensitySampler moisture) { }
    private record LastClimate(java.lang.ref.WeakReference<RandomState> state, java.lang.ref.WeakReference<ClimateSamplers> samplers) { }
    private record SeededNoise(long seed, GradientNoise noise) { }
    private static final java.util.Map<RandomState, ClimateSamplers> CLIMATE = new java.util.WeakHashMap<>();
    private static final java.util.concurrent.atomic.AtomicReferenceArray<LastClimate> LAST_CLIMATE = new java.util.concurrent.atomic.AtomicReferenceArray<>(4);
    private static volatile SeededNoise lastPatches;
    private static final int[] SHELTER_RINGS = {48, 96};
    private static final double[] ARCH_OFFSETS = {-1, -0.5, 0.5, 1};
    private static final int[] PROBE_DX = {8, 0, 15, 0, 15, 8, 8, 0, 15}, PROBE_DZ = {8, 0, 0, 15, 15, 0, 15, 8, 8};

    private static ClimateSamplers climateOf(RandomState state, NoiseGeneratorSettings settings) {
        int slot = System.identityHashCode(state) & 3;
        LastClimate lc = LAST_CLIMATE.getAcquire(slot);
        if (lc != null && lc.state.get() == state) {
            ClimateSamplers cached = lc.samplers.get();
            if (cached != null) return cached;
        }
        synchronized (CLIMATE) {
            ClimateSamplers cached = CLIMATE.get(state);
            if (cached != null) {
                LAST_CLIMATE.setRelease(slot, new LastClimate(new java.lang.ref.WeakReference<>(state), new java.lang.ref.WeakReference<>(cached)));
                return cached;
            }
        }
        var t = dev.freshgenerator.cave.DebugFields.find(settings, IslandBiomes.ZONE_TEMPERATURE);
        var m = dev.freshgenerator.cave.DebugFields.find(settings, IslandBiomes.REGIONAL_MOISTURE);
        ClimateSamplers built = new ClimateSamplers(t == null ? null : state.getSampler(t), m == null ? null : state.getSampler(m));
        synchronized (CLIMATE) {
            ClimateSamplers prev = CLIMATE.putIfAbsent(state, built);
            if (prev != null) built = prev;
        }
        LAST_CLIMATE.setRelease(slot, new LastClimate(new java.lang.ref.WeakReference<>(state), new java.lang.ref.WeakReference<>(built)));
        return built;
    }

    private static GradientNoise patchesOf(long seed) {
        long s = seed ^ 0x7461_6c75_73L;
        SeededNoise lp = lastPatches;
        if (lp != null && lp.seed == s) return lp.noise;
        GradientNoise n = new GradientNoise(s);
        lastPatches = new SeededNoise(s, n);
        return n;
    }

    /** Drops cached sampler references when a server stops. */
    public static void clearLast() {
        for (int i = 0; i < 4; i++) LAST_CLIMATE.setRelease(i, null);
        lastPatches = null;
    }

    static final class Context {
        final WorldGenLevel level;
        final HydroField field;
        final BaseTerrain terrain;
        final SeaReach sea;
        final long seed;
        final int x0, z0;
        final DensitySampler zoneT, moisture;
        SamplerContext sampling;
        final LandformDensity.World landforms;
        /** Real ground of each own column (top block of the ground, under plants and snow), or MIN_VALUE. */
        final int[] ground = new int[256];
        final BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        final HydroField.Column dryCol = new HydroField.Column(), scanCol = new HydroField.Column();
        final GradientNoise patches;
        NoiseBasedChunkGenerator noise;
        RandomState random;
        /** The ground the noise builds at a place (the top solid block, landforms and river cuts included; no decoration): the
         * heights of the pools. The model ground (before the rivers, without the gullies of the landforms) stood up to
         * 20 blocks over a cut ravine and 1-4 over the flank of a volcano (subagent audit of c7531530: a boulder of 20 blocks
         * on a stilt, pools on a pedestal of calcite). A pure function of the seed: the same from every chunk. */
        int noiseGround(int x, int z) {
            return noise.getFirstFreeHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, level, random) - 1;
        }

        Context(WorldGenLevel level, RandomState state, NoiseGeneratorSettings settings, HydroField field, BlockPos origin) {
            this.level = level; this.field = field; this.terrain = field.model().terrain(); this.seed = level.getSeed();
            x0 = (origin.getX() >> 4) << 4; z0 = (origin.getZ() >> 4) << 4;
            ClimateSamplers climate = climateOf(state, settings);
            zoneT = climate.zoneT;
            moisture = climate.moisture;
            landforms = LandformDensity.world(state, settings);
            sea = SeaReach.of(state, terrain);
            patches = patchesOf(seed);
            for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) ground[dz * 16 + dx] = findGround(x0 + dx, z0 + dz);
        }

        private SamplerContext sampler() {
            if (sampling == null) sampling = SamplerContext.builder().enableCaches().build();
            return sampling;
        }

        // ---- shared -----------------------------------------------------------------------------------------------
        /** The ground of the model (the ground the game builds, before the rivers; cached corners, cheap): the shapes are
         * decided on it. Debris keeps off the water anyway (dryColumn). */
        double model(int x, int z) { return terrain.at(x, z); }
        double zoneTemperature(int x, int z) { return zoneT == null ? 1 : zoneT.sampleValue(sampler(), x, 0, z); }
        double regionalMoisture(int x, int z) { return moisture == null ? 0 : moisture.sampleValue(sampler(), x, 0, z); }
        boolean own(int x, int z) { return x >= x0 && x < x0 + 16 && z >= z0 && z < z0 + 16; }
        int groundAt(int x, int z) { return ground[(z - z0) * 16 + (x - x0)]; }
        double unit(long a, long b) { return GradientNoise.unit(seed ^ 0x6465_6272_6973L, a, b); }

        /** The top block of the ground in an own column, under plants, trees and snow; MIN_VALUE under water or without ground. */
        int findGround(int x, int z) {
            return SurfaceDebris.findGround(level, at, x, z);
        }
        static boolean natural(BlockState s) {
            return s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.DIRT) || s.is(Blocks.COARSE_DIRT) || s.is(Blocks.PODZOL) || s.is(Blocks.ROOTED_DIRT)
                    || s.is(Blocks.STONE) || s.is(Blocks.ANDESITE) || s.is(Blocks.DIORITE) || s.is(Blocks.GRANITE) || s.is(Blocks.TUFF)
                    || s.is(Blocks.GRAVEL) || s.is(Blocks.SNOW_BLOCK) || s.is(Blocks.MOSS_BLOCK) || s.is(Blocks.BASALT)
                    || s.is(Blocks.CALCITE) || s.is(Blocks.MYCELIUM) || s.is(Blocks.MUD) || s.is(Blocks.PACKED_MUD) || s.is(Blocks.CLAY);
        }
        Holder<Biome> biome(int x, int y, int z) { return level.getBiome(at.set(x, y, z)); }
        /** Land where debris may lie: not the sea, shores, rivers, deserts, badlands (their walls are terracotta), salt
         * flats or mushroom islands. */
        boolean debrisLand(Holder<Biome> b) {
            if (b.is(BiomeTags.IS_OCEAN) || b.is(BiomeTags.IS_BEACH) || b.is(BiomeTags.IS_RIVER) || b.is(BiomeTags.IS_BADLANDS)) return false;
            String id = b.unwrapKey().map(k -> k.identifier().toString()).orElse("");
            if (random != null && !dev.freshgenerator.underground.FreshWorldSettings.of(random)
                    .isDecorEnabled(id, dev.freshgenerator.core.tree.FreshWorldConfig.DecorCategory.SURFACE_DEBRIS)) {
                return false;
            }
            return !id.equals("minecraft:desert") && !id.equals("minecraft:mushroom_fields") && !id.equals("freshgenerator:salt_flat")
                    && !id.equals("minecraft:stony_shore");
        }
        boolean dryColumn(int x, int z, double margin) {
            field.column(x, z, dryCol);
            return dryCol.wetDistance >= margin;
        }
        void set(int x, int y, int z, BlockState s) { level.setBlock(at.set(x, y, z), s, 2); }
        BlockState get(int x, int y, int z) { return level.getBlockState(at.set(x, y, z)); }
        /** Clears plants and snow over a block about to be covered. */
        /** Clears plants and snow over a block about to be covered: any plant, both halves of a tall one (flowers of a patch
         * of the neighbour chunk stayed on the rubble, the top of a large fern over air: subagent audit of c7531530). */
        void clearAbove(int x, int y, int z) {
            for (int k = 1; k <= 2; k++) {
                BlockState s = get(x, y + k, z);
                if (s.isAir() || !s.getFluidState().isEmpty()) return;
                boolean plant = s.canBeReplaced() || s.is(Blocks.SNOW) || !s.isSolid() && !s.is(net.minecraft.tags.BlockTags.LEAVES)
                        && !s.is(net.minecraft.tags.BlockTags.LOGS);
                if (!plant) return;
                set(x, y + k, z, Blocks.AIR.defaultBlockState());
            }
        }

        // ---- talus ------------------------------------------------------------------------------------------------------
        private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
        /** Share of the cone at a column (0: none, 1: the very foot), from the model ground. */
        double talusShare(int x, int z, double[] wallOut) {
            double h0 = model(x, z), best = 0;
            for (int[] d : DIRS) {
                double step = Math.hypot(d[0], d[1]);
                double prev = h0, climb = 0;
                for (int k = 1; k <= TALUS_SCAN; k++) {
                    double h = model(x + d[0] * k, z + d[1] * k);
                    double rise = (h - prev) / step;
                    if (rise >= WALL_STEP) {
                        // The foot is at k-1 blocks; the ground up to it must be gentle (a cone, not a slope).
                        double dist = (k - 1) * step;
                        // Not the floor of a gully or a V-valley: the ground rises behind the column too (a strip of talus
                        // along a thalweg, audit of ef0fbd02, seed 8675309 X-1466 Z735..875).
                        if (model(x - d[0] * GULLY, z - d[1] * GULLY) - h0 > GULLY_RISE) break;
                        if (dist > 0 && climb / dist > TALUS_GENTLE) break;
                        double wall = model(x + d[0] * (k + WALL_RUN), z + d[1] * (k + WALL_RUN)) - prev;
                        if (wall < WALL_MIN) break;
                        // Cones and fans of different length along the foot (under gullies longer), not a band of one width.
                        double lobe = 0.55 + 0.9 * (0.5 + 0.5 * patches.fractal(x * 0.9 + 1000, z * 0.9, 18, 2));
                        double reach = Math.clamp(TALUS_SHARE * wall * lobe, 2, TALUS_MAX);
                        if (dist <= reach) {
                            best = Math.max(best, 1 - dist / reach);
                            wallOut[0] = Math.max(wallOut[0], wall);
                        }
                        break;
                    }
                    climb += Math.max(0, h - prev);
                    prev = h;
                }
            }
            return best;
        }

        boolean talus() {
            // No wall within reach: the relief of the chunk and its margin is too low (most of the world).
            double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
            for (int dz = -TALUS_SCAN; dz <= 15 + TALUS_SCAN; dz += 7) for (int dx = -TALUS_SCAN; dx <= 15 + TALUS_SCAN; dx += 7) {
                double h = model(x0 + dx, z0 + dz); lo = Math.min(lo, h); hi = Math.max(hi, h);
            }
            if (hi - lo < WALL_MIN) return false;
            boolean any = false;
            double[] wall = new double[1];
            double mc = regionalMoisture(x0 + 8, z0 + 8);
            for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
                int x = x0 + dx, z = z0 + dz, g = ground[dz * 16 + dx];
                if (g == Integer.MIN_VALUE) continue;
                wall[0] = 0;
                double share = talusShare(x, z, wall);
                if (share <= 0) continue;
                // Patchy toward the outer edge of the cone: a smooth noise against the share (no ring of gravel).
                double n = 0.5 + 0.5 * patches.fractal(x, z, 9, 2);
                if (n > share * 1.25) continue;
                // Talus lies on the soil at the foot, not on the rock of the slope itself (a first version covered whole
                // steep stone slopes with gravel: seed 8675309 X-1450 Z800), and on gentle ground.
                BlockState was = get(x, g, z);
                if (!soil(was) || slope(x, z) > TALUS_FLAT || clearance(x, z) < 1) continue;
                Holder<Biome> b = biome(x, g + 1, z);
                if (!debrisLand(b) || !dryColumn(x, z, 3)) continue;
                boolean volcanic = landforms != null && landforms.volcanicGround(x, z) >= 0.5;
                BlockState top = talusBlock(x, z, volcanic, mc, b);
                BlockState below = get(x, g - 1, z);
                if (top.is(Blocks.GRAVEL) && (below.isAir() || !below.getFluidState().isEmpty())) top = Blocks.COBBLESTONE.defaultBlockState();
                clearAbove(x, g, z);
                set(x, g, z, top);
                // The cone is thickest at the foot: a second layer there, and now and then a block fallen off the wall.
                if (share > 0.65 && get(x, g + 1, z).isAir()) {
                    double u = unit(x * 31L + 1, z);
                    if (u < (share - 0.65) * 1.6) set(x, g + 1, z, talusBlock(x + 7, z + 3, volcanic, mc, b));
                    else if (u > 0.985 - 0.04 * share && wall[0] > 12) set(x, g + 1, z, boulderRock(x, z, volcanic, mc));
                }
                any = true;
            }
            return any;
        }
        static boolean soil(BlockState s) {
            return s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.DIRT) || s.is(Blocks.COARSE_DIRT) || s.is(Blocks.PODZOL) || s.is(Blocks.ROOTED_DIRT)
                    || s.is(Blocks.MOSS_BLOCK) || s.is(Blocks.PALE_MOSS_BLOCK) || s.is(Blocks.SNOW_BLOCK) || s.is(Blocks.MYCELIUM);
        }
        BlockState talusBlock(int x, int z, boolean volcanic, double moisture, Holder<Biome> b) {
            double u = unit(x * 7L + 13, z * 11L + 5);
            if (volcanic) return (u < 0.45 ? Blocks.TUFF : u < 0.75 ? Blocks.BASALT : u < 0.9 ? Blocks.GRAVEL : Blocks.BLACKSTONE).defaultBlockState();
            boolean humid = moisture > 0.12 && !b.is(BiomeTags.IS_MOUNTAIN) || moisture > 0.3;
            if (u < 0.42) return Blocks.GRAVEL.defaultBlockState();
            if (u < 0.66) return (humid && u > 0.58 ? Blocks.MOSSY_COBBLESTONE : Blocks.COBBLESTONE).defaultBlockState();
            if (u < 0.82) return Blocks.ANDESITE.defaultBlockState();
            if (u < 0.92) return Blocks.STONE.defaultBlockState();
            return Blocks.COARSE_DIRT.defaultBlockState();
        }
        BlockState boulderRock(int x, int z, boolean volcanic, double moisture) {
            if (volcanic) return Blocks.BASALT.defaultBlockState();
            double u = unit(x * 5L + 2, z * 3L + 9);
            return (u < 0.5 ? Blocks.STONE : u < 0.8 ? Blocks.COBBLESTONE : moisture > 0.15 ? Blocks.MOSSY_COBBLESTONE : Blocks.ANDESITE).defaultBlockState();
        }

        // ---- moraines -------------------------------------------------------------------------------------
        /** Weight of past glaciation at a place (0..1). */
        double glaciated(int x, int z, double groundY) {
            double t = zoneTemperature(x, z);
            double cold = Math.clamp((COLD_NONE - t) / (COLD_NONE - COLD_FULL), 0, 1);
            double high = Math.clamp((groundY - HIGH_FROM) / (HIGH_FULL - HIGH_FROM), 0, 1) * Math.clamp((0.35 - t) / 0.35, 0, 1);
            return Math.max(cold, high);
        }
        /** Slope of the model ground at a place (blocks per block over 4 blocks). */
        double slope(int x, int z) {
            double gx = (model(x + 2, z) - model(x - 2, z)) / 4, gz = (model(x, z + 2) - model(x, z - 2)) / 4;
            return Math.hypot(gx, gz);
        }

        /** A moraine arc: centre of its circle, radius, the direction it is convex to (downhill), half-angle, crest height. */
        record Moraine(double cx, double cz, double r, double dirX, double dirZ, double half, double crest, double width, long key) { }
        List<Moraine> moraines() {
            List<Moraine> out = new ArrayList<>();
            int reach = 60;
            for (int ci = Math.floorDiv(x0 - reach, MORAINE_CELL); ci <= Math.floorDiv(x0 + 15 + reach, MORAINE_CELL); ci++)
                for (int cj = Math.floorDiv(z0 - reach, MORAINE_CELL); cj <= Math.floorDiv(z0 + 15 + reach, MORAINE_CELL); cj++) {
                    long key = GradientNoise.mix(seed ^ 0x6d6f7261L ^ (ci * 0x9E3779B97F4A7C15L) ^ (cj * 0xC2B2AE3D27D4EB4FL));
                    int px = ci * MORAINE_CELL + 30 + (int) (unit(key, 21) * (MORAINE_CELL - 60));
                    int pz = cj * MORAINE_CELL + 30 + (int) (unit(key, 22) * (MORAINE_CELL - 60));
                    double g = model(px, pz);
                    if (g < 64) continue;
                    double w = glaciated(px, pz, g);
                    if (w <= 0.3 || unit(key, 23) >= MORAINE_CHANCE * w) continue;
                    double gx = (model(px + 8, pz) - model(px - 8, pz)) / 16, gz = (model(px, pz + 8) - model(px, pz - 8)) / 16;
                    double s = Math.hypot(gx, gz);
                    if (s > 0.18) continue;
                    // Downhill: the ice flowed down; on flat ground a direction of the seed.
                    double dx, dz;
                    if (s > 0.01) { dx = -gx / s; dz = -gz / s; }
                    else { double a = unit(key, 24) * Math.PI * 2; dx = Math.cos(a); dz = Math.sin(a); }
                    double r = 18 + 22 * unit(key, 25);
                    // The arc is convex downhill: its circle's centre lies uphill of the crest point (px, pz).
                    double cx = px - dx * r, cz = pz - dz * r;
                    double half = Math.toRadians(50 + 25 * unit(key, 26));
                    // A low broad bank, not a wall: 3 high and 5 wide read as a stone fence in a forest (audit of ef0fbd02,
                    // seed 2026120477 X-258 Z662); real end moraines are metres high and tens of metres wide.
                    double crest = 1.5 + unit(key, 27) * 1.5, width = 10 + 6 * unit(key, 28);
                    // The arc lies within r + width of its centre: a moraine that cannot reach the chunk costs nothing more.
                    double far = r + width + 8;
                    if (cx + far < x0 || cx - far > x0 + 15 || cz + far < z0 || cz - far > z0 + 15) continue;
                    if (!dryColumn(px, pz, r * 0.6)) continue;
                    out.add(new Moraine(cx, cz, r, dx, dz, half, crest, width, key));
                }
            return out;
        }
        /** Height of a moraine's ridge at (x, z) over the ground (0 off the ridge). */
        static double crestAt(double cx, double cz, double r, double dx, double dz, double half, double crest, double width, double x, double z) {
            double vx = x - cx, vz = z - cz, d = Math.hypot(vx, vz);
            if (d < 1e-6) return 0;
            double cos = (vx * dx + vz * dz) / d;
            double ang = Math.acos(Math.clamp(cos, -1, 1));
            if (ang > half) return 0;
            double across = Math.abs(d - r) / (width / 2);
            if (across >= 1) return 0;
            // Lower toward the ends of the arc, a rounded cross-section.
            double along = 1 - Math.pow(ang / half, 3);
            return crest * along * (0.5 + 0.5 * Math.cos(Math.PI * across));
        }

        boolean glacial() {
            double w0 = glaciated(x0 + 8, z0 + 8, model(x0 + 8, z0 + 8));
            // Nothing glacial within reach (a moraine 60 blocks off): skip the chunk cheaply.
            if (w0 <= 0 && glaciated(x0 - 40, z0 - 40, model(x0 - 40, z0 - 40)) <= 0 && glaciated(x0 + 56, z0 + 56, model(x0 + 56, z0 + 56)) <= 0
                    && glaciated(x0 - 40, z0 + 56, model(x0 - 40, z0 + 56)) <= 0 && glaciated(x0 + 56, z0 - 40, model(x0 + 56, z0 - 40)) <= 0) return false;
            boolean any = false;
            double mc = regionalMoisture(x0 + 8, z0 + 8);
            for (Moraine m : moraines()) any |= moraine(m, mc);
            return any;
        }

        boolean moraine(Moraine m, double moisture) {
            boolean any = false;
            for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
                int x = x0 + dx, z = z0 + dz, g = ground[dz * 16 + dx];
                if (g == Integer.MIN_VALUE) continue;
                double h = crestAt(m.cx, m.cz, m.r, m.dirX, m.dirZ, m.half, m.crest, m.width, x, z);
                if (h < 0.35) continue;
                h *= clearance(x, z);
                if (h < 0.35) continue;
                Holder<Biome> b = biome(x, g + 1, z);
                if (!debrisLand(b) || !dryColumn(x, z, 2)) continue;
                int top = g + (int) Math.round(h);
                for (int y = g + 1; y <= top; y++) if (!get(x, y, z).isAir() && !get(x, y, z).canBeReplaced()) { top = y - 1; break; }
                clearAbove(x, g, z);
                BlockState surface = get(x, g, z);
                // Core of rubble and soil; the surface an old, partly grown-over moraine: gravel, coarse soil, cobble, grass.
                for (int y = g; y < top; y++) set(x, y, z, Blocks.DIRT.defaultBlockState());
                double u = unit(x * 13L + 3, z * 17L + 1), n = patches.fractal(x + 400, z, 7, 2);
                BlockState cap;
                if (n > 0.25 && surface.is(Blocks.GRASS_BLOCK)) cap = Blocks.GRASS_BLOCK.defaultBlockState();
                else if (surface.is(Blocks.SNOW_BLOCK) && u < 0.5) cap = Blocks.SNOW_BLOCK.defaultBlockState();
                else cap = (u < 0.38 ? Blocks.GRAVEL : u < 0.62 ? Blocks.COARSE_DIRT : u < 0.8 ? Blocks.COBBLESTONE
                        : u < 0.9 ? (moisture > 0.15 ? Blocks.MOSSY_COBBLESTONE : Blocks.ANDESITE) : Blocks.STONE).defaultBlockState();
                if (top > g) clearAbove(x, top - 1, z);
                set(x, top, z, cap);
                ground[dz * 16 + dx] = top;
                any = true;
            }
            return any;
        }

        /** How free a column is of villages and roads (0 on a street, a house or a path, 1 from a few blocks off them): the
         * debris that builds up the ground (moraines) fades out toward them, the pools of a mire and the talus keep off
         * (audit c3dd6c0b: moraines across village streets and paths, pools round the houses of a village in a mire). Only
         * the village pieces near the chunk and the planned roads of its 3x3 chunks: pure plans, the same in any order. */
        static final double ROAD_FADE = 9;
        double clearance(int x, int z) {
            double f = 1;
            if (villages == null) nearVillage(x, z, 0);
            for (var b : villages) {
                double dx = Math.max(0, Math.max(b.minX() - x, x - b.maxX())), dz = Math.max(0, Math.max(b.minZ() - z, z - b.maxZ()));
                f = Math.min(f, Math.clamp((Math.hypot(dx, dz) - 1) / 5, 0, 1));
                if (f == 0) return 0;
            }
            // Along a road the debris fades out over ROAD_FADE blocks: over 4 blocks the moraine by a street stood in
            // fragments of 2-4 blocks (audit of 4970713a, seed -4756493632494684 X-3030 Z-437).
            for (double[] p : roadPoints()) {
                double d = Math.hypot(x + 0.5 - p[0], z + 0.5 - p[1]) - p[2];
                if (d < ROAD_FADE + 1) f = Math.min(f, Math.clamp((d - 1) / ROAD_FADE, 0, 1));
                if (f == 0) return 0;
            }
            return f;
        }
        private List<double[]> roads;
        /** Centre points of the planned roads near the chunk: {x, z, half width}. */
        List<double[]> roadPoints() {
            if (roads != null) return roads;
            roads = new ArrayList<>();
            if (noise == null || !level.getLevel().structureManager().shouldGenerateStructures()) return roads;
            dev.freshgenerator.road.RoadNetwork network = dev.freshgenerator.road.RoadNetwork.of(level.getLevel(), noise, random);
            if (network == null) return roads;
            java.util.Set<Long> seen = new java.util.HashSet<>();
            int cx = x0 >> 4, cz = z0 >> 4;
            try {
                for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++)
                    for (dev.freshgenerator.road.RoadNetwork.Road r : network.roadsAt(random, field, cx + di, cz + dj)) {
                        var line = r.line();
                        if (!seen.add(line.id)) continue;
                        for (int i = 0; i < line.length(); i++)
                            if (line.x[i] > x0 - 16 && line.x[i] < x0 + 32 && line.z[i] > z0 - 16 && line.z[i] < z0 + 32)
                                roads.add(new double[]{line.x[i], line.z[i], line.half[i]});
                    }
            } catch (RuntimeException e) {
                dev.freshgenerator.core.Diagnostics.warnOnce("debris-roads", "FreshGenerator: roads unknown to the surface debris of a chunk (" + e + ")");
            }
            return roads;
        }

        private List<net.minecraft.world.level.levelgen.structure.BoundingBox> villages;
        /** Whether a village piece lies within reach of (x, z) (oases keep off streets and houses). */
        boolean nearVillage(int x, int z, int reach) {
            if (villages == null) {
                villages = new ArrayList<>();
                if (level instanceof net.minecraft.server.level.WorldGenRegion region) {
                    var manager = region.getLevel().structureManager().forWorldGenRegion(region);
                    var center = new net.minecraft.world.level.ChunkPos(x0 >> 4, z0 >> 4);
                    for (var piece : dev.freshgenerator.village.VillageTerrainPlan.villagePieces(region, manager, center))
                        if (piece.isCloseToChunk(center, 64)) villages.add(piece.getBoundingBox());
                }
            }
            for (var b : villages)
                if (x >= b.minX() - reach && x <= b.maxX() + reach && z >= b.minZ() - reach && z <= b.maxZ() + reach) return true;
            return false;
        }

        // ---- oases ------------------------------------------------------------------------------------------------------------
        /** Oases (user request 04.12): in a desert, in a hollow between the dunes where the ground water comes near the
         * surface, a pond of 5-9 blocks with a sand bottom, a ring of grass, sugar cane at the water and a few acacias. At
         * most one per OASIS_CELL cell, at the lowest of a few points of the cell (a hollow at least OASIS_HOLLOW under the
         * ground round it); the pond's level is the noise ground at its centre - the same from every chunk. */
        static final int OASIS_CELL = 320;
        static final double OASIS_CHANCE = 0.35, OASIS_HOLLOW = 1.2;
        record Oasis(int x, int z, double r, int level, long key) { }
        net.minecraft.world.level.biome.NoiseBiomeResolver rawBiomes;
        Oasis oasisOf(int ci, int cj) {
            long key = GradientNoise.mix(seed ^ 0x6f61736973L ^ (ci * 0x9E3779B97F4A7C15L) ^ (cj * 0xC2B2AE3D27D4EB4FL));
            if (unit(key, 1) >= OASIS_CHANCE) return null;
            int bx = 0, bz = 0; double best = Double.MAX_VALUE;
            for (int t = 0; t < 10; t++) {
                int x = ci * OASIS_CELL + 40 + (int) (unit(key, 10 + t) * (OASIS_CELL - 80)), z = cj * OASIS_CELL + 40 + (int) (unit(key, 30 + t) * (OASIS_CELL - 80));
                double h = model(x, z);
                if (h < best) { best = h; bx = x; bz = z; }
            }
            if (best < 64) return null;
            double ring = 0;
            for (int k = 0; k < 8; k++) ring += model(bx + (int) (Math.cos(k * Math.PI / 4) * 24), bz + (int) (Math.sin(k * Math.PI / 4) * 24));
            if (ring / 8 - best < OASIS_HOLLOW) return null;
            // The climate's biome at the centre and round the hollow (the noise resolver: a pure function of the seed; the
            // centre may lie outside the region the chunk may read - level.getBiome there threw "Requested chunk
            // unavailable during world generation").
            if (rawBiomes == null) rawBiomes = noise.getBiomeSource().createCachingResolver(random);
            for (int k = -1; k < 8; k++) {
                int px = k < 0 ? bx : bx + (int) (Math.cos(k * Math.PI / 4) * 24), pz = k < 0 ? bz : bz + (int) (Math.sin(k * Math.PI / 4) * 24);
                if (!rawBiomes.getNoiseBiome(px >> 2, ((int) best + 1) >> 2, pz >> 2).is(net.minecraft.world.level.biome.Biomes.DESERT)) return null;
            }
            if (!dryColumn(bx, bz, 20) || nearVillage(bx, bz, 16)) return null;
            double r = 5 + 4 * unit(key, 2);
            return new Oasis(bx, bz, r, noiseGround(bx, bz), key);
        }
        boolean oases() {
            boolean any = false;
            int reach = 20;
            for (int ci = Math.floorDiv(x0 - reach, OASIS_CELL); ci <= Math.floorDiv(x0 + 15 + reach, OASIS_CELL); ci++)
                for (int cj = Math.floorDiv(z0 - reach, OASIS_CELL); cj <= Math.floorDiv(z0 + 15 + reach, OASIS_CELL); cj++) {
                    // Cheap test first: the cell's oasis can only reach this chunk from its interior band.
                    Oasis o = oasisOf(ci, cj);
                    if (o == null || o.x + o.r + 8 < x0 || o.x - o.r - 8 > x0 + 15 || o.z + o.r + 8 < z0 || o.z - o.r - 8 > z0 + 15) continue;
                    any |= oasis(o);
                }
            return any;
        }
        /** The ground of an own desert column: the top block of sand, sandstone or soil under plants, trees and cacti;
         * MIN_VALUE under water. */
        int sandGround(int x, int z) {
            return SurfaceDebris.sandGround(level, at, x, z);
        }
        /** Removes a cactus (and its flower) standing on the ground at y: it would pop off the grass or stand in the pond. */
        void clearCactus(int x, int y, int z) {
            for (int k = 1; k <= 5; k++) {
                BlockState s = get(x, y + k, z);
                if (!s.is(Blocks.CACTUS) && !s.is(Blocks.CACTUS_FLOWER)) return;
                set(x, y + k, z, Blocks.AIR.defaultBlockState());
            }
        }
        /** Distance from the oasis centre with a frayed edge (a pure function: the same from every chunk). */
        double oasisDistance(Oasis o, int x, int z) {
            return Math.hypot(x + 0.5 - o.x, z + 0.5 - o.z) + 0.8 * patches.fractal(x * 1.3 + 3000, z * 1.3, 6, 2);
        }
        boolean oasis(Oasis o) {
            boolean any = false;
            int L = o.level;
            BlockState sand = Blocks.SAND.defaultBlockState(), water = Blocks.WATER.defaultBlockState(), grass = Blocks.GRASS_BLOCK.defaultBlockState();
            List<int[]> cane = new ArrayList<>(), trees = new ArrayList<>();
            for (int x = Math.max(x0, (int) Math.floor(o.x - o.r - 8)); x <= Math.min(x0 + 15, (int) Math.ceil(o.x + o.r + 8)); x++)
                for (int z = Math.max(z0, (int) Math.floor(o.z - o.r - 8)); z <= Math.min(z0 + 15, (int) Math.ceil(o.z + o.r + 8)); z++) {
                    int g = sandGround(x, z);
                    if (g == Integer.MIN_VALUE) continue;
                    clearCactus(x, g, z);
                    double d = oasisDistance(o, x, z);
                    if (d <= o.r) {
                        // The pond: sand bottom 1-3 blocks under the level (deeper toward the middle), water up to the level.
                        int depth = 1 + (int) Math.round(2 * Math.max(0, 1 - d / o.r));
                        int floor = L - depth;
                        for (int y = Math.min(g, floor) - 1; y <= floor; y++) set(x, y, z, sand);
                        for (int y = floor + 1; y <= L; y++) set(x, y, z, water);
                        for (int y = L + 1; y <= Math.max(g, L) + 2; y++) if (!get(x, y, z).isAir()) set(x, y, z, Blocks.AIR.defaultBlockState());
                        any = true;
                    } else if (d <= o.r + RIM) {
                        // The bank: solid at the level all round (no leak), grass on it, sugar cane by the water.
                        // Grass only on top: grass under sand turns to dirt (settle of d1ae0d50).
                        for (int y = Math.min(g, L) - 1; y <= L; y++) if (y > g || y == L) set(x, y, z, y == L && g <= L ? grass : sand);
                        if (g > L) set(x, g, z, grass);
                        clearAbove(x, Math.max(g, L), z);
                        // Sugar cane needs water beside the block it stands on: only on the bank at the level, next to the pond.
                        if (g <= L && unit(x * 3L + o.key, z) < 0.55 && (oasisDistance(o, x + 1, z) <= o.r || oasisDistance(o, x - 1, z) <= o.r
                                || oasisDistance(o, x, z + 1) <= o.r || oasisDistance(o, x, z - 1) <= o.r)) cane.add(new int[]{x, L + 1, z});
                        any = true;
                    } else if (d <= o.r + 7 && patches.fractal(x + 5000, z, 5, 1) > -0.25 + (d - o.r) * 0.08) {
                        // The green ring: grass on the sand, fading out into the dunes.
                        BlockState top = get(x, g, z);
                        if (top.is(Blocks.SAND)) { clearAbove(x, g, z); set(x, g, z, grass); any = true; }
                        if (d > o.r + 2.5 && unit(x * 7L + o.key, z * 3L) < 0.035) trees.add(new int[]{x, g + 1, z});
                    }
                }
            for (int[] c : cane) {
                int h = 1 + (int) (unit(c[0] * 5L + o.key, c[2]) * 3);
                for (int k = 0; k < h; k++) if (get(c[0], c[1] + k, c[2]).isAir()) set(c[0], c[1] + k, c[2], Blocks.SUGAR_CANE.defaultBlockState());
            }
            if (!trees.isEmpty() && noise != null) {
                for (int[] t : trees) {
                    if (!get(t[0], t[1] - 1, t[2]).is(Blocks.GRASS_BLOCK)) continue;
                    var base=new BlockPos(t[0],t[1],t[2]);
                    double roll=unit(o.key + t[0]*31L,t[2]);
                    var species=roll<.33 ? dev.freshgenerator.core.tree.TreeSpecies.JUNGLE : dev.freshgenerator.core.tree.TreeSpecies.ACACIA;
                    if(roll<.09) dev.freshgenerator.tree.DynamicTreeWorldgen.placeSpecies(level,base,species,true,4);
                    else dev.freshgenerator.tree.DynamicTreeWorldgen.placeSpecies(level,base,species,true);
                }
            }
            return any;
        }

        // ---- oxbow lakes -----------------------------------------------------------------------------------------------------
        /** The still water of an oxbow lake (HydroReach.oxbow): lily pads on it, reeds (sugar cane) where its bank meets the
         * water. Own columns only; the lake itself is the drainage model's. */
        boolean oxbows() {
            if (!field.oxbowNearChunk(x0, z0)) return false;
            boolean any = false;
            for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
                int x = x0 + dx, z = z0 + dz;
                int top = level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z) - 1;
                BlockState s = get(x, top, z);
                if (s.is(Blocks.WATER) && s.getFluidState().isSource() && field.oxbowAt(x, z)) {
                    if (unit(x * 17L + 3, z * 29L + 1) < 0.16 && get(x, top + 1, z).isAir() && !freezes(x, top, z)) {
                        set(x, top + 1, z, Blocks.LILY_PAD.defaultBlockState()); any = true;
                    }
                    continue;
                }
                // A bank column beside the lake's water: reeds.
                int g = ground[dz * 16 + dx];
                if (g == Integer.MIN_VALUE || !(get(x, g, z).is(Blocks.GRASS_BLOCK) || get(x, g, z).is(Blocks.DIRT) || get(x, g, z).is(Blocks.SAND))) continue;
                if (unit(x * 7L + 11, z * 13L + 5) >= 0.45 || !get(x, g + 1, z).isAir()) continue;
                boolean wet = false;
                for (int[] d : DIRS) {
                    if (Math.abs(d[0]) + Math.abs(d[1]) != 1) continue;
                    BlockState n = get(x + d[0], g, z + d[1]);
                    if (n.is(Blocks.WATER) && field.oxbowAt(x + d[0], z + d[1])) { wet = true; break; }
                }
                if (!wet) continue;
                int h = 1 + (int) (unit(x * 5L + 1, z * 3L + 7) * 3);
                for (int k = 1; k <= h; k++) if (get(x, g + k, z).isAir()) set(x, g + k, z, Blocks.SUGAR_CANE.defaultBlockState());
                any = true;
            }
            return any;
        }

        // ---- landslides ------------------------------------------------------------------------------------------------
        /** Landslide scars (user request 08.12): on a steep mountain flank (slope SLIDE_SLOPE_MIN..MAX over the source, at least
         * SLIDE_DROP blocks of fall over 60 blocks down) of a humid climate, or near a rift or a volcano at any moisture,
         * now and then a slope failed: a scar elongated down the slope where the soil is gone (bare rock, gravel, a little
         * coarse soil: no forest grows back on it at once) and below it, where the ground flattens, a hummocky lobe of the
         * debris 1-2 blocks high (gravel, cobble, mossy cobble, coarse soil). At most one per SLIDE_CELL cell. Decided on the
         * ground of the model: the same from every chunk. */
        static final int SLIDE_CELL = 224;
        static final double SLIDE_CHANCE = 0.32, SLIDE_SLOPE_MIN = 0.7, SLIDE_SLOPE_MAX = 1.6, SLIDE_DROP = 36;
        record Slide(double x, double z, double dx, double dz, double length, double width, double lx, double lz, double lr, long key) { }
        Slide slideOf(int ci, int cj) {
            long key = GradientNoise.mix(seed ^ 0x736c6964L ^ (ci * 0x9E3779B97F4A7C15L) ^ (cj * 0xC2B2AE3D27D4EB4FL));
            if (unit(key, 1) >= SLIDE_CHANCE) return null;
            for (int t = 0; t < 4; t++) {
                int px = ci * SLIDE_CELL + 40 + (int) (unit(key, 10 + t) * (SLIDE_CELL - 80)), pz = cj * SLIDE_CELL + 40 + (int) (unit(key, 20 + t) * (SLIDE_CELL - 80));
                double h = model(px, pz);
                if (h < 90) continue;
                double gx = (model(px + 6, pz) - model(px - 6, pz)) / 12, gz = (model(px, pz + 6) - model(px, pz - 6)) / 12, sl = Math.hypot(gx, gz);
                if (sl < SLIDE_SLOPE_MIN || sl > SLIDE_SLOPE_MAX) continue;
                double dx = -gx / sl, dz = -gz / sl;
                if (h - model((int) Math.round(px + dx * 60), (int) Math.round(pz + dz * 60)) < SLIDE_DROP) continue;
                double m = regionalMoisture(px, pz);
                boolean shaken = landforms != null && (landforms.nearRift(px, pz, 300) || landforms.volcanicGround(px, pz) > 0.2);
                if (m < 0.05 && !shaken) continue;
                if (zoneTemperature(px, pz) < -0.45) continue;   // frozen ground: no slides of wet soil
                // The foot: down the slope until it flattens (or 110 blocks).
                double lx = px, lz = pz;
                for (int k = 8; k <= 110; k += 6) {
                    lx = px + dx * k; lz = pz + dz * k;
                    int ix = (int) Math.round(lx), iz = (int) Math.round(lz);
                    double fx = (model(ix + 4, iz) - model(ix - 4, iz)) / 8, fz = (model(ix, iz + 4) - model(ix, iz - 4)) / 8;
                    if (Math.hypot(fx, fz) < 0.3) break;
                }
                if (!dryColumn((int) Math.round(lx), (int) Math.round(lz), 6)) continue;
                double length = 26 + 30 * unit(key, 30 + t), width = 10 + 12 * unit(key, 40 + t);
                return new Slide(px, pz, dx, dz, length, width, lx, lz, width * (0.9 + 0.5 * unit(key, 50 + t)), key);
            }
            return null;
        }
        boolean landslides() {
            // Only steep country: the relief of the chunk and round it.
            double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
            for (int dz = -112; dz <= 127; dz += 32) for (int dx = -112; dx <= 127; dx += 32) { double h = model(x0 + dx, z0 + dz); lo = Math.min(lo, h); hi = Math.max(hi, h); }
            if (hi < 90 || hi - lo < 24) return false;
            boolean any = false;
            int reach = 140;
            for (int ci = Math.floorDiv(x0 - reach, SLIDE_CELL); ci <= Math.floorDiv(x0 + 15 + reach, SLIDE_CELL); ci++)
                for (int cj = Math.floorDiv(z0 - reach, SLIDE_CELL); cj <= Math.floorDiv(z0 + 15 + reach, SLIDE_CELL); cj++) {
                    Slide sl = slideOf(ci, cj);
                    if (sl == null) continue;
                    double ex = Math.max(sl.length, Math.abs(sl.lx - sl.x) + sl.lr) + 12;
                    if (sl.x + ex < x0 || sl.x - ex > x0 + 15 || sl.z + ex < z0 || sl.z - ex > z0 + 15) continue;
                    any |= slide(sl);
                }
            return any;
        }
        boolean slide(Slide sl) {
            boolean any = false;
            for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
                int x = x0 + dx, z = z0 + dz, g = ground[dz * 16 + dx];
                if (g == Integer.MIN_VALUE) continue;
                double rx = x + 0.5 - sl.x, rz = z + 0.5 - sl.z;
                double along = rx * sl.dx + rz * sl.dz, across = -rx * sl.dz + rz * sl.dx;
                // The scar: from a little above the source down its length, wider in the middle, a frayed edge.
                double fray = 0.18 * patches.fractal(x * 1.7 + 9000, z * 1.7, 6, 2);
                double half = sl.width / 2 * Math.sqrt(Math.max(0, 1 - Math.pow((along - sl.length * 0.35) / (sl.length * 0.68), 2)));
                boolean scar = along > -sl.length * 0.33 && along < sl.length && Math.abs(across) < half * (1 + fray);
                double lr = Math.hypot(x + 0.5 - sl.lx, z + 0.5 - sl.lz) / (sl.lr * (1 + fray));
                if (!scar && lr >= 1) continue;
                BlockState top = get(x, g, z);
                if (!soil(top) || top.is(Blocks.SNOW_BLOCK) || clearance(x, z) < 1 || !dryColumn(x, z, 3)) continue;
                double u = unit(x * 29L + 11, z * 31L + 7);
                if (scar) {
                    clearAbove(x, g, z);
                    set(x, g, z, (u < 0.4 ? Blocks.STONE : u < 0.62 ? Blocks.ANDESITE : u < 0.88 ? Blocks.GRAVEL : Blocks.COARSE_DIRT).defaultBlockState());
                    any = true;
                    continue;
                }
                // The lobe: hummocks up to two blocks over the ground, thinning to its edge.
                double hgt = 2.2 * (1 - lr * lr) * (0.55 + 0.45 * (0.5 + 0.5 * patches.fractal(x * 1.3 + 4000, z * 1.3, 7, 2)));
                int add = (int) Math.round(hgt);
                int topY = g + add;
                for (int y = g + 1; y <= topY; y++) if (!get(x, y, z).isAir() && !get(x, y, z).canBeReplaced()) { topY = y - 1; break; }
                clearAbove(x, g, z);
                for (int y = g; y < topY; y++) set(x, y, z, Blocks.DIRT.defaultBlockState());
                BlockState cap = (u < 0.35 ? Blocks.GRAVEL : u < 0.55 ? Blocks.COBBLESTONE : u < 0.7 ? Blocks.MOSSY_COBBLESTONE
                        : u < 0.85 ? Blocks.COARSE_DIRT : Blocks.GRASS_BLOCK).defaultBlockState();
                if (cap.is(Blocks.GRAVEL) && topY == g && (get(x, g - 1, z).isAir() || !get(x, g - 1, z).getFluidState().isEmpty())) cap = Blocks.COBBLESTONE.defaultBlockState();
                if (topY > g) clearAbove(x, topY - 1, z);
                set(x, topY, z, cap);
                ground[dz * 16 + dx] = topY;
                any = true;
            }
            return any;
        }

        // ---- tidal flats ------------------------------------------------------------------------------------------------
        /** Mud flats (user request 08.12): in a sheltered bay (land on most sides within 48-96 blocks) and at the mouths of
         * rivers, the floor of the shallow sea (at most FLAT_DEPTH under the water) and the shore at the water's level are mud
         * and clay in patches, not clean sand - the silt the rivers bring settles where no swell stirs it (the Wadden Sea,
         * the Severn). Not where the sea freezes. Only the top block. */
        static final int FLAT_DEPTH = 3;
        static final double FLAT_SHELTER = 0.6;
        boolean tidalFlats() {
            boolean any = false;
            BeachHollows pond = null;
            double[] shelter = new double[4];
            java.util.Arrays.fill(shelter, Double.NaN);
            HydroField.Column col = scanCol;
            for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
                int x = x0 + dx, z = z0 + dz;
                int floor = level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z) - 1;
                if (floor < 62 - FLAT_DEPTH || floor > 63) continue;
                BlockState top = get(x, floor, z);
                if (!(top.is(Blocks.SAND) || top.is(Blocks.GRAVEL) || top.is(Blocks.DIRT) || top.is(Blocks.CLAY))) continue;
                field.column(x, z, col);
                if (col.wet() || col.seaFree) continue;
                // In a small closed forest pool an ocean quart can leave a
                // bright strip of beach on the pond bed. Keep the water intact.
                if (floor < HydroModel.SEA_WATER && (top.is(Blocks.SAND) || top.is(Blocks.GRAVEL))
                        && col.kind == HydroField.NONE && col.wetDistance > 6 && col.terrain <= HydroModel.SEA_WATER
                        && get(x, HydroModel.SEA_WATER, z).is(Blocks.WATER)) {
                    if (pond == null) pond = BeachHollows.basinSearch();
                    if (pond.enclosedSurface(field, x, z) && woodedRim(x, z)) {
                        boolean clay = patches.fractal(x + 345., z - 65., 9, 2) > .21;
                        set(x, floor, z, (clay ? Blocks.CLAY : Blocks.DIRT).defaultBlockState());
                        any = true;
                        continue;
                    }
                }
                // effectiveWater() can still say Y62 when solid ground occupies Y62.
                // Test the actual source above the bed or beside the exposed shore.
                if (!tidalContact(x, floor, z)) continue;
                int q = (dx >> 3) | (dz >> 3) << 1;
                if (Double.isNaN(shelter[q])) shelter[q] = shelter(x0 + (dx & 8) + 4, z0 + (dz & 8) + 4);
                if (shelter[q] < FLAT_SHELTER) continue;
                if (zoneTemperature(x, z) < -0.30) continue;
                double n = patches.fractal(x * 0.9 + 11000, z * 0.9, 13, 2);
                if (n < -0.2) continue;
                set(x, floor, z, (n > 0.45 ? Blocks.CLAY : Blocks.MUD).defaultBlockState());
                any = true;
            }
            return any;
        }
        private boolean woodedRim(int x, int z) {
            int woods = 0;
            for (int[] d : DIRS) {
                int px = x + d[0] * 8, pz = z + d[1] * 8;
                if (model(px, pz) > HydroModel.SEA_WATER && biome(px, HydroModel.SEA_WATER, pz).is(Biomes.FOREST)
                        && ++woods >= 3) return true;
            }
            return false;
        }

        private boolean tidalContact(int x, int floor, int z) {
            if (floor < HydroModel.SEA_WATER) return tidalSource(x, z);
            for (int[] d : DIRS) if (tidalSource(x + d[0], z + d[1])) return true;
            return false;
        }

        private boolean tidalSource(int x, int z) {
            BlockState water = get(x, HydroModel.SEA_WATER, z);
            return water.is(Blocks.WATER) && water.getFluidState().isSource()
                    && (sea.fineSea(x, z) || field.deltaAt(x, z) != null);
        }

        /** Share of land (the ground of the model over the sea) on rings 48 and 96 blocks round a point, or 1 within a delta. */
        double shelter(int x, int z) {
            if (field.deltaAt(x, z) != null) return 1;
            int land = 0, n = 0;
            for (int r : SHELTER_RINGS) for (int k = 0; k < 16; k++) {
                double a = k * Math.PI / 8;
                n++;
                if (model((int) Math.round(x + Math.cos(a) * r), (int) Math.round(z + Math.sin(a) * r)) >= 63) land++;
            }
            return (double) land / n;
        }

        // ---- desert arches -----------------------------------------------------------------------------------------------
        /** Natural arches of the deserts (user request 08.12): a fin of sandstone weathered through (Arches National Park,
         * Utah) - a wall of the red beds of the place, FIN_FOOT..+SPREAD blocks thick at its foot and thinner up to a weathered
         * crest, its ends sloping down to the ground as buttresses, with an elliptical opening of ARCH_SPAN_MIN..+SPREAD
         * blocks through it, a sill of up to two blocks under it, and a skirt of bare slickrock and fallen blocks round its
         * foot. A ring of constant thickness standing on flat ground among the bushes looked like a gate (audit of 4970713a,
         * seed -3397847150348720 X2143 Z2467 and X-2131 Z3017). At most one per ARCH_CELL cell, on level desert ground away
         * from water, villages and roads; its height a pure function of the noise ground at its centre. */
        static final int ARCH_CELL = 448;
        static final double ARCH_CHANCE = 0.3, ARCH_SPAN_MIN = 12, ARCH_SPAN_SPREAD = 14;
        /** The fin: thickness at the foot and at the crest, the buttress beyond the opening (share of the half span and
         * blocks), the cap of rock over the opening, the skirt of slickrock round the foot. */
        static final double FIN_FOOT = 7, FIN_FOOT_SPREAD = 4, FIN_CREST = 3, FIN_CREST_SPREAD = 1.5, BUTTRESS = 0.6,
                BUTTRESS_MIN = 5, BUTTRESS_SPREAD = 7, CAP = 3, CAP_SPREAD = 3, SKIRT = 3;
        static final int ARCH_REACH = (int) Math.ceil((ARCH_SPAN_MIN + ARCH_SPAN_SPREAD) / 2 * (1 + BUTTRESS) + BUTTRESS_MIN
                + BUTTRESS_SPREAD + (FIN_FOOT + FIN_FOOT_SPREAD) / 2 + SKIRT + 2);
        /** a, b: half span and height of the opening; sill: its floor over the base; top: the crest over the base; half: half
         * the length of the fin; foot, crest: its thickness at the foot and at the crest. */
        record Arch(double x, double z, double ux, double uz, double a, double b, double sill, double top, double half,
                    double foot, double crest, int base, long key) { }
        Arch archOf(int ci, int cj, long key) {
            int px = ci * ARCH_CELL + 60 + (int) (unit(key, 2) * (ARCH_CELL - 120)), pz = cj * ARCH_CELL + 60 + (int) (unit(key, 3) * (ARCH_CELL - 120));
            if (zoneTemperature(px, pz) < 0.5 || regionalMoisture(px, pz) > 0.25) return null;
            double h = model(px, pz);
            if (h < 66) return null;
            double a = (ARCH_SPAN_MIN + ARCH_SPAN_SPREAD * unit(key, 4)) / 2;
            double b = 2 * a * (0.55 + 0.35 * unit(key, 6)), sill = Math.floor(2.5 * unit(key, 8));
            double top = sill + b + CAP + CAP_SPREAD * unit(key, 9);
            double half = a * (1 + BUTTRESS) + BUTTRESS_MIN + BUTTRESS_SPREAD * unit(key, 10);
            double ang = unit(key, 5) * Math.PI, ux = Math.cos(ang), uz = Math.sin(ang);
            // Level enough under the whole fin.
            for (double f : ARCH_OFFSETS) {
                double l = model((int) Math.round(px + ux * half * f), (int) Math.round(pz + uz * half * f));
                if (Math.abs(l - h) > 6) return null;
            }
            if (slope(px, pz) > 0.3 || !dryColumn(px, pz, 16)) return null;
            if (rawBiomes == null) rawBiomes = noise.getBiomeSource().createCachingResolver(random);
            var biome = rawBiomes.getNoiseBiome(px >> 2, ((int) h + 1) >> 2, pz >> 2);
            if (!biome.is(net.minecraft.world.level.biome.Biomes.DESERT) && !biome.is(BiomeTags.IS_BADLANDS)) return null;
            return new Arch(px + 0.5, pz + 0.5, ux, uz, a, b, sill, top, half, FIN_FOOT + FIN_FOOT_SPREAD * unit(key, 7),
                    FIN_CREST + FIN_CREST_SPREAD * unit(key, 11), noiseGround(px, pz), key);
        }
        boolean arches() {
            boolean any = false;
            for (int ci = Math.floorDiv(x0 - ARCH_REACH, ARCH_CELL); ci <= Math.floorDiv(x0 + 15 + ARCH_REACH, ARCH_CELL); ci++)
                for (int cj = Math.floorDiv(z0 - ARCH_REACH, ARCH_CELL); cj <= Math.floorDiv(z0 + 15 + ARCH_REACH, ARCH_CELL); cj++) {
                    long key = GradientNoise.mix(seed ^ 0x61726368L ^ (ci * 0x9E3779B97F4A7C15L) ^ (cj * 0xC2B2AE3D27D4EB4FL));
                    if (unit(key, 1) >= ARCH_CHANCE) continue;
                    Arch a = archOf(ci, cj, key);
                    if (a == null) continue;
                    double r = a.half + a.foot / 2 + SKIRT + 2;
                    if (a.x + r < x0 || a.x - r > x0 + 16 || a.z + r < z0 || a.z - r > z0 + 16) continue;
                    if (nearVillage((int) a.x, (int) a.z, (int) Math.ceil(r)) || clearance((int) a.x, (int) a.z) < 1) continue;
                    any |= arch(a);
                }
            return any;
        }
        /** Half the thickness of the fin at height v over its base on one side (side: +1 / -1), weathered: alcoves and ribs. */
        double finSide(Arch a, double u, double v, int side) {
            double t = Math.clamp(v / a.top, 0, 1);
            double hw = (a.crest + (a.foot - a.crest) * (1 - t) * (1 - t)) / 2;
            return hw * (1 + 0.22 * patches.fractal(u * 1.3 + side * 517 + (a.key & 255), v * 1.3, 6, 2));
        }
        /** The crest of the fin over its base at u along it: level over the opening and its shoulders, sloping down to the ground
         * at the ends, weathered into steps and notches. */
        double finCrest(Arch a, double u) {
            double au = Math.abs(u), shoulder = a.a + 0.35 * (a.half - a.a);
            double c = au <= shoulder ? a.top : a.top * Math.sqrt(Math.max(0, 1 - Math.pow((au - shoulder) / (a.half - shoulder), 2)));
            return c + 1.6 * patches.fractal(u * 0.9 + 900 + (a.key & 1023), 0, 5, 2);
        }
        boolean arch(Arch a) {
            boolean any = false;
            // The rock of the fin and its skirt: the red beds of the place (Strata, the arid province), as the cliffs round it
            // show them - a stripe every other block looked painted on.
            dev.freshgenerator.core.Strata strata = StrataRule.model(seed);
            for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
                int x = x0 + dx, z = z0 + dz;
                double rx = x + 0.5 - a.x, rz = z + 0.5 - a.z;
                double u = rx * a.ux + rz * a.uz, w = -rx * a.uz + rz * a.ux;
                int side = w >= 0 ? 1 : -1;
                double foot = finSide(a, u, 0, side), out = Math.max(Math.abs(w) - foot, Math.abs(u) - a.half);
                if (out > SKIRT) continue;
                int g = sandGround(x, z);
                if (g == Integer.MIN_VALUE) continue;
                if (out > 0) {
                    // The skirt: bare slickrock with sand in its hollows and a few fallen blocks, thinning out.
                    double n = patches.fractal(x * 1.7 + 4100, z * 1.7, 5, 2);
                    if (n < 0.15 - 0.35 * (1 - out / SKIRT)) continue;
                    BlockState top = get(x, g, z);
                    if (!top.is(Blocks.SAND) && !top.is(Blocks.RED_SAND) && !soil(top)) continue;
                    set(x, g, z, StrataRule.block(strata.rock(dev.freshgenerator.core.Strata.ARID, x, g, z)));
                    clearCactus(x, g, z);
                    if (get(x, g + 1, z).canBeReplaced()) set(x, g + 1, z, Blocks.AIR.defaultBlockState());
                    if (unit(a.key ^ ((long) x * 341873128712L + z * 132897987541L), 3) < 0.08 * (1 - out / SKIRT) && get(x, g + 1, z).isAir())
                        set(x, g + 1, z, StrataRule.block(strata.rock(dev.freshgenerator.core.Strata.ARID, x, g + 1 + (int) (n * 9), z)));
                    any = true;
                    continue;
                }
                double crest = finCrest(a, u);
                boolean placed = false;
                for (int y = Math.min(g, a.base) - 1; y <= a.base + crest; y++) {
                    double v = y + 0.5 - a.base;
                    if (v > crest || Math.abs(w) > finSide(a, u, Math.max(0, v), side)) continue;
                    double ov = v - a.sill;
                    if (ov >= 0 && (u / a.a) * (u / a.a) + (ov / a.b) * (ov / a.b) < 1) continue;   // the opening
                    if (y < g && v > 0) continue;   // ground over the base stays
                    BlockState s = get(x, y, z);
                    if (!s.isAir() && !s.canBeReplaced() && !s.is(Blocks.SAND) && !s.is(Blocks.RED_SAND)) continue;
                    set(x, y, z, StrataRule.block(strata.rock(dev.freshgenerator.core.Strata.ARID, x, y, z)));
                    placed = true;
                }
                if (placed) { clearCactus(x, g, z); any = true; }
            }
            return any;
        }

        // ---- river deposits ---------------------------------------------------------------------------------------------
        /** Bars of sand and gravel and the mud of deltas (user request 08.12: "the beds are clean"). On the low banks at the
         * water (the ground at most a block over the water beside it, within DEPOSIT_REACH blocks of it - wider along wide
         * rivers: the point bars and the shelves the bank rule leaves on the inner side of bends; a cut bank stands higher
         * and keeps its soil) the top block becomes the river's sediment in patches: gravel in the mountains, the cold and
         * on steep streams, sand on warm lowlands, gravel and sand mixed elsewhere, mud and clay in wetlands. On the plain
         * of a delta (its box, the ground at most a block and a half over the channels' level) mud, clay and grass with
         * reeds at the water. Only the top block of soil or sand on solid ground: no water is moved. */
        static final double DEPOSIT_REACH = 2.2, DEPOSIT_WIDE = 4.5, DEPOSIT_PATCH = -0.15, NARROW_PATCH = 0.4;
        boolean riverDeposits() {
            boolean any = false;
            HydroField.Column col = scanCol;
            for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
                int x = x0 + dx, z = z0 + dz, g = ground[dz * 16 + dx];
                if (g == Integer.MIN_VALUE) continue;
                field.column(x, z, col);
                if (col.wet()) continue;
                var delta = col.wetDistance <= 24 ? field.deltaAt(x, z) : null;
                boolean onDelta = delta != null && g <= delta.level + 1.5;
                if (!onDelta && (col.nearWater == dev.freshgenerator.core.hydro.HydroModel.NO_WATER || col.wetDistance > DEPOSIT_WIDE)) continue;
                if (!onDelta && (g > col.nearWater + 1 || g < col.nearWater - 1)) continue;
                BlockState top = get(x, g, z);
                if (!(soil(top) && !top.is(Blocks.SNOW_BLOCK) || top.is(Blocks.SAND))) continue;
                BlockState below = get(x, g - 1, z);
                if (below.isAir() || !below.getFluidState().isEmpty()) continue;
                if (clearance(x, z) < 1) continue;
                var setting = field.model().setting(dev.freshgenerator.core.hydro.HydroModel.nodeAt(x, z));
                double n = patches.fractal(x * 1.1 + 7000, z * 1.1, 11, 2);
                BlockState put = null;
                if (onDelta) {
                    // The delta plain: mud and clay where it is lowest and wettest, grass on the levees.
                    if (g <= delta.level && n > -0.3) put = (n > 0.35 ? Blocks.CLAY : Blocks.MUD).defaultBlockState();
                    else if (n > 0.45) put = Blocks.MUD.defaultBlockState();
                } else {
                    double reach = col.width >= 5 ? DEPOSIT_WIDE : DEPOSIT_REACH;
                    // Bars, not kerbs: along a stream a few blocks wide they lay as a nearly unbroken border of gravel on
                    // both banks (audit of 4970713a, seed -826136351982329 X4540..4660 Z-4500..-4380); the narrower the
                    // channel, the rarer its bars.
                    double patch = DEPOSIT_PATCH + NARROW_PATCH * (1 - Math.clamp((col.width - 4) / 8, 0, 1));
                    if (col.wetDistance > reach || n < patch) continue;
                    double u = unit(x * 19L + 5, z * 23L + 3);
                    put = switch (setting) {
                        case ARCTIC, ALPINE, BOREAL -> (u < 0.8 ? Blocks.GRAVEL : Blocks.COBBLESTONE).defaultBlockState();
                        case DESERT, BADLANDS -> u < 0.25 ? Blocks.GRAVEL.defaultBlockState() : null;
                        case WETLAND -> (u < 0.45 ? Blocks.MUD : u < 0.7 ? Blocks.CLAY : Blocks.SAND).defaultBlockState();
                        case TROPICAL, SAVANNA -> (u < 0.75 ? Blocks.SAND : Blocks.GRAVEL).defaultBlockState();
                        default -> (col.width < 3 || slope(x, z) > 0.25 ? (u < 0.8 ? Blocks.GRAVEL : Blocks.SAND)
                                : (u < 0.55 ? Blocks.SAND : Blocks.GRAVEL)).defaultBlockState();
                    };
                }
                if (put == null) continue;
                clearAbove(x, g, z);
                set(x, g, z, put);
                // Reeds at the water's edge of a delta (sugar cane needs water beside the block it stands on).
                if (onDelta && get(x, g + 1, z).isAir() && unit(x * 3L + 1, z * 7L) < 0.35) {
                    var cane = Blocks.SUGAR_CANE.defaultBlockState();
                    int h = 1 + (int) (unit(x * 5L + 9, z * 3L + 2) * 3);
                    for (int k = 1; k <= h && get(x, g + k, z).isAir() && cane.canSurvive(level, at.set(x, g + k, z)); k++) set(x, g + k, z, cane);
                }
                any = true;
            }
            return any;
        }

        // ---- bog pools ------------------------------------------------------------------------------------------------------
        /** Keep the irregular outlines of broad mires, but do not excavate isolated
         * pixels or one-wide lines left by a slope, a structure or a chunk edge. */
        boolean bogPools() {
            boolean any = flooded();
            boolean[] pool = null;
            for (int dz = 1; dz < 15; dz++) for (int dx = 1; dx < 15; dx++) {
                int x = x0 + dx, z = z0 + dz, g = ground[dz * 16 + dx];
                if (g == Integer.MIN_VALUE || g < 63) continue;
                if (patches.fractal(x + 2000, z, 7, 2) < 0.28) continue;
                if (!isMire(biome(x, g + 1, z)) || clearance(x, z) < 1) continue;
                if (!bogBank(get(x, g, z)) || !bogBank(get(x, g - 1, z)) || !bogBank(get(x, g - 2, z))
                        || !get(x, g + 1, z).isAir() || !get(x, g + 2, z).isAir()) continue;
                field.column(x, z, scanCol);
                if (!outsideDrainage(scanCol)) continue;
                boolean level = true;
                for (int[] d : DIRS) {
                    if (Math.abs(d[0]) + Math.abs(d[1]) != 1) continue;
                    int n = ground[(dz + d[1]) * 16 + dx + d[0]];
                    if (n < g || !bogBank(get(x + d[0], g, z + d[1]))) { level = false; break; }
                }
                if (level) {
                    if (pool == null) pool = new boolean[256];
                    pool[dz * 16 + dx] = true;
                }
            }
            if (pool == null) return any;
            pool = connectedPools(pool, ground);
            for (int dz = 1; dz < 15; dz++) for (int dx = 1; dx < 15; dx++) {
                if (!pool[dz * 16 + dx]) continue;
                int x = x0 + dx, z = z0 + dz, g = ground[dz * 16 + dx];
                set(x, g - 1, z, Blocks.MUD.defaultBlockState());
                set(x, g, z, Blocks.WATER.defaultBlockState());
                ground[dz * 16 + dx] = Integer.MIN_VALUE;
                any = true;
            }
            return any;
        }

        static boolean bogBank(BlockState s) {
            return (natural(s) || s.is(Blocks.PALE_MOSS_BLOCK)) && !s.is(Blocks.ROOTED_DIRT)
                    && !s.is(Blocks.GRAVEL) && !s.is(Blocks.SNOW_BLOCK) && s.getFluidState().isEmpty();
        }

        static boolean outsideDrainage(HydroField.Column c) {
            return !c.wet() && c.wetDistance > 2;
        }

        /** Flood from all level 2x2 cores before writing any water. The candidate
         * mask has a dry one-cell border, so the four neighbours are always local. */
        static boolean[] connectedPools(boolean[] mask, int[] height) {
            boolean[] keep = new boolean[256];
            int[] queue = new int[256];
            int end = 0;
            for (int z = 1; z < 14; z++) for (int x = 1; x < 14; x++) {
                int i = z * 16 + x;
                if (mask[i] && mask[i + 1] && mask[i + 16] && mask[i + 17]
                        && height[i] == height[i + 1] && height[i] == height[i + 16] && height[i] == height[i + 17]) {
                    keep[i] = true;
                    queue[end++] = i;
                }
            }
            for (int head = 0; head < end; head++) {
                int i = queue[head];
                for (int[] d : DIRS) {
                    if (Math.abs(d[0]) + Math.abs(d[1]) != 1) continue;
                    int j = i + d[0] + d[1] * 16;
                    if (!keep[j] && mask[j] && height[j] == height[i]) {
                        keep[j] = true;
                        queue[end++] = j;
                    }
                }
            }
            return keep;
        }

        /** A mire is peat under moss with pools, not a lake (audit of c3dd6c0b: water on 82-95% of the columns of a mire, a
         * shallow lake of lily pads over sand - the swamp of the native table it replaces is a flooded lowland at the sea
         * level). Shallow sea-level water in a mire (at most FLOODED_DEPTH deep, not water of the drainage model, not the
         * sea's) is filled with mud and moss to a block over the water, except the pools a noise keeps (about a third: the
         * flarks between the strings of a patterned fen). Per column, a pure noise: no neighbour chunk is read, the water
         * left open keeps solid peat or water round it at its level. */
        static final int FLOODED_DEPTH = 3;
        static final double FLOODED_POOL = .18;
        boolean flooded() {
            if (!mireNear()) return false;
            boolean any = false;
            HydroField.Column col = scanCol;
            for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
                int x = x0 + dx, z = z0 + dz;
                int top = level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z);
                if (top < 63 - FLOODED_DEPTH || top > 62) continue;
                if (!get(x, 62, z).is(Blocks.WATER) || !get(x, 62, z).getFluidState().isSource()) continue;
                if (!isMire(biome(x, 63, z))) continue;
                field.column(x, z, col);
                if (!outsideDrainage(col) || col.seaFree || sea.fineSea(x, z)
                        || field.deltaAt(x, z) != null || keepFloodedWater(patches, x, z)) continue;
                if (clearance(x, z) < 1 || !plainShallowWater(x, top, z)) continue;
                for (int y = top; y <= 62; y++) set(x, y, z, Blocks.MUD.defaultBlockState());
                set(x, 63, z, (unit(x * 11L + 7, z * 5L + 3) < 0.8 ? Blocks.MOSS_BLOCK : Blocks.MUD).defaultBlockState());
                ground[dz * 16 + dx] = 63;
                any = true;
            }
            return any;
        }

        private boolean plainShallowWater(int x, int top, int z) {
            if (!get(x, 63, z).isAir() || !get(x, 64, z).isAir()) return false;
            for (int y = top; y < 62; y++) {
                BlockState s = get(x, y, z);
                if (!s.is(Blocks.WATER) || !s.getFluidState().isSource()) return false;
            }
            // Sand and gravel can support the peat only on a stable base.
            int y = top - 1;
            BlockState s = get(x, y, z);
            while (y >= top - 12 && (s.is(Blocks.SAND) || s.is(Blocks.GRAVEL))) s = get(x, --y, z);
            return bogBank(s) || s.is(Blocks.SANDSTONE);
        }

        /** Erode isolated noise peaks from the open-water mask. Evaluate the halo
         * in world coordinates, even at chunk borders. No neighbouring terrain reads. */
        static boolean keepFloodedWater(GradientNoise patches, int x, int z) {
            if (!openWater(patches, x, z)) return false;
            for (int dx = -1; dx <= 1; dx += 2) {
                if (!openWater(patches, x + dx, z)) continue;
                for (int dz = -1; dz <= 1; dz += 2) {
                    if (openWater(patches, x, z + dz) && openWater(patches, x + dx, z + dz)) return true;
                }
            }
            return false;
        }

        private static boolean openWater(GradientNoise patches, int x, int z) {
            return patches.fractal(x + 2000, z - 700, 9, 2) > FLOODED_POOL;
        }

        private Boolean mireNear;
        /** Whether a corner or the centre of the chunk is mire at the sea level (skips the rest of the world cheaply). */
        boolean mireNear() {
            if (mireNear == null) {
                boolean m = false;
                for (int i = 0; i < PROBE_DX.length; i++)
                    if (isMire(biome(x0 + PROBE_DX[i], 63, z0 + PROBE_DZ[i]))) { m = true; break; }
                mireNear = m;
            }
            return mireNear;
        }
        static boolean isMire(Holder<Biome> b) {
            return b.unwrapKey().map(k -> k.identifier().toString()).orElse("").equals("freshgenerator:mire");
        }

        // ---- hot springs ---------------------------------------------------------------------------------------------------
        /** A pool of a cascade: centre, radius, water level. */
        record Pool(double x, double z, double r, int level, boolean vent) { }

        /** The cascades of the dormant and extinct volcanoes whose reach covers the chunk. */
        List<List<Pool>> cascades() {
            List<List<Pool>> out = new ArrayList<>();
            if (landforms == null) return out;
            java.util.Set<Landforms.Volcano> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            for (int i = 0; i < PROBE_DX.length; i++)
                for (Object o : landforms.near(x0 + PROBE_DX[i], z0 + PROBE_DZ[i]))
                    if (o instanceof Landforms.Volcano v && seen.add(v)) out.addAll(cascadesOf(v));
            return out;
        }
        List<List<Pool>> cascadesOf(Landforms.Volcano v) {
            List<List<Pool>> out = new ArrayList<>();
            if (v.ocean || v.stage == Landforms.Stage.ACTIVE || v.kind == Landforms.Kind.CINDER) return out;
            long key = GradientNoise.mix(seed ^ 0x686f7473L ^ (v.x * 0x9E3779B97F4A7C15L) ^ (v.z * 0xC2B2AE3D27D4EB4FL));
            // Dormant volcanoes are warmer: more springs; an extinct one keeps one now and then.
            int n = v.stage == Landforms.Stage.DORMANT ? 1 + (int) (unit(key, 1) * 3) : (unit(key, 1) < 0.45 ? 1 : 0);
            for (int i = 0; i < n; i++) {
                double a = unit(key, 10 + i) * Math.PI * 2, f = 0.55 + 0.4 * unit(key, 20 + i);
                double sx = v.x + Math.cos(a) * v.radius * f, sz = v.z + Math.sin(a) * v.radius * f;
                if (Math.hypot(sx - v.x, sz - v.z) < v.craterR * 1.4 + 10) continue;
                if (zoneTemperature((int) sx, (int) sz) < SPRING_COLD) continue;
                if (!dryColumn((int) sx, (int) sz, 18)) continue;
                // Down the flank: the radial direction, bent by the ground.
                double gx = (model((int) sx + 4, (int) sz) - model((int) sx - 4, (int) sz)) / 8;
                double gz = (model((int) sx, (int) sz + 4) - model((int) sx, (int) sz - 4)) / 8;
                double s = Math.hypot(gx, gz);
                if (s < 0.06 || s > 0.7) continue;
                double dx = -gx / s, dz = -gz / s;
                int pools = SPRING_POOLS_MIN + (int) (unit(key, 30 + i) * (SPRING_POOLS_MAX - SPRING_POOLS_MIN + 1));
                List<Pool> cascade = new ArrayList<>();
                double px = sx, pz = sz;
                int lvl = (int) Math.floor(model((int) sx, (int) sz));
                boolean ok = true;
                for (int j = 0; j < pools; j++) {
                    double r = 1.8 + 1.6 * unit(key, 100 + i * 16 + j);
                    // Travertine builds up: the pools stand a block over the slope on their rims (dug into the slope they
                    // were pits with banks of 2-3 blocks: seed 31337 X2817 Z-5085), each a block under the one above.
                    int ground = noiseGround((int) Math.round(px), (int) Math.round(pz)) + 1;
                    // The rim stands at most RIM_STAND over the lowest ground round the pool: a level by the centre alone
                    // put the upper pool of a cascade across a hollow on a stand of calcite 3-4 blocks high (audit of
                    // c3dd6c0b, seed -4756493632494684 X-8936 Z-30014). Lower there, the pool is cut into the slope.
                    int low = Integer.MAX_VALUE;
                    for (int q = 0; q < 8; q++) {
                        double qa = q * Math.PI / 4;
                        low = Math.min(low, noiseGround((int) Math.round(px + Math.cos(qa) * (r + RIM)), (int) Math.round(pz + Math.sin(qa) * (r + RIM))) + 1);
                    }
                    ground = Math.min(ground, low + RIM_STAND);
                    if (j > 0) lvl = Math.min(lvl - 1, ground);
                    else lvl = ground;
                    // Never at or under the sea (a spring on a coastal flank came out at Y34 in the sea).
                    if (lvl < 66) { ok = false; break; }
                    // Not where the water would freeze over (the freezing of the top layer runs after this step): the
                    // climate's biome of the pool (pure; the cold zones now have springs too).
                    if (freezes((int) Math.round(px), lvl, (int) Math.round(pz))) { ok = false; break; }
                    // Deterministic road clearance at the pool's own coordinates so every chunk agrees and cascades never flood roads.
                    if (poolTouchesRoad(px, pz, r + RIM + 1.5)) { ok = false; break; }
                    cascade.add(new Pool(px, pz, r, lvl, j == 0));
                    double step = r + 1.2 + 1.4 * unit(key, 200 + i * 16 + j);
                    // A little sideways each step: terraces fan out like a real travertine cascade.
                    double side = (unit(key, 300 + i * 16 + j) - 0.5) * 0.7;
                    px += (dx - dz * side) * step; pz += (dz + dx * side) * step;
                }
                if (ok) out.add(cascade);
            }
            return out;
        }

        /** Deterministic road-clearance check at a pool's own world coordinates (identical from every chunk). */
        boolean poolTouchesRoad(double px, double pz, double pad) {
            if (noise == null || !level.getLevel().structureManager().shouldGenerateStructures()) return false;
            dev.freshgenerator.road.RoadNetwork network = dev.freshgenerator.road.RoadNetwork.of(level.getLevel(), noise, random);
            if (network == null) return false;
            int minCx = ((int) Math.floor(px - pad)) >> 4, maxCx = ((int) Math.ceil(px + pad)) >> 4;
            int minCz = ((int) Math.floor(pz - pad)) >> 4, maxCz = ((int) Math.ceil(pz + pad)) >> 4;
            try {
                for (int cz = minCz; cz <= maxCz; cz++) for (int cx = minCx; cx <= maxCx; cx++) {
                    for (dev.freshgenerator.road.RoadNetwork.Road r : network.roadsAt(random, field, cx, cz)) {
                        var line = r.line();
                        if (!line.touches((int) Math.floor(px - pad), (int) Math.floor(pz - pad),
                                (int) Math.ceil(px + pad), (int) Math.ceil(pz + pad))) continue;
                        for (int k = 0; k < line.length(); k++) {
                            if (Math.hypot(px - line.x[k], pz - line.z[k]) <= pad + line.half[k]) return true;
                        }
                    }
                }
            } catch (RuntimeException e) {
                dev.freshgenerator.core.Diagnostics.warnOnce("cascade-roads", "FreshGenerator: roads unavailable to thermal cascade (" + e + ")");
            }
            return false;
        }

        /** Whether still water freezes at the block: the snow line of the world (SnowCover), the native rule of the raw
         * biome without the zone climate. */
        boolean freezes(int x, int y, int z) {
            var snow = dev.freshgenerator.climate.SnowCover.of(level.getLevel());
            if (snow != null) return snow.cold(x, y, z);
            if (rawBiomes == null) rawBiomes = noise.getBiomeSource().createCachingResolver(random);
            return rawBiomes.getNoiseBiome(x >> 2, y >> 2, z >> 2).value().coldEnoughToSnow(new BlockPos(x, y, z), 63);
        }
        boolean hotSprings() {
            List<List<Pool>> all = cascades();
            if (all.isEmpty()) return false;
            boolean any = false;
            for (List<Pool> cascade : all) any |= cascade(cascade);
            return any;
        }
        /** Builds the own columns of one cascade. Pools are taken from the highest down: the column belongs to the first
         * pool whose interior or rim holds it, so every water block has its own pool's water, the rim or the travertine
         * under a higher pool beside it, and travertine under it. */
        boolean cascade(List<Pool> pools) {
            boolean any = false;
            double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minZ = Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
            boolean coldSpring = !pools.isEmpty() && zoneTemperature((int) Math.round(pools.get(0).x), (int) Math.round(pools.get(0).z)) < 0.15;
            double pad = coldSpring ? 5.5 : 3.0;
            for (Pool p : pools) { minX = Math.min(minX, p.x - p.r - pad); maxX = Math.max(maxX, p.x + p.r + pad); minZ = Math.min(minZ, p.z - p.r - pad); maxZ = Math.max(maxZ, p.z + p.r + pad); }
            if (maxX < x0 || minX > x0 + 15 || maxZ < z0 || minZ > z0 + 15) return false;
            BlockState travertine = Blocks.CALCITE.defaultBlockState(), water = Blocks.WATER.defaultBlockState();
            for (int x = Math.max(x0, (int) Math.floor(minX)); x <= Math.min(x0 + 15, (int) Math.ceil(maxX)); x++)
                for (int z = Math.max(z0, (int) Math.floor(minZ)); z <= Math.min(z0 + 15, (int) Math.ceil(maxZ)); z++) {
                    int g = groundAt(x, z);
                    // A column under a tree or an overhang has no ground found: the noise ground there, so the rim has no
                    // hole (Gemini code audit of c3dd6c0b, C-13).
                    if (g == Integer.MIN_VALUE) {
                        int ng = noiseGround(x, z);
                        if (!get(x, ng, z).getFluidState().isEmpty()) continue;
                        g = ng;
                    }
                    Pool owner = null; boolean rim = false;
                    double apron = Double.MAX_VALUE;
                    for (Pool p : pools) {
                        double d = Math.hypot(x + 0.5 - p.x, z + 0.5 - p.z) + 0.45 * patches.fractal(x * 2.1, z * 2.1, 4, 1);
                        apron = Math.min(apron, d - p.r);
                        // The rim is 1.6 blocks wide: the frayed outline of a pool moves by up to ~0.3 between neighbouring
                        // columns, and every water block must have the rim (or its own pool) on each side.
                        if (owner == null && d <= p.r + RIM) { owner = p; rim = d > p.r; }
                    }
                    if (owner == null) {
                        // A crust of travertine round the cascade.
                        // Warm runoff over it grows mats of bacteria: orange and yellow streaks next to the rims (Mammoth Hot
                        // Springs, Pamukkale's iron-stained terraces; user request 08.12). Measured from the outer edge of
                        // the rim: from the pool's edge the bands of the mats lay under the rim itself and one or two blocks
                        // of them were left per cascade (audit of 4970713a, seed -4756493632494684 X-8936 Z-30014).
                        double out = apron - RIM;
                        if (out < 3 && unit(x * 7L + 2, z * 5L + 1) < 0.8 - out * 0.18) {
                            double m = unit(x * 13L + 4, z * 11L + 9) + 0.25 * patches.fractal(x * 1.9 + 600, z * 1.9, 4, 1);
                            BlockState crust = out < 1.3 && m < 0.45 ? Blocks.DYED_TERRACOTTA.pick(net.minecraft.world.item.DyeColor.ORANGE).defaultBlockState()
                                    : out < 2.3 && m < 0.55 ? Blocks.DYED_TERRACOTTA.pick(net.minecraft.world.item.DyeColor.YELLOW).defaultBlockState() : travertine;
                            clearAbove(x, g, z); set(x, g, z, crust); any = true;
                        } else if (coldSpring && out >= 1.8 && out < 4.8 && clearance(x, z) >= 1) {
                            // Module E3: geothermal warmth around cold-zone hot springs melts frost into a subtle mossy/fern ring.
                            BlockState top = get(x, g, z);
                            if ((soil(top) || top.is(Blocks.STONE) || top.is(Blocks.TUFF)) && unit(x * 19L + 7, z * 23L + 3) < 0.55 - (out - 1.8) * 0.12) {
                                clearAbove(x, g, z);
                                boolean moss = unit(x * 5L + 11, z * 7L + 13) < 0.62;
                                set(x, g, z, (moss ? Blocks.MOSS_BLOCK : Blocks.GRASS_BLOCK).defaultBlockState());
                                if (get(x, g + 1, z).isAir()) {
                                    double fp = unit(x * 29L + 1, z * 31L + 5);
                                    BlockState cover = fp < 0.55 ? Blocks.MOSS_CARPET.defaultBlockState()
                                            : fp < 0.85 ? Blocks.FERN.defaultBlockState() : null;
                                    if (cover != null && cover.canSurvive(level, at.set(x, g + 1, z))) set(x, g + 1, z, cover);
                                }
                                any = true;
                            }
                        }
                        continue;
                    }
                    int lvl = owner.level;
                    if (rim) {
                        // The rim: travertine from the ground (or below it) up to the water level of its pool.
                        int top = Math.max(lvl, g);
                        for (int y = Math.min(g, lvl) - 1; y <= top; y++) set(x, y, z, travertine);
                        // The lip the warm water runs over: orange mats in streaks.
                        if (unit(x * 17L + 6, z * 13L + 2) < 0.18) set(x, top, z, Blocks.DYED_TERRACOTTA.pick(net.minecraft.world.item.DyeColor.ORANGE).defaultBlockState());
                        if (top > g) clearAbove(x, top, z); else clearAbove(x, g, z);
                    } else {
                        // The pool: travertine under the water down to the ground, the bank above it cut away.
                        for (int y = Math.min(g, lvl - 1) - 1; y <= lvl - 1; y++) set(x, y, z, travertine);
                        if (owner.vent && Math.hypot(x + 0.5 - owner.x, z + 0.5 - owner.z) < 1.2) set(x, lvl - 1, z, Blocks.MAGMA_BLOCK.defaultBlockState());
                        set(x, lvl, z, water);
                        for (int y = lvl + 1; y <= Math.max(g, lvl) + 2; y++) {
                            BlockState s = get(x, y, z);
                            if (!s.isAir()) set(x, y, z, Blocks.AIR.defaultBlockState());
                        }
                    }
                    any = true;
                }
            return any;
        }
    }

    /** The top block of the ground under plants, trees and snow (ignores overhanging canopies up to 80 blocks). */
    static int findGround(WorldGenLevel level, BlockPos.MutableBlockPos at, int x, int z) {
        int top = level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z) - 1;
        int minY = Math.max(level.getMinY(), top - 80);
        for (int y = top; y >= minY; y--) {
            BlockState s = level.getBlockState(at.set(x, y, z));
            if (!s.getFluidState().isEmpty()) return Integer.MIN_VALUE;
            if (s.isAir() || s.is(Blocks.SNOW) || s.canBeReplaced()
                    || s.getBlock() instanceof net.minecraft.world.level.block.LeavesBlock
                    || s.getBlock() instanceof dev.freshgenerator.tree.DynamicBranchBlock
                    || s.is(net.minecraft.tags.BlockTags.LEAVES)
                    || s.is(net.minecraft.tags.BlockTags.LOGS)) continue;
            // New peat and lava covers must not punch holes in bogs or spring rims.
            // Restrict the additional ground types to the relevant custom biomes.
            if (s.is(Blocks.PALE_MOSS_BLOCK) || s.is(Blocks.BLACKSTONE) || s.is(Blocks.SMOOTH_BASALT)) {
                var key = level.getChunk(x >> 4, z >> 4).getBiome(x, y, z).unwrapKey().orElse(null);
                if (key != null && key.identifier().getNamespace().equals("freshgenerator")) {
                    String path = key.identifier().getPath();
                    if (path.equals("mire") || path.equals("volcanic_field") || path.equals("tundra") || path.equals("paramo")) return y;
                }
            }
            return Context.natural(s) ? y : Integer.MIN_VALUE;
        }
        return Integer.MIN_VALUE;
    }

    /** The ground of a desert column under plants, trees and cacti (ignores overhanging canopies up to 80 blocks). */
    static int sandGround(WorldGenLevel level, BlockPos.MutableBlockPos at, int x, int z) {
        int top = level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z) - 1;
        int minY = Math.max(level.getMinY(), top - 80);
        for (int y = top; y >= minY; y--) {
            BlockState s = level.getBlockState(at.set(x, y, z));
            if (!s.getFluidState().isEmpty()) return Integer.MIN_VALUE;
            if (s.isAir() || s.canBeReplaced() || s.is(Blocks.CACTUS) || s.is(Blocks.CACTUS_FLOWER)
                    || s.getBlock() instanceof net.minecraft.world.level.block.LeavesBlock
                    || s.getBlock() instanceof dev.freshgenerator.tree.DynamicBranchBlock
                    || s.is(net.minecraft.tags.BlockTags.LEAVES)
                    || s.is(net.minecraft.tags.BlockTags.LOGS)) continue;
            return s.is(Blocks.SAND) || s.is(Blocks.SANDSTONE) || s.is(Blocks.RED_SAND) || Context.natural(s) ? y : Integer.MIN_VALUE;
        }
        return Integer.MIN_VALUE;
    }
}
