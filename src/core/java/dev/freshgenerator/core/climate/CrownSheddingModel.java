package dev.freshgenerator.core.climate;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.tree.AzaleaNocturnalCycle;

/**
 * Pure closed-form species-differentiated crown foliage wear & shedding model (Plan 2.1 § 6.2).
 *
 * <p>Key physical invariants:
 * <ul>
 *   <li>Relative remaining pool {@code r = clamp(looseUnits / max(eqUnits, 1e-4), 0, 1)} so evergreen
 *       spruce starts at {@code r = 1.0} (100% relative pool) rather than falsely exhausted.</li>
 *   <li>Single smooth {@code fWear(wear, r)} with strict exhaustion priority as {@code r -> 0}.</li>
 *   <li>Purely linear capacity {@code poolCap = 6.0 * poolCapMul * area} giving exact conservation
 *       ({@code 0.000} error) across chunk-border merges and splits.</li>
 *   <li>Strict conservation order: {@code available -> actual = min(requested, available) -> stripLoad & visibleRate}.</li>
 *   <li>Zero shedding inside sealed shelter ({@code shelter <= 1e-4}) before all weather/diurnal terms.</li>
 * </ul>
 */
public final class CrownSheddingModel {
    private CrownSheddingModel() {}

    /** Seven in-game days drift period for individual crown readiness. */
    public static final long READINESS_DRIFT_TICKS = 168_000L;
    /** Linear base units per crown column before species multiplier. */
    public static final double BASE_UNITS_PER_COL = 6.0;

    public enum DiurnalMode {
        NONE,
        CHERRY_DAY,
        AZALEA_NOCTURNAL,
        DRY_GUST_25,
        DRY_GUST_20,
        ACACIA_DRY_DAY,
        PALE_TWILIGHT
    }

    /** Species-specific crown wear, recovery, fatigue, and threshold parameters (12 profiles). */
    public enum SpeciesWearProfile {
        CHERRY_PETAL(0.75, 0.28, 0.96, 0.75, 10_000.0, 28_000.0, 0.12, 0.65, 0.82, 1.55, 0.055, 1.90, 0.003, DiurnalMode.CHERRY_DAY),
        AZALEA_PETAL(1.05, 0.24, 0.92, 0.75, 12_000.0, 30_000.0, 0.11, 0.60, 0.84, 1.55, 0.045, 1.50, 0.002, DiurnalMode.AZALEA_NOCTURNAL),
        POPLAR(1.95, 0.22, 0.95, 0.85, 13_000.0, 34_000.0, 0.12, 0.65, 0.80, 1.65, 0.042, 1.40, 0.0, DiurnalMode.DRY_GUST_25),
        BIRCH(2.25, 0.20, 0.92, 0.90, 15_000.0, 36_000.0, 0.11, 0.60, 0.80, 1.65, 0.040, 1.40, 0.0, DiurnalMode.DRY_GUST_20),
        ACACIA(2.55, 0.18, 0.86, 0.90, 20_000.0, 42_000.0, 0.09, 0.52, 0.84, 1.55, 0.032, 0.90, 0.0, DiurnalMode.ACACIA_DRY_DAY),
        PALE_OAK(2.45, 0.18, 0.85, 1.25, 24_000.0, 52_000.0, 0.07, 0.42, 0.78, 1.55, 0.028, 1.10, 0.0, DiurnalMode.PALE_TWILIGHT),
        OAK(2.75, 0.16, 0.84, 1.45, 26_000.0, 58_000.0, 0.065, 0.40, 0.76, 1.60, 0.026, 1.35, 0.0, DiurnalMode.NONE),
        AZALEA(2.95, 0.14, 0.76, 1.15, 26_000.0, 54_000.0, 0.060, 0.36, 0.86, 1.45, 0.022, 0.80, 0.0, DiurnalMode.NONE),
        DARK_OAK(3.75, 0.12, 0.74, 1.65, 30_000.0, 64_000.0, 0.055, 0.35, 0.78, 1.55, 0.020, 1.00, 0.0, DiurnalMode.NONE),
        JUNGLE(3.95, 0.14, 0.44, 1.30, 38_000.0, 72_000.0, 0.045, 0.26, 0.90, 1.25, 0.016, 0.95, 0.0, DiurnalMode.NONE),
        MANGROVE(4.20, 0.12, 0.40, 1.35, 42_000.0, 80_000.0, 0.040, 0.24, 0.92, 1.22, 0.015, 0.35, 0.0, DiurnalMode.NONE),
        SPRUCE_NEEDLE(5.20, 0.10, 0.34, 1.25, 48_000.0, 96_000.0, 0.035, 0.22, 0.94, 1.18, 0.010, 0.25, 0.0, DiurnalMode.DRY_GUST_25);

