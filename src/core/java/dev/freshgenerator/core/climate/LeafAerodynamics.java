package dev.freshgenerator.core.climate;

import java.util.random.RandomGenerator;

/**
 * Quantities are in seconds and blocks. Supports full 6-DOF aerodynamic flight (horizontal advection,
 * plate circulation lift, upward flight on windward slopes and gust fronts, and porous crown damping).
 */
public final class LeafAerodynamics {
    private LeafAerodynamics() {}

    public static final double TICK = .05;
    private static final double LATERAL = Math.tan(Math.PI / 72);

    public enum Profile {
        LIGHT(.68, .88, .36, 1.30, 10, .58),
        BROAD(.85, 1.12, .32, .85, 9, .48),
        TROPICAL(1.10, 1.38, .28, .50, 7, .34),
        SMALL(.82, 1.05, .30, .75, 8, .42),
        CONIFER_NEEDLE(1.35, 1.95, .18, .20, 7.5, .09);

        private final double slow, fast, tau, events, ceiling, response, liftGain;

        Profile(double slow, double fast, double tau, double events, double ceiling, double liftGain) {
            this.slow = slow;
            this.fast = fast;
            this.tau = tau;
            this.events = events;
            this.ceiling = ceiling;
            this.response = -Math.expm1(-TICK / tau);
            this.liftGain = liftGain;
        }

        public boolean needle() { return this == CONIFER_NEEDLE; }

        /** Aerodynamic relaxation time constant in seconds (used for drag and Stokes number). */
        public double tau() { return tau; }

        /** Dimensionless plate-lift efficiency for upward soaring on gusts and glides. */
        public double liftGain() { return liftGain; }

        public double multiplier(double speed, double gust) {
            double g = Math.max(gust, 0);
            if (needle()) {
                double q = Math.clamp((speed + 2.5 * g - 2) / 7.5, 0, 1);
                return 1 + 6.5 * q * q * (3 - 2 * q);
            }
            double boost = 3.2 * g * g + .35 * Math.pow(Math.max(speed, 0), 1.3);
            return 1 + (ceiling - 1) * Math.tanh(boost / (ceiling - 1));
        }

        /** Events per second per exposed leaf block. A wetting pulse is separate from wind amplification. */
        public double rate(double speed, double gust, double onset, double climate) {
            double surge = 1 + (needle() ? .35 : 1.6) * Math.clamp(onset, 0, 1);
            return events * .01 * multiplier(speed, gust) * surge * climate;
        }

        public double terminalSpeed(double fraction, double wetness) {
            double dry = slow + (fast - slow) * fraction;
            return dry * (1 + (needle() ? .35 : .45) * wetness);
        }

        public double approach(double velocity, double target) {
            return velocity + response * (target - velocity);
        }

        /** Approach with arbitrary sub-step dt (e.g. 0.05s near or 0.10s far LOD). */
        public double approach(double velocity, double target, double dt) {
            double alpha = dt == TICK ? response : -Math.expm1(-dt / tau);
            return velocity + alpha * (target - velocity);
        }

        /**
         * Integrates vertical velocity {@code vy} (positive = upward!) under local vertical wind {@code windY},
         * gravity-equilibrium terminal fall speed {@code terminal}, and plate aerodynamic lift from gusts/gliding.
         * In calm air ({@code windY == 0, horizRelSpeed == 0, gust <= 0}), equilibrium is {@code -terminal}.
         * On windward slopes or strong gusts, {@code vy} turns positive so leaves climb above crowns and ridges.
         */
        public double stepVertical(double vy, double windY, double horizRelSpeed, double windSpeed,
                                   double gust, double terminal, double flutterPhase, double wetness, double dt) {
            double dryScale = 1.0 - 0.65 * Math.clamp(wetness, 0.0, 1.0);
            // Swooping glide lift + gust shear vortex lift (Andersen, Pesavento & Wang 2005)
            double swoop = 0.5 + 0.5 * Math.sin(flutterPhase * 1.45);
            double gustEnergy = Math.max(0.0, gust) * Math.min(windSpeed, 14.0) * 0.24;
            double relLift = Math.min(horizRelSpeed, 8.0) * 0.32 * swoop;
            double lift = liftGain * dryScale * (gustEnergy + relLift);
            double targetVy = windY - terminal + lift;
            double next = approach(vy, targetVy, dt);
            return Math.clamp(next, -terminal * 2.2 - 3.5, 6.8);
        }

