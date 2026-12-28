package dev.freshgenerator.core.tree;

import dev.freshgenerator.core.GradientNoise;
import java.util.Arrays;
import java.util.Objects;
import static dev.freshgenerator.core.tree.TreeVoxelGraph.Kind;

/**
 * Deterministic development of one rooted individual, shared by worldgen decoration and live saplings.
 * Uses stateful step-by-step organic shoot growth (GrowSignal-style 3D wandering with strict self-avoidance
 * and multi-order dendritic bifurcation), hydraulic Pipe-Model secondary thickening along both boughs and
 * trunk forks, and cellular-hydration leaf clusters that completely clothe thin outer twigs while exposing
 * thick sculptural structural boughs beneath the canopy.
 */
public final class TreeGrowthSolver {
    public static final int MAX_AGE = 36;
    private static final double TAU = 2 * Math.PI, GOLDEN_ANGLE = 2.399963229728653;

    public interface Space {
        /** True only for replaceable space (or this individual's own replaceable blocks). */
        default boolean canGrow(int x, int y, int z) { return true; }
        /** Face distance to wood of another individual in the same wood family; 2 or more permits wood. */
        default int foreignBranchDistance(int x, int y, int z) { return Integer.MAX_VALUE; }
        /** Elevation of the top supporting solid; MIN_VALUE falls back to the site's local terrain plane. */
        default int groundY(int x, int z) { return Integer.MIN_VALUE; }
        default int light(int x, int y, int z) { return 15; }
        /** May reject thin roofs, paths, ungrounded ledges or structures before a surface root is committed. */
        default boolean anchor(int x, int y, int z) { return true; }
    }

    private static final Space OPEN = new Space() { };
    private final TreeSpecies species;
    private final TreeSiteForces site;
    private final TreeEcotype type;
    private final long seed;
    private final Space space;
    private final TreeVoxelGraph graph = new TreeVoxelGraph();
    private final int height, leaderHeight;
    private int clear;
    private final boolean decurrentCrown;
    private final double crownHabit, stemCharacter;
    private final int[] leaders = new int[TreeVoxelGraph.MAX_Y + 1];
    private double stemX, stemZ;
    private int age, top, level, maxRealizedHeight;
    private int[] remap = new int[64];
    private boolean dirty = true, stiltRootsGrown, groundRootsGrown, buttressRootsGrown, stalled, crownDivided, slopeSwept;
    private TreeSiteForces.RootRay[] cachedRootRays;
    private final Bud[] buds = new Bud[1536];
    private int budCount;

    private static final class Bud {
        int origin, tip, steps, length, order, lastDir;
        double angle;
        final double rise, curve, crownClimb;
        final boolean crownLeader;
        boolean stopped;
        Bud(int origin, int length, int order, double angle, double rise, double curve, boolean crownLeader) {
            this(origin, length, order, angle, rise, curve, crownLeader, 0.0);
        }
        Bud(int origin, int length, int order, double angle, double rise, double curve, boolean crownLeader, double crownClimb) {
            this.origin = this.tip = origin;
            this.length = length;
            this.order = order;
            this.angle = angle;
            this.rise = rise;
            this.curve = curve;
            this.crownLeader = crownLeader;
            this.crownClimb = crownClimb;
            this.lastDir = -1;
        }
    }

    public TreeGrowthSolver(TreeSpecies species, TreeSiteForces site, long seed) { this(species, site, seed, OPEN); }

    public TreeGrowthSolver(TreeSpecies species, TreeSiteForces site, long seed, Space space) {
        this.species = Objects.requireNonNull(species);
        this.site = Objects.requireNonNull(site);
        this.seed = seed;
        this.space = Objects.requireNonNull(space);
        this.type = site.ecotype(species);
        int capacity = site.heightLimit(species);
        boolean lockedUnderstory = capacity <= 7 && (type == TreeEcotype.UNDERSTORY
                || site.stand().stratum() == dev.freshgenerator.core.ForestStandModel.CanopyStratum.UNDERSTORY);
        int rawHeight = individualHeight(capacity, lockedUnderstory);
        int minH = lockedUnderstory ? Math.min(2, capacity) : Math.min(3, capacity);
        if (!lockedUnderstory && (species == TreeSpecies.BIRCH || species == TreeSpecies.POPLAR) && capacity >= 6) {
            minH = Math.max(minH, (int) Math.ceil(0.84 * (capacity - 1)) + 1);
        }
        int maxH = lockedUnderstory ? 7 : Math.min(TreeVoxelGraph.MAX_Y - 3, species.maxHeight());
        height = Math.clamp(rawHeight, minH, maxH);

        // Per-tree architectural personality: wide-spreading vs upright-vaulted crown, straight vs gnarled stem.
        this.crownHabit = species == TreeSpecies.POPLAR ? 1.0 : (0.78 + 0.48 * noise(0x3C91));
        this.stemCharacter = 0.45 + 1.10 * noise(0x8E27);

        boolean dwarf = dwarf();
        double c = site.competition();
        double mat = site.stand().maturity();
        boolean openBroad = c < 0.48 && (type == TreeEcotype.OPEN_GROWN || type == TreeEcotype.WETLAND
                || type == TreeEcotype.RIPARIAN || type == TreeEcotype.CLOUD || type == TreeEcotype.STANDARD);
        this.decurrentCrown = !dwarf && (species.decurrent()
                || (species == TreeSpecies.PINE && (type == TreeEcotype.OLD_GROWTH || mat > .50 || height >= 16))
                || (species == TreeSpecies.JUNGLE && type != TreeEcotype.EMERGENT && c < 0.48));

        double trunkFraction = species.leaderFraction();
        if (species == TreeSpecies.JUNGLE && !decurrentCrown && height >= 22) {
            trunkFraction = Math.min(trunkFraction, 0.72);
        }
        if (decurrentCrown && species != TreeSpecies.PINE) {
            if (species == TreeSpecies.JUNGLE) {
                trunkFraction = Math.min(0.64, 0.44 + 0.16 * c + 0.04 * mat + 0.12 * (noise(0x5F11) - 0.5));
            } else if (openBroad && species != TreeSpecies.MANGROVE) {
                // Open, meadow, and riparian broadleaves vary individually from low multi-stem forks (0.31) to stout park trunks (0.54).
                double speciesFloor = (species == TreeSpecies.DARK_OAK || species == TreeSpecies.ACACIA) ? 0.31 : 0.33;
                trunkFraction = Math.clamp(trunkFraction - 0.08 + 0.16 * c + 0.18 * (noise(0x5F11) - 0.5), speciesFloor, 0.54);
            } else {
                // Closed-stand broadleaves vary individually between mid-bole forks (0.40) and high cathedral vaults (0.66).
                trunkFraction = Math.clamp(trunkFraction + 0.13 * c + 0.05 * mat + 0.16 * (noise(0x5F11) - 0.5), 0.40, 0.66);
            }
        }
        if (species == TreeSpecies.CHERRY && decurrentCrown) {
            double shelter = site.stand().interiority() * site.stand().disturbanceShield();
            // Spreading trees fork lower, sheltered upright individuals carry their crowns higher.
            trunkFraction = Math.clamp(.36 + .18 * shelter + .21 * c + .18 * (noise(0xCA30) - .5)
                    + .24 * (1.0 - crownHabit), .29, .71);
        }
        int pad = roofIsFlat() ? 0
                : height < 7 || species == TreeSpecies.BIRCH || species == TreeSpecies.POPLAR || species == TreeSpecies.MANGROVE ? 1
                : Math.min(2, species.leafDepth());
        int rawLeader = (int) Math.round((height - 1) * (dwarf ? .70 : trunkFraction));
        if (decurrentCrown && c > 0.68) {
            rawLeader = Math.max(rawLeader, Math.min(height - 3, (int) Math.ceil(0.56 * height)));
        }
        if (species == TreeSpecies.BIRCH || species == TreeSpecies.POPLAR) {
            int floor = (int) Math.ceil(0.84 * (capacity - 1));
            rawLeader = Math.max(rawLeader, Math.min(height - 1, floor));
        }
        leaderHeight = Math.max(1, Math.min(height - 1 - (species == TreeSpecies.BIRCH || species == TreeSpecies.POPLAR ? 0 : pad), rawLeader));

        // Plastic Crown Base Height (H_cb) + per-tree individual self-pruning variation.
        double shadeRelief = 1.0 - 0.45 * species.shadeTolerance();
        double crowdEff = Math.clamp(c * (0.95 + 0.30 * shadeRelief) + 0.20 * mat * shadeRelief, 0.0, 1.0);
        double clearFrac;
        if (dwarf) {
            clearFrac = .14;
        } else if (species == TreeSpecies.SPRUCE) {
            // Low, spreading crowns in the open. Slender trees and shaded
            // neighbours shed their lowest whorls earlier.
            clearFrac = Math.clamp(.14 + .35 * crowdEff + .36 * (1 - crownHabit)
                    + .18 * (noise(0x4C19) - .5), .09, .62);
        } else {
            double clearJitter = c >= .72 ? 0 : .12 * (noise(0x4C19) - .5);
            clearFrac = Math.clamp(species.openClearFraction()
                    + (species.closedClearFraction() - species.openClearFraction()) * crowdEff + clearJitter,
                    .12, .72);
            if (c < .25) clearFrac = Math.min(clearFrac, species.openClearFraction());
        }
        if ((type == TreeEcotype.WETLAND || type == TreeEcotype.RIPARIAN) && c < 0.48 && !dwarf) {
            clearFrac = Math.min(clearFrac, species.openClearFraction() + 0.06);
        }
        int minClear = dwarf || species == TreeSpecies.AZALEA
                || (species == TreeSpecies.SPRUCE && c < 0.25) ? 1
                : (c < 0.25 && height <= 16) ? 3
                : (type == TreeEcotype.OLD_GROWTH && height >= 23) ? 10
                : height >= 22 ? 7
                : height >= 16 ? 5
                : height >= 11 ? 4
                : height >= 8 ? 3 : 2;
        if (c >= 0.72 && !dwarf && height >= 12) {
            minClear = Math.max(minClear, (height + 1) / 2);
        }
        if (species == TreeSpecies.PALE_OAK && !dwarf && height >= 9) {
            // Preserve a clean vertical lower bole (y = 1..3, connections == 3) so pale_garden Creaking Hearts seat reliably.
            minClear = Math.max(minClear, 4);
        }
        int maxClear = Math.max(1, leaderHeight - (decurrentCrown && leaderHeight >= 4 ? 1 : 0));
        clear = Math.clamp((int) Math.round(height * clearFrac), Math.min(minClear, maxClear), maxClear);
        Arrays.fill(leaders, -1);
    }

