package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import net.minecraft.world.level.biome.BiomeSource;

/** River biomes from real channels: rivers of 5+ blocks get river, or frozen_river where the surrounding biome is
 * cold at the water's height, in the quart cells around their water surface. Lakes keep the surrounding biome (they
 * freeze or not with it); small streams belong to the land they cross. Code audit 25.11 Fable K-08: at 7+ blocks the
 * river biome covered 3% of the wet channels (4.85 km of 173.6 km on 144 km2, 0.26 km in the cold), and no search found
 * a frozen river - a biome of the Adventuring Time advancement. */
public final class HydroBiomes {
    public static final double RIVER_WIDTH = 5;
    /** Incision (blocks) from which a valley floor reads the biome of the original ground height. */
    public static final double INCISION = 8;
    private HydroBiomes() { }

    /** Whether a biome predicate accepts river or frozen_river (a search for them needs the drainage overlay). */
    public static boolean wantsRiver(BiomeSource source, java.util.function.Predicate<Holder<Biome>> wanted) {
        for (Holder<Biome> h : source.possibleBiomes()) {
            String id = h.unwrapKey().map(k -> k.identifier().toString()).orElse("");
            if ((id.equals("minecraft:river") || id.equals("minecraft:frozen_river")) && wanted.test(h)) return true;
        }
        return false;
    }

    /** Whether a biome predicate accepts every biome of the source (a point lookup such as Distant Horizons'
     * {@code DhRoughSurfaceGenerator.getBiomeAtBlockPos}, not a targeted {@code /locate biome}). Stops at the first
     * rejected biome for every real search. */
    public static boolean isAnyBiome(BiomeSource source, java.util.function.Predicate<Holder<Biome>> wanted) {
        boolean any = false;
        for (Holder<Biome> h : source.possibleBiomes()) {
            any = true;
            if (!wanted.test(h)) return false;
        }
        return any;
    }

    /** Lightweight per-thread memo for single-point biome lookups (e.g. Distant Horizons' rough surface generator
     * calling {@code findClosestBiome3d(pos, 1, 1, 1, any, state, level)} millions of times from worker threads):
     * returns the exact stored surface biome (islands, coasts, mod land biomes, snow line, and rivers where the tile is
     * already built) without spawning a 2048-block prefetch storm, smearing rivers 24 blocks wide, or reallocating the
     * biome layers per column. Weakly bound to the world's RandomState so closed worlds are never retained. */
    private static final class PointMemo {
        final java.lang.ref.WeakReference<net.minecraft.world.level.levelgen.RandomState> state;
        final java.lang.ref.WeakReference<BiomeSource> source;
        final HydroField field;
        final dev.freshgenerator.landform.LandformDensity.World landforms;
        final Holder<Biome>[] rivers;
        final dev.freshgenerator.landform.IslandBiomes islands;
        final CoastBiomes coast;
        final dev.freshgenerator.underground.CaveBiomes caves;
        final HydroField.Column column = new HydroField.Column();
        PointMemo(net.minecraft.world.level.levelgen.RandomState state, BiomeSource source, HydroField field,
                  dev.freshgenerator.landform.LandformDensity.World landforms, Holder<Biome>[] rivers,
                  dev.freshgenerator.landform.IslandBiomes islands, CoastBiomes coast,
                  dev.freshgenerator.underground.CaveBiomes caves) {
            this.state = new java.lang.ref.WeakReference<>(state);
            this.source = new java.lang.ref.WeakReference<>(source);
            this.field = field; this.landforms = landforms; this.rivers = rivers;
            this.islands = islands; this.coast = coast; this.caves = caves;
        }
        boolean matches(net.minecraft.world.level.levelgen.RandomState s, BiomeSource b, HydroField f) {
            return state.get() == s && source.get() == b && field == f;
        }
        Holder<Biome> at(NoiseBiomeResolver original, int qx, int qy, int qz) {
            int bx = (qx << 2) + 2, bz = (qz << 2) + 2;
            if (readable(field, bx, bz)) {
                field.column(bx, bz, column);
                Holder<Biome> b = fromColumn(original, column, qx, qy, qz, rivers, Integer.MAX_VALUE, islands, coast);
                if (caves != null) {
                    b = caves.on(b, original, (x2, y2, z2) -> fromColumn(original, column, x2, y2, z2, null, Integer.MAX_VALUE, islands, coast), qx, qy, qz);
                }
                return b;
            }
            double base = field.model().terrain().at(bx, bz);
            boolean seaFree = landforms != null && landforms.seaFree(bx, bz);
            Holder<Biome> b = landAbove(original, qx, qy, qz, base, seaFree, islands, coast);
            if (caves != null) {
                b = caves.on(b, original, (x2, y2, z2) -> landAbove(original, x2, y2, z2, base, seaFree, islands, coast), qx, qy, qz);
            }
            return b;
        }
    }
    private static final java.util.concurrent.ConcurrentHashMap<Thread, PointMemo> POINT_MEMOS = new java.util.concurrent.ConcurrentHashMap<>();

    /** Drops cached per-thread point-lookup memos when a server stops so closed worlds are never retained. */
    public static void clearPointMemos() { POINT_MEMOS.clear(); lastRivers = null; }

