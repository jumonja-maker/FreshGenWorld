package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.hydro.BaseTerrain;
import dev.freshgenerator.core.hydro.HydroField;
import net.minecraft.core.Holder;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;

/** Coast biomes that follow the real coast (audit 29.11, user request "check the coastlines and the biome layout"):
 * <ul>
 * <li><b>Stony shore on flat lowland.</b> The native table picks stony_shore on the coast band for low erosion (a
 * mountainous coast in vanilla terrain), but the erosion of the current world no longer tells the steepness of the
 * coast: 63% (seed 42) and 69% (seed 31337) of the stony shore stood on flat ground at Y63-70 - bands of bare grey
 * stone up to 250 blocks wide round bays (seed 42 X-2688 Z1800, coast_rock 0). Where the ground is low and flat the
 * same climate point is read again with the erosion of a soft coast: the native table then gives the beach of its
 * temperature (beach, snowy_beach, desert). Rocky and steep shores keep their stone.</li>
 * <li><b>Sea biomes far from the sea.</b> Local dips of continentalness into the coast band inside the land made ocean
 * pockets and rings of beach round inland ponds: seed 42 had 129 ocean bodies enclosed by land (16 km window), seed
 * 31337 a pond in a birch forest at X-580 Z-4100 ringed by 150 blocks of beach sand and a shipwreck on it. Where the
 * sea-level water at the column is a pocket cut off from the sea (SeaReach: a connected body of water below the sea
 * level smaller than about 1 km2), an ocean, beach or stony shore biome is read again as near-inland land with the climate of the place -
 * the water of such a pond keeps the biome of the land round it, as the lakes of the drainage model do. Inland seas
 * larger than that keep the ocean and their beaches.</li></ul>
 * One instance per chunk fill (the climate sampler has a caching context, which is not thread-safe). */
public final class CoastBiomes {
    /** Flat lowland: ground at most FLAT_TOP, relief over +-FLAT_STEP blocks at most FLAT_RELIEF above the sea. */
    static final double FLAT_TOP = 70, FLAT_RELIEF = 4;
    static final int FLAT_STEP = 8;
    /** Highest ground (before the rivers) a beach biome keeps: beaches lie at the sea, a few blocks over it. */
    static final double BEACH_TOP = 78;
    private static final long INLAND = Climate.quantizeCoord(0.05f), SOFT_EROSION = Climate.quantizeCoord(-0.2f);
    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    private final MultiNoiseBiomeSource source;
    private final RandomState state;
    private final SeaReach sea;
    private final BaseTerrain terrain;
    private Climate.Sampler climate;
    /** Per quart column of the chunk (the biome of a column is filled cell by cell, up to a hundred cells): the open-sea
     * answer (1 sea / 0 pocket), the flat-lowland answer (-1 unknown) and the replacement biomes, each computed once.
     * The replacement is read at the surface (depth 0): coast biomes are surface biomes, and a climate sample per cell
     * made the first build half again slower on a coast with pockets. */
    private final long[] keys = new long[16];
    private final byte[] open = new byte[16], flat = new byte[16];
    @SuppressWarnings("unchecked")
    private final Holder<Biome>[] land = new Holder[16], beach = new Holder[16];

    /** Only answers SeaReach already knows (the level's fallback resolver runs on the server thread). */
    private final boolean knownOnly;

    private CoastBiomes(MultiNoiseBiomeSource source, RandomState state, BaseTerrain terrain, boolean knownOnly) {
        this.source = source; this.state = state; this.terrain = terrain; this.knownOnly = knownOnly;
        this.sea = SeaReach.of(state, terrain);
        java.util.Arrays.fill(keys, Long.MIN_VALUE);
    }

    /** The coast biomes of a world with a drainage field, or null without a multi-noise source. */
    public static CoastBiomes of(RandomState state, NoiseGeneratorSettings settings, BiomeSource source, HydroField field) {
        return of(state, settings, source, field, false);
    }
    /** knownOnly: the fallback resolver of the level (server thread) - no exploration, no flatness sampling there. */
    public static CoastBiomes of(RandomState state, NoiseGeneratorSettings settings, BiomeSource source, HydroField field, boolean knownOnly) {
        if (!(source instanceof MultiNoiseBiomeSource multi) || field == null) return null;
        return new CoastBiomes(multi, state, field.model().terrain(), knownOnly);
    }

    static boolean coastal(Holder<Biome> b) {
        return b.is(BiomeTags.IS_OCEAN) || b.is(BiomeTags.IS_BEACH) || stony(b);
    }
    /** By registry key: the first build compared identifier strings and spent most of its biome-fill time making them. */
    private static final net.minecraft.resources.ResourceKey<Biome> STONY_SHORE = net.minecraft.resources.ResourceKey.create(
            net.minecraft.core.registries.Registries.BIOME, net.minecraft.resources.Identifier.withDefaultNamespace("stony_shore"));
    static boolean stony(Holder<Biome> b) { return b.is(STONY_SHORE); }

