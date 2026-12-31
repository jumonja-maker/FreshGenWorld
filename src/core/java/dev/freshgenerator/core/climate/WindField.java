package dev.freshgenerator.core.climate;

import dev.freshgenerator.core.GradientNoise;

import static dev.freshgenerator.core.GradientNoise.unit;

/**
 * World-seeded 3D wind field coupled to geography, elevation, slopes, valleys, water coasts,
 * forest canopies, diurnal thermals, and traveling 3D gusts.
 *
 * <p>All velocities are in blocks per second. Advection phase {@link Phase} has an exact O(1)
 * analytical antiderivative depending only on seed and world clock (zero spatial shear drift
 * even after tens of thousands of days, and zero coordinate rotation distortion at +-30,000,000).
 */
public final class WindField {
    /** 3D local wind vector (x, y, z) in blocks/s, magnitude {@code speed}, and dimensionless gust index. */
    public record Wind(double x, double y, double z, double speed, double gust) {
        public static final Wind CALM = new Wind(0, 0, 0, 0, 0);

        public double horizontalSpeed() {
            return Math.hypot(x, z);
        }
    }

    /** Analytical Lagrangian carrier displacement for weather bands and gusts. */
    public record Phase(long tick, double frontX, double frontZ, double gustX, double gustZ) {
        public static final Phase ZERO = new Phase(0, 0, 0, 0, 0);
    }

    /** Precomputed tick-level synoptic & diurnal scalars for one {@code (phase.tick, timeOfDay)} pair. */
    public record TickParams(long tick, long timeOfDay, double synopticAngle, double synopticSpeed,
                             double daySine, double diurnal) {}

    // Harmonic angular frequencies in radians per tick (periods ~1.35d, ~0.58d, ~0.27d)
    private static final double W1 = Math.TAU / 32_400.0;
    private static final double W2 = Math.TAU / 13_920.0;
    private static final double W3 = Math.TAU / 6_480.0;
    private static final double FRONT_RATE = 0.085;
    private static final double GUST_RATE = 0.235;

    private final long seed;
    private final double base;
    private final double cosBase, sinBase;
    private final double p1, p2, p3;
    private final double u0x, u0z;
    private final double ax1, ax2, ax3, az1, az2, az3;
    private final GradientNoise wave;
    private final GradientNoise burst;
    private final GradientNoise eddy;
    private final GradientNoise thermal;
    private final GradientNoise vortex;

    public WindField(long seed, double base) {
        this.seed = seed;
        this.base = normalize(base);
        this.cosBase = Math.cos(this.base);
        this.sinBase = Math.sin(this.base);
        this.p1 = Math.TAU * unit(seed, 572, 98);
        this.p2 = Math.TAU * unit(seed, 267, 56);
        this.p3 = Math.TAU * unit(seed, 913, 141);
        double carrierMag = 0.78 + 0.34 * unit(seed, 41, 89);
        this.u0x = Math.cos(this.base) * carrierMag;
        this.u0z = Math.sin(this.base) * carrierMag;
        // Orthogonal-plus-longitudinal harmonic swings so wind genuinely shifts direction over days.
        this.ax1 = 0.36 * Math.cos(this.base + 1.15);
        this.az1 = 0.36 * Math.sin(this.base + 1.15);
        this.ax2 = 0.22 * Math.cos(this.base - 0.85);
        this.az2 = 0.22 * Math.sin(this.base - 0.85);
        this.ax3 = 0.11 * Math.cos(this.base + 2.10);
        this.az3 = 0.11 * Math.sin(this.base + 2.10);
        this.wave = new GradientNoise(seed ^ 0x6fe832d72761662eL);
        this.burst = new GradientNoise(seed ^ 0x91d3a408f26c7b15L);
        this.eddy = new GradientNoise(seed ^ 0x2c9a71b54e8d310fL);
        this.thermal = new GradientNoise(seed ^ 0x4b1e89d203a7c561L);
        this.vortex = new GradientNoise(seed ^ 0x7a41c80e5932db47L);
    }

