package dev.freshgenerator.tree;

import dev.freshgenerator.core.ForestStandModel;
import dev.freshgenerator.core.tree.TreeEcotype;
import dev.freshgenerator.core.tree.TreeGrowthSolver;
import dev.freshgenerator.core.tree.TreeSiteForces;
import dev.freshgenerator.core.tree.TreeSpecies;
import dev.freshgenerator.core.tree.TreeVoxelGraph;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Acceptance tests for Block B (B1-B5):
 * - B1: natural UNDERSTORY excluded from both OLD_GROWTH branches (plantedGroup preserved).
 * - B2: clean non-overlapping root priority across all 12 species.
 * - B3: split groundRootsGrown / buttressRootsGrown maturity gates, no +1 offset, 128/128 jungle emergent buttresses.
 * - B4: 2-pass TreeVoxelGraph.thicken isolating vertical rootFill from parent conductingArea.
 * - B5: realizedHeight vs targetHeight preventing stalled/young trees from inflating to veteran bases.
 */
class TreeRootArchitectureBlockBTest {

    @Test
    void naturalUnderstoryInOldGrowthBirchForestNeverGetsGiantRootPyramids() {
        long seed = 3938593287313768111L;
        // Exact reported old_growth_birch_forest coordinates: (-4096, 70, 399771) and (-4153, 66, 399832)
        int[][] coords = {
                { -4096, 70, 399771 },
                { -4153, 66, 399832 }
        };
        ForestStandModel.State understoryStand = new ForestStandModel.State(
                0.78, 0.88, 0.90, 0.85, ForestStandModel.StandStage.OLD_GROWTH, ForestStandModel.CanopyStratum.UNDERSTORY);

        for (int[] c : coords) {
            for (int k = 0; k < 64; k++) {
                int x = c[0] + (k % 8) * 5;
                int z = c[2] + (k / 8) * 5;
                // Test both old_growth_birch_forest branch AND moist-hollow branch (convexity < -0.15)
                double convex = (k & 1) == 0 ? 0.0 : -0.35;
                for (TreeSpecies sp : new TreeSpecies[] { TreeSpecies.OAK, TreeSpecies.BIRCH, TreeSpecies.SPRUCE, TreeSpecies.PINE }) {
                    TreeSiteForces.Site s = new TreeSiteForces.Site(
                            seed, x, c[1], z, "minecraft:old_growth_birch_forest",
                            0, 0, convex, 0.15, 0.45, 80, 24, 10, 0.0, 0.65, 0.10, 0, 0, 0, 0, 0.40, understoryStand);
                    TreeSiteForces forces = TreeSiteForces.of(s, false, 1.0);
                    assertNotEquals(TreeEcotype.OLD_GROWTH, forces.ecotype(sp),
                            "Natural understory " + sp + " must never receive OLD_GROWTH at (" + x + "," + z + ")");

                    // Simulate young regeneration stages (age 5..15)
                    TreeGrowthSolver solver = new TreeGrowthSolver(sp, forces, seed ^ (x * 31L + z * 17L + sp.ordinal()));
                    TreeVoxelGraph gYoung = solver.growTo(12);
                    int rootCount = 0;
                    for (int i = 0; i < gYoung.size(); i++) {
                        if (gYoung.kind(i) == TreeVoxelGraph.Kind.ROOT) rootCount++;
                    }
                    assertEquals(0, rootCount, "Young flat understory " + sp + " at age=12 must have 0 surface root voxels");
                    assertTrue(gYoung.radius(0) <= 4,
                            "Young understory " + sp + " base radius must stay <= 4, got " + gYoung.radius(0));
                }
            }
        }

        // Planted 2x2 group (giant=true) MUST still retain OLD_GROWTH on spruce/pine/oak/dark_oak!
        TreeSiteForces.Site plantedSite = new TreeSiteForces.Site(
                seed, -4096, 70, 399771, "minecraft:old_growth_birch_forest",
                0, 0, 0, 0.15, 0.45, 80, 24, 10, 0.0, 0.20, 0.10, 0, 0, 0, 0, 1.0, understoryStand);
        assertEquals(TreeEcotype.OLD_GROWTH, TreeSiteForces.of(plantedSite, true, 1.0).ecotype(TreeSpecies.OAK));
        assertEquals(TreeEcotype.OLD_GROWTH, TreeSiteForces.of(plantedSite, true, 1.0).ecotype(TreeSpecies.SPRUCE));
    }

