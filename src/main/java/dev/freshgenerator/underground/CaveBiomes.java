package dev.freshgenerator.underground;

import dev.freshgenerator.core.CaveRooms;
import dev.freshgenerator.core.Dolines;
import dev.freshgenerator.core.LavaTubes;
import dev.freshgenerator.core.hydro.BaseTerrain;
import dev.freshgenerator.core.hydro.HydroClimate;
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
import net.minecraft.world.level.biome.BiomeResolver;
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
 * <li>ice caves (freshgenerator:ice_caves) in the frozen rock under frozen highlands and the frozen lands: the shallow
 * rock and, down to ICE_FLOOR, the caves of the karst levels and the chambers - the shallow band alone held almost no
 * cave (the caves of the current world are deep: user 30.11, "I could not find the ice caves");</li>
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
    public static final ResourceKey<Biome> ICE_CAVES = key("freshgenerator:ice_caves"), LAVA_TUBES = key("freshgenerator:lava_tubes"),
            MAGMA_CAVES = key("freshgenerator:magma_caves"), SULFUR_CAVES = key("minecraft:sulfur_caves");
    /** The cave biomes of the mod, in the order they enter the parameter list. */
    public static final List<ResourceKey<Biome>> MOD_BIOMES = List.of(ICE_CAVES, LAVA_TUBES, MAGMA_CAVES);
    /** Rock between the centre of a cave biome cell and the lowest carved ground within 5 blocks: the top blocks under
     * the surface keep the biome of the land (a block reads the biome of a cell up to a cell away, and the surface rules
     * lay their soil a few blocks deep). */
    public static final int SHALLOW = 10;
    /** Highest block whose biome stands for the surface of a column (the world top is Y319; the mountains stay below Y300). */
    static final int SURFACE_TOP = 312;

    private final Holder<Biome> lush, dripstone, deepDark, sulfur, ice, tubes, magma;
    private final BaseTerrain terrain;
    private final HydroField field;
    private final LandformDensity.World landforms;
    private final CaveRoomDensity.Model rooms;
    private final CaveHallDensity.Model halls;
    private final UnderLayers layers;
    private final Mode mode;

    /** What a resolver may read of the drainage model. */
    private enum Mode {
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
        final Holder<Biome> lush, dripstone, deepDark, sulfur, ice, tubes, magma;
        final java.util.Map<String, Holder<Biome>> byId = new java.util.HashMap<>();
        final java.util.IdentityHashMap<Holder<Biome>, String> ids = new java.util.IdentityHashMap<>();
        final java.util.IdentityHashMap<Holder<Biome>, Integer> flags = new java.util.IdentityHashMap<>();
        static final int SF_SNOWY = 1, SF_WARM_BAND = 2;
        SourceHolders(BiomeSource s) {
            lush = find(s, Biomes.LUSH_CAVES); dripstone = find(s, Biomes.DRIPSTONE_CAVES);
            deepDark = find(s, Biomes.DEEP_DARK); sulfur = find(s, SULFUR_CAVES);
            ice = find(s, ICE_CAVES); tubes = find(s, LAVA_TUBES); magma = find(s, MAGMA_CAVES);
            for (Holder<Biome> h : s.possibleBiomes()) {
                String id = h.unwrapKey().map(k -> k.identifier().toString()).orElse("");
                ids.put(h, id);
                if (!id.isEmpty()) byId.put(id, h);
                int f = 0;
                if (dev.freshgenerator.core.LandBiomeRules.snowy(id)) f |= SF_SNOWY;
                if (dev.freshgenerator.landform.WarmForestBand.concerns(id)) f |= SF_WARM_BAND;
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
                    | (dev.freshgenerator.landform.WarmForestBand.concerns(id) ? SF_WARM_BAND : 0);
        }
    }
    private static final java.util.Map<BiomeSource, SourceHolders> SOURCE_HOLDERS = new java.util.WeakHashMap<>();
    private static SourceHolders holdersOf(BiomeSource source) {
        synchronized (SOURCE_HOLDERS) {
            return SOURCE_HOLDERS.computeIfAbsent(source, SourceHolders::new);
        }
    }

    private CaveBiomes(BiomeSource source, HydroField field, LandformDensity.World landforms, CaveRoomDensity.Model rooms, CaveHallDensity.Model halls,
                       long seed, Mode mode) {
        this.field = field; this.terrain = field.model().terrain(); this.landforms = landforms; this.rooms = rooms; this.halls = halls; this.mode = mode;
        SourceHolders h = holdersOf(source);
        lush = h.lush; dripstone = h.dripstone; deepDark = h.deepDark;
        sulfur = h.sulfur; ice = h.ice; tubes = h.tubes; magma = h.magma;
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
        LandformDensity.World world = LandformDensity.world(state, settings);
        if (world == null) return null;
        return new CaveBiomes(source, field, world, CaveRoomDensity.model(state, settings), CaveHallDensity.model(state, settings), state.seed(), mode);
    }
    /** The same for a world whose models are already bound (the biome search: Mode.READY). */
    public static CaveBiomes ofBound(RandomState state, BiomeSource source, HydroField field) {
        LandformDensity.World world = LandformDensity.boundWorld(state);
        if (field == null || world == null) return null;
        return new CaveBiomes(source, field, world, CaveRoomDensity.boundModel(state), CaveHallDensity.boundModel(state), state.seed(), Mode.READY);
    }

    /** The resolver of the structure checks of the current world (Structure.GenerationContext, StructureCaveBiomeMixin):
     * the source with the cave layer, as a pure function of the seed (Mode.PURE: the checks run on the server thread too,
     * /locate, and whether a structure starts must not depend on the order of generation), or null for other worlds. An
     * ancient city stands where this layer puts deep dark, trial chambers keep out of it. The land is read as the chunks
     * store it under their rivers: the islands and the coasts that follow the real coast (a pond the coasts give the land
     * biome round it was an ocean here, and the deep dark under it was missing from the checks: code review 01.12). */
    public static BiomeResolver structureResolver(BiomeResolver original, net.minecraft.world.level.chunk.ChunkGenerator generator,
                                                  BiomeSource source, RandomState state) {
        if (!(generator instanceof net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator noise)) return null;
        NoiseGeneratorSettings settings = noise.generatorSettings().value();
        HydroField field = dev.freshgenerator.hydrology.HydrologyDensity.field(state, settings);
        CaveBiomes caves = of(state, settings, source, field, Mode.PURE);
        if (caves == null) return null;
        // Only the deep starts ask the layer (ancient cities, trial chambers, mineshafts): a surface structure reads the
        // surface, where the layer keeps the source's biome anyway, and every column it reads cost a model of the ground
        // (the structure starts of a mountain took 8 ms a chunk more, bench 30.11).
        BiomeResolver land = new BiomeResolver() {
            private dev.freshgenerator.landform.IslandBiomes islands;
            private dev.freshgenerator.hydrology.CoastBiomes coast;
            private boolean made;
            @Override public Holder<Biome> getNoiseBiome(int qx, int qy, int qz) {
                if (!made) {
                    made = true;
                    islands = dev.freshgenerator.landform.IslandBiomes.of(state, caves.landforms, source, settings);
                    coast = dev.freshgenerator.hydrology.CoastBiomes.of(state, settings, source, field);
                }
                int x = (qx << 2) + 2, z = (qz << 2) + 2;
                return dev.freshgenerator.hydrology.HydroBiomes.landAbove(original, qx, qy, qz, caves.terrain.at(x, z), caves.landforms.seaFree(x, z), islands, coast);
            }
        };
        // Surface starts read the source with the warm forest band (landform.WarmForestBand: a pure function of the climate
        // point, cheap): jungle temples stood in its oak forest and old-growth birch camps in its forest (subagent audit of
        // 2a4fb38a, seed 42 X-1499 Z5671). The other land layers stay off this path (LandBiomeRules: 8 ms a chunk).
        if (!(source instanceof net.minecraft.world.level.biome.MultiNoiseBiomeSource multi))
            return (qx, qy, qz) -> (qy << 2) + 2 < STRUCTURE_TOP ? caves.on(land.getNoiseBiome(qx, qy, qz), original, land, qx, qy, qz)
                    : original.getNoiseBiome(qx, qy, qz);
        var band = dev.freshgenerator.landform.WarmForestBand.of(multi);
        var climate = state.createClimateSampler(net.minecraft.world.level.levelgen.densityfunction.SamplerContext.builder().enableCaches().build());
        // The snow line too (LandBiomeRules.snowLine, cheap: the zone temperature corners and the ground of the model): an
        // igloo stood on snowless mountain tundra and snowy villages half on green tundra, chosen by the snowy biome of the
        // source where the chunk stores tundra (audits of c3dd6c0b, code [4]).
        var snow = dev.freshgenerator.climate.SnowCover.of(state, settings);
        SourceHolders holders = holdersOf(source);
        return (qx, qy, qz) -> {
            if ((qy << 2) + 2 < STRUCTURE_TOP) return caves.on(land.getNoiseBiome(qx, qy, qz), original, land, qx, qy, qz);
            Holder<Biome> b = original.getNoiseBiome(qx, qy, qz);
            int sf = holders.flags(b);
            if (sf == 0) return b;
            int x = (qx << 2) + 2, z = (qz << 2) + 2;
            if (snow != null && (sf & SourceHolders.SF_SNOWY) != 0) {
                double ground = caves.terrain.at(x, z);
                String to = dev.freshgenerator.core.LandBiomeRules.snowLine(holders.id(b), ground, snow.cold(x, (int) Math.floor(ground) + 1, z));
                Holder<Biome> h = to == null ? null : holders.byId.get(to);
                return h == null ? b : h;
            }
            return (sf & SourceHolders.SF_WARM_BAND) != 0 ? band.apply(b, climate.sample(qx, qy, qz), x, z) : b;
        };
    }
    /** Height below which the structure checks ask the cave layer. */
    static final int STRUCTURE_TOP = 0;

    /** Whether a biome predicate accepts one of the cave biomes this layer places (a search for them must ask it). */
    public boolean places(java.util.function.Predicate<Holder<Biome>> wanted) {
        for (Holder<Biome> h : java.util.Arrays.asList(lush, dripstone, deepDark, sulfur, ice, tubes, magma)) if (h != null && wanted.test(h)) return true;
        return false;
    }

    /** Whether a biome is one of the cave biomes this layer decides. */
    public boolean isCave(Holder<Biome> b) {
        return b == lush || b == dripstone || b == deepDark || b == sulfur || b == ice || b == tubes || b == magma
                || b.is(Biomes.LUSH_CAVES) || b.is(Biomes.DRIPSTONE_CAVES) || b.is(Biomes.DEEP_DARK) || b.is(SULFUR_CAVES);
    }

    // ---- per-column state ---------------------------------------------------------------------------------------------
    /** The place of one quart column. The chunk fills its cells column by column in its inner loop (x, y, z with z
     * innermost): one column per call - the 16 quart columns of a chunk are kept, not the last one. */
    private static final class Col {
        int qx = Integer.MIN_VALUE, qz = Integer.MIN_VALUE;
        double base, ground, open, hot, geo, quiet, lushTop, lushScore, iceScore, iceDepth, deepTop, sulfurTop, karst;
        boolean marine, frozen, karstOk, karstCold;
        double[] tube;
        Dolines.Doline doline;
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
    public Holder<Biome> on(Holder<Biome> base, BiomeResolver original, int qx, int qy, int qz) {
        return on(base, original, original, qx, qy, qz);
    }
    /** The same, with the biome of the land above read from layered - the stored biomes without the cave layer (volcanic
     * islands, coasts). From the raw source a cave cell the layer gave up under a volcanic island took the ocean biome of
     * the source, inside the island's rock (code review 30.11). */
    public Holder<Biome> on(Holder<Biome> base, BiomeResolver original, BiomeResolver layered, int qx, int qy, int qz) {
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
        if (tubes != null && c.tube != null && y >= c.tube[0] - 5 && y <= Math.min(c.tube[1] + 4, c.open - TUBE_SHALLOW)) return tubes;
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
        // 3. Ice caves: shallow rock under frozen highlands and the frozen lands.
        // Permafrost: the rock under frozen land stays below freezing tens of blocks down (the upper karst level and the
        // chambers above ICE_FLOOR), not only in the shallow band that holds almost no cave.
        if (ice != null && c.frozen && c.iceScore > 0.55 && (below < c.iceDepth + 5 * edge || y > ICE_FLOOR + 4 * edge)) return ice;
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
    /** Most the carved ground of a column stands over its ground before the rivers (the levee of HydroField, LEVEE_MAX). */
    static final int CARVED_OVER_BASE = 4;
    /** Surface temperature of a biome from which the land is not arctic for the cave layer (and its karst not cold): the
     * arctic is classified only below it. */
    static final float ARCTIC_T = 0.15f;
    /** The rock of a hall's biome round it: its cells within HALL_MARGIN blocks of the hall, and (a garden hall) the
     * shallow rock under humid land within HALL_REACH blocks of its box. */
    static final double HALL_MARGIN = 6, HALL_REACH = 72;

    /** The biome of a kind of hall (null where the source has none). */
    private Holder<Biome> biomeOf(CaveHalls.Kind kind) {
        return switch (kind) { case GARDEN -> lush; case ICE -> ice; case DRIP -> dripstone; };
    }
    /** Lowest height of the frozen rock under frozen land (above the main karst level and the upper chambers). */
    static final int ICE_FLOOR = -30;

    /** Whether the cell column (qx, qz) may hold a cave biome the predicate wants at all, from one field per biome, before
     * the column is read (span): a search reads every column out to 6.4 km, and reading them all doubled a failed search
     * (10 to 20 s, 30.11). The hot bottom and the deep dark are everywhere or common; the others need a lava field, a
     * volcano, the karst, or a cold or a living surface (from the source: generous). */
    public boolean may(BiomeResolver original, int qx, int qz, java.util.function.Predicate<Holder<Biome>> wanted) {
        if (magma != null && wanted.test(magma) || deepDark != null && wanted.test(deepDark)) return true;
        int x = (qx << 2) + 2, z = (qz << 2) + 2;
        // The halls only for a search of their biomes (a search for lava tubes or sulfur caves read a hall for every column).
        if (halls != null && (lush != null && wanted.test(lush) || ice != null && wanted.test(ice) || dripstone != null && wanted.test(dripstone))) {
            for (CaveHalls.Hall hall : halls.all(x, z, HALL_REACH)) { Holder<Biome> b = biomeOf(hall.kind); if (b != null && wanted.test(b)) return true; }
        }
        if (tubes != null && wanted.test(tubes) && landforms.tubesPossible(x, z)) return true;
        if (sulfur != null && wanted.test(sulfur) && layers.sulfurTop(landforms, x, z, 0) > Double.NEGATIVE_INFINITY) return true;
        if (dripstone != null && wanted.test(dripstone) && layers.karst(x, z) > UnderLayers.KARST - 0.05) return true;
        boolean iceWanted = ice != null && wanted.test(ice), lushWanted = lush != null && wanted.test(lush);
        if (!iceWanted && !lushWanted) return false;
        Holder<Biome> s = original.getNoiseBiome(qx, QuartPos.fromBlock(Math.min((int) Math.floor(terrain.at(x, z)) + 2, SURFACE_TOP)), qz);
        float t = s.value().getBaseTemperature();
        if (iceWanted && t <= 0.0f) return true;
        return lushWanted && rooms != null && rooms.near(x, z) != null;
    }

    /** The heights {lowest, highest} between which the cell column (qx, qz) may hold a cell of a cave biome the predicate
     * wants, or null where it can hold none - a quick test of the column's fields before its cells are read, generous by
     * the ragged edges (the edge field stays within about 0.7). layered: the biome of the land above as the chunks read
     * it (the same resolver as for its cells: the columns are cached). */
    public int[] span(BiomeResolver layered, int qx, int qz, java.util.function.Predicate<Holder<Biome>> wanted) {
        Col c = col(layered, qx, qz);
        double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY, top = c.open - SHALLOW, bottom = -4096;
        if (tubes != null && wanted.test(tubes) && c.tube != null) { lo = Math.min(lo, c.tube[0] - 5); hi = Math.max(hi, Math.min(c.tube[1] + 4, c.open - TUBE_SHALLOW)); }
        if (magma != null && wanted.test(magma)) { lo = bottom; hi = Math.max(hi, Math.min(top, c.hot + 3)); }
        if (sulfur != null && wanted.test(sulfur) && c.sulfurTop > Double.NEGATIVE_INFINITY) { lo = bottom; hi = Math.max(hi, Math.min(Math.min(top, c.ground - 18), c.sulfurTop + 3)); }
        if (ice != null && wanted.test(ice) && c.frozen && c.iceScore > 0.55) { lo = Math.min(lo, Math.min(ICE_FLOOR - 3, c.ground - c.iceDepth - 4)); hi = Math.max(hi, top); }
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
            if (b != null && wanted.test(b)) { lo = Math.min(lo, h.floor0 - 4 - HALL_MARGIN - 3); hi = Math.max(hi, Math.min(top, h.top + HALL_MARGIN + 3)); }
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

    private Col col(BiomeResolver original, int qx, int qz) {
        int slot = (qx & 3) | (qz & 3) << 2;
        Col c = cols[slot];
        if (c != null && c.qx == qx && c.qz == qz) return c;
        if (c == null) cols[slot] = c = new Col();
        c.qx = qx; c.qz = qz;
        int x = (qx << 2) + 2, z = (qz << 2) + 2;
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
        c.surface = original.getNoiseBiome(qx, QuartPos.fromBlock(Math.min((int) Math.floor(c.base) + 2, SURFACE_TOP)), qz);
        c.marine = c.surface.is(BiomeTags.IS_OCEAN) || c.base < 58;
        float t = c.surface.value().getBaseTemperature();
        // The arctic of the drainage model (its karst holds no river: CaveDecor) - snowy plains and ice spikes have the
        // temperature 0 and counted as unfrozen, so dripstone stood under 36% of the snowy plains (audit 30.11, seed 55555).
        // Classified at the column from the inputs of the model (CaveHallDensity.Model.setting), in every mode: read from the
        // model only where its tile was built, the biome the structure checks saw depended on the order of generation, and
        // an ancient city started or not (code review 01.12). Only under land cold enough for it (ARCTIC_T).
        boolean arctic = t < ARCTIC_T && (halls != null ? halls.setting(x, z) == HydroClimate.Setting.ARCTIC : t <= 0.0f);
        c.frozen = !c.marine && (arctic || t <= -0.05f && c.base >= 92 || t <= -0.45f);
        c.karstCold = c.frozen || arctic || t < 0.15f;
        if (c.frozen) {
            double cold = Math.max(UnderLayers.smooth(0.0, -0.7, t), arctic ? 0.35 : 0);
            c.iceScore = cold + 0.45 * layers.iceNoise.fractal(x, z, 320, 2);
            c.iceDepth = c.iceScore > 0.55 ? 34 + 10 * layers.iceNoise.fractal(z, x, 160, 2) : 0;
        } else {
            c.iceScore = 0;
            c.iceDepth = 0;
        }
        c.geo = layers.geothermal(landforms, x, z);
        c.hot = layers.hotTop(x, z, c.geo);
        c.sulfurTop = layers.sulfurTop(landforms, x, z, c.hot);
        c.quiet = layers.quiet(x, z, c.geo, c.marine);
        c.deepTop = c.quiet > 0.3 ? layers.deepTop(x, z) : UnderLayers.DEEP_TOP;
        // Dripstone needs wet karst: not under the driest lands.
        c.karstOk = !c.surface.is(Biomes.DESERT) && !c.surface.is(BiomeTags.IS_BADLANDS);
        c.karst = c.karstOk && !c.marine && !c.karstCold && c.geo < 0.2 ? layers.karst(x, z) : -1;
        c.tube = landforms.tubesPossible(x, z) ? LavaTubes.span(landforms.near(x, z), x, z) : null;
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
                if (ok != null && ok) c.doline = d;
            }
        }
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
