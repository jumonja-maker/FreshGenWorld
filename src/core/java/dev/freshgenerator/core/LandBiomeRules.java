package dev.freshgenerator.core;

import java.util.List;
import java.util.Set;

/** Transitional land biomes of the mod (user request 03.12: "not fully own biomes with own blocks, but the ones needed as
 * transitions, built from vanilla blocks, as Terralith and Tectonic do"). The native table has no biome for several kinds
 * of land the world already makes, and named them after their nearest native neighbour: the basalt and blackstone slopes
 * of a volcano were "savanna" (its mobs, its structures, its name in F3), the dry high slopes of warm mountains were
 * meadows or snowy slopes as on a temperate range, a cold dry plain was "plains", the dry margin of a desert was "savanna".
 * <p>The rules are pure functions of the source biome, the zone climate (zone temperature and regional moisture, fields
 * of the native ground with no feedback through the height), the ground before the rivers and the landforms: the chunk,
 * the fallback resolver and the biome search give the same answer. Only the salt flats read the drainage model (the floor
 * of a dry basin) and are therefore placed where the model is built, like the rivers.
 * <p>The structure checks of surface starts read the source biome, not this layer (CaveBiomes.structureResolver: every
 * column they read through the layers cost a model of the ground, 8 ms a chunk on a mountain): a plains village may start
 * where the chunk stores a cold steppe, a savanna village in a semi-desert (audit 27bd45ad CODE-R27-STRUCT) - as the
 * villages of the steppes and of the Sahel do. The layer never moves a start: the same villages as before the layer.
 * <p>Climate thresholds (zone temperature T, regional moisture M; HydroClimate: desert from T 0.55, warm from 0.2, savanna
 * below M -0.1, tropical above 0.1):
 * <ul>
 * <li><b>Volcanic field</b>: the cones, craters and lava flows of a volcano (Landforms.volcanicGround at least
 * VOLCANIC_MIN), on land, in a zone that is not cold (from VOLCANIC_T): a volcano of the cold zones keeps its snowy biome -
 * snow on the cones of Kamchatka - instead of a snow-free patch in the snowy taiga (first form, 03.12).</li>
 * <li><b>Cold steppe</b>: plains of a cold or cool zone (T STEPPE_T0..STEPPE_T1) that are dry (M below STEPPE_M) - the
 * continental grassland of Mongolia or Patagonia: grass on chestnut soil over a carbonate horizon, thin snow.</li>
 * <li><b>Semi-desert</b>: the dry warm margin of the deserts (T SEMI_T0..desert, M below SEMI_M) - shrub desert on grey soil
 * and caliche, sand patches and a gravel pavement.</li>
 * <li><b>Arid highlands</b>: the alpine belt of dry mountains that are not cold (T from DRY_BELT, M below HIGH_DRY) - the puna
 * and the alpine steppe of arid ranges (the Great Basin at 39 N has it above its subalpine pines): bunch grass, gravel and
 * bare rock, no meadow.</li>
 * <li><b>Paramo</b>: the alpine belt of humid tropical mountains (T from TROPICAL_BELT, M above HIGH_WET) - tussock grass,
 * moss and wet hollows.</li>
 * <li><b>Cloud forest</b>: the montane forest of humid tropical mountains (T from TROPICAL_BELT, M above CLOUD_M, ground
 * from CLOUD_LOW): mossy forest in the clouds between the lowland rainforest and the paramo.</li>
 * <li><b>Salt flat</b>: the floor of a dry basin of an arid or semi-arid climate (HydroField.Column.playa).</li>
 * </ul> */
public final class LandBiomeRules {
    private LandBiomeRules() { }

