package dev.freshgenerator.core;

/** Mountain ranges of the current world (user request 26.11: "realistic ranges and high mountains instead of single
 * mountains standing in a field"; 02.12: "large long ranges instead of compact massifs"). Shared constants of the
 * emitted density graph and its tests.
 * <p>Measured before the first change (12 km windows, eight seeds, builds 0.9.0 and 474b62aa alike, vanilla too): land
 * above Y130 was split into 60-150 separate spots per 100 km2, the largest 0.2-1.7 km2. The first model (26.11) ran
 * ranges along the zero lines of an isotropic noise; those lines close into rings, so through-gaps every few kilometres
 * had to open the closed basins, and with a crest height that changed every kilometre the ranges fell apart above Y130
 * into massifs of 2-6 km2 and 2-7 km (audit 01.12, seven seeds).
 * <p>Model (a game-scale analogue of a fold-and-thrust belt, not a tectonic simulation):
 * <ul>
 * <li><b>Strike.</b> Each world has a structural grain: a direction from two noise values at fixed points (a function
 * of the seed). Ranges run along it; across-strike and along-strike coordinates are read from exact block coordinates
 * (two clamped gradients per axis).</li>
 * <li><b>Phase.</b> f = across + bend + meander. The bend (tens of kilometres along strike, 200 km across) turns the
 * regional direction slowly, by 10-40 degrees; the meander gives the single ranges their sinuosity. Both change so
 * slowly across strike that f always grows across strike (BEND x BEND_SLOPE / BEND_ACROSS + MEANDER x ... < 1): the
 * level lines of f are long open curves that never close.</li>
 * <li><b>Axes.</b> The ranges follow the integer level lines of a stripe phase, a slowly modulated multiple of f: level
 * lines of f, so long, nearly parallel, never rings - no closed basin between ranges, which the drainage model would
 * fill to the lowest col. The distance to the axis is measured in blocks: |s - round(s)| / |grad s|. Midway between two
 * axes the range and its belt are gone (VALLEY_FULL..VALLEY_OUT of the stripe): an open valley, however the bends crowd
 * the axes.</li>
 * <li><b>Along the range.</b> Each range reads its own row of the along-strike noises: activity (tens of kilometres on,
 * then it plunges), width, crest height (changes over 10 km), summits and passes (every 0.5-1 km), the wander of the crest
 * line, the lean (one flank steeper than the other), water gaps. They are functions of the along-strike coordinate, so
 * they hold over the whole cross section: neighbouring ranges differ, a pass is a valley down both flanks and closes no
 * hollow, a gap cuts the whole range. Passes stay 30-55 blocks below the summits, not down to the lowland. The ranges
 * stop at the beach band: seas cut them, as the coast does real ranges.</li>
 * <li><b>Water gaps.</b> Valleys across the whole range, wide and V-shaped, down to the lowland: rare on uplands,
 * several times more frequent where the range stands on a native lowland, whose drainage it would dam; partial cuts
 * are low passes.</li>
 * <li><b>Cross section.</b> Height falls from a sharp crest over a concave flank to wide foothills at 1.65 half-widths;
 * the half-width (760-1060 blocks, one flank up to a quarter wider) narrows where the range dies out.</li>
 * <li><b>Single mountains.</b> The older erosion/ridge mountain uplift keeps its full height on the crests and falls
 * to 35% at the foot of the ranges and away from them: isolated knobs in the plains become hills; snow massifs of the
 * cold cores stay.</li>
 * </ul>
 * The range shape is read from a 32-block lattice with cubic interpolation (freshgenerator:lattice). */
