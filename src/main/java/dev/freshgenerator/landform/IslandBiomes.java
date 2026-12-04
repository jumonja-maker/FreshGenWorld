package dev.freshgenerator.landform;

import net.minecraft.core.Holder;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;

/** Land biomes on the land of volcanic islands (audit 26.11 Opus N-2, code KO-02). The climate the biomes are chosen by
 * does not see the landforms: over an island rising from the sea every biome stayed oceanic - cold_ocean on tuff at
 * Y112, frozen_ocean on a summit at Y144 (seed 7391827364 X-2909 Z-5673; OpenAI random6: seed -125398784 X-5376
 * Z-8960), with ocean grass, sky and mobs. Where an ocean volcano raised the ground above the sea and the source gives
 * an ocean biome, the same climate point is read again as coast (ground up to Y65: beaches by the native table) or as
 * near-inland land: temperature, humidity, erosion, weirdness and depth stay those of the place. One instance per
 * chunk fill (its climate sampler has a caching context, which is not thread-safe). */
public final class IslandBiomes {
    /* The land biomes of the mod (dev.freshgenerator.core.LandBiomeRules, user request 03.12) are placed here too: the
     * object already travels with every resolver of the world (chunk fill, fallback, biome search, the land over the caves),
     * and the rules read the same landforms. See land(). */
    /** Continentalness read for island ground: the native coast band below Y66, near-inland land above. */
    private static final long COAST = Climate.quantizeCoord(-0.15f), INLAND = Climate.quantizeCoord(0.05f);
    private final LandformDensity.World landforms;
    private final MultiNoiseBiomeSource source;
    private final RandomState state;
    private Climate.Sampler climate;

    /** Zone temperature and regional moisture of the world (null: the land layer is off), with this instance's caching
     * context, and the holders of the mod's land biomes in LandBiomeRules.BIOMES order (null where the source lacks one). */
    private final net.minecraft.world.level.levelgen.densityfunction.DensitySampler zoneT, moisture;
    private final SamplerContext fields = SamplerContext.builder().enableCaches().build();
    private final Holder<Biome>[] land;
    /** The climate of the columns read, in a direct-mapped table of 16 slots: a chunk fills its cells with z in the inner
     * loop, so a single remembered column was asked again for every cell (+20 ms a chunk on a plain, bench 03.12). The
     * volcanic weight is read for every column, the zone climate only for a source the rules may replace. */
    private final long[] slotKey = new long[16];
    private final double[] slotT = new double[16], slotM = new double[16], slotV = new double[16];
    private final boolean[] slotClimate = new boolean[16];
    { java.util.Arrays.fill(slotKey, Long.MIN_VALUE); }
    /** The id of the last biome holder asked and its rule set (the ids are built once per holder). */
    private Holder<Biome> lastHolder;
    private String lastId;

    @SuppressWarnings("unchecked")
    private IslandBiomes(LandformDensity.World landforms, MultiNoiseBiomeSource source, RandomState state) {
        this.landforms = landforms; this.source = source; this.state = state;
        Fields f;
        synchronized (FIELDS) { f = FIELDS.get(state); }
        zoneT = f == null ? null : state.getSampler(f.zoneT);
        moisture = f == null ? null : state.getSampler(f.moisture);
        Holder<Biome>[] h = new Holder[dev.freshgenerator.core.LandBiomeRules.BIOMES.size()];
        for (Holder<Biome> b : source.possibleBiomes()) {
            int i = dev.freshgenerator.core.LandBiomeRules.BIOMES.indexOf(b.unwrapKey().map(k -> k.identifier().toString()).orElse(""));
            if (i >= 0) h[i] = b;
        }
        land = h;
    }
    /** The climate fields of a world's RandomState, bound by the first resolver made with its settings (the chunk fill). */
    private record Fields(net.minecraft.world.level.levelgen.densityfunction.DensityFunction zoneT,
                          net.minecraft.world.level.levelgen.densityfunction.DensityFunction moisture) { }
    private static final java.util.Map<RandomState, Fields> FIELDS = new java.util.WeakHashMap<>();
    /** Labels of the zone climate in the world's debug functions (LandBiomeCompiler, ClimateNicheCompiler). */
    public static final String ZONE_TEMPERATURE = "FG zone temperature", REGIONAL_MOISTURE = "FG regional biome moisture";
    private static void bind(RandomState state, NoiseGeneratorSettings settings) {
        if (settings == null) return;
        synchronized (FIELDS) {
            if (FIELDS.containsKey(state)) return;
            var t = dev.freshgenerator.cave.DebugFields.find(settings, ZONE_TEMPERATURE);
            var m = dev.freshgenerator.cave.DebugFields.find(settings, REGIONAL_MOISTURE);
            FIELDS.put(state, t == null || m == null ? null : new Fields(t, m));
        }
    }