    public static final String VOLCANIC_FIELD = "freshgenerator:volcanic_field", COLD_STEPPE = "freshgenerator:cold_steppe",
            SEMI_DESERT = "freshgenerator:semi_desert", SALT_FLAT = "freshgenerator:salt_flat",
            ARID_HIGHLANDS = "freshgenerator:arid_highlands", PARAMO = "freshgenerator:paramo", CLOUD_FOREST = "freshgenerator:cloud_forest",
            TUNDRA = "freshgenerator:tundra", MIRE = "freshgenerator:mire";
    /** Every land biome of the mod, in the order of their unreachable points in the overworld list. */
    public static final List<String> BIOMES = List.of(VOLCANIC_FIELD, COLD_STEPPE, SEMI_DESERT, SALT_FLAT, ARID_HIGHLANDS, PARAMO, CLOUD_FOREST,
            TUNDRA, MIRE);
    /** Tundra (user request 04.12): the open humid plains of the cold edge of the cool zone (T from STEPPE_T0 to TUNDRA_T1,
     * not dry: M over STEPPE_M), next to the snow - the treeless land poleward of the taiga: moss, sedge, dwarf shrubs (sweet
     * berries), lichen-coloured coarse soil, stone polygons of the permafrost, a rare stunted spruce. Dry cold plains stay cold
     * steppe. Mire: the bog of the boreal lowlands - where the native table puts a swamp in a cold zone (T under SWAMP_COLD_T,
     * from MIRE_T0): peat (mud) under moss, small pools, stunted spruce, no swamp oaks and no green water. Colder still the
     * cell is read again (frozen ground, no bog at the surface). The tundra is a belt at the polar edge only (TUNDRA_T1
     * -0.385; it was -0.28, a third of the cool zone): with -0.28 it lay as a strip of open cold land between temperate
     * forests and cherry groves of the same climate (user 05.12, seed 7710162651633782106 X1873 Z10102, zone T -0.34). */
    public static final double TUNDRA_T1 = -.385, MIRE_T0 = -.62;
    /** Mires of the boreal lowlands (the native table hardly ever puts a swamp in a cold zone: one point in 2400 samples of
     * cold land on seed 8675309): flat (the erosion of the table from MIRE_EROSION, the model ground within MIRE_SLOPE) humid
     * (M from MIRE_M) low ground (under MIRE_TOP) of the taiga and the plains of the cool zone and the warm edge of the cold
     * one (T MIRE_LAND_T0..MIRE_T1). */
    public static final double MIRE_LAND_T0 = -.55, MIRE_T1 = -.25, MIRE_M = .05, MIRE_EROSION = .45, MIRE_SLOPE = .06, MIRE_TOP = 110;
    static final Set<String> BOREAL = Set.of("minecraft:taiga", "minecraft:snowy_taiga", "minecraft:old_growth_pine_taiga",
            "minecraft:old_growth_spruce_taiga", "minecraft:plains", "minecraft:snowy_plains");
    public static boolean boreal(String source) { return BOREAL.contains(source); }
    public static boolean mire(String source, double t, double m, double ground, double erosion, double slope) {
        return BOREAL.contains(source) && t >= MIRE_LAND_T0 && t < MIRE_T1 && m >= MIRE_M && ground >= 63 && ground < MIRE_TOP
                && erosion >= MIRE_EROSION && slope <= MIRE_SLOPE;
    }