    /** Fast stored-biome resolver for a point query ({@code findClosestBiome3d} with tiny radius and accept-all
     * predicate). Thread-safe via per-thread weakly-bound memo cleared on server stop; returns {@code original} when the
     * source has no river. */
    public static NoiseBiomeResolver pointLookup(NoiseBiomeResolver original, net.minecraft.world.level.levelgen.RandomState state,
                                            BiomeSource source, HydroField field,
                                            dev.freshgenerator.landform.LandformDensity.World landforms,
                                            net.minecraft.world.level.levelgen.NoiseGeneratorSettings settings) {
        Thread self = Thread.currentThread();
        PointMemo memo = POINT_MEMOS.get(self);
        if (memo == null || !memo.matches(state, source, field)) {
            Holder<Biome>[] rivers = rivers(source);
            if (rivers == null) return original;
            dev.freshgenerator.underground.CaveBiomes caves = settings != null
                    ? dev.freshgenerator.underground.CaveBiomes.of(state, settings, source, field, true)
                    : dev.freshgenerator.underground.CaveBiomes.ofBound(state, source, field);
            memo = new PointMemo(state, source, field, landforms, rivers,
                    dev.freshgenerator.landform.IslandBiomes.of(state, landforms, source, settings),
                    CoastBiomes.of(state, null, source, field, true), caves);
            if (POINT_MEMOS.size() > 4) POINT_MEMOS.keySet().removeIf(t -> !t.isAlive());
            POINT_MEMOS.put(self, memo);
        }
        PointMemo active = memo;
        return (qx, qy, qz) -> active.at(original, qx, qy, qz);
    }

    /** The resolver a chunk fills its biomes from, with the land biomes of volcanic islands, the coast biomes that follow
     * the real coast and the cave biomes of the place (each null: none; docs/underworld-ocean-1.0.md). maxQy is the chunk's
     * top quart cell: the native resolver of a chunk reads a climate buffer of the chunk's own height without a bounds
     * check (26.3 DensityVolume.indexUnchecked), so a valley floor's biome read from above the world top took the bottom
     * of the neighbouring buffer column (deep_dark at Y251-270 in the gorges of icy peaks) or, in the chunk's last column,
     * ran past the buffer: the biome step failed and the area never generated (audits 25.11 Opus N-1/KO-01, OpenAI: seed
     * 161803398 X-3605 Z-4377). */
    /** Per-chunk resolver: caches the 16 (qx, qz) drainage columns of a chunk (instead of reading field.column
     * ~108 times per column) and reuses the layered resolver passed to CaveBiomes without per-cell lambda allocation. */
    private static final class ChunkResolver implements NoiseBiomeResolver {
        private final NoiseBiomeResolver original;
        private final HydroField field;
        private final Holder<Biome>[] rivers;
        private final int maxQy;
        private final dev.freshgenerator.landform.IslandBiomes islands;
        private final CoastBiomes coast;
        private final dev.freshgenerator.underground.CaveBiomes caves;
        private final long[] colKey = new long[16];
        private final HydroField.Column[] cols = new HydroField.Column[16];
        private HydroField.Column activeCol;
        private final NoiseBiomeResolver layered;
        ChunkResolver(NoiseBiomeResolver original, HydroField field, Holder<Biome>[] rivers, int maxQy,
                      dev.freshgenerator.landform.IslandBiomes islands, CoastBiomes coast,
                      dev.freshgenerator.underground.CaveBiomes caves) {
            this.original = original; this.field = field; this.rivers = rivers; this.maxQy = maxQy;
            this.islands = islands; this.coast = coast; this.caves = caves;
            java.util.Arrays.fill(colKey, Long.MIN_VALUE);
            for (int i = 0; i < 16; i++) cols[i] = new HydroField.Column();
            this.layered = (x2, y2, z2) -> fromColumn(original, activeCol, x2, y2, z2, null, maxQy, islands, coast);
        }
        @Override public Holder<Biome> getNoiseBiome(int qx, int qy, int qz) {
            int slot = (qx & 3) | ((qz & 3) << 2);
            long k = ((long) qx << 32) | (qz & 0xffffffffL);
            HydroField.Column c = cols[slot];
            if (colKey[slot] != k) {
                colKey[slot] = k;
                field.column((qx << 2) + 2, (qz << 2) + 2, c);
            }
            Holder<Biome> b = fromColumn(original, c, qx, qy, qz, rivers, maxQy, islands, coast);
            if (caves == null) return b;
            activeCol = c;
            return caves.on(b, original, layered, qx, qy, qz);
        }
    }

    public static NoiseBiomeResolver wrap(NoiseBiomeResolver original, HydroField field, BiomeSource source, int maxQy,
                                     dev.freshgenerator.landform.IslandBiomes islands, CoastBiomes coast,
                                     dev.freshgenerator.underground.CaveBiomes caves) {
        Holder<Biome>[] rivers = rivers(source);
        if (rivers == null) return original;
        if (source instanceof net.minecraft.world.level.biome.MultiNoiseBiomeSource)
            original = ChunkClimateBuffer.wrap(original);
        return new ChunkResolver(original, field, rivers, maxQy, islands, coast, caves);
    }

