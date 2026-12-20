package dev.freshgenerator.village;

import java.util.*;

/** Continuous, bounded plot grading. No random source, biome replacement or world access.
 * Native piece groundY is the first open block; the ground block is groundY - 1.
 * Terrain-matching roads protect the existing hillside rather than becoming flat rectangles.
 */
public final class VillageTerrainModel {
    public static final double RADIUS = 24.0, SAFE_MARGIN = 4.0, ROOF = 24.0, DEEP_FADE = 16.0, BANK = 3.0, BANK_MAX = 8.0, BANK_SLOPE = 3.0;
    public record Site(int minX, int minZ, int maxX, int maxZ, int groundY, boolean rigid) {
        public Site {
            if (minX > maxX || minZ > maxZ || groundY < -64 || groundY > 319)
                throw new IllegalArgumentException("Invalid village footprint");
        }
        public double distance(double x, double z) {
            double dx = Math.max(Math.max((double)minX - x, x - (double)maxX), 0.0);
            double dz = Math.max(Math.max((double)minZ - z, z - (double)maxZ), 0.0);
            return Math.hypot(dx, dz);
        }
    }
    public record Column(double originalHeight, double height, double influence) {
        public Column {
            if (!Double.isFinite(originalHeight) || !Double.isFinite(height) || !Double.isFinite(influence)
                    || influence < 0 || influence > 1) throw new IllegalArgumentException("Invalid village column");
        }
        public double density(double original, int y) {
            if (!Double.isFinite(original)) throw new IllegalArgumentException("Nonfinite density");
            if (influence == 0) return original;
            double bottom = Math.min(originalHeight, height) - ROOF;
            double top = Math.max(originalHeight, height) + 4;
            double alpha = influence * smooth(bottom - DEEP_FADE, bottom, y) * (1 - smooth(top, top + 8, y));
            if (alpha == 0) return original;
            double grade = (height - y - 0.5) * 0.125;
            return alpha == 1 ? grade : original + alpha * (grade - original);
        }
        public boolean permitsCarving(int y) {
            return influence == 0 || y < height - ROOF * influence || y > Math.max(originalHeight, height) + 4;
        }
    }
    private final List<Site> sites;
    private final Set<Site> streets;
    public VillageTerrainModel(Collection<Site> sites) {
        this(sites, Set.of());
    }