    public static final double VOLCANIC_MIN = .5, VOLCANIC_T = -.10, VOLCANIC_GROUND = 62;
    public static final double STEPPE_T0 = -.45, STEPPE_T1 = .12, STEPPE_M = -.18;
    /** The steppe needs a warm summer: colder than TUNDRA_T1 a dry plain is the dry tundra of the polar edge unless it is
     * much drier - the moisture limit falls by up to STEPPE_POLAR_DRY over STEPPE_POLAR_SPAN of temperature. With one limit
     * for both, dips of the regional moisture 0.01-0.03 under it left islands of cold steppe 80-100 blocks across in the
     * tundra (audit of ef0fbd02, seed 2026120477 X1300 Z-3200). */
    public static final double STEPPE_POLAR_DRY = .12, STEPPE_POLAR_SPAN = .08;
    /** The moisture limit of the cold steppe at zone temperature t. */
    public static double steppeDry(double t) {
        return STEPPE_M - STEPPE_POLAR_DRY * Math.clamp((TUNDRA_T1 - t) / STEPPE_POLAR_SPAN, 0, 1);
    }
    public static final double SEMI_T0 = .40, DESERT_T = .55, SEMI_M = -.15;
    public static final double DRY_BELT = 0, TROPICAL_BELT = .35, HIGH_DRY = -.10, HIGH_WET = .10;
    public static final double CLOUD_M = .05, CLOUD_LOW = 112;
    /** The alpine belts start from ALPINE_LOW (ground): meadows and cherry groves of low hills are no alpine belt (review of
     * 03.12: 62% of the arid highlands of one seed lay at Y60-119, bare coarse soil among flowering plains). The tropical belts
     * end at the desert zone (TROPICAL_TOP): the regional moisture there is no measure of the zone's dryness, and dry
     * plateaus of a desert zone became cloud forest (seed 8675309 X-11776 Z-4480, 19% of the window). */
    public static final double ALPINE_LOW = 160, TROPICAL_TOP = .52;
    /** Borders of the climate rules are dithered by a two-octave noise (DITHER_PERIOD blocks): the zone fields change by
     * 0.0004 a block, and a threshold drew a straight border of 250-350 blocks with a sharp change of grass and ground. */
    public static final double DITHER_M = .035, DITHER_T = .02, DITHER_PERIOD = 160;
    private static final GradientNoise DITHER_A = new GradientNoise(0x6c616e64L), DITHER_B = new GradientNoise(0x62696f6dL);
    /** Offsets of the regional moisture and the zone temperature for the rules at (x, z). */
    public static double ditherM(int x, int z) { return DITHER_M * DITHER_A.fractal(x, z, DITHER_PERIOD, 2); }
    public static double ditherT(int x, int z) { return DITHER_T * DITHER_B.fractal(x, z, DITHER_PERIOD, 2); }
    /** The edge of a volcanic field is dithered by DITHER_V of the volcanic weight (period DITHER_V_PERIOD): its threshold drew
     * an almost perfect circle of 0.6-1.4 km (biome-neighbourhood audit of 379a0822, seed 2603793737599284 X-9421 Z-15422). A
     * volcanic field needs a zone that is neither the desert zone (below DESERT_T) nor dry (from VOLCANIC_M): in a desert it
     * was a circle of grass and ash among the dunes and badlands (same audit; the regional moisture rises over the edifice to
     * -0.01, so the zone decides); there the cones keep the desert round them with their own basalt and scoria. */
    public static final double DITHER_V = .15, DITHER_V_PERIOD = 96, VOLCANIC_M = -.20;
    private static final GradientNoise DITHER_C = new GradientNoise(0x766f6c63L);
    public static double ditherV(int x, int z) { return DITHER_V * DITHER_C.fractal(x, z, DITHER_V_PERIOD, 2); }

