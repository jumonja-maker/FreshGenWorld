package dev.freshgenerator.core.tree;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class TreeSeedlingRegressionTest {
    @Test void freshlyPlantedSeedlingsHaveOneShootAndSupportedRosettes() {
        var site = TreeSiteForces.flat();
        for (var species : TreeSpecies.values()) for (int seed=0; seed<64; seed++) {
            var g = new TreeGrowthSolver(species, site, seed).growToStage(1);
            assertEquals(1, g.size());
            assertEquals(1, g.radius(0));
            assertEquals(TreeVoxelGraph.Kind.TRUNK, g.kind(0));
            assertTrue(g.leafCount() >= 2 && g.leafCount() <= 4);
            for (int i=0; i<g.leafCount(); i++) assertTrue(g.leafDistance(i)>=1 && g.leafDistance(i)<=2);
        }
    }

    @Test void stiltOnUphillSideCannotBlockTheMangroveLeader() {
        var site = TreeSiteForces.of(new TreeSiteForces.Site(3235908462050051404L,-943497,128,12331159,
                "minecraft:forest",-.6233431325993289,-.027348456068190474,-.6853709254509623,
                -.15224338770707935,-.6358589465852411,42.135065415804114,55.01473816489115,
                48.06474217208735,.8949595683041738,.9166692738604791,.6652691705646411,
                -.5641523989803978,.2761394705834399,0,1,.9346898781116124));
        var g = new TreeGrowthSolver(TreeSpecies.MANGROVE,site,5203541211486275437L).growToStage(15);
        int apex=0, rootTips=0;
        for (int i=0; i<g.size(); i++) {
            if (g.kind(i)==TreeVoxelGraph.Kind.TRUNK) apex=Math.max(apex,g.y(i));
            if (g.kind(i)==TreeVoxelGraph.Kind.ROOT && Integer.bitCount(g.connections(i))==1) rootTips++;
        }
        assertTrue(apex>=6, "The old defect stopped the leader at the third block");
        assertTrue(rootTips>=2, "Crown growth must preserve anchored stilts");
        assertTrue(g.leafCount()>0);
        TreeMorphologyCoreTest.verifyLeafDistances(g,"sloping mangrove");
    }
}
