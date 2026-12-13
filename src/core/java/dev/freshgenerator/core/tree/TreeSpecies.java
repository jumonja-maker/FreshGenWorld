package dev.freshgenerator.core.tree;

import java.util.Locale;

/**
 * Architecture and silvicultural parameters of a mature individual (Hallé-Oldeman-Tomlinson 1978,
 * Pretzsch 2009). Angles are measured from the ascending vertical. Heights, crowns and leaf pads
 * use real-world meter scale (1 block = 1 meter), with upper ceilings reached only inside rare
 * high-productivity old-growth forest cores.
 */
public enum TreeSpecies {
    //             leader pipe  angle    light whorl pad   poros maxH  shade  openHcb closedHcb leadF  decurrent
    OAK(           .52,   2.12, 36, 62,  7,    0,    3, 2, .26,  33,   .44,   .34,    .56,      .62,   true),
    DARK_OAK(      .42,   2.18, 36, 60,  4,    0,    3, 3, .19,  31,   .72,   .30,    .50,      .56,   true),
    BIRCH(         .80,   2.05, 28, 46,  9,    0,    2, 2, .34,  31,   .18,   .34,    .62,      .85,   false),
    POPLAR(        .86,   2.04, 26, 42,  8,    0,    2, 2, .40,  35,   .28,   .30,    .58,      .90,   false),
    SPRUCE(        .95,   2.02, 68, 86,  5,    4,    2, 1, .23,  42,   .78,   .15,    .40,      .95,   false),
    PINE(          .74,   2.07, 54, 78,  9,    3,    2, 1, .30,  37,   .15,   .42,    .68,      .78,   false),
    JUNGLE(        .82,   2.21, 44, 72,  5,    0,    3, 2, .23,  46,   .55,   .36,    .66,      .82,   false),
    ACACIA(        .34,   2.13, 46, 68,  9,    0,    3, 1, .30,  20,   .15,   .34,    .52,      .52,   true),
    CHERRY(        .42,   2.16, 42, 66,  7,    0,    3, 1, .23,  21,   .42,   .26,    .42,      .52,   true),
    MANGROVE(      .52,   2.18, 40, 66,  6,    0,    2, 2, .25,  25,   .45,   .30,    .46,      .72,   true),
    PALE_OAK(      .44,   2.19, 38, 62,  4,    0,    3, 2, .20,  28,   .72,   .30,    .48,      .58,   true),
    AZALEA(        .36,   2.10, 36, 60,  4,    0,    2, 2, .26,  12,   .80,   .22,    .35,      .56,   true);

    private final double apicalDominance, alpha, porosity, shadeTolerance, openClearFraction, closedClearFraction, leaderFraction;
    private final int minAngle, maxAngle, minBranchLight, whorlSize, leafRadius, leafDepth, maxHeight;
    private final boolean decurrent;
    private final String id;

    TreeSpecies(double apicalDominance, double alpha, int minAngle, int maxAngle, int minBranchLight,
                int whorlSize, int leafRadius, int leafDepth, double porosity, int maxHeight,
                double shadeTolerance, double openClearFraction, double closedClearFraction,
                double leaderFraction, boolean decurrent) {
        this.apicalDominance = apicalDominance;
        this.alpha = alpha;
        this.minAngle = minAngle;
        this.maxAngle = maxAngle;
        this.minBranchLight = minBranchLight;
        this.whorlSize = whorlSize;
        this.leafRadius = leafRadius;
        this.leafDepth = leafDepth;
        this.porosity = porosity;
        this.maxHeight = maxHeight;
        this.shadeTolerance = shadeTolerance;
        this.openClearFraction = openClearFraction;
        this.closedClearFraction = closedClearFraction;
        this.leaderFraction = leaderFraction;
        this.decurrent = decurrent;
        this.id = name().toLowerCase(Locale.ROOT);
    }

    public String id() { return id; }
    public String family() { return this == PINE ? "spruce" : id; }
    public double apicalDominance() { return apicalDominance; }
    public double alpha() { return alpha; }
    public int minAngleDegrees() { return minAngle; }
    public int maxAngleDegrees() { return maxAngle; }
    public int minBranchLight() { return minBranchLight; }
    /** Nominal number of scaffold limbs around one whorl. Zero means irregular branching. */
    public int whorlSize() { return whorlSize; }
    public int leafRadius() { return leafRadius; }
    public int leafDepth() { return leafDepth; }
    public double porosity() { return porosity; }
    public int maxHeight() { return maxHeight; }
    public double shadeTolerance() { return shadeTolerance; }
    public double openClearFraction() { return openClearFraction; }
    public double closedClearFraction() { return closedClearFraction; }
    public double leaderFraction() { return leaderFraction; }
    /** True for sympodial/broad-crowned species whose main trunk forks into major scaffold limbs. */
    public boolean decurrent() { return decurrent; }
}
