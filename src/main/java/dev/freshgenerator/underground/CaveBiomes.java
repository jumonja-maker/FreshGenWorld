package dev.freshgenerator.underground;

import dev.freshgenerator.core.CaveRooms;
import dev.freshgenerator.core.Dolines;
import dev.freshgenerator.core.LavaTubes;
import dev.freshgenerator.core.hydro.BaseTerrain;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroModel;
import dev.freshgenerator.core.CaveHalls;
import dev.freshgenerator.landform.CaveHallDensity;
import dev.freshgenerator.landform.CaveRoomDensity;
import dev.freshgenerator.landform.LandformDensity;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;

import java.util.List;

/** Cave biomes by the logic of the place (user request 30.11, docs/underworld-ocean-1.0.md, sections 1 and 3). The native
 * table chose them by climate noise alone: in the current world lush caves filled a quarter of the rock from Y-32 to Y16
 * and reached Y96 inside mountains, dripstone caves were all but absent and sulfur caves lay anywhere (seed 42, 6 km).
 * Here the place decides, by priority:
 * <ol><li>lava tubes (freshgenerator:lava_tubes) along the tunnels under old lava flows (LavaTubes);</li>
 * <li>the hot bottom of the world (freshgenerator:magma_caves) below a wavy line about Y-89, raised over geothermal
 * ground;</li>
 * <li>sulfur caves in the plume over the conduit of a volcano: a cone a few hundred blocks across at the hot bottom,
 * reaching about Y-20 under an active one (UnderLayers.sulfurTop);</li>
 * <li>upper ice caves over the deeper vanilla ice caves in frozen rock, down to the geothermal boundary;</li>
 * <li>the halls of the cave biomes (CaveHalls, user 01.12: "the azalea caves are just flat ground; give the cave biomes
 * a character; open spaces filled with an azalea forest"): a garden hall is lush caves, an ice hall ice caves, a
 * dripstone hall dripstone caves - the hall and the rock round it;</li>
 * <li>lush caves in the shallow rock round a garden hall and in the light and twilight under a collapse doline (Dolines)
 * - life keeps to water, light and warmth;</li>
 * <li>deep dark in the deep dry rock of the quiet regions (the ancient massifs, away from geothermal ground), down to
 * the hot bottom; the ancient cities stand in it (StructureCaveBiomeMixin);</li>
 * <li>dripstone caves in the karst regions, in the wet rock under the surface, not under frozen or snowy land;</li>
 * <li>elsewhere the biome of the land above (a cave biome the source chose where none of these rules holds gives way to
 * it).</li></ol>
 * No cave biome reaches the surface: a cave cell lies at least SHALLOW blocks under the lowest carved ground (after the
 * rivers) round its column. Every boundary is a smooth field with its own ragged edge, never a grid line. The climate of
 * a column is read at the ground before the rivers (BaseTerrain), the same for the chunks, the fallback resolver, the
 * biome search and the structure checks.
 * <p>What a resolver may read of the drainage model (Mode): the chunk reads it all; the fallback resolver and the biome
 * search on the server thread only the columns already built (HydroBiomes.readable: a column with a neighbour in an
 * unbuilt tile or on the deep sea floor built them there, code review 01.12); the structure checks none at all - their
 * answer is a pure function of the seed, the same on every thread whatever the order of generation: the arctic of a
 * column is classified from the inputs of the drainage model at the column itself (CaveHallDensity.Model.setting) in every
 * mode, the land above is read without the river layer (the islands and coasts it keeps), and a structure check reads
 * the ground before the rivers and no doline (code review 01.12: an ancient city started or not as a tile of the model
 * was built). One instance per resolver (column cache; not thread-safe). */
public final class CaveBiomes {
    public static final ResourceKey<Biome> ICE_CAVES = key("minecraft:ice_caves"), UPPER_ICE_CAVES = key("freshgenerator:ice_caves"),
            LAVA_TUBES = key("freshgenerator:lava_tubes"), MAGMA_CAVES = key("freshgenerator:magma_caves"),
            SULFUR_CAVES = key("minecraft:sulfur_caves");
    /** Alias for callers from iteration 54. */
    public static final ResourceKey<Biome> LEGACY_ICE_CAVES = UPPER_ICE_CAVES;
    /** Mod-owned biomes added to the source alongside the native cave biomes. */
    public static final List<ResourceKey<Biome>> MOD_BIOMES = List.of(UPPER_ICE_CAVES, LAVA_TUBES, MAGMA_CAVES);
    /** Rock between the centre of a cave biome cell and the lowest carved ground within 5 blocks: the top blocks under
     * the surface keep the biome of the land (a block reads the biome of a cell up to a cell away, and the surface rules
     * lay their soil a few blocks deep). */
    public static final int SHALLOW = 10;
    /** Highest block whose biome stands for the surface of a column (the world top is Y319; the mountains stay below Y300). */
    static final int SURFACE_TOP = 312;

    private final Holder<Biome> lush, dripstone, deepDark, sulfur, upperIce, deepIce, tubes, magma;
    private final BaseTerrain terrain;
    private final HydroField field;
    private final LandformDensity.World landforms;
    private final CaveRoomDensity.Model rooms;
    private final CaveHallDensity.Model halls;
    private final UnderLayers layers;
    private final Mode mode;
    private final NoiseBiomeResolver iceSurface;

    /** What a resolver may read of the drainage model. */
    enum Mode {
        /** The biome fill of a chunk: the model is built there anyway. */
        CHUNK,
        /** The fallback resolver of the level and the biome search (the server thread): only the columns already built
         * (HydroBiomes.readable); elsewhere the ground before the rivers and no doline. */
        READY,
        /** The structure checks: nothing of the model - their answer is a pure function of the seed (it decides whether an
         * ancient city or trial chambers start), the same on every thread whatever is built. */
        PURE
    }

