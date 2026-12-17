package dev.freshgenerator.core;

/** The snow line of the world (user request 05.12): whether snow lies and water freezes at a block, from the zone climate
 * and the height of the block - not from the biome of the block.
 * <p>The native game decides snow and ice by the temperature of each biome (a constant, cooled above Y80): snow followed the
 * borders of the biomes and of the mod's own replacements - a strip of tundra between temperate forests snowed in spots
 * above Y100 (its temperature 0.18 lay just over the threshold 0.15 and the native height noise did the rest), a meadow
 * turned snowy plains beside a cherry grove kept a ruled edge of snow along the grove (seed 7710162651633782106 X1873
 * Z10102 and X2099 Z10256).
 * <p>Here the block's effective temperature is the zone temperature less the altitude cooling of the climate graph
 * (LandscapeBiomeCompiler.altitude_cooling, from the block's height instead of the column's, with the relief of hot
 * mountains of ClimateShapeCompiler) - the same temperature that chooses the mountain belts. Snow lies where it is
 * below the frost threshold: the frozen column of the biome table (T_FROZEN) up to the snowy conifer belt
 * (SnowMassifCompiler.BELT_SLOPE, moved by the belt offset of the zone temperature like the belts), rising to the cold
 * column (T_COLD) by RISE_HIGH - SnowMassifCompiler: "the snow line of the upper belts is the lookup temperature T_COLD".
 * The first version reached T_COLD already at the conifer belt (rise Y124-168): the snow line of the whole cool zone lay at
 * Y131-152 and capped its forest and steppe hills (audit of 971f0377, seed 7710162651633782106 X1560 Z11800, T -0.37,
 * snow at Y135-162). Now it climbs with the zone temperature: about Y135 at T -0.42, 153 at -0.37, 171 at -0.30, 206 at 0
 * (between the treeline Y194 and the nival belt Y212), 233 at 0.2. The edge frays in temperature (PATCH, a two-octave
 * noise of 28 blocks: the lowland edge) and in height (EDGE blocks, a noise of 40 blocks: on a slope the temperature
 * band was 0.7 blocks high, a level line round the mountain - audit of 971f0377, seed -583920117 X110 Z-470). Pure: the
 * client draws the same from the zone temperature of the chunk corners the server sends. */
public final class SnowLine {
    private SnowLine() { }

    /** LandscapeBiomeCompiler: the altitude cooling (quintic step of the height). */
    public static final double COOLING_START = 96, COOLING_END = 272, MAX_COOLING = 0.42;
    /** ClimateShapeCompiler: the cooling weakens in the hot zone by HOT_RELIEF from HOT_T0 to HOT_T1. */
    public static final double HOT_T0 = 0.45, HOT_T1 = 0.60, HOT_RELIEF = 0.25;
    /** SnowMassifCompiler: the belt offset by zone temperature ({temperature, value, derivative}). */
    public static final double[][] BELT_OFFSET = {{-.62, 25, 0}, {-.48, 0, 0}, {-.15, 0, 0}, {.15, -15, -50}, {.35, -25, 0}};
    /** The frost threshold: the frozen column of the table on low ground, the cold column from the snowy conifer belt. */
    public static final double T_FROZEN = -0.45, T_COLD = -0.15;
    /** SnowMassifCompiler.BELT_SLOPE, where the threshold starts to rise, and the belt height where it reaches T_COLD. */
    public static final double RISE_LOW = 168, RISE_HIGH = 230;
    /** Half width of the band of patches (temperature) and the period of its noise (blocks). */
    public static final double PATCH = 0.012, PATCH_PERIOD = 28;
    /** Half height of the frayed edge on slopes (blocks) and the period of its noise. */
    public static final double EDGE = 6, EDGE_PERIOD = 40;
    /** Side of the cells whose corners carry the zone temperature (the server's table and the client's chunks). */
    public static final int CELL = 16;
    private static final GradientNoise NOISE = new GradientNoise(0x736e_6f77_6c69_6e65L);

    /** Broad climate boundary. Local snow drifts belong only in cold(). */
    public static final double BIOME_EDGE = 4, BIOME_EDGE_PERIOD = 96;
    public static boolean biomeCold(double t, int x, double y, int z) {
        if (Double.isNaN(t)) return false;
        double h = y + BIOME_EDGE * NOISE.value((x + 1000.5) / BIOME_EDGE_PERIOD, (z - 2000.5) / BIOME_EDGE_PERIOD);
        return effective(t, h) < threshold(t, h);
    }

    /** Whether snow lies (and still water freezes) at block height y where the zone temperature is t. */
    public static boolean cold(double t, int x, int y, int z) {
        if (Double.isNaN(t)) return false;
        double h = y + EDGE * edge(x, z);
        return effective(t, h) + PATCH * patch(x, z) < threshold(t, h);
    }

