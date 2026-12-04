package dev.freshgenerator.core;

/** 0.9.1 ocean floor provinces (game-scale geomorphology, after the 0.9.1 ocean audit and
 * Harris et al. 2014 "Geomorphology of the oceans"). The native offset spline builds almost
 * the whole ocean from two plateaus (H48.2 shelf, H35.1 deep floor). On the deep floor only,
 * a slow province field now chooses between:
 * <ul>
 * <li>abyssal basins: a broad plain about BASIN blocks lower, with rare narrow trenches;</li>
 * <li>ridge provinces: a mid-ocean ridge network (abs-noise lines) with a central rift;</li>
 * <li>everywhere deep: gentle swell and isolated seamounts that rise toward the light zone.</li>
 * </ul>
 * The shelf stays a quiet sedimentary plain. Nothing is applied on land, at coasts, or on
 * mushroom-island continentalness; the result never rises above CEILING (no new islands).
 * <p>Update 19.11 (0.9.1 audit O1 and own review): seamounts are rounded cones of varying
 * height (a second slow field scales each one, the summit no longer saturates into a top hat),
 * and the open ocean ceiling is soft: heights pass unchanged up to CAP[0], then bend toward
 * CEILING, so different uplifts no longer share one flat cut plane. Trench depth varies along
 * the arc with the same size field.
 * Monuments keep their fixed height: basins stay shallow enough for their beard_box. */
public final class OceanFloor {
    private OceanFloor() { }
    /** Continentalness window of the open ocean (coast above, mushroom islands below). */
    public static final double C_OPEN = -.19, C_FADE = -.24, C_MUSHROOM = -1.0;
    /** Native height window that marks the deep floor (35) versus the shelf (48) - before the abyss (0.9.1 mask). */
    public static final double DEEP_LOW = 36, DEEP_HIGH = 46;
    /** Deep ocean (user request 29.11: "the ocean floor is very shallow - make it very low and realistic"). Measured on
     * seed 42 (16 km, step 128): mean floor Y49.7, 56% of the ocean at Y50-54 (9-13 blocks of water) for hundreds of
     * blocks from the shore, the deepest point Y26 - the native spline builds the ocean from two plateaus (shelf H48,
     * deep floor H35) and the world now reaches Y-112. Continentalness falls with the distance from the coast (seed 42:
     * 20% of the ocean at C -0.19..-0.25, 40% at -0.25..-0.40, 40% below), so the floor follows it: the shelf stays at the
     * coast, a continental slope falls to an abyssal plain about 85 blocks under the sea, and the provinces (basins,
     * mid-ocean ridges, seamounts, trenches) shape the abyss. ABYSS is the target floor {C, Y, dY/dC} (monotone
     * Fritsch-Carlson derivatives, one gentle rise toward the mushroom islands, whose own continentalness band below
     * C_MUSHROOM stays native). The floor never rises: the cut is native height minus the target, at least 0. Ground
     * above KEEP_LOW (shoals, islands of the input) keeps its height, fully from KEEP_HIGH. */
    public static final double[][] ABYSS = {
            {-1.0, 36, -700.0}, {-0.94, -6, -437.5}, {-0.86, -20, -37.5}, {-0.7, -22, 0.0}, {-0.53, -18, 50.0},
            {-0.46, -12.5, 120.0}, {-0.41, -4, 230.0}, {-0.37, 7, 330.0}, {-0.335, 19, 350.0}, {-0.30, 31, 320.0},
            {-0.275, 38.5, 250.0}, {-0.25, 44, 171.0}, {-0.22, 48, 133.0}, {-0.19, 52, 133.0}};
    /* The shape of the margin (user request 30.11, docs/underworld-ocean-1.0.md section 8): the continental shelf - a
     * nearly flat floor 11-25 blocks under the sea - out to its break near C -0.275, the continental slope down to about
     * C -0.45 (50 blocks of fall), a gentle continental rise and the abyssal plain near Y-20 with its provinces. Before it
     * fell in one even ramp from the coast to the abyss. The slope of the first build fell 42 blocks over C 0.055 (dY/dC
     * up to 765): the fine detail of the continentalness made a wall there, 16 blocks over 4 and 34 over 16 (audit 30.11,
     * seeds 8675309 X355 Z64, 123456789 X2665 Z-996); now the steepest part is 350, the old floor about 300. */
    public static final double KEEP_LOW = 56, KEEP_HIGH = 62;
    /** The coastal floor of 0.8.2 (CoastalRelief: added relief may not drown native dry land) with its sea part lowered.
     * Below native H60 it went on with slope 1 (floor = native - 40: Y8 under the shelf, Y-5 under the native deep
     * floor) and capped the abyss there (first build of 29.11: the deepest floor Y-4 of a target Y-22). The land part
     * from H60 up is the same spline; under the shelf the floor now lies near Y-27, under the deep floor near Y-92,
     * below every trench (CoastalRelief.FLOOR_POINTS stays for the historical compilers). */
    public static final double[][] COASTAL_FLOOR = {{30, -100, 0}, {60, 20, 1}, {63.5, 63.5, 1}, {64, 64, 0}};
    /** Continentalness band in which the provinces fade in on the abyss (full below ABYSS_FULL). */
    public static final double ABYSS_FULL = -.42, ABYSS_EDGE = -.30;
    public static final double BASIN = 12, SWELL = 4, RIDGE = 22, RIFT = 7, MOUNT = 48, TRENCH = 34;
    /** Asymptote of the soft open-ocean ceiling (sea level 63 stays at least 4 blocks above). */
    public static final double CEILING = 59;
    /** Soft ceiling spline {location, value, derivative}: identity below 50, monotone (Fritsch-Carlson bounds), flat at CEILING. */
    public static final double[][] CAP = {{50, 50, 1}, {57, 56, .5}, {66, 58.4, .07}, {90, CEILING, 0}};
    public static final int PROVINCE_OCTAVE = -10, RIDGE_OCTAVE = -9, MOUNT_OCTAVE = -7, SWELL_OCTAVE = -8, TRENCH_OCTAVE = -9, SIZE_OCTAVE = -8;
    public static final double RIDGE_WIDTH = .22, RIFT_WIDTH = .035, TRENCH_WIDTH = .03, MOUNT_LOW = .6, MOUNT_HIGH = 1.05;
    /** Smallest seamount and trench as a share of the full height/depth (size field at its minimum). */
    public static final double MOUNT_MIN_SHARE = .5, TRENCH_MIN_SHARE = .6;
}