    /** The level's fallback resolver for unloaded chunks: the river and valley biomes the chunk will store (with the
     * islands, coasts and cave biomes) where the drainage model of the column is already built, the source biome
     * elsewhere - a lookup never builds the model (an explorer map makes 16 384 lookups over unexplored land). Audits
     * 25.11 K4, OpenAI code 1, Opus KO-06: a river column read as beach before its chunk loaded (seed 42 X2970 Z2486).
     * Built means readable: with the tiles of its four neighbours and off the deep sea floor (code review 01.12). */
    static NoiseBiomeResolver wrapReady(NoiseBiomeResolver original, HydroField field, Holder<Biome>[] rivers, int maxQy,
                                   dev.freshgenerator.landform.IslandBiomes islands, CoastBiomes coast,
                                   dev.freshgenerator.underground.CaveBiomes caves,
                                   dev.freshgenerator.landform.LandformDensity.World forms) {
        if (rivers == null) return original;
        HydroField.Column c = new HydroField.Column();
        return (qx, qy, qz) -> {
            if (readable(field, (qx << 2) + 2, (qz << 2) + 2, forms))
                return stored(original, field, c, qx, qy, qz, rivers, maxQy, islands, coast, caves);
            int x = (qx << 2) + 2, z = (qz << 2) + 2;
            if (forms != null && field.ready(x, z) && forms.seaFree(x, z)) {
                // A rift floor can lie below the deep-ocean threshold. Resolve
                // its dry land label from prepared data instead of treating it
                // as an unexplored seabed. The ready-only coast cannot explore.
                double baseY = field.model().terrain().at(x,z);
                Holder<Biome> land = landAbove(original, qx, qy, qz, baseY, true, islands, coast);
                return caves == null ? land : caves.on(land, original, (a,b,d) ->
                        landAbove(original, a, b, d, baseY, true, islands, coast), qx, qy, qz);
            }
            Holder<Biome> base = original.getNoiseBiome(qx, qy, qz);
            // A prepared inland pocket may sit below the safe floor for field.column().
            // Recover only its already settled biome, without exploring any drainage tile.
            if (islands != null && field.ready(x, z)) {
                Holder<Biome> pocket = islands.knownPocket(base, qx, qz);
                if (pocket != null) base = pocket;
            }
            // The unprepared or submarine drainage column cannot be sampled on the
            // server thread. READY caves have their own guarded ground fallback.
            // Retain the deep rock layer even below the sea, without generating tiles.
            return caves != null && qy < 0 ? caves.on(base, original, qx, qy, qz) : base;
        };
    }

    /** Whether field.column(x, z) reads only what is built: the query tile of the column is built from the current model
     * (HydroField.ready), so are those of its four neighbours (the containment of a dry column reads them, and across a
     * tile border they lie in the next tile), and none of the five lies on a sea floor deep enough for the submarine
     * canyons and guyots (the sea floor of such a column builds them, HydroModel.seaFloor). The readers on the server
     * thread - the fallback resolver, the biome search, the cave layer and its places there - read the drainage model only
     * where this holds (AGENTS.md: no model on the server thread; the tile of the point alone was checked before and the
     * neighbour's tile or the canyons were built there, code review 01.12). */
    public static boolean readable(HydroField field, int x, int z) {
        return readable(field, x, z, null);
    }

    private static boolean readable(HydroField field, int x, int z,
                                    dev.freshgenerator.landform.LandformDensity.World forms) {
        if (!field.ready(x, z)) return false;
        int tx = Math.floorMod(x, HydroField.QUERY), tz = Math.floorMod(z, HydroField.QUERY);
        if (tx == 0 && !field.ready(x - 1, z) || tx == HydroField.QUERY - 1 && !field.ready(x + 1, z)
                || tz == 0 && !field.ready(x, z - 1) || tz == HydroField.QUERY - 1 && !field.ready(x, z + 1)) return false;
        dev.freshgenerator.core.hydro.BaseTerrain ground = field.model().terrain();
        double deep = HydroModel.SEA_LEVEL - dev.freshgenerator.core.hydro.SeaCanyons.FADE_NONE;
        // HydroField.raw never queries submarine terrain inside a closed bowl
        // or a rift. All five cells must meet that condition independently.
        // Using only the pre-incision height there mislabels the valley walls.
        return dryOrShallow(ground, forms, deep, x, z)
                && dryOrShallow(ground, forms, deep, x + 1, z) && dryOrShallow(ground, forms, deep, x - 1, z)
                && dryOrShallow(ground, forms, deep, x, z + 1) && dryOrShallow(ground, forms, deep, x, z - 1);
    }

    private static boolean dryOrShallow(dev.freshgenerator.core.hydro.BaseTerrain ground,
                                        dev.freshgenerator.landform.LandformDensity.World forms,
                                        double deep, int x, int z) {
        return ground.at(x, z) >= deep || forms != null && forms.seaFree(x, z);
    }

    /** The stored biome of a quart cell without the river layer and the incision of the valleys: the source biome with the
     * land of volcanic islands and the coasts that follow the real coast, over the ground before the rivers base (seaFree:
     * the sea fill is off there, a closed bowl). The land over the caves the cave layer reads (CaveBiomes): the same in the
     * chunk, the fallback resolver, the biome search and the structure checks, which read no drainage model (code review
     * 01.12). */
    public static Holder<Biome> landAbove(NoiseBiomeResolver original, int qx, int qy, int qz, double base, boolean seaFree,
                                          dev.freshgenerator.landform.IslandBiomes islands, CoastBiomes coast) {
        Holder<Biome> b = original.getNoiseBiome(qx, qy, qz);
        if (islands != null) b = islands.resolve(b, qx, qy, qz, base, base, seaFree, coast);
        else if (coast != null) {
            coast.rules(null);
            b = coast.on(b, qx, qy, qz, base);
        }
        return coast == null || seaFree ? b : coast.dryEdge(b, qx, qy, qz);
    }