    /** Per-source cached cave biome holders and id/flag lookup maps (avoids scanning source.possibleBiomes() per chunk
     * and rebuilding a ConcurrentHashMap per structureResolver). */
    private static final class SourceHolders {
        final Holder<Biome> lush, dripstone, deepDark, sulfur, upperIce, deepIce, tubes, magma;
        final java.util.Map<String, Holder<Biome>> byId = new java.util.HashMap<>();
        final java.util.IdentityHashMap<Holder<Biome>, String> ids = new java.util.IdentityHashMap<>();
        final java.util.IdentityHashMap<Holder<Biome>, Integer> flags = new java.util.IdentityHashMap<>();
        static final int SF_SNOWY = 1, SF_WARM_BAND = 2, SF_SALT_HOST = 4;
        SourceHolders(BiomeSource s) {
            lush = find(s, Biomes.LUSH_CAVES); dripstone = find(s, Biomes.DRIPSTONE_CAVES);
            deepDark = find(s, Biomes.DEEP_DARK); sulfur = find(s, SULFUR_CAVES);
            upperIce = find(s, UPPER_ICE_CAVES); deepIce = find(s, ICE_CAVES); tubes = find(s, LAVA_TUBES); magma = find(s, MAGMA_CAVES);
            for (Holder<Biome> h : s.possibleBiomes()) {
                String id = h.unwrapKey().map(k -> k.identifier().toString()).orElse("");
                ids.put(h, id);
                if (!id.isEmpty()) byId.put(id, h);
                int f = 0;
                if (dev.freshgenerator.core.LandBiomeRules.snowy(id)) f |= SF_SNOWY;
                if (dev.freshgenerator.landform.WarmForestBand.concerns(id)) f |= SF_WARM_BAND;
                if (dev.freshgenerator.core.LandBiomeRules.saltFlatHost(id)) f |= SF_SALT_HOST;
                flags.put(h, f);
            }
        }
        String id(Holder<Biome> h) {
            String s = ids.get(h);
            return s != null ? s : h.unwrapKey().map(k -> k.identifier().toString()).orElse("");
        }
        int flags(Holder<Biome> h) {
            Integer f = flags.get(h);
            if (f != null) return f;
            String id = id(h);
            return (dev.freshgenerator.core.LandBiomeRules.snowy(id) ? SF_SNOWY : 0)
                    | (dev.freshgenerator.landform.WarmForestBand.concerns(id) ? SF_WARM_BAND : 0)
                    | (dev.freshgenerator.core.LandBiomeRules.saltFlatHost(id) ? SF_SALT_HOST : 0);
        }
    }
    private static final java.util.Map<BiomeSource, SourceHolders> SOURCE_HOLDERS = new java.util.WeakHashMap<>();
    private record LastHolders(java.lang.ref.WeakReference<BiomeSource> source, java.lang.ref.WeakReference<SourceHolders> holders) { }
    private static volatile LastHolders lastHolders;
    public static void clearLast() { lastHolders = null; }
    private static SourceHolders holdersOf(BiomeSource source) {
        LastHolders l = lastHolders;
        if (l != null && l.source.get() == source) {
            SourceHolders h = l.holders.get();
            if (h != null) return h;
        }
        SourceHolders h;
        synchronized (SOURCE_HOLDERS) { h = SOURCE_HOLDERS.computeIfAbsent(source, SourceHolders::new); }
        lastHolders = new LastHolders(new java.lang.ref.WeakReference<>(source), new java.lang.ref.WeakReference<>(h));
        return h;
    }

    CaveBiomes(BiomeSource source, HydroField field, LandformDensity.World landforms, CaveRoomDensity.Model rooms, CaveHallDensity.Model halls,
                       long seed, Mode mode, NoiseBiomeResolver iceSurface) {
        this.iceSurface = iceSurface;
        this.field = field; this.terrain = field.model().terrain(); this.landforms = landforms; this.rooms = rooms; this.halls = halls; this.mode = mode;
        SourceHolders h = holdersOf(source);
        lush = h.lush; dripstone = h.dripstone; deepDark = h.deepDark;
        sulfur = h.sulfur; upperIce = h.upperIce; deepIce = h.deepIce; tubes = h.tubes; magma = h.magma;
        layers = UnderLayers.of(seed, landforms);
    }

    /** The cave biomes of the current world, or null for other worlds (no landform model or drainage field). */
    public static CaveBiomes of(RandomState state, NoiseGeneratorSettings settings, BiomeSource source, HydroField field) {
        return of(state, settings, source, field, false);
    }
    /** readyOnly: the fallback resolver of the level (server thread) - no drainage model is built (Mode.READY). */
    public static CaveBiomes of(RandomState state, NoiseGeneratorSettings settings, BiomeSource source, HydroField field, boolean readyOnly) {
        return of(state, settings, source, field, readyOnly ? Mode.READY : Mode.CHUNK);
    }
    private static CaveBiomes of(RandomState state, NoiseGeneratorSettings settings, BiomeSource source, HydroField field, Mode mode) {
        if (field == null || settings == null) return null;
        if (!FreshWorldSettings.of(state).fgCaveBiomesEnabled()) return null;
        LandformDensity.World world = LandformDensity.world(state, settings);
        if (world == null) return null;
        return new CaveBiomes(source, field, world, CaveRoomDensity.model(state, settings), CaveHallDensity.model(state, settings), state.seed(), mode,
                iceSurface(source, state, settings, field, world, mode == Mode.READY));
    }
    /** The same for a world whose models are already bound (the biome search: Mode.READY). */
    public static CaveBiomes ofBound(RandomState state, BiomeSource source, HydroField field) {
        if (!FreshWorldSettings.of(state).fgCaveBiomesEnabled()) return null;
        LandformDensity.World world = LandformDensity.boundWorld(state);
        if (field == null || world == null) return null;
        return new CaveBiomes(source, field, world, CaveRoomDensity.boundModel(state), CaveHallDensity.boundModel(state), state.seed(), Mode.READY,
                iceSurface(source, state, null, field, world, true));
    }

