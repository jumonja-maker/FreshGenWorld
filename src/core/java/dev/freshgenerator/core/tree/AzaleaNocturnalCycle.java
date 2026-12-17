package dev.freshgenerator.core.tree;

/**
 * Pure domain rules for the "lunar" azalea lifecycle:
 * soft natural-crown glow, strict nocturnal growth & surface-only reproduction,
 * anti-carpet 14-block spacing, and dusk-to-dawn firefly activity.
 */
public final class AzaleaNocturnalCycle {
    private AzaleaNocturnalCycle() {}

    /** Soft lunar block-light levels emitted by natural (non-persistent) azalea leaves. */
    public static final int LEAVES_LIGHT = 9;
    public static final int FLOWERING_LEAVES_LIGHT = 10;

    /** Standard Overworld day length in ticks. */
    public static final long DAY_LENGTH = 24000L;
    /** Growth and self-seeding night window (matches vanilla dusk/dawn darkness without triggering in daytime rain). */
    public static final long NIGHT_START = 12500L;
    public static final long NIGHT_END = 23500L;

    /** Firefly activity window: gather softly at early twilight, persist all night, fade gently at sunrise. */
    public static final long FIREFLY_START = 12200L;
    public static final long FIREFLY_END = 23200L;

    /** Surface dispersal ring and neighborhood anti-carpet limits (in blocks). */
    public static final int DISPERSAL_MIN_RADIUS = 10;
    public static final int DISPERSAL_MAX_RADIUS = 14;
    public static final int ANTI_CARPET_RADIUS = 14;
    public static final int MAX_NEARBY_MATURE_AZALEAS = 1;

    /** Natural azalea foliage softly illuminates nights and caves; player-placed persistent leaves stay dark. */
    public static int crownLightEmission(boolean flowering, boolean persistent) {
        if (persistent) return 0;
        return flowering ? FLOWERING_LEAVES_LIGHT : LEAVES_LIGHT;
    }

    public static long timeOfDay(long overworldClockTime) {
        return Math.floorMod(overworldClockTime, DAY_LENGTH);
    }

    /** Strictly night time in non-fixed-time dimensions (Overworld). */
    public static boolean isNocturnalGrowthWindow(long overworldClockTime, boolean hasFixedTime) {
        if (hasFixedTime) return false;
        long t = timeOfDay(overworldClockTime);
        return t >= NIGHT_START && t < NIGHT_END;
    }

    /** Dusk-through-night window for surface azalea fireflies. */
    public static boolean isFireflyNight(long overworldClockTime, boolean hasFixedTime) {
        if (hasFixedTime) return false;
        long t = timeOfDay(overworldClockTime);
        return t >= FIREFLY_START && t < FIREFLY_END;
    }

    /**
     * Whether an azalea sapling may advance to a dynamic tree on this callback.
     * Bonemeal works at any time of day; natural scheduled ticks require night and open sky or torch light.
     */
    public static boolean canSaplingAdvance(long overworldClockTime, boolean hasFixedTime,
                                            int skyLight, int blockLight, boolean bonemeal) {
        if (bonemeal) return true;
        if (!isNocturnalGrowthWindow(overworldClockTime, hasFixedTime)) return false;
        return Math.max(skyLight, blockLight) >= 9;
    }

    /**
     * Delay until the next scheduled growth tick for an azalea sapling.
     * During daylight, aligns the wake-up shortly after dusk instead of polling blindly.
     */
    public static int ticksUntilGrowthRetry(long overworldClockTime, boolean hasFixedTime, int jitter) {
        int j = Math.floorMod(jitter, 1601);
        if (hasFixedTime || isNocturnalGrowthWindow(overworldClockTime, false)) {
            return 800 + j;
        }
        long t = timeOfDay(overworldClockTime);
        long untilDusk = t < NIGHT_START ? (NIGHT_START - t) : (DAY_LENGTH - t + NIGHT_START);
        long delay = Math.clamp(untilDusk, 200L, 12800L) + 200L + (j % 800);
        return (int) delay;
    }

    /**
     * Pure gate for mature azalea self-seeding:
     * surface only (parent and spot both see sky), night only, zero existing azalea saplings
     * and at most one mature azalea (the parent itself) within 14 blocks of the target spot.
     */
    public static boolean canSelfSeed(long overworldClockTime, boolean hasFixedTime,
                                      boolean parentCanSeeSky, boolean spotCanSeeSky,
                                      int nearbySaplings, int nearbyMatureAzaleas) {
        if (!isNocturnalGrowthWindow(overworldClockTime, hasFixedTime)) return false;
        if (!parentCanSeeSky || !spotCanSeeSky) return false;
        return nearbySaplings == 0 && nearbyMatureAzaleas <= MAX_NEARBY_MATURE_AZALEAS;
    }

    /**
     * Smooth organic bioluminescent breathing factor in [0.42, 1.0].
     * Never drops to zero while active at night so fireflies pulse gently without blinking out.
     */
    public static float fireflyPulse(double timeSeconds, double phaseOffset) {
        double primary = 0.5 + 0.5 * Math.sin(timeSeconds * 1.35 + phaseOffset);
        double harmonic = 0.5 + 0.5 * Math.sin(timeSeconds * 0.53 + phaseOffset * 1.73);
        double blend = 0.72 * primary + 0.28 * harmonic;
        return (float) (0.42 + 0.58 * (blend * blend * (3.0 - 2.0 * blend)));
    }

    /**
     * Target firefly count scaled by actual azalea crown leaf count (growth stage).
     * Even the largest mature azalea stays gentle and restrained (max 5 fireflies per tree).
     */
    public static int firefliesForCrownSize(int leafCount, boolean flowering) {
        if (leafCount <= 0) return 0;
        if (leafCount < 24) return flowering ? 1 : 0;
        if (leafCount < 80) return 2;
        if (leafCount < 180) return 3;
        return flowering ? 5 : 4;
    }
}
