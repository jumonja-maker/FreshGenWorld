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

    /** Compiled 2D zone temperature and regional moisture evaluators (null: the land layer is off). */
    private final dev.freshgenerator.hydrology.Flat2DSamplerCompiler.Float2D zoneT, moisture;
    /** The snow line of the world (null: the land layer is off): river or frozen river (HydroBiomes). */
    private final dev.freshgenerator.climate.SnowCover.ServerField snow;
    public dev.freshgenerator.climate.SnowCover.ServerField snow() { return snow; }
    /** Per-source immutable biome lookup index (built once per MultiNoiseBiomeSource): replaces per-chunk scans of
     * possibleBiomes(), per-cell unwrapKey().map().orElse() string builds, and repeated SetN.contains tag/id lookups. */
    private static final int F_OCEAN = 1, F_BEACH = 1 << 1, F_RIVER = 1 << 2, F_WARM_BAND = 1 << 3,
            F_REPLACEABLE = 1 << 4, F_CLIMATE = 1 << 5, F_CORRECTED = 1 << 6, F_BOREAL = 1 << 7,
            F_SNOWY = 1 << 8, F_KEPT = 1 << 9, F_LOWLAND = 1 << 10, F_WOODED = 1 << 11,
            F_FEN = 1 << 12, F_SALT_HOST = 1 << 13;
    private static final class BiomeIndex {
        final Holder<Biome>[] land;
        final Holder<Biome> beach;
        final java.util.Map<String, Holder<Biome>> byId = new java.util.HashMap<>();
        final java.util.IdentityHashMap<Holder<Biome>, String> ids = new java.util.IdentityHashMap<>();
        final java.util.IdentityHashMap<Holder<Biome>, Integer> flags = new java.util.IdentityHashMap<>();
        @SuppressWarnings("unchecked")
        BiomeIndex(MultiNoiseBiomeSource source) {
            Holder<Biome>[] h = new Holder[dev.freshgenerator.core.LandBiomeRules.BIOMES.size()];
            Holder<Biome> bch = null;
            for (Holder<Biome> b : source.possibleBiomes()) {
                String id = b.unwrapKey().map(k -> k.identifier().toString()).orElse("");
                String path = b.unwrapKey().map(k -> k.identifier().getPath()).orElse("");
                ids.put(b, id);
                if (!id.isEmpty()) byId.putIfAbsent(id, b);
                int i = dev.freshgenerator.core.LandBiomeRules.BIOMES.indexOf(id);
                if (i >= 0) h[i] = b;
                if (bch == null && b.is(net.minecraft.world.level.biome.Biomes.BEACH)) bch = b;
                int f = 0;
                if (b.is(BiomeTags.IS_OCEAN)) f |= F_OCEAN;
                if (b.is(BiomeTags.IS_BEACH)) f |= F_BEACH;
                if (b.is(BiomeTags.IS_RIVER)) f |= F_RIVER;
                if (WarmForestBand.concerns(id)) f |= F_WARM_BAND;
                if (dev.freshgenerator.core.LandBiomeRules.replaceable(id)) f |= F_REPLACEABLE;
                if (dev.freshgenerator.core.LandBiomeRules.climateSensitive(id)) f |= F_CLIMATE;
                if (dev.freshgenerator.core.LandBiomeRules.corrected(id)) f |= F_CORRECTED;
                if (dev.freshgenerator.core.LandBiomeRules.boreal(id)) f |= F_BOREAL;
                if (dev.freshgenerator.core.LandBiomeRules.snowy(id)) f |= F_SNOWY;
                if (dev.freshgenerator.core.LandBiomeRules.fenSource(id)) f |= F_FEN;
                if (dev.freshgenerator.core.LandBiomeRules.saltFlatHost(id)) f |= F_SALT_HOST;
                if ((f & F_RIVER) != 0 || path.equals("mushroom_fields") || path.equals("lush_caves")
                        || path.equals("dripstone_caves") || path.equals("deep_dark") || path.equals("sulfur_caves")) f |= F_KEPT;
                if (path.equals("plains") || path.equals("sunflower_plains") || path.equals("savanna")
                        || path.equals("savanna_plateau") || path.equals("windswept_savanna")) f |= F_LOWLAND;
                if (b.is(BiomeTags.IS_FOREST) || b.is(BiomeTags.IS_TAIGA) || b.is(BiomeTags.IS_JUNGLE)) f |= F_WOODED;
                flags.put(b, f);
            }
            land = h;
            beach = bch;
        }
        String id(Holder<Biome> b) {
            String s = ids.get(b);
            return s != null ? s : b.unwrapKey().map(k -> k.identifier().toString()).orElse("");
        }
        int flags(Holder<Biome> b) {
            Integer f = flags.get(b);
            if (f != null) return f;
            String id = id(b);
            String path = b.unwrapKey().map(k -> k.identifier().getPath()).orElse("");
            int v = 0;
            if (b.is(BiomeTags.IS_OCEAN)) v |= F_OCEAN;
            if (b.is(BiomeTags.IS_BEACH)) v |= F_BEACH;
            if (b.is(BiomeTags.IS_RIVER)) v |= F_RIVER;
            if (WarmForestBand.concerns(id)) v |= F_WARM_BAND;
            if (dev.freshgenerator.core.LandBiomeRules.replaceable(id)) v |= F_REPLACEABLE;
            if (dev.freshgenerator.core.LandBiomeRules.climateSensitive(id)) v |= F_CLIMATE;
            if (dev.freshgenerator.core.LandBiomeRules.corrected(id)) v |= F_CORRECTED;
            if (dev.freshgenerator.core.LandBiomeRules.boreal(id)) v |= F_BOREAL;
            if (dev.freshgenerator.core.LandBiomeRules.snowy(id)) v |= F_SNOWY;
            if (dev.freshgenerator.core.LandBiomeRules.fenSource(id)) v |= F_FEN;
            if (dev.freshgenerator.core.LandBiomeRules.saltFlatHost(id)) v |= F_SALT_HOST;
            if ((v & F_RIVER) != 0 || path.equals("mushroom_fields") || path.equals("lush_caves")
                    || path.equals("dripstone_caves") || path.equals("deep_dark") || path.equals("sulfur_caves")) v |= F_KEPT;
            if (path.equals("plains") || path.equals("sunflower_plains") || path.equals("savanna")
                    || path.equals("savanna_plateau") || path.equals("windswept_savanna")) v |= F_LOWLAND;
            if (b.is(BiomeTags.IS_FOREST) || b.is(BiomeTags.IS_TAIGA) || b.is(BiomeTags.IS_JUNGLE)) v |= F_WOODED;
            return v;
        }
    }
    private static final java.util.Map<MultiNoiseBiomeSource, BiomeIndex> INDICES = new java.util.WeakHashMap<>();
    private record LastIndex(java.lang.ref.WeakReference<MultiNoiseBiomeSource> source, java.lang.ref.WeakReference<BiomeIndex> index) { }
    private static volatile LastIndex lastIndex;
    private static BiomeIndex indexOf(MultiNoiseBiomeSource source) {
        LastIndex l = lastIndex;
        if (l != null && l.source.get() == source) {
            BiomeIndex idx = l.index.get();
            if (idx != null) return idx;
        }
        BiomeIndex idx;
        synchronized (INDICES) { idx = INDICES.computeIfAbsent(source, BiomeIndex::new); }
        lastIndex = new LastIndex(new java.lang.ref.WeakReference<>(source), new java.lang.ref.WeakReference<>(idx));
        return idx;
    }

    /** Shared thread-safe direct-mapped memo of surface biomes and large-patch membership across chunks of one world
     * (128x128 quart cells = 512x512 blocks conflict-free): pure functions of (qx, qz, state, source, speckleGround). */
    private static final int SP_BITS = 7, SP_MASK = (1 << SP_BITS) - 1;
    private record SurfaceCell(int qx, int qz, Holder<Biome> biome, double ground, boolean large) { }
    private static final class SpeckleCache {
        final MultiNoiseBiomeSource source;
        final java.util.concurrent.atomic.AtomicReferenceArray<SurfaceCell> table = new java.util.concurrent.atomic.AtomicReferenceArray<>(1 << (2 * SP_BITS));
        SpeckleCache(MultiNoiseBiomeSource source) { this.source = source; }
        static int slot(int qx, int qz) { return (qx & SP_MASK) | ((qz & SP_MASK) << SP_BITS); }
        SurfaceCell get(int qx, int qz) {
            SurfaceCell e = table.getAcquire(slot(qx, qz));
            return e != null && e.qx == qx && e.qz == qz ? e : null;
        }
        void put(int qx, int qz, Holder<Biome> biome, double ground, boolean large) {
            table.setRelease(slot(qx, qz), new SurfaceCell(qx, qz, biome, ground, large));
        }
        void markLarge(int qx, int qz) {
            int s = slot(qx, qz);
            SurfaceCell e = table.getAcquire(s);
            if (e != null && e.qx == qx && e.qz == qz && !e.large)
                table.setRelease(s, new SurfaceCell(qx, qz, e.biome, e.ground, true));
        }
    }
    private static final java.util.Map<RandomState, java.util.Map<MultiNoiseBiomeSource, SpeckleCache>> SPECKLES = new java.util.WeakHashMap<>();
    private record LastSpeckle(java.lang.ref.WeakReference<RandomState> state, java.lang.ref.WeakReference<MultiNoiseBiomeSource> source,
                               java.lang.ref.WeakReference<SpeckleCache> cache) { }
    private static volatile LastSpeckle lastSpeckle;
    private static SpeckleCache speckleCacheOf(RandomState state, MultiNoiseBiomeSource source) {
        LastSpeckle l = lastSpeckle;
        if (l != null && l.state.get() == state && l.source.get() == source) {
            SpeckleCache c = l.cache.get();
            if (c != null) return c;
        }
        SpeckleCache c;
        synchronized (SPECKLES) {
            c = SPECKLES.computeIfAbsent(state, s -> new java.util.IdentityHashMap<>())
                    .computeIfAbsent(source, SpeckleCache::new);
        }
        lastSpeckle = new LastSpeckle(new java.lang.ref.WeakReference<>(state), new java.lang.ref.WeakReference<>(source), new java.lang.ref.WeakReference<>(c));
        return c;
    }

    private final BiomeIndex index;
    private final SpeckleCache sharedSpeckle;
    private final Holder<Biome>[] land;
    /** The climate of the columns read, in a direct-mapped table of 16 slots: a chunk fills its cells with z in the inner
     * loop, so a single remembered column was asked again for every cell (+20 ms a chunk on a plain, bench 03.12). The
     * volcanic weight is read for every column, the zone climate only for a source the rules may replace. */
    private final long[] slotKey = new long[16];
    private final double[] slotT = new double[16], slotM = new double[16], slotV = new double[16];
    private final boolean[] slotClimate = new boolean[16];
    { java.util.Arrays.fill(slotKey, Long.MIN_VALUE); }

    private IslandBiomes(LandformDensity.World landforms, MultiNoiseBiomeSource source, RandomState state) {
        this.landforms = landforms; this.source = source; this.state = state;
        Fields f = fieldsOf(state);
        zoneT = f == null ? null : f.zoneTFn;
        moisture = f == null ? null : f.moistureFn;
        snow = f == null ? null : dev.freshgenerator.climate.SnowCover.of(state, f.zoneT);
        index = indexOf(source);
        sharedSpeckle = speckleCacheOf(state, source);
        land = index.land;
    }
    /** The climate fields of a world's RandomState, bound by the first resolver made with its settings (the chunk fill). */
    private record Fields(net.minecraft.world.level.levelgen.densityfunction.DensityFunction zoneT,
                          net.minecraft.world.level.levelgen.densityfunction.DensityFunction moisture,
                          dev.freshgenerator.hydrology.Flat2DSamplerCompiler.Float2D zoneTFn,
                          dev.freshgenerator.hydrology.Flat2DSamplerCompiler.Float2D moistureFn) { }
    private static final java.util.Map<RandomState, Fields> FIELDS = new java.util.WeakHashMap<>();
    private record LastFields(java.lang.ref.WeakReference<RandomState> state, java.lang.ref.WeakReference<Fields> fields, boolean none) { }
    private static volatile LastFields lastFields;
    public static void clearLast() { lastIndex = null; lastSpeckle = null; lastFields = null; }
    private static Fields fieldsOf(RandomState state) {
        LastFields l = lastFields;
        if (l != null && l.state.get() == state) {
            if (l.none) return null;
            Fields f = l.fields.get();
            if (f != null) return f;
        }
        Fields f;
        boolean known;
        synchronized (FIELDS) { known = FIELDS.containsKey(state); f = known ? FIELDS.get(state) : null; }
        if (known) lastFields = new LastFields(new java.lang.ref.WeakReference<>(state), new java.lang.ref.WeakReference<>(f), f == null);
        return f;
    }
    /** Labels of the zone climate in the world's debug functions (LandBiomeCompiler, ClimateNicheCompiler). */
    public static final String ZONE_TEMPERATURE = "FG zone temperature", REGIONAL_MOISTURE = "FG regional biome moisture";
    private static void bind(RandomState state, NoiseGeneratorSettings settings) {
        if (settings == null) return;
        LastFields l = lastFields;
        if (l != null && l.state.get() == state && (l.none || l.fields.get() != null)) return;
        synchronized (FIELDS) {
            if (FIELDS.containsKey(state)) {
                Fields f = FIELDS.get(state);
                lastFields = new LastFields(new java.lang.ref.WeakReference<>(state), new java.lang.ref.WeakReference<>(f), f == null);
                return;
            }
        }
        var t = dev.freshgenerator.cave.DebugFields.find(settings, ZONE_TEMPERATURE);
        var m = dev.freshgenerator.cave.DebugFields.find(settings, REGIONAL_MOISTURE);
        Fields built = t == null || m == null ? null : new Fields(t, m,
                dev.freshgenerator.hydrology.Flat2DSamplerCompiler.compileEmptyContext(state.getSampler(t)),
                dev.freshgenerator.hydrology.Flat2DSamplerCompiler.compileEmptyContext(state.getSampler(m)));
        synchronized (FIELDS) {
            Fields f = FIELDS.containsKey(state) ? FIELDS.get(state) : built;
            if (!FIELDS.containsKey(state)) FIELDS.put(state, built);
            lastFields = new LastFields(new java.lang.ref.WeakReference<>(state), new java.lang.ref.WeakReference<>(f), f == null);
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
    public Holder<Biome> speckle(Holder<Biome> b, net.minecraft.world.level.biome.NoiseBiomeResolver original, int qx, int qz) {
        if (!boundGround()) return b;
        int slot = (qx & 3) | (qz & 3) << 2;
        long key = cell(qx, qz);
        if (speckleKey[slot] != key) { speckleKey[slot] = key; speckleFrom[slot] = null; speckleTo[slot] = null; decideSpeckle(qx, qz, slot); }
        return speckleFrom[slot] != null && b == speckleFrom[slot] ? speckleTo[slot] : b;
    }
    /** The source biome of a column at its ground before the rivers, read with this instance's own climate sampler: the
     * chunk's resolver caches its noises for the chunk only, and a cell of a neighbour read through it failed the chunk
     * ("Parent chunk missing" at the world spawn, 04.12). */
    private SurfaceCell surfaceCell(int qx, int qz) {
        SurfaceCell e = sharedSpeckle.get(qx, qz);
        if (e != null) return e;
        double ground = speckleGround.at((qx << 2) + 2, (qz << 2) + 2);
        if (climate == null) climate = state.createClimateSampler(SamplerContext.builder().enableCaches().build());
        Holder<Biome> h = source.getNoiseBiome(climate.sample(qx, ((int) Math.floor(ground)) >> 2, qz));
        sharedSpeckle.put(qx, qz, h, ground, false);
        return new SurfaceCell(qx, qz, h, ground, false);
    }
    private Holder<Biome> surfaceBiome(int qx, int qz) { return surfaceCell(qx, qz).biome; }
    private double groundOf(int qx, int qz) { return surfaceCell(qx, qz).ground; }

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
        int i = (int) (k >> 32), j = (int) k;
        SurfaceCell sc = sharedSpeckle.get(i, j);
        if (sc != null && sc.large) return true;
        if (large.contains(k)) return true;
        Holder<Biome> own = sc != null ? sc.biome : surfaceBiome(i, j);
        Patch p = patch(i, j, h -> h == own, SPECKLE_CELLS);
        if (!p.larger) return false;
        if (large.size() > 8192) large.clear();
        for (int idx = 0; idx < p.cells.size(); idx++) {
            long ck = p.cells.getLong(idx);
            large.add(ck);
            sharedSpeckle.markLarge((int) (ck >> 32), (int) ck);
        }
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
    private boolean water(Holder<Biome> b) { return (index.flags(b) & F_OCEAN) != 0; }
    /** Biomes no speckle may be or turn into: rivers, mushroom islands, caves (they follow their own layers). Beaches and
     * stony shores may be speckles inside land (a dry beach in a jungle 42 blocks from water, a beach under swamp water). */
    private boolean kept(Holder<Biome> b) { return (index.flags(b) & F_KEPT) != 0; }
    private boolean lowland(Holder<Biome> b) { return (index.flags(b) & F_LOWLAND) != 0; }
    private boolean wooded(Holder<Biome> b) { return (index.flags(b) & F_WOODED) != 0; }
    /** Whether the column lies in a clearing (see CLEARING_CELLS). */
    private boolean clearing(int qx, int qz) {
        if (!boundGround()) return false;
        long k = cell(qx, qz);
        if (clearings.containsKey(k)) return clearings.get(k);
        if (!lowland(surfaceBiome(qx, qz))) return false;
        Patch p = patch(qx, qz, this::lowland, CLEARING_CELLS);
        boolean verdict = !p.larger && !p.around.isEmpty();
        if (verdict) for (Holder<Biome> h : p.around) if (!wooded(h)) { verdict = false; break; }
        if (clearings.size() > 8192) clearings.clear();
        for (long c : p.cells) clearings.put(c, verdict && !p.larger);
        return verdict;
    }

    /** The source's beach biome (the motu of an atoll), or null. */
    private Holder<Biome> beach() { return index.beach; }
    /** Whether a volcano reaches (x, z): only there can an ocean biome of the source be island land. */
    public boolean mayBeIsland(int x, int z) { return landforms.oceanIsland(x, z); }

    /** The biome of quart cell (qx, qy, qz) over island ground at height ground, or the given one. A closed bowl below
     * the sea (sea free) reads as land, not as a shore. */
    public Holder<Biome> on(Holder<Biome> biome, int qx, int qy, int qz, double ground, boolean seaFree) {
        // A beach inside a closed bowl is no shore either (a beach patch on the inner wall of a dry caldera).
        int bf = index.flags(biome);
        boolean sea = (bf & F_OCEAN) != 0 || seaFree && (bf & F_BEACH) != 0;
        if (!sea) return biome;
        int x = (qx << 2) + 2, z = (qz << 2) + 2;
        // The islands of the coast forms (CoastForms.island): a skerry and a karst tower in the sea are land of the climate
        // round them (not a shore: the rock of a skerry is its own cover), the motu of an atoll a coral-sand beach.
        var forms = landforms.coastForms();
        // The island form once per column (every cell of the column asked it before the memo: audit of aed8b0a2 K16).
        int fslot = (qx & 3) | (qz & 3) << 2;
        long fkey = (long) qx << 32 ^ (qz & 0xffffffffL);
        if (islandKey[fslot] != fkey) { islandKey[fslot] = fkey; islandForm[fslot] = forms == null ? dev.freshgenerator.core.CoastForms.NONE : forms.island(x, z); }
        int form = islandForm[fslot];
        if (form == dev.freshgenerator.core.CoastForms.MOTU) { Holder<Biome> b = beach(); return b == null ? biome : b; }
        if (form == dev.freshgenerator.core.CoastForms.NONE && !(seaFree || landforms.oceanIsland(x, z))) return biome;
        // An island of the coast forms: one land biome per column, read at its ground (a climate sample for every cell of
        // every skerry cost 4 ms a chunk in an archipelago, bench of 04.12).
        int slot = (qx & 3) | (qz & 3) << 2;
        long key = (long) qx << 32 ^ (qz & 0xffffffffL);
        if (form != dev.freshgenerator.core.CoastForms.NONE && formKey[slot] == key && formFrom[slot] == biome) return formTo[slot];
        if (form != dev.freshgenerator.core.CoastForms.NONE) qy = (int) Math.floor(ground) >> 2;
        if (climate == null) climate = state.createClimateSampler(SamplerContext.builder().enableCaches().build());
        Climate.TargetPoint t = climate.sample(qx, qy, qz);
        long c = Math.max(t.continentalness(), !seaFree && ground < 66 && form == dev.freshgenerator.core.CoastForms.NONE ? COAST : INLAND);
        Holder<Biome> land = source.getNoiseBiome(new Climate.TargetPoint(t.temperature(), t.humidity(), c, t.erosion(), t.depth(), t.weirdness()));
        Holder<Biome> result = land.is(BiomeTags.IS_OCEAN) || seaFree && land.is(BiomeTags.IS_BEACH) ? biome : land;
        if (form != dev.freshgenerator.core.CoastForms.NONE) { formKey[slot] = key; formFrom[slot] = biome; formTo[slot] = result; }
        return result;
    }
    private final long[] formKey = new long[16], islandKey = new long[16];
    private final int[] islandForm = new int[16];
    @SuppressWarnings("unchecked")
    private final Holder<Biome>[] formFrom = new Holder[16], formTo = new Holder[16];
    { java.util.Arrays.fill(formKey, Long.MIN_VALUE); java.util.Arrays.fill(islandKey, Long.MIN_VALUE); }

    /** Whether a biome search for wanted may find a land biome of the mod: it then reads the land layer where the source
     * gives a biome the rules may replace (LandBiomeRules.replaceable). */
    public boolean wantsLand(java.util.function.Predicate<Holder<Biome>> wanted) {
        for (Holder<Biome> h : source.possibleBiomes()) {
            // Biomes the layer gives in place of the source's: the warm forest band and the corrections of the native table.
            String id = index.id(h);
            // The snowy biomes too: the snow line takes them where no snow lies (LandBiomeRules.snowLine).
            if ((id.equals("minecraft:forest") || id.equals("minecraft:sparse_jungle") || id.equals("minecraft:windswept_hills")
                    || (index.flags(h) & F_SNOWY) != 0) && wanted.test(h)) return true;
        }
        if (zoneT == null) return false;
        for (Holder<Biome> h : land) if (h != null && wanted.test(h)) return true;
        return false;
    }
    /** Whether the land layer may replace a source biome (a land biome not kept by the rules; ocean: only over islands). */
    public boolean mayReplace(Holder<Biome> biome, int x, int z) {
        int bf = index.flags(biome);
        if ((bf & F_WARM_BAND) != 0) return true;
        if (zoneT == null) return false;
        if ((bf & F_OCEAN) != 0) return landforms.oceanIsland(x, z);
        return (bf & F_REPLACEABLE) != 0;
    }

    /** The land biome of the mod at quart cell (qx, qy, qz) over ground before the rivers, or the given one
     * (LandBiomeRules: volcanic fields, cold steppe, semi-desert, arid highlands, paramo, cloud forest).
     * Memoized per (qx, qz, biome, ground, shallow): rules/snowLine depend on qy only via y >= ground - DEPTH, so
     * ~108 vertical cells of one column compute the rules at most twice (shallow and deep) instead of 108 times. */
    public Holder<Biome> land(Holder<Biome> biome, int qx, int qy, int qz, double ground) {
        boolean shallow = (qy << 2) + 2 >= ground - dev.freshgenerator.core.LandBiomeRules.DEPTH;
        int slot = ((qx & 3) | (qz & 3) << 2) | (shallow ? 16 : 0);
        long key = (long) qx << 32 ^ (qz & 0xffffffffL);
        if (landKey[slot] == key && landFrom[slot] == biome && landGround[slot] == ground) return landTo[slot];
        Holder<Biome> r = snowLine(rules(biome, qx, qy, qz, ground), qx, qy, qz, ground);
        landKey[slot] = key; landFrom[slot] = biome; landGround[slot] = ground; landTo[slot] = r;
        return r;
    }
    private final long[] landKey = new long[32];
    private final double[] landGround = new double[32];
    @SuppressWarnings("unchecked")
    private final Holder<Biome>[] landFrom = new Holder[32], landTo = new Holder[32];
    { java.util.Arrays.fill(landKey, Long.MIN_VALUE); }

    /** Snowy biomes only where snow lies (LandBiomeRules.snowLine), after every other rule (the meadow of the frozen column
     * becomes snowy plains there): the snow line at the column's ground, read once per column. */
    private Holder<Biome> snowLine(Holder<Biome> biome, int qx, int qy, int qz, double ground) {
        if (snow == null || (qy << 2) + 2 < ground - dev.freshgenerator.core.LandBiomeRules.DEPTH) return biome;
        if ((index.flags(biome) & F_SNOWY) == 0) return biome;
        String id = index.id(biome);
        int slot = (qx & 3) | (qz & 3) << 2;
        long key = (long) qx << 32 ^ (qz & 0xffffffffL);
        int snowY = (int) Math.floor(Math.max(ground, 62)) + 1;
        if (snowKey[slot] != key) {
            snowKey[slot] = key;
            int sx = (qx << 2) + 2, sz = (qz << 2) + 2;
            snowT[slot] = snow.temperature(sx, sz);
            snowYSlot[slot] = snowY;
            // Over water the snow line at its surface, not at the floor: the middle of a sea-level lake 25-55 deep read the
            // snow line at its bed and left a blot of tundra in a lake of taiga (audits of c3dd6c0b, seed 4417733 X620 Z4410).
            snowCold[slot] = dev.freshgenerator.core.SnowLine.cold(snowT[slot], sx, snowY, sz);
        } else if (snowYSlot[slot] != snowY) {
            snowYSlot[slot] = snowY;
            snowCold[slot] = dev.freshgenerator.core.SnowLine.cold(snowT[slot], (qx << 2) + 2, snowY, (qz << 2) + 2);
        }
        String to = dev.freshgenerator.core.LandBiomeRules.snowLine(id, ground, snowCold[slot], snowT[slot]);
        if (to == null) return biome;
        Holder<Biome> h = byId(to);
        return h == null ? biome : h;
    }
    private final long[] snowKey = new long[16];
    private final int[] snowYSlot = new int[16];
    private final boolean[] snowCold = new boolean[16];
    private final double[] snowT = new double[16];
    { java.util.Arrays.fill(snowKey, Long.MIN_VALUE); }
    /** A biome of the source by id (the source's own holders), or null. */
    private Holder<Biome> byId(String id) { return index.byId.get(id); }
    /** The land rules of a cell (LandBiomeRules), before the snow line. */
    private Holder<Biome> rules(Holder<Biome> biome, int qx, int qy, int qz, double ground) {
        int slot = (qx & 3) | (qz & 3) << 2;
        long key = (long) qx << 32 ^ (qz & 0xffffffffL);
        int x = (qx << 2) + 2, z = (qz << 2) + 2;
        boolean onTower = false;
        if (zoneT != null && (qy << 2) + 2 >= ground - dev.freshgenerator.core.LandBiomeRules.DEPTH) {
            if (slotKey[slot] != key) {
                slotKey[slot] = key; slotGround[slot] = ground; slotClimate[slot] = false;
                slotFixFrom[slot] = null; slotFixTo[slot] = null;
                slotTowerFrom[slot] = null; slotTowerTo[slot] = null;
                // The edge of a volcanic field follows a dithered weight, not the circle of its threshold.
                slotV[slot] = landforms.volcanicGround(x, z) - dev.freshgenerator.core.LandBiomeRules.ditherV(x, z);
                // A karst tower is a rock on the plain, not a mountain: the rules of height read the plain under it (a spot of
                // cloud forest stood on every tower top over Y112, audit of aed8b0a2).
                var forms = landforms.coastForms();
                slotRise[slot] = forms == null ? 0 : forms.towerRise(x, z);
            } else if (slotGround[slot] != ground) {
                // Ground-dependent sub-caches invalidate when CoastBiomes.shoreBiome (base) and fromColumn (carved) share a slot.
                slotGround[slot] = ground;
                slotFixFrom[slot] = null; slotFixTo[slot] = null;
                slotTowerFrom[slot] = null; slotTowerTo[slot] = null;
                slotWetKey[slot] = Long.MIN_VALUE;
            }
            // Tall karst towers cool the native lookup temperature and capped tropical towers with plains/forest (iter51,
            // seed 5630996342356151296 X370 Z560): undo the tower's own altitude cooling before the forest band and rules.
            if (slotRise[slot] >= 4 && (index.flags(biome) & F_REPLACEABLE) != 0) {
                onTower = true;
                if (slotTowerFrom[slot] != biome) {
                    slotTowerFrom[slot] = biome;
                    slotTowerTo[slot] = towerBaseBiome(biome, qx, qz, x, z, ground, slotRise[slot]);
                }
                biome = slotTowerTo[slot];
            }
        }
        // The warm edge of the temperate forests (WarmForestBand), in the whole column: under the oak forest of the band the
        // cells kept their jungle and /locate jungle pointed at Y20 under it (subagent audit of 2a4fb38a). Skip on karst
        // towers (whose climate sample still carries tower cooling and only form in tropical zones >= 0.24).
        if (!onTower) biome = band(biome, qx, qz, ground);
        if (zoneT == null || (qy << 2) + 2 < ground - dev.freshgenerator.core.LandBiomeRules.DEPTH) return biome;
        int bf = index.flags(biome);
        if ((bf & F_REPLACEABLE) == 0) return biome;
        String id = index.id(biome);
        boolean ocean = (bf & F_OCEAN) != 0;
        // The zone climate only for a source some climate rule acts on (a volcano needs it too: cold zones keep their snow).
        if (!slotClimate[slot] && ((bf & F_CLIMATE) != 0 || slotV[slot] >= dev.freshgenerator.core.LandBiomeRules.VOLCANIC_MIN)) {
            slotT[slot] = zoneT.sample(x, z) + dev.freshgenerator.core.LandBiomeRules.ditherT(x, z);
            slotM[slot] = moisture.sample(x, z) + dev.freshgenerator.core.LandBiomeRules.ditherM(x, z);
            slotH[slot] = dev.freshgenerator.core.LandBiomeRules.ditherH(x, z);
            slotClimate[slot] = true;
        }
        if (!slotClimate[slot]) return biome;
        // Corrections of the native table (LandBiomeRules.correct); the corrected biome then meets the land rules.
        if ((bf & F_CORRECTED) != 0) {
            if (slotFixFrom[slot] != biome) {
                slotFixFrom[slot] = biome;
                slotFixTo[slot] = correction(biome, id, qx, qz, x, z, ground, slotT[slot]);
            }
            Holder<Biome> fixed = slotFixTo[slot];
            if (fixed != biome) {
                biome = fixed;
                bf = index.flags(biome);
                if ((bf & F_REPLACEABLE) == 0) return biome;
                id = index.id(biome);
                ocean = (bf & F_OCEAN) != 0;
            }
        }
        // Mires (boreal peatlands) and fen (lagg collar round swamps and mires): share one lazy erosion + slope read.
        boolean mayMire = (bf & F_BOREAL) != 0 && slotT[slot] < dev.freshgenerator.core.LandBiomeRules.MIRE_T1
                && slotT[slot] >= dev.freshgenerator.core.LandBiomeRules.MIRE_LAND_T0 && slotM[slot] >= dev.freshgenerator.core.LandBiomeRules.MIRE_M
                && ground >= 63 && ground < dev.freshgenerator.core.LandBiomeRules.MIRE_TOP;
        boolean mayFen = (bf & F_FEN) != 0 && ground >= 63 && ground <= dev.freshgenerator.core.LandBiomeRules.FEN_MAX_GROUND
                && slotM[slot] > dev.freshgenerator.core.LandBiomeRules.FEN_M
                && slotT[slot] >= dev.freshgenerator.core.LandBiomeRules.MIRE_LAND_T0 && slotT[slot] < .20;
        if ((mayMire || mayFen) && boundGround()) {
            if (slotWetKey[slot] != key) {
                slotWetKey[slot] = key;
                if (climate == null) climate = state.createClimateSampler(SamplerContext.builder().enableCaches().build());
                slotWetErosion[slot] = Climate.unquantizeCoord(climate.sample(qx, Math.floorDiv((int) Math.floor(ground), 4), qz).erosion());
                double gx = (speckleGround.at(x + 8, z) - speckleGround.at(x - 8, z)) / 16, gz = (speckleGround.at(x, z + 8) - speckleGround.at(x, z - 8)) / 16;
                slotWetSlope[slot] = Math.hypot(gx, gz);
            }
            if (mayMire && dev.freshgenerator.core.LandBiomeRules.mire(id, slotT[slot], slotM[slot], ground, slotWetErosion[slot], slotWetSlope[slot])) {
                Holder<Biome> h = land[MIRE_INDEX];
                if (h != null) return h;
            }
            if (mayFen && dev.freshgenerator.core.LandBiomeRules.fen(id, slotT[slot], slotM[slot], ground, slotWetErosion[slot], slotWetSlope[slot])) {
                Holder<Biome> h = land[FEN_INDEX];
                if (h != null) return h;
            }
        }
        double plainGround = ground - slotRise[slot];
        String kind = dev.freshgenerator.core.LandBiomeRules.classify(id, ocean, (qy << 2) + 2, plainGround, plainGround + slotH[slot], slotT[slot], slotM[slot], slotV[slot]);
        if (kind == null) return biome;
        // A clearing in a forest keeps its grassland: no steppe, semi-desert or dry woodland patch inside closed trees.
        if ((kind.equals(dev.freshgenerator.core.LandBiomeRules.COLD_STEPPE) || kind.equals(dev.freshgenerator.core.LandBiomeRules.SEMI_DESERT)
                || (kind.equals(dev.freshgenerator.core.LandBiomeRules.DRY_WOODLAND) && (bf & F_LOWLAND) != 0))
                && clearing(qx, qz)) return biome;
        int idx = dev.freshgenerator.core.LandBiomeRules.BIOMES.indexOf(kind);
        // A native biome (LandBiomeRules.highCold) or one of the mod's.
        Holder<Biome> h = idx < 0 ? byId(kind) : land[idx];
        return h == null ? biome : h;
    }
    /** Re-reads the source biome on a tall karst tower with the altitude cooling and highland moisture cap of the tower
     * itself removed (iter51, seed 5630996342356151296 X340 Z546: belt_moisture clamped ph to 0.090 on tower tops). */
    private Holder<Biome> towerBaseBiome(Holder<Biome> biome, int qx, int qz, int x, int z, double ground, double rise) {
        double plain = ground - rise;
        double zt = zoneT.sample(x, z);
        double delta = dev.freshgenerator.core.SnowLine.effective(zt, plain)
                - dev.freshgenerator.core.SnowLine.effective(zt, ground);
        boolean uncapM = plain < 116 && ground >= 112 && moisture != null;
        if (delta <= 1e-4 && !uncapM) return biome;
        if (climate == null) climate = state.createClimateSampler(SamplerContext.builder().enableCaches().build());
        // Sample at surface height (ground) with depth = 0L so tall towers (rise >= 50) never read underground cave depth
        // or switch belt_depth into raw deep fields, and reject F_KEPT (caves) along with water/shores (iter51 code audit).
        Climate.TargetPoint p = climate.sample(qx, Math.floorDiv((int) Math.floor(ground), 4), qz);
        long raised = Climate.quantizeCoord((float) (Climate.unquantizeCoord(p.temperature()) + delta));
        long hum = p.humidity();
        if (uncapM) {
            double ph = Climate.unquantizeCoord(hum);
            double rm = moisture.sample(x, z);
            if (rm > ph) hum = Climate.quantizeCoord((float) rm);
        }
        Holder<Biome> h = source.getNoiseBiome(new Climate.TargetPoint(raised, hum, p.continentalness(), p.erosion(), 0L, p.weirdness()));
        return (index.flags(h) & (F_OCEAN | F_RIVER | F_BEACH | F_KEPT)) != 0 ? biome : h;
    }
    private static final int MIRE_INDEX = dev.freshgenerator.core.LandBiomeRules.BIOMES.indexOf(dev.freshgenerator.core.LandBiomeRules.MIRE);
    private static final int FEN_INDEX = dev.freshgenerator.core.LandBiomeRules.BIOMES.indexOf(dev.freshgenerator.core.LandBiomeRules.FEN);
    private static final int SALT_FLAT_INDEX = dev.freshgenerator.core.LandBiomeRules.BIOMES.indexOf(dev.freshgenerator.core.LandBiomeRules.SALT_FLAT);
    @SuppressWarnings("unchecked")
    private final Holder<Biome>[] slotFixFrom = new Holder[16], slotFixTo = new Holder[16],
            slotTowerFrom = new Holder[16], slotTowerTo = new Holder[16];
    private final double[] slotRise = new double[16], slotH = new double[16], slotGround = new double[16];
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
        Holder<Biome> h = byId(fix);
        return h == null ? biome : h;
    }

    private final long[] slotWetKey = new long[16];
    private final double[] slotWetErosion = new double[16], slotWetSlope = new double[16];
    { java.util.Arrays.fill(slotWetKey, Long.MIN_VALUE); }
    private final long[] bandKey = new long[16];
    @SuppressWarnings("unchecked")
    private final Holder<Biome>[] bandFrom = new Holder[16], bandTo = new Holder[16];
    { java.util.Arrays.fill(bandKey, Long.MIN_VALUE); }
    /** The source biome of a column with the warm forest band applied (read at the ground, once per column and source biome). */
    public Holder<Biome> band(Holder<Biome> biome, int qx, int qz, double ground) {
        if ((index.flags(biome) & F_WARM_BAND) == 0) return biome;
        int slot = (qx & 3) | (qz & 3) << 2;
        long key = (long) qx << 32 ^ (qz & 0xffffffffL);
        if (bandKey[slot] != key || bandFrom[slot] != biome) {
            bandKey[slot] = key; bandFrom[slot] = biome;
            if (climate == null) climate = state.createClimateSampler(SamplerContext.builder().enableCaches().build());
            bandTo[slot] = WarmForestBand.of(source).apply(source, biome, climate.sample(qx, ((int) Math.floor(ground)) >> 2, qz), (qx << 2) + 2, (qz << 2) + 2);
        }
        return bandTo[slot];
    }

    /** The salt flat over the floor of a dry basin (HydroField.Column.playa) in a cell near that floor, or the given one.
     * Restricted to dry/open host biomes so a playa straddling into forest or jungle keeps its host biome (iter51). */
    public Holder<Biome> saltFlat(Holder<Biome> biome, int qy, double ground, int playa) {
        if (playa == dev.freshgenerator.core.hydro.HydroModel.NO_WATER) return biome;
        Holder<Biome> h = land[SALT_FLAT_INDEX];
        if (h == null || (index.flags(biome) & F_SALT_HOST) == 0) return biome;
        int y = (qy << 2) + 2;
        return y >= ground - dev.freshgenerator.core.LandBiomeRules.DEPTH ? h : biome;
    }
}
