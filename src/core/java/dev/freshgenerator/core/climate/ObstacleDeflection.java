package dev.freshgenerator.core.climate;

/**
 * Pure microscale obstacle aerodynamics: potential-flow deflection around trunks, living branches,
 * walls and boulders, Stokes number classification, wind-pinning against vertical surfaces,
 * and porous foliage canopy interaction.
 */
public final class ObstacleDeflection {
    private ObstacleDeflection() {}

    public static final double AIR_PERMEABILITY = 1.0;
    public static final double LEAVES_PERMEABILITY = 0.44;
    public static final double FENCE_PERMEABILITY = 0.35;
    public static final double SOLID_PERMEABILITY = 0.0;

    public static final int CROWN_BRUSH = 0;
    public static final int CROWN_PERCOLATE = 1;
    public static final int CROWN_SNAG = 2;

    /** Aerodynamic permeability [0..1] for FreshGenerator's DynamicBranchBlock / DynamicSurfaceRootBlock radius 1..8. */
    public static double permeabilityForBranchRadius(int radius) {
        int r = Math.clamp(radius, 1, 8);
        if (r >= 8) return SOLID_PERMEABILITY;
        double frac = r / 8.0; // diameter fraction of a full block
        return Math.clamp(1.0 - 0.92 * Math.pow(frac, 1.5), 0.0, 0.95);
    }

    /** Half-width in blocks of a centered branch of radius 1..8 (pixels/16). */
    public static double halfSizeForBranchRadius(int radius) {
        return Math.clamp(radius, 1, 8) / 16.0;
    }

    /** Dimensionless Stokes number St = tau_p * U / D. St < 0.85 follows streamlines; St >= 0.85 tends to impact. */
    public static double stokesNumber(double tauSeconds, double windSpeed, double obstacleDiameter) {
        if (obstacleDiameter <= 1e-4) return 0.0;
        return Math.max(0.0, tauSeconds * Math.max(0.0, windSpeed) / obstacleDiameter);
    }

    /**
     * Divergence-preserving deflection around an obstacle located ahead along {@code (obsNx, obsNz)}
     * (unit vector pointing from sample point toward the obstacle center) at distance {@code dist}.
     *
     * <p>Blocked flux into the obstacle is redirected into the more open lateral side and/or upward
     * over low walls/hedges with realistic tangential acceleration (1.22x).
     *
     * @param out3 length >= 3 primitive output buffer receiving (ux, uy, uz) without allocating
     */
    public static void deflect(double ux, double uy, double uz,
                               double obsNx, double obsNz,
                               double blockage, double dist, double halfSize,
                               double leftOpen, double rightOpen, double upOpen,
                               double lateralOffsetSign,
                               double[] out3) {
        out3[0] = ux;
        out3[1] = uy;
        out3[2] = uz;
        if (blockage <= 0.05) return;

        double into = ux * obsNx + uz * obsNz;
        if (into <= 0.05) return;

        double reach = halfSize + 1.85;
        if (dist >= reach) return;

        double beta = WindField.smooth(reach, halfSize + 0.05, dist) * Math.clamp(blockage, 0.0, 1.0);
        double blocked = into * beta;
        if (blocked <= 1e-4) return;

        // Subtract blocked normal flux
        double rx = ux - obsNx * blocked;
        double rz = uz - obsNz * blocked;
        double ry = uy;

        // Left tangent = (-obsNz, obsNx), right tangent = (obsNz, -obsNx)
        // Smooth transition both across the symmetry axis (lateralOffset = 0) and across |leftOpen - rightOpen|
        double leftX = -obsNz, leftZ = obsNx;
        double diff = leftOpen - rightOpen;
        double asymBlend = WindField.smooth(0.05, 0.25, Math.abs(diff));
        double symSign = Math.signum(lateralOffsetSign) * WindField.smooth(0.0, 0.08, Math.abs(lateralOffsetSign));
        double asymSign = Math.signum(diff);
        double directedSide = symSign * (1.0 - asymBlend) + asymSign * asymBlend;
        double sideFrac = 0.5 + 0.5 * Math.clamp(directedSide, -1.0, 1.0);
        double sideOpen = rightOpen + (leftOpen - rightOpen) * sideFrac;

        double sideWeight = Math.max(0.05, sideOpen);
        double upWeight = 0.55 * upOpen * WindField.smooth(0.25, 0.45, upOpen);
        double sumWeight = sideWeight + upWeight;
        double sideShare = sideWeight / sumWeight;
        double upShare = upWeight / sumWeight;

        // Classic cylinder potential-flow tangential acceleration (~1.22x diverted flux)
        double boost = 1.22 * blocked;
        rx += leftX * directedSide * boost * sideShare;
        rz += leftZ * directedSide * boost * sideShare;
        ry += boost * upShare;

        out3[0] = rx;
        out3[1] = Math.clamp(ry, -5.5, 7.5);
        out3[2] = rz;
    }

    /**
     * Decides whether a leaf/needle colliding with a vertical solid/branch surface gets pinned
     * against the bark/wall by wind pressure ("упереться") or skims off immediately.
     */
    public static boolean shouldPin(double pushSpeed, double tangentialSpeed, double wetness, boolean needle) {
        double threshold = (needle ? 3.2 : 1.95) * (1.0 - 0.18 * Math.clamp(wetness, 0.0, 1.0));
        if (pushSpeed < threshold) return false;
        // Very shallow grazing impacts skim around rather than pinning flat
        return pushSpeed >= 0.42 * tangentialSpeed;
    }

    /** Strict upper bound on pin duration in ticks (1.25..3.5 s) so particles never trap forever in corners. */
    public static int maxPinTicks(boolean needle, double wetness, double rand01) {
        int base = needle ? 22 : 34;
        int span = needle ? 24 : 36;
        int wetBonus = (int) Math.round(14.0 * Math.clamp(wetness, 0.0, 1.0));
        return base + wetBonus + (int) (span * Math.clamp(rand01, 0.0, 0.9999));
    }

    /**
     * Classifies contact with porous foliage ({@code LeavesBlock}):
     * outer grazing contacts skim around the crown, steeper entries percolate through with optional brief snag.
     */
    public static int classifyCrownContact(double incidentCos, boolean needle, double rand01) {
        double absCos = Math.abs(incidentCos);
        double brushChance = needle ? 0.42 : (absCos < 0.55 ? 0.72 : 0.48);
        if (rand01 < brushChance) return CROWN_BRUSH;
        double snagCutoff = brushChance + (needle ? 0.14 : 0.22);
        return rand01 < snagCutoff ? CROWN_SNAG : CROWN_PERCOLATE;
    }

    /** Brief twig snag duration inside/on a porous canopy (0.4..1.6 s). */
    public static int snagTicks(boolean needle, double rand01) {
        return (needle ? 8 : 10) + (int) ((needle ? 16 : 24) * Math.clamp(rand01, 0.0, 0.9999));
    }
}
