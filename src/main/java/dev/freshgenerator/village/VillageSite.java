package dev.freshgenerator.village;

import java.util.function.DoubleBinaryOperator;

/** Whether the ground of a place is fit for a village (code audit K-07, audit 01.12: the place of a village was never
 * checked against the relief - in 8-11% of the villages the ground under the houses varied by 30 blocks and more, and
 * there the houses stood in vertical cuts of 14-28 blocks or over drops, the meeting point in a pit: seed 2882621773566059
 * X4811 Z-7275, a cut of 22 blocks; seed 1691630830430811 X7522 Z-1812, seven blocks of air under a floor). Two rules on
 * the ground before the rivers (the drainage model's terrain, its 4-block grid: no chunk, no water model):
 * <ul>
 * <li>No village starts where the ground round its start is steep: a share of STEEP_SHARE of the 8-block cells within
 *     RADIUS blocks climbing STEEP_STEP blocks or more over 8 (a slope of 27 degrees and more), or the ground within
 *     CENTRE blocks of the start (the meeting point) varying by CENTRE_RANGE blocks. Decided on the generation point
 *     (DeepStructureMixin): the world, /locate and the road planner all see it.</li>
 * <li>A house whose ground (its footprint and two blocks round it) varies by HOUSE_RANGE blocks or more is left out of
 *     its village, as a house over water (VillageWater).</li>
 * </ul>
 * Calibrated on the 128 villages of the audit windows of two seeds (16 x 16 km each): the first rule takes 11-12% of the
 * villages - all with houses in cuts of 10 to 45 blocks - and keeps every village whose houses stood well. */
public final class VillageSite {
    public static final int RADIUS = 56, GRID = 8, CENTRE = 16;
    public static final double STEEP_STEP = 4, STEEP_SHARE = 0.30, CENTRE_RANGE = 14, HOUSE_RANGE = 10;
    private VillageSite() { }

    /** {share of steep cells within RADIUS, range of the ground within CENTRE} round (x, z); ground at the 4-block grid
     * nodes (x and z multiples of 4). */
    public static double[] survey(DoubleBinaryOperator ground, int x, int z) {
        int steep = 0, cells = 0;
        double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
        for (int dz = -RADIUS; dz <= RADIUS; dz += GRID) for (int dx = -RADIUS; dx <= RADIUS; dx += GRID) {
            double d = Math.hypot(dx, dz);
            if (d > RADIUS) continue;
            int px = (x + dx) & ~3, pz = (z + dz) & ~3;
            double g = ground.applyAsDouble(px, pz);
            double step = Math.max(Math.abs(ground.applyAsDouble(px + GRID, pz) - g), Math.abs(ground.applyAsDouble(px, pz + GRID) - g));
            cells++;
            if (step >= STEEP_STEP) steep++;
            if (d <= CENTRE) { lo = Math.min(lo, g); hi = Math.max(hi, g); }
        }
        return new double[]{steep / (double) cells, hi - lo};
    }
    /** Whether no village starts at (x, z). */
    public static boolean unfit(DoubleBinaryOperator ground, int x, int z) {
        double[] s = survey(ground, x, z);
        return s[0] >= STEEP_SHARE || s[1] >= CENTRE_RANGE;
    }
    /** Range of the ground over a block box and a margin round it (a 5 x 5 grid of samples). */
    public static double range(DoubleBinaryOperator ground, int minX, int minZ, int maxX, int maxZ, int margin) {
        double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
        double x0 = minX - margin, z0 = minZ - margin, w = maxX - minX + 2 * margin, h = maxZ - minZ + 2 * margin;
        for (int q = 0; q <= 4; q++) for (int r = 0; r <= 4; r++) {
            double g = ground.applyAsDouble(x0 + w * q / 4.0, z0 + h * r / 4.0);
            lo = Math.min(lo, g); hi = Math.max(hi, g);
        }
        return hi - lo;
    }
    /** Whether a house stands on ground too steep for it (its footprint and two blocks round it). */
    public static boolean steepHouse(DoubleBinaryOperator ground, int minX, int minZ, int maxX, int maxZ) {
        return range(ground, minX, minZ, maxX, maxZ, 2) >= HOUSE_RANGE;
    }
}
