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
 * <li><b>Arid highlands</b>: the alpine belt of warm dry mountains (T from WARM_MONTANE_T, M up to HIGH_DRY) - the puna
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
            TUNDRA = "freshgenerator:tundra", MIRE = "freshgenerator:mire",
            ALPINE_HEATH = "freshgenerator:alpine_heath", DRY_WOODLAND = "freshgenerator:dry_woodland",
            FEN = "freshgenerator:fen", MONSOON_FOREST = "freshgenerator:monsoon_forest";
    /** Every land biome of the mod, in the order of their unreachable points in the overworld list. */
    public static final List<String> BIOMES = List.of(VOLCANIC_FIELD, COLD_STEPPE, SEMI_DESERT, SALT_FLAT, ARID_HIGHLANDS, PARAMO, CLOUD_FOREST,
            TUNDRA, MIRE, ALPINE_HEATH, DRY_WOODLAND, FEN, MONSOON_FOREST);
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
     * one (T MIRE_LAND_T0..MIRE_T1). Relaxed from erosion 0.45 / M 0.05 in iter51 (audit of ac537af6: mire was 0.01% across
     * four seeds, 0% on two). */
    public static final double MIRE_LAND_T0 = -.55, MIRE_T1 = -.25, MIRE_M = .0, MIRE_EROSION = .24, MIRE_SLOPE = .06, MIRE_TOP = 110;
    static final Set<String> BOREAL = Set.of("minecraft:taiga", "minecraft:snowy_taiga", "minecraft:old_growth_pine_taiga",
            "minecraft:old_growth_spruce_taiga", "minecraft:plains", "minecraft:snowy_plains");
    public static boolean boreal(String source) { return BOREAL.contains(source); }
    public static boolean mire(String source, double t, double m, double ground, double erosion, double slope) {
        return BOREAL.contains(source) && t >= MIRE_LAND_T0 && t < MIRE_T1 && m >= MIRE_M && ground >= 63 && ground < MIRE_TOP
                && erosion >= MIRE_EROSION && slope <= MIRE_SLOPE;
    }
    /** Fen (minerotrophic lagg collar round swamps and mires; Rydin & Jeglum, The Biology of Peatlands): flat wet lowland
     * (ground up to FEN_MAX_GROUND, slope within FEN_SLOPE, M over FEN_M) in an erosion band FEN_BAND wide below the swamp
     * or mire threshold of its climate zone (iter51: smooths swamp/mire transitions into uplands and provides an intermediate
     * water colour). */
    public static final double FEN_MAX_GROUND = 70, FEN_SLOPE = .06, FEN_M = -.05;
    public static final double FEN_TEMP_E0 = .43, FEN_TEMP_E1 = .55, FEN_BOREAL_BAND = .12;
    static final Set<String> FEN_SOURCES = Set.of("minecraft:plains", "minecraft:sunflower_plains", "minecraft:forest",
            "minecraft:birch_forest", "minecraft:old_growth_birch_forest", "minecraft:taiga", "minecraft:snowy_taiga",
            "minecraft:meadow", "minecraft:savanna", "minecraft:windswept_hills");
    public static boolean fenSource(String source) { return FEN_SOURCES.contains(source); }
    public static boolean fen(String source, double t, double m, double ground, double erosion, double slope) {
        if (!FEN_SOURCES.contains(source) || ground < 63 || ground > FEN_MAX_GROUND || m <= FEN_M || slope > FEN_SLOPE) return false;
        if (t >= SWAMP_COLD_T && t < .20 && erosion >= FEN_TEMP_E0 && erosion < FEN_TEMP_E1) return true;
        if (t >= MIRE_LAND_T0 && t < MIRE_T1) return erosion >= MIRE_EROSION - FEN_BOREAL_BAND && erosion < MIRE_EROSION;
        return false;
    }
    /** Truly arid, hot semi-desert and high rain-shadow basin biomes that may carry an evaporite salt flat (playa;
     * Rosen 1994, Shaw & Bryant 2011; Aridity Index < 0.20): deserts, badlands, hot semi-desert and arid highlands —
     * never cool/green savanna bordering temperate forests or cherry groves (iter52, seed -489308935095465807
     * X-828 Z-722, T=0.219; iter51 already excluded bamboo_jungle and forest). */
    static final Set<String> SALT_FLAT_HOSTS = Set.of("minecraft:desert", "minecraft:badlands", "minecraft:eroded_badlands",
            "minecraft:wooded_badlands", SEMI_DESERT, ARID_HIGHLANDS);
    public static boolean saltFlatHost(String id) { return SALT_FLAT_HOSTS.contains(id); }
    /** Whether a dry closed basin's climate is arid enough to form an evaporite playa (salt flat): true arid zones
     * (desert/badlands whose rim is not altitude-cooled into humid green savanna), the dry hot semi-desert margin
     * (never humid dry-belt savanna), or high dry rain-shadow basins (iter53 R3-1). */
    public static boolean playaClimate(double arid, double semi, double zoneT, double moisture, double height) {
        if (arid >= 0.5) {
            return moisture <= SEMI_M + 2 * DITHER_M || SnowLine.effective(zoneT, height + 20) >= DESERT_T + DITHER_T;
        }
        if (semi >= 0.5) {
            if (zoneT >= SEMI_T0 - 2 * DITHER_T && moisture <= SEMI_M + 2 * DITHER_M) return true;
            if (zoneT >= SEMI_BELT_T - 2 * DITHER_T && moisture <= SEMI_BELT_M) return true;
        }
        return zoneT >= DRY_BELT - 2 * DITHER_T && moisture <= HIGH_DRY + 2 * DITHER_M && height >= ALPINE_LOW - DITHER_H;
    }

    public static final double VOLCANIC_MIN = .5, VOLCANIC_T = -.10, VOLCANIC_GROUND = 62;
    public static final double STEPPE_T0 = -.45, STEPPE_T1 = .12, STEPPE_M = -.18;
    /** Upper altitude of the cold steppe and lower altitude of the subalpine heath (iter51: cold steppe had no ceiling and
     * climbed to Y203 beside cherry_grove and arid_highlands, reaching 10.8% of seed 71492836510293). */
    public static final double STEPPE_TOP = 140, HEATH_LOW = 140;
    /** The steppe needs a warm summer: colder than TUNDRA_T1 a dry plain is the dry tundra of the polar edge unless it is
     * much drier - the moisture limit falls by up to STEPPE_POLAR_DRY over STEPPE_POLAR_SPAN of temperature. With one limit
     * for both, dips of the regional moisture 0.01-0.03 under it left islands of cold steppe 80-100 blocks across in the
     * tundra (audit of ef0fbd02, seed 2026120477 X1300 Z-3200). */
    public static final double STEPPE_POLAR_DRY = .12, STEPPE_POLAR_SPAN = .08;
    /** The moisture limit of the cold steppe at zone temperature t. */
    public static double steppeDry(double t) {
        return STEPPE_M - STEPPE_POLAR_DRY * Math.clamp((TUNDRA_T1 - t) / STEPPE_POLAR_SPAN, 0, 1);
    }
    /** Semi-desert: dry margin before desert and badlands (iter51: widened from T 0.40 / M -0.15 and extended to
     * savanna_plateau and windswept_savanna + the dry_belt zone from BELT_FULL 0.49; iter53 A-2: gate SEMI_BELT_T by
     * moisture SEMI_BELT_M so humid dry-belt savanna at M > 0 transitions via monsoon_forest -> dry_woodland ->
     * semi_desert (from SEMI_HUMID_T) instead of colliding directly with sparse_jungle). */
    public static final double SEMI_T0 = .44, DESERT_T = .55, SEMI_M = -.10, SEMI_BELT_T = .49, SEMI_BELT_M = 0.0, SEMI_HUMID_T = .525;
    /** Dry woodland (Mediterranean woodland/scrub ecotone, Olson 2001 Biome 12 / Holdridge): warm-temperate to warm
     * semi-dry bridge between green forest/plains and dry savanna/badlands (iter51). */
    public static final double DRY_WOOD_T0 = .16, DRY_WOOD_T1 = .49, DRY_WOOD_TOP = 150;
    public static final double DRY_WOOD_M_WET = -.04, DRY_WOOD_M_DRY = -.17;
    /** Monsoon / seasonal subtropical forest (Murphy & Lugo 1986; Holdridge): bridges temperate broadleaf forests and dry
     * savanna/dry_woodland into tropical rainforest below the cloud-forest belt (iter51: 1112 edges of forest|jungle and
     * straight savanna|jungle wall at seed -6291847362051 X5152 Z-2250). */
    public static final double MONSOON_T0 = .17, MONSOON_T1 = .52, MONSOON_T_WARM = .25, MONSOON_TOP = 155;
    public static final double MONSOON_M_LO = -.04, MONSOON_M_HI = .08, MONSOON_BELT_T = .44;
    /** DRY_BELT marks the cool margin of the dry region. The warmer arid highlands use WARM_MONTANE_T.
     * The earlier cold cutoff collided with frozen peaks and cherry groves on seed 71492836510293 at X-5440 Z-1760.
     * Paramo caps humid tropical peaks above cloud forest from PARAMO_LOW. */
    public static final double DRY_BELT = .15, TROPICAL_BELT = .35, HIGH_DRY = -.10, HIGH_WET = .10;
    public static final double CLOUD_M = .05, CLOUD_LOW = 112, PARAMO_LOW = 196;
    /** The alpine belts start from ALPINE_LOW (ground): meadows and cherry groves of low hills are no alpine belt (review of
     * 03.12: 62% of the arid highlands of one seed lay at Y60-119, bare coarse soil among flowering plains). The tropical belts
     * end at the desert zone (TROPICAL_TOP): the regional moisture there is no measure of the zone's dryness, and dry
     * plateaus of a desert zone became cloud forest (seed 8675309 X-11776 Z-4480, 19% of the window). */
    public static final double ALPINE_LOW = 160, TROPICAL_TOP = .52;
    public static final String SAVANNA_PLATEAU = "minecraft:savanna_plateau";
    private static final double DRY_MONTANE_LOW = 112, WARM_MONTANE_T = .20;
    private static final double WARM_WOOD_TOP = 168, WOODLAND_MEADOW_LOW = 180;

    // Both sides of the woodland moisture boundary share a ceiling. Fade back to the
    // original ceiling at the semi-desert fringe, which has its own mountain rules.
    private static double woodlandTop(double t) {
        double warmth = Math.min((t - WARM_MONTANE_T) / (TROPICAL_BELT - WARM_MONTANE_T),
                (SEMI_T0 - t) / (SEMI_T0 - TROPICAL_BELT));
        return DRY_WOOD_TOP + (WARM_WOOD_TOP - DRY_WOOD_TOP) * Math.clamp(warmth, 0, 1);
    }

    // Both the montane and alpine rows must agree about the rain shadow. The semi-desert
    // fringe starts at HIGH_DRY. Cooler regions require a stronger moisture deficit.
    private static boolean isDryMountainClimate(double t, double m) {
        return t >= WARM_MONTANE_T && m <= HIGH_DRY
                && (t >= SEMI_T0 || m < DRY_WOOD_M_DRY - Math.max(0, TROPICAL_BELT - t));
    }

    /**
     * The native montane table adds orographic moisture on the cool side of its local T=0.20
     * boundary. In a strong rain shadow this can insert a ribbon of wet forest between two dry
     * belts on a single slope. Decide the belt using the regional climate and the existing,
     * smoothed, dithered elevation. Cooler regions require a larger moisture deficit.
     * Return null outside the dry core so that genuine montane forest and local habitats survive.
     */
    public static String dryMountain(String source, double alt, double t, double m) {
        if (alt < DRY_MONTANE_LOW || t >= DESERT_T || !isDryMountainClimate(t, m)) return null;
        return switch (source) {
            case "minecraft:stony_peaks" -> alt >= ALPINE_LOW ? ARID_HIGHLANDS : null;
            case "minecraft:forest", "minecraft:plains", "minecraft:sunflower_plains",
                    "minecraft:cherry_grove", "minecraft:meadow", SAVANNA_PLATEAU, "minecraft:savanna" -> {
                if (alt >= ALPINE_LOW) yield ARID_HIGHLANDS;
                if (t >= SEMI_T0) yield SEMI_DESERT;
                yield source.equals("minecraft:savanna") || source.equals(SAVANNA_PLATEAU) ? null : SAVANNA_PLATEAU;
            }
            default -> null;
        };
    }
    /** Borders of the climate rules are dithered by a three-octave noise (DITHER_PERIOD blocks): the zone fields change by
     * 0.0004 a block, and a small dither left 288-block E-W runs along semi_desert|savanna (iter53 A-4, seed -294716385042). */
    public static final double DITHER_M = .042, DITHER_T = .032, DITHER_PERIOD = 224;
    private static final GradientNoise DITHER_A = new GradientNoise(0x6c616e64L), DITHER_B = new GradientNoise(0x62696f6dL);
    /** Offsets of the regional moisture and the zone temperature for the rules at (x, z). */
    public static double ditherM(int x, int z) { return DITHER_M * DITHER_A.fractal(x, z, DITHER_PERIOD, 3); }
    public static double ditherT(int x, int z) { return DITHER_T * DITHER_B.fractal(x, z, DITHER_PERIOD, 3); }
    /** Altitude boundary jitter (one octave, period DITHER_H_PERIOD, ~+-13 blocks): removes knife-edge horizontal contours
     * at ALPINE_LOW, STEPPE_TOP, HEATH_LOW, CLOUD_LOW and PARAMO_LOW without introducing cell ripple (iter51, AGENTS.md). */
    public static final double DITHER_H = 18, DITHER_H_PERIOD = 96;
    private static final GradientNoise DITHER_H_NOISE = new GradientNoise(0x68656967L);
    public static double ditherH(int x, int z) { return DITHER_H * DITHER_H_NOISE.value(x / DITHER_H_PERIOD, z / DITHER_H_PERIOD); }
    /** The edge of a volcanic field is dithered by DITHER_V of the volcanic weight (period DITHER_V_PERIOD): its threshold drew
     * an almost perfect circle of 0.6-1.4 km (biome-neighbourhood audit of 379a0822, seed 2603793737599284 X-9421 Z-15422). A
     * volcanic field needs a zone that is neither the desert zone (below DESERT_T) nor dry (from VOLCANIC_M): in a desert it
     * was a circle of grass and ash among the dunes and badlands (same audit; the regional moisture rises over the edifice to
     * -0.01, so the zone decides); there the cones keep the desert round them with their own basalt and scoria. */
    public static final double DITHER_V = .20, DITHER_V_PERIOD = 96, VOLCANIC_M = -.20;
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
    /** Swamps stay in actual lowland (post-landform ground <= SWAMP_TOP): ClimateNicheCompiler capped erosion on
     * pre-landform coherent/height, so hills lifted minecraft:swamp up to Y88 with thousands of mushrooms on dry slopes
     * (iter51, seed -6291847362051 X6000 Z4900). Between SWAMP_TOP and SWAMP_FEN_TOP they become fen; higher, reread. */
    public static final double SWAMP_TOP = 68, SWAMP_FEN_TOP = 72;
    static final Set<String> CORRECTED = Set.of("minecraft:mangrove_swamp", "minecraft:swamp", "minecraft:windswept_savanna", "minecraft:meadow");
    /** The correction of a source biome (null: none), REREAD or a native biome id. seaNear: sea water next to the column. */
    public static String correct(String source, double t, double ground, boolean seaNear) {
        return switch (source) {
            case "minecraft:mangrove_swamp" -> seaNear ? null : REREAD;
            case "minecraft:swamp" -> t < SWAMP_COLD_T ? (t >= MIRE_T0 ? MIRE : REREAD)
                    : ground > SWAMP_TOP ? (ground <= SWAMP_FEN_TOP ? FEN : REREAD) : null;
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
        return snowLine(source, ground, cold, -0.5);
    }
    /** Snow-line biome substitution using zone temperature t: polar lowlands without snow stay tundra (permafrost), while
     * snowless mountain flanks and warmer subalpine belts become alpine_heath (Korner 2003 treeline ecotone) instead of
     * polar tundra next to cherry_grove and dappled_forest (iter51, seed 71492836510293 X-5440 Z-1760). */
    public static String snowLine(String source, double ground, boolean cold, double t) {
        boolean polarLowland = t < TUNDRA_T1 + 0.03 && ground < HEATH_LOW;
        return switch (source) {
            case "minecraft:grove", "minecraft:snowy_taiga" -> cold ? null : "minecraft:taiga";
            case "minecraft:snowy_slopes", "minecraft:snowy_plains" -> cold ? null : (polarLowland ? TUNDRA : ALPINE_HEATH);
            case "minecraft:ice_spikes" -> ground >= ICE_SPIKES_TOP
                    ? (cold ? "minecraft:snowy_slopes" : ALPINE_HEATH)
                    : (cold ? null : (t < TUNDRA_T1 + 0.03 ? TUNDRA : ALPINE_HEATH));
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

    /** Normal surface skin, also used by the independent playa and structure checks. */
    public static final double DEPTH = 12;

    /** The quart centre beside a steep face can be several cells below the smoothed floor.
     * Allow one extra cell in foothills and four in highlands. Keep the same hosts and
     * lower limit. Measure against the carved floor, independently of coast, playa and caves. */
    public static boolean mountainSkin(String id, int y, double floor) {
        double extra = floor < HEATH_LOW ? 4 : 16;
        if (y < DRY_MONTANE_LOW || y < floor - (DEPTH + extra)) return false;
        return switch (id) {
            case "minecraft:forest", "minecraft:plains", "minecraft:sunflower_plains", "minecraft:meadow",
                    "minecraft:cherry_grove", "minecraft:grove", "minecraft:snowy_slopes", "minecraft:frozen_peaks",
                    "minecraft:jagged_peaks", "minecraft:stony_peaks", "minecraft:savanna", SAVANNA_PLATEAU -> true;
            default -> false;
        };
    }

    /** Dry foothills with a cold summit are not a warm desert. Use the existing upper
     * broadleaf limit for *both* sides of the treeline, independent of the local ridge sign.
     * Include the cool fringe of the dithered dry belt. True peaks keep their rock/ice rules.
     * The caller checks the configured snow line over this belt before exposing either cover. */
    public static String coolMountain(String source, double ground, double t, double m) {
        if (ground < 175 || t < DRY_BELT - DITHER_T || t >= WARM_MONTANE_T || m > HIGH_DRY) return null;
        return switch (source) {
            case "minecraft:forest", "minecraft:plains", "minecraft:cherry_grove",
                    "minecraft:meadow", "minecraft:grove", "minecraft:snowy_slopes" ->
                    SnowLine.effective(t, ground) < HIGH_COLD_T ? ALPINE_HEATH : "minecraft:forest";
            default -> null;
        };
    }

    /** Native biomes of the open lowland that a steppe or tundra replaces. */
    static final Set<String> LOWLAND = Set.of("minecraft:plains", "minecraft:sunflower_plains", "minecraft:savanna");
    /** Open dry warm biomes that semi-desert replaces before desert/badlands (includes savanna plateaus & windswept). */
    static final Set<String> SEMI_HOSTS = Set.of("minecraft:plains", "minecraft:sunflower_plains",
            "minecraft:savanna", "minecraft:savanna_plateau", "minecraft:windswept_savanna");
    /** Temperate/warm forests and plains that dry_woodland bridges toward savanna and badlands. */
    static final Set<String> DRY_WOOD_FOREST = Set.of("minecraft:forest", "minecraft:flower_forest",
            "minecraft:birch_forest", "minecraft:old_growth_birch_forest", "minecraft:plains", "minecraft:sunflower_plains");
    static final Set<String> DRY_WOOD_SAVANNA = Set.of("minecraft:savanna", "minecraft:savanna_plateau", "minecraft:windswept_savanna");
    /** Forests that monsoon_forest bridges between temperate broadleaf / savanna and tropical rainforest. */
    static final Set<String> MONSOON_SOURCES = Set.of("minecraft:forest", "minecraft:birch_forest",
            "minecraft:old_growth_birch_forest", "minecraft:dark_forest", "minecraft:flower_forest",
            "minecraft:sparse_jungle", "minecraft:jungle", "minecraft:bamboo_jungle");
    /** Native biomes of the alpine belt of a warm mountain (above the treeline, below the nival peaks). */
    static final Set<String> ALPINE = Set.of("minecraft:meadow", "minecraft:snowy_slopes", "minecraft:grove", "minecraft:cherry_grove");
    /** Native forest biomes a montane cloud forest replaces. */
    static final Set<String> FOREST = Set.of("minecraft:jungle", "minecraft:sparse_jungle", "minecraft:bamboo_jungle", "minecraft:forest",
            "minecraft:flower_forest", "minecraft:birch_forest", "minecraft:old_growth_birch_forest", "minecraft:dark_forest");
    /** Biomes no land rule replaces: water, shores, caves and the mod's own cave biomes. */
    static final Set<String> KEEP = Set.of("minecraft:river", "minecraft:frozen_river", "minecraft:beach", "minecraft:snowy_beach",
            "minecraft:stony_shore", "minecraft:mushroom_fields", "minecraft:deep_dark", "minecraft:dripstone_caves", "minecraft:lush_caves",
            "minecraft:sulfur_caves", "minecraft:ice_caves", "freshgenerator:ice_caves", "freshgenerator:lava_tubes", "freshgenerator:magma_caves");

    /** Whether a land biome of the source (not ocean: an ocean source becomes land on islands, IslandBiomes) may be replaced by
     * some land rule: a biome search that wants a land biome of the mod reads the layer only where this holds. */
    public static boolean replaceable(String source) {
        return !KEEP.contains(source) && !BIOMES.contains(source);
    }

    /** Whether a climate rule may act on a source biome (the volcanic one acts on any land): the zone climate is read only
     * for these. */
    public static boolean climateSensitive(String source) {
        return LOWLAND.contains(source) || SEMI_HOSTS.contains(source) || ALPINE.contains(source) || FOREST.contains(source)
                || CORRECTED.contains(source) || BOREAL.contains(source) || BROADLEAF.contains(source)
                || FEN_SOURCES.contains(source) || source.equals("minecraft:stony_peaks");
    }

    /** The land biome of a cell, or null to keep the source (without vertical dither, for unit tests). */
    public static String classify(String source, boolean ocean, double y, double ground, double t, double m, double volcanic) {
        return classify(source, ocean, y, ground, ground, t, m, volcanic);
    }
    /** The land biome of a cell, or null to keep the source. source: the source biome id (after the island and coast layers);
     * ocean: whether it is an ocean biome; y: the cell's height; ground: raw ground before rivers (minus tower rise for
     * depth check); alt: dithered altitude (ground - towerRise + ditherH) for smooth mountain-belt boundaries; t, m: zone
     * temperature and regional moisture of the column; volcanic: Landforms.volcanicGround of the column. */
    public static String classify(String source, boolean ocean, double y, double ground, double alt, double t, double m, double volcanic) {
        return y < ground - DEPTH ? null : classifySurface(source, ocean, ground, alt, t, m, volcanic);
    }

    /** The caller has checked depth against the carved valley floor, independently of belt height. */
    public static String classifySurface(String source, boolean ocean, double ground, double alt, double t, double m, double volcanic) {
        return classifySurface(source, ocean, ground, alt, t, m, volcanic, true);
    }

    public static String classifySurface(String source, boolean ocean, double ground, double alt, double t, double m,
                                         double volcanic, boolean mountainBelts) {
        if (KEEP.contains(source) || BIOMES.contains(source)) return null;
        if (volcanic >= VOLCANIC_MIN && ground >= VOLCANIC_GROUND && t >= VOLCANIC_T && t < DESERT_T && m >= VOLCANIC_M) return ocean ? null : VOLCANIC_FIELD;
        if (ocean) return null;
        // Paramo caps humid tropical peaks above cloud forest (iter51: accepts FOREST and stony_peaks too, checked before cloud_forest).
        if (alt >= PARAMO_LOW && m >= HIGH_WET && t >= TROPICAL_BELT && t < TROPICAL_TOP
                && (ALPINE.contains(source) || FOREST.contains(source) || source.equals("minecraft:stony_peaks")))
            return PARAMO;
        if (mountainBelts) {
            String cool = coolMountain(source, ground, t, m);
            if (cool != null) return cool;
        }
        String high = highCold(source, ground, t);
        if (high != null) return high;
        String dryBelt = dryMountain(source, alt, t, m);
        if (dryBelt != null) return dryBelt;
        if (ALPINE.contains(source)) {
            // A low meadow in the polar band is open cold land like the plains there: tundra or cold steppe - the band
            // fell apart into patches of 40-70 blocks among meadows (audit of 971f0377, seed 4417733 X912 Z4544).
            if (alt < HEATH_LOW && source.equals("minecraft:meadow") && t >= STEPPE_T0 && t < TUNDRA_T1)
                return m > steppeDry(t) ? TUNDRA : COLD_STEPPE;
            if (alt >= ALPINE_LOW && isDryMountainClimate(t, m)) return ARID_HIGHLANDS;
            if (alt >= ALPINE_LOW && m >= HIGH_WET && t >= TROPICAL_BELT && t < TROPICAL_TOP) return PARAMO;
            if (alt >= 175 && source.equals("minecraft:meadow") && t < 0) return ALPINE_HEATH;
            return null;
        }
        if (FOREST.contains(source) && t >= TROPICAL_BELT && t < TROPICAL_TOP && m >= CLOUD_M && alt >= CLOUD_LOW) return CLOUD_FOREST;
        if (SEMI_HOSTS.contains(source) && t >= DESERT_T && m <= SEMI_M) {
            return alt >= ALPINE_LOW ? ARID_HIGHLANDS : SEMI_DESERT;
        }
        if (SEMI_HOSTS.contains(source) && t >= SEMI_T0 && t < DESERT_T) {
            if (m <= SEMI_M || (t >= SEMI_BELT_T && m <= SEMI_BELT_M) || t >= SEMI_HUMID_T) return SEMI_DESERT;
            if (!source.equals("minecraft:plains") && !source.equals("minecraft:sunflower_plains")) {
                if (alt < MONSOON_TOP && t < .50 && m > .02) return MONSOON_FOREST;
                if (alt < DRY_WOOD_TOP) return DRY_WOODLAND;
                if (t < TROPICAL_TOP && m >= CLOUD_M && alt >= CLOUD_LOW) return CLOUD_FOREST;
            }
        }
        // Dry woodland ecotone (Mediterranean scrub/woodland between temperate forest/plains and dry savanna/badlands).
        if (t >= DRY_WOOD_T0 && t < DRY_WOOD_T1 && m >= DRY_WOOD_M_DRY && m <= DRY_WOOD_M_WET
                && (DRY_WOOD_FOREST.contains(source) || DRY_WOOD_SAVANNA.contains(source))) {
            // The common woodland ecotone reaches the next montane belt on warm slopes.
            // Keep its existing lower edge and use the same height noise as the alpine belt.
            if (alt < woodlandTop(t)) return DRY_WOODLAND;
        }
        // Humid savanna cells (including windswept_savanna, from T=0.20) at the edge of tropical rainforest bridge via
        // monsoon_forest / dry_woodland / cloud_forest instead of letting bare savanna touch jungle (iter53 A-2 & R1-1).
        if (DRY_WOOD_SAVANNA.contains(source) && t >= WINDSWEPT_SAVANNA_T && t < SEMI_HUMID_T && m > DRY_WOOD_M_WET) {
            if (alt < MONSOON_TOP && t < .50 && m > MONSOON_M_HI) return MONSOON_FOREST;
            if (alt < DRY_WOOD_TOP) return DRY_WOODLAND;
            if (t >= TROPICAL_BELT && t < TROPICAL_TOP && m >= CLOUD_M && alt >= CLOUD_LOW) return CLOUD_FOREST;
            if (alt < woodlandTop(t)) return DRY_WOODLAND;
        }
        // Above a moist woodland shoulder the open summit still receives precipitation.
        // Preserve the cloud/monsoon rules above and the dry savannas beyond this belt.
        if (mountainBelts && (source.equals("minecraft:savanna") || source.equals(SAVANNA_PLATEAU))
                && t >= DRY_WOOD_T0 && t < SEMI_T0 && m >= DRY_WOOD_M_DRY && alt >= woodlandTop(t))
            return alt >= WOODLAND_MEADOW_LOW ? "minecraft:meadow" : "minecraft:plains";
        // Monsoon / seasonal subtropical forest: warm middle-humidity band, the cool T=0.17..0.25 forest/jungle
        // transition (up to MONSOON_TOP below cloud_forest), and broadleaf strips squeezed along the dry_belt edge.
        if (MONSOON_SOURCES.contains(source) && alt < MONSOON_TOP && t >= MONSOON_T0 && t < MONSOON_T1) {
            if (t >= .20 && m > MONSOON_M_LO && m <= MONSOON_M_HI) return MONSOON_FOREST;
            if (t < MONSOON_T_WARM && m > MONSOON_M_HI) return MONSOON_FOREST;
            if (t >= MONSOON_BELT_T && m > MONSOON_M_HI && BROADLEAF.contains(source)) return MONSOON_FOREST;
        }
        if (LOWLAND.contains(source)) {
            double dry = steppeDry(t);
            if (t >= STEPPE_T0 && t < STEPPE_T1 && m <= dry && alt < STEPPE_TOP) return COLD_STEPPE;
            if (t >= STEPPE_T0 && t < TUNDRA_T1 && m > dry && alt < HEATH_LOW) return TUNDRA;
            if (!source.equals("minecraft:savanna") && t < STEPPE_T1 && alt >= HEATH_LOW) return ALPINE_HEATH;
        }
        return null;
    }
}