    /** {river, frozen_river (or river)} of a source, or null when it has no river (cached per BiomeSource). */
    private static final java.util.Map<BiomeSource, Holder<Biome>[]> RIVERS = new java.util.WeakHashMap<>();
    private record LastRivers(BiomeSource source, Holder<Biome>[] rivers) { }
    private static volatile LastRivers lastRivers;
    @SuppressWarnings("unchecked")
    private static final Holder<Biome>[] NO_RIVERS = new Holder[0];
    @SuppressWarnings("unchecked")
    static Holder<Biome>[] rivers(BiomeSource source) {
        LastRivers lr = lastRivers;
        if (lr != null && lr.source == source) return lr.rivers == NO_RIVERS ? null : lr.rivers;
        synchronized (RIVERS) {
            Holder<Biome>[] cached = RIVERS.get(source);
            if (cached != null) {
                lastRivers = new LastRivers(source, cached);
                return cached == NO_RIVERS ? null : cached;
            }
        }
        Holder<Biome> river = null, frozen = null;
        for (Holder<Biome> h : source.possibleBiomes()) {
            String id = h.unwrapKey().map(k -> k.identifier().toString()).orElse("");
            if (id.equals("minecraft:river")) river = h;
            else if (id.equals("minecraft:frozen_river")) frozen = h;
        }
        Holder<Biome>[] res = river == null ? NO_RIVERS : new Holder[]{river, frozen != null ? frozen : river};
        synchronized (RIVERS) { RIVERS.put(source, res); }
        lastRivers = new LastRivers(source, res);
        return res == NO_RIVERS ? null : res;
    }

    /** The biome a chunk stores at a quart cell: the source biome (shifted by the incision of deep valleys) or the
     * river biome over the water of a wide river, with the cave layer (null: none). */
    private static Holder<Biome> stored(NoiseBiomeResolver original, HydroField field, HydroField.Column c, int qx, int qy, int qz, Holder<Biome>[] rivers, int maxQy,
                                        dev.freshgenerator.landform.IslandBiomes islands, CoastBiomes coast,
                                        dev.freshgenerator.underground.CaveBiomes caves) {
        field.column((qx << 2) + 2, (qz << 2) + 2, c);
        Holder<Biome> b = fromColumn(original, c, qx, qy, qz, rivers, maxQy, islands, coast);
        if (caves == null) return b;
        // The land above as the chunk stores it without its rivers (islands, coasts: landAbove), the same column c, read at
        // once by the cave layer - as the structure checks read it, which know no river (code review 01.12).
        return caves.on(b, original, (x2, y2, z2) -> fromColumn(original, c, x2, y2, z2, null, maxQy, islands, coast), qx, qy, qz);
    }

    /** The stored biome of a quart cell for a known drainage column (package-private for the tests; rivers null: without
     * the river layer). */
    static Holder<Biome> fromColumn(NoiseBiomeResolver original, HydroField.Column c, int qx, int qy, int qz, Holder<Biome>[] rivers, int maxQy) {
        return fromColumn(original, c, qx, qy, qz, rivers, maxQy, null, null);
    }
    static Holder<Biome> fromColumn(NoiseBiomeResolver original, HydroField.Column c, int qx, int qy, int qz, Holder<Biome>[] rivers, int maxQy,
                                    dev.freshgenerator.landform.IslandBiomes islands, CoastBiomes coast) {
        // Biome depth and the deep climate count from the ground before the rivers: the floor and walls of a deep
        // valley would read as underground (another climate, cave biomes). They take the biome of the height
        // the original ground had there, shifted by the incision (audit 22.11 B-3), never above the top cell of the
        // world (everything shifted past it is open air over the original ground: the top cell reads the same).
        double cut = c.base - c.terrain;
        int y = (qy << 2) + 2;
        Holder<Biome> base = cut >= INCISION && y >= c.terrain - 24 && y <= c.base
                ? original.getNoiseBiome(qx, Math.min(qy + (int) Math.round(cut / 4), Math.max(qy, maxQy)), qz) : original.getNoiseBiome(qx, qy, qz);
        if (islands != null) {
            base = islands.resolve(base, qx, qy, qz, c.base, Math.min(c.base, c.terrain), c.seaFree, coast);
            base = islands.saltFlat(base, qy, c.base, c.playa);
        } else if (coast != null) {
            coast.rules(null);
            base = coast.on(base, qx, qy, qz, c.base);
        }
        if (coast != null && !c.seaFree && c.kind == HydroField.NONE)
            base = coast.dryEdge(base, qx, qy, qz);
        // Without rivers (null): the land without the river layer (the cave layer reads the land above so, landAbove).
        if (rivers == null || (c.kind != HydroField.RIVER && c.kind != HydroField.POOL) || !c.wet() || c.width < RIVER_WIDTH) return base;
        // The river ends at the coast: where the ground before the river lies below the sea, the last reach runs on
        // to its lattice node in the sea - a straight strip of river biome over the sea floor (seed 42 X2900
        // Z2482, audit 23.11).
        if (c.base < HydroModel.SEA_LEVEL) return base;
        if (y < c.water - 16 || y > c.water + 8) return base;
        return riverFor(base, rivers, (qx << 2) + 2, c.water, (qz << 2) + 2, islands == null ? null : islands.snow());
    }
    /** River or frozen river where the water freezes: by the snow line of the world at the water surface (SnowCover, user
     * request 05.12 - the same rule as the ice on it); without the zone climate by the surrounding biome's own
     * temperature - a river at Y160 in windswept hills or above Y208 in taiga stayed a river among frozen water and snow
     * (code audit 25.11 K6). */
    private static Holder<Biome> riverFor(Holder<Biome> base, Holder<Biome>[] rivers, int x, int water, int z,
                                          dev.freshgenerator.climate.SnowCover.ServerField snow) {
        boolean frozen = snow != null ? snow.cold(x, water, z) : !base.value().warmEnoughToRain(new BlockPos(x, water, z), (int) HydroModel.SEA_LEVEL);
        return frozen ? rivers[1] : rivers[0];
    }