    /** Land at the unincised ground shared by the frost front, crater starts, springs and ore enrichment.
     * Full coast and island rules use seeded base terrain, independent of ready drainage tiles.
     * Each caller owns its mutable samplers. Their allocation is delayed until the first lookup. */
    public static NoiseBiomeResolver iceSurface(BiomeSource source, RandomState state, NoiseGeneratorSettings settings,
                                                HydroField field, LandformDensity.World world) {
        return iceSurface(source, state, settings, field, world, false);
    }

    public static NoiseBiomeResolver iceSurface(BiomeSource source, RandomState state, NoiseGeneratorSettings settings,
                                                HydroField field, LandformDensity.World world, boolean knownOnly) {
        return new NoiseBiomeResolver() {
            private dev.freshgenerator.landform.IslandBiomes islands;
            private dev.freshgenerator.hydrology.CoastBiomes coast;
            private NoiseBiomeResolver original;
            @Override public Holder<Biome> getNoiseBiome(int qx, int qy, int qz) {
                if (original == null) {
                    original = source.createCachingResolver(state);
                    islands = dev.freshgenerator.landform.IslandBiomes.of(state, world, source, settings);
                    coast = dev.freshgenerator.hydrology.CoastBiomes.of(state, settings, source, field, knownOnly);
                }
                int x = (qx << 2) + 2, z = (qz << 2) + 2;
                return dev.freshgenerator.hydrology.HydroBiomes.landAbove(original, qx, qy, qz, field.model().terrain().at(x, z), world.seaFree(x, z), islands, coast);
            }
        };
    }

    /** The resolver of the structure checks of the current world (Structure.GenerationContext, StructureCaveBiomeMixin):
     * the source with the cave layer, as a pure function of the seed (Mode.PURE: the checks run on the server thread too,
     * /locate, and whether a structure starts must not depend on the order of generation), or null for other worlds. An
     * ancient city stands where this layer puts deep dark, trial chambers keep out of it. The land is read as the chunks
     * store it under their rivers: the islands and the coasts that follow the real coast (a pond the coasts give the land
     * biome round it was an ocean here, and the deep dark under it was missing from the checks: code review 01.12). */
    public static NoiseBiomeResolver structureResolver(NoiseBiomeResolver original, net.minecraft.world.level.chunk.ChunkGenerator generator,
                                                  BiomeSource source, RandomState state) {
        if (!(generator instanceof net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator noise)) return null;
        NoiseGeneratorSettings settings = noise.generatorSettings().value();
        HydroField field = dev.freshgenerator.hydrology.HydrologyDensity.field(state, settings);
        CaveBiomes caves = of(state, settings, source, field, Mode.PURE);
        if (caves == null) return null;
        NoiseBiomeResolver land = caves.iceSurface;
        SourceHolders holders = holdersOf(source);
        boolean isMulti = source instanceof net.minecraft.world.level.biome.MultiNoiseBiomeSource;
        return new NoiseBiomeResolver() {
            private volatile dev.freshgenerator.landform.IslandBiomes saltIslands;
            @Override public Holder<Biome> getNoiseBiome(int qx, int qy, int qz) {
                int x = (qx << 2) + 2, y = (qy << 2) + 2, z = (qz << 2) + 2;
                double ground = caves.terrain.at(x, z);
                int caveCeiling = Math.max(STRUCTURE_TOP, (int) Math.floor(ground) - SHALLOW);
                if (y < caveCeiling) {
                    return caves.on(land.getNoiseBiome(qx, qy, qz), original, land, qx, qy, qz);
                }
                Holder<Biome> b = land.getNoiseBiome(qx, qy, qz);
                if (isMulti && (holders.flags(b) & SourceHolders.SF_SALT_HOST) != 0
                        && (ground >= dev.freshgenerator.core.hydro.HydroModel.SEA_LEVEL || caves.landforms.seaFree(x, z))
                        && y >= ground - dev.freshgenerator.core.LandBiomeRules.DEPTH) {
                    var inputs = caves.terrain.inputs();
                    boolean aridHost = b.is(Biomes.DESERT) || b.is(Biomes.BADLANDS)
                            || b.is(Biomes.ERODED_BADLANDS) || b.is(Biomes.WOODED_BADLANDS);
                    boolean semiHost = !aridHost && b.is(dev.freshgenerator.hydrology.SemiDesertSoil.BIOME);
                    if (dev.freshgenerator.core.LandBiomeRules.playaClimate(
                            aridHost ? 1.0 : 0.0, semiHost ? 1.0 : 0.0,
                            inputs.temperature(x, z), inputs.moisture(x, z), ground)) {
                        int playa = field.playaAt(x, z);
                        if (playa != dev.freshgenerator.core.hydro.HydroModel.NO_WATER) {
                            HydroField.Column col = new HydroField.Column();
                            field.column(x, z, col);
                            if (col.playa != dev.freshgenerator.core.hydro.HydroModel.NO_WATER) {
                                dev.freshgenerator.landform.IslandBiomes si = saltIslands;
                                if (si == null) saltIslands = si = dev.freshgenerator.landform.IslandBiomes.of(state, caves.landforms, source, settings);
                                if (si != null) b = si.saltFlat(b, qy, col.terrain, col.playa);
                            }
                        }
                    }
                }
                return b;
            }
        };
    }
    /** Height below which the structure checks ask the cave layer. */
    static final int STRUCTURE_TOP = 0;

    /** Whether a biome predicate accepts one of the cave biomes this layer places (a search for them must ask it). */
    public boolean places(java.util.function.Predicate<Holder<Biome>> wanted) {
        for (Holder<Biome> h : java.util.Arrays.asList(lush, dripstone, deepDark, sulfur, upperIce, deepIce, tubes, magma)) if (h != null && wanted.test(h)) return true;
        return false;
    }