    private int individualHeight(int capacity, boolean lockedUnderstory) {
        boolean exposedEdge = type == TreeEcotype.OPEN_GROWN && site.stand().interiority() <= 0.20;
        if (species == TreeSpecies.SPRUCE && !dwarf() && !lockedUnderstory && type != TreeEcotype.FLAGGED) {
            // Nearby trees share a cohort. A separate, stable individual potential
            // keeps them distinct even on open ground and near the species ceiling.
            double low = capacity * (type == TreeEcotype.OLD_GROWTH ? .82 : .76);
            double high = Math.min(species.maxHeight(), capacity * (exposedEdge ? 1.22 : 1.31));
            double potential = noise(0x71A2);
            // In tall stands the upper bound clips the strongest trees. Bias
            // the interior of the range upward while retaining both endpoints.
            double tall = Math.clamp((capacity - 20) / 12.0, 0, 1);
            potential += .80 * tall * potential * (1 - potential);
            return (int) Math.round(low + (high - low) * potential);
        }
        boolean openPoplar = species == TreeSpecies.POPLAR && site.stand().interiority() < 0.40;
        double gene = 0.56 * noise(0x71A2) + 0.44 * noise(0x71B9);
        double titanBonus = (!lockedUnderstory && !exposedEdge && !openPoplar && species != TreeSpecies.CHERRY
                && species != TreeSpecies.AZALEA && noise(0x71C7) > 0.80)
                ? 0.08 + 0.08 * noise(0x71D3) : 0.0;
        double heightSpread = lockedUnderstory ? (0.86 + 0.14 * gene)
                : openPoplar ? (0.84 + 0.20 * noise(0x71A2))
                : exposedEdge ? (0.78 + 0.26 * gene)
                : species == TreeSpecies.CHERRY ? (0.74 + 0.52 * gene)
                : (0.76 + 0.44 * gene + titanBonus);
        return capacity >= 8 ? (int) Math.round(capacity * heightSpread) : capacity;
    }

    public int age() { return age; }

    public static int pulsesForStage(int stage) {
        if (stage < 1 || stage > 15) throw new IllegalArgumentException("Soil stage must be 1..15");
        return 1 + (35 * (stage - 1) + 7) / 14;
    }

    public TreeVoxelGraph growToStage(int stage) { return growTo(pulsesForStage(stage)); }

    public static int intermediatePulse(TreeSpecies species, long seed, int stage) {
        if (stage < 1 || stage >= 15) return 0;
        boolean rapid = switch (species) {
            case SPRUCE, BIRCH, POPLAR -> stage <= 11;
            case PINE, JUNGLE -> stage <= 6 || stage >= 9;
            case AZALEA -> stage <= 5 || stage >= 8 && stage <= 11;
            case ACACIA, CHERRY -> stage >= 6 && stage <= 13;
            case MANGROVE -> stage >= 4 && stage <= 12;
            case OAK, DARK_OAK, PALE_OAK -> stage >= 7;
        };
        if (!rapid && stage != 1 && (GradientNoise.mix(seed + stage * 0x9e3779b97f4a7c15L) & 3) != 0) return 0;
        return (pulsesForStage(stage) + pulsesForStage(stage + 1)) / 2;
    }

    public TreeVoxelGraph growTo(int pulses) {
        if (pulses < age || pulses > MAX_AGE) throw new IllegalArgumentException("Cannot rewind or exceed tree age");
        while (age < pulses) pulse();
        return graph();
    }

    /** Advances only the woody skeleton + roots without generating foliage (used by CrownCompetition halo forecasts). */
    public TreeVoxelGraph growSkeletonTo(int pulses) {
        if (pulses < age || pulses > MAX_AGE) throw new IllegalArgumentException("Cannot rewind or exceed tree age");
        while (age < pulses) pulse();
        return graph;
    }

    public TreeVoxelGraph graph() {
        if (dirty) { leaves(); dirty = false; }
        return graph;
    }

    /** True when apical arrest stopped the primary stem before reaching its planned fork height. */
    public boolean stalledBelowLeader() { return stalled && level < leaderHeight; }
    /** Planned tree stature (meters) before any local collision arrest. */
    public int intendedHeight() { return height; }

    private boolean dwarf() { return type == TreeEcotype.KRUMMHOLZ || type == TreeEcotype.BOG_DWARF || type == TreeEcotype.UNDERSTORY; }
    private boolean roofIsFlat() { return species == TreeSpecies.ACACIA || species == TreeSpecies.PINE; }
    private double noise(long salt) { return (GradientNoise.mix(seed + salt * 0x9e3779b97f4a7c15L) >>> 11) * 0x1.0p-53; }

    private int ground(int x, int z) {
        int v = space.groundY(x, z);
        return v != Integer.MIN_VALUE ? v : -1 + (int) Math.round(site.slope() * (-site.downX() * x - site.downZ() * z));
    }

    private boolean free(int x, int y, int z) {
        return TreeVoxelGraph.contains(x, y, z) && y > ground(x, z) && space.canGrow(x, y, z);
    }

    private boolean budSpace(int x, int y, int z) {
        return free(x, y, z) && space.foreignBranchDistance(x, y, z) > 1 && graph.indexAt(x, y, z) < 0;
    }

    /** One increment of physiological age. Nonviable roots leave the graph empty. */
    public boolean pulse() {
        if (age >= MAX_AGE) return false;
        age++;
        dirty = true;
        if (age == 1) {
            if (!budSpace(0, 0, 0) || !space.anchor(0, -1, 0) || ground(0, 0) != -1) return true;
            for (int d = 2; d < 6; d++) if (ground(TreeVoxelGraph.DX[d], TreeVoxelGraph.DZ[d]) < -5) return true;
            top = graph.add(0, 0, 0, -1, Kind.TRUNK, 0);
            leaders[0] = top;
            return true;
        }
        if (graph.size() == 0) return true;

        // Decurrent broadleaves reach their low crown fork promptly (>= 0.52 m/pulse) so scaffold boughs have 18-26
        // pulses to branch and thicken; excurrent conifers/birches pace their full-height leader smoothly across 22 pulses.
        int desired = decurrentCrown
                ? Math.min(leaderHeight, Math.max((int) Math.ceil((age - 1) * 0.52), (int) Math.ceil((age - 1) * leaderHeight / 18.0)))
                : Math.min(leaderHeight, (int) Math.ceil((age - 1) * leaderHeight / 22.0));
        while (!stalled && level < desired) advanceLeader();
        if (!crownDivided && top >= 0) {
            if (level >= leaderHeight) {
                if (decurrentCrown) {
                    crownDivided = true;
                    divideDecurrentCrown(level, top);
                } else if (species == TreeSpecies.JUNGLE && height >= 22) {
                    crownDivided = true;
                    divideEmergentCanopy(level, top);
                }
            } else if (stalled && level >= 3) {
                // Apical arrest under a dominant neighbour's overhanging bough releases lateral phototropic
                // sub-canopy limbs below the obstruction instead of leaving a tall branchless vertical pole!
                crownDivided = true;
                releaseStalledSubcanopy(level, top);
            }
        }
        if (!stiltRootsGrown && type == TreeEcotype.STILT && level >= Math.min(site.stiltLaunch() + 1, leaderHeight)) {
            stiltRootsGrown = true;
            growRoots(false, true, 6);
        }
        if (type == TreeEcotype.UNDERSTORY && age == 3 && budCount == 0 && top >= 0) {
            int n = 2 + (int) (2 * noise(0xB054));
            double baseA = TAU * noise(0xB055);
            for (int j = 0; j < n; j++) {
                double a = baseA + j * TAU / n + 0.4 * (noise(0xB060 + j) - 0.5);
                addBud(leaders[Math.min(level, 1)], 1 + (int) (2 * noise(0xB070 + j)), 1, a, 0.45, 0, false);
            }
        }
        int n = budCount;
        for (int b = 0; b < n; b++) {
            Bud bud = buds[b];
            if (!bud.stopped && bud.steps < bud.length) {
                advanceShoot(b);
                // Vigorous long primary scaffold limbs advance extra steps in mid-age pulses so tall 20-35m crowns reach full height.
                if (!bud.stopped && bud.order == 1 && bud.length >= 8 && age >= 11 && bud.steps < bud.length) {
                    advanceShoot(b);
                    if (!bud.stopped && bud.length >= 15 && age >= 16 && bud.steps < bud.length) {
                        advanceShoot(b);
                    }
                }
            }
        }
        if (site.competition() > .55 && (age & 3) == 0) prune();
        int realizedH = updateRealizedHeight();
        double heartwood = basalHeartwood(realizedH);
        boolean compactUnderstory = Math.min(height, Math.max(level, 1)) <= 7
                && (type == TreeEcotype.UNDERSTORY
                        || site.stand().stratum() == dev.freshgenerator.core.ForestStandModel.CanopyStratum.UNDERSTORY);
        int maxTrunkR = compactUnderstory ? 4
                : (species == TreeSpecies.AZALEA || (stalled && realizedH <= 6)) ? 5 : 8;
        boolean cocoaJungle = species == TreeSpecies.JUNGLE;
        graph.thicken(species.alpha(), species.branchTapering(), site.exposure(), heartwood, realizedH, maxTrunkR, cocoaJungle);
        if (type != TreeEcotype.STILT) {
            TreeSiteForces.RootRay[] rays = rootRays();
            if (rays.length > 0) {
                boolean addedAny = false;
                if (!groundRootsGrown && hasGroundRays(rays)) {
                    boolean steep = site.slope() >= 0.52;
                    if (steep
                            ? (age >= 12 && level >= Math.min(6, leaderHeight) && graph.radius(0) >= 3)
                            : (age >= 18 && level >= Math.min(10, leaderHeight) && graph.radius(0) >= 5)) {
                        groundRootsGrown = true;
                        growRoots(true, false, steep ? 3 : 5);
                        addedAny = true;
                    }
                }
                int maxReqRise = maxRequestedRise(rays);
                if (!buttressRootsGrown && maxReqRise > 0
                        && age >= 20 && level >= Math.max(12, maxReqRise * 4) && graph.radius(0) >= 5) {
                    buttressRootsGrown = true;
                    growRoots(false, true, 6);
                    addedAny = true;
                }
                if (addedAny) {
                    graph.sizeSolidRoots();
                }
            }
        }
        return true;
    }

    private TreeSiteForces.RootRay[] rootRays() {
        if (cachedRootRays == null) cachedRootRays = site.roots(species);
        return cachedRootRays;
    }

    private static boolean hasGroundRays(TreeSiteForces.RootRay[] rays) {
        for (TreeSiteForces.RootRay r : rays) {
            if (r.solidButtress() && r.startHeight() == 0) return true;
        }
        return false;
    }

    private static int maxRequestedRise(TreeSiteForces.RootRay[] rays) {
        int m = 0;
        for (TreeSiteForces.RootRay r : rays) {
            if (r.solidButtress() && r.startHeight() > m) m = r.startHeight();
        }
        return m;
    }

