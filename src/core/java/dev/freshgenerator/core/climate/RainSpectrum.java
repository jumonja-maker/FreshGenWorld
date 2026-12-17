package dev.freshgenerator.core.climate;

import dev.freshgenerator.core.GradientNoise;

/**
 * Multi-spectrum physical rain regime and 4-class droplet microphysics
 * (Marshall-Palmer 1948, Gunn-Kinzer 1949, Villermaux-Bossa 2009).
 *
 * <p>Drives smooth continuous evolution across drizzle / sun-shower, steady rain, heavy downpour,
 * and storm squalls with wind-whipped fine spray (spindrift), synchronized with {@link WindField}.
 */
public final class RainSpectrum {
    public static final int LARGE_DROP = 0;
    public static final int MEDIUM_DROP = 1;
    public static final int DRIZZLE_DROP = 2;
    public static final int STORM_SPRAY = 3;

    /** Photographic shutter time (seconds) converting velocity magnitude into motion-blurred streak length. */
    public static final double SHUTTER_SECONDS = 0.022;

    /** Instantaneous smooth rain regime state. All shares sum to 1.0 when {@code intensity > 0}. */
    public record Regime(
            double intensity,
            double squall,
            double windBoost,
            double largeShare,
            double mediumShare,
            double drizzleShare,
            double sprayShare,
            double densityFactor
    ) {
        public static final Regime DRY = new Regime(0, 0, 0, 0, 0, 0, 0, 0);
    }

    private final GradientNoise rainBands;
    private final GradientNoise squallCells;

    public RainSpectrum(long seed) {
        this.rainBands = new GradientNoise(seed ^ 0x5241494E_42414E44L);
        this.squallCells = new GradientNoise(seed ^ 0x53515541_4C4C5331L);
    }

    /**
     * Evaluates the continuous rain regime at {@code (x, z)} advected by the wind's exact phase.
     * Smoothly mixes light drizzle, steady rain, heavy downpours, and gusting storm spray.
     */
    public Regime evaluate(WindField.Phase phase, double x, double z,
                           double rainLevel, double thunderLevel, double biomeHumidity, double localGust) {
        double rain = Math.clamp(rainLevel, 0.0, 1.0);
        if (rain <= 0.005) return Regime.DRY;
        double thunder = Math.clamp(thunderLevel, 0.0, 1.0);
        double humidity = Math.clamp(biomeHumidity, 0.0, 1.0);
        double gust = Math.clamp(localGust, -0.35, 1.0);

        // Mesoscale rainbands advected seamlessly by WindField.Phase (zero drift on large coordinates)
        double bx = x - phase.frontX();
        double bz = z - phase.frontZ();
        double band = 0.5 + 0.5 * (0.68 * rainBands.value(bx / 520.0, bz / 520.0)
                + 0.32 * rainBands.value(bx / 180.0, bz / 180.0));
        double cell = 0.5 + 0.5 * squallCells.value((x - phase.gustX() * 0.5) / 210.0,
                (z - phase.gustZ() * 0.5) / 210.0);

        // Base rain intensity ranges naturally from light drizzle (~0.12) up to heavy squall (1.0)
        double modulated = 0.14 + 0.72 * band + 0.18 * (humidity - 0.5) + 0.36 * thunder;
        double intensity = Math.clamp(rain * modulated, 0.08 * rain, 1.0);

        // Squall / storminess surges during thunder or when a strong gust coincides with a heavy rain cell
        double rawSquall = 0.58 * thunder
                + 0.48 * WindField.smooth(0.42, 0.92, intensity) * WindField.smooth(0.10, 0.85, cell)
                + 0.30 * Math.max(0.0, gust) * WindField.smooth(0.35, 0.80, intensity);
        double squall = Math.clamp(rawSquall * rain, 0.0, 1.0);

        // Coupled wind boost fed back into WindField so storm gusts and storm spray arrive in unison
        double windBoost = Math.clamp(0.45 * squall + 0.25 * WindField.smooth(0.55, 1.0, intensity), 0.0, 1.0);

        // Smooth 4-class droplet spectrum weights (Marshall-Palmer + storm bag-breakup/spindrift)
        double wDrizzle = 0.86 * (1.0 - WindField.smooth(0.14, 0.58, intensity)) + 0.07;
        double wLarge = 0.44 * WindField.smooth(0.34, 0.86, intensity) * (0.70 + 0.30 * squall);
        double wSpray = 0.36 * WindField.smooth(0.24, 0.88, squall)
                * (0.55 + 0.45 * WindField.smooth(-0.05, 0.65, gust));
        double wMedium = Math.max(0.14, 1.0 - wDrizzle - wLarge - wSpray);
        double sum = wLarge + wMedium + wDrizzle + wSpray;

        double largeShare = wLarge / sum;
        double mediumShare = wMedium / sum;
        double drizzleShare = wDrizzle / sum;
        double sprayShare = wSpray / sum;

        // Perceived drop density scales smoothly from delicate drizzle (0.28) to blinding squall (1.0)
        double density = Math.clamp(0.22 + 0.62 * intensity + 0.24 * squall, 0.12 * rain, 1.0);
        return new Regime(intensity, squall, windBoost, largeShare, mediumShare, drizzleShare, sprayShare, density);
    }

