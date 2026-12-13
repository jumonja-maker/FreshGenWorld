package dev.freshgenerator.tree;

import dev.freshgenerator.core.ForestStandModel;
import dev.freshgenerator.core.tree.*;
import dev.freshgenerator.landform.CaveHallDensity;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.BitSet;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Contract locks for the NatureWInTree's bidirectional forest & underground root ecosystem. */
class NatureWInTreesContractTest {
    private static final long[] SEEDS = {157L, -73193L, 20261211L, 987654321L};
    private static final double FAR = Double.POSITIVE_INFINITY;

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void continuousTrunkThicknessFillsAllIntermediateRadiiAcrossStandStages() {
        BitSet seenBaseRadii = new BitSet(10);
        BitSet seenTrunkRadii = new BitSet(10);
        TreeSpecies[] forest = {
                TreeSpecies.OAK, TreeSpecies.DARK_OAK, TreeSpecies.BIRCH,
                TreeSpecies.POPLAR, TreeSpecies.SPRUCE, TreeSpecies.PINE, TreeSpecies.JUNGLE
        };
        double[] interiors = {0.25, 0.55, 0.90};
        double[] maturities = {0.25, 0.60, 0.92};
        for (TreeSpecies sp : forest) {
            for (int k = 0; k < interiors.length; k++) {
                var stage = k == 0 ? ForestStandModel.StandStage.INITIATION
                        : k == 1 ? ForestStandModel.StandStage.STEM_EXCLUSION
                        : ForestStandModel.StandStage.OLD_GROWTH;
                var stratum = k == 2 ? ForestStandModel.CanopyStratum.EMERGENT
                        : ForestStandModel.CanopyStratum.CODOMINANT;
                var stand = new ForestStandModel.State(0.55 + 0.18 * k, interiors[k], 0.70, maturities[k], stage, stratum);
                var sf = TreeSiteForces.of(new TreeSiteForces.Site(
                        SEEDS[k], 64, 84, -32, "minecraft:forest", 0, 0, 0, 0.25, 0.45,
                        120, FAR, FAR, 0.1, 0.25 + 0.25 * k, 0.08, 0, 0, 0, 0, 0.35 + 0.25 * k, stand));
                var g = new TreeGrowthSolver(sp, sf, SEEDS[k] ^ sp.ordinal()).growTo(TreeGrowthSolver.MAX_AGE);
                seenBaseRadii.set(g.radius(0));
                for (int i = 0; i < g.size(); i++) {
                    if (g.kind(i) == TreeVoxelGraph.Kind.TRUNK) seenTrunkRadii.set(g.radius(i));
                }
            }
            for (int age : new int[]{4, 10, 16}) {
                var young = new TreeGrowthSolver(sp, TreeSiteForces.flat(), SEEDS[0] ^ sp.ordinal()).growTo(age);
                seenBaseRadii.set(young.radius(0));
                for (int i = 0; i < young.size(); i++) {
                    if (young.kind(i) == TreeVoxelGraph.Kind.TRUNK) seenTrunkRadii.set(young.radius(i));
                }
            }
        }
        for (int r = 1; r <= 8; r++) {
            assertTrue(seenTrunkRadii.get(r), "Missing trunk radius r=" + r + " (bimodal thickness regression)");
            assertTrue(seenBaseRadii.get(r), "Missing basal collar radius r=" + r + " across age cohorts");
        }
    }

    @Test void groundedSurfaceRootShapesRestFlushOnEarthWithZeroStoolGap() {
        for (int r = 1; r <= 6; r++) {
            var shape = DynamicSurfaceRootBlock.groundedCoreShape(r);
            assertEquals(0.0, shape.min(Direction.Axis.Y), 1e-8, "r=" + r + " root hovers above ground");
            assertEquals(Math.min(16, 2 * r + 1) / 16.0, shape.max(Direction.Axis.Y), 1e-8, "r=" + r + " height mismatch");
            assertEquals((8 - r) / 16.0, shape.min(Direction.Axis.X), 1e-8);
            assertEquals((8 + r) / 16.0, shape.max(Direction.Axis.X), 1e-8);
        }
    }