    /** Corrections of the native table (biome-neighbourhood audit of 379a0822): cells the native table gives a biome its
     * zone does not hold. REREAD: the same climate point read again off the swamp column of the table (erosion of dry
     * lowland), which gives the land biome of the place.
     * <ul>
     * <li>A mangrove swamp away from the sea (no sea water within two cells of SeaReach): the table puts it in every warm flat
     * lowland at any moisture - a belt of mangroves hundreds of blocks wide against dunes (seed 8675309 X-8160 Z512, M -0.31).
     * Mangroves are a fringe of salt water: by the sea they stay, also on dry coasts (the Red Sea).</li>
     * <li>A swamp in a cold zone (T below SWAMP_COLD_T): green open water and swamp oaks against snowy taiga (seed
     * -3369862896743880 X-4384 Z3808).</li>
     * <li>A windswept savanna in a cool zone (T below WINDSWEPT_SAVANNA_T, where the plain savanna starts): windswept hills.</li>
     * <li>A meadow in a cold zone below the alpine belt (T below MEADOW_COLD_T, ground below ALPINE_LOW): flowering meadow
     * at Y85-105 against snowy taiga and ice spikes; snowy plains. Only in the frozen column (MEADOW_COLD_T = T -0.45, the
     * snow line of the lowland, SnowLine): with -0.35 a snowy plain stood in the cool zone beside a cherry grove of the
     * same climate (user 05.12, seed 7710162651633782106 X2099 Z10256).</li></ul> */
    public static final String REREAD = "reread";
    public static final double SWAMP_COLD_T = -.30, WINDSWEPT_SAVANNA_T = .20, MEADOW_COLD_T = -.45;
    static final Set<String> CORRECTED = Set.of("minecraft:mangrove_swamp", "minecraft:swamp", "minecraft:windswept_savanna", "minecraft:meadow");
    /** The correction of a source biome (null: none), REREAD or a native biome id. seaNear: sea water next to the column. */
    public static String correct(String source, double t, double ground, boolean seaNear) {
        return switch (source) {
            case "minecraft:mangrove_swamp" -> seaNear ? null : REREAD;
            case "minecraft:swamp" -> t < SWAMP_COLD_T ? (t >= MIRE_T0 ? MIRE : REREAD) : null;
            case "minecraft:windswept_savanna" -> t < WINDSWEPT_SAVANNA_T ? "minecraft:windswept_hills" : null;
            case "minecraft:meadow" -> t < MEADOW_COLD_T && ground < ALPINE_LOW ? "minecraft:snowy_plains" : null;
            default -> null;
        };
    }
    public static boolean corrected(String source) { return CORRECTED.contains(source); }
    /** The point the sea is looked for from: the column moved by up to SEA_WARP blocks of a smooth noise (period
     * SEA_WARP_PERIOD). SeaReach answers on a grid of 32 blocks, and the edge of the mangroves followed its cells in straight
     * steps of 32 blocks (lab check of the correction, seed 8675309 X-8160 Z512). */
    public static final double SEA_WARP = 28, SEA_WARP_PERIOD = 72;
    private static final GradientNoise WARP_X = new GradientNoise(0x77617270L), WARP_Z = new GradientNoise(0x7761727aL);
    public static int seaX(int x, int z) { return x + (int) Math.round(SEA_WARP * WARP_X.fractal(x, z, SEA_WARP_PERIOD, 2)); }
    public static int seaZ(int x, int z) { return z + (int) Math.round(SEA_WARP * WARP_Z.fractal(x, z, SEA_WARP_PERIOD, 2)); }