    /** Whether a biome predicate accepts lava tubes (which reach closer to the surface than SHALLOW). */
    boolean wantsTubes(java.util.function.Predicate<Holder<Biome>> wanted) {
        return tubes != null && wanted.test(tubes);
    }

    /** Whether a biome is one of the cave biomes this layer decides. */
    public boolean isCave(Holder<Biome> b) {
        return b == lush || b == dripstone || b == deepDark || b == sulfur || b == upperIce || b == deepIce || b == tubes || b == magma
                || b.is(Biomes.LUSH_CAVES) || b.is(Biomes.DRIPSTONE_CAVES) || b.is(Biomes.DEEP_DARK) || b.is(SULFUR_CAVES)
                || b.is(ICE_CAVES) || b.is(UPPER_ICE_CAVES);
    }

    // ---- per-column state ---------------------------------------------------------------------------------------------
    /** The place of one quart column. The chunk fills its cells column by column in its inner loop (x, y, z with z
     * innermost): one column per call - the 16 quart columns of a chunk are kept, not the last one. */
    private static final class Col {
        int qx = Integer.MIN_VALUE, qz = Integer.MIN_VALUE;
        int readyTiles;
        double base, ground, open, hot, geo, quiet, lushTop, lushScore, deepTop, sulfurTop, karst;
        UnderLayers.IceBand ice;
        boolean marine, frozen, karstOk, karstCold;
        double[] tube;
        Dolines.Doline doline, pendingMouth;
        /** The halls whose boxes, widened by HALL_REACH, hold the column, the nearest by its centre first (halls[0..hallCount)):
         * the nearest alone left the part of a second hall that its reach overlapped without a biome (code review 01.12). */
        final CaveHalls.Hall[] halls = new CaveHalls.Hall[MAX_HALLS];
        int hallCount;
        /** Whether a garden hall is among them. */
        boolean garden;
        /** The great chamber that can reach the column (null: none). */
        CaveRooms.Room room;
        Holder<Biome> surface;
    }
    /** Most halls a column reads (a cell holds one; the reach of the halls of the cells round may overlap). */
    private static final int MAX_HALLS = 4;
    private final Col[] cols = new Col[16];
    private final HydroField.Column probe = new HydroField.Column();
    private final java.util.HashMap<Long, Boolean> dolineOpen = new java.util.HashMap<>();
    /** Neighbours round a column for its lowest ground (the biome of a block reads a cell up to one cell away). */
    private static final int[][] AROUND = {{-5, -5}, {0, -5}, {5, -5}, {-5, 0}, {5, 0}, {-5, 5}, {0, 5}, {5, 5}};

    /** The biome of quart cell (qx, qy, qz): the given one (the source's, with the river and coast layers) or the cave
     * biome of the place. original reads the source (for the biome of the land above). */
    public Holder<Biome> on(Holder<Biome> base, NoiseBiomeResolver original, int qx, int qy, int qz) {
        return on(base, original, original, qx, qy, qz);
    }
    /** The same, with the biome of the land above read from layered - the stored biomes without the cave layer (volcanic
     * islands, coasts). From the raw source a cave cell the layer gave up under a volcanic island took the ocean biome of
     * the source, inside the island's rock (code review 30.11). */
    public Holder<Biome> on(Holder<Biome> base, NoiseBiomeResolver original, NoiseBiomeResolver layered, int qx, int qy, int qz) {
        int x = (qx << 2) + 2, y = (qy << 2) + 2, z = (qz << 2) + 2;
        // On the server thread a cell surely over the cave layer keeps its biome without the column being read: the carved
        // ground lies at most CARVED_OVER_BASE over the ground before the rivers (a levee), and no cave cell comes within
        // TUBE_SHALLOW of it. The explorer maps read thousands of cells at the surface (code review 01.12).
        if (mode == Mode.READY && !isCave(base) && y > terrain.at(x, z) + CARVED_OVER_BASE - TUBE_SHALLOW) return base;
        Col c = col(layered, qx, qz);
        Holder<Biome> b = decide(c, base, x, y, z);
        return b != null ? b : isCave(base) ? c.surface : base;
    }

