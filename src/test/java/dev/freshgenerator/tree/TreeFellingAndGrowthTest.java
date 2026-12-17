package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.*;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Tests the production cut planner with an explicit graph including an adjacent, rooted oak.
 * Fabric registration, real block drops and player tool callbacks are exercised separately in Meteo-zond. */
class TreeFellingAndGrowthTest {
    @BeforeAll static void bootstrap(){SharedConstants.tryDetectVersion();Bootstrap.bootStrap();}
    private static BlockPos p(int x,int y,int z){return new BlockPos(x,y,z);}

    static final class Grove implements TreeFeller.ReadView {
        final Map<BlockPos,TreeFeller.Node> nodes=new HashMap<>();
        final Set<BlockPos> bases=new HashSet<>(), logs=new HashSet<>();
        final Map<BlockPos,Integer> leaf=new HashMap<>();
        void put(BlockPos pos,int radius,boolean stripped,boolean root,Direction... links){
            int mask=0;for(Direction d:links)mask|=1<<d.ordinal();
            nodes.put(pos,new TreeFeller.Node(WoodFamily.OAK,radius,mask,stripped,root,false));
        }
        @Override public TreeFeller.Node wood(BlockPos pos){return nodes.get(pos);}
        @Override public boolean rooted(BlockPos pos,WoodFamily family){return family==WoodFamily.OAK && bases.contains(pos);}
        @Override public int leaf(BlockPos pos){return leaf.getOrDefault(pos,0);}
        @Override public boolean log(BlockPos pos){return logs.contains(pos)||nodes.containsKey(pos);}
    }
    static Grove grove(){
        Grove g=new Grove();
        g.bases.add(p(0,0,0));g.bases.add(p(4,0,0));
        g.put(p(0,0,0),8,false,false,Direction.UP,Direction.WEST,Direction.DOWN);
        g.put(p(-1,0,0),3,false,true,Direction.EAST,Direction.DOWN);
        g.put(p(0,1,0),7,false,false,Direction.DOWN,Direction.UP,Direction.EAST);
        g.put(p(0,2,0),5,false,false,Direction.DOWN);
        g.put(p(1,1,0),3,false,false,Direction.WEST,Direction.EAST);
        g.put(p(2,1,0),2,true,false,Direction.WEST);
        g.put(p(4,0,0),7,false,false,Direction.UP,Direction.DOWN);
        g.put(p(4,1,0),4,false,false,Direction.DOWN);
        g.logs.add(p(-1,1,0)); // A cabin log touching the trunk, with vanilla leaf support.
        g.leaf.put(p(3,1,0),1); // The overlapping portion is directly supported by the surviving oak.
        g.leaf.put(p(1,1,-1),1);g.leaf.put(p(1,1,-2),1);g.leaf.put(p(1,1,-3),1);
        g.leaf.put(p(2,2,0),2); // Player-placed leaf.
        return g;
    }

    @Test void baseCutIncludesRootsAndStrippedWoodButNotOtherTreesOrTheHouse(){
        var g=grove();var cut=TreeFeller.plan(g,p(0,0,0));
        Set<BlockPos> expected=Set.of(p(-1,0,0),p(0,0,0),p(0,1,0),p(0,2,0),p(1,1,0),p(2,1,0));
        assertEquals(expected,cut.wood().keySet());
        assertEquals((9+64+49+25+9+4)/64.0,cut.volume(),1e-9);
        assertEquals(0,cut.foliage().get(p(1,1,-3)),"unsupported leaf must be collected");
        Integer shared=cut.foliage().get(p(3,1,0));
        assertNotNull(shared,"overlap not measured");assertEquals(1,shared.intValue(),"one step from neighbour");
        assertNotEquals(Integer.valueOf(0),cut.foliage().get(p(2,2,0)),"persistent player leaf would be removed");
        assertTrue(TreeFeller.plan(g,p(-1,1,0)).wood().isEmpty(),"a cabin log triggered a tree cut");
    }

    @Test void breakingASideLimbLeavesTheParentTheRootsAndTheOtherLeaderStanding(){
        var g=grove();var cut=TreeFeller.plan(g,p(1,1,0));
        assertEquals(Set.of(p(1,1,0),p(2,1,0)),cut.wood().keySet());
        assertEquals(13/64.0,cut.volume(),1e-9);
        assertEquals(1,cut.foliage().get(p(3,1,0)));
        assertEquals(Set.of(p(-1,0,0)),TreeFeller.plan(g,p(-1,0,0)).wood().keySet(),
                "cutting a single prop root must not remove the standing crown");
    }

