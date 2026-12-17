package dev.freshgenerator.core.tree;

import dev.freshgenerator.core.ForestEcology;
import dev.freshgenerator.core.ForestGrowth;
import dev.freshgenerator.core.ForestHabitat;
import dev.freshgenerator.core.ForestStandModel;
import dev.freshgenerator.core.GradientNoise;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CherrySiteTest {
    private static final long[] SEEDS = {2129047135432379988L, -4255315009870639382L};

    private static TreeSiteForces site(long seed, int i, double depth, boolean inundated) {
        int altitude = 92;
        int x = 29933 + 49 * (i % 5), z = 54074 + 97 * (i / 5);
        String biome = "minecraft:cherry_grove";
        double temperature = .20, moisture = .33, margin = 90;
        var stand = ForestStandModel.evaluate(new ForestStandModel.Inputs(seed, x, altitude, z, biome,
                .08, 0, temperature, moisture, margin, 40, 16, 0, .5, 0, 0, depth, 0));
        var profile = ForestGrowth.sample(seed ^ 0x6F7265737445434FL, x, z, ForestHabitat.familyForBiome(biome),
                new ForestEcology.Site(altitude, altitude - 16, .08, 0, temperature, moisture, 0, .85 * (1 - depth)),
                ForestHabitat.forBiome(biome));
        return TreeSiteForces.of(new TreeSiteForces.Site(seed, x, altitude, z, biome, .08, 0, 0,
                temperature, moisture, margin, inundated ? 0 : 40, inundated ? 0 : 16, 0, .72 * profile.competition() + .1,
                profile.exposure(), 0, 0, 0, 0, profile.cohort(), stand));
    }

    private static int[] heights(double depth, boolean inundated) {
        int[] heights = new int[SEEDS.length * 24];
        int n = 0;
        for (long seed : SEEDS) for (int i = 0; i < 24; i++) {
            var forces = site(seed, i, depth, inundated);
            var graph = new TreeGrowthSolver(TreeSpecies.CHERRY, forces, GradientNoise.mix(seed + i)).growToStage(15);
            int h = 0;
            for (int j = 0; j < graph.leafCount(); j++) h = Math.max(h, graph.leafY(j) + 1);
            assertTrue(h > 0 && h <= TreeSpecies.CHERRY.maxHeight() + 3);
            heights[n++] = h;
        }
        Arrays.sort(heights);
        return heights;
    }

    @Test void shelteredTreesCanOvertopTheMarginButWaterloggedGroundReducesTheirHeight() {
        int[] edge = heights(.20, false), deep = heights(.95, false), bog = heights(.95, true);
        int m = edge.length / 2;
        assertTrue(edge[m] + 2 <= deep[m]);
        assertTrue(bog[m] + 1 <= deep[m]);
        assertTrue(deep[deep.length - 1] >= deep[0] + 4);
        assertArrayEquals(deep, heights(.95, false));
    }
}