    private Holder<Biome> decide(Col c, Holder<Biome> base, int x, int y, int z) {
        // Lava tubes: the tunnel of an old flow and the rock round it, up to a cell under the lowest ground near by.
        if (tubes != null && c.tube != null && y >= c.tube[0] && y <= c.tube[1]) return tubes;
        // Never at the surface: the centre of a cave cell lies SHALLOW blocks under the lowest carved ground within 5
        // blocks (the ground before the rivers let ice caves onto the snow of peaks and dripstone onto valley floors - dirt
        // and grass under the snow on frozen peaks, packed ice strewn on cliffs: audits 30.11, seeds 55555, 123456789).
        if (y > c.open - SHALLOW) return null;
        double edge = layers.edge(x, y, z);
        double below = c.ground - y;
        // 1. The hot bottom (raised by geothermal ground).
        if (magma != null && y < c.hot + 4 * edge) return magma;
        // 2. Sulfur caves: the plume over the conduit of a volcano (UnderLayers.sulfurTop), a cone round it.
        if (sulfur != null && below > 18 && y < c.sulfurTop + 4 * edge) return sulfur;
        // 3. The halls of the cave biomes (CaveHalls): a hall and the rock round it are its biome, whole - its kind was
        // chosen by the land over it (the nearest hall first where the rock of two meets).
        for (int k = 0; k < c.hallCount; k++) {
            CaveHalls.Hall h = c.halls[k];
            if (!h.near(x, y, z, HALL_MARGIN + 3 * edge)) continue;
            Holder<Biome> b = biomeOf(h.kind);
            if (b != null) return b;
        }
        // A hall keeps its biome above. Outside halls both tiers follow the same seeded frost front.
        if (c.ice.present() && y >= c.ice.bottom() - 4 * edge) {
            if (y >= c.ice.split() + 4 * edge && upperIce != null) return upperIce;
            if (deepIce != null) return deepIce;
        }
        // 4. Lush caves: the lit floor and the twilight under a collapse doline, and the shallow rock under humid land.
        if (lush != null && c.doline != null && !c.frozen && y >= c.doline.coneY() - 4 && y <= c.doline.topY()
                && c.doline.fromLight(x, z) < c.doline.coneR() * (1.5 + 0.2 * edge)) return lush;
        // The shallow rock under humid land keeps the lush caves only round a garden hall - the galleries elsewhere under
        // humid land are ordinary caves (dressed by CaveDressing): flat galleries under the whole of a jungle gave the lush
        // caves no form of their own (user 01.12).
        if (lush != null && c.garden && !c.frozen && !c.marine && c.lushScore > 0.6
                && y > -24 && y > c.lushTop + 6 * edge) return lush;
        // 5. Deep dark: the deep dry rock of the quiet regions, down to the hot bottom (no layer of the surface biome
        // between them: plains at Y-81..-89 under the deep dark, audit 30.11, seed 7). The native table's deep dark gives
        // way (its tight passages are those of the quiet regions); the ancient cities follow this layer
        // (StructureCaveBiomeMixin).
        if (deepDark != null && UnderLayers.deepDark(c.quiet, edge)) {
            if (y < c.deepTop + 5 * edge) return deepDark;
            // A great chamber whose floor lies in the deep dark is deep dark up to its dome: the boundary cut the open
            // hall across, the savanna's biome over the sculk of its floor (audit 01.12, seed 2718281828 X-560 Z-1395).
            if (c.room != null && c.room.y - c.room.down * 0.8 < c.deepTop && c.room.q(x, y, z) < 1.15) return deepDark;
        }
        // 6. Dripstone caves: the karst regions, in the wet rock under the surface - not under frozen or snowy land.
        // UnderLayers.karstRegion with the karst field of the column read once (it does not change with the height).
        if (dripstone != null && c.karstOk && below > 16 && y > -30 + 6 * edge && !c.marine && !c.karstCold && c.geo < 0.2
                && c.karst > UnderLayers.KARST + 0.05 * edge) return dripstone;
        return null;
    }

    /** Rock a lava tube cell keeps under the lowest ground near by. */
    static final int TUBE_SHALLOW = 8;

    /** Clip once for both decide and span. The array belongs to this column alone. */
    static double[] tubeBand(double[] tube, double open) {
        if (tube == null) return null;
        tube[0] -= 5;
        tube[1] = Math.min(tube[1] + 4, open - TUBE_SHALLOW);
        return tube[1] - tube[0] < 4 ? null : tube;
    }
    // A band is vertically connected by construction. Adjacent columns share a face iff their
    // inclusive ranges of quart centres overlap. Nine voxels suffice to prove a non-fragment.
    private record TubeColumn(int x, int z, int lo, int hi) { }
    private static final int[] TUBE_STEPS = {-4, 0, 4, 0, -4};

    private double[] connectedTube(int x, int z, double open) {
        if (!landforms.tubesPossible(x, z)) return null;
        double[] band = tubeBand(LavaTubes.biomeSpan(landforms.near(x, z), x, z), open);
        if (band == null) return null;
        TubeColumn first = tubeColumn(x, z, band);
        int volume = first.hi - first.lo + 1;
        if (volume > 8) return band;
        TubeColumn[] queue = new TubeColumn[8];
        queue[0] = first;
        int size = 1;
        for (int head = 0; head < size; head++) {
            TubeColumn a = queue[head];
            side: for (int k = 0; k < 4; k++) {
                int px = a.x + TUBE_STEPS[k], pz = a.z + TUBE_STEPS[k+1];
                for (int j=0; j<size; j++) if (queue[j].x == px && queue[j].z == pz) continue side;
                if (!landforms.tubesPossible(px, pz)) continue;
                double[] next = LavaTubes.biomeSpan(landforms.near(px, pz), px, pz);
                if (next == null) continue;
                double roof = carved(px, pz);
                for (int[] o : AROUND) roof = Math.min(roof, carved(px + o[0], pz + o[1]));
                if (tubeBand(next, roof) == null) continue;
                TubeColumn b = tubeColumn(px, pz, next);
                if (a.hi < b.lo || b.hi < a.lo) continue;
                volume += b.hi - b.lo + 1;
                if (volume > 8) return band;
                queue[size++] = b;
            }
        }
        return null;
    }

    private static TubeColumn tubeColumn(int x, int z, double[] band) {
        return new TubeColumn(x, z, (int) Math.ceil((band[0] - 2) / 4), (int) Math.floor((band[1] - 2) / 4));
    }

    /** Maximum height added above the original ground by a river bank. */
    static final int CARVED_OVER_BASE = HydroField.MAX_BANK_RISE;
    /** Surface temperature of a biome from which the land is not arctic for the cave layer (and its karst not cold): the
     * arctic is classified only below it. */
    static final float ARCTIC_T = 0.15f;
    /** The rock of a hall's biome round it: its cells within HALL_MARGIN blocks of the hall, and (a garden hall) the
     * shallow rock under humid land within HALL_REACH blocks of its box. */
    static final double HALL_MARGIN = 6, HALL_REACH = 72;

    CaveHalls.Hall iceHall(int i, int j, java.util.function.Predicate<Holder<Biome>> wanted) {
        CaveHalls.Hall h = halls == null ? null : halls.hall(i, j);
        if (h == null || h.kind != CaveHalls.Kind.ICE && h.kind != CaveHalls.Kind.DEEP_ICE) return null;
        Holder<Biome> biome = biomeOf(h.kind);
        return biome != null && wanted.test(biome) ? h : null;
    }