    VillageTerrainModel(Collection<Site> sites, Collection<Site> streets) {
        this.streets = Set.copyOf(streets);
        Objects.requireNonNull(sites);
        this.sites = sites.stream().map(Objects::requireNonNull).distinct().sorted(
            Comparator.comparingInt(Site::minX).thenComparingInt(Site::minZ)
                .thenComparingInt(Site::maxX).thenComparingInt(Site::maxZ)
                .thenComparingInt(Site::groundY).thenComparing(Site::rigid)).toList();
    }
    public List<Site> sites() { return sites; }
    /** Exact zero-influence distance precheck; no height queries or allocations. */
    public boolean hasNearbySite(int x, int z) {
        for (Site site : sites) {
            double dx = Math.max(Math.max((double)site.minX() - x, x - (double)site.maxX()), 0.0);
            double dz = Math.max(Math.max((double)site.minZ() - z, z - (double)site.maxZ()), 0.0);
            if (dx*dx + dz*dz < RADIUS*RADIUS) return true;
        }
        return false;
    }
    public Column column(int x, int z, double baseHeight, int seaLevel) {
        if (!Double.isFinite(baseHeight)) throw new IllegalArgumentException("Nonfinite terrain height");
        double protection = 0, outer = 0, weightSum = 0, targetSum = 0;
        double coreTargetSum = 0, footprintTargetSum = 0; int coreCount = 0, footprintCount = 0;
        double nearestApron = Double.POSITIVE_INFINITY;
        double streetDistance = Double.POSITIVE_INFINITY;
        double lower = Double.NEGATIVE_INFINITY, upper = Double.POSITIVE_INFINITY;
        double streetLow = Double.NEGATIVE_INFINITY, streetHigh = Double.POSITIVE_INFINITY;
        for (Site site : sites) {
            double distance = site.distance(x, z);
            if (distance >= RADIUS) continue;
            protection = Math.max(protection, 1 - smooth(SAFE_MARGIN, RADIUS, distance));
            if (!site.rigid) {
                if (streets.contains(site)) {
                    streetDistance = Math.min(streetDistance, distance);
                    // A terrain-matching template may include a large empty rectangle.
                    // Give its *centre* a vote, never flatten its entire footprint.
                    double reach = reach(Math.hypot((site.minX + site.maxX) * .5 - x,
                                                    (site.minZ + site.maxZ) * .5 - z));
                    streetLow = Math.max(streetLow, site.groundY - reach);
                    streetHigh = Math.min(streetHigh, site.groundY + reach);
                }
                continue;
            }
            // A person can climb one block per step. Form lower and upper cones from
            // all permanent plots. Unlike inverse fourth-power weights, their envelope
            // cannot create a step higher than one between two compatible plots.
            // Relax only near the edge of the grading radius so remote roofs do not
            // affect where roads meet the natural ground.
            double reach = reach(distance);
            lower = Math.max(lower, site.groundY - reach);
            upper = Math.min(upper, site.groundY + reach);
            if (distance == 0) { footprintTargetSum += site.groundY; footprintCount++; }
            double d = Math.max(0, distance - 1);
            if (d == 0) { coreTargetSum += site.groundY; coreCount++; continue; }
            nearestApron = Math.min(nearestApron, d);
            double w = 1 - smooth(0, RADIUS - 1, d);
            outer = Math.max(outer, w);
            double priority = w / (d * d * d * d);
            weightSum += priority; targetSum += priority * site.groundY;
        }
        if (protection == 0) return new Column(baseHeight, baseHeight, 0);
        // Open water beside a path must not turn into an earthen dam. A rigid plot
        // on a high bank still gets a short natural bank (BANK blocks) instead of
        // a vertical step from its one-block apron straight to the old water level.
        // The bank widens with the height it has to bridge (about 3 blocks of height per
        // block of width, 3..8 blocks), instead of a fixed 3-block ramp (0.9.1 audit).
        // Over deeper water it stays 3 blocks: open water beside a plot is never dammed.
        // The widening fades in continuously between sea-4 and sea-1 (0.9.1 audit V1:
        // a hard switch at sea-2 jumped the target height by 11 blocks).
        double wide = weightSum > 0 ? Math.clamp(Math.abs(targetSum / weightSum - baseHeight) / BANK_SLOPE, BANK, BANK_MAX) : BANK;
        double bankWidth = BANK + (wide - BANK) * smooth(seaLevel - 4, seaLevel - 1, baseHeight);
        double bank = coreCount > 0 ? 1 : weightSum > 0 ? 1 - smooth(0, bankWidth, nearestApron) : 0;
        if (baseHeight < seaLevel && bank == 0) return new Column(baseHeight, baseHeight, 0);
        double target = baseHeight;
        // A neighboring plot's one-block apron must not raise/lower the actual
        // footprint of this house. Only genuinely overlapping footprints share
        // their grade; outside footprints the existing apron blend is retained.
        if (footprintCount > 0) target = footprintTargetSum / footprintCount;
        else if (coreCount > 0) target = coreTargetSum / coreCount;
        else if (weightSum > 0) target += Math.max(outer, bank) * (targetSum / weightSum - target);
        double land = coreCount > 0 ? 1 : Math.max(smooth(seaLevel, seaLevel + 3, baseHeight), bank);
        if (footprintCount == 0 && streetDistance < 12.0 && baseHeight >= seaLevel + 3) {
            // Merely clamping the raw hillside inside both bounds leaves 2+ block
            // jumps wherever those bounds are wide. Midpoints of the two envelopes
            // have the same maximum slope as the cones. A rigid doorway has priority
            // over the grade suggested by a terrain-matching centre.
            // Scale blend width with height difference so max quintic slope stays < 1 block/step across the whole exit.
            double centre = (Math.max(lower, streetLow) + Math.min(upper, streetHigh)) * .5;
            double feasible = lower <= upper ? Math.clamp(centre, lower, upper) : (lower + upper) * .5;
            double blend = Math.max(SAFE_MARGIN, Math.min(12.0, Math.abs(feasible - target) * 2.0));
            if (streetDistance < blend) {
                target += (feasible - target) * (1 - smooth(0, blend, streetDistance));
            }
        }
        return new Column(baseHeight, baseHeight + land * (target - baseHeight), protection * land);
    }
    private static double reach(double distance) {
        return distance + 384 * smooth(RADIUS - 6, RADIUS, distance);
    }

    public static double smooth(double lo, double hi, double value) {
        if (!(hi > lo) || !Double.isFinite(value)) throw new IllegalArgumentException("Invalid smooth interval/value");
        double t = Math.max(0, Math.min(1, (value - lo) / (hi - lo)));
        // Clamped: the quintic may round a hair above 1 (audit R4, double API at H65.9999999).
        return Math.max(0, Math.min(1, t*t*t*(t*(t*6 - 15) + 10)));
    }
}