    /** One biome search (/locate biome) in the current world: a resolver for BiomeSource.findClosestBiome3d and the
     * correction of its result (BiomeSourceRiverMixin). Audit 24.11 T-3 and code audit 24.11 K-2, K-3, G1, G3:
     * <ul><li>a river search counts a wide river (7+ blocks) at the probe column or within NEAR blocks of it at any
     * height - the stored river biome is a band around the water (-16..+8) and the probes stand 64 blocks apart in
     * height, so from Y72-110 the search saw no river at all (a frozen river 1901 blocks away was found from Y70 and
     * Y133, not from Y100);</li>
     * <li>a found river is reported at the river column itself, at its water level, not at the dry probe up to 24 blocks
     * away;</li>
     * <li>the drainage model answers within RADIUS blocks of the search origin, beyond it the source alone: a fixed area
     * instead of a 15 s clock, so the answer no longer depends on the machine (a failed river search once held the
     * server thread for 55 s);</li>
     * <li>any other search checks the stored biome only where the source matches (snowy_taiga at distance 0 on a frozen
     * river), within the same radius.</li></ul>
     * The model of the rings ahead is computed on a shared pool of threads while the search runs (prefetch). */
    public static final class Search implements NoiseBiomeResolver {
        private final NoiseBiomeResolver original;
        private final HydroField field;
        private final Holder<Biome>[] rivers;
        private final java.util.function.Predicate<Holder<Biome>> wanted;
        private final boolean riverSearch, onlyRivers;
        private final Holder<Biome> unwanted;
        private final int ox, oz;
        private final HydroField.Column c = new HydroField.Column();
        private final java.util.HashMap<Long, int[]> hits = new java.util.HashMap<>();
        /** Land biomes of volcanic islands, as the chunks store them (null: none). */
        private dev.freshgenerator.landform.IslandBiomes islands;
        /** Coast biomes as the chunks store them (null: none), and whether the search accepts a beach (a stony shore of
         * the source may be a beach in the chunks). */
        private CoastBiomes coast;
        private boolean wantsBeach;
        /** Cave biomes of the place (null: none) and whether the search wants one of them. */
        private dev.freshgenerator.underground.CaveBiomes caves;
        private boolean wantsCave;
        /** Places to stand in the cave biomes (null: none), found once per cell column: the last column's (NO_SPOT where none). */
        private dev.freshgenerator.underground.CaveSpot spots;
        private long spotKey;
        private int[] spotLast;
        private static final int[] NO_SPOT = new int[0];
        /** Whether the search also wants a biome of the land (not a cave biome) - a tag of both kinds. */
        private boolean wantsLand;
        /** Whether the search wants a land biome of the mod (IslandBiomes.wantsLand): the source never gives one. */
        private boolean wantsModLand;
        /** Places checked against the blocks of the world so far, and the most a search checks. */
        private int refines;
        static final int REFINES = 12;
        private boolean onlyIce;
        private int searchRadius;

        /** The place to stand in column (qx, qz), once per column: the search reads the heights of a column one after
         * another (NO_SPOT where there is none). */
        private int[] spot(int qx, int qz) {
            long k = key(qx, qz);
            if (k == spotKey && spotLast != null) return spotLast;
            int[] spot = onlyIce && refines >= REFINES - 2 ? null : spots.find(qx, qz, wanted);
            // Made exact by the blocks there (the lakes, the plants): a place under water is none, the search goes on. Each
            // look generates the chunk there (as the teleport would), so a search makes REFINES of them at most.
            if (spot != null && level != null && refines++ < REFINES) {
                BlockPos at = dev.freshgenerator.underground.CaveSpot.refine(level, spot, wanted);
                if (at != null && onlyIce) {
                    long dx = (long)at.getX() - ox, dz = (long)at.getZ() - oz;
                    if (dx * dx + dz * dz > (long)searchRadius * searchRadius) at = null;
                }
                spot = at == null ? null : new int[]{at.getX(), at.getY(), at.getZ()};
            }
            spotKey = k; spotLast = spot == null ? NO_SPOT : spot;
            return spotLast;
        }
        /** The drainage column of the last cell column the land was read for (CaveSpot). */
        private final HydroField.Column landColumn = new HydroField.Column();
        private int landQx = Integer.MIN_VALUE, landQz = Integer.MIN_VALUE;

        /** The stored biome of a cell without the cave layer, as the chunk fills it (fromColumn: rivers, islands, coasts). The
         * drainage model is read only where it is built (readable): elsewhere the column stands without its rivers (the
         * ground before them, its sea fill by the landforms), so a search builds no model on the server thread for the
         * places to stand. */
        Holder<Biome> land(int qx, int qy, int qz) {
            return fromColumn(original, landColumn(qx, qz), qx, qy, qz, rivers, Integer.MAX_VALUE, islands, coast);
        }
        /** The same without the river layer: the land over the caves the cave layer reads, as the chunk reads it. */
        Holder<Biome> landAbove(int qx, int qy, int qz) {
            return fromColumn(original, landColumn(qx, qz), qx, qy, qz, null, Integer.MAX_VALUE, islands, coast);
        }
        private HydroField.Column landColumn(int qx, int qz) {
            if (qx != landQx || qz != landQz) {
                landQx = qx; landQz = qz;
                int x = (qx << 2) + 2, z = (qz << 2) + 2;
                if (readable(field, x, z)) field.column(x, z, landColumn);
                else {
                    HydroField.Column bare = new HydroField.Column();
                    landColumn.base = landColumn.terrain = field.model().terrain().at(x, z);
                    landColumn.water = bare.water; landColumn.kind = bare.kind; landColumn.width = 0;
                    // No salt flat where the model is not read: the reused column kept the playa of the last built one and
                    // a search answered a salt flat (and a cave search read the land over it) one column off (audit 27bd45ad
                    // CODE-R27-PLAYA).
                    landColumn.playa = bare.playa;
                    landColumn.seaFree = landforms != null && landforms.seaFree(x, z);
                }
            }
            return landColumn;
        }
        /** The landforms of the world (the sea fill of a column the model does not answer for), or null. */
        private dev.freshgenerator.landform.LandformDensity.World landforms;
        private volatile boolean done;
        private boolean prefetching;