public final class MountainRanges {
    private MountainRanges() { }
    /** Block coordinates are read exactly up to this distance from the origin (two clamped gradients per axis, whose
     * values the game limits to +-10^6: they give the coordinate divided by COORDINATE_SCALE, a power of two). */
    public static final int COORDINATE_LIMIT = 30_000_000;
    public static final double COORDINATE_SCALE = 32;
    /** Strike direction: one noise read at two fixed points (blocks) - two values of the seed, normalised. */
    public static final int DIRECTION_OCTAVE = -6;
    public static final double[] DIRECTION_A = {1031.5, -2207.25}, DIRECTION_B = {-6143.75, 4519.5};
    /** Bend of the strike: amplitude (blocks) and the stretch of its noise across and along strike. */
    public static final int BEND_OCTAVE = -13;
    public static final double BEND = 15000, BEND_ACROSS = 24, BEND_ALONG = 5;
    /** Meander of the single ranges: amplitude (blocks) and stretches. */
    public static final int MEANDER_OCTAVE = -11;
    public static final double MEANDER = 600, MEANDER_ACROSS = 6, MEANDER_ALONG = 2;
    /** Largest gradient of a one-octave noise per block, in units of 2 pi / wavelength (measured: 0.505 along one axis,
     * 0.58 in any direction over 10^5 samples); the phase stays monotonic across strike while
     * 2 pi x MAX_SLOPE x (BEND / (BEND_ACROSS x 2^-BEND_OCTAVE) + MEANDER / (MEANDER_ACROSS x 2^-MEANDER_OCTAVE)) < 1. */
    public static final double MAX_SLOPE = .58;
    /** Axes: the integer level lines of the stripe phase s = f / AXIS_SPACING + AXIS_SHIFT + AXIS_MODULATION n(f /
     * AXIS_STRETCH), a one-octave noise of the phase alone. ds/df stays within (1 +- stripeSlopeMargin()) / AXIS_SPACING,
     * so neighbouring axes are 5.5-12 km apart in phase (about 4 km where the bends crowd them), never closer. The first
     * form (zero lines of a noise of the phase) had axes as close as a few hundred blocks where the noise only dipped
     * through zero; as twin ranges they enclosed narrow flat troughs that the drainage model filled for kilometres (seed
     * -1740700711831291 X4060 Z5897: 1.35 km2 between crests 2 km apart), and with only every other axis carrying a range
     * the mountains thinned out (land above Y130: 10.0% -> 8.4% of the land on the seven audit seeds). A spacing of 5 km
     * left no room for the valleys: 15.6% of the land above Y130, range bodies on 37% of the land, more lakes on them. */
    public static final int AXIS_OCTAVE = -13, AXIS_OCTAVES = 1;
    public static final double AXIS_SPACING = 7600, AXIS_SHIFT = .95, AXIS_MODULATION = .22, AXIS_STRETCH = 2;
    /** Finite-difference step of the axis gradient (blocks). */
    public static final double GRADIENT_STEP = 48;
    /** The open valley between two ranges: the range and its belt keep their full height up to VALLEY_FULL of the way to
     * the midline (stripe phase; the midline is 0.5) and are gone from VALLEY_OUT. The row of the noises changes at the
     * midline: without the fade the belt weight jumped there by up to 0.8 (the older mountains with it, along a straight
     * line). */
    public static final double VALLEY_FULL = .36, VALLEY_OUT = .47;
    /** Row of the along-strike noises of each range (stripe index x RANGE_ROW blocks of noise space: independent
     * neighbours). A belt-wide activity (13 km across strike) switched groups of neighbouring ranges off together: a
     * 16 km window could keep its land without a range (seed 1691630830430811: land above Y130 9.9% -> 1.5-3.1%). */
    public static final double RANGE_ROW = 23_456.5;
    /** Activity: noise octave, the stretch along strike and the smooth band of the noise over which a range comes to
     * full strength. */
    public static final int ACTIVITY_OCTAVE = -13;
    public static final double ACTIVITY_ALONG = 5, ACTIVITY_IN = -.65, ACTIVITY_FULL = -.20;
    /** Coast: a range ends where the sea is near. The share of sea (continentalness below SEA_NONE, all of it below SEA_FULL)
     * in the square of (2 COAST_BLUR + 1) nodes of COAST_LATTICE blocks (about 900 blocks across) fades it: full up to
     * SEA_IN, gone from SEA_OUT, a fade of 250-400 blocks along a straight coast. The point value of the continentalness
     * followed every inlet and every inland dip: on seed 2026112201 (X2892 Z4056) a dip to -0.13 in the axis of a range cut
     * a round hole 87 blocks deep into it (a lake at Y151 in the middle of the mountains; without the range a pond 13 deep),
     * and where a coast is steep the range ended as a wall (audit 02.12: 1.5% of the belt steeper than 1 against 0.6% of
     * the former build, 70% of that at the coast mask). Earlier forms: the general land mask (0 at -0.15, half at 0, full at
     * 0.13) melted the ranges over the coastal lowlands, which already stand at Y64-74 (continentalness -0.15..0.10): on seed
     * 656023301501852 a third of the range crests lay there. */
    public static final int COAST_LATTICE = 128, COAST_BLUR = 3;
    public static final double SEA_FULL = -.24, SEA_NONE = -.16, SEA_IN = .06, SEA_OUT = .34;
    /** Distance to the shore (blocks, from the contour SHORE_LEVEL of the continentalness smoothed over about 200 blocks): the
     * range rises from it no steeper than SHORE_SLOPE, SHORE_GAP blocks inland of the contour on. The sea floor is capped
     * below the sea from -0.19 on: an uplift that reached it would stand as a wall on the water's edge. The distance is
     * warped by SHORE_WARP blocks of the spur noise: the slope of a range round a round inland sea is not a bowl. */
    public static final int SHORE_LATTICE = 64, SHORE_BLUR = 1;
    public static final double SHORE_LEVEL = -.19, SHORE_SLOPE = .9, SHORE_GAP = 20, SHORE_WARP = 70;
    /** High ground in the beach band (continentalness below -0.05, uplift of a range RAISE_FROM..RAISE_FULL blocks) takes the
     * climate of the land behind it, not beaches and stony shores: biome continentalness raised to RAISE_TO. */
    public static final double RAISE_FROM = 3, RAISE_FULL = 12, RAISE_TO = -.05;
    /** Half-width (blocks): BASE + SPREAD x width field, scaled by (TAPER + (1 - TAPER) x activity): 760-1060 blocks, so
     * that ranges 7-8 km apart keep a wide valley between their foothills. */
    public static final int WIDTH_OCTAVE = -11;
    public static final double WIDTH_ALONG = 3, WIDTH_BASE = 760, WIDTH_SPREAD = 300, TAPER = .55;
    /** Wander of the crest line about its axis (blocks, two octaves from 1 km along strike): the level line alone gave a
     * straight roof over kilometres. */
    public static final int WANDER_OCTAVE = -10;
    public static final double WANDER = 160;
    /** Lean: one flank up to LEAN wider (gentler) than the other, changing sides along strike over 12 km; it takes hold
     * within LEAN_STEP blocks of the crest. */
    public static final int LEAN_OCTAVE = -12;
    public static final double LEAN = .25, LEAN_ALONG = 3, LEAN_STEP = 96;
    /** Crest height above the land (blocks): BASE + SPREAD x height field (stretched along strike), times the peak
     * factor (summits and passes: 512 and 256 blocks along strike on the row of the range, along the warped coordinate
     * below). The field changes over 10 km and little (BASE 95 + 75 left whole 16 km windows with low ranges). The
     * isotropic peak noise of the first model made the summits bumps on the flanks too, with hollows between them.
     * Raised from 103 + 50 with the valleys (03.12): they take a third of the range body below the spurs, and the share of
     * the land above Y130 fell from 38% to 30% on a range window. */
    public static final int HEIGHT_OCTAVE = -10, PEAK_OCTAVE = -9;
    public static final double HEIGHT_ALONG = 10, HEIGHT_BASE = 122, HEIGHT_SPREAD = 55, PEAK_LOW = .74, PEAK_SPREAD = .36;
    /** Course of the passes and water gaps across the range: the along-strike coordinate they read is warped (blocks,
     * isotropic noise, two octaves from 1 km) and leans with the distance from the crest (TILT x lean), so the valleys
     * wind and cross the range obliquely instead of cutting it straight. */
    public static final int WARP_OCTAVE = -10;
    public static final double ALONG_WARP = 130, TILT = .6;
    /** Cross profile over distance / half-width: {location, value, derivative}. A small negative slope at the axis
     * keeps a crest instead of a rounded top; the foothills end at 1.65 half-widths with a low apron (1.5 before). Monotonic.
     * Out to 1.8-2.1 half-widths the aprons raised the valley floors unevenly along strike: shallow closed hollows, more
     * ponds between the ranges. */
    public static final double[][] PROFILE = {{0, 1, -1.0}, {.3, .69, -1.05}, {.7, .33, -.72}, {1.1, .115, -.30},
            {1.4, .03, -.11}, {1.65, 0, 0}};

