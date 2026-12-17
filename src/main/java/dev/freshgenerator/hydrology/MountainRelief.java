package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.hydro.BaseTerrain;

import static dev.freshgenerator.core.hydro.HydroClimate.smooth;

// Precompute derivatives at the native 4-block grid. Neighbouring chunks share all edge values.
final class MountainRelief {
    private final BaseTerrain terrain;
    private final int x0, z0;
    private final double[] slopes = new double[25], hollows = new double[25];
    private double[] moisture, temperature, dry;

    MountainRelief(BaseTerrain terrain, int x0, int z0) {
        this.terrain = terrain;
        this.x0 = x0;
        this.z0 = z0;
        // Sample the 45 unique nodes of the 7x7 stencil (minus its 4 unused corners) once instead of 125 times.
        double[] h = new double[49];
        for (int gj = 0; gj <= 6; gj++) for (int gi = 0; gi <= 6; gi++) {
            if ((gi == 0 || gi == 6) && (gj == 0 || gj == 6)) continue;
            h[7 * gj + gi] = terrain.corner(x0 + 4 * (gi - 1), z0 + 4 * (gj - 1));
        }
        for (int j = 0; j <= 4; j++) for (int i = 0; i <= 4; i++) {
            int k = 5 * j + i, p = 7 * (j + 1) + (i + 1);
            double w = h[p - 1], e = h[p + 1], n = h[p - 7], s = h[p + 7];
            slopes[k] = Math.hypot(e - w, n - s) / 8;
            hollows[k] = Math.clamp((w + e + n + s) * .25 - h[p], -1, 1);
        }
    }

    double slope(int x, int z) { return sample(slopes, x, z); }
    double hollow(int x, int z) { return sample(hollows, x, z); }

    double moisture(int x, int z) {
        ensureMoisture();
        return blend(moisture, 0, 2, x / 16., z / 16.);
    }

    double temperature(int x, int z) {
        ensureTemperature();
        return blend(temperature, 0, 2, x / 16., z / 16.);
    }

    double dry(int x, int z) {
        if (dry == null) {
            ensureMoisture();
            ensureTemperature();
            dry = new double[4];
            for (int c = 0; c < 4; c++) {
                dry[c] = .65 * (1 - smooth(-.38, -.08, moisture[c]))
                        + .35 * smooth(.15, .60, temperature[c]);
            }
        }
        return blend(dry, 0, 2, x / 16., z / 16.);
    }

    private void ensureMoisture() {
        if (moisture != null) return;
        var input = terrain.inputs();
        moisture = new double[] {
                input.moisture(x0, z0), input.moisture(x0 + 16, z0),
                input.moisture(x0, z0 + 16), input.moisture(x0 + 16, z0 + 16)
        };
    }

    private void ensureTemperature() {
        if (temperature != null) return;
        var input = terrain.inputs();
        temperature = new double[] {
                input.temperature(x0, z0), input.temperature(x0 + 16, z0),
                input.temperature(x0, z0 + 16), input.temperature(x0 + 16, z0 + 16)
        };
    }

    private static double sample(double[] a, int x, int z) {
        int i = Math.min(x >> 2, 3), j = Math.min(z >> 2, 3);
        return blend(a, 5*j + i, 5, x * .25 - i, z * .25 - j);
    }

    private static double blend(double[] a, int i, int stride, double u, double v) {
        return (a[i] * (1-u) + a[i+1] * u) * (1-v)
                + (a[i+stride] * (1-u) + a[i+stride+1] * u) * v;
    }
}