    private int updateRealizedHeight() {
        int maxY = 0;
        for (int i = 0; i < graph.size(); i++) {
            if (graph.kind(i) != Kind.ROOT) maxY = Math.max(maxY, graph.y(i));
        }
        int cur = Math.max(1, maxY + 1);
        if (cur > maxRealizedHeight) maxRealizedHeight = cur;
        return maxRealizedHeight;
    }

    private double basalHeartwood(int realizedH) {
        double mature = Math.clamp((age - 7) / 21.0, 0, 1) * Math.clamp((level - 2.0) / 5.5, 0.0, 1.0);
        if (mature <= 0) return 0;
        double c = site.site().cohort();
        double m = site.stand().maturity();
        double individual = 0.76 + 0.50 * noise(0x4B1DL);
        double hNorm = Math.clamp((realizedH - 6.0) / 24.0, 0.0, 1.0);
        double openBoost = type == TreeEcotype.OPEN_GROWN ? 0.55 : 0.0;
        double base = switch (species) {
            case PALE_OAK -> 3.5 + 2.8 * hNorm + 0.80 * c + 0.65 * m;
            case DARK_OAK -> 3.4 + 3.2 * hNorm + 0.85 * c + 0.75 * m;
            case OAK -> 2.3 + 3.3 * hNorm + 0.75 * c + 0.65 * m + openBoost;
            case JUNGLE -> (type == TreeEcotype.EMERGENT ? 4.8 : 3.6) + 4.2 * hNorm + 0.95 * c + 0.75 * m;
            case SPRUCE -> 1.9 + 3.3 * hNorm + 0.75 * c + 0.60 * m;
            case PINE -> 2.1 + 3.1 * hNorm + 0.70 * c + 0.60 * m;
            case BIRCH -> 0.45 + 1.70 * hNorm + 0.40 * c + 0.30 * m;
            case POPLAR -> 0.70 + 2.05 * hNorm + 0.45 * c + 0.35 * m;
            case CHERRY -> 1.8 + 2.2 * hNorm + 0.60 * c + 0.45 * m + openBoost;
            case ACACIA -> 1.5 + 2.1 * hNorm + 0.55 * c + 0.35 * m;
            case MANGROVE -> 1.7 + 2.3 * hNorm + 0.60 * c + 0.40 * m;
            case AZALEA -> 0.5 + 1.0 * hNorm + 0.30 * c;
        };
        return base * individual * mature;
    }

    /**
     * Advances the primary trunk axis one meter upward:
     * - Orthotropic excurrent species (!species.decurrent(): SPRUCE, PINE, POPLAR, BIRCH, JUNGLE) keep crisp straight boles.
     * - Sympodial decurrent broadleaves (OAK, DARK_OAK, PALE_OAK, CHERRY, ACACIA, MANGROVE, AZALEA) develop natural
     *   crooked character and emit balancing thick boughs at every trunk bend so bends read as organic Y-forks.
     */
    private void advanceLeader() {
        int h = level + 1;
        double u = (h - 1.0) / Math.max(1, leaderHeight);
        int curX = graph.x(top), curZ = graph.z(top);
        int tx = curX, tz = curZ;

        boolean straightOrthotropic = !species.decurrent();
        boolean steepSlope = !straightOrthotropic && species != TreeSpecies.PALE_OAK
                && species != TreeSpecies.MANGROVE && site.slope() >= 0.58;

        if (steepSlope && h == 1 && !slopeSwept) {
            stemX += 0.62 * site.downX();
            stemZ += 0.62 * site.downZ();
            int nx = (int) Math.round(stemX), nz = (int) Math.round(stemZ);
            if (nx != curX || nz != curZ) {
                tx = curX + Integer.signum(nx - curX);
                tz = curZ + Integer.signum(nz - curZ);
                if (tx != curX && tz != curZ) {
                    if (Math.abs(site.downX()) >= Math.abs(site.downZ())) tz = curZ; else tx = curX;
                }
                slopeSwept = true;
            }
        } else if (!straightOrthotropic && !(decurrentCrown && h == leaderHeight) && !(species == TreeSpecies.PALE_OAK && h <= 4)) {
            double heading = TAU * noise(7) + 0.38 * (noise(h * 17L) - 0.5);
            double baseLean = species == TreeSpecies.ACACIA ? .28
                    : cherryCrown() ? .21 : species == TreeSpecies.CHERRY ? .15
                    : (species == TreeSpecies.DARK_OAK || species == TreeSpecies.OAK || species == TreeSpecies.PALE_OAK)
                    ? (site.competition() < 0.55 ? .18 : .11)
                    : .10;
            double lean = baseLean * stemCharacter;
            double windPush = (dwarf() || type == TreeEcotype.FLAGGED) ? .34 : .06 * site.exposure();
            int bendStart = (dwarf() || type == TreeEcotype.FLAGGED || species == TreeSpecies.ACACIA) ? 2
                    : cherryCrown() ? Math.max(2, (int) Math.round(leaderHeight * (.28 + .38 * noise(0xCA37))))
                    : site.competition() >= 0.65 ? Math.max(3, clear)
                    : Math.max(2, clear - 1);
            if (h >= bendStart) {
                stemX += site.stemX(u) * 0.42 + lean * Math.cos(heading) + windPush * site.windX();
                stemZ += site.stemZ(u) * 0.42 + lean * Math.sin(heading) + windPush * site.windZ();
                int nx = (int) Math.round(stemX), nz = (int) Math.round(stemZ);
                if (nx != curX || nz != curZ) {
                    tx = curX + Integer.signum(nx - curX);
                    tz = curZ + Integer.signum(nz - curZ);
                    if (tx != curX && tz != curZ) {
                        if (Math.abs(stemX - curX) >= Math.abs(stemZ - curZ)) tz = curZ; else tx = curX;
                    }
                }
            }
        } else if ((dwarf() || type == TreeEcotype.FLAGGED) && h >= 2) {
            stemX += site.stemX(u) * 0.45 + 0.34 * site.windX();
            stemZ += site.stemZ(u) * 0.45 + 0.34 * site.windZ();
            int nx = (int) Math.round(stemX), nz = (int) Math.round(stemZ);
            if (Math.abs(nx - curX) + Math.abs(nz - curZ) >= 1) {
                if (Math.abs(stemX - curX) >= Math.abs(stemZ - curZ)) tx = curX + Integer.signum(nx - curX);
                else tz = curZ + Integer.signum(nz - curZ);
            }
        }

        int beforeTop = top;
        boolean shifted = (tx != curX || tz != curZ);
        int i = traceLeaderStep(top, tx, h, tz);
        if (graph.y(i) != h) { stalled = true; return; }

        if (shifted && h == 1 && steepSlope && graph.x(i) == tx && graph.z(i) == tz) {
            int gy = ground(tx, tz);
            if (gy < h - 1 && gy >= h - 3) {
                int anchorParent = i;
                int wedgeCap = Math.min(3, Math.max(2, graph.radius(0) - 1));
                for (int wy = h - 1; wy >= gy + 1; wy--) {
                    if (budSpace(tx, wy, tz)) anchorParent = graph.addRootFill(tx, wy, tz, anchorParent, wedgeCap);
                    else break;
                }
            }
        }
        // Any trunk bend at or above clear emits a heavy counter-balancing scaffold bough so the bend is a real Y-fork!
        if (shifted && h >= clear && !dwarf() && beforeTop >= 0 && !cherryCrown()
                && !(oakCrown() && h - 1 >= leaderHeight - oakForkDepth())) {
            double counterAngle = Math.atan2(-(tz - curZ), -(tx - curX)) + 0.48 * (noise(h * 29L) - 0.5);
            int counterLen = Math.clamp((int) Math.round(3.4 + 0.16 * height), 3, 8);
            addBud(beforeTop, counterLen, 1, counterAngle, 0.58 + 0.28 * noise(h * 31L), 0.26 * (noise(h * 37L) - 0.5), true);
        }
        level = h;
        top = i;
        leaders[h] = i;
        if (h >= clear) flushBuds(h, i);
    }

    private int traceLeaderStep(int from, int tx, int ty, int tz) {
        int cur = from;
        int x = graph.x(cur), y = graph.y(cur), z = graph.z(cur);
        if (ty > y && budSpace(x, y + 1, z)) {
            cur = graph.add(x, y + 1, z, cur, Kind.TRUNK, 0);
            y++;
        }
        if (tx != x && budSpace(tx, y, z)) {
            cur = graph.add(tx, y, z, cur, Kind.TRUNK, 0);
            x = tx;
        }
        if (tz != z && budSpace(x, y, tz)) {
            cur = graph.add(x, y, tz, cur, Kind.TRUNK, 0);
        }
        if (graph.y(cur) < ty && budSpace(graph.x(cur), graph.y(cur) + 1, graph.z(cur))) {
            cur = graph.add(graph.x(cur), graph.y(cur) + 1, graph.z(cur), cur, Kind.TRUNK, 0);
        }
        return cur;
    }

    // Keep the first live whorl while reserving distinct upper nodes for the later crown.
    private int pineForkDepth() {
        return Math.min(Math.max(0, leaderHeight - clear - 1), 2 + (int) (3 * noise(0xC110)));
    }

    private boolean oakCrown() {
        return species == TreeSpecies.OAK && decurrentCrown && type != TreeEcotype.FLAGGED;
    }

    private int oakForkDepth() {
        return Math.min(Math.max(0, leaderHeight - clear), 2 + (int) (3 * noise(0xC121)));
    }