    /* Character of a range by its climate (user request 03.12: "the mountains are the same in every climate"; check of
     * three seeds: one cross section everywhere, median slope 14 degrees, round crests). Real ranges differ by the
     * processes that carve them: arid ranges stand as steep fronts over long gentle pediments and bajadas, cut by narrow
     * gullies between flat interfluves; humid tropical ranges are dissected by dense V-valleys between knife-edge spurs;
     * glaciated ranges carry U-shaped troughs with cirques at their heads and aretes between them; temperate ranges have
     * rounded valleys and spurs. Here the envelope (PROFILE, PROFILE_ARID) gives the body, and a dissection pattern of
     * valleys running down the flanks gives the relief, both weighted by the climate of the place. */

    /** Climate weights of the range character, read from the zone temperature and the regional biome moisture (pure
     * fields of the native ground, no feedback through the range), on a CLIMATE_LATTICE-block bilinear lattice. Dry from
     * DRY_OUT to DRY_FULL of the moisture (the savanna and desert side, HydroClimate: savanna below -0.1); humid tropical
     * where the zone is warm (WARM_IN..WARM_FULL) and wet (HUMID_IN..HUMID_FULL) but not a desert zone (HUMID_DESERT); glacial in
     * cold zones (COLD_IN..COLD_FULL) and where the crest stands high in a zone that is not warm (absolute crest
     * GLACIAL_IN..GLACIAL_FULL). The arid weight also needs a zone that is not cool (DRY_T_IN..DRY_T_FULL). Second form
     * (review of 03.12): the bounds DRY -0.10..-0.30 and HUMID 0..0.20 put arid fronts under cherry groves and plains and
     * V-valleys into badlands; the weights are now averaged over CLIMATE_BLUR nodes each way (transitions of about 300
     * blocks: one range crossed six bands of glacial and temperate valleys in 4 km), the glacial height ramp raised. */
    public static final int CLIMATE_LATTICE = 64, CLIMATE_BLUR = 2;
    public static final double DRY_FULL = -.45, DRY_OUT = -.25, DRY_T_IN = .05, DRY_T_FULL = .20, WARM_IN = .15, WARM_FULL = .35,
            HUMID_IN = .25, HUMID_FULL = .45, COLD_IN = -.10, COLD_FULL = -.35, GLACIAL_IN = 225, GLACIAL_FULL = 290;
    public static final double[][] HUMID_DESERT = {{.50, 1, 0}, {.56, 0, 0}};
    /** Soft ceiling of a crest: the absolute crest (regional ground + crest height) bends over from CREST_KNEE; the
     * spline gives the absolute crest kept. A range on a high native plateau (Y80-140) with the raised crest heights reached a
     * raw height of Y335, and the world top cut it into a table of snow at Y319 (audit 27bd45ad U6: seed
     * -8304407751542880972 X-1160 Z2822, 2056 columns at Y319). The older mountains still add up to ~25 blocks on top. */
    public static final double[][] CREST_KNEE = {{200, 200, 1}, {255, 250, .65}, {320, 278, .25}, {420, 292, .05}};
    /** Soft ceiling of the whole raised ground (native ground + older mountains + snow massif + range, before the valleys):
     * unchanged up to Y265, then bent over to at most Y307, 12 blocks under the world top with the local detail on top. The
     * crest knee alone left the native relief and the older mountains of a high plateau on top of the crest: the ground
     * still reached Y317 at the place of U6 (lab 03.12). */
    public static final double[][] TOP_KNEE = {{265, 265, 1}, {300, 290, .45}, {350, 302, .12}, {450, 307, 0}};
    /** Cross profile of an arid range: a steep mountain front to about 0.35 half-widths, a sharp piedmont angle, then a
     * pediment and bajada sloping a few blocks per hundred out to the same foot (1.65 half-widths). Monotonic. */
    public static final double[][] PROFILE_ARID = {{0, 1, -1.0}, {.2, .82, -1.1}, {.45, .32, -1.4}, {.52, .19, -.6},
            {.62, .13, -.2}, {1.05, .05, -.10}, {1.65, 0, 0}};