    /** The biome of a kind of hall (null where the source has none). */
    private Holder<Biome> biomeOf(CaveHalls.Kind kind) {
        return switch (kind) { case GARDEN -> lush; case ICE -> upperIce; case DEEP_ICE -> deepIce; case DRIP -> dripstone; };
    }
    /** Whether the cell column (qx, qz) may hold a cave biome the predicate wants at all, from one field per biome, before
     * the column is read (span): a search reads every column out to 6.4 km, and reading them all doubled a failed search
     * (10 to 20 s, 30.11). The hot bottom and the deep dark are everywhere or common; the others need a lava field, a
     * volcano, the karst, or a cold or a living surface (from the source: generous). */
    public boolean may(NoiseBiomeResolver original, int qx, int qz, java.util.function.Predicate<Holder<Biome>> wanted) {
        if (magma != null && wanted.test(magma) || deepDark != null && wanted.test(deepDark)) return true;
        int x = (qx << 2) + 2, z = (qz << 2) + 2;
        boolean upperIceWanted = upperIce != null && wanted.test(upperIce);
        boolean deepIceWanted = deepIce != null && wanted.test(deepIce);
        // The halls only for a search of their biomes (a search for lava tubes or sulfur caves read a hall for every column).
        if (halls != null && (lush != null && wanted.test(lush) || upperIceWanted || deepIceWanted || dripstone != null && wanted.test(dripstone))) {
            boolean garden = lush != null && wanted.test(lush);
            for (CaveHalls.Hall hall : halls.all(x, z, garden ? HALL_REACH : HALL_MARGIN + 4)) {
                Holder<Biome> b = biomeOf(hall.kind);
                // The lush fringe extends past a garden dome. Ice is confined to its lobes and the climate band.
                if (b != null && wanted.test(b) && (hall.kind == CaveHalls.Kind.GARDEN
                        || hall.near(x, hall.floor0, z, HALL_MARGIN + 4))) return true;
            }
        }
        if (tubes != null && wanted.test(tubes) && landforms.tubesPossible(x, z)) return true;
        if (sulfur != null && wanted.test(sulfur) && layers.sulfurTop(landforms, x, z, 0) > Double.NEGATIVE_INFINITY) return true;
        if (dripstone != null && wanted.test(dripstone) && layers.karst(x, z) > UnderLayers.KARST - 0.05) return true;
        boolean lushWanted = lush != null && wanted.test(lush);
        if (!upperIceWanted && !deepIceWanted && !lushWanted) return false;
        if (upperIceWanted || deepIceWanted) {
            double base = terrain.at(x, z);
            if (base >= 58) {
                int qy = QuartPos.fromBlock(Math.min((int) Math.floor(base) + 2, SURFACE_TOP));
                // Most probes are over warm inland rock. Classify their native surface first; only the few
                // plausible cold columns need the full land and frost resolvers in span(). Ocean/river cells
                // can become cold land after the island/coast rules and retain an exact check here.
                var raw = original.getNoiseBiome(qx, qy, qz);
                float rawT = raw.value().getBaseTemperature();
                if (raw.is(BiomeTags.IS_OCEAN) || raw.is(BiomeTags.IS_RIVER) || (base >= 116 && rawT < 0.35f))
                    raw = iceSurface.getNoiseBiome(qx, qy, qz);
                float t = raw.value().getBaseTemperature();
                if (t < ARCTIC_T && layers.iceScore(x, z, t, true) > 0.55) return true;
            }
        }
        return lushWanted && rooms != null && rooms.near(x, z) != null;
    }

    /** The heights {lowest, highest} between which the cell column (qx, qz) may hold a cell of a cave biome the predicate
     * wants, or null where it can hold none - a quick test of the column's fields before its cells are read, generous by
     * the ragged edges (the edge field stays within about 0.7). layered: the biome of the land above as the chunks read
     * it (the same resolver as for its cells: the columns are cached). */
    public int[] span(NoiseBiomeResolver layered, int qx, int qz, java.util.function.Predicate<Holder<Biome>> wanted) {
        Col c = col(layered, qx, qz);
        double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY, top = c.open - SHALLOW, bottom = -4096;
        if (tubes != null && wanted.test(tubes) && c.tube != null) { lo = Math.min(lo, c.tube[0]); hi = Math.max(hi, c.tube[1]); }
        if (magma != null && wanted.test(magma)) { lo = bottom; hi = Math.max(hi, Math.min(top, c.hot + 3)); }
        if (sulfur != null && wanted.test(sulfur) && c.sulfurTop > Double.NEGATIVE_INFINITY) { lo = bottom; hi = Math.max(hi, Math.min(Math.min(top, c.ground - 18), c.sulfurTop + 3)); }
        if (c.ice.present() && upperIce != null && wanted.test(upperIce)) {
            lo = Math.min(lo, c.ice.split() - 8); hi = Math.max(hi, top);
        }
        if (c.ice.present() && deepIce != null && wanted.test(deepIce)) {
            lo = Math.min(lo, c.ice.bottom() - 6); hi = Math.max(hi, Math.min(top, c.ice.split() + 8));
        }
        if (lush != null && wanted.test(lush)) {
            if (c.doline != null && !c.frozen) { lo = Math.min(lo, c.doline.coneY() - 4); hi = Math.max(hi, c.doline.topY()); }
            if (c.garden && !c.frozen && !c.marine && c.lushScore > 0.6) {
                lo = Math.min(lo, Math.max(-24, c.lushTop - 5)); hi = Math.max(hi, top);
            }
        }
        if (deepDark != null && wanted.test(deepDark) && UnderLayers.deepDark(c.quiet, -1)) {
            lo = Math.min(lo, c.hot - 3); hi = Math.max(hi, Math.min(top, c.deepTop + 4));
            // The dome of a great chamber is deep dark up to q 1.15 (decide): the search looked only up to its top and missed
            // the upper part (code review 01.12).
            if (c.room != null && c.room.y - c.room.down * 0.8 < c.deepTop) hi = Math.max(hi, Math.min(top, c.room.y + c.room.up * 1.15 + 2));
        }
        if (dripstone != null && wanted.test(dripstone) && c.karstOk && !c.marine && !c.karstCold && c.geo < 0.2 && c.karst > UnderLayers.KARST - 0.05) {
            lo = Math.min(lo, -35); hi = Math.max(hi, Math.min(top, c.ground - 16));
        }
        for (int k = 0; k < c.hallCount; k++) {
            CaveHalls.Hall h = c.halls[k];
            Holder<Biome> b = biomeOf(h.kind);
            if (b != null && wanted.test(b) && h.near((qx << 2) + 2, h.floor0, (qz << 2) + 2, HALL_MARGIN + 4)) {
                lo = Math.min(lo, h.floor0 - 4 - HALL_MARGIN - 3);
                hi = Math.max(hi, Math.min(top, h.top + HALL_MARGIN + 3));
            }
        }
        return lo <= hi ? new int[]{(int) Math.floor(lo), (int) Math.ceil(hi)} : null;
    }

