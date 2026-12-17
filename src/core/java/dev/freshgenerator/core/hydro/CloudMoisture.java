package dev.freshgenerator.core.hydro;

import dev.freshgenerator.core.LandBiomeRules;

import static dev.freshgenerator.core.hydro.HydroClimate.smooth;

/** Relative fog exposure in the cloud belt. The water budget is dimensionless, like root supply. */
public final class CloudMoisture {
    private CloudMoisture() {}

    public static double immersion(double y, double moisture) {
        double low = LandBiomeRules.CLOUD_LOW;
        double high = LandBiomeRules.PARAMO_LOW;
        double band = smooth(low - 22, low + 42, y) * (1 - smooth(high, high + 52, y));
        return band * smooth(-.10, .36, moisture);
    }

    /** Net fog drip available to a live crown. Shaded/interior foliage cannot be counted repeatedly.
     * Never increments root water contacts or pushes the tree above saturation. */
    public static double drip(double supply, int exposedLeafUnits, int y, double moisture) {
        if (exposedLeafUnits <= 0 || supply >= 1) return 0;
        double capture = exposedLeafUnits / (exposedLeafUnits + 210.);
        return Math.min(1 - supply, .12 * immersion(y, moisture) * capture);
    }
}
