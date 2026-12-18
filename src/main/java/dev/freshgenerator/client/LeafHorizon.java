package dev.freshgenerator.client;

import java.util.random.RandomGenerator;

/**
 * Multi-band horizon sampler outside the near canopy census.
 * Allocates dedicated budgets across mid (16..64), far (64..160), distant (160..384), and
 * ultra-range (384..radius up to 1,024 blocks) bands, prioritizing the player's forward view
 * corridor and the upwind sector so leaves arrive in frame already airborne at altitude.
 */
final class LeafHorizon {
    private LeafHorizon() {}

    static final int PROBES = 56;
    private static final int INNER = LeafFallEngine.RADIUS;

    record Target(int dx, int dz, double weight) {}

    static int radius(int chunks) {
        return Math.max(0, chunks) * 16;
    }

    static Target pick(int index, int radius, double yaw, RandomGenerator rng) {
        return pick(index, radius, yaw, Double.NaN, rng);
    }

    /**
     * Picks a horizon target offset around the camera.
     *
     * @param yaw       camera yaw in radians (Minecraft convention: 0 = +Z south, -sin(yaw), cos(yaw))
     * @param windAngle global wind heading in radians (cos=X, sin=Z); upwind direction is {@code windAngle + PI}.
     *                  Pass {@code Double.NaN} when no upwind bias is desired.
     */
    static Target pick(int index, int radius, double yaw, double windAngle, RandomGenerator rng) {
        double from, to;
        int bandCount;
        double density;
        if (index < 18) {
            from = INNER + 0.5;
            to = Math.min(radius, 64.0);
            bandCount = 18;
            density = 115.0;
        } else if (index < 34) {
            from = 64.0;
            to = Math.min(radius, 160.0);
            bandCount = 16;
            density = 46.0;
        } else if (index < 46) {
            from = 160.0;
            to = Math.min(radius, 384.0);
            bandCount = 12;
            density = 22.0;
        } else {
            from = 384.0;
            to = radius;
            bandCount = PROBES - 46;
            density = 10.0;
        }
        if (to <= from) return null;

        double angle;
        int lane = index % 5;
        if (lane == 0 || lane == 1) {
            // Forward view corridor (+-65 deg around look direction)
            angle = yaw + rng.nextDouble(-1.12, 1.12);
        } else if ((lane == 2 || lane == 3) && Double.isFinite(windAngle)) {
            // Dedicated 40% upwind corridor so strong wind carries distant leaves all the way across the player
            double upwindYaw = Math.atan2(-(Math.cos(windAngle + Math.PI)), Math.sin(windAngle + Math.PI));
            double spread = index >= 34 ? 0.68 : 0.95;
            angle = upwindYaw + rng.nextDouble(-spread, spread);
        } else {
            // Full 360-degree coverage for turning and looking straight up
            angle = yaw + rng.nextDouble(-Math.PI, Math.PI);
        }

        double r = rng.nextDouble(from, to);
        int dx = (int) Math.round(-Math.sin(angle) * r);
        int dz = (int) Math.round(Math.cos(angle) * r);
        if (Math.max(Math.abs(dx), Math.abs(dz)) <= INNER || dx * dx + dz * dz > radius * radius) return null;

        double span = to - from;
        double weight = index < 34
                ? span * density / bandCount
                : Math.min(1200.0, span * density) / bandCount;
        return new Target(dx, dz, weight);
    }

    static boolean emit(double rate, double weight, double seconds, RandomGenerator rng) {
        return rate > 0 && rng.nextDouble() < -Math.expm1(-rate * weight * seconds);
    }
}