    /**
     * Decurrent sympodial crown division (Quercus, Prunus, Acacia, Mangrove, old Pinus, open Jungle):
     * terminates the single trunk early and divides it into 4-6 heavy crooked ascending scaffold boughs
     * staggered across the upper stem so fork-by-fork Pipe-Model taper produces a true multi-bough crown.
     */
    private void divideDecurrentCrown(int h, int apex) {
        if (cherryCrown()) {
            divideCherryCrown(h, apex);
            return;
        }
        int limbs = species == TreeSpecies.ACACIA ? 3 + (int) (2 * noise(0xC001))
                : species == TreeSpecies.PINE ? 4 + (int) (2 * noise(0xC002))
                : (species == TreeSpecies.DARK_OAK || species == TreeSpecies.PALE_OAK) ? 4 + (int) (2 * noise(0xC006))
                : species == TreeSpecies.JUNGLE ? 4 + (int) (2 * noise(0xC005))
                : height >= 17 ? 4 + (int) (2 * noise(0xC003))
                : 4 + (int) (2 * noise(0xC004) * 0.8);
        boolean pine = species == TreeSpecies.PINE && type != TreeEcotype.FLAGGED;
        int forkDepth = pine ? pineForkDepth() : 0;
        if (pine) limbs = Math.min(limbs, forkDepth + 2);
        // Laterals catch up with the apical shoot in old stands. Individuals differ in
        // how strongly they retain the spire even under the same growing conditions.
        double pineSpread = pine ? Math.clamp((type == TreeEcotype.OLD_GROWTH ? .90 : site.stand().maturity())
                + .42 * (noise(0xC111) - .5), 0.0, 1.0) : 0.0;
        double baseAngle = TAU * noise(0xC010);
        int x = graph.x(apex), z = graph.z(apex);
        double lx = (light(x + 1, h, z) - light(x - 1, h, z)) / 15.0;
        double lz = (light(x, h, z + 1) - light(x, h, z - 1)) / 15.0;
        boolean wideSite = type == TreeEcotype.OPEN_GROWN || type == TreeEcotype.WETLAND
                || type == TreeEcotype.RIPARIAN;
        double spreadFactor = (1.12 - 0.34 * site.competition()) * (wideSite ? 1.24 : 1.0) * crownHabit;
        int minStaggerY = site.competition() >= 0.65
                ? Math.max(clear, (height + 1) / 2)
                : Math.max(clear, h - 2);
        int ascendingLeaders = (species == TreeSpecies.ACACIA || noise(0xC009) < 0.42) ? 1 : 2;
        int targetWoodTop = Math.max(h + 1, height - 1);
        boolean oak = oakCrown();
        // Let one side of the crown spread further. Keep the clear bole in a closed
        // stand, and distribute the lower scaffolds along the available stem.
        int oakDepth = oak ? oakForkDepth() : 0;
        if (oak) {
            // The first tier already has a lateral. Reserve at most two exits
            // per node, even on a short stem with only one usable fork level.
            limbs = Math.min(limbs, Math.max(2, 2 * oakDepth + 1));
            spreadFactor *= 1.27 - .56 * site.competition();
        }
        double oakBias = oak ? .12 + .16 * noise(0xC122) : 0;
        double oakHeading = oak ? TAU * noise(0xC123) : 0;

        for (int j = 0; j < limbs; j++) {
            boolean upperLeader = j < ascendingLeaders;
            int launchY = (!upperLeader && j >= 2 && h > minStaggerY)
                    ? Math.max(minStaggerY, h - (1 + (j % Math.max(1, Math.min(3, h - minStaggerY)))))
                    : h;
            if (pine) launchY = h - j * forkDepth / (limbs - 1);
            if (oak) launchY = h - j * (oakDepth + 1) / limbs;
            int originNode = leaders[launchY] >= 0 ? leaders[launchY] : apex;
            double a = baseAngle + j * TAU / limbs + 0.56 * (noise(0xC020 + j) - 0.5);
            double vx = Math.cos(a), vz = Math.sin(a);
            double vigor = site.branchVigor(vx, vz);
            if (!upperLeader && vigor < 0.68 && limbs > 3 && noise(0xC040 + j) > vigor) continue;
            a = Math.atan2(vz + 0.45 * lz, vx + 0.45 * lx);

            double reachScale = species == TreeSpecies.ACACIA ? 1.05
                    : (species == TreeSpecies.DARK_OAK || species == TreeSpecies.PALE_OAK) ? 0.92 : 0.88;
            int fullClimb = Math.max(1, targetWoodTop - launchY);
            double climbFrac = j == 0 ? 1.0
                    : upperLeader ? (0.78 + 0.20 * noise(0xC070 + j))
                    : (species == TreeSpecies.ACACIA || species == TreeSpecies.PINE)
                    ? (0.58 + 0.36 * noise(0xC070 + j))
                    : (0.42 + 0.44 * noise(0xC070 + j));
            if (pine) {
                if (j > 0) climbFrac = .42 + .34 * pineSpread + .21 * noise(0xC070 + j);
                reachScale *= j == 0 ? .42 + .58 * pineSpread : .76 + .36 * pineSpread;
            }
            double targetClimb = Math.max(1.2, fullClimb * climbFrac);
            double reachBias = oak ? 1 + oakBias * Math.cos(a - oakHeading) : 1;
            double horizReach = Math.clamp((2.6 + 0.24 * height * reachScale) * spreadFactor * reachBias
                    * (upperLeader ? (0.72 + 0.30 * noise(0xC060 + j)) : (0.86 + 0.38 * noise(0xC060 + j))),
                    2.5, 10.5);
            int stepBudget = Math.clamp((int) Math.round(targetClimb + horizReach), 4, 22);
            double rise = Math.clamp(targetClimb / Math.max(2.0, horizReach), 0.32, 1.85);
            double curve = (noise(0xC0A0 + j) - 0.5) * 0.76;
            addCrownBud(originNode, stepBudget, 1, a, rise, curve, targetClimb);
        }
    }

    private boolean cherryCrown() {
        return species == TreeSpecies.CHERRY && decurrentCrown;
    }

    private double cherryExposure(int origin, double angle, int lift) {
        double dx = Math.cos(angle), dz = Math.sin(angle);
        int x = graph.x(origin), z = graph.z(origin), y = graph.y(origin);
        int inner = light(x + (int) Math.round(3 * dx), y + lift / 2, z + (int) Math.round(3 * dz));
        int outer = light(x + (int) Math.round(5 * dx), y + lift, z + (int) Math.round(5 * dz));
        return (inner + outer) / 30.0;
    }

    private void divideCherryCrown(int h, int apex) {
        int room = Math.max(1, height - 1 - h);
        // Follow the actual bent stem. A short leader can support a pair at the tip and
        // a single lower limb. Taller stems can carry the whole crown on separate nodes.
        int depth = Math.min(Math.max(0, h - 2), 2 + (int) (3 * noise(0xCA36)));
        int arms = Math.min(depth + 2, noise(0xCA31) < .42 ? 4 : 3);
        int topArms = depth < arms - 1 || noise(0xCA38) < .38 ? 2 : 1;
        double heading = TAU * noise(0xCA32);
        double turn = noise(0xCA3A) < .5 ? GOLDEN_ANGLE : -GOLDEN_ANGLE;
        // An open margin has room for longer lateral growth. In the grove, separate
        // neighbouring crowns before expanding the leaf clusters around their tips.
        double spread = Math.clamp(1.30 - .56 * site.stand().interiority(), .82, 1.20);
        // A tall open-grown cherry spends more of its shoot length climbing out
        // of the fork. Allow room for the outward sweep once it has gained height.
        double sweep = .50 * room * (1 - site.stand().interiority());
        double width = (4.2 + .54 * room + sweep + 1.8 * noise(0xCA33)) * (1.08 - .38 * site.competition())
                * (.55 + .45 * crownHabit) * spread;
        for (int j = 0; j < arms; j++) {
            int offset = j < topArms ? 0 : (int) Math.round(depth * (j - topArms + 1.0) / (arms - topArms));
            int origin = offset == 0 ? apex : leaders[h - offset];
            double a = heading + j * turn + .42 * (noise(0xCA41 + j) - .5);
            double sun = cherryExposure(origin, a, room + offset);
            double pull = site.branchVigor(Math.cos(a), Math.sin(a));
            double scale = Math.clamp(pull, .62, 1.20) * (.58 + .42 * sun);
            int steps = Math.clamp((int) Math.round(width * scale * (.80 + .40 * noise(0xCA51 + j))), 4, 18);
            double lift = j == 0 ? room : room * (.59 + .38 * noise(0xCA61 + j)) + offset * .55;
            addBud(origin, steps, 1, a, Math.clamp(lift / (steps * .62), .35, 1.45),
                    .72 * (noise(0xCA71 + j) - .5), true);
        }
    }

    private void divideEmergentCanopy(int h, int apex) {
        int limbs = 4 + (int) (3 * noise(0xE001));
        double baseAngle = TAU * noise(0xE010);
        int x = graph.x(apex), z = graph.z(apex);
        double lx = (light(x + 1, h, z) - light(x - 1, h, z)) / 15.0;
        double lz = (light(x, h, z + 1) - light(x, h, z - 1)) / 15.0;
        int remaining = Math.max(3, height - 2 - h);
        for (int j = 0; j < limbs; j++) {
            double a = baseAngle + j * TAU / limbs + 0.38 * (noise(0xE020 + j) - 0.5);
            double vx = Math.cos(a), vz = Math.sin(a);
            a = Math.atan2(vz + 0.35 * lz, vx + 0.35 * lx);
            double climb = Math.max(2.0, remaining * (j == 0 ? 1.0 : (0.62 + 0.36 * noise(0xE060 + j))));
            double horiz = (5.0 + 0.16 * height) * crownHabit * (0.78 + 0.36 * noise(0xE040 + j));
            int steps = Math.clamp((int) Math.round(climb + horiz), 7, 22);
            double rise = Math.clamp(climb / Math.max(3.0, horiz), 0.32, 1.45);
            addCrownBud(apex, steps, 1, a, rise, (noise(0xE080 + j) - 0.5) * 0.55, climb);
        }
        int subY = Math.max(clear + 2, h - 4);
        int subAnchor = leaders[subY];
        if (subAnchor >= 0 && subY < h - 1) {
            int subLimbs = 3 + (int) (2 * noise(0xE0A0));
            for (int j = 0; j < subLimbs; j++) {
                double a = baseAngle + (j + 0.5) * TAU / subLimbs + 0.32 * (noise(0xE0C0 + j) - 0.5);
                int steps = Math.clamp((int) Math.round((5.2 + 0.13 * height) * (0.80 + 0.32 * noise(0xE0E0 + j))), 4, 10);
                addBud(subAnchor, steps, 1, a, 0.28 + 0.24 * noise(0xE100 + j), (noise(0xE120 + j) - 0.5) * 0.46, false);
            }
        }
    }

    /**
     * Loss of apical dominance when a subordinate tree's leader hits an overarching dominant canopy:
     * releases 3-4 spreading phototropic lateral branches 0-2 blocks below the stalled apex so subordinate
     * forest trees spread authentic flat-topped sub-canopy crowns toward light gaps rather than freezing as poles.
     */
    private void releaseStalledSubcanopy(int h, int apex) {
        if (species == TreeSpecies.SPRUCE && !dwarf() && h >= 8 && clear > .65 * h) {
            // The leader met an overhanging neighbour before the planned crown
            // could fill out. Refit the crown and its foliage floor to the bole
            // that actually grew. Keep any whorls already started above it.
            int plannedBase = clear;
            clear = (int) Math.round(h * (.59 - .22 * (crownHabit - 1)));
            int before = budCount;
            for (int y = clear; y <= h && y < plannedBase; y++) {
                if (leaders[y] >= 0) flushBuds(y, leaders[y]);
            }
            if (budCount > before) return;
        }
        int limbs = species == TreeSpecies.POPLAR ? 3 : 4;
        int startCard = (int) (4 * noise(0x57A1));
        int minLaunchY = Math.max(2, h - 2);
        for (int j = 0; j < limbs; j++) {
            int launchY = (j >= 2 && h > minLaunchY) ? Math.max(minLaunchY, h - (j - 1)) : h;
            int originNode = leaders[launchY] >= 0 ? leaders[launchY] : apex;
            int ox = graph.x(originNode), oz = graph.z(originNode);
            double lx = (light(ox + 1, launchY, oz) - light(ox - 1, launchY, oz)) / 15.0;
            double lz = (light(ox, launchY, oz + 1) - light(ox, launchY, oz - 1)) / 15.0;
            int card = (startCard + j) & 3;
            double baseA = card * (Math.PI * 0.5) + 0.36 * (noise(0x57B0 + j) - 0.5);
            double a = Math.atan2(Math.sin(baseA) + 0.65 * lz, Math.cos(baseA) + 0.65 * lx);
            int steps = Math.clamp((int) Math.round((2.6 + 0.42 * h) * (0.84 + 0.32 * noise(0x57C0 + j))), 3,
                    species == TreeSpecies.POPLAR ? 4 : 7);
            double rise = species == TreeSpecies.SPRUCE ? -0.10 : 0.14 + 0.24 * noise(0x57D0 + j);
            addBud(originNode, steps, 1, a, rise, 0.45 * (noise(0x57E0 + j) - 0.5), species.decurrent());
        }
    }