        public final double baseCrit;
        public final double eqMin;
        public final double eqMax;
        public final double poolCapMul;
        public final double tauLoose;
        public final double tauWear;
        public final double kFlex;
        public final double kStrip;
        public final double fatMin;
        public final double exhMax;
        public final double activeBaseRate;
        public final double rainOnsetBonus;
        public final double calmDrip;
        public final DiurnalMode diurnalMode;

        SpeciesWearProfile(double baseCrit, double eqMin, double eqMax, double poolCapMul,
                           double tauLoose, double tauWear, double kFlex, double kStrip,
                           double fatMin, double exhMax, double activeBaseRate,
                           double rainOnsetBonus, double calmDrip, DiurnalMode diurnalMode) {
            this.baseCrit = baseCrit;
            this.eqMin = eqMin;
            this.eqMax = eqMax;
            this.poolCapMul = poolCapMul;
            this.tauLoose = tauLoose;
            this.tauWear = tauWear;
            this.kFlex = kFlex;
            this.kStrip = kStrip;
            this.fatMin = fatMin;
            this.exhMax = exhMax;
            this.activeBaseRate = activeBaseRate;
            this.rainOnsetBonus = rainOnsetBonus;
            this.calmDrip = calmDrip;
            this.diurnalMode = diurnalMode;
        }

        public static SpeciesWearProfile fromPhysics(LeafAerodynamics.SpeciesPhysics physics) {
            return switch (physics) {
                case CHERRY_PETAL -> CHERRY_PETAL;
                case AZALEA_PETAL -> AZALEA_PETAL;
                case POPLAR -> POPLAR;
                case BIRCH -> BIRCH;
                case ACACIA -> ACACIA;
                case PALE_OAK -> PALE_OAK;
                case OAK -> OAK;
                case AZALEA -> AZALEA;
                case DARK_OAK -> DARK_OAK;
                case JUNGLE -> JUNGLE;
                case MANGROVE -> MANGROVE;
                case SPRUCE_NEEDLE -> SPRUCE_NEEDLE;
            };
        }
    }

    /** Mutable per-channel physical state (one for standard crowns, two independent channels for flowering azalea). */
    public static final class ChannelState {
        public double looseUnits;
        public double wear;
        public double visibleRate;
        public double lastGust;
        public boolean initialized;

        public void initEquilibrium(SpeciesWearProfile profile, int area, double readiness) {
            this.looseUnits = eqUnits(profile, area, readiness);
            this.wear = 0.0;
            this.visibleRate = 0.0;
            this.lastGust = 0.0;
            this.initialized = true;
        }

        public void copyFrom(ChannelState other) {
            this.looseUnits = other.looseUnits;
            this.wear = other.wear;
            this.visibleRate = other.visibleRate;
            this.lastGust = other.lastGust;
            this.initialized = other.initialized;
        }
    }

    /** Purely linear crown pool capacity in abstract loose-leaf units (exact conservation on merge/split). */
    public static double poolCap(SpeciesWearProfile profile, int area) {
        if (area <= 0) return 0.0;
        return BASE_UNITS_PER_COL * profile.poolCapMul * area;
    }

    public static double eqLoose(SpeciesWearProfile profile, double readiness) {
        double rd = Math.clamp(readiness, 0.0, 1.0);
        return profile.eqMin + (profile.eqMax - profile.eqMin) * rd;
    }

