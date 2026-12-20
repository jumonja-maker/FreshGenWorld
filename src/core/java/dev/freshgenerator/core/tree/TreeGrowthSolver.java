package dev.freshgenerator.core.tree;

import dev.freshgenerator.core.GradientNoise;
import java.util.Arrays;
import java.util.Objects;
import static dev.freshgenerator.core.tree.TreeVoxelGraph.Kind;

/**
 * Deterministic development of one rooted individual, shared by worldgen decoration and live saplings.
 * A pulse extends shoots in the current environment, and secondary growth thickens the existing graph
 * via the Pipe Model plus heartwood and Mattheck root-collar flare. Leaves are a derived view built on demand.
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
    private final int height, clear, leaderHeight;
    private final double buttressHeight;
    private final boolean decurrentCrown;
    private final int[] leaders = new int[TreeVoxelGraph.MAX_Y + 1];
    private double stemX, stemZ;
    private int age, top, level, maxRealizedHeight;
    private int[] remap = new int[64];
    private boolean dirty = true, stiltRootsGrown, groundRootsGrown, buttressRootsGrown, stalled, crownDivided, leaderBent;
    private TreeSiteForces.RootRay[] cachedRootRays;
    // One record per active shoot, never one per voxel. Reused through all pulses.
    private final Bud[] buds = new Bud[384];
    private int budCount;

    private static final class Bud {
        int origin, tip, steps, length, order;
        final double angle, rise, curve;
        final boolean crownLeader;
        boolean stopped;
        Bud(int origin, int length, int order, double angle, double rise, double curve, boolean crownLeader) {
            this.origin = this.tip = origin;
            this.length = length;
            this.order = order;
            this.angle = angle;
            this.rise = rise;
            this.curve = curve;
            this.crownLeader = crownLeader;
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
        // A shared site index describes the stand, not an identical leader length for every stem.
        // Keep the old centre of the distribution and the species ceiling, including on rich sites.
        double heightSpread = switch (species) {
            case JUNGLE -> 0.82 + 0.28 * noise(0x71A2);
            case BIRCH -> 0.79 + 0.31 * noise(0x71A2);
            case POPLAR -> 0.83 + 0.26 * noise(0x71A2);
            default -> 0.85 + 0.22 * noise(0x71A2);
        };
        int rawHeight = capacity >= 10 ? (int) Math.round(capacity * heightSpread) : capacity;
        boolean slender = species == TreeSpecies.BIRCH || species == TreeSpecies.POPLAR;
        int leaderFloor = slender ? (int) Math.ceil(.80 * (capacity - 1)) : 0;
        rawHeight = Math.max(rawHeight, leaderFloor + 1);
        height = Math.clamp(rawHeight, Math.min(2, capacity), Math.min(TreeVoxelGraph.MAX_Y - 3, species.maxHeight()));
        // Prop roots rise up to five blocks. Large tropical trees also need a
        // substantial buttress. On other broad trunks retain the natural collar
        // and the first bearing section for the heart, nests and side attachments.
        buttressHeight = switch (species) {
            case JUNGLE -> Math.clamp(.18 * height, 2.0, 6.0);
            case MANGROVE -> 5;
            case DARK_OAK, PALE_OAK, OAK, CHERRY, BIRCH -> 2;
            default -> 0;
        };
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
            // Leave 4-6m of vertical dome headroom above leaderHeight so emergent jungle umbrellas undulate instead of flattening into a table.
            trunkFraction = Math.min(trunkFraction, 0.74);
        }
        if (decurrentCrown && species != TreeSpecies.PINE) {
            if (species == TreeSpecies.JUNGLE) {
                trunkFraction = Math.min(0.66, 0.50 + 0.16 * c + 0.04 * mat);
            } else if (openBroad && species != TreeSpecies.MANGROVE) {
                // Open, wetland, and riparian broadleaves fork lower into sprawling multi-dome crowns.
                trunkFraction = Math.clamp(trunkFraction - 0.12 + 0.22 * c, 0.38, 0.56);
            } else {
                // Crowded stands delay sympodial division so the clear bole rises higher before forking.
                trunkFraction = Math.min(0.76, trunkFraction + 0.18 * c + 0.04 * mat);
            }
        }
        if (species == TreeSpecies.CHERRY && decurrentCrown) {
            // Open-grown trees divide low. Forest trees first lift the fork toward the canopy.
            double shelter = site.stand().interiority() * site.stand().disturbanceShield();
            trunkFraction = Math.clamp(.31 + .18 * shelter + .24 * c + .14 * (noise(0xCA30) - .5), .28, .68);
        }
        int pad = roofIsFlat() ? 0
                : height < 7 || species == TreeSpecies.BIRCH || species == TreeSpecies.POPLAR || species == TreeSpecies.MANGROVE ? 1
                : Math.min(2, species.leafDepth());
        int rawLeader = (int) Math.round((height - 1) * (dwarf ? .70 : trunkFraction));
        if (decurrentCrown && c > 0.55) {
            rawLeader = Math.max(rawLeader, Math.min(height - 2, (int) Math.ceil(0.72 * capacity)));
        }
        if (slender) {
            // Preserve a continuous central leader even on the short tail of a stand.
            rawLeader = Math.max(rawLeader, leaderFloor);
        }
        leaderHeight = Math.max(1, Math.min(height - 1 - (species == TreeSpecies.BIRCH || species == TreeSpecies.POPLAR ? 0 : pad), rawLeader));

        // Plastic Crown Base Height (H_cb, Pretzsch 2009): driven by stand density, stand maturity and shade tolerance.
        double shadeRelief = 1.0 - 0.45 * species.shadeTolerance();
        double crowdEff = Math.clamp(c * (0.95 + 0.30 * shadeRelief) + 0.20 * mat * shadeRelief, 0.0, 1.0);
        double clearFrac = dwarf ? 0.14
                : species.openClearFraction() + (species.closedClearFraction() - species.openClearFraction()) * crowdEff;
        if (c < 0.25 && !dwarf) {
            clearFrac = Math.min(clearFrac, species.openClearFraction());
        }
        if ((type == TreeEcotype.WETLAND || type == TreeEcotype.RIPARIAN) && c < 0.48 && !dwarf) {
            clearFrac = Math.min(clearFrac, species.openClearFraction() + 0.08);
        }
        if (!dwarf && species == TreeSpecies.BIRCH) clearFrac += .10 * (noise(0xB17C) - .60);
        int minClear = dwarf || species == TreeSpecies.AZALEA
                || (species == TreeSpecies.SPRUCE && c < 0.25) ? 1
                : (c < 0.25 && height <= 12) ? 3
                : height >= 20 ? 7
                : height >= 14 ? 5
                : height >= 10 ? 4
                : height >= 8 ? 3 : 2;
        int maxClear = Math.max(1, leaderHeight - (decurrentCrown && leaderHeight >= 4 ? 1 : 0));
        clear = Math.clamp((int) Math.round(height * clearFrac), Math.min(minClear, maxClear), maxClear);
        Arrays.fill(leaders, -1);
    }

    public int age() { return age; }

    // Sample the fast extension phase more often. Keep the final 36-pulse tree and the soil clock.
    private static final int[] STAGE_PULSES = {1, 3, 5, 7, 9, 11, 13, 15, 17, 19, 21, 24, 27, 31, MAX_AGE};

    public static int pulsesForStage(int stage) {
        if (stage < 1 || stage > 15) throw new IllegalArgumentException("Soil stage must be 1..15");
        return STAGE_PULSES[stage - 1];
    }

    public TreeVoxelGraph growToStage(int stage) { return growTo(pulsesForStage(stage)); }

    /** A half step uses a real intermediate shoot graph. Its position depends only on the
     * individual and species, so shade, chunk reloads and weather cannot move it mid-step. */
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

    public TreeVoxelGraph graph() {
        if (dirty) { leaves(); dirty = false; }
        return graph;
    }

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

        // Reserve final pulses for radial thickening and tertiary twig furcation after leader reaches ceiling.
        int desired = age == 2 ? Math.min(1, leaderHeight)
                : Math.min(leaderHeight, (int) Math.ceil((age - 1) * leaderHeight / 26.0));
        while (!stalled && level < desired) advanceLeader();
        if (!crownDivided && level >= leaderHeight && top >= 0) {
            if (decurrentCrown) {
                crownDivided = true;
                divideDecurrentCrown(level, top);
            } else if (species == TreeSpecies.JUNGLE && height >= 22) {
                crownDivided = true;
                divideEmergentCanopy(level, top);
            }
        }
        // Stilt arches are primary load-bearing structures on mangroves.
        if (!stiltRootsGrown && type == TreeEcotype.STILT && level >= Math.min(site.stiltLaunch() + 1, leaderHeight)) {
            stiltRootsGrown = true;
            growRoots(false, true, 6);
        }
        // Understory shrubs sprout 2-3 short woody forks near the ground so bushes have solid organic cores.
        if (type == TreeEcotype.UNDERSTORY && age == 3 && budCount == 0 && top >= 0) {
            int n = 2 + (int) (2 * noise(0xB054));
            double baseA = TAU * noise(0xB055);
            for (int j = 0; j < n; j++) {
                double a = baseA + j * TAU / n + 0.4 * (noise(0xB060 + j) - 0.5);
                addBud(leaders[Math.min(level, 1)], 1 + (int) (2 * noise(0xB070 + j)), 1, a, 0.45, 0, false);
            }
        }
        int n = budCount;
        for (int b = 0; b < n; b++) if (!buds[b].stopped && buds[b].steps < buds[b].length) advanceShoot(b);
        if (site.competition() > .55 && (age & 3) == 0) prune();
        int realizedH = updateRealizedHeight();
        double heartwood = basalHeartwood(realizedH);
        int maxTrunkR = species == TreeSpecies.AZALEA ? 5
                : (Math.min(height, Math.max(level, 1)) <= 7 && (type == TreeEcotype.UNDERSTORY
                        || site.stand().stratum() == dev.freshgenerator.core.ForestStandModel.CanopyStratum.UNDERSTORY)) ? 4 : 8;
        graph.thicken(species.alpha(), site.exposure(), heartwood, realizedH, height, maxTrunkR, buttressHeight);
        if (type != TreeEcotype.STILT) {
            TreeSiteForces.RootRay[] rays = rootRays();
            if (rays.length > 0) {
                boolean addedAny = false;
                if (!groundRootsGrown && hasGroundRays(rays)) {
                    boolean steep = site.slope() >= 0.38;
                    if (steep
                            ? (age >= 12 && level >= Math.min(6, leaderHeight) && graph.radius(0) >= 3)
                            : (age >= 16 && level >= Math.min(8, leaderHeight) && graph.radius(0) >= 4)) {
                        groundRootsGrown = true;
                        growRoots(true, false, steep ? 3 : 6);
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
                    graph.thicken(species.alpha(), site.exposure(), heartwood, realizedH, height, maxTrunkR, buttressHeight);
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
        double mature = Math.clamp((age - 10) / 12.0, 0, 1) * Math.clamp((level - 2.0) / 5.0, 0.0, 1.0);
        if (mature <= 0) return 0;
        double c = site.site().cohort();
        double m = site.stand().maturity();
        // Continuous allometric DBH scaling across all 12 species based on realized trunk/crown height.
        double hNorm = Math.clamp((realizedH - 7.0) / 24.0, 0.0, 1.0);
        double openBoost = type == TreeEcotype.OPEN_GROWN ? 0.55 : 0.0;
        double base = switch (species) {
            case PALE_OAK -> 3.6 + 2.4 * hNorm + 0.80 * c + 0.65 * m;
            case DARK_OAK -> 2.6 + 3.2 * hNorm + 0.85 * c + 0.80 * m;
            case OAK -> 1.8 + 3.4 * hNorm + 0.80 * c + 0.65 * m + openBoost;
            case JUNGLE -> (type == TreeEcotype.EMERGENT ? 3.2 : 1.6) + 3.4 * hNorm + 0.85 * c + 0.55 * m;
            case SPRUCE -> 1.5 + 3.6 * hNorm + 0.80 * c + 0.65 * m;
            case PINE -> 1.6 + 3.3 * hNorm + 0.75 * c + 0.65 * m;
            case BIRCH -> 0.2 + 1.55 * hNorm + 0.35 * c + 0.30 * m;
            case POPLAR -> 0.5 + 2.10 * hNorm + 0.45 * c + 0.35 * m;
            case CHERRY -> 1.6 + 2.2 * hNorm + 0.65 * c + 0.45 * m + openBoost;
            case ACACIA -> 1.2 + 2.0 * hNorm + 0.55 * c + 0.35 * m;
            case MANGROVE -> 1.4 + 2.3 * hNorm + 0.60 * c + 0.40 * m;
            case AZALEA -> 0.5 + 1.0 * hNorm + 0.30 * c;
        };
        return base * mature;
    }

    /**
     * Advances the primary trunk axis one meter upward while enforcing biomechanical smoothness:
     * - Orthotropic species (SPRUCE, PINE, POPLAR, BIRCH, JUNGLE) stay straight and never emit
     *   double-column Π-gate slope offsets; underground slope tension roots anchor them cleanly.
     * - Heavy broadleaves on truly steep hillsides (slope >= 0.58) form a single flush basal sweep at y = 1
     *   with grounded support directly below, then straighten vertically above.
     * - A woody leader can turn once, at the rooted collar or near a crown fork.
     *   Wind shapes the shoots instead of translating the trunk one block at a time.
     */
    private void advanceLeader() {
        int h = level + 1;
        double u = (h - 1.0) / Math.max(1, leaderHeight);
        int curX = graph.x(top), curZ = graph.z(top);
        int tx = curX, tz = curZ;

        boolean straightOrthotropic = species == TreeSpecies.SPRUCE || species == TreeSpecies.POPLAR
                || species == TreeSpecies.PINE || species == TreeSpecies.JUNGLE || species == TreeSpecies.BIRCH;
        boolean crookedSpecies = species == TreeSpecies.ACACIA || species == TreeSpecies.CHERRY
                || species == TreeSpecies.AZALEA;
        boolean steepSlope = !straightOrthotropic && species != TreeSpecies.PALE_OAK
                && species != TreeSpecies.MANGROVE && site.slope() >= 0.58;

        if (steepSlope && h == 1) {
            // Geotropic pistol-butt sweep downslope flush at y=1 (no tall twin-column gap).
            stemX += 0.62 * site.downX();
            stemZ += 0.62 * site.downZ();
            int nx = (int) Math.round(stemX), nz = (int) Math.round(stemZ);
            if (nx != curX || nz != curZ) {
                tx = curX + Integer.signum(nx - curX);
                tz = curZ + Integer.signum(nz - curZ);
                if (tx != curX && tz != curZ) {
                    if (Math.abs(site.downX()) >= Math.abs(site.downZ())) tz = curZ; else tx = curX;
                }
            }
        } else if (!leaderBent && crookedSpecies && h >= Math.max(2, clear - 1)) {
            double heading = TAU * noise(7);
            double lean = species == TreeSpecies.ACACIA ? .26 : species == TreeSpecies.CHERRY ? .12 : .06;
            stemX += site.stemX(u) * 0.45 + lean * Math.cos(heading);
            stemZ += site.stemZ(u) * 0.45 + lean * Math.sin(heading);
            int nx = (int) Math.round(stemX), nz = (int) Math.round(stemZ);
            if (nx != curX || nz != curZ) {
                if (Math.abs(stemX - curX) >= Math.abs(stemZ - curZ)) tx += Integer.signum(nx - curX);
                else tz += Integer.signum(nz - curZ);
            }
        } else if (!leaderBent && !straightOrthotropic && h > clear && !(species == TreeSpecies.PALE_OAK && h <= 4)) {
            // Subtle phototropic crown drift ONLY inside the leafy crown above clear, never on the bare bole.
            double drift = 0.22;
            stemX += drift * site.stemX(u);
            stemZ += drift * site.stemZ(u);
            int nx = (int) Math.round(stemX), nz = (int) Math.round(stemZ);
            if (Math.abs(nx - curX) + Math.abs(nz - curZ) == 1) {
                tx = nx;
                tz = nz;
            }
        }

        int beforeTop = top;
        int i = traceLeaderStep(top, tx, h, tz);
        if (graph.y(i) != h) { stalled = true; return; }
        boolean shifted = graph.x(i) != curX || graph.z(i) != curZ;
        if (shifted) {
            leaderBent = true;
            stemX = graph.x(i);
            stemZ = graph.z(i);
        }
        // Solid collar wedge under a steep-slope pistol-butt shift so the base never looks like a floating Z-step.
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
        // Any non-slope trunk deflection above y>=2 emits a balancing lateral branch at the bend so it reads as a fork.
        if (shifted && h >= clear && !dwarf() && beforeTop >= 0 && !cherryCrown()) {
            double counterAngle = Math.atan2(-(tz - curZ), -(tx - curX)) + 0.5 * (noise(h * 29L) - 0.5);
            int counterLen = Math.clamp((int) Math.round(2.5 + 0.10 * height), 2, 5);
            addBud(beforeTop, counterLen, 1, counterAngle, 0.55 + 0.25 * noise(h * 31L), 0.15, false);
        }
        level = h;
        top = i;
        leaders[h] = i;
        if (h >= clear) flushBuds(h, i);
    }

    /** Steps a vertical leader cleanly upward (preferring vertical before any single lateral step). */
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

    /**
     * Decurrent sympodial crown division (Quercus, Prunus, Acacia, Mangrove, old Pinus, open Jungle):
     * terminates the single vertical pole at leaderHeight and splits it into
     * 3-5 major ascending scaffold limbs that carry the upper multi-dome canopy up to the full height ceiling.
     */
    private void divideDecurrentCrown(int h, int apex) {
        if (cherryCrown()) {
            divideCherryCrown(h, apex);
            return;
        }
        int remaining = Math.max(2, height - 1 - h);
        int limbs = species == TreeSpecies.ACACIA ? 3 + (int) (2 * noise(0xC001))
                : species == TreeSpecies.PINE ? 4 + (int) (2 * noise(0xC002))
                : species == TreeSpecies.JUNGLE ? 4 + (int) (2 * noise(0xC005))
                : height >= 20 ? 4 + (int) (2 * noise(0xC003))
                : 3 + (int) (2 * noise(0xC004));
        double baseAngle = TAU * noise(0xC010);
        int x = graph.x(apex), z = graph.z(apex);
        double lx = (light(x + 1, h, z) - light(x - 1, h, z)) / 15.0;
        double lz = (light(x, h, z + 1) - light(x, h, z - 1)) / 15.0;
        boolean wideSite = type == TreeEcotype.OPEN_GROWN || type == TreeEcotype.WETLAND
                || type == TreeEcotype.RIPARIAN;
        double spreadFactor = (1.08 - 0.34 * site.competition()) * (wideSite ? 1.22 : 1.0);

        for (int j = 0; j < limbs; j++) {
            double a = baseAngle + j * TAU / limbs + 0.42 * (noise(0xC020 + j) - 0.5);
            double vx = Math.cos(a), vz = Math.sin(a);
            double vigor = site.branchVigor(vx, vz);
            if (vigor < 0.7 && limbs > 3 && noise(0xC040 + j) > vigor) continue;
            a = Math.atan2(vz + 0.45 * lz, vx + 0.45 * lx);
            // Major scaffold limbs sweep both outward AND upward to form broad asymmetric sub-domes.
            double reachScale = switch (species) {
                case ACACIA -> .98;
                case DARK_OAK -> .91;
                case PALE_OAK -> .72;
                default -> .84;
            };
            int reach = Math.clamp((int) Math.round((remaining * reachScale + 1.8)
                    * spreadFactor * (0.80 + 0.38 * noise(0xC060 + j))), 3, 12);
            double targetClimb = remaining * (0.84 + 0.24 * noise(0xC080 + j));
            double rise = species == TreeSpecies.PINE
                    ? Math.clamp(targetClimb / Math.max(2.0, reach), 0.30, 0.82)
                    : species == TreeSpecies.ACACIA
                    ? Math.clamp(targetClimb / Math.max(2.0, reach), 0.40, 0.86)
                    : Math.clamp(targetClimb / Math.max(2.0, reach), 0.68, 1.35);
            double curve = (noise(0xC0A0 + j) - 0.5) * 0.48;
            addBud(apex, reach, 1, a, rise, curve, true);
        }
    }

    private boolean cherryCrown() {
        return species == TreeSpecies.CHERRY && decurrentCrown;
    }

    /** The side of a small gap can be several blocks from the fork. Look ahead along each
     * scaffold, keeping wind, slope and the light at the branch tips as independent signals. */
    private double cherryExposure(int origin, double angle, int lift) {
        double dx = Math.cos(angle), dz = Math.sin(angle);
        int x = graph.x(origin), z = graph.z(origin), y = graph.y(origin);
        int inner = light(x + (int) Math.round(3 * dx), y + lift / 2, z + (int) Math.round(3 * dz));
        int outer = light(x + (int) Math.round(5 * dx), y + lift, z + (int) Math.round(5 * dz));
        return (inner + outer) / 30.0;
    }

    private void divideCherryCrown(int h, int apex) {
        int room = Math.max(1, height - 1 - h);
        int arms = noise(0xCA31) < .42 ? 4 : 3;
        double axis = TAU * noise(0xCA32);
        // Siblings share a habit from spreading to upright, with a different reach for each arm.
        double width = (3.4 + .38 * room + 1.5 * noise(0xCA33)) * (1.06 - .39 * site.competition());
        for (int j = 0; j < arms; j++) {
            double a = axis + TAU * j / arms + .34 * (noise(0xCA41 + j) - .5);
            double sun = cherryExposure(apex, a, room);
            double pull = site.branchVigor(Math.cos(a), Math.sin(a));
            double scale = Math.clamp(pull, .60, 1.18) * (.56 + .44 * sun);
            int reach = Math.clamp((int) Math.round(width * scale * (.82 + .31 * noise(0xCA51 + j))), 2, 7);
            double lift = room * (j == 0 ? .98 : .62 + .34 * noise(0xCA61 + j));
            addBud(apex, reach, 1, a, lift / reach, .50 * (noise(0xCA71 + j) - .5), true);
        }
    }

    /** Multi-tier rainforest umbrella for tall emergent jungle giants so they spread wide above the main canopy. */
    private void divideEmergentCanopy(int h, int apex) {
        int limbs = 4 + (int) (3 * noise(0xE001));
        double baseAngle = TAU * noise(0xE010);
        int x = graph.x(apex), z = graph.z(apex);
        double lx = (light(x + 1, h, z) - light(x - 1, h, z)) / 15.0;
        double lz = (light(x, h, z + 1) - light(x, h, z - 1)) / 15.0;
        int remaining = Math.max(3, height - 1 - h);
        for (int j = 0; j < limbs; j++) {
            double a = baseAngle + j * TAU / limbs + 0.38 * (noise(0xE020 + j) - 0.5);
            double vx = Math.cos(a), vz = Math.sin(a);
            a = Math.atan2(vz + 0.35 * lz, vx + 0.35 * lx);
            int reach = Math.clamp((int) Math.round((5.5 + 0.14 * height) * (0.78 + 0.38 * noise(0xE040 + j))), 5, 11);
            double rise = Math.clamp((remaining * (0.55 + 0.40 * noise(0xE060 + j))) / Math.max(3.0, reach), 0.26, 0.78);
            addBud(apex, reach, 1, a, rise, (noise(0xE080 + j) - 0.5) * 0.40, true);
        }
        // Second lower umbrella tier 3-4m below apex gives tall jungle emergents unmistakable layered rainforest depth.
        int subY = Math.max(clear + 2, h - 4);
        int subAnchor = leaders[subY];
        if (subAnchor >= 0 && subY < h - 1) {
            int subLimbs = 3 + (int) (2 * noise(0xE0A0));
            for (int j = 0; j < subLimbs; j++) {
                double a = baseAngle + (j + 0.5) * TAU / subLimbs + 0.32 * (noise(0xE0C0 + j) - 0.5);
                int reach = Math.clamp((int) Math.round((4.5 + 0.10 * height) * (0.80 + 0.32 * noise(0xE0E0 + j))), 4, 9);
                addBud(subAnchor, reach, 1, a, 0.24 + 0.24 * noise(0xE100 + j), (noise(0xE120 + j) - 0.5) * 0.36, false);
            }
        }
    }

    private void flushBuds(int h, int p) {
        if (space.light(graph.x(p), h, graph.z(p)) < species.minBranchLight()) return;
        // Decurrent species and tall emergent jungles launch their main head at h == leaderHeight.
        if ((decurrentCrown || (species == TreeSpecies.JUNGLE && height >= 22)) && h == leaderHeight) return;
        if (cherryCrown()) {
            // A staggered lateral below the fork, not a second broad whorl at the same level.
            if (h != clear || leaderHeight - h < 2) return;
            double a = TAU * noise(0xCA32) + GOLDEN_ANGLE;
            double light = cherryExposure(p, a, 2);
            if (light > noise(0xCA34)) {
                int len = Math.clamp((int) Math.round((3.5 + .12 * height) * light
                        * site.branchVigor(Math.cos(a), Math.sin(a))), 2, 6);
                addBud(p, len, 1, a, .50 + .28 * noise(0xCA35), .21, false);
            }
            return;
        }
        boolean whorl = species.whorlSize() > 0;
        int spacing = switch (species) {
            case SPRUCE -> height >= 26 ? 3 : 2;
            case PINE -> 2;
            case POPLAR -> height >= 22 ? 3 : 2;
            case BIRCH -> height >= 22 ? 3 : 2;
            case OAK, DARK_OAK, PALE_OAK, JUNGLE, MANGROVE -> height >= 20 ? 3 : 2;
            case CHERRY, ACACIA -> 2;
            case AZALEA -> 1;
        };
        if (dwarf()) spacing = 1;
        if ((h - clear) % spacing != 0 && h != leaderHeight) return;

        int count = whorl ? species.whorlSize()
                : (decurrentCrown && h == clear) ? 2 + (noise(h * 13L) > 0.40 ? 1 : 0)
                : species == TreeSpecies.BIRCH ? (h == leaderHeight ? 2 : (noise(h * 19L) < 0.55 ? 2 : 1))
                : species == TreeSpecies.POPLAR ? (h == leaderHeight ? 2 : 1)
                : h == leaderHeight ? 2 : 1;
        if (h == clear && dwarf()) count = 3;

        double t = (h - clear) / (double) Math.max(1, leaderHeight - clear);
        double span = switch (species) {
            case OAK -> 3.6 + .16 * height;
            case DARK_OAK, PALE_OAK -> 4.2 + .17 * height;
            case BIRCH -> 2.4 + .115 * height;
            case POPLAR -> 2.0 + .080 * height;
            case SPRUCE -> (site.site().snowMargin() < 20 ? 1.5 : 2.15) + .12 * height;
            case PINE -> 3.2 + .13 * height;
            case JUNGLE -> 3.5 + .18 * height;
            case ACACIA -> 4.5 + .16 * height;
            case CHERRY -> 4.2 + .15 * height;
            case MANGROVE -> 3.0 + .14 * height;
            case AZALEA -> 2.1 + .12 * height;
        };
        span *= (1.06 - .38 * site.competition()) * (species == TreeSpecies.SPRUCE ? (1.0 - .80 * t)
                : species == TreeSpecies.POPLAR ? (.66 + .34 * Math.sin(t * Math.PI))
                : species == TreeSpecies.BIRCH ? (.72 + .32 * Math.sin(t * Math.PI))
                : species == TreeSpecies.ACACIA ? (.78 + .26 * t)
                : .96 - .32 * t);
        if (dwarf()) span = Math.min(3.6, span);
        if (type == TreeEcotype.DRY && species == TreeSpecies.OAK) span *= .74;

        for (int j = 0; j < count; j++) {
            int k = h * 17 + j;
            double a = TAU * noise(23) + h * GOLDEN_ANGLE + j * TAU / count + .42 * (noise(k + 91) - .5);
            double vx = Math.cos(a), vz = Math.sin(a), vigor = site.branchVigor(vx, vz);
            if (vigor < .9 && noise(k + 216) > vigor) continue;
            int x = graph.x(p), z = graph.z(p);
            double lx = (light(x + 1, h, z) - light(x - 1, h, z)) / 15.0;
            double lz = (light(x, h, z + 1) - light(x, h, z - 1)) / 15.0;
            // Exposed crowns stream downwind. Retain the species' whorl spacing,
            // individual shoot angles and the light response on both sides.
            double sweep = type == TreeEcotype.FLAGGED || type == TreeEcotype.KRUMMHOLZ
                    ? (.20 + .22 * t) * site.exposure() : 0;
            a = Math.atan2(vz + .55 * lz + sweep * site.windZ(), vx + .55 * lx + sweep * site.windX());
            int len = Math.clamp((int) Math.round(span * vigor * (.80 + .34 * noise(k + 206))), 1, 11);
            double angle = Math.toRadians(species.minAngleDegrees() + noise(k + 208)
                    * (species.maxAngleDegrees() - species.minAngleDegrees()));
            double rise = Math.clamp(1.0 / Math.tan(angle), 0.18, 1.35);
            addBud(p, len, 1, a, rise, (noise(k + 296) - .5) * (whorl ? .16 : .48), false);
        }
    }

    private void addBud(int p, int len, int order, double a, double rise, double curve, boolean crownLeader) {
        if (budCount < buds.length) buds[budCount++] = new Bud(p, len, order, a, rise, curve, crownLeader);
    }

    private int light(int x, int y, int z) { return TreeVoxelGraph.contains(x, y, z) ? space.light(x, y, z) : 0; }

    private void advanceShoot(int id) {
        Bud b = buds[id];
        int step = b.steps + 1;
        double t = step / (double) b.length;
        double a = b.angle + b.curve * t;
        int x = graph.x(b.origin) + (int) Math.round(Math.cos(a) * step);
        int z = graph.z(b.origin) + (int) Math.round(Math.sin(a) * step);
        double rise = b.rise * step;
        if (species == TreeSpecies.SPRUCE) {
            rise = -.16 * step + (b.length >= 4 && t > .80 ? .45 : 0);
        } else if (species == TreeSpecies.BIRCH) {
            // Order-1 birch limbs ascend cleanly without 90-degree flat hooks; gentle arch only on outer tips.
            rise = b.order == 1 ? b.rise * step * (1.0 - 0.16 * t * t) : b.rise * step - 0.85 * t * t;
        } else if (cherryCrown()) {
            // Main arms climb steeply, then flatten. Their lateral sprays turn down at the rim.
            rise = b.crownLeader ? rise * (1.80 - .80 * t)
                    : rise * (1.38 - .38 * t) - (.54 + .92 * noise(0xCA91 + id)) * t * t * t;
        } else if (species == TreeSpecies.CHERRY) {
            rise = b.rise * step - 0.75 * Math.pow(t, 2.4);
        } else if (species == TreeSpecies.ACACIA) {
            rise = b.rise * step * (1.0 - .44 * t);
        } else if (species == TreeSpecies.PINE) {
            rise = b.rise * step * (1.0 - .48 * t);
        }

        if (!roofIsFlat() && rise >= 0 && height >= 5 && !b.crownLeader) {
            double edge = Math.hypot(x - stemX, z - stemZ);
            double room = height - 1 - graph.y(b.origin) - species.leafDepth()
                    - .18 * edge - .75 * noise(0x53c7L + id);
            rise = room > 0 ? room * -Math.expm1(-rise / room) : Math.max(-1.8, room) * t;
        } else if (b.crownLeader && !roofIsFlat() && rise >= 0 && !cherryCrown()) {
            // Decurrent scaffold limbs arch smoothly into a rounded multi-dome canopy reaching full realized height.
            double room = Math.max(1.0, height - 1 - graph.y(b.origin));
            rise = room * -Math.expm1(-1.85 * rise / Math.max(1.2, room));
        }

        int y = Math.clamp(graph.y(b.origin) + (int) Math.round(rise), 1, height - 1);
        int i = traceRay(b.tip, x, y, z, Kind.BRANCH, b.steps == 0);
        if (i == b.tip) { b.stopped = true; return; }
        b.tip = i;
        b.steps = step;
        if (graph.x(i) != x || graph.y(i) != y || graph.z(i) != z) b.stopped = true;

        // Secondary and tertiary branching inside the canopy creates rich 3D crown architecture.
        if (b.order == 1 && b.length >= 3 && (step == (b.length + 1) / 2 || (b.length >= 6 && step == b.length - 2))) {
            double sign = noise(578 + id) > .5 ? 1 : -1;
            if (cherryCrown()) {
                // Split the fans near mid-arm; the outer fork carries a single shorter spray.
                boolean outer = step > (b.length + 1) / 2;
                int count = b.crownLeader && !outer ? 2 : 1;
                for (int j = 0; j < count; j++) {
                    int key = 31 * id + step * 2 + j;
                    double side = j == 0 ? sign : -sign;
                    int len = outer ? 2 : Math.clamp((int) Math.round(b.length * (.38 + .19 * noise(0xCB10 + key))), 2, 4);
                    double sub = a + side * (.66 + .46 * noise(0xCC30 + key));
                    double rise2 = outer ? .14 : .40 + .46 * noise(0xCE40 + key);
                    addBud(i, len, 2, sub, rise2, side * .24, false);
                }
                return;
            }
            int forks = (b.crownLeader || species.apicalDominance() < .68 || species == TreeSpecies.JUNGLE) ? 2 : 1;
            for (int j = 0; j < forks; j++) {
                int subLen = Math.clamp((int) Math.round(b.length * (.40 + .20 * noise(id + 48 + j))), 2, 5);
                double subAngle = a + sign * (j == 0 ? 1 : -1) * (.62 + .36 * noise(id + step + j));
                double subRise = species == TreeSpecies.SPRUCE ? -0.10
                        : species == TreeSpecies.ACACIA ? 0.15 + 0.18 * noise(id + 129 + j)
                        : 0.34 + 0.42 * noise(id + 129 + j);
                addBud(i, subLen, 2, subAngle, subRise, .14 * sign, false);
            }
        } else if (b.order == 2 && b.length >= 4 && step == b.length - 1 && height >= 16) {
            // Short foliated 3rd-order shoots on large mature/old-growth trees fill out deep upper domes.
            double sign = noise(911 + id) > .5 ? 1 : -1;
            addBud(i, 2, 3, a + sign * (.65 + .25 * noise(id + 17)), 0.30 + 0.25 * noise(id + 33), 0, false);
        }
    }

    /**
     * Smooth 3D Bresenham/DDA digital cambium tracer: interleaves horizontal and vertical steps
     * proportionally along the vector instead of clumping all horizontal moves into a naked L-pipe.
     */
    private int traceRay(int from, int tx, int ty, int tz, Kind kind, boolean firstOutOfTrunk) {
        int cur = from;
        int ox = graph.x(cur), oy = graph.y(cur), oz = graph.z(cur);
        int totX = Math.abs(tx - ox), totY = Math.abs(ty - oy), totZ = Math.abs(tz - oz);
        int total = totX + totY + totZ;
        if (total == 0) return cur;

        for (int n = 0; n < Math.min(12, total + 2); n++) {
            int x = graph.x(cur), y = graph.y(cur), z = graph.z(cur);
            int dx = tx - x, dy = ty - y, dz = tz - z;
            if ((dx | dy | dz) == 0) break;
            boolean exitTrunk = firstOutOfTrunk && n == 0 && graph.kind(cur) == Kind.TRUNK;
            int best = -1;
            double bestRatio = -1;
            for (int axis = 0; axis < 3; axis++) {
                int d = axis == 0 ? dy : axis == 1 ? dx : dz;
                if (d == 0) continue;
                int sx = x + (axis == 1 ? Integer.signum(d) : 0);
                int sy = y + (axis == 0 ? Integer.signum(d) : 0);
                int sz = z + (axis == 2 ? Integer.signum(d) : 0);
                // Lateral buds depart from the side of the leader; never block the living apical meristem above top.
                if (kind == Kind.BRANCH && ((exitTrunk && axis == 0 && (dx != 0 || dz != 0))
                        || (!decurrentCrown && sx == graph.x(top) && sz == graph.z(top) && sy > graph.y(top)))) continue;
                int orig = axis == 0 ? totY : axis == 1 ? totX : totZ;
                double ratio = orig == 0 ? 0.0 : Math.abs(d) / (double) orig;
                if (axis == 0 && !exitTrunk) ratio += 0.04; // Mild upward preference keeps steps tight and crisp.
                if (ratio > bestRatio && budSpace(sx, sy, sz)) {
                    bestRatio = ratio;
                    best = axis;
                }
            }
            if (best < 0) break;
            cur = graph.add(x + (best == 1 ? Integer.signum(dx) : 0),
                    y + (best == 0 ? Integer.signum(dy) : 0),
                    z + (best == 2 ? Integer.signum(dz) : 0), cur, kind, 0);
        }
        return cur;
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
        boolean ok = true;
        for (int s = 1; s <= r.reach() && ok; s++) {
            int tx = startX + (int) Math.round(s * dirX), tz = startZ + (int) Math.round(s * dirZ);
            int g = ground(tx, tz);
            if (!TreeVoxelGraph.contains(tx, g + 1, tz) || g < -9 || Math.abs(g - ground(x, z)) > 4) {
                ok = false;
                break;
            }
            double t = s / (double) r.reach();
            int ty;
            if (r.solidButtress() && r.startHeight() == 0) {
                // Strictly ground-hugging surface root: zero elevation above terrain.
                ty = g + 1;
            } else {
                double arch = type == TreeEcotype.STILT ? (1 - t * t) : (1 - t) * (1 - t);
                ty = g + 1 + (int) Math.round(launch * arch);
                if (r.solidButtress()) ty = Math.min(ty, Math.max(g + 1, launch));
            }
            while (x != tx || y != ty || z != tz) {
                if (ty > y) y++;
                else if (x != tx && Math.abs(tx - x) >= Math.abs(tz - z)) x += Integer.signum(tx - x);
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

        // Pre-validate solid buttress fill down to ground so non-mangrove roots NEVER leave hollow air gaps underneath!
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
        // Store the mature ray taper ceiling in rootRadii; TreeVoxelGraph Pass 2 clamps every solid root
        // dynamically to min(rootRadii[i], trunkCollarRadius - 1) so young roots stay slim and thicken smoothly with age.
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
        // Fill vertical support voxels beneath any elevated non-mangrove buttress or downhill step.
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

    private void leaves() {
        graph.beginFoliage();
        if (age == 1 && graph.size() == 1) {
            boolean up = free(0, 1, 0) && space.foreignBranchDistance(0, 1, 0) > 0;
            if (up) graph.leafCandidate(0, 1, 0);
            int start = (int) (4 * noise(948));
            int count = switch (species) {
                case BIRCH, POPLAR, PINE -> 1 + (int) (2 * noise(949));
                case SPRUCE, DARK_OAK, JUNGLE, AZALEA -> 2 + (int) (2 * noise(949));
                default -> 1 + (int) (3 * noise(949));
            };
            for (int j = 0; j < count; j++) {
                // Paired laterals on narrow shoots, a low whorl on spruce, a spreading fan on oak.
                int offset = switch (species) {
                    case BIRCH, POPLAR, PINE -> start ^ j;
                    default -> (start + j) % 4;
                };
                int d = 2 + offset, x = TreeVoxelGraph.DX[d], z = TreeVoxelGraph.DZ[d];
                int y = up && species != TreeSpecies.SPRUCE && species != TreeSpecies.AZALEA ? 1 : 0;
                if (free(x, y, z) && space.foreignBranchDistance(x, y, z) > 0) graph.leafCandidate(x, y, z);
            }
            graph.finishFoliage();
            return;
        }

        if (type == TreeEcotype.UNDERSTORY && graph.size() > 0) {
            // Solid lush understory dome: 100% fill at md==1 eliminates hollow rectangular doorways on bushes.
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

        // Conical needle spire at the apex of spruces so boreal/alpine trees end in a crisp pointed tip.
        if (species == TreeSpecies.SPRUCE && age >= 3 && top >= 0) {
            int tx = graph.x(top), ty = graph.y(top), tz = graph.z(top);
            int spire = type == TreeEcotype.KRUMMHOLZ || age < 9 ? 1 : (height >= 26 && age >= 20 ? 3 : 2);
            for (int dy = 1; dy <= spire; dy++) {
                if (free(tx, ty + dy, tz) && space.foreignBranchDistance(tx, ty + dy, tz) > 0)
                    graph.leafCandidate(tx, ty + dy, tz);
            }
            for (int d = 2; d < 6; d++) {
                int nx = tx + TreeVoxelGraph.DX[d], nz = tz + TreeVoxelGraph.DZ[d];
                if (free(nx, ty, nz) && space.foreignBranchDistance(nx, ty, nz) > 0)
                    graph.leafCandidate(nx, ty, nz);
                if (spire >= 2 && free(nx, ty + 1, nz) && space.foreignBranchDistance(nx, ty + 1, nz) > 0
                        && noise((long) nx * 31L + nz * 17L + ty) > .24)
                    graph.leafCandidate(nx, ty + 1, nz);
            }
        }

        // Hard foliage skirt floor guarantees comfortable walkable headroom under mature open and forest crowns,
        // while clamping to actualMaxWoodY - 1 so young saplings (gapSapling, age 3..9) never lose their leaves.
        int actualMaxWoodY = 0;
        for (int i = 0; i < graph.size(); i++) {
            if (graph.kind(i) != Kind.ROOT) actualMaxWoodY = Math.max(actualMaxWoodY, graph.y(i));
        }
        boolean lowSkirtAllowed = dwarf() || species == TreeSpecies.AZALEA
                || (species == TreeSpecies.SPRUCE && site.competition() < 0.25);
        int adultMinLeafY = lowSkirtAllowed ? 1
                : Math.max(height >= 12 ? 4 : (height >= 8 ? 3 : 2), clear - (species == TreeSpecies.BIRCH ? 2 : 1));
        // A juvenile keeps a short green section below its tip until lateral branches take over.
        // Lift it progressively, never leave those temporary sprays on the mature bole.
        int juvenileDepth = age < 24 ? Math.min(5, 1 + actualMaxWoodY / 4) : 1;
        int minLeafY = Math.min(adultMinLeafY, Math.max(actualMaxWoodY >= 3 ? 2 : 1, actualMaxWoodY - juvenileDepth));
        int maxLeafY = Math.min(TreeVoxelGraph.MAX_Y,
                Math.max(height, actualMaxWoodY + 1) + (species == TreeSpecies.SPRUCE ? 3 : species.leafDepth() + 1));
        boolean tinySapling = !dwarf() && (species != TreeSpecies.AZALEA || age <= 5)
                && (age <= 5 || (age <= 12 && actualMaxWoodY <= 4) || (graph.radius(0) <= 1 && actualMaxWoodY <= 6));
        boolean youngSapling = !tinySapling && !dwarf() && (species != TreeSpecies.AZALEA || age <= 9)
                && (age <= 9 || (age <= 16 && actualMaxWoodY <= 6) || (graph.radius(0) <= 2 && actualMaxWoodY <= 8));

        if (!dwarf() && age < 24 && top >= 0 && level <= clear + 3) {
            for (int h = Math.max(minLeafY, level - juvenileDepth); h < level; h++) {
                int stem = leaders[h];
                if (stem < 0) continue;
                for (int d = 2; d < 6; d++) {
                    int x = graph.x(stem) + TreeVoxelGraph.DX[d], z = graph.z(stem) + TreeVoxelGraph.DZ[d];
                    if (noise(0x52B0 + 7L * h + d) < species.porosity() + .10 * Math.max(0, level - clear)) continue;
                    if (free(x, h, z) && space.foreignBranchDistance(x, h, z) > 0) graph.leafCandidate(x, h, z);
                }
            }
        }
        // Attach the inner leaves first. Stable per-cell thresholds fill the outer layer
        // gradually instead of opening the whole pad at one age or rerolling it every tick.
        double opening = (MAX_AGE - age) / (double) MAX_AGE;
        for (int i = 0; i < graph.size(); i++) {
            if (graph.kind(i) == Kind.ROOT) continue;
            boolean tip = graph.connections(i) == 0 || (Integer.bitCount(graph.connections(i)) == 1 && i != 0);
            if (graph.kind(i) == Kind.TRUNK && i != top) continue;
            // On decurrent mature crowns, the trunk apex at leaderHeight splits into thick scaffold limbs;
            // only clothe it directly when still a juvenile shoot without limbs.
            if (decurrentCrown && i == top && graph.connections(i) > 3 && age >= 12) continue;
            boolean highCrown = graph.kind(i) == Kind.BRANCH && graph.y(i) >= actualMaxWoodY - 2
                    && species != TreeSpecies.SPRUCE && species != TreeSpecies.PINE && species != TreeSpecies.POPLAR;
            int rNode = graph.radius(i);
            // Leave clear windows between rising cherry scaffolds; keep cover on all upper joints.
            if (cherryCrown() && !highCrown && !tip && graph.kind(i) == Kind.BRANCH && rNode >= 2) continue;
            if (!highCrown) {
                int maxBranchR = (species == TreeSpecies.CHERRY || (graph.kind(i) == Kind.BRANCH && graph.y(i) >= leaderHeight)) ? 3 : 2;
                if (i != top && !tip && rNode > maxBranchR) continue;
                if (i != top && tip && rNode > 4) continue;
                // Clothe intermediate bends inside the live crown so stair-stepped joints never look like naked pipes.
                if (!tip && i != top) {
                    if (graph.kind(i) != Kind.BRANCH) continue;
                    if (species == TreeSpecies.SPRUCE) {
                        if (rNode > 2) continue;
                    } else {
                        double keepChance = species == TreeSpecies.POPLAR
                                ? (rNode == 1 ? 0.62 : rNode == 2 ? 0.34 : 0.0)
                                : (species == TreeSpecies.CHERRY || species == TreeSpecies.JUNGLE)
                                ? (rNode == 1 ? 0.96 : rNode == 2 ? 0.88 : 0.78)
                                : (rNode == 1 ? 0.92 : rNode == 2 ? 0.72 : 0.55);
                        if (keepChance <= 0.0 || noise(24817 + i) > keepChance) continue;
                    }
                }
            }

            int x = graph.x(i), y = graph.y(i), z = graph.z(i), p = graph.parent(i);
            int dx = p < 0 ? 0 : Integer.signum(x - graph.x(p)), dz = p < 0 ? 0 : Integer.signum(z - graph.z(p));
            int r = tinySapling ? 1
                    : youngSapling ? Math.min(2, species.leafRadius())
                    : species.leafRadius();
            if (!tip && i != top) r = Math.min(2, r);
            int depth = (tinySapling || youngSapling) ? 1 : Math.min(species.leafDepth(), r);

            for (int a = -r; a <= r; a++) for (int c = -r; c <= r; c++) for (int b = -depth; b <= depth; b++) {
                int md = Math.abs(a) + Math.abs(b) + Math.abs(c);
                int ly = y + b;
                if (md == 0 || md > 3 || ly < minLeafY || ly >= maxLeafY) continue;
                if ((tinySapling || youngSapling) && (md > 2 || b < 0)) continue;
                if (species == TreeSpecies.ACACIA && b < 0) continue;
                // Keep undersides of interior non-tip boughs cleaner so heavy main forks read cleanly from below.
                if (!tip && i != top && species != TreeSpecies.SPRUCE && species != TreeSpecies.BIRCH && b < 0) continue;
                if (species == TreeSpecies.SPRUCE && b > 0 && i != top && (Math.abs(a) + Math.abs(c) > 1)) continue;
                if (b > 0 && !roofIsFlat() && age > 3) {
                    double lateral = Math.hypot(a - .28 * dx, c - .28 * dz) / (r + .2);
                    if (b / (depth + .35) + lateral * lateral > 1.15) continue;
                }
                double projection = (a * dx + c * dz) / (double) r;
                if (species != TreeSpecies.SPRUCE && !tip && i != top && projection < -0.55) continue;
                if (species != TreeSpecies.SPRUCE && tip && projection < -.72) continue;
                long k = (long) (x + a + 17) * 73471L + (ly + 19) * 19211L + (z + c + 17) * 92801L;
                double hole = species.porosity() + .09 * (md - 2) - .11 * projection;
                if (md > 1) hole += opening * (md == 3 ? .68 : .30);
                if (tinySapling) hole += .06;
                if (type == TreeEcotype.DRY) hole += .09;
                if (species == TreeSpecies.SPRUCE && b == 1 && a == 0 && c == 0) hole = 0;
                if (md > 1 && noise(k + 71321) < hole) continue;
                double nearHole = (species == TreeSpecies.SPRUCE && b >= 0) ? .04
                        : (highCrown && species != TreeSpecies.POPLAR && b >= 0 && a == 0 && c == 0) ? 0.0
                        : species == TreeSpecies.POPLAR ? .24 : .08;
                if (md == 1 && noise(k + 4761) < nearHole && age >= 4) continue;
                if (graph.indexAt(x + a, ly, z + c) >= 0 || graph.leafIndexAt(x + a, ly, z + c) >= 0) continue;
                if (!free(x + a, ly, z + c) || space.foreignBranchDistance(x + a, ly, z + c) == 0) continue;
                int sun = space.light(x + a, ly, z + c);
                if (species == TreeSpecies.CHERRY && md > 1) {
                    // One threshold per cell even where several growing sprays overlap.
                    if (noise(k + 0xCA11) > .06 + .94 * sun / 15.0) continue;
                } else if (sun + 2 < species.minBranchLight() && md > 1) continue;
                graph.leafCandidate(x + a, ly, z + c);
            }

            // A few short hanging clusters at exposed cherry tips, never below the skirt.
            if (cherryCrown() && tip && graph.kind(i) == Kind.BRANCH && age >= 18 && y >= minLeafY + 2
                    && noise(0xCA21 + i) < .48 && Math.hypot(x - stemX, z - stemZ) > 3) {
                int drop = noise(0xCA22 + i) < .22 ? 3 : 2;
                for (int q = 1; q <= drop && y - q >= minLeafY; q++) {
                    int wy = y - q;
                    if (graph.leafIndexAt(x, wy, z) >= 0) continue;
                    if (graph.indexAt(x, wy, z) >= 0 || !free(x, wy, z) || space.foreignBranchDistance(x, wy, z) == 0
                            || noise(0xCA23 + i * 3L + q) > light(x, wy, z) / 15.0) break;
                    graph.leafCandidate(x, wy, z);
                }
            }

            // Delicate weeping peripheral sprays on Betula pendula outer tips.
            if (species == TreeSpecies.BIRCH && tip && age >= 10 && y - 2 >= minLeafY && noise(0xB18C + i) < 0.42) {
                int maxDrop = age >= 20 && noise(0xB19D + i) < 0.35 ? 3 : 2;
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
        graph.pruneIsolatedLeaves();
    }
}