    private void flushBuds(int h, int p) {
        if (space.light(graph.x(p), h, graph.z(p)) < species.minBranchLight()) return;
        if ((decurrentCrown || (species == TreeSpecies.JUNGLE && height >= 22)) && h == leaderHeight) return;
        if (cherryCrown()) return; // Lower limbs are placed with the rest of the cherry crown.
        boolean oak = oakCrown();
        boolean sharedTier = oak && h >= leaderHeight - oakForkDepth();
        if (sharedTier && h > clear) return;
        boolean pine = species == TreeSpecies.PINE && !dwarf() && type != TreeEcotype.FLAGGED;
        if (pine && decurrentCrown && h >= leaderHeight - pineForkDepth()) return;
        boolean whorl = species.whorlSize() > 0;
        int crownTop = stalled && species == TreeSpecies.SPRUCE ? level : leaderHeight;
        int spruceHeight = stalled ? level + 1 : height;
        int spacing = switch (species) {
            case SPRUCE -> spruceHeight >= 28 ? 3 : 2;
            case PINE -> 2;
            case POPLAR -> height >= 20 ? 3 : 2;
            case BIRCH -> height >= 24 ? 3 : 2;
            case OAK, DARK_OAK, PALE_OAK, JUNGLE, MANGROVE -> height >= 22 ? 3 : 2;
            case CHERRY, ACACIA -> 2;
            case AZALEA -> 1;
        };
        if (dwarf()) spacing = 1;
        if ((h - clear) % spacing != 0 && h != crownTop) return;

        int count = whorl ? species.whorlSize()
                : (decurrentCrown && h == clear) ? 2 + (noise(h * 13L) > 0.35 ? 1 : 0)
                : (decurrentCrown) ? (noise(h * 17L) > 0.45 ? 2 : 1)
                : species == TreeSpecies.BIRCH ? (h == leaderHeight ? 2 : (noise(h * 19L) < 0.60 ? 2 : 1))
                : species == TreeSpecies.POPLAR ? (h == leaderHeight ? 2 : 1)
                : h == leaderHeight ? 2 : 1;
        if (h == clear && dwarf()) count = 3;
        if (pine) count = h == clear || noise(0xC120 + h) > .38 ? 2 : 1;
        if (oak) count = sharedTier ? 1 : Math.min(2, count);

        double t = (h - clear) / (double) Math.max(1, crownTop - clear);
        double span = switch (species) {
            case OAK -> 4.6 + .20 * height;
            case DARK_OAK, PALE_OAK -> 5.0 + .21 * height;
            case BIRCH -> 3.4 + .16 * height;
            case POPLAR -> 2.0 + .080 * height;
            case SPRUCE -> (site.site().snowMargin() < 20 ? 1.8 : 2.55) + .145 * spruceHeight;
            case PINE -> 3.8 + .16 * height;
            case JUNGLE -> 4.2 + .20 * height;
            case ACACIA -> 5.0 + .18 * height;
            case CHERRY -> 4.6 + .17 * height;
            case MANGROVE -> 3.6 + .17 * height;
            case AZALEA -> 2.6 + .16 * height;
        };
        span *= crownHabit * (1.08 - .36 * site.competition()) * (species == TreeSpecies.SPRUCE
                ? 1.04 - .82 * t + (crownHabit - 1) * t * (1 - t)
                : species == TreeSpecies.POPLAR ? (.64 + .34 * Math.sin(t * Math.PI))
                : species == TreeSpecies.BIRCH ? (.76 + .32 * Math.sin(t * Math.PI))
                : species == TreeSpecies.ACACIA ? (.80 + .26 * t)
                : 1.0 - .28 * t);
        if (dwarf()) span = Math.min(4.0, span);
        if (pine && !decurrentCrown) span *= 1.0 - (.46 + .18 * stemCharacter) * t;
        if (oak) span *= 1.18 - .40 * site.competition();
        if (type == TreeEcotype.DRY && species == TreeSpecies.OAK) span *= .76;

        for (int j = 0; j < count; j++) {
            int k = h * 17 + j;
            double a = TAU * noise(23) + h * GOLDEN_ANGLE + j * TAU / count + .48 * (noise(k + 91) - .5);
            double vx = Math.cos(a), vz = Math.sin(a), vigor = site.branchVigor(vx, vz);
            if (vigor < .88 && noise(k + 216) > vigor) continue;
            int x = graph.x(p), z = graph.z(p);
            double lx = (light(x + 1, h, z) - light(x - 1, h, z)) / 15.0;
            double lz = (light(x, h, z + 1) - light(x, h, z - 1)) / 15.0;
            a = Math.atan2(vz + .55 * lz, vx + .55 * lx);
            int maxLen = species == TreeSpecies.POPLAR ? 5 : 12;
            int len = Math.clamp((int) Math.round(span * vigor * (.82 + .34 * noise(k + 206))), 1, maxLen);
            double rise;
            if (species == TreeSpecies.SPRUCE && !dwarf()) {
                // Lower limbs sag under their own weight. Near the spire
                // the shorter, younger limbs run level or turn up.
                rise = .13 * t - (.12 + .18 * stemCharacter) * (1 - t);
            } else {
                double angle = Math.toRadians(species.minAngleDegrees() + noise(k + 208)
                        * (species.maxAngleDegrees() - species.minAngleDegrees()));
                rise = Math.clamp(1.0 / Math.tan(angle), 0.16, 1.35);
            }
            addBud(p, len, 1, a, rise, (noise(k + 296) - .5) * (whorl ? .24 : .68), false);
        }
    }

    private void addBud(int p, int len, int order, double a, double rise, double curve, boolean crownLeader) {
        if (p >= 0 && len >= 1 && budCount < buds.length) {
            buds[budCount++] = new Bud(p, len, order, a, rise, curve, crownLeader, 0.0);
        }
    }

    private void addCrownBud(int p, int len, int order, double a, double rise, double curve, double crownClimb) {
        if (p >= 0 && len >= 1 && budCount < buds.length) {
            buds[budCount++] = new Bud(p, len, order, a, rise, curve, true, crownClimb);
        }
    }

    private int light(int x, int y, int z) { return TreeVoxelGraph.contains(x, y, z) ? space.light(x, y, z) : 0; }