    /** The island biomes of a world, or null where there are no landforms or no multi-noise source. */
    public static IslandBiomes of(RandomState state, NoiseGeneratorSettings settings, BiomeSource source) {
        bind(state, settings);
        return of(state, LandformDensity.world(state, settings), source);
    }
    /** The same for a known landform model, binding the climate fields of the settings (null: those bound before). */
    public static IslandBiomes of(RandomState state, LandformDensity.World world, BiomeSource source, NoiseGeneratorSettings settings) {
        bind(state, settings);
        return of(state, world, source);
    }
    /** The same for a known landform model (null: none). */
    public static IslandBiomes of(RandomState state, LandformDensity.World world, BiomeSource source) {
        if (!(source instanceof MultiNoiseBiomeSource multi) || world == null) return null;
        return new IslandBiomes(world, multi, state);
    }
    /** Biome speckles (user request 04.12, seed 2241413580696789456 X680 Z84: a 16x16 patch of savanna plateau inside the
     * stony peaks of a summit, grass on its ledges as olive spots on the grey wall; bits of badlands of 4-12 blocks in a
     * desert). The native table switches biomes where its noises cross a threshold, and a noise that dips for a moment
     * leaves an island of a few cells. A connected patch of one source biome (4-connected quart cells, each read at the
     * ground before the rivers of its own column) of at most SPECKLE_CELLS cells, enclosed by one other biome, takes that
     * biome - in the whole column. Water, shores, caves and mushroom islands are never patches nor take one over. A pure
     * function of the place: the patch is the same from any of its cells. */
    public static final int SPECKLE_CELLS = 16;
    /** A clearing: a connected patch of open lowland (plains, sunflower plains, savanna) of at most CLEARING_CELLS cells
     * (about 1000 blocks2) enclosed by forest, taiga or jungle. Its ground is the forest's own climate: a steppe or a
     * semi-desert there was a bare brown patch in a flower forest (mini-biome audit of f30a2141, seed 5974694470853816126
     * X-3992 Z1895: coarse dirt in 386 of 871 columns, 0 of 1764 in the forest round it). It stays the source's grassland. */
    public static final int CLEARING_CELLS = 64;
    private static final double SEA = 63;
    private dev.freshgenerator.core.hydro.BaseTerrain speckleGround;
    private boolean speckleBound;
    private final it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<Holder<Biome>> surface = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();
    private final it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap grounds = new it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap();
    /** Cells known to lie in a patch larger than SPECKLE_CELLS (the biome round a speckle must be such a patch). */
    private final it.unimi.dsi.fastutil.longs.LongOpenHashSet large = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
    /** Clearing verdicts of lowland cells, shared by the cells of one patch. */
    private final it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap clearings = new it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap();
    private final long[] speckleKey = new long[16];
    @SuppressWarnings("unchecked")
    private final Holder<Biome>[] speckleFrom = new Holder[16], speckleTo = new Holder[16];
    { java.util.Arrays.fill(speckleKey, Long.MIN_VALUE); }