        /** Repeated gust re-lofting criterion from rest on ground, branches, roots, or roofs. */
        public boolean canLiftFromRest(double windSpeed, double windY, double gust, double wetness, double pickupThreshold) {
            if (wetness > 0.62) return false;
            double effectiveThreshold = pickupThreshold * (needle() ? 1.28 : 1.0) * (1.0 + 0.45 * wetness);
            return (windSpeed > effectiveThreshold && gust > 0.18)
                    || (windY > 1.35 && windSpeed > effectiveThreshold * 0.65);
        }

        /** Horizontal crosswind fraction. In calm air rotation remains visible, without artificial propulsion. */
        public double flutter(double phase, double wetness) {
            return Math.sin(phase) * LATERAL * (needle() ? .08 : 1) * (1 - .75 * wetness);
        }

        public int restTicks(boolean water, double random) {
            if (needle()) return 40 + (int) ((water ? 20 : 30) * random);
            return water ? 80 + (int) (60 * random) : 60 + (int) (40 * random);
        }
    }

    /**
     * Full botanical & fluid-dynamics descriptor per leaf/petal/needle species.
     *
     * <p>Every species differs physically in mass/inertia ({@code tau}), dry/wet terminal fall speed,
     * gliding/pendulum lift, tumbling threshold, gust-front shedding surge, water surface wind drag,
     * river current coupling, waterlogging soak rate, ground skitter/re-loft threshold, and long-range
     * 1,000-block atmospheric transport capability.
     */
    public enum SpeciesPhysics {
        CHERRY_PETAL(
                0.10, 0.48, 0.70, 0.14, 0.96, 0.78, 1.42, 1.35, 2.4,
                1.85, 0.34, 1.05, 0.00028, 3600, 5200, 0.22, 1.00, 2.60, 1.45, 13.0, false),
        AZALEA_PETAL(
                0.14, 0.58, 0.82, 0.17, 0.86, 0.70, 1.30, 1.45, 2.8,
                2.20, 0.31, 1.02, 0.00026, 3200, 4800, 0.26, 0.94, 2.30, 1.05, 11.5, false),
        ACACIA(
                0.16, 0.84, 1.14, 0.19, 0.80, 0.68, 1.18, 1.65, 3.1,
                2.40, 0.29, 1.00, 0.00018, 4000, 5800, 0.45, 0.95, 2.15, 0.90, 10.5, false),
        PALE_OAK(
                0.18, 0.80, 1.08, 0.21, 0.76, 0.74, 1.36, 0.92, 2.9,
                2.55, 0.28, 1.00, 0.00032, 2800, 4200, 0.18, 0.91, 2.25, 0.95, 11.0, false),
        BIRCH(
                0.22, 1.12, 1.48, 0.24, 0.70, 0.62, 1.24, 1.72, 3.2,
                2.85, 0.28, 1.00, 0.00024, 3600, 5200, 0.30, 0.89, 2.15, 1.25, 11.5, false),
        POPLAR(
                0.24, 0.92, 1.24, 0.25, 0.74, 0.66, 1.32, 1.85, 2.9,
                2.75, 0.29, 1.02, 0.00025, 3600, 5400, 0.28, 0.93, 2.50, 1.35, 12.0, false),
        AZALEA(
                0.29, 1.02, 1.32, 0.27, 0.52, 0.48, 0.96, 1.50, 4.0,
                3.55, 0.23, 0.98, 0.00018, 4000, 6000, 0.50, 0.72, 1.70, 0.75, 9.0, false),
        OAK(
                0.38, 1.04, 1.38, 0.32, 0.56, 0.64, 1.15, 1.12, 4.4,
                4.00, 0.24, 1.00, 0.00020, 4200, 6200, 0.38, 0.70, 1.85, 0.90, 9.5, false),
        DARK_OAK(
                0.56, 1.24, 1.60, 0.43, 0.38, 0.54, 0.88, 0.84, 5.8,
                5.40, 0.19, 0.96, 0.00016, 4600, 6800, 0.48, 0.48, 1.55, 0.72, 8.5, false),
        MANGROVE(
                0.62, 1.30, 1.68, 0.45, 0.34, 0.52, 0.78, 0.80, 6.2,
                6.00, 0.18, 1.08, 0.00009, 6400, 9600, 0.78, 0.44, 1.40, 0.58, 7.5, false),
        JUNGLE(
                0.72, 1.26, 1.64, 0.50, 0.50, 0.92, 1.02, 0.68, 6.6,
                6.40, 0.20, 1.06, 0.00011, 5800, 8600, 0.70, 0.54, 1.50, 0.52, 7.8, false),
        SPRUCE_NEEDLE(
                0.45, 1.68, 2.42, 0.16, 0.10, 0.08, 0.10, 2.60, 4.0,
                6.80, 0.14, 1.10, 0.00013, 3800, 5800, 0.72, 0.32, 1.20, 0.24, 8.5, true);