    /**
     * Stateful step-by-step organic shoot walker (DynamicTrees GrowSignal inspiration):
     * - Chooses each next cardinal voxel step from weighted 3D heading + curl wander + local sunlight pull
     *   + strict branch self-avoidance (never clumping into parallel ladders or robotic Bresenham stairs).
     * - Sprouts staggered 2nd- and 3rd-order lateral forks along the bough so Pipe-Model secondary growth
     *   produces thick r = 5 -> 4 -> 3 -> 2 -> 1 structural limbs.
     */
    private void advanceShoot(int id) {
        Bud b = buds[id];
        int cur = b.tip;
        int step = b.steps + 1;
        double t = step / (double) Math.max(1, b.length);
        int x = graph.x(cur), y = graph.y(cur), z = graph.z(cur);

        // Organic per-step lateral curl + phototropism
        long stepSalt = id * 131L + step * 37L;
        double wander = (species == TreeSpecies.SPRUCE ? 0.14 : 0.28) * (noise(0x7A11L + stepSalt) - 0.5);
        b.angle += b.curve / Math.max(2.0, b.length) + wander;

        double lx = (light(x + 1, y, z) - light(x - 1, y, z)) / 15.0;
        double lz = (light(x, y, z + 1) - light(x, y, z - 1)) / 15.0;
        double hx = Math.cos(b.angle) + 0.28 * lx + 0.12 * site.exposure() * site.windX();
        double hz = Math.sin(b.angle) + 0.28 * lz + 0.12 * site.exposure() * site.windZ();

        // Species-specific 3D organic arch curve -> deficit steering (desiredY - y) so diagonal & drooping angles
        // realize true smooth 3D arches instead of getting starved by cardinal horizontal dot products (< 0.707)!
        int oy = graph.y(b.origin);
        double horizProg = step * 0.68;
        double desiredOffset;
        if (b.crownClimb > 0.0) {
            double arch = Math.pow(t, species == TreeSpecies.ACACIA || species == TreeSpecies.PINE ? 0.74 : 0.82);
            double wave = 0.28 * (noise(0x9B31L + stepSalt) - 0.5);
            desiredOffset = b.crownClimb * arch + wave;
        } else if (species == TreeSpecies.SPRUCE) {
            double pitch = b.order == 1 && !dwarf() ? b.rise : -.22;
            desiredOffset = pitch * step + (b.length >= 4 && t > 0.80 ? 0.55 : 0.0);
        } else if (cherryCrown()) {
            desiredOffset = b.crownLeader
                    ? b.rise * horizProg * (1.55 - 0.55 * t)
                    : b.rise * horizProg * (1.15 - 0.45 * t) - (0.85 + 1.05 * noise(0xCA91 + id)) * t * t * t;
        } else if (species == TreeSpecies.CHERRY) {
            desiredOffset = b.rise * horizProg - 0.85 * Math.pow(t, 2.3);
        } else if (species == TreeSpecies.DARK_OAK || species == TreeSpecies.PALE_OAK) {
            desiredOffset = b.rise * horizProg * (1.35 - 0.52 * t);
        } else if (species == TreeSpecies.ACACIA) {
            desiredOffset = b.rise * horizProg * (1.05 - 0.38 * t);
        } else if (species == TreeSpecies.PINE) {
            desiredOffset = b.rise * horizProg * (1.05 - 0.45 * t);
        } else if (species == TreeSpecies.BIRCH) {
            desiredOffset = b.order == 1 ? b.rise * horizProg * (1.0 - 0.16 * t * t) : b.rise * horizProg - 0.85 * t * t;
        } else {
            double wave = 0.35 * (noise(0x9B31L + stepSalt) - 0.5);
            desiredOffset = b.rise * horizProg * (1.18 - 0.34 * t) + wave;
        }

        if (!roofIsFlat() && desiredOffset >= 0 && height >= 5 && !b.crownLeader) {
            double edge = Math.hypot(x - graph.x(b.origin), z - graph.z(b.origin));
            double room = height - 1 - oy - species.leafDepth() - 0.16 * edge - 0.65 * noise(0x53c7L + id);
            desiredOffset = room > 0 ? room * -Math.expm1(-desiredOffset / room) : Math.max(-1.6, room) * t;
        } else if (b.crownLeader && b.crownClimb <= 0.0 && !roofIsFlat() && desiredOffset >= 0 && !cherryCrown()) {
            double room = Math.max(1.0, height - 1 - oy);
            desiredOffset = room * -Math.expm1(-1.75 * desiredOffset / Math.max(1.2, room));
        }

        double targetY = Math.clamp(oy + desiredOffset, 1.0, height - 1.0);
        double hy = (targetY - y) * (b.crownClimb > 0.0 ? 1.38 : 1.28);

        boolean exitTrunk = (b.steps == 0 && graph.kind(cur) == Kind.TRUNK);
        int ox = graph.x(b.origin), oz = graph.z(b.origin);
        int curRad2 = (x - ox) * (x - ox) + (z - oz) * (z - oz);

        // After a straight run and a turn, favour a diagonal staircase over a
        // second long straight run. Space, light and the target height still win
        // when this is the only viable direction.
        boolean elbow = false;
        if (b.steps >= 3 && (species == TreeSpecies.OAK || cherryCrown())) {
            int corner = graph.parent(cur);
            int start = graph.parent(graph.parent(corner));
            elbow = (Math.abs(graph.x(corner) - graph.x(start)) == 2 && TreeVoxelGraph.DX[b.lastDir] == 0)
                    || (Math.abs(graph.y(corner) - graph.y(start)) == 2 && TreeVoxelGraph.DY[b.lastDir] == 0)
                    || (Math.abs(graph.z(corner) - graph.z(start)) == 2 && TreeVoxelGraph.DZ[b.lastDir] == 0);
        }

        int bestDir = -1;
        double bestScore = -1e9;
        for (int d = 0; d < 6; d++) {
            int dx = TreeVoxelGraph.DX[d], dy = TreeVoxelGraph.DY[d], dz = TreeVoxelGraph.DZ[d];
            int nx = x + dx, ny = y + dy, nz = z + dz;
            if (ny < 1 || ny > height - 1) continue;
            // Lateral shoots depart horizontally from a continuing trunk; never block the living apical meristem above top
            if (exitTrunk && dy != 0) continue;
            if (!decurrentCrown && nx == graph.x(top) && nz == graph.z(top) && ny > graph.y(top)) continue;
            // Never double-back directly opposite the previous step
            if (b.lastDir >= 0 && d == (b.lastDir ^ 1)) continue;
            //Never allow drooping below the walkable crown skirt
            if (dy < 0 && ny < Math.max(2, clear - 1) && !dwarf()) continue;
            if (dy < 0 && hy > -0.35) continue;
            // Primary limbs move outward from their fork origin rather than curling back through the stem
            if (dy == 0 && b.order == 1 && b.steps <= 3) {
                int nextRad2 = (nx - ox) * (nx - ox) + (nz - oz) * (nz - oz);
                if (nextRad2 < curRad2) continue;
            }
            if (!budSpace(nx, ny, nz)) continue;

            double score = dx * hx + dy * hy + dz * hz;
            // Organic run/bend cadence prevents robotic 1-1-1-1 Bresenham staircases
            if (b.lastDir == d && dy == 0) score += 0.10;
            else if (b.lastDir >= 0 && (d >> 1) != (b.lastDir >> 1)) score += 0.05;
            if (elbow && d == b.lastDir) score -= .88;
            score += 0.18 * (noise(0x51D3L + stepSalt * 7L + d) - 0.5);

            // DynamicTrees-style isNextToBranch repulsion: branches carve separate 3D air corridors!
            if (!exitTrunk) {
                int adj = countAdjacentOtherBranches(nx, ny, nz, cur);
                if (adj > 0) score -= 0.92 * adj;
            }

            if (score > bestScore) {
                bestScore = score;
                bestDir = d;
            }
        }

        if (bestDir < 0) {
            b.stopped = true;
            return;
        }
        int next = graph.add(x + TreeVoxelGraph.DX[bestDir],
                y + TreeVoxelGraph.DY[bestDir],
                z + TreeVoxelGraph.DZ[bestDir], cur, Kind.BRANCH, 0);
        if (next < 0) {
            b.stopped = true;
            return;
        }
        boolean bent = (b.lastDir >= 0 && bestDir != b.lastDir && TreeVoxelGraph.DY[bestDir] == 0);
        b.tip = next;
        b.steps = step;
        b.lastDir = bestDir;

        // Rich multi-order dendritic bifurcation (drives Pipe-Model bough taper r = 5 -> 4 -> 3 -> 2 -> 1!)
        if (species == TreeSpecies.POPLAR) {
            // Keep poplar crisp and columnar (<= 68 total wood voxels)
            if (b.order == 1 && b.length >= 4 && step == (b.length + 1) / 2) {
                double sign = noise(578 + id) > .5 ? 1 : -1;
                addBud(next, 2, 2, b.angle + sign * 0.65, 0.55, 0, false);
            }
            return;
        }

        if (b.order == 1 && b.length >= 3) {
            if (cherryCrown()) {
                if (step == Math.max(2, b.length / 3) || step == (b.length * 2) / 3 || (b.length >= 7 && step == b.length - 2)) {
                    boolean outer = step > (b.length + 1) / 2;
                    double sign = ((step + id) & 1) == 0 ? 1 : -1;
                    boolean paired = b.crownLeader && !outer
                            && noise(0xCB90 + id) > .85 * Math.max(0, site.stand().interiority() - .3);
                    int count = paired ? 2 : 1;
                    for (int j = 0; j < count; j++) {
                        int key = 31 * id + step * 2 + j;
                        double side = j == 0 ? sign : -sign;
                        int len = outer ? 3 : Math.clamp((int) Math.round(b.length * (.42 + .20 * noise(0xCB10 + key))), 2, 5);
                        double sub = b.angle + side * (.68 + .44 * noise(0xCC30 + key));
                        double rise2 = outer ? -0.25 : .36 + .44 * noise(0xCE40 + key);
                        addBud(next, len, 2, sub, rise2, side * .28, false);
                    }
                }
                return;
            }
            // Well-spaced lateral forks along primary scaffold boughs + mid-crown sympodial fork division!
            boolean midDivide = b.crownLeader && step == Math.max(2, b.length / 2) && species.decurrent();
            boolean nextOakFork = oakCrown() && b.crownLeader && step == Math.max(2, b.length / 2) + 1;
            boolean forkPoint = step >= 2 && step < b.length
                    && (midDivide || nextOakFork || step % 3 == 1 || (bent && step >= 3 && (step & 1) == 0));
            if (forkPoint) {
                int forkStep = nextOakFork ? step - 1 : step;
                double sign = ((forkStep / 2 + id) & 1) == 0 ? 1.0 : -1.0;
                if (nextOakFork) sign = -sign;
                int forks = midDivide && !oakCrown() ? 2 : 1;
                for (int j = 0; j < forks; j++) {
                    double side = j == 0 ? sign : -sign;
                    int rem = Math.max(2, b.length - step + 1);
                    int subLen = Math.clamp((int) Math.round(rem * (0.58 + 0.28 * noise(id * 19L + step + j))), 2, 6);
                    double spreadAngle = species == TreeSpecies.SPRUCE ? (0.55 + 0.30 * noise(id + step + j))
                            : (0.68 + 0.45 * noise(id + step + j));
                    double subRise = species == TreeSpecies.SPRUCE ? -0.12
                            : species == TreeSpecies.ACACIA ? 0.22 + 0.20 * noise(id + 129 + j)
                            : (species == TreeSpecies.DARK_OAK || species == TreeSpecies.PALE_OAK)
                            ? 0.28 + 0.38 * noise(id + 129 + j)
                            : 0.36 + 0.46 * noise(id + 129 + j);
                    addBud(next, subLen, 2, b.angle + side * spreadAngle, subRise, side * 0.24, false);
                }
            }
        } else if (b.order == 2 && (b.length >= 5 || (cherryCrown() && b.length >= 3)) && step == (b.length + 1) / 2) {
            // Single outer 3rd-order foliated twig on long secondary limbs (and open cherry blossom sprays).
            double sign = ((id + step) & 1) == 0 ? 1.0 : -1.0;
            int twigLen = b.length >= 4 ? 2 : 1;
            double twigRise = species == TreeSpecies.SPRUCE ? 0.0 : (cherryCrown() ? -0.30 : 0.32 + 0.28 * noise(id + 33 + step));
            addBud(next, twigLen, 3, b.angle + sign * (0.72 + 0.30 * noise(id + 17 + step)), twigRise, 0, false);
        }
    }

    private int countAdjacentOtherBranches(int x, int y, int z, int parentIdx) {
        int count = 0;
        for (int d = 0; d < 6; d++) {
            int nb = graph.indexAt(x + TreeVoxelGraph.DX[d], y + TreeVoxelGraph.DY[d], z + TreeVoxelGraph.DZ[d]);
            if (nb >= 0 && nb != parentIdx && graph.kind(nb) == Kind.BRANCH) count++;
        }
        return count;
    }

    /** Cull shaded lower lateral scaffolds without ever amputating the living crown head above the shade ceiling. */
    private void prune() {
        int n = graph.size();
        if (remap.length < n) remap = new int[Integer.highestOneBit(n) * 2];
        boolean removed = false;
        double shadeCap = Math.max(0.70 * height, Math.ceil(0.70 * site.heightLimit(species)));
        for (int i = 0; i < n; i++) {
            int p = graph.parent(i);
            boolean dead = p >= 0 && (remap[p] < 0 || (graph.kind(i) == Kind.BRANCH
                    && graph.y(i) < shadeCap && graph.kind(p) == Kind.TRUNK
                    && space.light(graph.x(i), graph.y(i), graph.z(i)) < species.minBranchLight()));
            remap[i] = dead ? -1 : i;
            removed |= dead;
        }
        if (!removed) return;
        graph.compact(remap);
        top = remap[top];
        for (int i = 0; i <= level; i++) if (leaders[i] >= 0) leaders[i] = remap[leaders[i]];
        for (int i = 0; i < budCount; i++) {
            Bud b = buds[i];
            if (b.origin < 0 || b.tip < 0) continue;
            b.origin = remap[b.origin];
            b.tip = remap[b.tip];
            if (b.origin < 0 || b.tip < 0) b.stopped = true;
        }
    }

