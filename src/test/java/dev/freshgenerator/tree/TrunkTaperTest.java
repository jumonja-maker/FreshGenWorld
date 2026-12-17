package dev.freshgenerator.tree;

import dev.freshgenerator.core.ForestStandModel;
import dev.freshgenerator.core.tree.TreeGrowthSolver;
import dev.freshgenerator.core.tree.TreeSiteForces;
import dev.freshgenerator.core.tree.TreeSpecies;
import dev.freshgenerator.core.tree.TreeVoxelGraph;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TrunkTaperTest {
    private static TreeGrowthSolver oldStand(TreeSpecies species, long seed) {
        String biome = switch (species) {
            case SPRUCE -> "old_growth_spruce_taiga";
            case PINE -> "old_growth_pine_taiga";
            case JUNGLE -> "jungle";
            case PALE_OAK -> "pale_garden";
            case DARK_OAK -> "dark_forest";
            case MANGROVE -> "mangrove_swamp";
            case BIRCH -> "birch_forest";
            case ACACIA -> "savanna";
            case CHERRY -> "cherry_grove";
            default -> "forest";
        };
        var stand = new ForestStandModel.State(.85, .95, 1, .93, ForestStandModel.StandStage.OLD_GROWTH,
                ForestStandModel.CanopyStratum.CODOMINANT);
        var site = new TreeSiteForces.Site(seed, 15, 89, 15, "minecraft:" + biome, 0, 0, 0, .3, .55,
                60, 24, 14, .1, .2, .05, 0, 0, 0, 0, .88, stand);
        return new TreeGrowthSolver(species, TreeSiteForces.of(site), seed);
    }

    @Test void denseCrownsDoNotTurnTheLeaderIntoAColumnOfFullBlocks() {
        boolean sawGiant = false, sawFullBase = false;
        for (var species : TreeSpecies.values()) {
            for (int n = 0; n < 8; n++) {
                var solver = oldStand(species, 6393229714630212995L + n);
                int base = 0;
                for (int stage = 1; stage <= 15; stage++) {
                    var tree = solver.growToStage(stage);
                    assertTrue(tree.size() > 0 && tree.radius(0) >= base, species.name());
                    base = tree.radius(0);
                    for (int i = 1; i < tree.size(); i++) {
                        if (tree.kind(i) == TreeVoxelGraph.Kind.ROOT) continue;
                        assertTrue(tree.radius(i) <= tree.radius(tree.parent(i)), species.name());
                        if (tree.kind(i) != TreeVoxelGraph.Kind.TRUNK) continue;
                        boolean conifer = species == TreeSpecies.SPRUCE || species == TreeSpecies.PINE;
                        if (tree.y(i) >= (conifer ? 3 : 9)) assertTrue(tree.radius(i) < 8, species.name());
                        if (conifer && tree.y(i) >= 24) sawGiant = true;
                    }
                }
                if (base == 8) sawFullBase = true;
            }
        }
        assertTrue(sawGiant && sawFullBase, "Large mature trees must still exist");
    }

    @Test void tropicalTrunksStillProvideFullFacesForCocoa() {
        int bearing = 0;
        for (int n = 0; n < 16; n++) {
            var tree = oldStand(TreeSpecies.JUNGLE, 6393229714630212995L + n).growToStage(15);
            for (int i = 0; i < tree.size(); i++) {
                if (tree.kind(i) == TreeVoxelGraph.Kind.TRUNK && tree.y(i) >= 2 && tree.y(i) <= 13
                        && tree.radius(i) == 8) {
                    bearing++;
                    break;
                }
            }
        }
        assertTrue(bearing >= 8, "Insufficient full-width hosts in mature jungle");
    }

    @Test void adultGrowthLeavesTheTaperAndExistingWoodIntact() {
        for (var species : TreeSpecies.values()) {
            int cap = LivingCrown.adultLimit(species, species.maxHeight());
            int[] profile = {6, 6, 6, 5, 5, 4, 4, 3};
            // More increments than any adult can actually receive.
            for (int step = 0; step < 20; step++) {
                int i = LivingCrown.taperIndex(profile, profile.length, cap);
                if (i < 0) break;
                profile[i]++;
                if (i > 0) assertTrue(profile[i] <= profile[i - 1] && profile[i] < 8);
            }
            assertEquals(Math.max(6, cap), profile[0], species.name());
        }
        assertEquals(-1, LivingCrown.taperIndex(new int[]{8, 8, 7, 7, 6, 6, 6, 5}, 8));
        assertTrue(LivingCrown.adultLimit(TreeSpecies.BIRCH, 30) < LivingCrown.adultLimit(TreeSpecies.OAK, 30));
        assertTrue(LivingCrown.adultLimit(TreeSpecies.AZALEA, 12) <= 5);
    }
}