    /** Selects droplet class 0..3 from cumulative regime shares. */
    public static int pickKind(Regime r, double rand01) {
        double p = Math.clamp(rand01, 0.0, 0.999999);
        if (p < r.largeShare) return LARGE_DROP;
        p -= r.largeShare;
        if (p < r.mediumShare) return MEDIUM_DROP;
        p -= r.mediumShare;
        if (p < r.drizzleShare) return DRIZZLE_DROP;
        return STORM_SPRAY;
    }

    /** Perceptual terminal fall velocity w_t (blocks/s) by droplet class (Gunn & Kinzer scaled to MC blocks). */
    public static double fallSpeed(int kind, double rand01) {
        double u = Math.clamp(rand01, 0.0, 1.0);
        return switch (kind) {
            case LARGE_DROP -> 14.5 + 4.0 * u;
            case MEDIUM_DROP -> 9.5 + 4.0 * u;
            case DRIZZLE_DROP -> 2.2 + 2.6 * u;
            case STORM_SPRAY -> 0.7 + 1.2 * u;
            default -> 10.0;
        };
    }

    /** Aerodynamic drag relaxation time constant tau_relax (seconds) to match local 3D wind. */
    public static double relaxationTime(int kind) {
        return switch (kind) {
            case LARGE_DROP -> 0.75;
            case MEDIUM_DROP -> 0.32;
            case DRIZZLE_DROP -> 0.09;
            case STORM_SPRAY -> 0.04;
            default -> 0.32;
        };
    }

    /** Discrete exponential relaxation factor for time step dt (seconds). */
    public static double relaxationFactor(int kind, double dt) {
        return -Math.expm1(-dt / relaxationTime(kind));
    }

    /** Velocity-aligned streak length (blocks): intrinsic drop size + photographic shutter motion blur. */
    public static double streakLength(int kind, double speed, double rand01) {
        double s = Math.max(0.0, speed);
        double u = Math.clamp(rand01, 0.0, 1.0);
        return switch (kind) {
            case LARGE_DROP -> Math.clamp(0.14 + s * SHUTTER_SECONDS * (1.05 + 0.25 * u), 0.16, 0.72);
            case MEDIUM_DROP -> Math.clamp(0.09 + s * SHUTTER_SECONDS * (0.90 + 0.20 * u), 0.11, 0.50);
            case DRIZZLE_DROP -> Math.clamp(0.05 + s * SHUTTER_SECONDS * (0.55 + 0.15 * u), 0.055, 0.20);
            case STORM_SPRAY -> Math.clamp(0.14 + s * SHUTTER_SECONDS * (0.80 + 0.35 * u), 0.14, 0.52);
            default -> 0.25;
        };
    }

    /** Cross-sectional half-width (blocks) for crisp droplet rendering without chunky wallpaper stripes. */
    public static double halfWidth(int kind, double rand01) {
        double u = Math.clamp(rand01, 0.0, 1.0);
        return switch (kind) {
            case LARGE_DROP -> 0.022 + 0.008 * u;
            case MEDIUM_DROP -> 0.015 + 0.005 * u;
            case DRIZZLE_DROP -> 0.011 + 0.004 * u;
            case STORM_SPRAY -> 0.055 + 0.035 * u;
            default -> 0.016;
        };
    }

    /** Base opacity multiplier per class: large drops glisten crisply, storm spray stays airy and translucent. */
    public static double baseAlpha(int kind, double intensity, double squall) {
        return switch (kind) {
            case LARGE_DROP -> 0.52 + 0.30 * intensity;
            case MEDIUM_DROP -> 0.40 + 0.26 * intensity;
            case DRIZZLE_DROP -> 0.28 + 0.20 * intensity;
            case STORM_SPRAY -> 0.16 + 0.20 * squall;
            default -> 0.40;
        };
    }
}