    @Test void aLeafBridgeRetainsSixStepsOfSupportedCanopyButNotTheSeventh(){
        var g=new Grove();var cut=p(8,1,0);
        g.bases.add(cut);g.put(cut,6,false,false,Direction.DOWN);
        var other=p(0,1,0);g.bases.add(other);g.put(other,6,false,false,Direction.DOWN);
        for(int i=1;i<=7;i++)g.leaf.put(p(i,1,0),1);
        // The house across an air gap cannot feed the isolated leaf.
        g.leaf.put(p(8,1,1),1);g.logs.add(p(8,1,3));
        var plan=TreeFeller.plan(g,cut);
        assertEquals(4,plan.foliage().get(p(4,1,0)));
        assertEquals(5,plan.foliage().get(p(5,1,0)));
        assertEquals(6,plan.foliage().get(p(6,1,0)));
        assertEquals(0,plan.foliage().get(p(7,1,0)));
        assertEquals(0,plan.foliage().get(p(8,1,1)));
    }

    @Test void aLargeConnectedTreeCannotLeaveAnOrphanAboveTheMiningSpeedScanLimit(){
        var g=new Grove();g.bases.add(p(0,0,0));
        for(int i=0;i<541;i++)g.put(p(0,i,0),4,false,false,Direction.DOWN,Direction.UP);
        var all=TreeFeller.plan(g,p(0,0,0));
        assertEquals(541,all.wood().size());assertEquals(541*.25,all.volume(),1e-9);
        assertEquals(29,TreeFeller.plan(g,p(0,512,0)).wood().size());
    }

    @Test void logRoundingToolDurabilityAndWorkAreBoundedAtBothEnds(){
        assertEquals(0,TreeFeller.logs(.25,false,.6));assertEquals(1,TreeFeller.logs(.25,true,.6));
        assertEquals(5,TreeFeller.logs(4.25,false,.249));
        assertEquals(4,TreeFeller.logs(4.25,false,.251));
        assertEquals(4,TreeFeller.logs(4.0,true,.0));
        for(double v:new double[]{0,.1,.25,.99,1,1.8,7.4,25,100,512}){
            assertEquals(Math.clamp((int)Math.ceil(v*.6),1,16),TreeFeller.wear(v));
            assertEquals(Math.clamp(.35+.85*Math.pow(v,.78),.35,24),TreeFeller.work(v),1e-9);
            for(double u:new double[]{.0,.2,.55,.99999}){
                int n=TreeFeller.logs(v,false,u);
                assertTrue(n>=Math.floor(v) && n<=Math.ceil(v));
            }
        }
    }

    private record Wood(int x,int y,int z,int r,int edges,TreeVoxelGraph.Kind kind) {}
    static Set<Wood> wood(TreeVoxelGraph g){
        var set=new HashSet<Wood>();
        for(int i=0;i<g.size();i++)set.add(new Wood(g.x(i),g.y(i),g.z(i),g.radius(i),g.connections(i),g.kind(i)));
        return set;
    }
    static Map<BlockPos,Integer> leaves(TreeVoxelGraph g){
        var set=new HashMap<BlockPos,Integer>();
        for(int i=0;i<g.leafCount();i++)set.put(p(g.leafX(i),g.leafY(i),g.leafZ(i)),g.leafDistance(i));
        return set;
    }

    @Test void fifteenSoilStagesRetainTheSameGeometryAsTheBufferedPulseSequence(){
        for(var species:TreeSpecies.values()) {
            var site=TreeSiteForces.flat(); long seed=0x58fe681346a7db1L;
            var staged=new TreeGrowthSolver(species,site,seed);
            int previousAge=0,baseRadius=0;
            for(int stage=1;stage<=15;stage++){
                var tree=staged.growToStage(stage);int pulses=TreeGrowthSolver.pulsesForStage(stage);
                var replay=new TreeGrowthSolver(species,site,seed).growTo(pulses);
                assertTrue(pulses>previousAge);previousAge=pulses;
                assertTrue(tree.radius(0)>=baseRadius,species+" base shrank at "+stage);baseRadius=tree.radius(0);
                assertEquals(wood(replay),wood(tree));assertEquals(leaves(replay),leaves(tree));
                if(stage==1){
                    assertEquals(1,tree.size());assertEquals(1,baseRadius);
                    assertTrue(tree.leafCount()>=2 && tree.leafCount()<=4);
                }
            }
            assertEquals(TreeGrowthSolver.MAX_AGE,previousAge);
        }
    }
}

