package dev.freshgenerator.core;

/** Ancient massifs: the old crystalline basement of the continents (shields and cratons) where it lies near the surface
 * - regions 2-6 km across (user request 30.11, docs/underworld-ocean-1.0.md). Banded iron formations and the
 * kimberlite pipes of diamonds belong to these old, cold, thick parts of the crust (the Canadian, Baltic and Siberian
 * shields, the Kaapvaal craton). A pure seeded field, 0..1. */
public final class Craton {
    private final GradientNoise noise;

    public Craton(long seed) { noise = new GradientNoise(seed ^ 0x1F83D9ABFB41BD6BL); }

    /** Weight of the ancient basement at (x, z), 0..1 (about a third of the land is clearly in a massif). */
    public double weight(double x, double z) { return smooth(0.02, 0.26, noise.fractal(x, z, 3400, 2)); }

    static double smooth(double a, double b, double v) {
        double t = (v - a) / (b - a);
        t = t < 0 ? 0 : t > 1 ? 1 : t;
        return t * t * (3 - 2 * t);
    }
}