    /** The biome of quart cell (qx, qy, qz) over ground before the rivers base, or the given one. */
    public Holder<Biome> on(Holder<Biome> biome, int qx, int qy, int qz, double base) {
        if (!coastal(biome)) return biome;
        int x = (qx << 2) + 2, z = (qz << 2) + 2, slot = slot(qx, qz, x, z);
        // A beach high over the sea is no beach: the climate of the coast band over ground a volcano, a crater rim or a
        // range raised (audit 03.12: sand on a dry volcano slope at Y146, a caldera at Y131, tuff under a beach biome at
        // Y99, the nearest water 245-395 blocks away). Stony shores keep their rock (cliffs).
        // Nor is a beach with no sea-level water within two cells (SeaReach.NO_WATER): sand far inland under a forest
        // (user screenshots 04.12, seed 3826903492542346437 X-1250 Z-262, the sea 150-250 blocks away).
        // So is a stony shore with no sea water near: the native coast band over the low shore of a lake of the drainage
        // model (seed 8675309 X2250 Z-2040, a lake at Y71 on ground Y65) left stony shore and its flat-lowland beach in a
        // jungle 400 blocks from the sea (subagent audit of 2a4fb38a).
        if (open[slot] == SeaReach.POCKET || open[slot] == SeaReach.NO_WATER && (biome.is(BiomeTags.IS_BEACH) || stony(biome))
                || base > BEACH_TOP && biome.is(BiomeTags.IS_BEACH)) {
            if (land[slot] == null) {
                Climate.TargetPoint t = surface(qx, qz, base);
                Holder<Biome> l = source.getNoiseBiome(new Climate.TargetPoint(t.temperature(), t.humidity(),
                        Math.max(t.continentalness(), INLAND), t.erosion(), 0, t.weirdness()));
                land[slot] = coastal(l) || l.is(BiomeTags.IS_RIVER) ? NONE : l;
            }
            return land[slot] == NONE ? biome : land[slot];
        }
        if (!stony(biome) || knownOnly) return biome;
        if (flat[slot] < 0) flat[slot] = (byte) (flatLowland(x, z, base) ? 1 : 0);
        if (flat[slot] == 0) return biome;
        if (beach[slot] == null) {
            Climate.TargetPoint t = surface(qx, qz, base);
            Holder<Biome> b = source.getNoiseBiome(new Climate.TargetPoint(t.temperature(), t.humidity(), t.continentalness(),
                    Math.max(t.erosion(), SOFT_EROSION), 0, t.weirdness()));
            beach[slot] = b.is(BiomeTags.IS_BEACH) ? b : NONE;
        }
        return beach[slot] == NONE ? biome : beach[slot];
    }
    /** Marker of "no replacement" in the per-column caches. */
    private static final Holder<Biome> NONE = Holder.direct(null);

    /** Climate of the column at its ground. */
    private Climate.TargetPoint surface(int qx, int qz, double base) {
        if (climate == null) climate = state.createClimateSampler(SamplerContext.builder().enableCaches().build());
        return climate.sample(qx, (int) Math.floor(Math.max(base, 62)) >> 2, qz);
    }

    /** The cache slot of the column, filled for it (the open-sea answer from SeaReach). */
    private int slot(int qx, int qz, int x, int z) {
        long key = (long) qx << 32 | (qz & 0xffffffffL);
        int slot = (qx & 3) | (qz & 3) << 2;
        if (keys[slot] != key) {
            keys[slot] = key;
            int k = knownOnly ? sea.known(x, z) : sea.reach(x, z);
            open[slot] = (byte) (k < 0 ? 1 : k);   // unknown: as the sea (the source biome stays)
            flat[slot] = -1;
            land[slot] = null; beach[slot] = null;
            // Not yet known: answered as the sea now, asked again next time - a cached "unknown" stayed the sea for good
            // after SeaReach had found the pocket (audit 03.12, CODE-02).
            if (k < 0) { keys[slot] = Long.MIN_VALUE; return slot; }
        }
        return slot;
    }
    boolean openSea(int x, int z) { return sea.open(x, z); }

    /** Low flat ground (no cliff, no rocky headland): the ground before the rivers within +-FLAT_STEP blocks. */
    private boolean flatLowland(int x, int z, double base) {
        if (base > FLAT_TOP) return false;
        double lo = base, hi = base;
        for (int k = 0; k < 4; k++) {
            double h = terrain.at(x + DIRS[k][0] * FLAT_STEP, z + DIRS[k][1] * FLAT_STEP);
            lo = Math.min(lo, h); hi = Math.max(hi, h);
        }
        return hi - Math.max(lo, 62) <= FLAT_RELIEF && hi <= FLAT_TOP;
    }

    /** Whether a marine structure at (x, z) would stand in a sea biome far from the sea (an inland pocket). */
    public static boolean inland(RandomState state, NoiseGeneratorSettings settings, int x, int z) {
        HydroField field = HydrologyDensity.field(state, settings);
        return field != null && !SeaReach.of(state, field.model().terrain()).open(x, z);
    }
}
