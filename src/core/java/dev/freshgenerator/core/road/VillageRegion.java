package dev.freshgenerator.core.road;

import java.util.List;
import dev.freshgenerator.core.road.RoadGraph.Site;

/** Local catchments only. Never feeds a larger village's size back into its neighbours. */
public final class VillageRegion {
    private VillageRegion() {}
    public static final int RADIUS = 1152;
    public static final int LARGE_SPACING = 2560;
    public static final int ORDINARY = 0, MEDIUM = 1, LARGE = 2;

    public static boolean close(Site a, Site b) {
        return a.cell() != b.cell() && a.distance(b) <= RADIUS && Math.abs(a.y() - b.y()) <= 56;
    }

    /** At least two neighbours on opposite sides. For a regional centre require four satellites
     * and no empty sector of 165 degrees or more. This rejects a string of villages along a valley. */
    public static int tier(Site a, List<Site> neighbours) {
        if (neighbours.size() < 2) return ORDINARY;
        int count = 0;
        boolean between = false;
        double gap = 0;
        for (Site b : neighbours) {
            if (!close(a,b)) continue;
            count++;
            double dx = b.x() - a.x(), dz = b.z() - a.z();
            double next = 2 * Math.PI;
            for (Site c : neighbours) {
                if (b.cell() == c.cell() || !close(a,c)) continue;
                double ex = c.x() - a.x(), ez = c.z() - a.z();
                double dot = dx * ex + dz * ez;
                if (dot < -0.45 * a.distance(b) * a.distance(c)) between = true;
                double turn = Math.atan2(dx * ez - dz * ex, dot);
                if (turn <= 0) turn += 2 * Math.PI;
                next = Math.min(next, turn);
            }
            gap = Math.max(gap, next);
        }
        if (!between) return ORDINARY;
        return count >= 4 && gap < Math.toRadians(165) ? LARGE : MEDIUM;
    }

    /** Total order breaks ties independently of the direction from which the chunks arrive. */
    public static boolean wins(long seed, Site a, int rank, Site other, int otherRank) {
        if (otherRank != rank) return rank > otherRank;
        return Long.compareUnsigned(RoadHash.of(seed, a.cell()), RoadHash.of(seed, other.cell())) > 0;
    }
}