    @Test void birchAndConifersNeverEmitDoubleColumnSlopeZJogs() {
        TreeSpecies[] straight = {
                TreeSpecies.BIRCH, TreeSpecies.POPLAR, TreeSpecies.SPRUCE, TreeSpecies.PINE, TreeSpecies.JUNGLE
        };
        for (TreeSpecies sp : straight) {
            for (double slope : new double[]{0.40, 0.58, 0.72}) {
                for (long seed : SEEDS) {
                    var sf = TreeSiteForces.of(new TreeSiteForces.Site(
                            seed, 96, 95, 48, "minecraft:birch_forest", -slope, 0, 0,
                            0.20, 0.45, 110, FAR, FAR, 0, 0.45, 0.12, 0, 0, 0, 0, 0.75));
                    var terrain = new TreeGrowthSolver.Space() {
                        @Override public int groundY(int x, int z) { return -1 - (int) Math.round(slope * x); }
                    };
                    var g = new TreeGrowthSolver(sp, sf, seed, terrain).growTo(TreeGrowthSolver.MAX_AGE);
                    for (int i = 0; i < g.size(); i++) {
                        if (g.kind(i) == TreeVoxelGraph.Kind.TRUNK && g.y(i) <= 4) {
                            assertEquals(0, g.x(i), sp + " slope Z-jog at y=" + g.y(i) + " slope=" + slope);
                            assertEquals(0, g.z(i), sp + " slope Z-jog at y=" + g.y(i) + " slope=" + slope);
                        }
                    }
                }
            }
        }
    }

    @Test void sparseJungleToJungleInteriorRampsContinuouslyWithoutHeightWall() {
        double[] transect = {0.22, 0.36, 0.50, 0.65, 0.80, 0.94};
        String[] biomes = {
                "minecraft:sparse_jungle", "minecraft:jungle", "minecraft:jungle",
                "minecraft:jungle", "minecraft:jungle", "minecraft:jungle"
        };
        int[] heights = new int[transect.length];
        for (int i = 0; i < transect.length; i++) {
            var stand = ForestStandModel.evaluate(new ForestStandModel.Inputs(
                    42L, 128 + i * 32, 78, 64, biomes[i], 0.08, -0.1, 0.85, 0.80, 180.0,
                    24.0, 6.0, 0.1, 0.80, 0.0, 0.0, transect[i], 0.0));
            // Force CODOMINANT/EMERGENT envelope comparison at fixed cohort to verify the height ceiling ramp itself.
            var envelope = new ForestStandModel.State(stand.siteIndex(), transect[i], stand.disturbanceShield(),
                    stand.maturity(), stand.stage(), i >= 3 ? ForestStandModel.CanopyStratum.EMERGENT : ForestStandModel.CanopyStratum.CODOMINANT);
            var sf = TreeSiteForces.of(new TreeSiteForces.Site(
                    42L, 128 + i * 32, 78, 64, biomes[i], 0, 0, -0.1, 0.85, 0.80, 180.0,
                    24.0, 6.0, 0.1, 0.30 + 0.45 * transect[i], 0.05, 0, 0, 0, 0, 0.82, envelope), false);
            heights[i] = sf.heightLimit(TreeSpecies.JUNGLE);
        }
        assertTrue(heights[0] <= 18, "sparse_jungle outer height too tall: " + heights[0]);
        assertTrue(heights[heights.length - 1] >= 34, "deep jungle core too short: " + heights[heights.length - 1]);
        boolean populatedTransitionBand = false;
        for (int i = 1; i < heights.length; i++) {
            assertTrue(heights[i] >= heights[i - 1], "non-monotonic edge-to-core ramp: " + java.util.Arrays.toString(heights));
            assertTrue(heights[i] - heights[i - 1] <= 9,
                    "abrupt biome height wall detected between step " + (i - 1) + " and " + i + ": " + java.util.Arrays.toString(heights));
            if (heights[i] >= 19 && heights[i] <= 33) populatedTransitionBand = true;
        }
        assertTrue(populatedTransitionBand, "19..33m jungle transition band empty: " + java.util.Arrays.toString(heights));
    }

    @Test void undergroundRootMorphotypesObeyBiologicalDepthAndSiteTriggers() {
        var flat = TreeSiteForces.flat();
        var steep = TreeSiteForces.of(new TreeSiteForces.Site(
                7L, 0, 90, 0, "minecraft:forest", -0.50, 0, 0, 0.2, 0.4, 120, FAR, FAR, 0, 0.4, 0.1, 0, 0, 0, 0, 0.7));

        assertEquals(UndergroundRootSolver.Morphotype.SHALLOW_PLATE,
                UndergroundRootSolver.classify(TreeSpecies.SPRUCE, TreeEcotype.STANDARD, flat, false));
        assertEquals(UndergroundRootSolver.Morphotype.SHALLOW_PLATE,
                UndergroundRootSolver.classify(TreeSpecies.BIRCH, TreeEcotype.STANDARD, flat, false));
        assertEquals(UndergroundRootSolver.Morphotype.HEART_TAPROOT,
                UndergroundRootSolver.classify(TreeSpecies.OAK, TreeEcotype.STANDARD, flat, false));
        assertEquals(UndergroundRootSolver.Morphotype.PHREATOPHYTE_SEEKER,
                UndergroundRootSolver.classify(TreeSpecies.POPLAR, TreeEcotype.STANDARD, flat, false));
        assertEquals(UndergroundRootSolver.Morphotype.SLOPE_TENSION_ANCHOR,
                UndergroundRootSolver.classify(TreeSpecies.OAK, TreeEcotype.STANDARD, steep, false));
        assertEquals(UndergroundRootSolver.Morphotype.SINKHOLE_WALL_DRAPE,
                UndergroundRootSolver.classify(TreeSpecies.OAK, TreeEcotype.STANDARD, flat, true));

        assertTrue(UndergroundRootSolver.maxRootDepth(UndergroundRootSolver.Morphotype.SHALLOW_PLATE, TreeSpecies.SPRUCE, 1.0, 1.0, 0.0) <= 5);
        int karstOak = UndergroundRootSolver.maxRootDepth(UndergroundRootSolver.Morphotype.HEART_TAPROOT, TreeSpecies.OAK, 0.8, 1.0, 0.2);
        int cratonOak = UndergroundRootSolver.maxRootDepth(UndergroundRootSolver.Morphotype.HEART_TAPROOT, TreeSpecies.OAK, 0.8, 0.0, 1.0);
        assertTrue(karstOak > cratonOak + 3, "karst oak must root deeper than craton granite oak: " + karstOak + " vs " + cratonOak);
    }

