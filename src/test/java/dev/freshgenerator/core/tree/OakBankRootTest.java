package dev.freshgenerator.core.tree;

import dev.freshgenerator.core.ForestStandModel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OakBankRootTest {
    @Test void surfaceRootsTurnOrEndBeforeFormingABarAcrossTheBank() {
        var stand = new ForestStandModel.State(.9, .95, .92, .9,
                ForestStandModel.StandStage.OLD_GROWTH, ForestStandModel.CanopyStratum.CODOMINANT);
        for (int drop : new int[]{0, 1}) {
            var bank = new TreeGrowthSolver.Space() {
                @Override public int groundY(int x, int z) {
                    return Math.max(Math.abs(x), Math.abs(z)) >= 2 ? -1 - drop : -1;
                }
            };
            int rooted = 0, bent = 0;
            for (int seed = 0; seed < 16; seed++) {
                var site = TreeSiteForces.of(new TreeSiteForces.Site(seed, -1597, 64, 3603, "minecraft:swamp",
                        0, 0, 0, .2, .6, 120, 2, 1, 0, .35, .05, 0, 0, 1, 0, .95, stand));
                var g = new TreeGrowthSolver(TreeSpecies.OAK, site, seed, bank).growTo(TreeGrowthSolver.MAX_AGE);
                for (int i = 0; i < g.size(); i++) {
                    if (g.kind(i) != TreeVoxelGraph.Kind.ROOT) continue;
                    int p = g.parent(i);
                    assertEquals(0, g.y(i));
                    assertEquals(bank.groundY(g.x(i), g.z(i)) + 1, g.y(i));
                    assertEquals(1, Math.abs(g.x(i) - g.x(p)) + Math.abs(g.z(i) - g.z(p)));
                    if (g.kind(p) == TreeVoxelGraph.Kind.TRUNK) {
                        rooted++;
                    } else {
                        int prev = g.parent(p);
                        assertNotEquals(g.x(i) == g.x(p), g.x(p) == g.x(prev));
                        bent++;
                    }
                }
            }
            assertTrue(rooted > 0 && bent > 0, "Expected anchored, bending surface roots at drop " + drop);
        }
    }
}