        private final double mass;
        private final double slowFall, fastFall, tau;
        private final double liftGain, glideRatio, flutterAmp, rockFreq, tumbleWind;
        private final double groundPickup;
        private final double waterWindDrag, waterFlowCoupling, waterSoakRate;
        private final int minWaterTicks, maxWaterTicks;
        private final double waxyCoat, longRangeAbility, gustSurgeGain;
        private final double baseEvents, gustCeiling;
        private final boolean needle;

        SpeciesPhysics(double mass, double slowFall, double fastFall, double tau,
                       double liftGain, double glideRatio, double flutterAmp, double rockFreq, double tumbleWind,
                       double groundPickup, double waterWindDrag, double waterFlowCoupling, double waterSoakRate,
                       int minWaterTicks, int maxWaterTicks, double waxyCoat, double longRangeAbility,
                       double gustSurgeGain, double baseEvents, double gustCeiling, boolean needle) {
            this.mass = mass;
            this.slowFall = slowFall;
            this.fastFall = fastFall;
            this.tau = tau;
            this.liftGain = liftGain;
            this.glideRatio = glideRatio;
            this.flutterAmp = flutterAmp;
            this.rockFreq = rockFreq;
            this.tumbleWind = tumbleWind;
            this.groundPickup = groundPickup;
            this.waterWindDrag = waterWindDrag;
            this.waterFlowCoupling = waterFlowCoupling;
            this.waterSoakRate = waterSoakRate;
            this.minWaterTicks = minWaterTicks;
            this.maxWaterTicks = maxWaterTicks;
            this.waxyCoat = waxyCoat;
            this.longRangeAbility = longRangeAbility;
            this.gustSurgeGain = gustSurgeGain;
            this.baseEvents = baseEvents;
            this.gustCeiling = gustCeiling;
            this.needle = needle;
        }

        public double mass() { return mass; }
        public double tau() { return tau; }
        public double liftGain() { return liftGain; }
        public double glideRatio() { return glideRatio; }
        public double flutterAmp() { return flutterAmp; }
        public double rockFreq() { return rockFreq; }
        public double tumbleWind() { return tumbleWind; }
        public double groundPickup() { return groundPickup; }
        public double waterWindDrag() { return waterWindDrag; }
        public double waterFlowCoupling() { return waterFlowCoupling; }
        public double waterSoakRate() { return waterSoakRate; }
        public double waxyCoat() { return waxyCoat; }
        public double longRangeAbility() { return longRangeAbility; }
        public boolean needle() { return needle; }

        /** Dry or wet terminal descent speed (blocks/s). Waxy leaves absorb less water weight than papery petals. */
        public double terminalSpeed(double sizeFrac, double wetness) {
            double dry = slowFall + (fastFall - slowFall) * Math.clamp(sizeFrac, 0.0, 1.0);
            double wetWeightGain = 0.22 + 0.44 * (1.0 - waxyCoat);
            return dry * (1.0 + wetWeightGain * Math.clamp(wetness, 0.0, 1.0));
        }