    public static double eqUnits(SpeciesWearProfile profile, int area, double readiness) {
        return eqLoose(profile, readiness) * poolCap(profile, area);
    }

    /**
     * Deterministic per-crown readiness in {@code [0, 1]} with smooth 7-day individual drift
     * and growth-stage scaling ({@code stage >= 10} gives {@code 1.0}).
     */
    public static double readiness(long worldSeed, long ownerHash, long simTicks, int stage) {
        long h = GradientNoise.mix(worldSeed ^ ownerHash);
        double u0 = ((h >>> 11) & 0x1FFFFFL) / (double) (1L << 21);
        double phi = (((h >>> 32) & 0x1FFFFFL) / (double) (1L << 21)) * Math.TAU;
        double u = Math.clamp(u0 + 0.12 * Math.sin(Math.TAU * (simTicks / (double) READINESS_DRIFT_TICKS) + phi), 0.0, 1.0);
        double stageMul = 0.45 + 0.55 * WindField.smooth(0.0, 10.0, stage);
        return Math.clamp(Math.pow(u, 1.35) * stageMul, 0.0, 1.0);
    }

    /** Relative remaining pool {@code r in [0, 1]}. At equilibrium, every species has {@code r == 1.0}. */
    public static double relativePool(double looseUnits, double eqUnits) {
        return Math.clamp(looseUnits / Math.max(eqUnits, 1e-4), 0.0, 1.0);
    }

    /**
     * Single smooth wear/exhaustion threshold multiplier with strict exhaustion priority as {@code r -> 0}.
     * At full pool ({@code r == 1}), mechanical fatigue softens the threshold toward {@code fatMin};
     * as relative pool depletes ({@code r < 0.45}), threshold rises smoothly toward {@code exhMax}.
     */
    public static double fWear(SpeciesWearProfile profile, double wear, double r) {
        double w = Math.clamp(wear, 0.0, 1.0);
        double rem = Math.clamp(r, 0.0, 1.0);
        double sFat = WindField.smooth(0.12, 0.55, w) * WindField.smooth(0.25, 0.65, rem);
        double fFat = 1.0 - (1.0 - profile.fatMin) * sFat;
        double sExh = WindField.smooth(0.45, 0.05, rem);
        return fFat * (1.0 - sExh) + profile.exhMax * sExh;
    }

    /** Foliage distance-from-trunk multiplier ({@code 1.10} at trunk d=1, {@code 0.98} at d=4, {@code 0.86} at tip d=7). */
    public static double distMul(double meanDist) {
        return 1.14 - 0.04 * Math.clamp(meanDist, 1.0, 7.0);
    }

    /** Windward edge exposure multiplier from {@code windwardExposure in [0, 1]}. */
    public static double edgeMul(double windwardExposure) {
        return 0.55 + 0.90 * Math.clamp(windwardExposure, 0.0, 1.0);
    }

    /** Topographic prominence multiplier (exposed ridge crowns shed more readily than sheltered hollows). */
    public static double promMul(double prominence) {
        return 1.0 + 0.35 * Math.clamp(prominence / 24.0, -0.5, 1.0);
    }

    /** Smooth species diurnal / atmospheric accent multiplier. */
    public static double diurnalMul(SpeciesWearProfile profile, long overworldClock,
                                    double gustNow, double crownWet, boolean overcast) {
        long tod = Math.floorMod(overworldClock, 24_000L);
        double daySine = Math.sin(Math.TAU * tod / 24_000.0);
        double dry = 1.0 - Math.clamp(crownWet, 0.0, 1.0);
        double gPos = Math.clamp(gustNow, 0.0, 1.0);
        return switch (profile.diurnalMode) {
            case NONE -> 1.0;
            case CHERRY_DAY -> 1.0 + 0.30 * Math.max(0.0, daySine) - 0.25 * Math.max(0.0, -daySine);
            case AZALEA_NOCTURNAL -> 1.0 + 0.35 * nocturnalSmooth(tod);
            case DRY_GUST_25 -> 1.0 + 0.25 * gPos * dry;
            case DRY_GUST_20 -> 1.0 + 0.20 * gPos * dry;
            case ACACIA_DRY_DAY -> 1.0 + 0.35 * Math.max(0.0, daySine) * dry - 0.20 * Math.max(0.0, -daySine);
            case PALE_TWILIGHT -> {
                double twilight = overcast ? 1.0 : Math.clamp(1.0 - Math.abs(daySine) * 1.4, 0.0, 1.0);
                yield 1.0 + 0.20 * twilight;
            }
        };
    }

