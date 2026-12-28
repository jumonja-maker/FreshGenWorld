package dev.freshgenerator.core.tree;

import dev.freshgenerator.core.GradientNoise;
import org.junit.jupiter.api.Test;

import static dev.freshgenerator.core.tree.TreeMorphologyCoreTest.*;
import static dev.freshgenerator.core.tree.TreeVoxelGraph.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

/** Check the emitted crown, including sites where the available light changes away from the trunk. */
class CherryArchitectureTest {
    private static TreeSiteForces grove(long seed) {
        return site(seed, "minecraft:cherry_grove", 0, .25, .50, 110, 0, .22, .10);
    }

    @Test void openTreesForkLowAndCarryDroopingSpraysAroundAnOpenCentre() {
        int staggered = 0, crowdedForks = 0, bent = 0, open = 0, drooping = 0;
        for (int n = 0; n < 24; n++) {
            long seed = GradientNoise.mix(n);
            var g = grown(TreeSpecies.CHERRY, grove(seed), seed);
            int fork = 0;
            for (int i = 1; i < g.size(); i++)
                if (g.kind(i) == TRUNK && g.y(i) > g.y(fork)) fork = i;
            int centre = 0;
            var heights = new java.util.HashSet<Integer>();
            int[] arms = new int[g.size()];
            boolean hanging = false;
            for (int i = 1; i < g.size(); i++) {
                if (g.kind(i) != BRANCH) continue;
                int parent = g.parent(i);
                if (g.kind(parent) == TRUNK) {
                    arms[parent]++;
                    heights.add(g.y(parent));
                }
                if (g.y(i) < g.y(g.parent(i))
                        && Math.hypot(g.x(i) - g.x(fork), g.z(i) - g.z(fork)) >= 3) hanging = true;
            }
            if (heights.size() >= 2) staggered++;
            if (java.util.Arrays.stream(arms).max().orElse(0) >= 3) crowdedForks++;
            if (g.x(fork) != 0 || g.z(fork) != 0) bent++;
            if (hanging) drooping++;
            // An inner column above the main fork should admit light between the rising arms.
            for (int i = 0; i < g.leafCount(); i++) {
                if (g.leafY(i) > g.y(fork) && Math.abs(g.leafX(i) - g.x(fork)) <= 1
                        && Math.abs(g.leafZ(i) - g.z(fork)) <= 1) centre++;
            }
            int rise = top(g) - g.y(fork);
            if (rise >= 3 && centre * 3 < 9 * rise && span(g) > 2 * top(g)) open++;
            verifyLeafDistances(g, "open cherry " + seed);
        }
        assertTrue(staggered >= 16, "scaffolds at different heights: " + staggered);
        assertTrue(crowdedForks <= 4, "three or more arms at a single node: " + crowdedForks);
        assertTrue(bent >= 4 && bent <= 21, "mix of leaning and upright stems: " + bent);
        assertTrue(open >= 18, "wide, open crowns " + open);
        assertTrue(drooping >= 16, "crowns with downturned outer sprays " + drooping);
    }

    @Test void partialShadeReducesBothWoodAndLeafAreaGraduallyOnTheAffectedSide() {
        int[] levels = {0, 4, 5, 8, 11, 13, 15};
        int[] west = new int[levels.length], east = new int[levels.length], limbs = new int[levels.length];
        for (int n = 0; n < 24; n++) {
            long seed = GradientNoise.mix(n);
            for (int k = 0; k < levels.length; k++) {
                int sun = levels[k];
                var space = new TreeGrowthSolver.Space() {
                    public int light(int x, int y, int z) { return x < -1 ? sun : 15; }
                };
                var g = new TreeGrowthSolver(TreeSpecies.CHERRY, grove(seed), seed, space).growToStage(15);
                for (int i = 0; i < g.leafCount(); i++) {
                    if (g.leafX(i) < -1) west[k]++;
                    if (g.leafX(i) > 1) east[k]++;
                }
                for (int i = 0; i < g.size(); i++)
                    if (g.kind(i) == BRANCH && g.x(i) < -1) limbs[k]++;
            }
        }
        int last = levels.length - 1;
        for (int k = 1; k <= last; k++)
            assertTrue(west[k] > west[k - 1], "no response at light " + levels[k]);
        assertTrue(west[2] - west[1] < (west[last] - west[0]) / 4, "abrupt light 4 to 5 transition");
        assertTrue(west[0] * 2 < west[last] && limbs[0] < limbs[last], "no shade response");
        assertTrue(east[0] * 4 >= east[last] * 3, "unshaded side suppressed");
    }

    @Test void hangingTipsRespectObstaclesAndReplayThroughAllStages() {
        var space = new TreeGrowthSolver.Space() {
            public boolean canGrow(int x, int y, int z) { return x >= -3; }
            public int foreignBranchDistance(int x, int y, int z) { return Math.abs(z - 5); }
        };
        for (int n = 0; n < 6; n++) {
            long seed = GradientNoise.mix(n);
            var live = new TreeGrowthSolver(TreeSpecies.CHERRY, grove(seed), seed, space);
            for (int stage = 1; stage <= 15; stage++) {
                var g = live.growToStage(stage);
                for (int i = 0; i < g.size(); i++) {
                    if (g.kind(i) == ROOT) continue;
                    assertTrue(g.x(i) >= -3 && g.z(i) < 4);
                }
                for (int i = 0; i < g.leafCount(); i++)
                    assertTrue(g.leafX(i) >= -3 && g.leafZ(i) < 5);
                verifyLeafDistances(g, "constrained cherry " + seed + " stage " + stage);
            }
            var replay = new TreeGrowthSolver(TreeSpecies.CHERRY, grove(seed), seed, space).growToStage(15);
            assertEquals(snapshot(replay), snapshot(live.graph()));
        }
    }
}
