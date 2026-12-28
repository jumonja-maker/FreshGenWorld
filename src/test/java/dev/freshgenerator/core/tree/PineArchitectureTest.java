package dev.freshgenerator.core.tree;

import dev.freshgenerator.core.ForestStandModel;
import java.util.HashMap;
import org.junit.jupiter.api.Test;

import static dev.freshgenerator.core.tree.TreeVoxelGraph.Kind.BRANCH;
import static dev.freshgenerator.core.tree.TreeVoxelGraph.Kind.TRUNK;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PineArchitectureTest {
    @Test void oldPinesKeepMultipleLiveLevelsWithoutRadialTridents() {
        var stand = new ForestStandModel.State(.92, .96, .94, .92,
                ForestStandModel.StandStage.OLD_GROWTH, ForestStandModel.CanopyStratum.EMERGENT);
        for (long seed : new long[]{157, -73193, 6593509349221L, Long.MIN_VALUE + 197}) {
            var site = TreeSiteForces.of(new TreeSiteForces.Site(seed, 96, 86, -48, "minecraft:forest",
                    0, 0, -.3, .25, .50, 120, 14, 4, .2, .78, .05, 0, 0, 0, 0, .90, stand));
            var g = TreeMorphologyCoreTest.grown(TreeSpecies.PINE, site, seed);
            var whorls = new HashMap<Integer, Integer>();
            for (int i = 0; i < g.size(); i++) {
                int p = g.parent(i);
                if (p >= 0 && g.kind(i) == BRANCH && g.kind(p) == TRUNK) {
                    whorls.merge(g.y(p), 1, Integer::sum);
                }
            }
            assertTrue(whorls.size() >= 3, "sparse pine " + seed + " " + whorls);
            assertTrue(whorls.values().stream().allMatch(n -> n <= 2), "radial fork " + seed + " " + whorls);
            TreeMorphologyCoreTest.verifyLeafDistances(g, "pine " + seed);
        }
    }
}