    private static long cell(int qx, int qz) { return (long) qx << 32 | (qz & 0xffffffffL); }
    private boolean boundGround() {
        if (!speckleBound) {
            speckleBound = true;
            var field = dev.freshgenerator.hydrology.HydrologyDensity.boundField(state);
            speckleGround = field == null ? null : field.model().terrain();
        }
        return speckleGround != null;
    }

    /** The source biome b of a cell of column (qx, qz), or the biome round it when the column's surface biome is a speckle
     * and b is that biome. */
    public Holder<Biome> speckle(Holder<Biome> b, net.minecraft.world.level.biome.BiomeResolver original, int qx, int qz) {
        if (!boundGround()) return b;
        int slot = (qx & 3) | (qz & 3) << 2;
        long key = cell(qx, qz);
        if (speckleKey[slot] != key) { speckleKey[slot] = key; speckleFrom[slot] = null; speckleTo[slot] = null; decideSpeckle(qx, qz, slot); }
        return speckleFrom[slot] != null && b == speckleFrom[slot] ? speckleTo[slot] : b;
    }
    /** The source biome of a column at its ground before the rivers, read with this instance's own climate sampler: the
     * chunk's resolver caches its noises for the chunk only, and a cell of a neighbour read through it failed the chunk
     * ("Parent chunk missing" at the world spawn, 04.12). */
    private Holder<Biome> surfaceBiome(int qx, int qz) {
        long key = cell(qx, qz);
        Holder<Biome> h = surface.get(key);
        if (h != null) return h;
        if (surface.size() > 4096) { surface.clear(); grounds.clear(); }
        double ground = speckleGround.at((qx << 2) + 2, (qz << 2) + 2);
        if (climate == null) climate = state.createClimateSampler(SamplerContext.builder().enableCaches().build());
        h = source.getNoiseBiome(climate.sample(qx, Math.floorDiv((int) Math.floor(ground), 4), qz));
        surface.put(key, h);
        grounds.put(key, ground);
        return h;
    }
    private double groundOf(int qx, int qz) { surfaceBiome(qx, qz); return grounds.get(cell(qx, qz)); }

