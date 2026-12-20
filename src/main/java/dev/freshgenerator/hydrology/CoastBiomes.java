package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.hydro.BaseTerrain;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroModel;
import net.minecraft.core.Holder;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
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
    public static final double BEACH_TOP = 78;
    /** A beach touches the water: sea-level water within BEACH_REACH blocks of the column (the ground before the rivers under
     * the sea). The native beach band lay 40-66 blocks inland behind a strip of tundra that met the sea itself (audit of
     * ef0fbd02, seed 2026120477 X1330 Z-3100: a beach 110 x 25 in the land); SeaReach only told "no water within 64-96". */
    static final double BEACH_REACH = 36;
    private static final double WATER = 62.5;
    private static final long NEAR_INLAND = Climate.quantizeCoord(-0.10f);
    private static final long INLAND = Climate.quantizeCoord(0.05f), SOFT_EROSION = Climate.quantizeCoord(-0.2f);
    /** Erosion and weirdness of plain lowland (the middle rows of the table, outside the river band and the peaks). */
    private static final long PLAIN_EROSION = Climate.quantizeCoord(0.25f), PLAIN_WEIRDNESS = Climate.quantizeCoord(0.15f);
    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    private final MultiNoiseBiomeSource source;
    private final RandomState state;
    private final SeaReach sea;
    private final BaseTerrain terrain;
    private final HydroField field;
    private Climate.Sampler climate;
    /** Per quart column of the chunk (the biome of a column is filled cell by cell, up to a hundred cells): the open-sea
     * answer (1 sea / 0 pocket), the flat-lowland answer (-1 unknown) and the replacement biomes, each computed once.
     * The replacement is read at the surface (depth 0): coast biomes are surface biomes, and a climate sample per cell
     * made the first build half again slower on a coast with pockets. */
    private final long[] keys = new long[16];
    private final byte[] open = new byte[16], flat = new byte[16], shore = new byte[16], stonyNear = new byte[16], finePocket = new byte[16];
    @SuppressWarnings("unchecked")
    private final Holder<Biome>[] land = new Holder[16], beach = new Holder[16];

    /** Only answers SeaReach already knows (the level's fallback resolver runs on the server thread). */
    private final boolean knownOnly;

    private CoastBiomes(MultiNoiseBiomeSource source, RandomState state, HydroField field, boolean knownOnly) {
        this.source = source; this.state = state; this.field = field; this.knownOnly = knownOnly;
        this.terrain = field.model().terrain();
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
        return new CoastBiomes(multi, state, field, knownOnly);
    }

    public boolean isKnownOnly() { return knownOnly; }

    /** Only these queries can have a different answer once the water or cliff has been explored. */
    public boolean provisional(Holder<Biome> b, double base) {
        return knownOnly && (base < WATER || coastal(b) || b.is(net.minecraft.world.level.biome.Biomes.MANGROVE_SWAMP));
    }

    static boolean coastal(Holder<Biome> b) {
        return b.is(BiomeTags.IS_OCEAN) || b.is(BiomeTags.IS_BEACH) || stony(b);
    }
    /** By registry key: the first build compared identifier strings and spent most of its biome-fill time making them. */
    private static final net.minecraft.resources.ResourceKey<Biome> STONY_SHORE = net.minecraft.resources.ResourceKey.create(
            net.minecraft.core.registries.Registries.BIOME, net.minecraft.resources.Identifier.withDefaultNamespace("stony_shore"));
    static boolean stony(Holder<Biome> b) { return b.is(STONY_SHORE); }

    /** The land rules of the mod the shore of a pocket is read through (the island layer of the same chunk fill, or null):
     * the pocket's water then takes the biome its land stores, and the rules leave it as it is (settled). */
    private dev.freshgenerator.landform.IslandBiomes rules;
    public void rules(dev.freshgenerator.landform.IslandBiomes islands) {
        if (this.rules != islands) { this.rules = islands; java.util.Arrays.fill(onKey, Long.MIN_VALUE); }
    }
    /** Whether the last answer of on() is the one biome of a pocket's water: final, no land rule reads it again (by the
     * climate of each column the rules cut a lake of tundra into tundra, cold steppe and a round blot of plains, audit of
     * 4970713a, seed 4417733 X624 Z4428). */
    private boolean settled;
    public boolean settled() { return settled; }

    /** Per-column result memo for on(): on() is independent of qy, so ~108 vertical cells of a column reuse one result. */
    private final long[] onKey = new long[16];
    private final double[] onBase = new double[16];
    private final boolean[] onSettled = new boolean[16];
    @SuppressWarnings("unchecked")
    private final Holder<Biome>[] onFrom = new Holder[16], onTo = new Holder[16];
    { java.util.Arrays.fill(onKey, Long.MIN_VALUE); }

    /** The biome of quart cell (qx, qy, qz) over ground before the rivers base, or the given one. */
    public Holder<Biome> on(Holder<Biome> biome, int qx, int qy, int qz, double base) {
        int cSlot = (qx & 3) | ((qz & 3) << 2);
        long cKey = ((long) qx << 32) | (qz & 0xffffffffL);
        if (onKey[cSlot] == cKey && onFrom[cSlot] == biome && onBase[cSlot] == base) {
            settled = onSettled[cSlot];
            return onTo[cSlot];
        }
        Holder<Biome> res = onCompute(biome, qx, qz, base);
        // An unknown sea verdict invalidates the inner slot. Keep its provisional answer out of
        // the vertical memo too, so this same resolver can pick up the first known answer.
        if (knownOnly && keys[cSlot] != cKey && coastal(biome)) return res;
        onKey[cSlot] = cKey; onFrom[cSlot] = biome; onBase[cSlot] = base; onTo[cSlot] = res; onSettled[cSlot] = settled;
        return res;
    }
    private Holder<Biome> onCompute(Holder<Biome> biome, int qx, int qz, double base) {
        settled = false;
        if (!coastal(biome)) return drowned(biome, qx, qz, base);
        int x = (qx << 2) + 2, z = (qz << 2) + 2, slot = slot(qx, qz, x, z);
        // A beach high over the sea is no beach: the climate of the coast band over ground a volcano, a crater rim or a
        // range raised (audit 03.12: sand on a dry volcano slope at Y146, a caldera at Y131, tuff under a beach biome at
        // Y99, the nearest water 245-395 blocks away). Stony shores keep their rock (cliffs).
        // Nor is a beach with no sea-level water within two cells (SeaReach.NO_WATER): sand far inland under a forest
        // (user screenshots 04.12, seed 3826903492542346437 X-1250 Z-262, the sea 150-250 blocks away).
        // So is a stony shore with no sea water near: the native coast band over the low shore of a lake of the drainage
        // model (seed 8675309 X2250 Z-2040, a lake at Y71 on ground Y65) left stony shore and its flat-lowland beach in a
        // jungle 400 blocks from the sea (subagent audit of 2a4fb38a).
        // A stony shore touches the water as a beach does, both by the distance to the water itself: "no water within two
        // cells" of SeaReach is decided per 32-block cell from the ground at the cell centres, and the stony shore it left
        // ended on the cell lines - straight borders up to 130 blocks long against the desert behind it, 90 blocks inland,
        // while a narrow inlet 44 blocks away was not seen at all (audit of d1251369 item 7, seed 2026120540 X-1344
        // Z-4060). The cell answer stays for the fallback resolver, which may not sample.
        boolean farBeach = false;
        if (pocket(slot, x, z, base) || knownOnly && open[slot] == SeaReach.NO_WATER && (biome.is(BiomeTags.IS_BEACH) || stony(biome))
                || base >= WATER && biome.is(BiomeTags.IS_OCEAN)
                || base > BEACH_TOP && biome.is(BiomeTags.IS_BEACH)
                || (farBeach = (biome.is(BiomeTags.IS_BEACH) || stony(biome)) && !knownOnly && !waterNear(slot, x, z, base, stony(biome)))) {
            if (land[slot] == null) {
                Climate.TargetPoint t = surface(qx, qz, base);
                // The land round it (the source's land biome most of its neighbours 12 blocks off have): reread from the
                // table alone it fell on the other side of a humidity border and left specks of forest in the coastal
                // tundra (seed 2026120477 X1474 Z-2986). The table only where no neighbour is land.
                // Water far from its shore (the middle of a pocket) reads the table with the erosion and weirdness of plain
                // land: those of the drowned floor chose a biome per cell, and a sea-level lake of 1 km (seed 4417733 X700
                // Z4450, 36-70 deep) lay under tundra, taiga, cold steppe and meadow in 4-block steps of water colour (audit
                // of d1251369 item 6). By the climate alone the water of one lake is one biome, as the land round it.
                // The water of a pocket is one biome, the land biome most of its shore has: by the climate alone (and by
                // the land on rings farther out) the middle of a sea-level lake of 1 km still lay under taiga, tundra, cold
                // steppe and forest in 4-block cells (audit of 4970713a, seed 4417733 X700 Z4450).
                boolean wet = base < WATER;
                Holder<Biome> l = wet && !knownOnly ? pocketBiome(slot, x, z) : null;
                landSettled[slot] = l != null;
                if (l == null) l = landAround(qx, qz, base);
                if (l == null) l = source.getNoiseBiome(new Climate.TargetPoint(t.temperature(), t.humidity(),
                        Math.max(t.continentalness(), farBeach ? NEAR_INLAND : INLAND), wet ? PLAIN_EROSION : t.erosion(), 0,
                        wet ? PLAIN_WEIRDNESS : t.weirdness()));
                // Dry ocean cells (e.g. sea islets/skerries at base >= WATER) must never fall back to ocean:
                // accept a shore/beach on dry coastal ground, or query plain inland climate if river/ocean was returned.
                if (!wet && biome.is(BiomeTags.IS_OCEAN) && (l.is(BiomeTags.IS_OCEAN) || l.is(BiomeTags.IS_RIVER))) {
                    l = source.getNoiseBiome(new Climate.TargetPoint(t.temperature(), t.humidity(),
                            INLAND, PLAIN_EROSION, 0, PLAIN_WEIRDNESS));
                }
                boolean dryOceanIslet = !wet && biome.is(BiomeTags.IS_OCEAN) && (l.is(BiomeTags.IS_BEACH) || stony(l));
                land[slot] = (coastal(l) && !dryOceanIslet) || l.is(BiomeTags.IS_RIVER) ? NONE : l;
            }
            if (land[slot] == NONE) return biome;
            settled = landSettled[slot];
            return land[slot];
        }
        // Shallow open sea water (base < WATER, already known not to be a pocket) stored as beach or stony_shore is sea,
        // not shore (audit of 4970713a Z5, seed 104729 X-1344 Z1408: 18 790 columns of 1-block-deep sea water at Y62 stored
        // as beach). Dry beaches (base >= WATER) stay beach.
        if (base < WATER && !knownOnly && !biome.is(BiomeTags.IS_OCEAN) && open[slot] == SeaReach.SEA) {
            return seaBiome(slot, qx, qz, base, biome);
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
    /** Ground this far under the sea that holds the sea's own water (SeaReach) is sea, whatever land biome the source gives:
     * the drowned glacial troughs of the fjords (core/Fjords, user request 04.12) kept the forest or taiga of the coast over
     * their water. Read again as the ocean of the place's climate (continentalness of the open sea). */
    static final double DROWNED = 57;
    /** Shallower ground under the sea's own water is sea too (audits of c3dd6c0b: a shallow bay 1-2 blocks deep that opens on
     * a cold ocean lay under mire and beach with 881 lily pads, seed 104729 X-1344 Z1408): down to DROWNED only the coarse
     * walk's sea that the fine walk does not cut off (a lake behind the shore keeps the land round it). */
    static final double DROWNED_OPEN = 61.8;
    private static final long OPEN_SEA = Climate.quantizeCoord(-0.45f);
    @SuppressWarnings("unchecked")
    private final Holder<Biome>[] drownedSea = new Holder[16];
    private Holder<Biome> drowned(Holder<Biome> biome, int qx, int qz, double base) {
        if (base >= WATER || biome.is(BiomeTags.IS_RIVER) || knownOnly) return biome;
        int x = (qx << 2) + 2, z = (qz << 2) + 2, slot = slot(qx, qz, x, z);
        if (open[slot] == SeaReach.NO_WATER) return biome;
        // The water of a pocket takes the pocket's one biome (pocketBiome) whatever land biome the source gives its cell.
        if (open[slot] == SeaReach.POCKET) {
            if (base >= DROWNED || !sea.fineSea(x, z)) return pocketOr(slot, x, z, biome);
        } else if (base >= DROWNED_OPEN) {
            return biome;
        } else if (base >= DROWNED) {
            // Mangroves stand in the shallow salt water of their coast: they stay.
            if (biome.is(net.minecraft.world.level.biome.Biomes.MANGROVE_SWAMP)) return biome;
            if (finePocket[slot] < 0) finePocket[slot] = (byte) (sea.finePocket(x, z) ? 1 : 0);
            if (finePocket[slot] == 1) return pocketOr(slot, x, z, biome);
        }
        return seaBiome(slot, qx, qz, base, biome);
    }
    /** The ocean biome of the column's climate (cached per quart column), or fallback if the table gives none. */
    private Holder<Biome> seaBiome(int slot, int qx, int qz, double base, Holder<Biome> fallback) {
        if (drownedSea[slot] == null) {
            Climate.TargetPoint t = surface(qx, qz, base);
            Holder<Biome> o = source.getNoiseBiome(new Climate.TargetPoint(t.temperature(), t.humidity(), OPEN_SEA, t.erosion(), 0, t.weirdness()));
            drownedSea[slot] = o.is(BiomeTags.IS_OCEAN) ? o : NONE;
        }
        return drownedSea[slot] == NONE ? fallback : drownedSea[slot];
    }
    /** Marker of "no replacement" in the per-column caches. */
    private static final Holder<Biome> NONE = Holder.direct(null);

    /** A wet quart centre can supply the biome of a dry block high on a cliff. Use the game's
     * seeded three-dimensional selection to find just the cells read on dry ground, at the feet
     * or one block above. Keep this outside the height-independent land and coast memos. */
    private ShoreProjection projection;
    Holder<Biome> dryEdge(Holder<Biome> biome, int qx, int qy, int qz) {
        if (knownOnly || qy < ((HydroModel.SEA_WATER - 2) >> 2) || !biome.is(BiomeTags.IS_OCEAN)) return biome;
        if (projection == null) projection = new ShoreProjection(state.seed(), field::terrainAt);
        ShoreProjection.Edge edge = projection.edge(terrain, qx, qz);
        if (!edge.layers.get(qy)) return biome;
        if (edge.land == null) {
            int ax = edge.x >> 2, az = edge.z >> 2;
            Climate.TargetPoint t = surface(ax, az, edge.height);
            Holder<Biome> b = source.getNoiseBiome(new Climate.TargetPoint(t.temperature(), t.humidity(),
                    t.continentalness(), t.erosion(), 0, t.weirdness()));
            if (b.is(BiomeTags.IS_OCEAN) || b.is(BiomeTags.IS_RIVER)) {
                // landAround deliberately excludes beaches. At the waterline that
                // fallback used to insert grass between dry sand and shallow sand.
                b = adjacentShore(ax, az, edge);
                if (b == null) b = landAround(ax, az, edge.height, QUARTS_AROUND);
                if (b == null) b = source.getNoiseBiome(new Climate.TargetPoint(t.temperature(), t.humidity(),
                        INLAND, PLAIN_EROSION, 0, PLAIN_WEIRDNESS));
            }
            edge.land = b.is(BiomeTags.IS_OCEAN) || b.is(BiomeTags.IS_RIVER) ? NONE : b;
        }
        return edge.land == NONE ? biome : edge.land;
    }

    private Holder<Biome> adjacentShore(int ax, int az, ShoreProjection.Edge edge) {
        if (edge.height > FLAT_TOP) return null;
        Holder<Biome> rock = null;
        for (int step = 1; step <= 2; step++) {
            for (int[] dir : DIRS) {
                int x = ax + step * dir[0], z = az + step * dir[1];
                double h = terrain.at((x << 2) + 2, (z << 2) + 2);
                if (h < WATER || h > FLAT_TOP) continue;
                Holder<Biome> b = source.getNoiseBiome(surface(x, z, h));
                if (b.is(BiomeTags.IS_BEACH)) return b;
                if (stony(b)) rock = b;
            }
            if (rock != null) return rock;
        }
        return null;
    }

    static final class ShoreProjection {
        @FunctionalInterface interface Height { double at(int x, int z); }
        static final class Edge {
            final java.util.BitSet layers = new java.util.BitSet();
            int qx, qz, x, z;
            double height;
            Holder<Biome> land;
        }
        private final Edge[] edges = new Edge[16];
        private final BiomeManager manager;
        private final Height finalSurface;
        private Edge active;

        ShoreProjection(long seed, Height finalSurface) {
            this.finalSurface = finalSurface;
            manager = new BiomeManager((qx, qy, qz) -> {
                if (qx == active.qx && qz == active.qz) active.layers.set(qy);
                return NONE;
            }, BiomeManager.obfuscateSeed(seed));
        }

        Edge edge(BaseTerrain terrain, int qx, int qz) {
            int slot = (qx & 3) | ((qz & 3) << 2);
            Edge e = edges[slot];
            if (e == null) edges[slot] = e = new Edge();
            else if (e.qx == qx && e.qz == qz) return e;
            e.qx = qx; e.qz = qz; e.layers.clear(); e.land = null;
            int cx = (qx << 2) + 2, cz = (qz << 2) + 2;
            // The possible footprint is [-4,+3] around the centre. Bound the bilinear field
            // by its grid corners first so open water needs no block or biome projection.
            if (!nearLand(terrain, cx, cz)) return e;
            active = e;
            int closest = Integer.MAX_VALUE;
            for (int z = cz - 4; z <= cz + 3; z++) for (int x = cx - 4; x <= cx + 3; x++) {
                // Grade low bluffs first. A dry lip can be several blocks lower
                // than its grid interpolation, enough to select another quart in Y.
                if (terrain.at(x, z) <= HydroModel.SEA_WATER) continue;
                double h = finalSurface.at(x, z);
                if (h <= HydroModel.SEA_WATER) continue;
                int top = (int) Math.ceil(h) - 1;
                for (int y = top; y <= top + 2; y++) manager.getBiome(x, y, z);
                // At a dry centre right at sea level, a surface sand patch can
                // expose the adjacent shallow block after biome assignment.
                // Protect both layers touching the lip, never a submerged centre.
                if (x == cx && z == cz && top == HydroModel.SEA_WATER) {
                    e.layers.set(top >> 2);
                    e.layers.set((top + 2) >> 2);
                }
                int d = (x - cx) * (x - cx) + (z - cz) * (z - cz);
                if (d < closest) {
                    closest = d; e.x = x; e.z = z; e.height = h;
                }
            }
            return e;
        }

        private static boolean nearLand(BaseTerrain terrain, int cx, int cz) {
            for (int z = cz - 6; z <= cz + 6; z += 4) for (int x = cx - 6; x <= cx + 6; x += 4)
                if (terrain.corner(x, z) > HydroModel.SEA_WATER) return true;
            return false;
        }
    }

    /** Points of a pocket's shore read for its biome. */
    static final int SHORE_SAMPLES = 32;
    @SuppressWarnings("unchecked")
    private final Holder<Biome>[] pocketWater = new Holder[16];
    private final boolean[] landSettled = new boolean[16];
    private Holder<Biome> pocketOr(int slot, int x, int z, Holder<Biome> biome) {
        Holder<Biome> p = pocketBiome(slot, x, z);
        if (p == null) return biome;
        settled = true;
        return p;
    }
    /** The one biome of the water of the pocket at (x, z): the land biome of the source most of the points of its shore have
     * (SeaReach.fineShore, ties: the first in their fixed order), kept per pocket for the world; null without one (the
     * water is the sea's, the anchor is unknown, or no point of the shore is land). Once per quart column. */
    @SuppressWarnings("unchecked")
    private Holder<Biome> pocketBiome(int slot, int x, int z) {
        Holder<Biome> p = pocketWater[slot];
        if (p == null) {
            long anchor = sea.fineAnchor(x, z);
            p = anchor == Long.MIN_VALUE ? NONE
                    : (Holder<Biome>) sea.kept(anchor, rules == null ? 0 : 1, a -> shoreBiome(sea.fineShore(a, SHORE_SAMPLES)));
            pocketWater[slot] = p;
        }
        return p == NONE ? null : p;
    }
    private Holder<Biome> shoreBiome(long[] points) {
        java.util.List<Holder<Biome>> seen = new java.util.ArrayList<>();
        java.util.List<Integer> count = new java.util.ArrayList<>();
        for (long q : points) {
            int px = (int) (q >> 32), pz = (int) q, qx = px >> 2, qz = pz >> 2;
            double ground = terrain.at(px, pz);
            Holder<Biome> b = source.getNoiseBiome(surface(qx, qz, ground));
            if (coastal(b) || b.is(BiomeTags.IS_RIVER)) continue;
            // The biome the land stores there (the land rules of the mod read at its ground).
            if (rules != null) b = rules.land(b, qx, (int) Math.floor(Math.max(ground, 62)) >> 2, qz, ground);
            if (coastal(b) || b.is(BiomeTags.IS_RIVER)) continue;
            int i = seen.indexOf(b);
            if (i < 0) { seen.add(b); count.add(1); } else count.set(i, count.get(i) + 1);
        }
        int best = -1;
        for (int i = 0; i < seen.size(); i++) if (best < 0 || count.get(i) > count.get(best)) best = i;
        return best < 0 ? NONE : seen.get(best);
    }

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
            flat[slot] = -1; shore[slot] = -1; stonyNear[slot] = -1; finePocket[slot] = -1;
            land[slot] = null; beach[slot] = null; drownedSea[slot] = null; pocketWater[slot] = null;
            // Not yet known: answered as the sea now, asked again next time - a cached "unknown" stayed the sea for good
            // after SeaReach had found the pocket (audit 03.12, CODE-02).
            if (k < 0) { keys[slot] = Long.MIN_VALUE; return slot; }
        }
        return slot;
    }
    boolean openSea(int x, int z) { return sea.open(x, z); }

    /** The land biome of the source most of the four neighbours QUARTS_AROUND quarts off have (ties: the first), or null
     * when none of them is land (ocean, beach, stony shore or river). */
    private static final int QUARTS_AROUND = 3;
    /** Rings farther out for water far from its shore (quarts): the middle of a sea-level lake 1 km across found no land 12
     * blocks off, read the table and kept a blot of another biome in the lake (audits of c3dd6c0b, seed 4417733 X620 Z4410). */
    private static final int[] FARTHER = {6, 12, 24, 48};
    private Holder<Biome> landAround(int qx, int qz, double base) {
        Holder<Biome> b = landAround(qx, qz, base, QUARTS_AROUND);
        if (b != null || base >= WATER) return b;
        for (int r : FARTHER) if ((b = landAround(qx, qz, base, r)) != null) return b;
        return null;
    }
    @SuppressWarnings("unchecked")
    private Holder<Biome> landAround(int qx, int qz, double base, int quarts) {
        Holder<Biome>[] seen = new Holder[4];
        int[] count = new int[4];
        int n = 0;
        for (int k = 0; k < 4; k++) {
            int ax = qx + DIRS[k][0] * quarts, az = qz + DIRS[k][1] * quarts;
            Climate.TargetPoint t = surface(ax, az, base);
            Holder<Biome> b = source.getNoiseBiome(t);
            if (coastal(b) || b.is(BiomeTags.IS_RIVER)) continue;
            int i = 0;
            while (i < n && seen[i] != b) i++;
            if (i == n) { seen[n++] = b; }
            count[i]++;
        }
        int best = -1;
        for (int i = 0; i < n; i++) if (best < 0 || count[i] > count[best]) best = i;
        return best < 0 ? null : seen[best];
    }

    /** Whether the column's sea-level water is a pocket cut off from the sea: SeaReach's answer, unless the fine walk finds
     * the sea through a narrow pass the coarse grid misses - the lagoon of an atoll, the sounds between skerries (coast
     * forms, 04.12): an ocean biome there read as land under the water. Not on the server thread (knownOnly). */
    private boolean pocket(int slot, int x, int z, double base) {
        if (open[slot] == SeaReach.POCKET) {
            if (knownOnly || base >= WATER) return true;
            if (finePocket[slot] < 0) finePocket[slot] = (byte) (sea.fineSea(x, z) ? 0 : 1);
            return finePocket[slot] == 1;
        }
        // Water of a cell the coarse walk gives to the sea may still be a lake behind the shore (seed 4417733 X562 Z1764,
        // 30 blocks from the sea: an ocean biome over a closed lake). Only where the fine walk finds its node in water.
        if (open[slot] != SeaReach.SEA || knownOnly || base >= WATER) return false;
        if (finePocket[slot] < 0) finePocket[slot] = (byte) (sea.finePocket(x, z) ? 1 : 0);
        return finePocket[slot] == 1;
    }

    /** Whether connected sea water lies within the beach's reach: BEACH_REACH +- BEACH_JITTER by a smooth noise
     * of BEACH_WAVE blocks (a smooth inner edge of the beach), the distance found on rings every 4 blocks with points about
     * 4 blocks apart (the ground before the rivers under WATER). Three rings of 16 points left gaps of 14 blocks: the inner
     * edge frayed into fingers of sand and specks of forest at the quart scale. Pure; once per quart column. */
    static final double BEACH_JITTER = 10, BEACH_WAVE = 56;
    private static final dev.freshgenerator.core.GradientNoise EDGE = new dev.freshgenerator.core.GradientNoise(0x6265616368L);
    /** A stony shore is the rock at the water itself: STONY_REACH +- STONY_JITTER. With the beach's reach the biome lay 45-60
     * blocks into the dunes over plain sand while its stone and gravel lay 6-12 blocks wide at the water (audits of c3dd6c0b,
     * seed 2026120540 X-1344 Z-4060). */
    static final double STONY_REACH = 18, STONY_JITTER = 6;
    private boolean waterNear(int slot, int x, int z, double base, boolean stonyShore) {
        byte[] cache = stonyShore ? stonyNear : shore;
        if (cache[slot] < 0) {
            double reach = stonyShore ? STONY_REACH + STONY_JITTER * EDGE.value(x / BEACH_WAVE, z / BEACH_WAVE)
                    : BEACH_REACH + BEACH_JITTER * EDGE.value(x / BEACH_WAVE, z / BEACH_WAVE);
            // At biome time there are no block columns to read. A low sample is only
            // a candidate: the connected fine grid distinguishes a sheltered inlet
            // from an isolated hollow, even if both lie below the same contour.
            boolean near = base < WATER && sea.fineSea(x, z);
            for (double r = 4; r <= reach && !near; r += 4) {
                int n = Math.max(8, (int) Math.ceil(2 * Math.PI * r / 4));
                for (int k = 0; k < n && !near; k++) {
                    double a = k * 2 * Math.PI / n;
                    int px = (int) Math.round(x + Math.cos(a) * r);
                    int pz = (int) Math.round(z + Math.sin(a) * r);
                    near = terrain.at(px, pz) < WATER && sea.fineSea(px, pz);
                }
            }
            cache[slot] = (byte) (near ? 1 : 0);
        }
        return cache[slot] == 1;
    }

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