    @Test void matureCrownsHaveZeroIsolatedSingleBlockLeafFlecks() {
        int[][] dirs = {{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
        for (TreeSpecies sp : TreeSpecies.values()) {
            for (long seed : SEEDS) {
                var sf = TreeSiteForces.of(new TreeSiteForces.Site(
                        seed, 32, 74, -16, "minecraft:swamp", 0, 0, 0, 0.2, 0.6, 120, 2, 1, 0, 0.35, 0.05, 0, 0, 1, 0, 0.78));
                var g = new TreeGrowthSolver(sp, sf, seed).growTo(TreeGrowthSolver.MAX_AGE);
                if (g.leafCount() <= 8) continue;
                for (int i = 0; i < g.leafCount(); i++) {
                    int x = g.leafX(i), y = g.leafY(i), z = g.leafZ(i);
                    boolean hasAdjLeaf = false;
                    for (int[] d : dirs) {
                        if (g.leafIndexAt(x + d[0], y + d[1], z + d[2]) >= 0) { hasAdjLeaf = true; break; }
                    }
                    assertTrue(hasAdjLeaf || g.indexAt(x, y - 1, z) >= 0,
                            sp + "/" + seed + " isolated floating leaf fleck at (" + x + "," + y + "," + z + ")");
                }
            }
        }
    }

    @Test void caveHallDensityModelRetainsNoInstanceThreadLocals() {
        for (Class<?> nested : CaveHallDensity.class.getDeclaredClasses()) {
            if (!nested.getSimpleName().equals("Model")) continue;
            for (Field f : nested.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers())) {
                    assertFalse(ThreadLocal.class.isAssignableFrom(f.getType()),
                            "Instance ThreadLocal RAM leak reintroduced in CaveHallDensity.Model: " + f.getName());
                }
            }
        }
    }

    @Test void youngSaplingsNeverLoseAllLeavesUnderTallAdultClearHeight() {
        int[] youngPulses = {3, 4, 5, 6, 8, 9};
        for (TreeSpecies sp : TreeSpecies.values()) {
            for (int p : youngPulses) {
                var stand = ForestStandModel.evaluate(new ForestStandModel.Inputs(
                        77L, 200, 80, 200, "minecraft:forest", 0.05, 0.0, 0.3, 0.4, 150.0,
                        30.0, 12.0, 0.0, 0.5, 0.0, 0.0, 0.78, 0.0));
                var sf = TreeSiteForces.of(new TreeSiteForces.Site(
                        77L, 200, 80, 200, "minecraft:forest", 0, 0, 0, 0.3, 0.4, 150.0,
                        30.0, 12.0, 0, 0.62, 0.05, 0, 0, 0, 0, 0.65, stand), false);
                var g = new TreeGrowthSolver(sp, sf, 77L ^ (sp.ordinal() * 31L + p)).growTo(p);
                assertTrue(g.leafCount() > 0, sp + " young sapling at pulses=" + p + " had 0 leaves (bare stick!)");
            }
        }
    }