    /** A 4-connected patch of member cells round (qx, qz): its cells, the cells next to it and its highest ground. */
    private static final class Patch {
        final it.unimi.dsi.fastutil.longs.LongArrayList cells = new it.unimi.dsi.fastutil.longs.LongArrayList(), edge = new it.unimi.dsi.fastutil.longs.LongArrayList();
        final java.util.Set<Holder<Biome>> around = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        double top = Double.NEGATIVE_INFINITY;
        boolean larger;
    }
    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    /** The patch, explored up to limit cells (larger: the cells met so far, larger set). */
    private Patch patch(int qx, int qz, java.util.function.Predicate<Holder<Biome>> member, int limit) {
        Patch p = new Patch();
        it.unimi.dsi.fastutil.longs.LongOpenHashSet seen = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        long start = cell(qx, qz);
        seen.add(start); p.cells.add(start);
        for (int head = 0; head < p.cells.size(); head++) {
            long k = p.cells.getLong(head);
            int i = (int) (k >> 32), j = (int) k;
            p.top = Math.max(p.top, groundOf(i, j));
            for (int[] d : SIDES) {
                int ni = i + d[0], nj = j + d[1];
                long nk = cell(ni, nj);
                if (!seen.add(nk)) continue;
                Holder<Biome> n = surfaceBiome(ni, nj);
                if (member.test(n)) {
                    if (p.cells.size() >= limit) { p.larger = true; return p; }
                    p.cells.add(nk);
                } else { p.around.add(n); p.edge.add(nk); }
            }
        }
        return p;
    }
    /** Whether a cell lies in a patch of its biome larger than a speckle. */
    private boolean inLarge(long k) {
        if (large.contains(k)) return true;
        int i = (int) (k >> 32), j = (int) k;
        Holder<Biome> own = surfaceBiome(i, j);
        Patch p = patch(i, j, h -> h == own, SPECKLE_CELLS);
        if (!p.larger) return false;
        if (large.size() > 8192) large.clear();
        large.addAll(p.cells);
        return true;
    }
    /** Small patches that touch each other form one cluster (a meadow of 4, 1 and 4 cells round a forest of 2): a
     * cluster of at most CLUSTER_CELLS cells outside large patches, enclosed by large patches of one biome, takes that
     * biome as a whole. Deciding patch by patch swapped neighbouring small patches (mini-biome audit of f30a2141, seed
     * 9108057888575599987 X-10546 Z7094: the forest of 2 cells turned into a meadow of 33 blocks2 inside the forest). */
    public static final int CLUSTER_CELLS = 48;
    private void decideSpeckle(int qx, int qz, int slot) {
        long start = cell(qx, qz);
        if (inLarge(start)) return;
        Holder<Biome> own = surfaceBiome(qx, qz);
        it.unimi.dsi.fastutil.longs.LongArrayList cells = new it.unimi.dsi.fastutil.longs.LongArrayList();
        it.unimi.dsi.fastutil.longs.LongOpenHashSet seen = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        seen.add(start); cells.add(start);
        Holder<Biome> around = null;
        double top = Double.NEGATIVE_INFINITY;
        for (int head = 0; head < cells.size(); head++) {
            long k = cells.getLong(head);
            int i = (int) (k >> 32), j = (int) k;
            Holder<Biome> b = surfaceBiome(i, j);
            if (water(b) || kept(b)) return;              // sea and rivers follow their own layers
            top = Math.max(top, groundOf(i, j));
            for (int[] d : SIDES) {
                int ni = i + d[0], nj = j + d[1];
                long nk = cell(ni, nj);
                if (!seen.add(nk)) continue;
                if (!inLarge(nk)) {
                    if (cells.size() >= CLUSTER_CELLS) return;   // a wide mosaic, not a speckle
                    cells.add(nk);
                    continue;
                }
                Holder<Biome> n = surfaceBiome(ni, nj);
                if (around == null) around = n;
                else if (n != around) return;              // between two biomes: a border, not a speckle
            }
        }
        if (around == null || around == own || kept(around)) return;
        if (water(around)) {
            // Land or a beach on the sea floor inside an ocean (snowy taiga, ice spikes, snowy beach on sea ice at Y62:
            // mini-biome audit of f30a2141, seed 5974694470853816126 X3044 Z3794) - an island above the sea stays.
            if (top >= SEA) return;
        } else if (around.is(BiomeTags.IS_BEACH)) return;
        speckleFrom[slot] = own; speckleTo[slot] = around;
    }
    /** Ocean (the coast layer decides about sea biomes). */
    private static boolean water(Holder<Biome> b) { return b.is(BiomeTags.IS_OCEAN); }
    /** Biomes no speckle may be or turn into: rivers, mushroom islands, caves (they follow their own layers). Beaches and
     * stony shores may be speckles inside land (a dry beach in a jungle 42 blocks from water, a beach under swamp water). */
    private static boolean kept(Holder<Biome> b) {
        if (b.is(BiomeTags.IS_RIVER)) return true;
        String id = b.unwrapKey().map(k -> k.identifier().getPath()).orElse("");
        return id.equals("mushroom_fields") || id.equals("lush_caves") || id.equals("dripstone_caves") || id.equals("deep_dark") || id.equals("sulfur_caves");
    }
    private static boolean lowland(Holder<Biome> b) {
        String id = b.unwrapKey().map(k -> k.identifier().getPath()).orElse("");
        return id.equals("plains") || id.equals("sunflower_plains") || id.equals("savanna");
    }
    private static boolean wooded(Holder<Biome> b) { return b.is(BiomeTags.IS_FOREST) || b.is(BiomeTags.IS_TAIGA) || b.is(BiomeTags.IS_JUNGLE); }
    /** Whether the column lies in a clearing (see CLEARING_CELLS). */
    private boolean clearing(int qx, int qz) {
        if (!boundGround()) return false;
        long k = cell(qx, qz);
        if (clearings.containsKey(k)) return clearings.get(k);
        if (!lowland(surfaceBiome(qx, qz))) return false;
        Patch p = patch(qx, qz, IslandBiomes::lowland, CLEARING_CELLS);
        boolean verdict = !p.larger && !p.around.isEmpty();
        if (verdict) for (Holder<Biome> h : p.around) if (!wooded(h)) { verdict = false; break; }
        if (clearings.size() > 8192) clearings.clear();
        for (long c : p.cells) clearings.put(c, verdict && !p.larger);
        return verdict;
    }