    /** Configured snow-line check with per-world altitude cooling factor and Y offset. */
    public static boolean coldConfigured(double t, int x, int y, int z, double coolingScale, int snowOffsetBlocks) {
        if (Double.isNaN(t)) return false;
        double h = y - snowOffsetBlocks + EDGE * edge(x, z);
        return effectiveScaled(t, h, coolingScale) + PATCH * patch(x, z) < threshold(t, h);
    }

    public static boolean biomeColdConfigured(double t, int x, double y, int z, double coolingScale, int snowOffsetBlocks) {
        if (Double.isNaN(t)) return false;
        double h = y - snowOffsetBlocks + BIOME_EDGE * NOISE.value((x + 1000.5) / BIOME_EDGE_PERIOD, (z - 2000.5) / BIOME_EDGE_PERIOD);
        return effectiveScaled(t, h, coolingScale) < threshold(t, h);
    }

    public static double effectiveConfigured(double t, double y, double coolingScale, int snowOffsetBlocks) {
        return effectiveScaled(t, y - snowOffsetBlocks, coolingScale);
    }

    public static double thresholdConfigured(double t, double y, int snowOffsetBlocks) {
        return threshold(t, y - snowOffsetBlocks);
    }

    private static double effectiveScaled(double t, double y, double coolingScale) {
        return t - (MAX_COOLING * coolingScale) * smootherstep(COOLING_START, COOLING_END, y) * hotRelief(t);
    }

    /** Signed optical margin. Keep cold() unchanged for generation and live snow accumulation. */
    public static double coldMargin(double t, int x, double y, int z) {
        if (!Double.isFinite(t) || !Double.isFinite(y)) return Double.NaN;
        double h = y + EDGE * edge(x, z);
        return threshold(t, h) - (effective(t, h) + PATCH * patch(x, z));
    }

    /** The zone temperature less the altitude cooling at block height y. */
    public static double effective(double t, double y) {
        return t - MAX_COOLING * smootherstep(COOLING_START, COOLING_END, y) * hotRelief(t);
    }
    /** The frost threshold at block height y: T_FROZEN on low ground, T_COLD from the snowy conifer belt. */
    public static double threshold(double t, double y) {
        return T_FROZEN + (T_COLD - T_FROZEN) * smootherstep(RISE_LOW, RISE_HIGH, y + beltOffset(t));
    }
    /** The edge of the snow: a smooth noise in [-1, 1], the same on every side and in every world. */
    public static double patch(int x, int z) {
        return Math.clamp(1.4 * NOISE.fractal(x + 0.5, z + 0.5, PATCH_PERIOD, 2), -1, 1);
    }

    /** The height jitter of the edge on slopes: a smooth noise in [-1, 1] (the same in every world). */
    public static double edge(int x, int z) {
        return Math.clamp(1.4 * NOISE.fractal(x + 1000.5, z - 2000.5, EDGE_PERIOD, 2), -1, 1);
    }

    /** The zone temperature at (x, z) from the four corners of its cell (t00 at the cell's low x and z, t10 at high x). */
    public static double bilinear(double t00, double t10, double t01, double t11, int x, int z) {
        double u = Math.floorMod(x, CELL) / (double) CELL, v = Math.floorMod(z, CELL) / (double) CELL;
        double a = t00 + (t10 - t00) * u, b = t01 + (t11 - t01) * u;
        return a + (b - a) * v;
    }

    static double hotRelief(double t) {
        if (t <= HOT_T0) return 1;
        if (t >= HOT_T1) return 1 - HOT_RELIEF;
        double u = (t - HOT_T0) / (HOT_T1 - HOT_T0);
        return 1 - HOT_RELIEF * u * u * (3 - 2 * u);
    }
    /** The belt offset of SnowMassifCompiler (a native cubic spline: Hermite between the points, straight outside). */
    static double beltOffset(double t) {
        double[][] p = BELT_OFFSET;
        int n = p.length;
        if (t <= p[0][0]) return p[0][1] + p[0][2] * (t - p[0][0]);
        if (t >= p[n - 1][0]) return p[n - 1][1] + p[n - 1][2] * (t - p[n - 1][0]);
        int k = 0;
        while (t >= p[k + 1][0]) k++;
        double x0 = p[k][0], x1 = p[k + 1][0], y0 = p[k][1], y1 = p[k + 1][1];
        double f = (t - x0) / (x1 - x0);
        double a = p[k][2] * (x1 - x0) - (y1 - y0), b = -p[k + 1][2] * (x1 - x0) + (y1 - y0);
        return y0 + (y1 - y0) * f + f * (1 - f) * (a + (b - a) * f);
    }
    static double smootherstep(double lo, double hi, double v) {
        double u = Math.clamp((v - lo) / (hi - lo), 0, 1);
        return u * u * u * (u * (u * 6 - 15) + 10);
    }
}