    public static WindField fromWorldSeed(long worldSeed) {
        long mixed = windSeed(worldSeed);
        return new WindField(mixed, baseAngle(mixed));
    }

    private static long windSeed(long worldSeed) {
        return GradientNoise.mix(worldSeed ^ 0x57494E44_46473236L);
    }

    private static double baseAngle(long windSeed) {
        return unit(windSeed, 19, 37) * Math.TAU;
    }

    /** Persistent downwind bearing in radians. No clock, gusts or per-site noise tables. */
    public static double prevailingAngle(long worldSeed, double x, double z) {
        long mixed = windSeed(worldSeed);
        return baseAngle(mixed) + regionalDeviation(mixed, x, z);
    }

    public long seed() { return seed; }

    public double baseAngle() { return base; }

    public static double smooth(double edge0, double edge1, double x) {
        double t = Math.clamp((x - edge0) / (edge1 - edge0), 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    static double normalize(double angle) {
        double a = angle % Math.TAU;
        return a < 0.0 ? a + Math.TAU : a;
    }

    private double carrierX(double tick) {
        return u0x + ax1 * Math.cos(W1 * tick + p1) + ax2 * Math.cos(W2 * tick + p2) + ax3 * Math.cos(W3 * tick + p3);
    }

    private double carrierZ(double tick) {
        return u0z + az1 * Math.sin(W1 * tick + p1) + az2 * Math.sin(W2 * tick + p2) + az3 * Math.sin(W3 * tick + p3);
    }

    private double integralX(double tick) {
        return u0x * tick
                + (ax1 / W1) * (Math.sin(W1 * tick + p1) - Math.sin(p1))
                + (ax2 / W2) * (Math.sin(W2 * tick + p2) - Math.sin(p2))
                + (ax3 / W3) * (Math.sin(W3 * tick + p3) - Math.sin(p3));
    }

    private double integralZ(double tick) {
        return u0z * tick
                + (az1 / W1) * (Math.cos(p1) - Math.cos(W1 * tick + p1))
                + (az2 / W2) * (Math.cos(p2) - Math.cos(W2 * tick + p2))
                + (az3 / W3) * (Math.cos(p3) - Math.cos(W3 * tick + p3));
    }

    /** Synoptic prevailing wind angle at the given world clock tick. */
    public double angle(long tick) {
        return normalize(Math.atan2(carrierZ(tick), carrierX(tick)));
    }

    /** Synoptic base wind speed (blocks/s) before topographic, canopy, weather, and gust modulation. */
    public double speed(long tick) {
        double d = tick / 24_000.0;
        double slow = 0.46 * Math.sin(1.93 * d + p1)
                + 0.28 * Math.sin(4.17 * d + p2)
                + 0.16 * Math.cos(7.85 * d + p3)
                + 0.10 * Math.sin(19.6 * d + p1 * 1.7 - p2);
        // Sub-hour mesoscale wind regime pulse (~3.5-6 min real time) so sessions span calm lulls to brisk winds
        double meso = 0.58 * Math.sin(tick * (Math.TAU / 7_200.0) + p2 * 1.3)
                + 0.42 * Math.cos(tick * (Math.TAU / 3_900.0) + p3 * 0.9);
        return 1.15 + 5.85 * smooth(-0.92, 0.92, slow) + 2.35 * smooth(-0.85, 0.85, meso);
    }

    /** Exact O(1) phase at {@code tick}. Zero spatial shear and instant across bed sleep or /time jumps. */
    public Phase phaseAt(long tick) {
        long t = Math.max(0L, tick);
        if (t == 0L) return Phase.ZERO;
        double ix = integralX(t);
        double iz = integralZ(t);
        return new Phase(t, FRONT_RATE * ix, FRONT_RATE * iz, GUST_RATE * ix, GUST_RATE * iz);
    }

    /** Advances {@code p} by {@code ticks} using the exact analytical antiderivative. */
    public Phase advance(Phase p, long ticks) {
        if (ticks <= 0L) return p;
        return phaseAt(p.tick + ticks);
    }

    /** Smooth regional mesoscale directional bend (+-12 deg, scale 2560 blocks), independent of time t. */
    public double regionalDeviation(double x, double z) {
        return regionalDeviation(seed, x, z);
    }

    private static double regionalDeviation(long seed, double x, double z) {
        long i = (long) Math.floor(x / 2560.0);
        long j = (long) Math.floor(z / 2560.0);
        double a = smooth(0, 1, x / 2560.0 - i);
        double b = smooth(0, 1, z / 2560.0 - j);
        double low = unit(seed ^ 0x11L, i, j) * (1 - a) + unit(seed ^ 0x11L, i + 1, j) * a;
        double high = unit(seed ^ 0x11L, i, j + 1) * (1 - a) + unit(seed ^ 0x11L, i + 1, j + 1) * a;
        return ((1 - b) * low + b * high - 0.5) * (Math.PI / 7.5);
    }

    /** Finer traveling gust-wave directional wobble (+-8 deg, scale 128 blocks). */
    public double deviation(double wx, double wz) {
        long i = (long) Math.floor(wx / 128.0);
        long j = (long) Math.floor(wz / 128.0);
        double a = smooth(0, 1, wx / 128.0 - i);
        double b = smooth(0, 1, wz / 128.0 - j);
        double low = unit(seed, i, j) * (1 - a) + unit(seed, i + 1, j) * a;
        double high = unit(seed, i, j + 1) * (1 - a) + unit(seed, i + 1, j + 1) * a;
        return ((1 - b) * low + b * high - 0.5) * (Math.PI / 22.0);
    }

    /** Precomputes tick-constant synoptic angle/speed and diurnal factors once per tick/phase. */
    public TickParams tickParams(long tick, long timeOfDay) {
        double ds = Math.sin(Math.TAU * Math.floorMod(timeOfDay, 24_000L) / 24_000.0);
        return new TickParams(tick, timeOfDay, angle(tick), speed(tick), ds, 0.88 + 0.22 * smooth(-0.45, 0.60, ds));
    }

    /** Multi-scale traveling gust index at {@code (x, z)} spanning calm lulls (~ -0.58),
     * moderate rolling swells, coherent gust fronts, and intermittent sharp fast squall streaks (up to ~ +1.45).
     */
    public double gustAt(Phase p, double x, double z) {
        // 1. Slow broad wind swell & calm lull troughs (scale ~210b)
        double sx = x - p.frontX * 1.35;
        double sz = z - p.frontZ * 1.35;
        double swell = wave.value(sx / 210.0, sz / 210.0);

        // 2. Coherent traveling gust fronts sweeping through forests (scale ~74b)
        double wx = x - p.gustX;
        double wz = z - p.gustZ;
        double front = wave.value(wx / 74.0, wz / 74.0);

        // 3. Fast elongated micro-burst / squall streaks advected faster than mean wind (1.65x gust speed)
        // Stretched 2.8x along prevailing base direction so gusts arrive as realistic sweeping ribbons
        double bx = x - p.gustX * 1.65;
        double bz = z - p.gustZ * 1.65;
        double cb = this.cosBase, sb = this.sinBase;
        double along = (bx * cb + bz * sb) / 108.0;
        double across = (-bx * sb + bz * cb) / 36.0;
        double rawStreak = burst.value(along, across);
        double streakPos = Math.max(0.0, rawStreak);
        // Nonlinear intermittency: most of the time quiet, occasionally fires a sharp high-speed burst
        double sharpBurst = streakPos * streakPos * 1.18;

        // 4. Rapid fine puff packet racing ahead (2.2x gust speed, scale ~24b)
        double fx = x - p.gustX * 2.20;
        double fz = z - p.gustZ * 2.20;
        double puff = burst.value(fx / 26.0, fz / 26.0);
        double puffSpike = Math.max(0.0, puff - 0.12);
        double fastPuff = puffSpike * puffSpike * 0.72;

        // Modulate burst intensity so calm swell lulls suppress bursts while active swells amplify them
        double envelope = 0.55 + 0.65 * smooth(-0.65, 0.55, swell);
        double g = 0.34 * swell + 0.44 * front + (sharpBurst + fastPuff) * envelope;
        return Math.clamp(g, -0.58, 1.45);
    }

    /** Positive leading-edge gust-front surge rate [0..1.2] where a sharp wind wave is hitting a canopy right now. */
    public double gustSurgeAt(Phase p, double x, double z) {
        double a = angle(p.tick) + regionalDeviation(x, z);
        double dx = Math.cos(a), dz = Math.sin(a);
        double here = gustAt(p, x, z);
        double ahead = gustAt(p, x + dx * 12.0, z + dz * 12.0);
        return Math.clamp((here - ahead) * 1.35 + Math.max(0.0, here - 0.55) * 0.65, 0.0, 1.35);
    }

    /**
     * Traces backwards upwind along the curved synoptic + regional wind streamlines for {@code distanceBlocks}
     * (e.g. 120..1050 blocks) to locate real upwind source forests and mean transport wind speed.
     *
     * @param out4 length >= 4 receiving {@code [srcX, srcZ, meanWindSpeed, peakGust]}
     */
    public void traceUpwind(Phase p, double x, double z, double distanceBlocks, double rainLevel,
                            double thunderLevel, double[] out4) {
        int steps = Math.clamp((int) Math.ceil(distanceBlocks / 140.0), 2, 8);
        double stepLen = distanceBlocks / steps;
        double cx = x, cz = z;
        double baseSpd = speed(p.tick) * (1.0 + 0.52 * Math.clamp(rainLevel, 0.0, 1.0)
                + 0.65 * Math.clamp(thunderLevel, 0.0, 1.0));
        double sumSpd = 0.0;
        double peakGust = -1.0;
        double synAngle = angle(p.tick);
        for (int i = 0; i < steps; i++) {
            double g = gustAt(p, cx, cz);
            if (g > peakGust) peakGust = g;
            double localSpd = baseSpd * Math.max(0.28, 1.0 + g * 0.85);
            sumSpd += localSpd;
            double ang = synAngle + regionalDeviation(cx, cz);
            cx -= Math.cos(ang) * stepLen;
            cz -= Math.sin(ang) * stepLen;
        }
        out4[0] = cx;
        out4[1] = cz;
        // Include upper-air transport shear (~1.32x mean speed aloft) for long-distance lofted trajectories
        out4[2] = (sumSpd / steps) * 1.32;
        out4[3] = Math.max(0.0, peakGust);
    }

    /** Convenience overload without terrain slope/coast/canopy gradients (used by pure tests and flat fallback). */
    public Wind local(Phase p, double x, double y, double z, double groundY, double meanGroundY,
                      long timeOfDay, double rainLevel, double thunderLevel, double shelter) {
        return local3D(p, x, y, z, groundY, meanGroundY, 0.0, 0.0, groundY, 0.0, 0.0, 0.0, 0.5,
                timeOfDay, rainLevel, thunderLevel, 0.0, shelter);
    }

    /**
     * Evaluates full 3D local ambient wind before microscale block obstacle deflection.
     *
     * @param groundY     solid terrain elevation H(x, z) (MOTION_BLOCKING_NO_LEAVES)
     * @param meanGroundY mesoscale average elevation H_bar(x, z) over ~48-block radius
     * @param gradX       terrain slope dH/dx
     * @param gradZ       terrain slope dH/dz
     * @param canopyTopY  top of foliage canopy (MOTION_BLOCKING), >= groundY
     * @param waterGradX  spatial gradient of open-water fraction dW/dx (points toward water)
     * @param waterGradZ  spatial gradient of open-water fraction dW/dz
     * @param openWater   local open-water fraction in [0, 1]
     * @param temperature regional climate temperature (ClientSnow / biome), roughly [-0.5, 2.0]
     * @param squallBoost coupled mesoscale storm surge from {@link RainSpectrum} in [0, 1]
     * @param shelter     macro/micro upwind exposure in [0, 1] (0 = sealed interior)
     */
    public Wind local3D(Phase p, double x, double y, double z,
                        double groundY, double meanGroundY, double gradX, double gradZ,
                        double canopyTopY, double waterGradX, double waterGradZ, double openWater,
                        double temperature, long timeOfDay, double rainLevel, double thunderLevel,
                        double squallBoost, double shelter) {
        if (shelter <= 0.0) return Wind.CALM;
        double[] out5 = new double[5];
        local3DInto(p, x, y, z, groundY, meanGroundY, gradX, gradZ,
                canopyTopY, waterGradX, waterGradZ, openWater,
                temperature, timeOfDay, rainLevel, thunderLevel, squallBoost, shelter, out5);
        return new Wind(out5[0], out5[1], out5[2], out5[3], out5[4]);
    }

    /**
     * Zero-allocation variant of {@link #local3D} writing {@code [ux, uy, uz, speed, gust]} into {@code out5}.
     * Bit-for-bit identical to {@link #local3D}.
     */
    public void local3DInto(Phase p, double x, double y, double z,
                            double groundY, double meanGroundY, double gradX, double gradZ,
                            double canopyTopY, double waterGradX, double waterGradZ, double openWater,
                            double temperature, long timeOfDay, double rainLevel, double thunderLevel,
                            double squallBoost, double shelter, double[] out5) {
        if (shelter <= 0.0) {
            out5[0] = out5[1] = out5[2] = out5[3] = out5[4] = 0.0;
            return;
        }
        double daySine = Math.sin(Math.TAU * Math.floorMod(timeOfDay, 24_000L) / 24_000.0);
        double diurnal = 0.88 + 0.22 * smooth(-0.45, 0.60, daySine);
        local3DIntoPrecomputed(p, angle(p.tick), speed(p.tick), daySine, diurnal,
                x, y, z, groundY, meanGroundY, gradX, gradZ,
                canopyTopY, waterGradX, waterGradZ, openWater,
                temperature, rainLevel, thunderLevel, squallBoost, shelter, Double.NaN, out5);
    }

    /**
     * Zero-allocation variant accepting precomputed per-tick synoptic/diurnal scalars and optional
     * precomputed {@code gustAt(p, x, z)} (pass {@code Double.NaN} if not precomputed).
     * Strictly bit-for-bit identical to {@link #local3D} (retains exact {@code Math.hypot} and operation order).
     */
    public void local3DIntoPrecomputed(Phase p, double synopticAngle, double synopticSpeed,
                                       double daySine, double diurnal,
                                       double x, double y, double z,
                                       double groundY, double meanGroundY, double gradX, double gradZ,
                                       double canopyTopY, double waterGradX, double waterGradZ, double openWater,
                                       double temperature, double rainLevel, double thunderLevel,
                                       double squallBoost, double shelter, double precomputedGust, double[] out5) {
        if (shelter <= 0.0) {
            out5[0] = out5[1] = out5[2] = out5[3] = out5[4] = 0.0;
            return;
        }
        double clampedShelter = Math.clamp(shelter, 0.0, 1.0);
        double rain = Math.clamp(rainLevel, 0.0, 1.0);
        double thunder = Math.clamp(thunderLevel, 0.0, 1.0);
        double squall = Math.clamp(squallBoost, 0.0, 1.0);

        double wx = x - p.gustX;
        double wz = z - p.gustZ;
        double flowAngle = synopticAngle + regionalDeviation(x, z) + deviation(wx, wz);
        double dirX = Math.cos(flowAngle);
        double dirZ = Math.sin(flowAngle);

        // Traveling gusts + along-wind gust front gradient for vertical eddy lift
        double gust = Double.isNaN(precomputedGust) ? gustAt(p, x, z) : precomputedGust;
        double gustAhead = gustAt(p, x + dirX * 12.0, z + dirZ * 12.0);
        double gustFront = gust - gustAhead; // positive on leading edge of approaching gust

        // Height above ground & C1-smooth canopy boundary layer (Raupach 1994 / Finnigan 2000) + upper-air transport jet
        double agl = Math.max(0.0, y - groundY);
        double canopyThickness = Math.max(0.0, canopyTopY - groundY);
        double surfaceFloor = 0.58 + 0.24 * Math.clamp(openWater, 0.0, 1.0);
        double openLayer = surfaceFloor + (1.0 - surfaceFloor) * smooth(0.5, 10.0, agl);
        double boundaryLayer;
        if (canopyThickness > 1.5) {
            double canopyLayer;
            if (y <= canopyTopY) {
                double t = Math.clamp(1.0 - (canopyTopY - y) / Math.max(4.0, canopyThickness), 0.0, 1.0);
                canopyLayer = 0.38 + 0.62 * t * t * (3.0 - 2.0 * t);
            } else {
                double aboveCrown = y - canopyTopY;
                if (aboveCrown <= 4.0) {
                    canopyLayer = 1.00 + 0.14 * smooth(0.0, 4.0, aboveCrown);
                } else {
                    double u = (aboveCrown - 4.0) / 14.0;
                    canopyLayer = 1.00 + 0.14 * Math.exp(-(u * u));
                }
            }
            double blend = smooth(1.5, 4.5, canopyThickness);
            boundaryLayer = openLayer * (1.0 - blend) + canopyLayer * blend;
        } else {
            boundaryLayer = openLayer;
        }
        // Upper-air wind jet (12..115 blocks AGL): faster flow aloft carries lofted leaves 1,000+ blocks
        double upperJet = 1.0 + 0.55 * smooth(12.0, 115.0, agl);

        // Topographic prominence & elevation (Jackson & Hunt 1975)
        double prominence = groundY - meanGroundY;
        double altitudeGain = 0.92 + 0.48 * smooth(80.0, 225.0, groundY);
        double ridgeGain = 1.0 + 0.78 * smooth(3.0, 26.0, prominence) - 0.36 * smooth(4.0, 24.0, -prominence);
        double openRoughness = 1.0 + 0.16 * Math.clamp(openWater, 0.0, 1.0);

        // Coupled weather & squall surge + wide dynamic gust range (from calm 0.32x lulls to 2.55x squall bursts)
        double weatherGain = 1.0 + 0.54 * rain + 0.72 * thunder + 0.64 * squall;
        double gustFactor = gust >= 0.0
                ? 1.0 + gust * (0.96 + 0.48 * squall + 0.32 * thunder)
                : Math.max(0.32, 1.0 + gust * 1.15);
        double rawSpeed = synopticSpeed * diurnal * boundaryLayer * upperJet * altitudeGain
                * ridgeGain * openRoughness * weatherGain * gustFactor;

        double ux = dirX * rawSpeed;
        double uz = dirZ * rawSpeed;

        // Coastal sea / lake breeze: day pulls air from water onto land (-waterGrad), night gently reverses
        double waterGradMag = Math.hypot(waterGradX, waterGradZ);
        if (waterGradMag > 1e-4) {
            double breezeStrength = (2.3 * daySine) * (1.0 - 0.45 * rain) * Math.exp(-agl / 36.0);
            ux -= waterGradX * breezeStrength;
            uz -= waterGradZ * breezeStrength;
        }

        // Valley & gorge channeling (Whiteman & Doran 1993) — smooth hyperbolic alignment without 180-deg flip
        double slopeMag = Math.hypot(gradX, gradZ);
        if (prominence < -5.0 && slopeMag > 0.18) {
            double channelWeight = 0.62 * smooth(-5.0, -22.0, prominence) * smooth(0.18, 0.55, slopeMag)
                    * Math.exp(-agl / 24.0);
            double tx = -gradZ / slopeMag;
            double tz = gradX / slopeMag;
            double horizMag = Math.hypot(ux, uz);
            double proj = ux * tx + uz * tz;
            double align = Math.tanh(proj / Math.max(0.35, horizMag * 0.22));
            ux = ux * (1.0 - channelWeight) + tx * align * horizMag * channelWeight;
            uz = uz * (1.0 - channelWeight) + tz * align * horizMag * channelWeight;
        }

        // Slope dot product for orographic lift, attached leeward downwash & steep wake separation
        double slopeDot = ux * gradX + uz * gradZ;
        double oroDecay = Math.exp(-agl / 34.0);
        double uy = 0.0;

        if (slopeDot > 0.0) {
            // Windward slope: real upward kinematic airflow launching leaves over ridges
            uy += Math.min(8.5, slopeDot * 1.05) * oroDecay;
        } else if (slopeDot < 0.0) {
            // Attached downwash on moderate lee slopes, blending smoothly into turbulent wake on steep cliffs
            double attachedDown = Math.max(-2.6, slopeDot * 0.62) * oroDecay;
            double steepBlend = smooth(0.32, 0.85, slopeMag);
            double leeDecay = Math.exp(-agl / 22.0);
            double leeFactor = steepBlend * leeDecay;
            if (leeFactor > 1e-4) {
                double wakeDamp = 1.0 - 0.44 * leeFactor;
                ux *= wakeDamp;
                uz *= wakeDamp;
                double vxOff = (x - p.gustX * 0.55) / 18.0;
                double vzOff = (z - p.gustZ * 0.55) / 18.0;
                double rotor = eddy.value(vxOff, vzOff);
                // Divergence-free lee-rotor cross swirl
                double dPsiDx = vortex.value(vxOff + 0.15, vzOff) - vortex.value(vxOff - 0.15, vzOff);
                double dPsiDz = vortex.value(vxOff, vzOff + 0.15) - vortex.value(vxOff, vzOff - 0.15);
                ux += (-dPsiDz * 3.8) * leeFactor;
                uz += (dPsiDx * 3.8) * leeFactor;
                double wakeUy = (-Math.min(3.5, Math.abs(slopeDot) * 0.35) + rotor * 2.9) * leeDecay;
                uy += attachedDown * (1.0 - steepBlend) + wakeUy * steepBlend;
            } else {
                uy += attachedDown;
            }
        }

        // Traveling 3D turbulent gust-front updrafts & coherent helical eddies
        double turb3D = eddy.value((wx + y * 0.65) / 24.0, (wz - y * 0.45) / 24.0);
        double gustLift = Math.clamp(gustFront * 4.6 + turb3D * (0.65 + 1.15 * Math.max(0.0, gust)), -2.6, 5.2);
        uy += gustLift * (0.42 + 0.58 * smooth(1.0, 14.0, agl));

        // Daytime dry thermal plumes over warm open ground with helical rising swirl (lifts light leaves high!)
        if (daySine > 0.12 && rain < 0.16 && openWater < 0.35 && canopyThickness < 2.5 && temperature > 0.52) {
            double tx = (x - p.frontX * 0.45) / 36.0;
            double tz = (z - p.frontZ * 0.45) / 36.0;
            double plume = thermal.value(tx, tz);
            if (plume > 0.14) {
                double thermStrength = smooth(0.14, 0.78, plume) * smooth(0.52, 1.30, temperature)
                        * smooth(0.12, 0.75, daySine) * (1.0 - rain / 0.16);
                double heightEnv = Math.exp(-Math.max(0.0, agl - 18.0) / 68.0);
                uy += 3.1 * thermStrength * heightEnv;
                // Gentle divergence-free helical swirl around rising thermal core
                double dTdX = thermal.value(tx + 0.12, tz) - thermal.value(tx - 0.12, tz);
                double dTdZ = thermal.value(tx, tz + 0.12) - thermal.value(tx, tz - 0.12);
                double swirlGain = 1.65 * thermStrength * heightEnv;
                ux += -dTdZ * swirlGain;
                uz += dTdX * swirlGain;
            }
        }

        // Smooth physical ceiling (up to ~27 b/s on extreme storm ridges) and shelter attenuation
        double horizRaw = Math.hypot(ux, uz);
        if (horizRaw > 1e-6) {
            double horizCapped = 27.0 * Math.tanh(horizRaw / 27.0) * clampedShelter;
            double scale = horizCapped / horizRaw;
            ux *= scale;
            uz *= scale;
        }
        uy = Math.clamp(uy, -5.8, 8.8) * clampedShelter;

        out5[0] = ux;
        out5[1] = uy;
        out5[2] = uz;
        out5[3] = Math.sqrt(ux * ux + uy * uy + uz * uz);
        out5[4] = gust;
    }
}