        /** Wind + gust-front shedding rate (events/s per exposed leaf block). */
        public double detachmentRate(double speed, double gust, double gustSurge, double rainOnset, double climate) {
            double g = Math.max(0.0, gust);
            double mult;
            if (needle) {
                double q = Math.clamp((speed + 2.8 * g - 2.2) / 8.0, 0.0, 1.0);
                mult = 1.0 + (gustCeiling - 1.0) * q * q * (3.0 - 2.0 * q);
            } else {
                double boost = 3.4 * g * g + 0.36 * Math.pow(Math.max(speed, 0.0), 1.32);
                mult = 1.0 + (gustCeiling - 1.0) * Math.tanh(boost / (gustCeiling - 1.0));
            }
            double frontPulse = 1.0 + gustSurgeGain * Math.clamp(gustSurge, 0.0, 1.35);
            double rainPulse = 1.0 + (needle ? 0.35 : 1.55) * Math.clamp(rainOnset, 0.0, 1.0);
            return baseEvents * 0.01 * mult * frontPulse * rainPulse * climate;
        }

        /**
         * Integrates full 3D velocity {@code (vx, vy, vz)} for one step {@code dt} using species mass/inertia,
         * pendulum cross-gliding, vortex/gust lift, and dynamic wetness damping.
         *
         * @param out3 length >= 3 receiving {@code [nextVx, nextVy, nextVz]}
         */
        public void stepAirborne(double vx, double vy, double vz,
                                 double wx, double wy, double wz, double wSpeed, double wGust,
                                 double terminal, double rockPhase, double wetness, double dt,
                                 double[] out3) {
            double wet = Math.clamp(wetness, 0.0, 1.0);
            double dryScale = 1.0 - 0.62 * wet;
            // Heavier / soaked leaves respond more sluggishly (larger effective relaxation time tau)
            double effTau = tau * (1.0 + 0.35 * wet);
            double alpha = -Math.expm1(-dt / effTau);

            // Pendulum rocking lateral glide & turn-apex lift (Andersen, Pesavento & Wang 2005)
            double rockSin = Math.sin(rockPhase);
            double rockCos = Math.cos(rockPhase);
            double crossAxisX, crossAxisZ;
            double hWind = Math.hypot(wx, wz);
            if (hWind > 0.25) {
                crossAxisX = -wz / hWind;
                crossAxisZ = wx / hWind;
            } else {
                // In calm air, glide axis slowly precesses so leaves spiral naturally instead of a 1D line
                double heading = rockPhase * 0.19;
                crossAxisX = Math.cos(heading);
                crossAxisZ = Math.sin(heading);
            }

            // Species-distinct lateral glide speed: Jungle fronds & Oak sweep wide; Spruce needles barely sway
            double glideMag = glideRatio * dryScale * (0.48 + 0.55 * terminal) * rockSin;
            double flutterMag = flutterAmp * dryScale * 0.14 * Math.sin(rockPhase * 1.73);
            double lateral = (glideMag + flutterMag) * (needle ? 0.12 : 1.0);

            double targetVx = wx + crossAxisX * lateral;
            double targetVz = wz + crossAxisZ * lateral;
            double nextVx = vx + alpha * (targetVx - vx);
            double nextVz = vz + alpha * (targetVz - vz);

            // Vertical aerodynamics: wind updrafts + gust vortex shear lift + pendulum swoop lift - terminal gravity
            double horizRel = Math.hypot(wx - vx, wz - vz);
            double gustEnergy = Math.max(0.0, wGust) * Math.min(wSpeed, 18.0) * 0.26;
            double relLift = Math.min(horizRel, 10.0) * 0.34 * (0.45 + 0.55 * rockCos * rockCos);
            double swoopLift = (needle ? 0.0 : 0.28 * glideRatio * dryScale * terminal * rockCos * rockCos);
            double aeroLift = liftGain * dryScale * (gustEnergy + relLift) + swoopLift;
            // Light leaves ride thermals & updrafts almost 1:1; heavy leaves lag slightly
            double updraftCapture = wy > 0.0 ? wy * (1.04 - 0.22 * mass) : wy;
            double targetVy = updraftCapture - terminal + aeroLift;
            double nextVy = vy + alpha * (targetVy - vy);

            out3[0] = nextVx;
            out3[1] = Math.clamp(nextVy, -terminal * 2.4 - 4.0, 8.2);
            out3[2] = nextVz;
        }

