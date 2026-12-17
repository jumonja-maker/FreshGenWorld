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

    // Harmonic angular frequencies in radians per tick (periods ~1.35d, ~0.58d, ~0.27d)
    private static final double W1 = Math.TAU / 32_400.0;
    private static final double W2 = Math.TAU / 13_920.0;
    private static final double W3 = Math.TAU / 6_480.0;
    private static final double FRONT_RATE = 0.085;
    private static final double GUST_RATE = 0.235;

    private final long seed;
    private final double base;
    private final double p1, p2, p3;
    private final double u0x, u0z;
    private final double ax1, ax2, ax3, az1, az2, az3;
    private final GradientNoise wave;
    private final GradientNoise eddy;
    private final GradientNoise thermal;

    public WindField(long seed, double base) {
        this.seed = seed;
        this.base = normalize(base);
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
        this.eddy = new GradientNoise(seed ^ 0x2c9a71b54e8d310fL);
        this.thermal = new GradientNoise(seed ^ 0x4b1e89d203a7c561L);
    }

    public static WindField fromWorldSeed(long worldSeed) {
        long mixed = GradientNoise.mix(worldSeed ^ 0x57494E44_46473236L);
        double baseAngle = unit(mixed, 19, 37) * Math.TAU;
        return new WindField(mixed, baseAngle);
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
        double slow = 0.54 * Math.sin(1.93 * d + p1) + 0.31 * Math.sin(4.17 * d + p2) + 0.15 * Math.cos(7.85 * d + p3);
        return 1.6 + 5.8 * smooth(-0.92, 0.92, slow);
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

    /** Smooth regional mesoscale directional bend (+-18 deg, scale 1536 blocks), independent of time t. */
    public double regionalDeviation(double x, double z) {
        long i = (long) Math.floor(x / 1536.0);
        long j = (long) Math.floor(z / 1536.0);
        double a = smooth(0, 1, x / 1536.0 - i);
        double b = smooth(0, 1, z / 1536.0 - j);
        double low = unit(seed ^ 0x11L, i, j) * (1 - a) + unit(seed ^ 0x11L, i + 1, j) * a;
        double high = unit(seed ^ 0x11L, i, j + 1) * (1 - a) + unit(seed ^ 0x11L, i + 1, j + 1) * a;
        return ((1 - b) * low + b * high - 0.5) * (Math.PI / 5.0);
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

    /** Sample the raw traveling gust field at (x, z) for rain/wind squall coupling. */
    public double gustAt(Phase p, double x, double z) {
        double wx = x - p.gustX;
        double wz = z - p.gustZ;
        double g = 0.68 * wave.value(wx / 92.0, wz / 92.0) + 0.36 * wave.value(wx / 32.0, wz / 32.0);
        return Math.clamp(g, -0.32, 0.95);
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
        double clampedShelter = Math.clamp(shelter, 0.0, 1.0);
        double rain = Math.clamp(rainLevel, 0.0, 1.0);
        double thunder = Math.clamp(thunderLevel, 0.0, 1.0);
        double squall = Math.clamp(squallBoost, 0.0, 1.0);

        double wx = x - p.gustX;
        double wz = z - p.gustZ;
        double flowAngle = angle(p.tick) + regionalDeviation(x, z) + deviation(wx, wz);
        double dirX = Math.cos(flowAngle);
        double dirZ = Math.sin(flowAngle);

        // Traveling gusts + along-wind gust front gradient for vertical eddy lift
        double gust = gustAt(p, x, z);
        double gustAhead = gustAt(p, x + dirX * 10.0, z + dirZ * 10.0);
        double gustFront = gust - gustAhead; // positive on leading edge of approaching gust

        // Diurnal cycle: peaks mid-afternoon, calms before dawn
        double daySine = Math.sin(Math.TAU * Math.floorMod(timeOfDay, 24_000L) / 24_000.0);
        double diurnal = 0.90 + 0.18 * smooth(-0.45, 0.60, daySine);

        // Height above ground & canopy boundary layer (Raupach 1994 / Finnigan 2000)
        double agl = Math.max(0.0, y - groundY);
        double canopyThickness = Math.max(0.0, canopyTopY - groundY);
        double boundaryLayer;
        if (canopyThickness >= 3.0) {
            if (y < canopyTopY) {
                // Inside / beneath forest canopy: exponential attenuation with canopy depth
                double depthFrac = Math.clamp((canopyTopY - y) / Math.max(4.0, canopyThickness), 0.0, 1.0);
                boundaryLayer = 0.42 + 0.58 * Math.exp(-1.15 * depthFrac);
            } else {
                // Inflection shear layer right above the canopy top
                double aboveCrown = y - canopyTopY;
                boundaryLayer = 1.04 + 0.14 * Math.exp(-aboveCrown / 14.0);
            }
        } else {
            double surfaceFloor = 0.64 + 0.22 * Math.clamp(openWater, 0.0, 1.0);
            boundaryLayer = surfaceFloor + (1.0 - surfaceFloor) * smooth(0.5, 10.0, agl);
        }

        // Topographic prominence & elevation (Jackson & Hunt 1975)
        double prominence = groundY - meanGroundY;
        double altitudeGain = 0.92 + 0.46 * smooth(80.0, 225.0, groundY);
        double ridgeGain = 1.0 + 0.72 * smooth(3.0, 26.0, prominence) - 0.34 * smooth(4.0, 24.0, -prominence);
        double openRoughness = 1.0 + 0.15 * Math.clamp(openWater, 0.0, 1.0);

        // Coupled weather & squall surge
        double weatherGain = 1.0 + 0.52 * rain + 0.65 * thunder + 0.58 * squall;
        double gustFactor = 1.0 + gust * (0.85 + 0.45 * squall + 0.25 * thunder);
        double rawSpeed = speed(p.tick) * diurnal * boundaryLayer * altitudeGain * ridgeGain * openRoughness * weatherGain * gustFactor;

        double ux = dirX * rawSpeed;
        double uz = dirZ * rawSpeed;

        // Coastal sea / lake breeze: day pulls air from water onto land (-waterGrad), night gently reverses
        double waterGradMag = Math.hypot(waterGradX, waterGradZ);
        if (waterGradMag > 1e-4) {
            double breezeStrength = (2.1 * daySine) * (1.0 - 0.45 * rain) * Math.exp(-agl / 36.0);
            ux -= waterGradX * breezeStrength;
            uz -= waterGradZ * breezeStrength;
        }

        // Valley & gorge channeling (Whiteman & Doran 1993)
        double slopeMag = Math.hypot(gradX, gradZ);
        if (prominence < -5.0 && slopeMag > 0.18) {
            double channelWeight = 0.62 * smooth(-5.0, -22.0, prominence) * smooth(0.18, 0.55, slopeMag)
                    * Math.exp(-agl / 24.0);
            double tx = -gradZ / slopeMag;
            double tz = gradX / slopeMag;
            double proj = ux * tx + uz * tz;
            double sign = proj >= 0.0 ? 1.0 : -1.0;
            double horizMag = Math.hypot(ux, uz);
            ux = ux * (1.0 - channelWeight) + tx * sign * horizMag * channelWeight;
            uz = uz * (1.0 - channelWeight) + tz * sign * horizMag * channelWeight;
        }

        // Slope dot product for orographic lift & leeward wake separation
        double slopeDot = ux * gradX + uz * gradZ;
        double oroDecay = Math.exp(-agl / 28.0);
        double uy = 0.0;

        if (slopeDot > 0.0) {
            // Windward slope: real upward kinematic airflow
            uy += Math.min(7.5, slopeDot * 0.95) * oroDecay;
        } else if (slopeMag > 0.40) {
            // Steep leeward drop: flow separation wake + recirculating rotor eddy
            double leeFactor = smooth(0.40, 0.90, slopeMag) * Math.exp(-agl / 18.0);
            double wakeDamp = 1.0 - 0.42 * leeFactor;
            ux *= wakeDamp;
            uz *= wakeDamp;
            double rotor = eddy.value((x - p.gustX * 0.6) / 22.0, (z - p.gustZ * 0.6) / 22.0);
            uy += (-Math.min(3.5, Math.abs(slopeDot) * 0.35) + rotor * 2.4) * leeFactor;
        }

        // Traveling 3D turbulent gust-front updrafts & eddies
        double turb3D = eddy.value((wx + y * 0.7) / 26.0, (wz - y * 0.5) / 26.0);
        double gustLift = Math.clamp(gustFront * 3.8 + turb3D * (0.55 + 0.95 * Math.max(0.0, gust)), -2.4, 3.6);
        uy += gustLift * (0.45 + 0.55 * smooth(1.0, 14.0, agl));

        // Daytime dry thermal plumes over warm open ground
        if (daySine > 0.15 && rain < 0.12 && openWater < 0.30 && canopyThickness < 2.0 && temperature > 0.68) {
            double plume = thermal.value((x - p.frontX * 0.4) / 38.0, (z - p.frontZ * 0.4) / 38.0);
            if (plume > 0.18) {
                double thermStrength = smooth(0.18, 0.78, plume) * smooth(0.68, 1.35, temperature)
                        * smooth(0.15, 0.75, daySine) * (1.0 - rain / 0.12);
                uy += 2.1 * thermStrength * Math.exp(-Math.max(0.0, agl - 12.0) / 48.0);
            }
        }

        // Smooth physical ceiling (up to ~19.5 b/s on extreme storm ridges) and shelter attenuation
        double horizRaw = Math.hypot(ux, uz);
        if (horizRaw > 1e-6) {
            double horizCapped = 19.5 * Math.tanh(horizRaw / 19.5) * clampedShelter;
            double scale = horizCapped / horizRaw;
            ux *= scale;
            uz *= scale;
        }
        uy = Math.clamp(uy, -5.5, 7.5) * clampedShelter;

        double finalSpeed = Math.sqrt(ux * ux + uy * uy + uz * uz);
        return new Wind(ux, uy, uz, finalSpeed, gust);
    }
}
