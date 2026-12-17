package dev.freshgenerator.core;

import java.util.List;

/** Lava tubes under the old lava flows of volcanoes (user request 30.11, docs/underworld-ocean-1.0.md, section 3). A flow
 * of fluid basalt crusts over while its core keeps running; when the eruption ends the core drains and leaves a tunnel
 * under the flow, along its centreline (Kazumura on Hawaii, the tubes of Lanzarote and of Etna). Here a tube follows the
 * centreline of an old flow (never the live one) of a shield volcano and of some flows of stratovolcanoes, from a tenth
 * to seven eighths of its length, below the ground the flow covers, with at least three blocks of rock and the flow above
 * it. Its cross-section is wider than high with a flat floor (the last lava pooled on it). Here and there the roof has
 * fallen in: a window (skylight) opens from the tube to the sky, as on every long tube. Pure functions of the landform
 * sites. */
public final class LavaTubes {
    /** Shortest flow that keeps a tube; share of the flow length the tube spans. */
    public static final double MIN_LENGTH = 140, START = 0.10, END = 0.88;
    /** Rock above the tube top under the base of the flow (blocks, before the flow's own thickness). */
    public static final double ROOF = 3.5;
    /** Spacing of the windows along a tube and the chance of each. */
    public static final double WINDOW_SPACING = 72, WINDOW_CHANCE = 0.45;
    private LavaTubes() { }

    /** The air span of a tube in column (x, z): {bottom, top, open, mound} - top is +infinity under a window, open 1
     * there, mound the height of the fallen roof heaped on the floor under it (0 elsewhere) - or null where no tube
     * passes. */
    public static double[] span(List<Object> sites, int x, int z) {
        return span(sites, x, z, 0);
    }

    /** A quart centre can miss a diagonal tube crossing its footprint. Only biome sampling uses the margin. */
    public static double[] biomeSpan(List<Object> sites, int x, int z) {
        double[] band = span(sites, x, z, 2.25);
        // One block of substrate keeps neighbouring quart levels overlapping on a rising flow.
        if (band != null) band[0] -= 1;
        return band;
    }

    private static double[] span(List<Object> sites, int x, int z, double margin) {
        double[] best = null;
        for (Object o : sites) {
            if (!(o instanceof Landforms.Volcano v) || v.ocean) continue;
            if (v.kind != Landforms.Kind.SHIELD && v.kind != Landforms.Kind.STRATO) continue;
            for (Landforms.Flow f : v.lavaFlows) {
                if (f.fresh || f.length < MIN_LENGTH) continue;
                long id = GradientNoise.mix(v.seed ^ GradientNoise.mix((long) (f.x[0] * 31 + f.z[0] * 131)));
                // Stratovolcanoes pour mostly blocky andesite: only some of their flows built a tube.
                if (v.kind == Landforms.Kind.STRATO && GradientNoise.unit(id, 1, 0) > 0.45) continue;
                double[] s = span(f, id, x, z, margin);
                if (s != null && (best == null || s[1] > best[1])) best = s;
            }
        }
        return best;
    }

    /** The span of the tube of one flow at (x, z), or null. */
    static double[] span(Landforms.Flow f, long id, double px, double pz) {
        return span(f, id, px, pz, 0);
    }

    private static double[] span(Landforms.Flow f, long id, double px, double pz, double margin) {
        double pad = 8;
        if (px < f.minX - pad || px > f.maxX + pad || pz < f.minZ - pad || pz > f.maxZ + pad) return null;
        double bestD = Double.POSITIVE_INFINITY, bestS = 0, bestZ = 0;
        for (int b = 0; b < f.bMinX.length; b++) {
            if (px < f.bMinX[b] - pad || px > f.bMaxX[b] + pad || pz < f.bMinZ[b] - pad || pz > f.bMaxZ[b] + pad) continue;
            for (int i = b * Landforms.BUCKET; i < Math.min(f.n - 1, (b + 1) * Landforms.BUCKET); i++) {
                double vx = f.x[i + 1] - f.x[i], vz = f.z[i + 1] - f.z[i], l2 = vx * vx + vz * vz;
                double t = l2 < 1e-9 ? 0 : ((px - f.x[i]) * vx + (pz - f.z[i]) * vz) / l2;
                t = t < 0 ? 0 : t > 1 ? 1 : t;
                double d = Math.hypot(px - f.x[i] - t * vx, pz - f.z[i] - t * vz);
                if (d < bestD) { bestD = d; bestS = f.s[i] + (f.s[i + 1] - f.s[i]) * t; bestZ = f.zc[i] + (f.zc[i + 1] - f.zc[i]) * t; }
            }
        }
        if (bestD > pad) return null;
        double share = bestS / Math.max(1, f.length);
        if (share <= START || share >= END) return null;
        // Radius: its own per flow, swelling and narrowing along the tube, tapering out at both ends.
        double r = (2.5 + 1.1 * GradientNoise.unit(id, 2, 0)) * (0.85 + 0.15 * Math.sin(bestS / 23 + 6.28 * GradientNoise.unit(id, 3, 0)))
                * smooth(START, START + 0.06, share) * (1 - smooth(END - 0.08, END, share));
        if (r < 1.2) return null;
        double half = 1.3 * r;
        if (margin > 0) bestD = Math.max(0, bestD - margin);
        if (bestD >= half) return null;
        double centre = bestZ - ROOF - 0.85 * r;
        double h = 0.85 * r * Math.sqrt(1 - (bestD / half) * (bestD / half));
        double bottom = Math.max(centre - h, centre - 0.55 * r), top = centre + h;
        if (top - bottom < 1.5) return null;
        // Windows: a short stretch where the roof fell in - a rounded, ragged hole along the tube (not a slot with
        // straight sides: audit 30.11, seed 99999 X2742), the fallen roof heaped on the floor under it.
        long k = (long) Math.floor(bestS / WINDOW_SPACING);
        double u = GradientNoise.unit(id, 10 + k, 7);
        if (u < WINDOW_CHANCE) {
            double at = (k + 0.3 + 0.4 * GradientNoise.unit(id, 20 + k, 7)) * WINDOW_SPACING, len = 3 + 4 * GradientNoise.unit(id, 30 + k, 7);
            double rim = 1 + 0.16 * Math.sin(1.1 * (bestS - at) + 6.28 * GradientNoise.unit(id, 40 + k, 7)) + 0.1 * Math.sin(2.3 * bestD + 0.5 * bestS);
            double e = Math.hypot((bestS - at) / len, bestD / (0.85 * r)) / rim;
            if (e < 1) return new double[]{bottom, Double.POSITIVE_INFINITY, 1, 1.2 + 2.2 * (1 - e)};
        }
        return new double[]{bottom, top, 0, 0};
    }

    static double smooth(double a, double b, double v) {
        double t = (v - a) / (b - a);
        t = t < 0 ? 0 : t > 1 ? 1 : t;
        return t * t * (3 - 2 * t);
    }
}
