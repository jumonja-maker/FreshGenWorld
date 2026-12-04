package dev.freshgenerator.core;

/** Coal seams of the sedimentary basins (user request 30.11, docs/underworld-ocean-1.0.md). Coal is the peat of old
 * swamps buried in a pile of sediment: it lies in nearly flat seams one to three blocks thick, several of them one above
 * another (the cyclothems of the Carboniferous coal measures), each running for tens of blocks and pinching out. A cave
 * or a cliff through a coal basin shows black bands, not scattered lumps. Pure functions of the seed and the
 * sedimentary weight of the place (0 outside the basins, 1 in the heart of a lowland swamp basin). */
public final class CoalSeams {
    /** Seams in the pile and the height of the lowest one; spacing between seams (blocks). Three seams from about Y-14
     * to Y38: under a swamp by the sea (ground Y60) all of them lie in the rock - with five seams from Y8 up the low swamps,
     * the heart of the coal measures, lost the upper ones (audit 30.11, seed 7). */
    public static final int SEAMS = 3;
    public static final double LOWEST = -14, SPACING = 26;
    /** Coverage threshold of a seam on its mask at weight 1 and its rise per unit of weight below 1: about a quarter of
     * a basin's area per seam, in long bands, mostly one block thick (about 215 blocks a chunk in the heart of a basin,
     * 1.6 times the native coal of a plain; a fifth of the area two blocks thick left a tenth of the 128-block windows of
     * a basin with 22 blocks a chunk). */
    public static final double THRESHOLD = 0.13, THRESHOLD_SLOPE = 0.25;
    /** Width of the bands of a seam's mask (blocks) and their elongation: the peat of a swamp lay along the old coast
     * and the river plains, so a seam runs for hundreds of blocks one way and pinches out across (patches of 15-50
     * blocks read as nests, not seams: audit 30.11). */
    public static final double BAND = 90, STRETCH = 2.5;
    private final GradientNoise mask, sway;
    private final double[] base = new double[SEAMS], along = new double[SEAMS], across = new double[SEAMS];
    private final double dipX, dipZ;

    public CoalSeams(long seed) {
        long s = seed ^ 0x3C6EF372FE94F82BL;
        mask = new GradientNoise(s);
        sway = new GradientNoise(GradientNoise.mix(s + 1));
        for (int k = 0; k < SEAMS; k++) {
            base[k] = LOWEST + SPACING * k + 6 * (GradientNoise.unit(s, k, 7) - 0.5);
            double a = Math.PI * GradientNoise.unit(s, k, 9);
            along[k] = Math.cos(a); across[k] = Math.sin(a);
        }
        // A gentle regional dip of the whole pile (at most 1 block in 60).
        double a = 2 * Math.PI * GradientNoise.unit(s, 3, 3), d = 0.016 * GradientNoise.unit(s, 4, 3);
        dipX = d * Math.cos(a); dipZ = d * Math.sin(a);
    }

    /** Bottom Y of seam k at column (x, z). */
    public int bottom(int k, int x, int z) {
        // The dip folds back every 4 km instead of climbing for ever (basins and domes, not a ramp): a triangle wave per
        // axis, continuous everywhere.
        double regional = dipX * fold(x) + dipZ * fold(z);
        return (int) Math.floor(base[k] + 4 * sway.fractal(x + 517.0 * k, z - 311.0 * k, 260, 2) + regional);
    }

    /** Thickness of seam k at (x, z) for the sedimentary weight there; 0 where the seam is absent. */
    public int thickness(int k, int x, int z, double sedimentary) {
        if (sedimentary <= 0.12) return 0;
        double u = (x * along[k] + z * across[k]) / STRETCH, v = -x * across[k] + z * along[k];
        double n = mask.fractal(u + 1337.0 * k, v - 911.0 * k, BAND, 2);
        double t = THRESHOLD + THRESHOLD_SLOPE * (1 - sedimentary);
        if (n <= t) return 0;
        return n > t + 0.38 ? 3 : n > t + 0.24 ? 2 : 1;
    }

    /** Triangle wave of period 4096 and amplitude 1024 (slope 1). */
    static double fold(int v) { return Math.abs(Math.floorMod(v, 4096) - 2048) - 1024; }
}