    /** Snowy biomes only where snow lies (audit of d1251369 items 1, 2, 5 and 9; user 08.12: "a clean error"). The belts
     * of the climate graph switch to their snowy rows at the lookup temperature T -0.15 from the conifer belt (Y168), but
     * snow lies by the snow line (SnowLine: below -0.45 there, rising to -0.15 by Y230): 44% of the grove and the snowy
     * slopes of seed -583920117 lay under rain - snow blocks of the surface with no snowfall and no snow layers round
     * them, the edge of the white the border of a biome. Hilltops of the cool zone were snowy plains without snow (seed
     * 7710162651633782106 X1500 Z11700), ice spikes stood on a mountain flank at Y175-185 against a snowless taiga (seed
     * -583920117 X-1430 Z-1620). A snowy biome where the snow line gives no snow at its ground becomes the same land
     * without the snow: the grove and the snowy taiga a spruce taiga, the snowy slopes and the snowy plains the tundra
     * of the mountains and of the polar edge, the snowy peaks bare stony peaks, a snowy beach a beach. Ice spikes are
     * a frozen lowland: on a mountain (ground from ICE_SPIKES_TOP) they are snowy slopes. The cold side keeps its
     * snowy biome; snow falling on a taiga under the snow line is weather, not a wrong biome. Returns null to keep the
     * source. cold: the snow line at the column's ground. */
    public static String snowLine(String source, double ground, boolean cold) {
        return switch (source) {
            case "minecraft:grove", "minecraft:snowy_taiga" -> cold ? null : "minecraft:taiga";
            case "minecraft:snowy_slopes", "minecraft:snowy_plains" -> cold ? null : TUNDRA;
            case "minecraft:ice_spikes" -> ground >= ICE_SPIKES_TOP ? (cold ? "minecraft:snowy_slopes" : TUNDRA) : cold ? null : TUNDRA;
            case "minecraft:frozen_peaks", "minecraft:jagged_peaks" -> cold ? null : "minecraft:stony_peaks";
            case "minecraft:snowy_beach" -> cold ? null : "minecraft:beach";
            default -> null;
        };
    }
    /** Whether snowLine may act on a source biome (the snow line is read only for these). */
    public static boolean snowy(String source) { return SNOWY.contains(source); }
    static final Set<String> SNOWY = Set.of("minecraft:grove", "minecraft:snowy_taiga", "minecraft:snowy_slopes", "minecraft:snowy_plains",
            "minecraft:ice_spikes", "minecraft:frozen_peaks", "minecraft:jagged_peaks", "minecraft:snowy_beach");
    /** Ground from which ice spikes are a mountain, not a frozen plain (the montane belt, SnowMassifCompiler.BELT_MONTANE). */
    public static final double ICE_SPIKES_TOP = 110;

    /** Broadleaf forests of the temperate column of the table on high cold ground (audits of c3dd6c0b: orange islands of
     * dappled forest with poplars, 400-3000 m2, in the mountain tundra of seed -583920117 X-632 Z-1424 and X-184 Z-888 at
     * Y170-176, spruce beside them at the same height). Where the zone temperature less the altitude cooling (SnowLine,
     * the lookup temperature without its dither) lies in the cold column (below HIGH_COLD_T) on ground from HIGH_COLD_GROUND,
     * the dither of the column border still put points of the temperate column there, and their middle rows are lowland
     * broadleaf forests. Such a cell takes the biome of the cold column's row: the driest (dappled forest, flower forest)
     * the open snowy plain, the humid ones the snowy taiga or, darkest, the taiga - and then the snow line decides (tundra or
     * taiga where no snow lies). */
    public static final Set<String> BROADLEAF = Set.of("minecraft:forest", "minecraft:flower_forest", "minecraft:birch_forest",
            "minecraft:old_growth_birch_forest", "minecraft:dark_forest", "minecraft:dappled_forest", "minecraft:pale_garden");
    public static final double HIGH_COLD_GROUND = 150, HIGH_COLD_T = -.13;
    public static String highCold(String source, double ground, double t) {
        if (ground < HIGH_COLD_GROUND || !BROADLEAF.contains(source) || SnowLine.effective(t, ground) >= HIGH_COLD_T) return null;
        return switch (source) {
            case "minecraft:dappled_forest", "minecraft:flower_forest" -> "minecraft:snowy_plains";
            case "minecraft:dark_forest", "minecraft:pale_garden" -> "minecraft:taiga";
            default -> "minecraft:snowy_taiga";
        };
    }

    /** Cells this far under the ground before the rivers keep the source biome (the cave layer answers below). */
    public static final double DEPTH = 12;