        /**
         * Two-regime 6-DOF dynamic flight integrator (flutter vs autorotating tumble) with explicit
         * mode hysteresis, physical gravity relaxation, strictly restoring pitch torque
         * ({@code -kRestore * sin(2*theta)}), zero artificial lift when {@code wy == 0}, and full
         * 3D Galilean invariance under uniform wind+leaf velocity shifts.
         *
         * @param out5 length >= 5 receiving {@code [nextVx, nextVy, nextVz, nextPitchAngle, nextPitchVel]}
         * @return updated {@code tumbling} regime flag for hysteresis across ticks
         */
        public boolean stepAirborneDynamic(double vx, double vy, double vz,
                                           double pitchAngle, double pitchVel, boolean tumbling,
                                           double wx, double wy, double wz, double wSpeed, double wGust,
                                           double terminal, double rockPhase, double wetness, double dt,
                                           double[] out5) {
            double wet = Math.clamp(wetness, 0.0, 1.0);
            double dryScale = 1.0 - 0.62 * wet;
            double effTau = tau * (1.0 + 0.35 * wet);
            double alphaH = -Math.expm1(-dt / effTau);
            double tauVert = Math.max(0.05, terminal / 9.81);
            double alphaV = -Math.expm1(-dt / tauVert);

            // Relative horizontal airspeed (strictly Galilean-invariant)
            double relX = wx - vx;
            double relZ = wz - vz;
            double hRel = Math.hypot(relX, relZ);

            // Explicit flutter <-> tumble hysteresis driven only by relative shear and local gust
            double effectiveShear = hRel + 1.6 * Math.max(0.0, wGust);
            double tumbleEnter = tumbleWind * (1.0 + 0.55 * wet);
            double tumbleExit = 0.72 * tumbleEnter;
            boolean nextTumbling = !needle && (tumbling
                    ? effectiveShear >= tumbleExit
                    : effectiveShear > tumbleEnter);

            double nextPitchVel;
            double nextPitch;
            if (!nextTumbling) {
                double kRestore = (needle ? 18.0 : (7.5 + 3.5 * rockFreq)) * (1.0 + 0.30 * wet);
                double kDamp = (needle ? 9.0 : (3.6 + 1.8 * mass)) * (1.0 + 0.50 * wet);
                double driveTorque = needle
                        ? 0.0
                        : flutterAmp * dryScale * (3.2 + 1.2 * Math.min(hRel, 6.0)) * Math.sin(rockPhase);
                // Restoring torque -kRestore*sin(2*theta) pulls pitchAngle smoothly back to 0
                double alphaPitch = -kRestore * Math.sin(2.0 * pitchAngle) - kDamp * pitchVel + driveTorque;
                nextPitchVel = Math.clamp(pitchVel + alphaPitch * dt, -14.0, 14.0);
                nextPitch = wrapPi(pitchAngle + nextPitchVel * dt);
            } else {
                double targetSpin = (2.8 + 0.85 * Math.min(effectiveShear, 12.0)) * (1.15 - 0.35 * mass) * dryScale;
                double spinSign = pitchVel < -0.25 ? -1.0 : 1.0;
                double spinAlpha = -Math.expm1(-dt / (0.14 + 0.12 * mass));
                nextPitchVel = pitchVel + spinAlpha * (spinSign * targetSpin - pitchVel);
                nextPitch = wrapPi(pitchAngle + nextPitchVel * dt);
            }

            // C1-continuous lateral glide plane blending from calm precession to relative crosswind without division by zero
            double heading = rockPhase * 0.19;
            double phaseAxisX = Math.cos(heading);
            double phaseAxisZ = Math.sin(heading);
            double axisBlend = WindField.smooth(0.08, 0.55, hRel);
            double relCrossX = hRel > 1e-4 ? (-relZ / hRel) : phaseAxisX;
            double relCrossZ = hRel > 1e-4 ? (relX / hRel) : phaseAxisZ;

            double tiltFactor = nextTumbling ? 0.25 * Math.sin(nextPitch) : Math.sin(nextPitch);
            double glideMag = glideRatio * dryScale * (0.45 + 0.50 * terminal) * tiltFactor * (needle ? 0.12 : 1.0);
            double lateralX = (phaseAxisX * (1.0 - axisBlend) + relCrossX * axisBlend) * glideMag;
            double lateralZ = (phaseAxisZ * (1.0 - axisBlend) + relCrossZ * axisBlend) * glideMag;

            double nextVx = vx + alphaH * ((wx + lateralX) - vx);
            double nextVz = vz + alphaH * ((wz + lateralZ) - vz);

            // Vertical dynamics: strictly no positive artificial lift when wy == 0; rides real 3D updrafts wy > 0
            double dragMod = needle ? 1.0 : Math.clamp(1.0 + 0.12 * dryScale * Math.sin(2.0 * nextPitch), 0.75, 1.35);
            double updraftCapture = wy > 0.0 ? wy * (1.04 - 0.22 * mass) : wy;
            double targetVy = updraftCapture - terminal * dragMod;
            double nextVy = Math.clamp(vy + alphaV * (targetVy - vy), -terminal * 2.4 - 4.0, 8.2);

            out5[0] = nextVx;
            out5[1] = nextVy;
            out5[2] = nextVz;
            out5[3] = nextPitch;
            out5[4] = nextPitchVel;
            return nextTumbling;
        }