    /** Whether a volcano reaches (x, z): only there can an ocean biome of the source be island land. */
    public boolean mayBeIsland(int x, int z) { return landforms.oceanIsland(x, z); }

    /** The biome of quart cell (qx, qy, qz) over island ground at height ground, or the given one. A closed bowl below
     * the sea (sea free) reads as land, not as a shore. */
    public Holder<Biome> on(Holder<Biome> biome, int qx, int qy, int qz, double ground, boolean seaFree) {
        // A beach inside a closed bowl is no shore either (a beach patch on the inner wall of a dry caldera).
        boolean sea = biome.is(BiomeTags.IS_OCEAN) || seaFree && biome.is(BiomeTags.IS_BEACH);
        if (!sea || !(seaFree || landforms.oceanIsland((qx << 2) + 2, (qz << 2) + 2))) return biome;
        if (climate == null) climate = state.createClimateSampler(SamplerContext.builder().enableCaches().build());
        Climate.TargetPoint t = climate.sample(qx, qy, qz);
        long c = Math.max(t.continentalness(), !seaFree && ground < 66 ? COAST : INLAND);
        Holder<Biome> land = source.getNoiseBiome(new Climate.TargetPoint(t.temperature(), t.humidity(), c, t.erosion(), t.depth(), t.weirdness()));
        return land.is(BiomeTags.IS_OCEAN) || seaFree && land.is(BiomeTags.IS_BEACH) ? biome : land;
    }

    /** Whether a biome search for wanted may find a land biome of the mod: it then reads the land layer where the source
     * gives a biome the rules may replace (LandBiomeRules.replaceable). */
    public boolean wantsLand(java.util.function.Predicate<Holder<Biome>> wanted) {
        for (Holder<Biome> h : source.possibleBiomes()) {
            // Biomes the layer gives in place of the source's: the warm forest band and the corrections of the native table.
            String id = h.unwrapKey().map(k -> k.identifier().toString()).orElse("");
            if ((id.equals("minecraft:forest") || id.equals("minecraft:sparse_jungle") || id.equals("minecraft:windswept_hills")
                    || id.equals("minecraft:snowy_plains")) && wanted.test(h)) return true;
        }
        if (zoneT == null) return false;
        for (Holder<Biome> h : land) if (h != null && wanted.test(h)) return true;
        return false;
    }
    /** Whether the land layer may replace a source biome (a land biome not kept by the rules; ocean: only over islands). */
    public boolean mayReplace(Holder<Biome> biome, int x, int z) {
        if (WarmForestBand.concerns(biome.unwrapKey().map(k -> k.identifier().toString()).orElse(""))) return true;
        if (zoneT == null) return false;
        if (biome.is(BiomeTags.IS_OCEAN)) return landforms.oceanIsland(x, z);
        return dev.freshgenerator.core.LandBiomeRules.replaceable(biome.unwrapKey().map(k -> k.identifier().toString()).orElse(""));
    }

