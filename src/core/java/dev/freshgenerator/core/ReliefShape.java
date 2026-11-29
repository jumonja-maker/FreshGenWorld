package dev.freshgenerator.core;

/** Height distribution of the land (user request 28.11: "the ground stands too high, the clouds are a few blocks over
 * the meadows and the snow caps of the mountains no longer read as such"). A monotonic remap of the raw land height,
 * applied before the soft ceiling, the dry-lowland lift, the escarpments, the landforms and the drainage model.
 * <p>Measured before the change on the user's world (seed -7619043456018333048, 16 km window, step 64) against vanilla
 * on the same seed: the lowlands match (median Y70 against Y71), the middle of the land stands high - the 75th, 90th,
 * 95th and 99th percentiles at Y96, 133, 160, 213 against vanilla 87, 109, 120, 150. The broad foothill shelves round
 * the ranges (the user stood on a meadow at Y136, footslope of a ridge) took 30-40 blocks of the relief between the
 * valleys and the snow line, so the snow caps sat on what looked like hills.
 * <p>The remap keeps the land below SHORE untouched (coasts, sea-level lowlands, dry pans, lakes at the sea), lowers
 * the shelves of Y90-160 by 15-25 blocks and stretches the mountain flanks above them (at most about 1.5 blocks per
 * block), so the summits end a little higher than before. Being monotonic it creates no hollow and moves no divide: the
 * drainage model sees the same pattern of the relief at other levels. The snow line, the biome belts and the climate
 * read the final height (coherent/height) and follow the new relief. */
public final class ReliefShape {
    private ReliefShape() { }
    /** The first spline point; up to the second (Y66) the remap is the identity (both derivatives equal the secant 1),
     * below it the linear extension with derivative 1. */
    public static final double SHORE = 40;
    /** Highest height the remap leaves unchanged. */
    public static final double IDENTITY_TOP = 66;
    /** Spline points {raw height, new height, derivative}; the native spline extends linearly beyond both ends. */
    public static final double[][] POINTS = {
            {SHORE, SHORE, 1.0},
            {66, 66, 1.0},
            {96, 88, 0.62},
            {133, 112, 0.75},
            {160, 145, 1.3},
            {213, 220, 1.35},
            {260, 272, 1.1},
            {320, 330, 1.0}};

    /** Mountain ranges keep their backbone (audit 29.11, user: "the ranges must be large and long - did they vanish with
     * the new heights?"). The remap lowered the shelves of Y90-160 everywhere, the saddles of the ranges with them: on
     * seed 314159265 the largest massif above Y130 shrank from 13.4 km2 (8.0 km long) to 5.4 km2 (4.7 km), above Y100
     * from 47.3 km2 (15 km) to 16.8 km2 (8.4 km) - the ranges fell apart into lone summits. Within a range belt (range
     * uplift from RANGE_KEEP_LOW, fully from RANGE_KEEP_FULL blocks) the lowering is undone; the raised summits stay
     * raised, the land outside the ranges keeps the lower shelves. */
    public static final double RANGE_KEEP_LOW = 10, RANGE_KEEP_FULL = 45;

    /** The remap in a range belt of the given range uplift (blocks): the lowering is taken back by the belt weight. */
    public static double apply(double h, double rangeUplift) {
        double s = apply(h), t = Math.max(0, Math.min(1, (rangeUplift - RANGE_KEEP_LOW) / (RANGE_KEEP_FULL - RANGE_KEEP_LOW)));
        double w = t * t * (3 - 2 * t);
        return s + w * Math.max(0, h - s);
    }

    /** The remap (cubic Hermite between the points, linear beyond them - as the native spline evaluates it). */
    public static double apply(double h) {
        double[][] p = POINTS;
        if (h <= p[0][0]) return p[0][1] + p[0][2] * (h - p[0][0]);
        int n = p.length - 1;
        if (h >= p[n][0]) return p[n][1] + p[n][2] * (h - p[n][0]);
        int i = 0;
        while (h > p[i + 1][0]) i++;
        double x0 = p[i][0], x1 = p[i + 1][0], y0 = p[i][1], y1 = p[i + 1][1], dx = x1 - x0, t = (h - x0) / dx;
        // Native CubicSpline: lerp(t, y0, y1) + t (1 - t) lerp(t, d0 dx - (y1 - y0), -d1 dx + (y1 - y0)).
        double a = p[i][2] * dx - (y1 - y0), b = -p[i + 1][2] * dx + (y1 - y0);
        return y0 + t * (y1 - y0) + t * (1 - t) * (a + t * (b - a));
    }
}