        private static double wrapPi(double angle) {
            double a = (angle + Math.PI) % Math.TAU;
            return (a < 0.0 ? a + Math.TAU : a) - Math.PI;
        }

        /**
         * Integrates 2D water-surface velocity under river/stream flow + wind surface drag.
         *
         * @param out2 length >= 2 receiving {@code [nextVx, nextVz]}
         */
        public void stepWaterFloat(double vx, double vz,
                                   double flowX, double flowZ,
                                   double wx, double wz, double wetness, double dt,
                                   double[] out2) {
            double wet = Math.clamp(wetness, 0.0, 1.0);
            // Water surface inertia: heavier broad leaves accelerate smoothly; light petals react immediately
            double waterTau = 0.22 + 0.34 * mass;
            double alpha = -Math.expm1(-dt / waterTau);
            double streamScale = 2.25 * waterFlowCoupling * (1.0 - 0.14 * wet);
            double windScale = waterWindDrag * (1.0 - 0.42 * wet);
            double targetVx = flowX * streamScale + wx * windScale;
            double targetVz = flowZ * streamScale + wz * windScale;
            out2[0] = vx + alpha * (targetVx - vx);
            out2[1] = vz + alpha * (targetVz - vz);
        }

        /** Updates leaf wetness dynamically in flight, rain, dry wind, or floating on water. */
        public double updateWetness(double wetness, boolean inRain, double rainIntensity,
                                    boolean onWater, double windSpeed, double dt) {
            double w = Math.clamp(wetness, 0.0, 1.0);
            double ticks = dt / TICK;
            if (onWater) {
                w += waterSoakRate * ticks;
            } else if (inRain && rainIntensity > 0.02) {
                double absorb = (0.0018 * (1.0 - 0.65 * waxyCoat)) * rainIntensity * ticks;
                w += absorb;
            } else if (w > 0.0) {
                // Dry wind evaporates moisture off airborne and ground leaves
                double dryRate = (0.00045 + 0.00018 * Math.min(windSpeed, 14.0)) * (0.7 + 0.6 * waxyCoat);
                w -= dryRate * ticks;
            }
            return Math.clamp(w, 0.0, 1.0);
        }

        /** Resting duration on dry ground before fading if never re-lofted (12..28 s). */
        public int groundRestTicks(double rand01) {
            double r = Math.clamp(rand01, 0.0, 0.9999);
            int base = needle ? 180 : (240 + (int) (120 * mass));
            int span = needle ? 140 : 220;
            return base + (int) (span * r);
        }

        /** Floating duration on water before full waterlogging & gentle sinking (2..8 minutes!). */
        public int waterFloatTicks(double rand01) {
            double r = Math.clamp(rand01, 0.0, 0.9999);
            return minWaterTicks + (int) ((maxWaterTicks - minWaterTicks) * r);
        }

        /** Whether moderate wind pushes a resting dry leaf along the ground (saltation / skittering), scaled by surface grip. */
        public boolean canSkitterOnGround(double windSpeed, double wetness) {
            return canSkitterOnGround(windSpeed, wetness, 1.0);
        }

