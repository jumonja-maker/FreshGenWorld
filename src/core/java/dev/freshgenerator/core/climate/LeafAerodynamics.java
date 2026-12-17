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