    @Test
    void pulseByPulseGrowthHasZeroRadiusShrinkageAndMaxJumpAtMostTwoAcrossAllSpecies() {
        ForestStandModel.State oldCodom = new ForestStandModel.State(
                0.88, 0.94, 0.95, 0.92, ForestStandModel.StandStage.OLD_GROWTH, ForestStandModel.CanopyStratum.CODOMINANT);
        ForestStandModel.State emergent = new ForestStandModel.State(
                0.92, 0.96, 0.98, 0.95, ForestStandModel.StandStage.OLD_GROWTH, ForestStandModel.CanopyStratum.EMERGENT);

        int[] seenMatureRadii = new int[9];
        for (TreeSpecies sp : TreeSpecies.values()) {
            String biome = switch (sp) {
                case MANGROVE -> "minecraft:mangrove_swamp";
                case JUNGLE -> "minecraft:jungle";
                case DARK_OAK -> "minecraft:dark_forest";
                case PALE_OAK -> "minecraft:pale_garden";
                case SPRUCE -> "minecraft:old_growth_spruce_taiga";
                case PINE -> "minecraft:old_growth_pine_taiga";
                case BIRCH -> "minecraft:old_growth_birch_forest";
                case ACACIA -> "minecraft:savanna";
                case CHERRY -> "minecraft:cherry_grove";
                default -> "minecraft:old_growth_birch_forest";
            };
            for (int variant = 0; variant < 6; variant++) {
                double gx = variant == 2 ? 0.68 : (variant == 3 ? -0.68 : 0.0);
                double gz = variant == 4 ? 0.68 : (variant == 5 ? -0.68 : 0.0);
                ForestStandModel.State st = (sp == TreeSpecies.JUNGLE && variant < 2) ? emergent : oldCodom;
                TreeSiteForces.Site site = new TreeSiteForces.Site(
                        10101L + variant * 97L + sp.ordinal(), 100 + variant * 19, 80, -200 + sp.ordinal() * 23,
                        biome, gx, gz, 0.0, 0.25, 0.50, 80, 24, 12, 0.0, 0.25, 0.12, 0, 0, 0, 0, 0.85, st);
                TreeSiteForces forces = TreeSiteForces.of(site);
                TreeGrowthSolver solver = new TreeGrowthSolver(sp, forces, 77777L + variant * 31L + sp.ordinal());

                int prevR0 = 0;
                Map<Long, Integer> prevWoodRadii = new HashMap<>();
                for (int age = 1; age <= TreeGrowthSolver.MAX_AGE; age++) {
                    TreeVoxelGraph g = solver.growTo(age);
                    assertTrue(g.size() > 0, sp + " empty at age " + age);
                    int r0 = g.radius(0);
                    if (prevR0 > 0) {
                        assertTrue(r0 >= prevR0,
                                sp + " r0 shrank from " + prevR0 + " to " + r0 + " at age " + age + " var=" + variant);
                        assertTrue(r0 - prevR0 <= 2,
                                sp + " r0 jumped by +" + (r0 - prevR0) + " (>2) from " + prevR0 + " to " + r0
                                        + " at age " + age + " var=" + variant);
                    }
                    prevR0 = r0;

                    for (int i = 0; i < g.size(); i++) {
                        if (g.kind(i) == TreeVoxelGraph.Kind.ROOT) continue;
                        long key = (((long) g.x(i) & 0xFFFFF) << 40)
                                | (((long) (g.y(i) + 256) & 0xFFFFF) << 20)
                                | ((long) g.z(i) & 0xFFFFF);
                        Integer oldR = prevWoodRadii.get(key);
                        int curR = g.radius(i);
                        if (oldR != null) {
                            assertTrue(curR >= oldR,
                                    sp + " wood node shrank from " + oldR + " to " + curR + " at age " + age);
                        }
                        prevWoodRadii.put(key, curR);
                    }
                }
                seenMatureRadii[prevR0]++;
            }
        }
        // Verify mature trees span intermediate and veteran trunk radii (4..8)
        int thickSum = seenMatureRadii[6] + seenMatureRadii[7] + seenMatureRadii[8];
        int midSum = seenMatureRadii[3] + seenMatureRadii[4] + seenMatureRadii[5];
        assertTrue(thickSum > 0 && midSum > 0, "Mature trunk radii must span both mid (3..5) and thick (6..8) tiers");
    }