    /** The land biome of the mod at quart cell (qx, qy, qz) over ground before the rivers, or the given one
     * (LandBiomeRules: volcanic fields, cold steppe, semi-desert, arid highlands, paramo, cloud forest). */
    public Holder<Biome> land(Holder<Biome> biome, int qx, int qy, int qz, double ground) {
        // The warm edge of the temperate forests (WarmForestBand), in the whole column: under the oak forest of the band the
        // cells kept their jungle and /locate jungle pointed at Y20 under it (subagent audit of 2a4fb38a).
        biome = band(biome, qx, qz, ground);
        if (zoneT == null || (qy << 2) + 2 < ground - dev.freshgenerator.core.LandBiomeRules.DEPTH) return biome;
        if (biome != lastHolder) { lastHolder = biome; lastId = biome.unwrapKey().map(k -> k.identifier().toString()).orElse(""); }
        String id = lastId;
        if (!dev.freshgenerator.core.LandBiomeRules.replaceable(id)) return biome;
        int slot = (qx & 3) | (qz & 3) << 2;
        long key = (long) qx << 32 ^ (qz & 0xffffffffL);
        int x = (qx << 2) + 2, z = (qz << 2) + 2;
        if (slotKey[slot] != key) {
            slotKey[slot] = key; slotClimate[slot] = false; slotFixFrom[slot] = null; slotFixTo[slot] = null;
            // The edge of a volcanic field follows a dithered weight, not the circle of its threshold.
            slotV[slot] = landforms.volcanicGround(x, z) - dev.freshgenerator.core.LandBiomeRules.ditherV(x, z);
        }
        boolean ocean = biome.is(BiomeTags.IS_OCEAN);
        // The zone climate only for a source some climate rule acts on (a volcano needs it too: cold zones keep their snow).
        if (!slotClimate[slot] && (dev.freshgenerator.core.LandBiomeRules.climateSensitive(id) || slotV[slot] >= dev.freshgenerator.core.LandBiomeRules.VOLCANIC_MIN)) {
            slotT[slot] = zoneT.sampleValue(fields, x, 0, z) + dev.freshgenerator.core.LandBiomeRules.ditherT(x, z);
            slotM[slot] = moisture.sampleValue(fields, x, 0, z) + dev.freshgenerator.core.LandBiomeRules.ditherM(x, z);
            slotClimate[slot] = true;
        }
        if (!slotClimate[slot]) return biome;
        // Corrections of the native table (LandBiomeRules.correct); the corrected biome then meets the land rules.
        if (dev.freshgenerator.core.LandBiomeRules.corrected(id)) {
            if (slotFixFrom[slot] != biome) {
                slotFixFrom[slot] = biome;
                slotFixTo[slot] = correction(biome, id, qx, qz, x, z, ground, slotT[slot]);
            }
            Holder<Biome> fixed = slotFixTo[slot];
            if (fixed != biome) {
                biome = fixed;
                id = fixed.unwrapKey().map(k -> k.identifier().toString()).orElse("");
                if (!dev.freshgenerator.core.LandBiomeRules.replaceable(id)) return biome;
                ocean = biome.is(BiomeTags.IS_OCEAN);
            }
        }
        String kind = dev.freshgenerator.core.LandBiomeRules.classify(id, ocean, (qy << 2) + 2, ground, slotT[slot], slotM[slot], slotV[slot]);
        if (kind == null) return biome;
        // A clearing in a forest keeps its grassland: no steppe or semi-desert patch inside the trees.
        if ((kind.equals(dev.freshgenerator.core.LandBiomeRules.COLD_STEPPE) || kind.equals(dev.freshgenerator.core.LandBiomeRules.SEMI_DESERT))
                && clearing(qx, qz)) return biome;
        Holder<Biome> h = land[dev.freshgenerator.core.LandBiomeRules.BIOMES.indexOf(kind)];
        return h == null ? biome : h;
    }
    @SuppressWarnings("unchecked")
    private final Holder<Biome>[] slotFixFrom = new Holder[16], slotFixTo = new Holder[16];
    /** Erosion of dry lowland (the column of the native table next to the swamps). */
    private static final long DRY_EROSION = Climate.quantizeCoord(0.3f);
    /** Only answers SeaReach already knows (the level's fallback resolver on the server thread: no exploration there). */
    private boolean knownOnly;
    /** The same layer for the level's fallback resolver (SeaReach is not explored there; an unknown answer keeps the source). */
    public static IslandBiomes forFallback(RandomState state, NoiseGeneratorSettings settings, BiomeSource source) {
        IslandBiomes b = of(state, settings, source);
        if (b != null) b.knownOnly = true;
        return b;
    }
    /** The corrected biome of a column (LandBiomeRules.correct), or the given one. */
    private Holder<Biome> correction(Holder<Biome> biome, String id, int qx, int qz, int x, int z, double ground, double t) {
        boolean seaNear = true;
        if (id.equals("minecraft:mangrove_swamp") && boundGround()) {
            var sea = dev.freshgenerator.hydrology.SeaReach.of(state, speckleGround);
            int sx = dev.freshgenerator.core.LandBiomeRules.seaX(x, z), sz = dev.freshgenerator.core.LandBiomeRules.seaZ(x, z);
            int k = knownOnly ? sea.known(sx, sz) : sea.reach(sx, sz);
            seaNear = k < 0 || k == dev.freshgenerator.hydrology.SeaReach.SEA;
        }
        String fix = dev.freshgenerator.core.LandBiomeRules.correct(id, t, ground, seaNear);
        if (fix == null) return biome;
        if (fix.equals(dev.freshgenerator.core.LandBiomeRules.REREAD)) {
            if (climate == null) climate = state.createClimateSampler(SamplerContext.builder().enableCaches().build());
            Climate.TargetPoint p = climate.sample(qx, Math.floorDiv((int) Math.floor(ground), 4), qz);
            Holder<Biome> h = source.getNoiseBiome(new Climate.TargetPoint(p.temperature(), p.humidity(), p.continentalness(), DRY_EROSION, p.depth(), p.weirdness()));
            String hid = h.unwrapKey().map(k -> k.identifier().getPath()).orElse("");
            return hid.contains("swamp") || h.is(BiomeTags.IS_OCEAN) || h.is(BiomeTags.IS_RIVER) || h.is(BiomeTags.IS_BEACH) ? biome : h;
        }
        for (Holder<Biome> h : source.possibleBiomes())
            if (h.unwrapKey().map(k -> k.identifier().toString()).orElse("").equals(fix)) return h;
        return biome;
    }