    /** The carved ground (after the rivers) of a column, or the ground before them where the drainage model may not be
     * read: the structure checks (PURE) read it nowhere, the fallback resolver and the biome search (READY) where the
     * column is built with its neighbours (HydroBiomes.readable: the column of a dry ground reads its four neighbours,
     * and a deep sea floor builds the canyons - the point alone was checked before, code review 01.12). */
    private double carved(int x, int z) {
        if (mode == Mode.CHUNK || mode == Mode.READY && dev.freshgenerator.hydrology.HydroBiomes.readable(field, x, z)) {
            return field.terrainAt(x, z);
        }
        return terrain.at(x, z);
    }

    /** READY is a point lookup which may outlive the drainage tiles. A tube proof may take eight horizontal steps before AROUND reaches five blocks,
     * readable() one further, so at most four query tiles can change the cached column. Check their
     * presence only: no new tile, canyon or height sample on a hit. */
    private int readyTiles(int x, int z) {
        int reach = landforms.tubesPossible(x, z) ? 38 : 6;
        int west = x - reach, east = x + reach, north = z - reach, south = z + reach;
        boolean twoX = Math.floorDiv(west, HydroField.QUERY) != Math.floorDiv(east, HydroField.QUERY);
        boolean twoZ = Math.floorDiv(north, HydroField.QUERY) != Math.floorDiv(south, HydroField.QUERY);
        return (field.ready(west, north) ? 1 : 0)
                | (twoX && field.ready(east, north) ? 2 : 0)
                | (twoZ && field.ready(west, south) ? 4 : 0)
                | (twoX && twoZ && field.ready(east, south) ? 8 : 0);
    }