        Search(NoiseBiomeResolver original, HydroField field, BiomeSource source, java.util.function.Predicate<Holder<Biome>> wanted, Holder<Biome>[] rivers, int ox, int oz) {
            this.original = original; this.field = field; this.rivers = rivers; this.wanted = wanted; this.ox = ox; this.oz = oz;
            riverSearch = wantsRiver(source, wanted);
            unwanted = source.possibleBiomes().stream().filter(h -> !wanted.test(h)).findFirst().orElse(null);
            onlyRivers = riverSearch && unwanted != null && source.possibleBiomes().stream().filter(wanted)
                    .allMatch(h -> h.equals(rivers[0]) || h.equals(rivers[1]));
        }

        private net.minecraft.world.level.biome.BiomeManager projected;
        private dev.freshgenerator.landform.IslandBiomes exactIslands;
        private CoastBiomes exactCoast;
        private int originY;

        /** Vanilla searches on quart candidates, but stores the zoomed block
         * palette. Validate a possible hit before accepting it, so the spiral
         * continues rather than reporting a different biome at the boundary. */
        @Override public Holder<Biome> getNoiseBiome(int qx, int qy, int qz) {
            Holder<Biome> proposed = candidate(qx, qy, qz);
            if (level == null || projected == null || unwanted == null || !wanted.test(proposed)) return proposed;
            long k = key(qx, qz);
            int[] moved = hits.remove(k);
            int x = moved != null ? moved[0] : qx == QuartPos.fromBlock(ox) ? ox : (qx << 2) + 2;
            int y = moved != null ? moved[1] : qy == QuartPos.fromBlock(originY) ? originY : (qy << 2) + 2;
            int z = moved != null ? moved[2] : qz == QuartPos.fromBlock(oz) ? oz : (qz << 2) + 2;
            if (moved == null) {
                x = Math.clamp(x, ox - searchRadius, ox + searchRadius);
                z = Math.clamp(z, oz - searchRadius, oz + searchRadius);
                y = Math.clamp(y, level.getMinY() + 1, level.getMaxY());
            }
            Holder<Biome> actual;
            BlockPos p = new BlockPos(x, y, z);
            if (level instanceof net.minecraft.server.level.ServerLevel server
                    && server.getServer().isSameThread() && server.hasChunkAt(p))
                actual = server.getBiome(p);
            else actual = projected.getBiome(x, y, z);
            if (!wanted.test(actual)) return unwanted;
            hits.put(k, new int[]{x,y,z});
            return actual;
        }

        private Holder<Biome> projectedQuart(int qx, int qy, int qz) {
            // The broad search deliberately uses known coasts only. A shortlisted
            // hit in a basin also needs the shore vote for its actual land biome.
            // This resolves shoreline geometry, never a new drainage tile or chunk.
            HydroField.Column col = landColumn(qx, qz);
            Holder<Biome> b = fromColumn(original, col, qx, qy, qz, rivers, Integer.MAX_VALUE, exactIslands, exactCoast);
            return caves == null ? b : caves.on(b, original, (x, y, z) ->
                    fromColumn(original, col, x, y, z, null, Integer.MAX_VALUE, exactIslands, exactCoast), qx, qy, qz);
        }