    private final long[] bandKey = new long[16];
    @SuppressWarnings("unchecked")
    private final Holder<Biome>[] bandFrom = new Holder[16], bandTo = new Holder[16];
    { java.util.Arrays.fill(bandKey, Long.MIN_VALUE); }
    /** The source biome of a column with the warm forest band applied (read at the ground, once per column and source biome). */
    public Holder<Biome> band(Holder<Biome> biome, int qx, int qz, double ground) {
        if (!WarmForestBand.concerns(biome.unwrapKey().map(k -> k.identifier().toString()).orElse(""))) return biome;
        int slot = (qx & 3) | (qz & 3) << 2;
        long key = (long) qx << 32 ^ (qz & 0xffffffffL);
        if (bandKey[slot] != key || bandFrom[slot] != biome) {
            bandKey[slot] = key; bandFrom[slot] = biome;
            if (climate == null) climate = state.createClimateSampler(SamplerContext.builder().enableCaches().build());
            bandTo[slot] = WarmForestBand.of(source).apply(biome, climate.sample(qx, Math.floorDiv((int) Math.floor(ground), 4), qz), (qx << 2) + 2, (qz << 2) + 2);
        }
        return bandTo[slot];
    }

    /** The salt flat over the floor of a dry basin (HydroField.Column.playa) in a cell near that floor, or the given one. */
    public Holder<Biome> saltFlat(Holder<Biome> biome, int qy, double ground, int playa) {
        Holder<Biome> h = land[dev.freshgenerator.core.LandBiomeRules.BIOMES.indexOf(dev.freshgenerator.core.LandBiomeRules.SALT_FLAT)];
        if (h == null || playa == dev.freshgenerator.core.hydro.HydroModel.NO_WATER || biome.is(BiomeTags.IS_OCEAN)) return biome;
        int y = (qy << 2) + 2;
        return y >= ground - dev.freshgenerator.core.LandBiomeRules.DEPTH ? h : biome;
    }
}