    /** Smooth transition [0..1] around {@link AzaleaNocturnalCycle#NIGHT_START}..{@link AzaleaNocturnalCycle#NIGHT_END}. */
    public static double nocturnalSmooth(long timeOfDay) {
        long t = Math.floorMod(timeOfDay, AzaleaNocturnalCycle.DAY_LENGTH);
        double rise = WindField.smooth(AzaleaNocturnalCycle.NIGHT_START - 400.0, AzaleaNocturnalCycle.NIGHT_START + 400.0, t);
        double fall = 1.0 - WindField.smooth(AzaleaNocturnalCycle.NIGHT_END - 400.0, AzaleaNocturnalCycle.NIGHT_END + 400.0, t);
        return Math.clamp(rise * fall, 0.0, 1.0);
    }

    /**
     * Advances a single crown channel by {@code dtTicks} (typically 20 ticks = 1.0 s) and returns
     * the actual detached units {@code actual} strictly bounded by available pool.
     */
    public static double stepChannel(ChannelState st, SpeciesWearProfile profile, int area,
                                     long dtTicks, double readiness,
                                     double hSpeed, double gustNow, double shelter,
                                     double meanDist, double windwardExposure, double prominence,
                                     double skyExposure, double rainOnset, double crownWet,
                                     long overworldClock, boolean overcast) {
        if (dtTicks <= 0L || area <= 0) {
            st.visibleRate = 0.0;
            return 0.0;
        }
        double cap = poolCap(profile, area);
        double eq = eqUnits(profile, area, readiness);
        if (!st.initialized) {
            st.initEquilibrium(profile, area, readiness);
            st.lastGust = gustNow;
        }

        // 1. Recovery before detachment
        st.looseUnits += (eq - st.looseUnits) * (-Math.expm1(-dtTicks / profile.tauLoose));
        st.looseUnits = Math.clamp(st.looseUnits, 0.0, cap);
        st.wear *= Math.exp(-dtTicks / profile.tauWear);
        if (st.wear < 1e-6) st.wear = 0.0;

        double dtSec = dtTicks / 20.0;
        double r = relativePool(st.looseUnits, eq);
        double fw = fWear(profile, st.wear, r);
        double clampedShelter = Math.clamp(shelter, 0.0, 1.0);
        double gustSurge = Math.clamp((gustNow - st.lastGust) / dtSec, 0.0, 1.35);
        st.lastGust = gustNow;

        double uEff = Math.max(0.0, hSpeed)
                + 1.8 * Math.max(0.0, gustNow) * clampedShelter
                + 2.0 * gustSurge * clampedShelter;
        double vCrit = profile.baseCrit * (1.38 - 0.62 * Math.clamp(readiness, 0.0, 1.0)) * fw * distMul(meanDist);
        double diurnal = diurnalMul(profile, overworldClock, gustNow, crownWet, overcast);

        // 2. Requested rate (strict zero in sealed shelter before all modifiers)
        double ownerRate;
        if (clampedShelter <= 1e-4) {
            ownerRate = 0.0;
        } else if (uEff > vCrit) {
            double ex = (uEff - vCrit) / Math.max(0.5, profile.baseCrit);
            double press = Math.tanh(0.45 * ex * ex + 0.35 * ex);
            double rainFactor = 1.0 + profile.rainOnsetBonus
                    * (Math.clamp(skyExposure, 0.0, 1.0) * Math.clamp(rainOnset, 0.0, 1.0));
            ownerRate = area * profile.activeBaseRate * press * r
                    * edgeMul(windwardExposure) * promMul(prominence) * rainFactor * diurnal;
        } else if (profile.calmDrip > 0.0 && readiness > 0.45) {
            ownerRate = area * profile.calmDrip * r * diurnal;
        } else {
            ownerRate = 0.0;
        }

        // 3. Strict conservation BEFORE stripLoad and visibleRate
        double available = Math.max(0.0, st.looseUnits);
        double requested = Math.max(0.0, ownerRate) * dtSec;
        double actual = Math.min(requested, available);
        st.looseUnits = Math.max(0.0, available - actual);

        // 4. Mechanical flex + strip load wear (from actual detached units only!)
        double flex = Math.max(0.0, (uEff - 0.65 * profile.baseCrit) / profile.baseCrit);
        double mechFlex = profile.kFlex * Math.pow(flex, 1.5)
                * (1.0 + 0.45 * Math.clamp(crownWet, 0.0, 1.0)) * (dtSec / 60.0);
        double stripLoad = profile.kStrip * (actual / Math.max(cap, 1.0));
        st.wear = Math.min(1.0, st.wear + mechFlex + stripLoad);
        st.visibleRate = actual / dtSec;
        return actual;
    }

