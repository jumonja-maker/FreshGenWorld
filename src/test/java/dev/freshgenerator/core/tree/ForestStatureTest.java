package dev.freshgenerator.core.tree;

import dev.freshgenerator.core.ForestEcology;
import dev.freshgenerator.core.ForestGrowth;
import dev.freshgenerator.core.ForestHabitat;
import dev.freshgenerator.core.ForestStandModel;
import dev.freshgenerator.core.GradientNoise;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Paired solver experiments. Same soil, species and micro-site at three distances from open ground.
 * Heights include emitted foliage. No manual old-growth or emergent designation. */
class ForestStatureTest {
    private static final long[] SEEDS = {6393229714630212995L, 4785372427L, -645782536L, 994095786365365L};

    private static TreeSiteForces site(long seed, int i, boolean snowy, double depth, int altitude) {
        int x = 29933 + 49 * (i % 5), z = 54074 + 97 * (i / 5);
        String biome = snowy ? "minecraft:snowy_taiga" : "minecraft:forest";
        double temperature = snowy ? -.54 : .20, moisture = snowy ? .18 : .33, margin = snowy ? -24 : 90;
        var stand = ForestStandModel.evaluate(new ForestStandModel.Inputs(seed, x, altitude, z, biome,
                .08, 0, temperature, moisture, margin, 40, 16, 0, .5, 0, 0, depth, 0));
        var profile = ForestGrowth.sample(seed ^ 0x6F7265737445434FL, x, z, ForestHabitat.familyForBiome(biome),
                new ForestEcology.Site(altitude, altitude - 16, .08, 0, temperature, moisture, 0, .85 * (1 - depth)),
                ForestHabitat.forBiome(biome));
        return TreeSiteForces.of(new TreeSiteForces.Site(seed, x, altitude, z, biome, .08, 0, 0,
                temperature, moisture, margin, 40, 16, 0, .72 * profile.competition() + .1,
                profile.exposure(), 0, 0, 0, 0, profile.cohort(), stand));
    }

    private static int[] heights(TreeSpecies species, boolean snowy, double depth, int altitude) {
        int[] heights = new int[SEEDS.length * 20];
        int n = 0;
        for (long seed : SEEDS) for (int i = 0; i < 20; i++) {
            var site = site(seed, i, snowy, depth, altitude);
            var g = new TreeGrowthSolver(species, site, GradientNoise.mix(seed + i)).growToStage(15);
            int h = 0;
            for (int b = 0; b < g.size(); b++) h = Math.max(h, g.y(b) + 1);
            for (int b = 0; b < g.leafCount(); b++) h = Math.max(h, g.leafY(b) + 1);
            assertTrue(g.leafCount() > 0 && h <= species.maxHeight() + 3);
            heights[n++] = h;
        }
        Arrays.sort(heights);
        return heights;
    }

    @Test void snowyLowlandSprucesFormTallerInteriorWithoutRaisingTheTreeline() {
        int[] edge = heights(TreeSpecies.SPRUCE, true, .20, 89);
        int[] middle = heights(TreeSpecies.SPRUCE, true, .55, 89);
        int[] core = heights(TreeSpecies.SPRUCE, true, .95, 89);
        int[] high = heights(TreeSpecies.SPRUCE, true, .95, 215);
        int m = core.length / 2;
        assertTrue(edge[m] + 2 <= middle[m] && middle[m] + 3 <= core[m]);
        assertTrue(high[m] + 4 <= core[m], "altitude should still constrain cold stands");
        assertTrue(core[core.length * 95 / 100 - 1] >= 25, "no tall spruces in snowy forest");
        assertTrue(core[core.length / 10] < core[m] - 4, "lost lower layer");
    }

    @Test void speciesHaveDistinctStatureOnTheSameInteriorSites() {
        int[] median = new int[TreeSpecies.values().length];
        for (var species : TreeSpecies.values()) {
            int[] h = heights(species, false, .95, 89);
            median[species.ordinal()] = h[h.length / 2];
        }
        assertTrue(median[TreeSpecies.SPRUCE.ordinal()] >= median[TreeSpecies.PINE.ordinal()] + 3);
        assertTrue(median[TreeSpecies.POPLAR.ordinal()] >= median[TreeSpecies.BIRCH.ordinal()] + 3);
        assertTrue(median[TreeSpecies.OAK.ordinal()] > median[TreeSpecies.BIRCH.ordinal()]);
        assertTrue(median[TreeSpecies.JUNGLE.ordinal()] >= median[TreeSpecies.DARK_OAK.ordinal()] + 2);
        assertTrue(median[TreeSpecies.AZALEA.ordinal()] < median[TreeSpecies.CHERRY.ordinal()]);
        assertTrue(median[TreeSpecies.ACACIA.ordinal()] < median[TreeSpecies.MANGROVE.ordinal()]);
    }

    @Test void everyStageMatchesReplayIncludingAllBranchesAndLeafSupport() {
        for (var species : TreeSpecies.values()) {
            boolean boreal = species == TreeSpecies.SPRUCE || species == TreeSpecies.PINE;
            var site = site(SEEDS[0], 0, boreal, .95, 89);
            var live = new TreeGrowthSolver(species, site, SEEDS[0]);
            for (int stage = 1; stage <= 15; stage++) {
                var replay = new TreeGrowthSolver(species, site, SEEDS[0]).growToStage(stage);
                var graph = live.growToStage(stage);
                assertEquals(TreeMorphologyCoreTest.snapshot(replay), TreeMorphologyCoreTest.snapshot(graph),
                        species + " at stage " + stage);
                TreeMorphologyCoreTest.verifyLeafDistances(graph, species + " at stage " + stage);
            }
        }
    }
}
