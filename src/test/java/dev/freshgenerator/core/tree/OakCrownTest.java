package dev.freshgenerator.core.tree;

import dev.freshgenerator.core.GradientNoise;
import java.util.HashSet;
import org.junit.jupiter.api.Test;

import static dev.freshgenerator.core.tree.TreeMorphologyCoreTest.*;
import static dev.freshgenerator.core.tree.TreeVoxelGraph.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

class OakCrownTest {
    @Test void equallyTallJuvenilesDoNotAllOpenAtTheSameTime() {
        int narrow = 0, spreading = 0;
        for (int n = 0; n < 64; n++) {
            long seed = GradientNoise.mix(n);
            var solver = new TreeGrowthSolver(TreeSpecies.OAK, meadow(seed, .18), seed);
            var sprout = solver.growToStage(1);
            assertEquals(1, sprout.size());
            assertTrue(sprout.leafCount() > 0);
            var sapling = solver.growToStage(3);
            verifyLeafDistances(sapling, "young oak " + seed);
            if (top(sapling) != 3 || sapling.size() != 4) continue;
            if (span(sapling) <= 4) narrow++;
            else spreading++;
        }
        assertTrue(narrow >= 4 && spreading >= 4, "narrow " + narrow + ", spreading " + spreading);
    }

    @Test void matureOaksCarryUnequalBranchesAtSeveralLevels() {
        int staggered = 0, asymmetric = 0;
        for (int n = 0; n < 64; n++) {
            long seed = GradientNoise.mix(n);
            var g = grown(TreeSpecies.OAK, meadow(seed, .18), seed);
            var levels = new HashSet<Integer>();
            int[] launches = new int[g.size()];
            int[] extent = new int[4];
            for (int i = 1; i < g.size(); i++) {
                if (g.kind(i) != BRANCH) continue;
                int parent = g.parent(i);
                if (g.kind(parent) == TRUNK) {
                    levels.add(g.y(parent));
                    launches[parent]++;
                }
                extent[0] = Math.max(extent[0], g.x(i));
                extent[1] = Math.max(extent[1], -g.x(i));
                extent[2] = Math.max(extent[2], g.z(i));
                extent[3] = Math.max(extent[3], -g.z(i));
            }
            if (levels.size() >= 2) staggered++;
            int upper = levels.stream().mapToInt(Integer::intValue).max().orElseThrow();
            for (int i = 0; i < launches.length; i++) {
                if (g.y(i) >= upper - 1) assertTrue(launches[i] <= 2, "crowded upper fork " + seed);
            }
            if (Math.abs(extent[0] - extent[1]) >= 2 || Math.abs(extent[2] - extent[3]) >= 2) asymmetric++;
            verifyLeafDistances(g, "oak " + seed);
        }
        assertTrue(staggered > 32, "several levels " + staggered);
        assertTrue(asymmetric > 32, "asymmetric " + asymmetric);
    }
}
