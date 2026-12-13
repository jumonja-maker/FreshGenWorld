package dev.freshgenerator.core.tree;

import dev.freshgenerator.core.ForestStandModel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Regression lock for BUG-H04 and BUG-L02: understory dwarfs never grow thick buttressed trunks, azalea trunks stay
 * bounded (radius <= 5), and all 12 species maintain biologically coherent allometry across all 4 canopy strata. */
class UnderstoryAllometryBoundsTest {
    private static final double FAR = Double.POSITIVE_INFINITY;

    @Test
    void allTwelveSpeciesRespectUnderstoryRadiusButtressAndAzaleaBoundsAcrossAllStrata() {
        long[] seeds = {17L, 4242L, -99123L, 20261212L};
        for (TreeSpecies species : TreeSpecies.values()) {
            for (ForestStandModel.CanopyStratum stratum : ForestStandModel.CanopyStratum.values()) {
                for (long seed : seeds) {
                    var stand = new ForestStandModel.State(
                            0.72, 0.82, 0.85, 0.88,
                            ForestStandModel.StandStage.OLD_GROWTH, stratum);
                    double cohort = stratum == ForestStandModel.CanopyStratum.UNDERSTORY ? 0.12
                            : stratum == ForestStandModel.CanopyStratum.SUBCANOPY ? 0.42 : 0.85;
                    var site = TreeSiteForces.of(new TreeSiteForces.Site(
                            seed, 120, 82, -64, "minecraft:dark_forest",
                            0.0, 0.0, 0.0, 0.25, 0.55, 140.0, FAR, FAR, 0.0,
                            0.75, 0.05, 0.0, 0.0, 0.0, 0.0, cohort, stand));

                    int pulses = stratum == ForestStandModel.CanopyStratum.UNDERSTORY ? 10 : TreeGrowthSolver.MAX_AGE;
                    TreeVoxelGraph g = new TreeGrowthSolver(species, site, seed ^ species.ordinal()).growTo(pulses);
                    assertTrue(g.size() > 0, species + " " + stratum + " produced empty graph");

                    int maxY = 0;
                    int maxTrunkRadius = 0;
                    for (int i = 0; i < g.size(); i++) {
                        if (g.kind(i) != TreeVoxelGraph.Kind.ROOT) {
                            maxY = Math.max(maxY, g.y(i));
                        }
                        if (g.kind(i) == TreeVoxelGraph.Kind.TRUNK) {
                            maxTrunkRadius = Math.max(maxTrunkRadius, g.radius(i));
                        }
                    }

                    if (species == TreeSpecies.AZALEA) {
                        assertTrue(maxTrunkRadius <= 5,
                                "AZALEA trunk exceeded radius 5 (" + maxTrunkRadius + ") in " + stratum);
                    }
                    if (stratum == ForestStandModel.CanopyStratum.UNDERSTORY && maxY <= 7) {
                        assertTrue(g.radius(0) <= 4,
                                species + " UNDERSTORY height=" + maxY + " had oversized base radius=" + g.radius(0));
                        if (site.heightLimit(species) < 13 && species != TreeSpecies.MANGROVE) {
                            assertEquals(0, site.roots(species).length,
                                    species + " UNDERSTORY with heightLimit=" + site.heightLimit(species) + " must not buttress");
                        }
                    }
                    // Also check buttress guard directly for DARK_OAK / PALE_OAK when heightLimit < 13 on flat dry ground.
                    if ((species == TreeSpecies.DARK_OAK || species == TreeSpecies.PALE_OAK) && site.heightLimit(species) < 13) {
                        assertEquals(0, site.roots(species).length, species + " buttressed below heightLimit 13");
                    }
                }
            }
        }
    }
}
