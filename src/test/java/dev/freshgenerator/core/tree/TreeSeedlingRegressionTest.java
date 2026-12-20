package dev.freshgenerator.core.tree;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class TreeSeedlingRegressionTest {
    @Test void extraFlushesRespectStageBoundariesAndLeafSupport() {
        var site = TreeSiteForces.flat();
        for (var species : TreeSpecies.values()) {
            var schedules = new java.util.HashSet<Integer>();
            for (int seed = 0; seed < 24; seed++) {
                var solver = new TreeGrowthSolver(species,site,seed);
                int schedule = 0;
                for (int stage = 1; stage <= 15; stage++) {
                    var graph = solver.growToStage(stage);
                    checkSupport(graph);
                    int mid = TreeGrowthSolver.intermediatePulse(species,seed,stage);
                    if (stage == 15) assertEquals(0,mid);
                    if (mid == 0) continue;
                    schedule |= 1 << stage;
                    assertTrue(mid > solver.age() && mid < TreeGrowthSolver.pulsesForStage(stage+1));
                    checkSupport(solver.growTo(mid));
                }
                assertTrue(Integer.bitCount(schedule) >= 8);
                schedules.add(schedule);
            }
            assertTrue(schedules.size() > 1, species.name());
        }
    }

    private static void checkSupport(TreeVoxelGraph g) {
        assertTrue(g.leafCount()>0);
        for (int i=0; i<g.leafCount(); i++) {
            int d=g.leafDistance(i);
            assertTrue(d>=1 && d<=4);
            boolean supported=false;
            for (int side=0; side<6 && !supported; side++) {
                int x=g.leafX(i)+TreeVoxelGraph.DX[side], y=g.leafY(i)+TreeVoxelGraph.DY[side],
                        z=g.leafZ(i)+TreeVoxelGraph.DZ[side];
                int j=g.leafIndexAt(x,y,z);
                supported=d==1 ? g.indexAt(x,y,z)>=0 : j>=0 && g.leafDistance(j)==d-1;
            }
            assertTrue(supported);
        }
    }

    @Test void richSpruceExtendsOneShootBeforeGrowingItsSpire() {
        var site=TreeSiteForces.of(new TreeSiteForces.Site(1,0,72,0,"taiga",0,0,0,.1,.1,128,
                40,12,0,.8,.0,0,0,0,0,.8));
        for (long seed=0;seed<32;seed++) {
            var solver=new TreeGrowthSolver(TreeSpecies.SPRUCE,site,seed);
            var g=solver.growTo(TreeGrowthSolver.intermediatePulse(TreeSpecies.SPRUCE,seed,1));
            for(int i=0;i<g.leafCount();i++)assertTrue(g.leafY(i)<=2);
        }
    }

    @Test void identicalGroundStillAllowsDifferentBirchHeights() {
        var heights=new java.util.HashSet<Integer>();
        for(long seed=0;seed<96;seed++) {
            var g=new TreeGrowthSolver(TreeSpecies.BIRCH,TreeSiteForces.flat(),seed).growToStage(15);
            int high=0;
            for(int i=0;i<g.leafCount();i++)high=Math.max(high,g.leafY(i));
            heights.add(high);
        }
        assertTrue(heights.size()>=2);
    }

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