    private Col col(NoiseBiomeResolver original, int qx, int qz) {
        int slot = (qx & 3) | (qz & 3) << 2;
        Col c = cols[slot];
        int x = (qx << 2) + 2, z = (qz << 2) + 2;
        int ready = mode == Mode.READY ? readyTiles(x, z) : 0;
        if (c != null && c.qx == qx && c.qz == qz && c.readyTiles == ready
                && (c.pendingMouth == null || !mouthReadable(c.pendingMouth))) return c;
        if (c == null) cols[slot] = c = new Col();
        c.qx = Integer.MIN_VALUE; // don't publish a partial update if a nested resolver fails
        c.base = terrain.at(x, z);
        c.ground = carved(x, z);
        double open = c.ground;
        // The lowest ground round the column: carved where the model may be read, else before the rivers (each point by
        // itself).
        for (int[] o : AROUND) open = Math.min(open, carved(x + o[0], z + o[1]));
        c.open = open;
        // The biome of the land above at the height before the rivers (a deep valley reads the climate of its rim).
        // Held below the world top: a chunk's resolver reads its climate buffer without a bounds check (HydroBiomes.wrap),
        // and a cell above the top read the neighbouring column or ran past the buffer (code review 30.11).
        int qSurface = QuartPos.fromBlock(Math.min((int) Math.floor(c.base) + 2, SURFACE_TOP));
        c.surface = original.getNoiseBiome(qx, qSurface, qz);
        c.marine = c.surface.is(BiomeTags.IS_OCEAN) || c.base < 58;
        float t = c.surface.value().getBaseTemperature();
        // The arctic of the drainage model (its karst holds no river: CaveDecor) - snowy plains and ice spikes have the
        // temperature 0 and counted as unfrozen, so dripstone stood under 36% of the snowy plains (audit 30.11, seed 55555).
        // Classified at the column from the inputs of the model (CaveHallDensity.Model.setting), in every mode: read from the
        // model only where its tile was built, the biome the structure checks saw depended on the order of generation, and
        // an ancient city started or not (code review 01.12). Only under land cold enough for it (ARCTIC_T).
        boolean arctic = UnderLayers.arctic(x, z, t, halls);
        c.frozen = UnderLayers.frozen(c.base, t, arctic, c.marine);
        c.karstCold = c.frozen || arctic || t < ARCTIC_T;
        c.geo = layers.geothermal(landforms, x, z);
        c.hot = layers.hotTop(x, z, c.geo);
        // In >95% of columns layered IS already the pre-incision land biome (no river, no valley cut, or warm land).
        // Only fall back to iceSurface when a river or incised valley could mask a cold land biome above it.
        var frostSurface = c.surface;
        if (original != iceSurface && c.base >= 58
                && (c.surface.is(BiomeTags.IS_RIVER) || c.base - c.ground >= 1.5 && t < 0.45f)) {
            frostSurface = iceSurface.getNoiseBiome(qx, qSurface, qz);
        }
        float frostT = frostSurface.value().getBaseTemperature();
        boolean frostArctic = frostT == t ? arctic : UnderLayers.arctic(x, z, frostT, halls);
        boolean frozen = UnderLayers.frozen(c.base, frostT, frostArctic, c.base < 58 || frostSurface.is(BiomeTags.IS_OCEAN));
        c.ice = frozen ? layers.iceBand(x, z, c.base, layers.iceScore(x, z, frostT, frostArctic), c.hot, c.geo)
                : UnderLayers.IceBand.NONE;
        c.sulfurTop = layers.sulfurTop(landforms, x, z, c.hot);
        c.quiet = layers.quiet(x, z, c.geo, c.marine);
        c.deepTop = c.quiet > 0.3 ? layers.deepTop(x, z) : UnderLayers.DEEP_TOP;
        // Dripstone needs wet karst: not under the driest lands.
        c.karstOk = !c.surface.is(Biomes.DESERT) && !c.surface.is(BiomeTags.IS_BADLANDS);
        c.karst = c.karstOk && !c.marine && !c.karstCold && c.geo < 0.2 ? layers.karst(x, z) : -1;
        c.tube = connectedTube(x, z, c.open);
        c.hallCount = 0; c.garden = false;
        if (halls != null) {
            java.util.List<CaveHalls.Hall> near = halls.all(x, z, HALL_REACH);
            if (near.size() > 1) near.sort(java.util.Comparator.comparingDouble(h -> Math.hypot(x - h.x, z - h.z)));
            for (CaveHalls.Hall h : near) {
                if (c.hallCount == MAX_HALLS) break;
                c.halls[c.hallCount++] = h;
                c.garden |= h.kind == CaveHalls.Kind.GARDEN;
            }
        }
        // Life keeps to warmth: lushScore and lushTop are only read inside the shallow band round a garden hall.
        if (c.garden && !c.frozen && !c.marine) {
            double lushness = lushness(c.surface) * UnderLayers.smooth(0.0, 0.5, t);
            c.lushScore = lushness + 0.5 * layers.lushNoise.fractal(x, z, 240, 2);
            c.lushTop = c.ground - (34 + 24 * lushness + 10 * layers.lushNoise.fractal(z, x, 180, 2));
        } else {
            c.lushScore = 0;
            c.lushTop = 0;
        }
        c.doline = null;
        c.pendingMouth = null;
        c.room = null;
        if (rooms != null) {
            CaveRooms.Room r = rooms.near(x, z);
            c.room = r;
            // The doline over a chamber opens by the water round its mouth (the drainage model): not for the structure
            // checks (PURE: a city or trial chambers by a doline keep off its chamber anyway, DeepStructureMixin), on the
            // server thread only where the column of the mouth is built - its point was checked at the top of the shaft,
            // up to ten blocks off (code review 01.12). An unknown answer is not kept.
            Dolines.Doline d = r == null || mode == Mode.PURE ? null : Dolines.of(r, terrain::at);
            if (d != null && d.fromLight(x, z) < d.coneR() * 1.8) {
                Boolean ok = dolineOpen.get(d.id());
                if (ok == null && (mode == Mode.CHUNK || mouthReadable(d))) {
                    ok = layers.dolineOpen(d, r, terrain, field, landforms);
                    if (dolineOpen.size() > 64) dolineOpen.clear();
                    dolineOpen.put(d.id(), ok);
                }
                if (ok == null) c.pendingMouth = d;
                else if (ok) c.doline = d;
            }
        }
        c.qx = qx; c.qz = qz; c.readyTiles = ready;
        return c;
    }
    /** Whether the column of a doline's mouth (where UnderLayers.dolineOpen reads the drainage model) is built. */
    private boolean mouthReadable(Dolines.Doline d) {
        double ground = terrain.at(d.topX(), d.topZ()), mx = d.axisX(ground), mz = d.axisZ(ground);
        return dev.freshgenerator.hydrology.HydroBiomes.readable(field, (int) Math.floor(mx), (int) Math.floor(mz))
                && dev.freshgenerator.hydrology.HydroBiomes.readable(field, (int) mx, (int) mz);
    }

    /** How strongly the land above favours life in the shallow rock below: wet and warm most, dry and cold not at all. */
    static double lushness(Holder<Biome> b) {
        if (b.is(BiomeTags.IS_JUNGLE) || b.is(Biomes.MANGROVE_SWAMP)) return 1.0;
        if (b.is(Biomes.SWAMP)) return 0.9;
        if (b.is(Biomes.DARK_FOREST) || b.is(Biomes.OLD_GROWTH_PINE_TAIGA) || b.is(Biomes.OLD_GROWTH_SPRUCE_TAIGA)) return 0.8;
        if (b.is(Biomes.FLOWER_FOREST) || b.is(Biomes.CHERRY_GROVE) || b.is(Biomes.BIRCH_FOREST) || b.is(Biomes.OLD_GROWTH_BIRCH_FOREST)) return 0.62;
        if (b.is(BiomeTags.IS_FOREST)) return 0.58;
        if (b.is(BiomeTags.IS_TAIGA)) return 0.42;
        if (b.is(Biomes.MEADOW) || b.is(Biomes.PLAINS) || b.is(Biomes.SUNFLOWER_PLAINS) || b.is(BiomeTags.IS_RIVER)) return 0.32;
        if (b.is(BiomeTags.IS_SAVANNA)) return 0.22;
        return 0;
    }

    /** Unreachable climate points of the mod's cave biomes in the parameter list: the native table never chooses them, but
     * they belong to the overworld (their features are placed, they count as overworld biomes). */
    public static Climate.ParameterPoint unreachable(int i) {
        float far = 8 + i;
        return Climate.parameters(far, far, far, far, far, far, 0);
    }

    private static Holder<Biome> find(BiomeSource source, ResourceKey<Biome> key) {
        for (Holder<Biome> h : source.possibleBiomes()) if (h.is(key)) return h;
        return null;
    }
    private static ResourceKey<Biome> key(String id) { return ResourceKey.create(Registries.BIOME, Identifier.parse(id)); }
}