        public boolean canSkitterOnGround(double windSpeed, double wetness, double surfaceGrip) {
            if (wetness > 0.58) return false;
            double grip = Math.clamp(surfaceGrip, 0.35, 2.5);
            return windSpeed > groundPickup * grip * (0.52 + 0.45 * wetness);
        }

        /** Whether a passing gust lifts a resting leaf back into flight, scaled by surface grip. */
        public boolean canLiftFromRest(double windSpeed, double windY, double gust, double wetness, double variance) {
            return canLiftFromRest(windSpeed, windY, gust, wetness, variance, 1.0);
        }

        public boolean canLiftFromRest(double windSpeed, double windY, double gust, double wetness, double variance, double surfaceGrip) {
            if (wetness > 0.72) return false;
            double grip = Math.clamp(surfaceGrip, 0.35, 2.5);
            double effThreshold = groundPickup * grip * variance * (1.0 + 0.72 * wetness);
            return (windSpeed > effThreshold && gust > (0.08 + 0.14 * mass))
                    || (windY > (0.95 + 0.85 * mass) && windSpeed > effThreshold * 0.60);
        }

        /** Whether an extreme gale gust can skim-lift a freshly landed light/waxy leaf off water (spindrift). */
        public boolean canRipOffWater(double windSpeed, double windY, double gust, double wetness) {
            if (wetness > 0.36 || needle) return false;
            double threshold = groundPickup * (2.05 + 0.85 * mass) * (1.0 + 0.90 * wetness);
            return windSpeed > threshold && gust > 0.55 && windY > -0.2;
        }

        /**
         * Physical probability [0..1] that a leaf of this species launched {@code distanceBlocks} upwind
         * (100..1,050 blocks) can complete the airborne trajectory under the given corridor wind & gusts.
         */
        public double longRangeReachFactor(double distanceBlocks, double meanWindSpeed, double peakGust, double thermalBonus) {
            if (distanceBlocks <= 40.0) return 1.0;
            // Effective gliding/soaring range in blocks scales with wind speed, lift, thermals, and inverse terminal speed
            double fallRef = 0.5 * (slowFall + fastFall);
            double liftSupport = 1.0 + 1.45 * liftGain * Math.max(0.0, peakGust) + 1.15 * longRangeAbility * thermalBonus;
            double characteristicRange = (meanWindSpeed / Math.max(0.25, fallRef)) * 34.0 * longRangeAbility * liftSupport;
            if (characteristicRange <= 10.0) return 0.0;
            double ratio = distanceBlocks / characteristicRange;
            if (ratio >= 2.8) return 0.0;
            return Math.exp(-0.55 * ratio * ratio);
        }
    }

    /** Poisson increments using independent small intervals. Does not collapse multiple arrivals into one. */
    public static int arrivals(double mean, RandomGenerator random) {
        if (!Double.isFinite(mean) || mean < 0) throw new IllegalArgumentException("Invalid arrival rate");
        int count = 0;
        while (mean > 0) {
            double limit = Math.exp(-Math.min(16, mean));
            double product = random.nextDouble();
            while (product > limit) {
                count++;
                product *= random.nextDouble();
            }
            mean -= 16;
        }
        return count;
    }

    /** Per-column storage. Reusing a moving window slot for a different tree never transfers wetness. */
    public static final class WetCrown {
        private long top;
        private int start, last, ttl;
        private boolean raining, wet;

        public void clear() {
            raining = wet = false;
        }

        public void observe(long top, int tick, boolean rain, int lifetime) {
            if (!wet || this.top != top || tick < last || tick - last >= ttl) clear();
            if (rain) {
                if (!raining || tick - last > 25) start = tick;
                this.top = top;
                last = tick;
                ttl = lifetime;
                wet = true;
            }
            raining = rain;
        }

        public double onset(int tick) {
            return raining ? Math.clamp(1 - (tick - start) / 100., 0, 1) : 0;
        }

        public double drip(int tick) {
            if (!wet || ttl <= 0 || tick < last) return 0;
            return Math.clamp(1 - (tick - last) / (double) ttl, 0, 1);
        }

        public double saturation(int tick) {
            return wet && last - start >= 600 ? drip(tick) : 0;
        }
    }
}