    /** Dissection: valleys run down both flanks, one every SPACING blocks along strike (the warped along-strike coordinate
     * of the passes, plus DISSECT_WARP blocks of the spur noise, so they wind and their spacing varies). Each lowers the
     * range by DEPTH of its own uplift at the valley axis, with the cross shape of its climate, from the valley head
     * near the crest (HEAD_*: the share of the depth over the distance from the crest in half-widths). A lowering that is a
     * share of the uplift keeps every valley floor falling down the flank (the uplift falls and the share does not shrink),
     * so the valleys close no hollow - except under the cirques (HEAD_GLACIAL lets the share fall again below the cirque
     * floor: a rock step and a tarn, as in nature). The flanks are offset by half a spacing: valleys of the two sides do not
     * meet head to head, and the crest stays a sharp line between their heads. */
    /** Irregular spacing (review of 03.12: six gaps of 177-249 blocks, coefficient of variation 0.12 against 0.3-0.5 of real
     * networks): the along coordinate of the valleys is shifted by VALLEY_SHIFT blocks of a noise along strike (two octaves
     * from VALLEY_ALONG x 512 blocks), so the spacing breathes by about a third; and by VALLEY_BEND blocks of a noise across
     * and along strike, so the valleys bend down the flank (+-20 degrees). Both stay well under a fold of the coordinate. */
    public static final double VALLEY_SHIFT = 80, VALLEY_ALONG = 3, VALLEY_BEND = 40, BEND_ACROSS_STRETCH = .8, BEND_ALONG_STRETCH = 1.6;
    public static final int VALLEY_OCTAVE = -9;
    /** One valley network for every climate, nested: main valleys every SPACING blocks, glacial troughs on every other one
     * (2 x SPACING), tributaries between them (SPACING / 2). The climates differ by the depth and cross shape of the
     * valleys, not by where they run: networks of different spacings blended across a climate border ended valleys on the
     * spurs of the other network, and their floors dammed lakes there (first form, 03.12: lake area on a range window
     * +23%). The flanks are offset by FLANK_SHIFT blocks (a quarter spacing): one shift keeps the nesting on both sides.
     * The warp stays small: a stronger one (60-110 blocks of the 256-512 block spur noise) folded the along coordinate, and
     * its level lines - the valley axes - closed into hollows. */
    public static final double SPACING = 400, FLANK_SHIFT = 100;
    /** Main valleys about every half of a half-width: across eleven ranges the half-width over the spacing of the main valley
     * outlets is 1.9-2.2 (Hovius 1996, after Talling et al. 1997). */
    /** Depth of the main valleys (share of the uplift on the axis). */
    public static final double TEMPERATE_DEPTH = .55, HUMID_DEPTH = .62, ARID_DEPTH = .50, GLACIAL_DEPTH = .60;
    /** Tributaries (half spacing): their depth and their head. Humid ones run the whole flank at nearly the main depth - the
     * dense V-valleys of a wet range; temperate and arid ones only on the upper flank (HEAD_TRIB), so half the gullies under
     * the crest end on the spurs lower down, the branching of a real valley network instead of a comb. The fade keeps the
     * floor falling: depth x fade slope stays below the log slope of the envelope (|H'|/H about 1.8 on the flank). */
    public static final double TEMPERATE_TRIB = .40, HUMID_TRIB = .55, ARID_TRIB = .25;
    /** The cut through the knobs under a valley (native ground above the regional mean, the older mountains) comes in with
     * the depth (full from CUT_HEAD of it) and fades out at the foot of the range (uplift CUT_FADE_OUT..CUT_FADE_FULL). */
    public static final double CUT_HEAD = .15, CUT_FADE_OUT = 4, CUT_FADE_FULL = 24;
    /** Cirques and troughs on the shaded flank: weight 1 - ASPECT on the sunny side, 1 on the north-facing one (Kamchatka:
     * 26% of 3520 cirques face north, 3% south - Barr and Spagnolo 2013). */
    public static final double ASPECT = .3;
    /** The cirque head of each trough sits CIRQUE_JITTER half-widths up or down the flank (a noise along strike, CIRQUE_ALONG x
     * 512 blocks): troughs of one head line and the full width merged into one straight wall of 130 blocks over 900 (seed 42
     * X-6100..-5200 Z5900-6050, review of 03.12; the glacial cross shape was also wide: spurs between troughs vanished). */
    public static final double CIRQUE_JITTER = .09, CIRQUE_ALONG = .6;
    public static final double[][] HEAD_TRIB = {{.04, 0, 0}, {.20, 1, 0}, {.45, 1, 0}, {.85, 0, 0}};
    /** Cross shapes over d (0 on the valley axis, 1 on the spur between two valleys): the share of the depth. Temperate:
     * rounded valley and spur. Humid: straight slopes, a V in the axis and a knife edge on the spur. Arid: a narrow gully
     * (out to 0.45 of the way) between flat-topped interfluves. Glacial: a U trough, flat in the axis, its walls steepening
     * to a sharp arete. Temperate valleys are nearly straight-sided too: modal slopes of 35 degrees with straight profiles
     * between 1000 and 2800 m in the Japanese Alps (Katsube and Oguchi); only the spur top is slightly rounded. */
    public static final double[][] SHAPE_TEMPERATE = {{0, 1, -1.2}, {.5, .42, -1.2}, {1, 0, -.4}};
    public static final double[][] SHAPE_HUMID = {{0, 1, -1}, {1, 0, -1}};
    public static final double[][] SHAPE_ARID = {{0, 1, -2.2}, {.45, 0, 0}, {1, 0, 0}};
    public static final double[][] SHAPE_GLACIAL = {{0, 1, 0}, {.3, .9, -.7}, {.6, .35, -1.6}, {.8, .05, -.6}, {1, 0, 0}};
    /** Valley heads: the share of the depth over the distance from the crest (half-widths). The glacial head is a cirque:
     * a steep headwall to the floor at 0.22-0.34, then a rock step (the share falls to 0.8 by 0.5). */
    public static final double[][] HEAD = {{.03, 0, 0}, {.18, 1, 0}};
    public static final double[][] HEAD_HUMID = {{.02, 0, 0}, {.14, 1, 0}};
    public static final double[][] HEAD_GLACIAL = {{.05, 0, 0}, {.22, 1, 0}};
    /** The rock step (riegel) under a cirque: RIEGEL blocks less cut from RIEGEL_HEAD on, whatever the height of the range.
     * As a share of the uplift (the share fell from 1 to 0.8) it stood 30-70 blocks high on the tall ranges and held tarns
     * 74 blocks deep (audit of c3dd6c0b, seed -4756493632494684 X5606 Z-4707); real tarns are 1-50 m deep. */
    public static final double RIEGEL = 10;
    public static final double[][] RIEGEL_HEAD = {{.34, 0, 0}, {.5, 1, 0}};
    /** Spurs and embayments: the distance to the axis is warped, u' = u (1 + SPUR_WARP n) with a slow isotropic noise (512
     * and 256 blocks). The flanks get spurs and re-entrants almost without closed hollows (the warp gradient stays below
     * that of u on the steep flank; theRangesAloneCloseNoBasins). A multiplicative ridged rib noise and the native
     * cellular ridge field made a hollow at every noise extremum: the drainage model turned them into ponds over the
     * flanks (seed 42: water on 5.9% of the land against 3.2%). Spurs on the along-strike coordinate alone read as
     * straight ribs across the range. Fine roughness comes from the native surface detail. */
    public static final int SPUR_OCTAVE = -9, SPUR_OCTAVES = 2;
    public static final double SPUR_WARP = .20;
    /** Old erosion/ridge mountains: full height within NEAR_FULL half-widths of a range crest, OLD_FLOOR beyond NEAR_OUT.
     * Full height over the whole belt (1.2..2.6 before) put a field of knobs between the ranges; their hollows were the
     * first cause of the ponds on them (seed 1341870483470475, ranges 5 km apart: 56 of the 152 lakes on range bodies). */
    public static final double OLD_FLOOR = .35, NEAR_FULL = .3, NEAR_OUT = 1.0;
    /** Water gaps: a noise of the along-strike coordinate (GAP_ALONG kilometres long) lowers the range in its rare deep
     * minima - to nothing below GAP_FULL, partly (a low pass) up to GAP_OUT; the wide band makes V-shaped valleys (a
     * narrow one of 0.24 cut slots with walls). The first model needed a gap every few kilometres (isotropic 1 km blobs):
     * a ring range round a lowland made a closed basin that the drainage model filled up to the lowest col, 100 blocks up
     * (seed 31337: water on 15.2% of the land against 5.7%). Ranges on open level lines close no basin; the gaps let the
     * rivers dammed by a long range cross it, as antecedent rivers cut real ranges. */
    public static final int GAP_OCTAVE = -10;
    public static final double GAP_ALONG = 2.2, GAP_FULL = -1.0, GAP_OUT = -.50;
    /** Water gaps on lowlands: where the native ground under the range is a lowland (native height LOWLAND_FULL, fading by
     * LOWLAND_OUT) the gap noise is shifted by GAP_LOWLAND - a range across a flat plain dams its drainage (seed
     * -1740700711831291 X-1474 Z-7373: a lake of 1 km2 at the foot), so the gaps there are several times more frequent. */
    public static final double GAP_LOWLAND = .30, LOWLAND_FULL = 66, LOWLAND_OUT = 76;
    /** The lowland under a range is a region, not a point: the mean of the native height over LOWLAND_BLUR nodes of
     * LOWLAND_LATTICE blocks each way. The point value switched the gap shift on and off over the 10-25 blocks of the foot of
     * an old hill, and the range with it: walls of 120-160 blocks beside the gaps (seed 2026112201 X1728 Z8224). */
    public static final int LOWLAND_LATTICE = 128, LOWLAND_BLUR = 2;
    /** Lowland trim: on a native lowland (the same LOWLAND_FULL..LOWLAND_OUT) the uplift of a range up to LOWLAND_TRIM blocks is
     * cut off, and nothing of it from LOWLAND_TRIM_OUT. The thin apron of a range, a block or two high across a flat plain, is a
     * sill that dams its drainage: on seed 656023301501852 (X1321 Z-8982, native Y64.7, apron 0.2-2.2 blocks) the rivers of a
     * plain of 2.5 km2 became a sheet of water one block deep (1.06 km2). */
    public static final double LOWLAND_TRIM = 4, LOWLAND_TRIM_OUT = 14;
    /** Lattice spacing of the range shape (blocks), read with Catmull-Rom (C1) interpolation. A bilinear 8-block
     * lattice showed its facets as square terraces on the flanks (seed 8675309 X-1580 Z-3680); a 4-block one thrashed
     * the node table (a 256 x 256 direct-mapped window, about 1 km at 4 blocks) under the drainage model, which samples
     * the ground over kilometres: generation in a desert x2.5. */
    public static final int LATTICE = 32;

    /** Largest relative change of the stripe spacing the modulation can make (must stay well below 1). */
    public static double stripeSlopeMargin() {
        return AXIS_MODULATION * AXIS_SPACING * 2 * Math.PI * MAX_SLOPE / (AXIS_STRETCH * Math.pow(2, -AXIS_OCTAVE));
    }
    /** Largest slope of the phase across strike that the bend and the meander can add (must stay below 1). */
    public static double phaseFoldMargin() {
        return 2 * Math.PI * MAX_SLOPE * (BEND / (BEND_ACROSS * Math.pow(2, -BEND_OCTAVE))
                + MEANDER / (MEANDER_ACROSS * Math.pow(2, -MEANDER_OCTAVE)));
    }
}