    /** Advances only calm recovery across a confirmed night sleep skip (never applies current squall). */
    public static void onSleepSkip(ChannelState st, SpeciesWearProfile profile, int area,
                                   long skippedTicks, double readiness) {
        if (skippedTicks <= 0L || area <= 0 || !st.initialized) return;
        double cap = poolCap(profile, area);
        double eq = eqUnits(profile, area, readiness);
        st.looseUnits = Math.clamp(st.looseUnits + (eq - st.looseUnits) * (-Math.expm1(-skippedTicks / profile.tauLoose)), 0.0, cap);
        st.wear *= Math.exp(-skippedTicks / profile.tauWear);
        if (st.wear < 1e-6) st.wear = 0.0;
        st.visibleRate = 0.0;
    }

    /** Conserves exact absolute looseUnits when two fragments of the same crown merge. */
    public static void merge(ChannelState a, int areaA, ChannelState b, int areaB, ChannelState out) {
        int total = Math.max(1, areaA + areaB);
        out.looseUnits = Math.max(0.0, a.looseUnits) + Math.max(0.0, b.looseUnits);
        out.wear = Math.clamp((a.wear * Math.max(0, areaA) + b.wear * Math.max(0, areaB)) / total, 0.0, 1.0);
        out.visibleRate = a.visibleRate + b.visibleRate;
        out.lastGust = 0.5 * (a.lastGust + b.lastGust);
        out.initialized = a.initialized || b.initialized;
    }

    /** Conserves exact absolute looseUnits when a combined crown splits proportionally by area. */
    public static void split(ChannelState source, int sourceArea, int partArea, ChannelState out) {
        if (sourceArea <= 0 || partArea <= 0) {
            out.looseUnits = 0.0;
            out.wear = source.wear;
            out.visibleRate = 0.0;
            out.lastGust = source.lastGust;
            out.initialized = source.initialized;
            return;
        }
        double frac = Math.clamp(partArea / (double) sourceArea, 0.0, 1.0);
        out.looseUnits = Math.max(0.0, source.looseUnits) * frac;
        out.wear = source.wear;
        out.visibleRate = source.visibleRate * frac;
        out.lastGust = source.lastGust;
        out.initialized = source.initialized;
    }

    /**
     * Exact windward exposure in {@code [0, 1]} using outward face normals:
     * East (+X), West (-X), South (+Z), North (-Z), with {@code max(0, -n · unitWind)}.
     * When wind blows +X, the west face is windward; in calm ({@code hWind < 0.05}), returns {@code 0.0}.
     */
    public static double windwardExposure(double openE, double openW, double openS, double openN,
                                          int area, double ux, double uz) {
        if (area <= 0) return 0.0;
        double h = Math.hypot(ux, uz);
        if (h < 0.05) return 0.0;
        double wx = ux / h, wz = uz / h;
        double sum = openE * Math.max(0.0, -wx)
                + openW * Math.max(0.0, wx)
                + openS * Math.max(0.0, -wz)
                + openN * Math.max(0.0, wz);
        return Math.clamp(sum / area, 0.0, 1.0);
    }
}