    @Test
    void jungleEmergentButtressesReachAll128TreesAndMangroveStiltsStayIntact() {
        ForestStandModel.State emergent = new ForestStandModel.State(
                0.92, 0.96, 0.98, 0.95, ForestStandModel.StandStage.OLD_GROWTH, ForestStandModel.CanopyStratum.EMERGENT);
        int requestedRise3 = 0;
        int achievedElevated = 0;
        for (int n = 0; n < 128; n++) {
            long seed = 555000L + n * 131L;
            TreeSiteForces.Site s = new TreeSiteForces.Site(
                    seed, n * 17, 72, -n * 13, "minecraft:jungle",
                    0, 0, 0, 0.85, 0.85, 120, 20, 10, 0, 0.30, 0.10, 0, 0, 0, 0, 0.90, emergent);
            TreeSiteForces f = TreeSiteForces.of(s);
            assertEquals(TreeEcotype.EMERGENT, f.ecotype(TreeSpecies.JUNGLE));
            TreeSiteForces.RootRay[] rays = f.roots(TreeSpecies.JUNGLE);
            int maxReq = 0;
            for (var r : rays) maxReq = Math.max(maxReq, r.startHeight());
            assertTrue(maxReq >= 1, "Jungle emergent must request elevated buttresses");
            if (maxReq >= 3) requestedRise3++;

            TreeVoxelGraph g = new TreeGrowthSolver(TreeSpecies.JUNGLE, f, seed).growTo(TreeGrowthSolver.MAX_AGE);
            int maxRootY = -1;
            int rootCount = 0;
            for (int i = 0; i < g.size(); i++) {
                if (g.kind(i) == TreeVoxelGraph.Kind.ROOT) {
                    rootCount++;
                    maxRootY = Math.max(maxRootY, g.y(i));
                }
            }
            assertTrue(rootCount > 0, "Jungle emergent #" + n + " lost all buttress roots");
            if (maxRootY >= 1) achievedElevated++;
        }
        assertTrue(requestedRise3 > 30, "Sample must include rise=3 emergent requests");
        assertEquals(128, achievedElevated, "All 128/128 jungle emergent trees must grow elevated plank buttresses");

        // Mangrove STILT still builds aerial prop arches above y >= 2
        ForestStandModel.State swampStand = new ForestStandModel.State(
                0.75, 0.80, 0.85, 0.80, ForestStandModel.StandStage.OLD_GROWTH, ForestStandModel.CanopyStratum.CODOMINANT);
        TreeSiteForces.Site mSite = new TreeSiteForces.Site(
                4242L, 12, 64, -30, "minecraft:mangrove_swamp",
                0, 0, 0, 0.70, 0.90, 120, 0, 0, 0, 0.30, 0.15, 0, 0, 0, 0, 0.75, swampStand);
        TreeVoxelGraph mg = new TreeGrowthSolver(TreeSpecies.MANGROVE, TreeSiteForces.of(mSite), 4242L).growTo(TreeGrowthSolver.MAX_AGE);
        int maxStiltY = -1;
        for (int i = 0; i < mg.size(); i++) {
            if (mg.kind(i) == TreeVoxelGraph.Kind.ROOT) maxStiltY = Math.max(maxStiltY, mg.y(i));
        }
        assertTrue(maxStiltY >= 2, "Mangrove STILT must keep aerial prop arches (maxStiltY=" + maxStiltY + ")");
    }

    @Test
    void stalledLeaderAndSteepSlopesFollowRealizedHeightAndKeepSlimGroundedStabilization() {
        ForestStandModel.State oldCodom = new ForestStandModel.State(
                0.90, 0.95, 0.95, 0.92, ForestStandModel.StandStage.OLD_GROWTH, ForestStandModel.CanopyStratum.CODOMINANT);
        TreeSiteForces.Site flatSite = new TreeSiteForces.Site(
                98765L, 20, 75, 40, "minecraft:old_growth_birch_forest",
                0, 0, 0, 0.2, 0.4, 80, 24, 12, 0, 0.25, 0.1, 0, 0, 0, 0, 0.9, oldCodom);
        TreeGrowthSolver.Space lowCeiling = new TreeGrowthSolver.Space() {
            @Override public boolean canGrow(int x, int y, int z) { return y <= 4; }
        };
        TreeVoxelGraph stalled = new TreeGrowthSolver(TreeSpecies.OAK, TreeSiteForces.of(flatSite), 98765L, lowCeiling)
                .growTo(TreeGrowthSolver.MAX_AGE);
        assertTrue(stalled.radius(0) <= 5,
                "Stalled 5m oak under low ceiling must use realizedHeight and never reach veteran r=7..8, got r0=" + stalled.radius(0));

        // Steep slopes in both directions (±0.70): verify grounded stabilization exists and juvenile age=12 stays slim
        for (double gx : new double[] { 0.70, -0.70 }) {
            TreeSiteForces.Site slopedSite = new TreeSiteForces.Site(
                    54321L, 40, 90, -40, "minecraft:forest",
                    gx, 0, 0, 0.2, 0.4, 80, 24, 12, 0, 0.30, 0.15, 0, 0, 0, 0, 0.75, oldCodom);
            TreeGrowthSolver slopeSolver = new TreeGrowthSolver(TreeSpecies.OAK, TreeSiteForces.of(slopedSite), 54321L);
            TreeVoxelGraph g14 = slopeSolver.growTo(14);
            int maxRootR14 = 0;
            for (int i = 0; i < g14.size(); i++) {
                if (g14.kind(i) == TreeVoxelGraph.Kind.ROOT) maxRootR14 = Math.max(maxRootR14, g14.radius(i));
            }
            assertTrue(maxRootR14 <= 3, "Juvenile slope roots at age=14 must stay slim (<=3), got " + maxRootR14);

            TreeVoxelGraph g36 = slopeSolver.growTo(TreeGrowthSolver.MAX_AGE);
            int downSign = gx > 0 ? -1 : 1; // downX = -gx / slope
            boolean hasDownslopeRoot = false;
            for (int i = 0; i < g36.size(); i++) {
                if (g36.kind(i) == TreeVoxelGraph.Kind.ROOT && g36.x(i) * downSign > 0) {
                    hasDownslopeRoot = true;
                }
            }
            assertTrue(hasDownslopeRoot, "Steep slope gx=" + gx + " must have grounded downslope root support");
        }
    }
}