    @Test void cherryAndJungleUpperCrownBranchesNeverStickOutCompletelyBald() {
        TreeSpecies[] target = {TreeSpecies.CHERRY, TreeSpecies.JUNGLE};
        for (TreeSpecies sp : target) {
            String biome = sp == TreeSpecies.CHERRY ? "minecraft:cherry_grove" : "minecraft:jungle";
            for (long seed : SEEDS) {
                var sf = TreeSiteForces.of(new TreeSiteForces.Site(
                        seed, 64, 90, 64, biome, 0.12, 0.08, 0, 0.55, 0.50, 140.0,
                        20.0, 8.0, 0, 0.35, 0.10, 0, 0, 0, 0, 0.85), false);
                var g = new TreeGrowthSolver(sp, sf, seed).growTo(TreeGrowthSolver.MAX_AGE);
                int maxWoodY = 0;
                for (int i = 0; i < g.size(); i++) {
                    if (g.kind(i) != TreeVoxelGraph.Kind.ROOT) maxWoodY = Math.max(maxWoodY, g.y(i));
                }
                int upperBranchNodes = 0, coveredUpperNodes = 0;
                int[][] dirs = {{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
                for (int i = 0; i < g.size(); i++) {
                    if (g.kind(i) != TreeVoxelGraph.Kind.BRANCH || g.y(i) < maxWoodY - 2) continue;
                    upperBranchNodes++;
                    for (int[] d : dirs) {
                        if (g.leafIndexAt(g.x(i) + d[0], g.y(i) + d[1], g.z(i) + d[2]) >= 0) {
                            coveredUpperNodes++;
                            break;
                        }
                    }
                }
                if (upperBranchNodes > 0) {
                    assertTrue(coveredUpperNodes * 100 >= upperBranchNodes * 85,
                            sp + "/" + seed + " had bald upper crown branches: " + coveredUpperNodes + "/" + upperBranchNodes);
                }
            }
        }
    }

    @Test void stalledShortStumpNeverSproutsLongGroundRootSnakes() {
        TreeGrowthSolver.Space blockedCeiling = new TreeGrowthSolver.Space() {
            @Override public boolean canGrow(int x, int y, int z) { return y <= 2; }
        };
        var sf = TreeSiteForces.of(new TreeSiteForces.Site(
                13L, 0, 80, 0, "minecraft:forest", 0.35, 0.0, 0, 0.3, 0.4, 150.0,
                3.0, 1.0, 0, 0.3, 0.2, 0, 0, 1, 0, 0.90), false);
        var g = new TreeGrowthSolver(TreeSpecies.OAK, sf, 13L, blockedCeiling).growTo(TreeGrowthSolver.MAX_AGE);
        for (int i = 0; i < g.size(); i++) {
            assertNotEquals(TreeVoxelGraph.Kind.ROOT, g.kind(i), "Stalled 2-block trunk must not sprout root snakes");
        }
    }

    @Test void tinyThinSaplingsHaveLightProportionalFoliageInsteadOfHeavyBushes() {
        for (TreeSpecies sp : new TreeSpecies[]{TreeSpecies.OAK, TreeSpecies.BIRCH, TreeSpecies.DARK_OAK, TreeSpecies.POPLAR}) {
            for (int p : new int[]{3, 4, 5}) {
                var sf = TreeSiteForces.flat();
                var g = new TreeGrowthSolver(sp, sf, 91L ^ (sp.ordinal() * 19L + p)).growTo(p);
                assertTrue(g.leafCount() >= 2 && g.leafCount() <= 22,
                        sp + " tiny sapling at pulses=" + p + " had disproportionate leafCount=" + g.leafCount());
            }
        }
    }

    @Test void largeForestCoreOaksGrowTallWithWalkableHeadroom() {
        var stand = ForestStandModel.evaluate(new ForestStandModel.Inputs(
                42L, 0, 72, 200, "minecraft:forest", 0.03, 0.0, 0.25, 0.45, 140.0,
                28.0, 8.0, 0.0, 0.4, 0.0, 0.0, 0.88, 0.0));
        var codom = new ForestStandModel.State(stand.siteIndex(), 0.88,
                stand.disturbanceShield(), Math.max(0.60, stand.maturity()), stand.stage(), ForestStandModel.CanopyStratum.CODOMINANT);
        var sf = TreeSiteForces.of(new TreeSiteForces.Site(
                42L, 0, 72, 200, "minecraft:forest", 0, 0, 0, 0.25, 0.45, 140.0,
                28.0, 8.0, 0, 0.60, 0.05, 0, 0, 0, 0, 0.65, codom), false);
        var g = new TreeGrowthSolver(TreeSpecies.OAK, sf, 42L).growTo(TreeGrowthSolver.MAX_AGE);
        int maxWoodY = 0, minLeafY = Integer.MAX_VALUE;
        for (int i = 0; i < g.size(); i++) if (g.kind(i) != TreeVoxelGraph.Kind.ROOT) maxWoodY = Math.max(maxWoodY, g.y(i));
        for (int i = 0; i < g.leafCount(); i++) minLeafY = Math.min(minLeafY, g.leafY(i));
        assertTrue(maxWoodY >= 17, "Large-forest core oak too short: maxWoodY=" + maxWoodY);
        assertTrue(minLeafY >= 5, "Large-forest core oak foliage hung too low: minLeafY=" + minLeafY);
    }
}
