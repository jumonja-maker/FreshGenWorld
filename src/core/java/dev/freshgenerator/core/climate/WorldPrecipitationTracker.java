package dev.freshgenerator.core.climate;

/**
 * Camera-independent world-level precipitation envelope and rain-onset impulse tracker.
 *
 * <p>Advances strictly by executed simulation ticks ({@code dtTicks > 0}), uses rain hysteresis
 * ({@code >= 0.06} on, {@code <= 0.03} off), suppresses false startup impulses when joining an
 * already-raining world, and computes drying exclusively from global synoptic wind speed and
 * solar cycle (zero camera dependence).
 */
public final class WorldPrecipitationTracker {
    public static final double RAIN_ON_THRESHOLD = 0.06;
    public static final double RAIN_OFF_THRESHOLD = 0.03;
    public static final double ONSET_WET_CEILING = 0.18;
    public static final double ONSET_DECAY_TICKS = 120.0;
    public static final double WET_TAU_TICKS = 600.0;
    public static final double DRY_TAU_BASE_TICKS = 1100.0;
    /** Unified sky exposure for an understory crown beneath 3+ overhead foliage blocks. */
    public static final double UNDERSTORY_SKY_EXPOSURE = 0.35;

    private boolean initialized;
    private boolean rainingNow;
    private double wetnessEnvelope;
    private double rainOnsetEnvelope;

    public void reset() {
        initialized = false;
        rainingNow = false;
        wetnessEnvelope = 0.0;
        rainOnsetEnvelope = 0.0;
    }

    public boolean isInitialized() { return initialized; }

    public boolean isRainingNow() { return rainingNow; }

    public double wetness() { return wetnessEnvelope; }

    public double onset() { return rainOnsetEnvelope; }

    /**
     * Advances the world precipitation envelope by {@code dtTicks}. When {@code dtTicks <= 0}
     * (paused or frozen ticks), state remains completely unchanged.
     */
    public void step(long dtTicks, double rainLevel, double synopticWindSpeed, double daySine) {
        if (dtTicks <= 0L) return;
        double rain = Math.clamp(rainLevel, 0.0, 1.0);
        if (!initialized) {
            initialized = true;
            rainingNow = rain >= RAIN_ON_THRESHOLD;
            wetnessEnvelope = rainingNow ? Math.clamp(0.5 * rain, 0.0, 1.0) : 0.0;
            rainOnsetEnvelope = 0.0;
            return;
        }
        boolean wasRaining = rainingNow;
        if (rainingNow) {
            if (rain <= RAIN_OFF_THRESHOLD) rainingNow = false;
        } else {
            if (rain >= RAIN_ON_THRESHOLD) rainingNow = true;
        }

        if (!wasRaining && rainingNow && wetnessEnvelope < ONSET_WET_CEILING) {
            rainOnsetEnvelope = 1.0;
        } else if (rainOnsetEnvelope > 0.0) {
            rainOnsetEnvelope *= Math.exp(-dtTicks / ONSET_DECAY_TICKS);
            if (rainOnsetEnvelope < 1e-4) rainOnsetEnvelope = 0.0;
        }

        if (rainingNow) {
            double alpha = -Math.expm1(-dtTicks / WET_TAU_TICKS);
            wetnessEnvelope = Math.clamp(wetnessEnvelope + (rain - wetnessEnvelope) * alpha, 0.0, 1.0);
        } else if (wetnessEnvelope > 0.0) {
            double tauDry = dryingTau(synopticWindSpeed, daySine);
            wetnessEnvelope *= Math.exp(-dtTicks / tauDry);
            if (wetnessEnvelope < 1e-4) wetnessEnvelope = 0.0;
        }
    }

    /**
     * Advances calm drying and clears transient onset across a confirmed night sleep skip
     * without inventing a rainstorm or gust burst during skipped ticks.
     */
    public void onSleepSkip(long skippedTicks, double synopticWindSpeed) {
        if (skippedTicks <= 0L || !initialized) return;
        rainOnsetEnvelope = 0.0;
        if (!rainingNow && wetnessEnvelope > 0.0) {
            double tauDry = dryingTau(synopticWindSpeed, 0.0);
            wetnessEnvelope *= Math.exp(-skippedTicks / tauDry);
            if (wetnessEnvelope < 1e-4) wetnessEnvelope = 0.0;
        }
    }

    /** Global drying time constant in ticks, driven purely by synoptic wind and solar cycle. */
    public static double dryingTau(double synopticWindSpeed, double daySine) {
        double rateMul = 0.70 + 0.06 * Math.clamp(synopticWindSpeed, 0.0, 14.0) + 0.35 * Math.max(0.0, daySine);
        return DRY_TAU_BASE_TICKS / rateMul;
    }

    /**
     * Advances per-crown local wetness memory so placing a roof over a wet tree lets it dry
     * gradually, while removing a roof after a dry-sky rain does not soak a dry tree instantly.
     */
    public static double stepLocalCrownWetness(double currentWet, long dtTicks, boolean worldRaining,
                                               boolean liquidRainAtCrown, double rainLevel,
                                               double skyExposure, double synopticWindSpeed, double daySine) {
        double wet = Math.clamp(currentWet, 0.0, 1.0);
        if (dtTicks <= 0L) return wet;
        double exp = Math.clamp(skyExposure, 0.0, 1.0);
        if (worldRaining && liquidRainAtCrown && exp > 1e-4) {
            double target = Math.clamp(rainLevel, 0.0, 1.0) * exp;
            double alpha = -Math.expm1(-dtTicks / WET_TAU_TICKS);
            return Math.clamp(wet + (target - wet) * alpha, 0.0, 1.0);
        }
        if (wet <= 0.0) return 0.0;
        double tauDry = dryingTau(synopticWindSpeed, daySine);
        double next = wet * Math.exp(-dtTicks / tauDry);
        return next < 1e-4 ? 0.0 : next;
    }
}