    private void growRoots(boolean groundPhase, boolean elevatedPhase, int maxRayR) {
        int[] px = new int[48], py = new int[48], pz = new int[48];
        for (TreeSiteForces.RootRay r : rootRays()) {
            boolean isGround = r.solidButtress() && r.startHeight() == 0;
            if (isGround && !groundPhase) continue;
            if (!isGround && !elevatedPhase) continue;
            double a = Math.atan2(r.dz(), r.dx());
            int offsetsPerBearing = isGround ? 1 : (r.solidButtress() ? 3 : 4);
            int attempts = 6 * offsetsPerBearing;
            for (int j = 0; j < attempts; j++) {
                double bearing = a + switch (j / offsetsPerBearing) {
                    case 1 -> .34; case 2 -> -.41; case 3 -> .73; case 4 -> -.81; case 5 -> 1.1; default -> 0;
                };
                int offset = isGround ? 0
                        : r.solidButtress() ? switch (j % 3) {
                            case 1 -> -1; case 2 -> -2; default -> 0;
                        }
                        : switch (j % 4) {
                            case 1 -> -1; case 2 -> 1; case 3 -> -2; default -> 0;
                        };
                if (growRay(r, Math.cos(bearing), Math.sin(bearing), offset, maxRayR, px, py, pz)) break;
            }
        }
    }

    private boolean growRay(TreeSiteForces.RootRay r, double dirX, double dirZ, int offset, int maxRayR,
                            int[] px, int[] py, int[] pz) {
        int firstGround = ground((int) Math.round(dirX), (int) Math.round(dirZ));
        int basalLimit = Math.max(0, level - 1);
        int localBase = Math.max(0, firstGround + 1);
        int launch;
        if (r.solidButtress() && r.startHeight() == 0) {
            if (localBase > basalLimit) return false;
            launch = localBase;
        } else if (r.solidButtress()) {
            if (localBase > basalLimit) return false;
            int upper = Math.min(basalLimit, Math.min(r.startHeight() + localBase, Math.max(localBase, level / 4)));
            launch = Math.clamp(upper + offset, localBase, upper);
        } else {
            launch = Math.clamp(Math.max(Math.min(basalLimit, r.startHeight()) + offset, firstGround + 1), 0, basalLimit);
        }
        int p = leaders[launch];
        if (p < 0 || (type == TreeEcotype.STILT && launch == 0)) return false;

        int x = graph.x(p), y = graph.y(p), z = graph.z(p), n = 0;
        int startX = x, startZ = z;
        boolean oakToe = species == TreeSpecies.OAK && r.solidButtress() && r.startHeight() == 0
                && site.slope() < .52;
        boolean ok = true;
        for (int s = 1; s <= r.reach() && ok; s++) {
            int tx = startX + (int) Math.round(s * dirX), tz = startZ + (int) Math.round(s * dirZ);
            int g = ground(tx, tz);
            // End a straight toe at its first anchor instead of bridging the bank edge.
            // Where the bearing allows a bend, interleave the short axis between long-axis steps.
            if (oakToe && s == 2 && (tx == startX || tz == startZ || g != y - 1)) break;
            boolean xFirst = !oakToe || (Math.abs(dirX) >= Math.abs(dirZ)) == (s == 1);
            if (!TreeVoxelGraph.contains(tx, g + 1, tz) || g < -9 || Math.abs(g - ground(x, z)) > 4) {
                ok = false;
                break;
            }
            double t = s / (double) r.reach();
            int ty;
            if (r.solidButtress() && r.startHeight() == 0) {
                ty = g + 1;
            } else {
                double arch = type == TreeEcotype.STILT ? (1 - t * t) : (1 - t) * (1 - t);
                ty = g + 1 + (int) Math.round(launch * arch);
                if (r.solidButtress()) ty = Math.min(ty, Math.max(g + 1, launch));
            }
            while (x != tx || y != ty || z != tz) {
                if (ty > y) y++;
                else if (x != tx && (Math.abs(tx - x) > Math.abs(tz - z)
                        || (xFirst && Math.abs(tx - x) == Math.abs(tz - z)))) x += Integer.signum(tx - x);
                else if (z != tz) z += Integer.signum(tz - z);
                else y--;
                if (y > level && Math.abs(x - graph.x(top)) + Math.abs(z - graph.z(top)) <= 1 + y - level) {
                    ok = false;
                    break;
                }
                if (n == px.length || !budSpace(x, y, z)) { ok = false; break; }
                for (int prev = 0; prev < n; prev++) if (px[prev] == x && py[prev] == y && pz[prev] == z) { ok = false; break; }
                if (!ok) break;
                px[n] = x;
                py[n] = y;
                pz[n++] = z;
            }
        }
        if (!ok || n == 0 || y != ground(x, z) + 1 || !space.anchor(x, y - 1, z)) return false;

        if (r.solidButtress()) {
            for (int i = 0; i < n; i++) {
                int g = ground(px[i], pz[i]);
                if (!space.anchor(px[i], g, pz[i])) return false;
                if (py[i] > g + 1) {
                    for (int fy = py[i] - 1; fy >= g + 1; fy--) {
                        if (graph.indexAt(px[i], fy, pz[i]) >= 0) break;
                        boolean inRay = false;
                        for (int k = 0; k < n; k++) if (px[k] == px[i] && py[k] == fy && pz[k] == pz[i]) { inRay = true; break; }
                        if (!inRay && !budSpace(px[i], fy, pz[i])) return false;
                    }
                }
            }
        }

        int[] rayNodes = new int[n];
        int[] rayCaps = new int[n];
        int capBase = r.solidButtress() ? Math.min(r.radius(), maxRayR) : r.radius();
        for (int i = 0; i < n; i++) {
            int cap;
            if (r.solidButtress()) {
                cap = n == 1
                        ? Math.max(1, capBase)
                        : Math.max(1, (int) Math.round(capBase * (1.0 - 0.56 * i / (double) (n - 1))));
                p = graph.addSolidRoot(px[i], py[i], pz[i], p, cap);
            } else {
                cap = Math.max(1, (int) Math.round(capBase * (1 - .64 * (i + 1) / (double) n)));
                p = graph.add(px[i], py[i], pz[i], p, Kind.ROOT, cap);
            }
            rayNodes[i] = p;
            rayCaps[i] = cap;
        }
        if (r.solidButtress()) {
            for (int i = 0; i < n; i++) {
                int g = ground(px[i], pz[i]);
                int fillParent = rayNodes[i];
                int cap = Math.max(1, Math.min(rayCaps[i], capBase));
                for (int fy = py[i] - 1; fy >= g + 1; fy--) {
                    if (graph.indexAt(px[i], fy, pz[i]) >= 0) break;
                    if (!budSpace(px[i], fy, pz[i])) break;
                    fillParent = graph.addRootFill(px[i], fy, pz[i], fillParent, cap);
                }
            }
        }
        return true;
    }

