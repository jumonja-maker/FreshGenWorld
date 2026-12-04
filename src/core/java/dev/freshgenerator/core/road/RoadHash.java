package dev.freshgenerator.core.road;

/** Seeded hashes of the road layer: every choice is a pure function of the world seed and the place, never of the
 * order in which chunks are generated. */
public final class RoadHash {
    private RoadHash() { }

    public static long mix(long h) {
        h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
        h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
        return h ^ (h >>> 31);
    }
    public static long of(long seed, long a) { return mix(seed * 0x9E3779B97F4A7C15L + mix(a)); }
    public static long of(long seed, long a, long b) { return mix(of(seed, a) ^ mix(b * 0xC2B2AE3D27D4EB4FL + 0x165667B19E3779F9L)); }
    public static long of(long seed, long a, long b, long c) { return mix(of(seed, a, b) + c * 0xD6E8FEB86659FD93L); }
    /** Uniform value in [0, 1). */
    public static double unit(long h) { return (mix(h) >>> 11) * 0x1.0p-53; }
    public static double unit(long seed, long a, long b) { return unit(of(seed, a, b)); }
    public static double unit(long seed, long a, long b, long c) { return unit(of(seed, a, b, c)); }
    /** Smooth seeded 1-D value noise in [-1, 1]. */
    public static double noise(long seed, double t) {
        long i = (long) Math.floor(t);
        double f = t - i, s = f * f * (3 - 2 * f);
        double a = unit(seed, i, 0) * 2 - 1, b = unit(seed, i + 1, 0) * 2 - 1;
        return a + (b - a) * s;
    }
    /** Smooth seeded meander in [-1, 1]: crests and troughs alternate at the integers of t, each of its own height
     * (0.45 to 1) - bends one after the other, not the long near-straight runs of value noise between random knots. */
    public static double wave(long seed, double t) {
        long i = (long) Math.floor(t);
        double f = t - i, s = f * f * (3 - 2 * f);
        double a = crest(seed, i), b = crest(seed, i + 1);
        return a + (b - a) * s;
    }
    private static double crest(long seed, long i) {
        double m = 0.45 + 0.55 * unit(seed, i, 1);
        return (i & 1) == 0 ? m : -m;
    }
    /** Smooth seeded 2-D value noise in [0, 1] (patches of about a cell across: worn spots, gravel, mud). */
    public static double noise2(long seed, double x, double z) {
        long i = (long) Math.floor(x), j = (long) Math.floor(z);
        double fx = x - i, fz = z - j, sx = fx * fx * (3 - 2 * fx), sz = fz * fz * (3 - 2 * fz);
        double a = unit(seed, i, j), b = unit(seed, i + 1, j), c = unit(seed, i, j + 1), d = unit(seed, i + 1, j + 1);
        return (a + (b - a) * sx) * (1 - sz) + (c + (d - c) * sx) * sz;
    }
}