        private Holder<Biome> candidate(int qx, int qy, int qz) {
            int bx = (qx << 2) + 2, bz = (qz << 2) + 2;
            boolean near = (long) (bx - ox) * (bx - ox) + (long) (bz - oz) * (bz - oz) <= (long) RADIUS * RADIUS;
            if (!riverSearch) {
                // A search for cave biomes alone needs no biome of the source at the heights it probes: the place to stand
                // answers for the column (below).
                if (wantsCave && spots != null && !wantsLand) {
                    int[] spot = spot(qx, qz);
                    if (spot.length == 0) return unwanted;
                    hits.put(key(qx, qz), spot);
                    return onlyIce ? level.getBiome(new BlockPos(spot[0], spot[1], spot[2])) : spots.biomeAt(spot[0], spot[1], spot[2]);
                }
                Holder<Biome> base = original.getNoiseBiome(qx, qy, qz);
                // An ocean biome of the source over a volcano may be island land in the chunks: the stored biome answers
                // (code audits 27.11 Opus KO-06, OpenAI K-02: /locate found frozen_ocean where the chunks hold snowy_taiga).
                boolean island = islands != null && near && base.is(net.minecraft.tags.BiomeTags.IS_OCEAN) && islands.mayBeIsland(bx, bz);
                // The coast biomes the chunks store (code review 29.11 #5): /locate beach pointed at the beach ring of an
                // inland pond, which the chunks fill with the land round it, and missed the beaches of flat stony shores.
                boolean shore = coast != null && near && wantsBeach && CoastBiomes.stony(base);
                // A land biome of the mod (LandBiomeRules): the source gives its native neighbour. Near the origin the stored
                // biome answers (the salt flats need the drainage model), beyond it the pure rules over the ground before the
                // rivers (no model is built for them).
                // So does a forest of the warm forest band (WarmForestBand): a search for jungle or birch forest that finds the
                // source's biome there reads the band too, and is not sent under an oak forest.
                boolean banded = islands != null && dev.freshgenerator.landform.WarmForestBand.concerns(base.unwrapKey().map(k -> k.identifier().toString()).orElse(""));
                boolean modLand = (wantsModLand || banded) && islands.mayReplace(base, bx, bz);
                if ((!near || !readable(field, bx, bz)) && (modLand || islands != null && wanted.test(base) && !wantsCave)) {
                    // Use an existing tile for salt flats and river overrides, never build a far tile for a land search.
                    base = land(qx, qy, qz);
                    if (!wantsCave || wanted.test(base)) return base;
                }
                // A cave biome is an answer only with a place to stand in it (user 30.11: "locate put me into a wall"): the
                // first probe of a column looks for one at any height (CaveSpot) and the result moves there (finish). A
                // surface biome the search also wants answers as before.
                // At any distance: the places build no drainage model - CaveSpot reads the land, the cave layer and the
                // density of the world without it where it is not built (HydrologyDensity.readBuiltOnly; the density read
                // the carved ground through the model and built it at every distance, code review 01.12) - lush caves
                // 2.8 km from the spawn of seed 13579 were past the radius (audit 30.11).
                if (wantsCave && spots != null) {
                    if (wanted.test(base) && !caves.isCave(base) || island || shore || modLand) {
                        // Beyond the radius the source answers for the land, as before.
                        if (!near) return base;
                        Holder<Biome> s = !readable(field, bx, bz) ? land(qx, qy, qz) : stored(original, field, c, qx, qy, qz, rivers, Integer.MAX_VALUE, islands, coast, caves);
                        if (wanted.test(s) && !caves.isCave(s)) return s;
                    }
                    int[] spot = spot(qx, qz);
                    if (spot.length == 0) return unwanted != null ? unwanted : base;
                    hits.put(key(qx, qz), spot);
                    return spots.biomeAt(spot[0], spot[1], spot[2]);
                }
                if (near && (wanted.test(base) || island || shore || modLand)) return !readable(field, bx, bz) ? land(qx, qy, qz) : stored(original, field, c, qx, qy, qz, rivers, Integer.MAX_VALUE, islands, coast, caves);
                // The cave biomes of the place (docs/underworld-ocean-1.0.md): a search for them reads the cave layer over
                // the source, from the ground before the rivers (no drainage model needed).
                // Beyond the radius a cave biome of the source is no answer: the chunks store the layer's cave biomes, and
                // the raw ones pointed where none is (code review 30.11) - the search goes on or finds nothing.
                if (wantsCave) return near ? caves.on(base, original, qx, qy, qz) : caves.isCave(base) && wanted.test(base) && unwanted != null ? unwanted : base;
                return base;
            }
            if (!near) return onlyRivers ? unwanted : original.getNoiseBiome(qx, qy, qz);
            if (!prefetching) { prefetching = true; prefetch(field, ox, oz, this); }
            field.column(bx, bz, c);
            int[] river = null;
            if ((c.kind == HydroField.RIVER || c.kind == HydroField.POOL) && c.wet() && c.width >= RIVER_WIDTH && c.base >= HydroModel.SEA_LEVEL)
                river = new int[]{bx, c.water, bz};
            else {
                double[] n = field.wideRiverNear(bx, bz, NEAR, RIVER_WIDTH);
                if (n != null) river = new int[]{(int) n[0], (int) n[2], (int) n[1]};
            }
            if (river != null) {
                Holder<Biome> r = riverFor(original.getNoiseBiome(QuartPos.fromBlock(river[0]), QuartPos.fromBlock(river[1]), QuartPos.fromBlock(river[2])),
                        rivers, river[0], river[1], river[2], islands == null ? null : islands.snow());
                if (wanted.test(r)) { hits.put(key(qx, qz), river); return r; }
            }
            // Island land counts here too: a search for "forest or river" passed the forest of a volcanic island by and
            // answered the ocean of the source (audit 28.11 P-02: seed -869037079925913110 X11004 Z2977, windswept_forest).
            return onlyRivers ? unwanted : stored(original, field, c, qx, qy, qz, rivers, Integer.MAX_VALUE, islands, coast, caves);
        }

        /** Release a failed/nested search without attempting to locate in a partially unloaded world. */
        public void cancel() { done = true; }

        /** The search result with a river hit moved onto the river itself; ends the prefetch of this search. */
        public com.mojang.datafixers.util.Pair<BlockPos, Holder<Biome>> finish(com.mojang.datafixers.util.Pair<BlockPos, Holder<Biome>> result) {
            done = true;
            if (result == null && onlyIce && level instanceof net.minecraft.server.level.ServerLevel server && server.getServer().isSameThread()) {
                BlockPos floor = spots.iceHallSpot(server, ox, oz, searchRadius, wanted, REFINES - refines);
                if (floor == null) return null;
                Holder<Biome> actual = server.getBiome(floor);
                return wanted.test(actual) ? com.mojang.datafixers.util.Pair.of(floor, actual) : null;
            }
            if (result == null) return null;
            BlockPos at = result.getFirst();
            int[] hit = hits.get(key(QuartPos.fromBlock(at.getX()), QuartPos.fromBlock(at.getZ())));
            return hit == null ? result : com.mojang.datafixers.util.Pair.of(new BlockPos(hit[0], hit[1], hit[2]), result.getSecond());
        }
        /** The level searched (for the blocks of a place to stand). */
        private net.minecraft.world.level.LevelReader level;
        public void level(net.minecraft.world.level.LevelReader level, int radius) {
            this.level = level;
            this.searchRadius = radius;
            if (onlyIce && level instanceof net.minecraft.server.level.ServerLevel server && server.getServer().isSameThread())
                spots.reserveHallSearch();
            else onlyIce = false;
        }
        private static long key(int qx, int qz) { return ((long) qx << 32) | (qz & 0xffffffffL); }
    }