    /** Native biomes of the open lowland that a steppe or semi-desert replaces. */
    static final Set<String> LOWLAND = Set.of("minecraft:plains", "minecraft:sunflower_plains", "minecraft:savanna");
    /** Native biomes of the alpine belt of a warm mountain (above the treeline, below the nival peaks). */
    static final Set<String> ALPINE = Set.of("minecraft:meadow", "minecraft:snowy_slopes", "minecraft:grove", "minecraft:cherry_grove");
    /** Native forest biomes a montane cloud forest replaces. */
    static final Set<String> FOREST = Set.of("minecraft:jungle", "minecraft:sparse_jungle", "minecraft:bamboo_jungle", "minecraft:forest",
            "minecraft:flower_forest", "minecraft:birch_forest", "minecraft:old_growth_birch_forest", "minecraft:dark_forest");
    /** Biomes no land rule replaces: water, shores, caves and the mod's own cave biomes. */
    static final Set<String> KEEP = Set.of("minecraft:river", "minecraft:frozen_river", "minecraft:beach", "minecraft:snowy_beach",
            "minecraft:stony_shore", "minecraft:mushroom_fields", "minecraft:deep_dark", "minecraft:dripstone_caves", "minecraft:lush_caves",
            "minecraft:sulfur_caves", "freshgenerator:ice_caves", "freshgenerator:lava_tubes", "freshgenerator:magma_caves");

    /** Whether a land biome of the source (not ocean: an ocean source becomes land on islands, IslandBiomes) may be replaced by
     * some land rule: a biome search that wants a land biome of the mod reads the layer only where this holds. */
    public static boolean replaceable(String source) {
        return !KEEP.contains(source) && !BIOMES.contains(source);
    }

    /** Whether a climate rule may act on a source biome (the volcanic one acts on any land): the zone climate is read only
     * for these. */
    public static boolean climateSensitive(String source) {
        return LOWLAND.contains(source) || ALPINE.contains(source) || FOREST.contains(source) || CORRECTED.contains(source)
                || BOREAL.contains(source) || BROADLEAF.contains(source);
    }

    /** The land biome of a cell, or null to keep the source. source: the source biome id (after the island and coast layers);
     * ocean: whether it is an ocean biome; y: the cell's height; ground: the ground before the rivers; t, m: zone temperature
     * and regional moisture of the column; volcanic: Landforms.volcanicGround of the column. */
    public static String classify(String source, boolean ocean, double y, double ground, double t, double m, double volcanic) {
        if (y < ground - DEPTH || KEEP.contains(source) || BIOMES.contains(source)) return null;
        if (volcanic >= VOLCANIC_MIN && ground >= VOLCANIC_GROUND && t >= VOLCANIC_T && t < DESERT_T && m >= VOLCANIC_M) return ocean ? null : VOLCANIC_FIELD;
        if (ocean) return null;
        if (ALPINE.contains(source)) {
            // A low meadow in the polar band is open cold land like the plains there: tundra or cold steppe - the band
            // fell apart into patches of 40-70 blocks among meadows (audit of 971f0377, seed 4417733 X912 Z4544).
            if (ground < ALPINE_LOW && source.equals("minecraft:meadow") && t >= STEPPE_T0 && t < TUNDRA_T1)
                return m > steppeDry(t) ? TUNDRA : COLD_STEPPE;
            if (ground < ALPINE_LOW) return null;
            if (m <= HIGH_DRY && t >= DRY_BELT) return ARID_HIGHLANDS;
            if (m >= HIGH_WET && t >= TROPICAL_BELT && t < TROPICAL_TOP) return PARAMO;
            return null;
        }
        String high = highCold(source, ground, t);
        if (high != null) return high;
        if (FOREST.contains(source) && t >= TROPICAL_BELT && t < TROPICAL_TOP && m >= CLOUD_M && ground >= CLOUD_LOW) return CLOUD_FOREST;
        if (LOWLAND.contains(source)) {
            if (t >= SEMI_T0 && t < DESERT_T && m <= SEMI_M) return SEMI_DESERT;
            double dry = steppeDry(t);
            if (t >= STEPPE_T0 && t < STEPPE_T1 && m <= dry) return COLD_STEPPE;
            if (t >= STEPPE_T0 && t < TUNDRA_T1 && m > dry && ground < ALPINE_LOW) return TUNDRA;
        }
        return null;
    }
}
