package dev.freshgenerator.client;

import java.util.random.RandomGenerator;

/**
 * Multi-band horizon sampler outside the near canopy census.
 * Allocates dedicated budgets across mid (16..64), far (64..144), and distant (144..radius) bands,
 * prioritizing the player's forward view corridor and the upwind sector so leaves arrive in frame
 * already airborne at altitude rather than popping in at close range.
 */
final class LeafHorizon {
    private LeafHorizon() {}

    static final int PROBES = 34;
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
        if (index < 14) {
            from = INNER + 0.5;
            to = Math.min(radius, 64.0);
            bandCount = 14;
            density = 96.0;
        } else if (index < 26) {
            from = 64.0;
            to = Math.min(radius, 144.0);
            bandCount = 12;
            density = 38.0;
        } else {
            from = 144.0;
            to = radius;
            bandCount = PROBES - 26;
            density = 12.0;
        }
        if (to <= from) return null;

        double angle;
        int lane = index % 4;
        if (lane == 0 || lane == 1) {
            // Forward view corridor (+-65 deg around look direction)
            angle = yaw + rng.nextDouble(-1.12, 1.12);
        } else if (lane == 2 && Double.isFinite(windAngle)) {
            // Upwind corridor so wind carries distant foliage across the camera already aloft
            double upwindYaw = Math.atan2(-(Math.cos(windAngle + Math.PI)), Math.sin(windAngle + Math.PI));
            angle = upwindYaw + rng.nextDouble(-0.95, 0.95);
        } else {
            // Full 360-degree coverage for turning and looking straight up
            angle = yaw + rng.nextDouble(-Math.PI, Math.PI);
        }

        double r = rng.nextDouble(from, to);
        int dx = (int) Math.round(-Math.sin(angle) * r);
        int dz = (int) Math.round(Math.cos(angle) * r);
        if (Math.max(Math.abs(dx), Math.abs(dz)) <= INNER || dx * dx + dz * dz > radius * radius) return null;

        double span = to - from;
        double weight = index < 26
                ? span * density / bandCount
                : Math.min(720.0, span * density) / bandCount;
        return new Target(dx, dz, weight);
    }

    static boolean emit(double rate, double weight, double seconds, RandomGenerator rng) {
        return rate > 0 && rng.nextDouble() < -Math.expm1(-rate * weight * seconds);
    }
}
