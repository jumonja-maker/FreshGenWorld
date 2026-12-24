package dev.freshgenerator.core.tree;

import java.util.Locale;

/**
 * Architecture and silvicultural parameters of a mature individual (Hallé-Oldeman-Tomlinson 1978,
 * Pretzsch 2009). Angles are measured from the ascending vertical. Heights, crowns and leaf pads
 * use real-world meter scale (1 block = 1 meter), with upper ceilings reached only inside rare
 * high-productivity old-growth forest cores.
 */
public enum TreeSpecies {
    //             leader pipe  bTaper angle    light whorl pad   poros maxH  shade  openHcb closedHcb leadF  decurrent
    OAK(           .52,   2.12, .35,   36, 64,  7,    0,    3, 2, .24,  33,   .44,   .28,    .48,      .48,   true),
    DARK_OAK(      .38,   2.18, .38,   40, 68,  4,    0,    3, 3, .21,  31,   .72,   .26,    .46,      .44,   true),
    BIRCH(         .80,   2.05, .26,   28, 50,  6,    0,    2, 2, .30,  31,   .18,   .26,    .45,      .85,   false),
    POPLAR(        .86,   2.04, .20,   24, 40,  8,    0,    2, 2, .36,  35,   .28,   .28,    .56,      .90,   false),
    SPRUCE(        .95,   2.02, .24,   68, 86,  5,    4,    2, 1, .28,  42,   .78,   .14,    .38,      .95,   false),
    PINE(          .74,   2.07, .30,   54, 78,  7,    3,    3, 1, .26,  37,   .15,   .40,    .56,      .76,   false),
    JUNGLE(        .82,   2.21, .35,   44, 72,  5,    0,    3, 2, .23,  46,   .55,   .34,    .64,      .80,   false),
    ACACIA(        .32,   2.13, .33,   48, 72,  9,    0,    3, 1, .26,  20,   .15,   .30,    .48,      .44,   true),
    CHERRY(        .40,   2.16, .34,   42, 68,  7,    0,    3, 1, .24,  21,   .42,   .24,    .40,      .48,   true),
    MANGROVE(      .48,   2.18, .32,   40, 68,  6,    0,    3, 2, .24,  25,   .45,   .26,    .44,      .58,   true),
    PALE_OAK(      .40,   2.19, .37,   38, 66,  4,    0,    3, 2, .21,  28,   .72,   .26,    .46,      .46,   true),
    AZALEA(        .34,   2.10, .26,   36, 62,  4,    0,    2, 2, .25,  12,   .80,   .18,    .32,      .48,   true);

    private final double apicalDominance, alpha, branchTapering, porosity, shadeTolerance, openClearFraction, closedClearFraction, leaderFraction;
    private final int minAngle, maxAngle, minBranchLight, whorlSize, leafRadius, leafDepth, maxHeight;
    private final boolean decurrent;
    private final String id;

    TreeSpecies(double apicalDominance, double alpha, double branchTapering, int minAngle, int maxAngle,
                int minBranchLight, int whorlSize, int leafRadius, int leafDepth, double porosity, int maxHeight,
                double shadeTolerance, double openClearFraction, double closedClearFraction,
                double leaderFraction, boolean decurrent) {
        this.apicalDominance = apicalDominance;
        this.alpha = alpha;
        this.branchTapering = branchTapering;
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
    /** Per-voxel lateral branch taper rate (DynamicTrees-style return-pass radial gain along limbs). */
    public double branchTapering() { return branchTapering; }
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
