package dev.freshgenerator.core.tree;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WetlandTreesTest {
    private static TreeSiteForces site(int x,double bank,double maturity,String biome) {
        return TreeSiteForces.of(new TreeSiteForces.Site(901,x,62,173,biome,0,0,0,.5,.34,75,
                0,bank,.7,.33,.15,0,0,0,0,maturity));
    }

    @Test void waterDepthOffsetsThePropArchAndLimitsFloodedGrowth() {
        for (int i=0;i<32;i++) {
            var bank=site(i,1,.8,"minecraft:mangrove_swamp");
            var pool=site(i,-3,.8,"minecraft:mangrove_swamp");
            assertTrue(pool.stiltLaunch()>bank.stiltLaunch());
            assertTrue(bank.heightLimit(TreeSpecies.MANGROVE)>pool.heightLimit(TreeSpecies.MANGROVE));
            assertEquals(2,site(i,1,.8,"minecraft:plains").stiltLaunch());
        }
    }

    @Test void saplingReplayMatchesPulseGrowthAtEveryAgeAndKeepsHighRoots() {
        int high=0;
        for (int n=0;n<8;n++) {
            var site=site(13*n,-2,.82,"minecraft:mangrove_swamp");
            var solver=new TreeGrowthSolver(TreeSpecies.MANGROVE,site,n);
            for(int age=1;age<=TreeGrowthSolver.MAX_AGE;age++){
                var a=solver.growTo(age);
                var b=new TreeGrowthSolver(TreeSpecies.MANGROVE,site,n).growTo(age);
                assertEquals(a.size(),b.size());
                assertEquals(a.leafCount(),b.leafCount());
                for(int j=0;j<a.size();j++){
                    assertEquals(a.kind(j),b.kind(j));
                    assertEquals(a.x(j),b.x(j)); assertEquals(a.y(j),b.y(j)); assertEquals(a.z(j),b.z(j));
                    assertEquals(a.connections(j),b.connections(j));
                    if(age==TreeGrowthSolver.MAX_AGE && a.kind(j)==TreeVoxelGraph.Kind.ROOT && a.y(j)>=4) high++;
                }
            }
        }
        assertTrue(high>0);
    }
}