    /**
     * Species-specific cellular-hydration foliage clusters (DynamicTrees CellKits / LeafClusters inspiration):
     * - Completely clothes thin outer shoots (r <= 2) and terminal tips (zero bald pinholes over r = 1..2 elbows!).
     * - Leaves thick interior structural boughs (r >= 3) clean and readable as an open vaulted cathedral from below.
     * - Applies a 1-pass cellular pinhole hydration pass to seal Swiss-cheese gaps inside sub-domes while preserving
     *   natural sunlit bays between distinct branch domes.
     */
    private void leaves() {
        graph.beginFoliage();
        if (age == 1 && graph.size() == 1) {
            boolean up = free(0, 1, 0) && space.foreignBranchDistance(0, 1, 0) > 0;
            if (up) graph.leafCandidate(0, 1, 0);
            int start = (int) (4 * noise(948)), count = 1 + (int) (3 * noise(949));
            for (int j = 0; j < count; j++) {
                int d = 2 + (start + j) % 4, x = TreeVoxelGraph.DX[d], z = TreeVoxelGraph.DZ[d];
                int y = up ? 1 : 0;
                if (free(x, y, z) && space.foreignBranchDistance(x, y, z) > 0) graph.leafCandidate(x, y, z);
            }
            graph.finishFoliage();
            return;
        }

        if (type == TreeEcotype.UNDERSTORY && graph.size() > 0) {
            for (int i = 0; i < graph.size(); i++) {
                int x = graph.x(i), y = graph.y(i), z = graph.z(i);
                for (int a = -2; a <= 2; a++) for (int c = -2; c <= 2; c++) for (int b = -1; b <= 2; b++) {
                    int md = Math.abs(a) + Math.abs(b) + Math.abs(c);
                    if (md == 0 || md > 3 || y + b < 0 || y + b > height + 1) continue;
                    long k = (long) (x + a + 17) * 73471L + (y + b + 19) * 19211L + (z + c + 17) * 92801L;
                    if (md > 1 && noise(k + 71321) < .22 + .14 * (md - 2)) continue;
                    if (graph.indexAt(x + a, y + b, z + c) >= 0 || graph.leafIndexAt(x + a, y + b, z + c) >= 0) continue;
                    if (!free(x + a, y + b, z + c) || space.foreignBranchDistance(x + a, y + b, z + c) == 0) continue;
                    graph.leafCandidate(x + a, y + b, z + c);
                }
            }
            graph.finishFoliage();
            return;
        }

        if (species == TreeSpecies.SPRUCE && age >= 3 && top >= 0) {
            int tx = graph.x(top), ty = graph.y(top), tz = graph.z(top);
            int spire = type == TreeEcotype.KRUMMHOLZ ? 1 : (height >= 26 ? 3 : 2);
            for (int dy = 1; dy <= spire; dy++) {
                if (free(tx, ty + dy, tz) && space.foreignBranchDistance(tx, ty + dy, tz) > 0)
                    graph.leafCandidate(tx, ty + dy, tz);
            }
            for (int d = 2; d < 6; d++) {
                int nx = tx + TreeVoxelGraph.DX[d], nz = tz + TreeVoxelGraph.DZ[d];
                if (free(nx, ty, nz) && space.foreignBranchDistance(nx, ty, nz) > 0)
                    graph.leafCandidate(nx, ty, nz);
                if (spire >= 2 && free(nx, ty + 1, nz) && space.foreignBranchDistance(nx, ty + 1, nz) > 0
                        && noise((long) nx * 31L + nz * 17L + ty) > .22)
                    graph.leafCandidate(nx, ty + 1, nz);
            }
        }

        int actualMaxWoodY = 0;
        int forkTopIdx = 0;
        for (int i = 0; i < graph.size(); i++) {
            if (graph.kind(i) != Kind.ROOT) actualMaxWoodY = Math.max(actualMaxWoodY, graph.y(i));
            if (graph.kind(i) == Kind.TRUNK && graph.y(i) > graph.y(forkTopIdx)) forkTopIdx = i;
        }
        int forkX = graph.x(forkTopIdx), forkY = graph.y(forkTopIdx), forkZ = graph.z(forkTopIdx);

        boolean lowSkirtAllowed = dwarf() || species == TreeSpecies.AZALEA
                || (species == TreeSpecies.SPRUCE && site.competition() < 0.25);
        int adultMinLeafY = lowSkirtAllowed ? 1
                : Math.max(height >= 12 ? 4 : (height >= 8 ? 3 : 2), clear - (species == TreeSpecies.BIRCH ? 2 : 1));
        if (site.stand().interiority() >= 0.80 && height >= 18 && !lowSkirtAllowed) {
            adultMinLeafY = Math.max(5, adultMinLeafY);
        }
        int minLeafY = Math.min(adultMinLeafY, Math.max(actualMaxWoodY >= 3 ? 2 : 1, actualMaxWoodY - 1));
        int maxLeafY = Math.min(TreeVoxelGraph.MAX_Y,
                Math.max(height, actualMaxWoodY + 1) + (species == TreeSpecies.SPRUCE ? 3 : species.leafDepth() + 1));
        boolean tinySapling = !dwarf() && species != TreeSpecies.AZALEA
                && (age <= 5 || (age <= 12 && actualMaxWoodY <= 4) || (graph.radius(0) <= 1 && actualMaxWoodY <= 6));
        boolean youngSapling = !tinySapling && !dwarf() && species != TreeSpecies.AZALEA
                && (age <= 9 || (age <= 16 && actualMaxWoodY <= 6) || (graph.radius(0) <= 2 && actualMaxWoodY <= 8));
        // Individuals start spreading at different times. A single sprout keeps
        // its small rosette, and widening never changes the woody growth budget.
        boolean juvenile = (tinySapling || youngSapling) && actualMaxWoodY >= 2 && age > 1
                && (species == TreeSpecies.OAK || cherryCrown() || species == TreeSpecies.PINE);
        double spreadHeight = juvenile ? 2.4 + 3.6 * noise(0x5A91) - 2 * (crownHabit - 1) : 0;
        boolean scalloped = !tinySapling && !youngSapling && !dwarf()
                && (species == TreeSpecies.OAK || cherryCrown());

        for (int i = 0; i < graph.size(); i++) {
            if (graph.kind(i) == Kind.ROOT) continue;
            boolean tip = graph.connections(i) == 0 || (Integer.bitCount(graph.connections(i)) == 1 && i != 0);
            if (graph.kind(i) == Kind.TRUNK && i != top) continue;
            if (decurrentCrown && i == top && graph.connections(i) > 3 && age >= 12) continue;

            int rNode = graph.radius(i);
            boolean crownRoof = graph.kind(i) == Kind.BRANCH && graph.y(i) >= actualMaxWoodY - 2
                    && species != TreeSpecies.SPRUCE && species != TreeSpecies.PINE && species != TreeSpecies.POPLAR;

            // Keep an airy sunlit well right above the main cherry fork while clothing outer & top branches.
            if (cherryCrown() && !tip && graph.kind(i) == Kind.BRANCH
                    && Math.abs(graph.x(i) - forkX) <= 1 && Math.abs(graph.z(i) - forkZ) <= 1
                    && graph.y(i) < actualMaxWoodY - 1) continue;

            // Thick structural boughs (r >= 3) stay clean and readable underneath, only clothing r <= 2 shoots & tips!
            if (!crownRoof && i != top) {
                if (!tip && rNode >= 3) continue;
                if (tip && rNode > 4) continue;
                if (!tip && species == TreeSpecies.POPLAR && noise(24817 + i) > (rNode == 1 ? 0.65 : 0.30)) continue;
            }

            int x = graph.x(i), y = graph.y(i), z = graph.z(i), p = graph.parent(i);
            int dx = p < 0 ? 0 : Integer.signum(x - graph.x(p)), dz = p < 0 ? 0 : Integer.signum(z - graph.z(p));
            int r = tinySapling ? 1
                    : youngSapling ? Math.min(2, species.leafRadius())
                    : species.leafRadius();
            if (juvenile) r = actualMaxWoodY >= spreadHeight ? 2 : 1;
            // Keep the long sprays on the outer rim. Compact clusters below the crown
            // leave the scaffold visible without removing the leaves next to a twig.
            if (cherryCrown() && tip && (y <= forkY + 1 || actualMaxWoodY < 9
                    || noise(0xCA92 + i) > .46 * crownHabit)) r = Math.min(2, r);
            if (!tip && i != top) {
                r = (rNode >= 2 && !crownRoof && actualMaxWoodY >= 10) ? 1 : Math.min(2, r);
            }
            int depth = (tinySapling || youngSapling) ? 1 : Math.min(species.leafDepth(), r);
            boolean wideUmbrellaTip = tip && (species == TreeSpecies.ACACIA || species == TreeSpecies.CHERRY);
            int maxMd = (!tinySapling && !youngSapling && r >= 3 && wideUmbrellaTip) ? 4 : Math.min(3, r + 1);
            // Adjacent twigs share a local skirt. Leave the first shell intact so
            // lifting one patch cannot expose the wood or detach the tip.
            int underside = depth;
            if (scalloped) {
                double fullness = noise(0x51E7L + (x >> 2) * 73471L + (z >> 2) * 92801L);
                underside = (int) Math.floor((depth + 1) * fullness);
            }

            for (int a = -r; a <= r; a++) for (int c = -r; c <= r; c++) for (int b = -depth; b <= depth; b++) {
                int md = Math.abs(a) + Math.abs(b) + Math.abs(c);
                int ly = y + b;
                if (md == 0 || md > maxMd || ly < minLeafY || ly >= maxLeafY) continue;
                if (md > 1 && b < -underside) continue;
                if ((tinySapling || youngSapling) && (md > 2 || b < 0)) continue;
                if ((species == TreeSpecies.ACACIA || species == TreeSpecies.PINE) && b < 0) continue;
                if (cherryCrown() && md > 1) {
                    if (Math.abs((x + a) - forkX) <= 1 && Math.abs((z + c) - forkZ) <= 1) continue;
                    if (b < 0 && y <= forkY + 1) continue;
                }
                // Keep undersides of interior limbs clean; on SPRUCE only outer tips droop needles so layered conifer tiers stay distinct!
                if (b < 0 && !tip && (species == TreeSpecies.SPRUCE || (rNode >= 2 && species != TreeSpecies.BIRCH))) continue;
                if (b < -1 && !tip) continue;
                if (species == TreeSpecies.SPRUCE && b > 0 && i != top && (Math.abs(a) + Math.abs(c) > 1)) continue;

                double lat2 = ((a - .20 * dx) * (a - .20 * dx) + (c - .20 * dz) * (c - .20 * dz)) / ((r + .40) * (r + .40));
                double vert2 = (b >= 0)
                        ? (b * b) / ((depth + .50) * (depth + .50))
                        : (b * b) / ((depth + .20) * (depth + .20));
                if (!roofIsFlat() && age > 3 && lat2 + vert2 > 1.06) continue;
                if (roofIsFlat() && age > 3 && lat2 > 1.05) continue;

                double projection = (a * dx + c * dz) / (double) Math.max(1, r);
                if (species != TreeSpecies.SPRUCE && !tip && i != top && projection < -0.65) continue;
                if (species != TreeSpecies.SPRUCE && tip && projection < -0.80) continue;

                long lobeKey = (long) ((x + a + 32) >> 1) * 73471L + ((ly + 32) >> 1) * 19211L + ((z + c + 32) >> 1) * 92801L;
                long cellKey = (long) (x + a + 17) * 73471L + (ly + 19) * 19211L + (z + c + 17) * 92801L;
                double shell = Math.sqrt(lat2 + vert2);
                double lobeMod = 0.82 + 0.36 * noise(lobeKey + 71321);
                double hole = (species.porosity() * (0.78 + 0.38 * shell) + .08 * (md - 2) - .09 * projection) * lobeMod;
                if (tinySapling) hole += .24;
                else if (youngSapling) hole += .18;
                if (type == TreeEcotype.DRY) hole += .09;
                if (species == TreeSpecies.SPRUCE && b == 1 && a == 0 && c == 0) hole = 0;
                if (md > 1 && noise(cellKey + 71321) < hole) continue;

                // 100% solid clothing directly above r <= 2 twigs (zero bald wood elbows poking through!),
                // while keeping natural needle window gaps around spruce whorl rims.
                double nearHole = (species == TreeSpecies.SPRUCE)
                        ? ((b == 1 && a == 0 && c == 0) ? 0.0 : 0.14)
                        : (rNode <= 2 && species != TreeSpecies.POPLAR) ? 0.0
                        : species == TreeSpecies.POPLAR ? .18 : .06;
                if (md == 1 && nearHole > 0 && noise(cellKey + 4761) < nearHole && age >= 4) continue;

                int lx = x + a, lz = z + c;
                if (graph.indexAt(lx, ly, lz) >= 0 || graph.leafIndexAt(lx, ly, lz) >= 0) continue;
                if (!free(lx, ly, lz) || space.foreignBranchDistance(lx, ly, lz) == 0) continue;
                int sun = space.light(lx, ly, lz);
                if (species == TreeSpecies.CHERRY && md > 1) {
                    if (noise(cellKey + 0xCA11) > .08 + .92 * sun / 15.0) continue;
                } else if (sun + 2 < species.minBranchLight() && md > 1) continue;

                graph.leafCandidate(lx, ly, lz);
            }

            if (cherryCrown() && tip && graph.kind(i) == Kind.BRANCH && age >= 18 && y >= minLeafY + 2
                    && noise(0xCA21 + i) < .52 && Math.hypot(x - forkX, z - forkZ) >= 3) {
                int drop = noise(0xCA22 + i) < .28 ? 3 : 2;
                for (int q = 1; q <= drop && y - q >= minLeafY; q++) {
                    int wy = y - q;
                    if (graph.leafIndexAt(x, wy, z) >= 0) continue;
                    if (graph.indexAt(x, wy, z) >= 0 || !free(x, wy, z) || space.foreignBranchDistance(x, wy, z) == 0
                            || noise(0xCA23 + i * 3L + q) > light(x, wy, z) / 15.0) break;
                    graph.leafCandidate(x, wy, z);
                }
            }

            if (species == TreeSpecies.BIRCH && tip && age >= 10 && y - 2 >= minLeafY && noise(0xB18C + i) < 0.45) {
                int maxDrop = age >= 20 && noise(0xB19D + i) < 0.38 ? 3 : 2;
                for (int drop = 1; drop <= maxDrop; drop++) {
                    int wy = y - drop;
                    if (wy < minLeafY) break;
                    if (graph.indexAt(x, wy, z) < 0 && graph.leafIndexAt(x, wy, z) < 0
                            && free(x, wy, z) && space.foreignBranchDistance(x, wy, z) > 0) {
                        graph.leafCandidate(x, wy, z);
                    }
                }
            }
        }

        graph.finishFoliage();
        graph.hollowBuriedInteriorLeaves();
        graph.pruneIsolatedLeaves();
    }
}