    /** The search resolver of a findClosestBiome3d call from origin (the source resolver when the source has no river),
     * with the land biomes of volcanic islands, the coast biomes that follow the real coast and the cave biomes of the
     * place (each null: none), and the noise of the world (state, settings: null for none), so that a cave biome is
     * answered with a place to stand in it (CaveSpot). */
    public static NoiseBiomeResolver search(NoiseBiomeResolver original, HydroField field, BiomeSource source, java.util.function.Predicate<Holder<Biome>> wanted, BlockPos origin,
                                       dev.freshgenerator.landform.IslandBiomes islands, CoastBiomes coast,
                                       dev.freshgenerator.underground.CaveBiomes caves,
                                       net.minecraft.world.level.levelgen.RandomState state, net.minecraft.world.level.levelgen.NoiseGeneratorSettings settings) {
        Holder<Biome>[] rivers = rivers(source);
        if (rivers == null) return original;
        Search s = new Search(original, field, source, wanted, rivers, origin.getX(), origin.getZ());
        s.islands = islands;
        s.wantsModLand = islands != null && islands.wantsLand(wanted);
        s.coast = coast;
        s.wantsBeach = coast != null && source.possibleBiomes().stream().anyMatch(h -> h.is(net.minecraft.tags.BiomeTags.IS_BEACH) && wanted.test(h));
        s.caves = caves;
        s.wantsCave = caves != null && caves.places(wanted);
        if (state != null) {
            s.landforms = dev.freshgenerator.landform.LandformDensity.boundWorld(state);
            if (s.landforms == null && settings != null) s.landforms = dev.freshgenerator.landform.LandformDensity.world(state, settings);
            s.originY = origin.getY();
            s.exactIslands = islands == null ? null : dev.freshgenerator.landform.IslandBiomes.of(state, s.landforms, source, settings);
            s.exactCoast = coast == null ? null : CoastBiomes.of(state, settings, source, field);
            s.projected = new net.minecraft.world.level.biome.BiomeManager(s::projectedQuart,
                    net.minecraft.world.level.biome.BiomeManager.obfuscateSeed(state.seed()));
        }
        if (s.wantsCave && state != null) s.spots = dev.freshgenerator.underground.CaveSpot.of(state, settings, field, caves, original, s::land, s::landAbove);
        s.wantsLand = !s.wantsCave || s.unwanted == null || source.possibleBiomes().stream().anyMatch(h -> wanted.test(h) && !caves.isCave(h));
        s.onlyIce = s.spots != null && !s.wantsLand && source.possibleBiomes().stream().filter(wanted)
                .allMatch(h -> h.is(dev.freshgenerator.underground.CaveBiomes.UPPER_ICE_CAVES) || h.is(dev.freshgenerator.underground.CaveBiomes.ICE_CAVES));
        return s;
    }

    /** Builds the query tiles of the drainage model ring by ring around the search origin, up to RADIUS, on a shared
     * pool of daemon threads (all cores but two), until the search ends. Failures are logged. The pool runs at the normal
     * priority: the search on the server thread waits for a tile a pool thread is building (HydroField.buildOnce), and at
     * the lowest priority a pool thread starved behind the generation threads of a busy machine while the server thread
     * waited for it (an inversion of priorities: on Windows a starved thread is boosted only after about 4 s, code review
     * 01.12). The pool works only while a river search runs. */
    private static void prefetch(HydroField field, int x, int z, Search search) {
        int q = HydroField.QUERY, r = RADIUS / q + 1, cx = Math.floorDiv(x, q), cz = Math.floorDiv(z, q);
        java.util.ArrayList<int[]> tiles = new java.util.ArrayList<>();
        for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) if (dx * dx + dz * dz <= r * r) tiles.add(new int[]{cx + dx, cz + dz});
        tiles.sort(java.util.Comparator.comparingInt(t -> (t[0] - cx) * (t[0] - cx) + (t[1] - cz) * (t[1] - cz)));
        // A few workers take the tiles from one cursor and stop when the search ends: one task per tile filled the unbounded
        // queue of the pool with thousands of tasks that each held the search (its level, its field) until a worker
        // took it out, long after the search had ended (audit 03.12, CODE-03).
        java.util.concurrent.atomic.AtomicInteger next = new java.util.concurrent.atomic.AtomicInteger();
        for (int w = 0; w < Math.min(WORKERS, tiles.size()); w++) PREFETCH.execute(() -> {
            HydroField.Column col = new HydroField.Column();
            for (int i; !search.done && (i = next.getAndIncrement()) < tiles.size(); ) {
                int[] tile = tiles.get(i);
                try { field.column(tile[0] * q + q / 2, tile[1] * q + q / 2, col); }
                catch (RuntimeException e) { LOG.warn("FreshGenerator river search: model prefetch failed at tile {},{}", tile[0], tile[1], e); }
            }
        });
    }
    private static final int WORKERS = Math.max(1, Runtime.getRuntime().availableProcessors() - 2);
    private static final java.util.concurrent.ExecutorService PREFETCH = java.util.concurrent.Executors.newFixedThreadPool(
            WORKERS, runnable -> {
                Thread t = new Thread(runnable, "FreshGenerator river search");
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY);
                return t;
            });
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("FreshGenerator");
    /** Radius (blocks) around the search origin in which the drainage model answers; probe radius of a river search
     * (half the probe diagonal of 32 blocks). */
    static final int RADIUS = 2048;
    static final double NEAR = 24;
}
