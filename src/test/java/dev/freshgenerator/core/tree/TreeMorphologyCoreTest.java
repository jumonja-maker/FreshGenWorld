package dev.freshgenerator.core.tree;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static dev.freshgenerator.core.tree.TreeVoxelGraph.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

/** These checks measure emitted voxels. Changing a target height or a label alone cannot satisfy them. */
class TreeMorphologyCoreTest {
    private static final long[] SEEDS = {157, -73193, 6593509349221L, Long.MIN_VALUE + 197};
    private static final int[][] FACES = {{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
    private static final double FAR = Double.POSITIVE_INFINITY;

    record Cell(int x, int y, int z) {
        Cell step(int[] face) { return new Cell(x + face[0], y + face[1], z + face[2]); }
        int distance(Cell b) { return Math.abs(x-b.x) + Math.abs(y-b.y) + Math.abs(z-b.z); }
    }

    static TreeSiteForces site(long seed, String biome, double uphillX, double temp, double moisture,
                               double snowMargin, double aquifer, double crowd, double exposure) {
        return TreeSiteForces.of(new TreeSiteForces.Site(seed, 96, 100, -48, biome, uphillX, 0,
                0, temp, moisture, snowMargin, FAR, FAR, aquifer, crowd, exposure, 0, 0, 0, 0, 0.82));
    }

    static TreeSiteForces meadow(long seed, double crowd) {
        return site(seed, "minecraft:meadow", 0, 0.28, 0.5, 110, 0, crowd, 0.1);
    }

    static Cell wood(TreeVoxelGraph g, int i) { return new Cell(g.x(i),g.y(i),g.z(i)); }
    static Cell leaf(TreeVoxelGraph g, int i) { return new Cell(g.leafX(i),g.leafY(i),g.leafZ(i)); }
    static TreeVoxelGraph grown(TreeSpecies species, TreeSiteForces site, long seed) {
        return new TreeGrowthSolver(species, site, seed).growTo(TreeGrowthSolver.MAX_AGE);
    }

    /** Independent multi-source flood, through the emitted leaves only. Air cannot carry leaf support. */
    static void verifyLeafDistances(TreeVoxelGraph g, String id) {
        Map<Cell,Integer> remaining = new HashMap<>();
        Map<Cell,Integer> actual = new HashMap<>();
        var frontier = new ArrayDeque<Cell>();
        for (int i=0; i<g.size(); i++) {
            Cell p = wood(g,i);
            assertNull(actual.put(p,0), id + " duplicate wood " + p);
            frontier.add(p);
        }
        for (int i=0; i<g.leafCount(); i++) {
            Cell p = leaf(g,i);
            assertFalse(actual.containsKey(p), id + " wood overlapped by leaf " + p);
            assertNull(remaining.put(p,g.leafDistance(i)), id + " duplicate leaf " + p);
        }
        while (!frontier.isEmpty()) {
            Cell p=frontier.remove();
            int next=actual.get(p)+1;
            for (int[] d:FACES) {
                Cell q=p.step(d);
                Integer claimed=remaining.remove(q);
                if (claimed==null) continue;
                assertEquals(next, claimed.intValue(), id + " wrong leaf distance " + q);
                assertTrue(next<=4, id + " remote leaves " + q);
                actual.put(q,next);
                frontier.add(q);
            }
        }
        assertTrue(remaining.isEmpty(), ()->id+" leaf islands "+remaining);
    }

    @Test void allSpeciesHaveConnectedAcyclicTaperedWoodAndExactLeafDistances() {
        assertEquals(12,TreeSpecies.values().length);
        for (TreeSpecies species:TreeSpecies.values()) for (long seed:SEEDS) {
            var g=grown(species,meadow(seed,0.35),seed);
            String id=species+"/"+seed;
            assertTrue(g.size()>3 && g.leafCount()>4,id);
            assertTrue(species.alpha()>=2 && species.alpha()<=2.25,id);
            assertEquals(new Cell(0,0,0),wood(g,0),id);
            assertEquals(-1,g.parent(0),id);
            int[] expectedEdges=new int[g.size()];
            for (int i=0;i<g.size();i++) {
                Cell p=wood(g,i);
                assertEquals(i,g.indexAt(p.x,p.y,p.z),id);
                assertTrue(g.radius(i)>=1 && g.radius(i)<=(g.kind(i)==ROOT?6:8),id);
                assertTrue(Math.abs(p.x)<=14 && Math.abs(p.z)<=14,id);
                if (i==0) continue;
                int parent=g.parent(i);
                assertTrue(parent>=0 && parent<g.size(),id);
                assertEquals(1,p.distance(wood(g,parent)),id+" gap");
                Cell origin=wood(g,parent);
                int d=p.y<origin.y?0:p.y>origin.y?1:p.z<origin.z?2:p.z>origin.z?3:p.x<origin.x?4:5;
                expectedEdges[parent]|=1<<d; expectedEdges[i]|=1<<(d^1);
                if (g.kind(i)!=ROOT)
                    assertTrue(g.radius(i)<=g.radius(parent),id+" thickened away from base at "+p);
                int n=i, guard=g.size();
                while(n!=0 && guard-->0) n=g.parent(n);
                assertEquals(0,n,id+" parent cycle");
            }
            for(int i=0;i<g.size();i++)
                assertEquals(expectedEdges[i],g.connections(i),id+" missing or spurious joint at "+wood(g,i));
            verifyLeafDistances(g,id);
        }
    }

    /** Bounding-box porosity alone can accept a perfect ball, so also test mirror symmetry of its mask. */
    @Test void allTwelveLeafMasksArePorousAsymmetricAndVaryWithSeed() {
        for (TreeSpecies species:TreeSpecies.values()) {
            Set<Set<Cell>> masks=new HashSet<>();
            for(long seed:SEEDS) {
                var g=grown(species,meadow(seed,0.35),seed);
                Set<Cell> cells=new HashSet<>();
                for(int i=0;i<g.leafCount();i++) cells.add(leaf(g,i));
                int xmin=cells.stream().mapToInt(Cell::x).min().orElseThrow();
                int xmax=cells.stream().mapToInt(Cell::x).max().orElseThrow();
                int ymin=cells.stream().mapToInt(Cell::y).min().orElseThrow();
                int ymax=cells.stream().mapToInt(Cell::y).max().orElseThrow();
                int zmin=cells.stream().mapToInt(Cell::z).min().orElseThrow();
                int zmax=cells.stream().mapToInt(Cell::z).max().orElseThrow();
                // Count crown windows *inside occupied leaf rows*, excluding woody cells and the empty box corners.
                int gaps=0, airOrLeaves=0, unpaired=0;
                for(int y=ymin;y<=ymax;y++) for(int z=zmin;z<=zmax;z++) {
                    int lo=xmax+1,hi=xmin-1;
                    for(int x=xmin;x<=xmax;x++) if(cells.contains(new Cell(x,y,z))){lo=Math.min(lo,x);hi=Math.max(hi,x);}
                    for(int x=lo;x<=hi;x++) if(g.indexAt(x,y,z)<0) {
                        airOrLeaves++;
                        if(!cells.contains(new Cell(x,y,z))) gaps++;
                    }
                }
                for(Cell c:cells)
                    if(!cells.contains(new Cell(xmin+xmax-c.x,c.y,c.z)) ||
                       !cells.contains(new Cell(c.x,c.y,zmin+zmax-c.z))) unpaired++;
                String id=species+"/"+seed;
                assertTrue(gaps>0 && gaps>=airOrLeaves*0.04,id+" gaps="+gaps+"/"+airOrLeaves);
                assertTrue(unpaired>=cells.size()*0.08,id+" bilateral mask");
                assertTrue(xmax>xmin && ymax>ymin && zmax>zmin,id);
                assertTrue(masks.add(cells),id+" identical crown on different seeds");
            }
        }
    }

    static int top(TreeVoxelGraph g) {
        int y=0;
        for(int i=0;i<g.size();i++) if(g.kind(i)!=ROOT) y=Math.max(y,g.y(i));
        return y;
    }

    static double centroid(TreeVoxelGraph g, double dirX, double dirZ) {
        double s=0;
        for(int i=0;i<g.leafCount();i++) s+=dirX*g.leafX(i)+dirZ*g.leafZ(i);
        return s/g.leafCount();
    }

    static int span(TreeVoxelGraph g) {
        int xmin=999,xmax=-999,zmin=999,zmax=-999;
        for(int i=0;i<g.leafCount();i++){
            xmin=Math.min(xmin,g.leafX(i)); xmax=Math.max(xmax,g.leafX(i));
            zmin=Math.min(zmin,g.leafZ(i)); zmax=Math.max(zmax,g.leafZ(i));
        }
        return xmax-xmin+zmax-zmin;
    }

    static int lowestLimb(TreeVoxelGraph g) {
        int low=Integer.MAX_VALUE;
        for(int i=1;i<g.size();i++){
            int p=g.parent(i);
            if(g.kind(i)==BRANCH && g.kind(p)==TRUNK) low=Math.min(low,g.y(p));
        }
        assertNotEquals(Integer.MAX_VALUE,low,"tree has no laterals");
        return low;
    }

    @Test void closedStandShedsLowerLimbsAndMeadowKeepsABroadLowCrown() {
        int crowdedWidth=0, openWidth=0;
        for(long seed:SEEDS) {
            var open=grown(TreeSpecies.OAK,meadow(seed,0.1),seed);
            var dense=grown(TreeSpecies.OAK,meadow(seed,0.85),seed);
            int openFork=lowestLimb(open),denseFork=lowestLimb(dense);
            assertTrue(denseFork*2>=top(dense)-1,"seed "+seed+" first fork "+denseFork+" of "+top(dense));
            assertTrue(openFork<denseFork && openFork*2<top(open),"low branches on an open-grown oak");
            crowdedWidth+=span(dense); openWidth+=span(open);
        }
        assertTrue(openWidth>crowdedWidth,"paired total widths "+openWidth+" / "+crowdedWidth);
    }

    @Test void aNewlyShadedScaffoldIsShedWithoutLeavingAFloatingSubtree() {
        long seed=SEEDS[0];
        var site=meadow(seed,.85);
        int shadeBelow=(int)Math.ceil(.70*site.heightLimit(TreeSpecies.OAK));
        class Clearing implements TreeGrowthSolver.Space {
            boolean shaded;
            @Override public int light(int x,int y,int z){return shaded && y<shadeBelow?0:15;}
        }
        var clearing=new Clearing();
        var tree=new TreeGrowthSolver(TreeSpecies.OAK,site,seed,clearing);
        var young=tree.growTo(28);
        Set<Cell> low=new HashSet<>();
        for(int i=1;i<young.size();i++)
            if(young.kind(i)==BRANCH && young.kind(young.parent(i))==TRUNK && young.y(i)<shadeBelow)
                low.add(wood(young,i));
        assertFalse(low.isEmpty(),"no low scaffold present before shading");
        clearing.shaded=true;
        var old=tree.growTo(TreeGrowthSolver.MAX_AGE);
        for(Cell p:low) assertEquals(-1,old.indexAt(p.x,p.y,p.z),"shaded limb retained "+p);
        assertTrue(old.leafCount()>0,"upper crown died");
        verifyLeafDistances(old,"after pruning");
    }

    @Test void reversingGradeReversesBasalSweepCrownOffsetAndDownslopeRoots() {
        for(long seed:SEEDS) {
            double paired=0;
            for(int side:new int[]{-1,1}) {
                var forces=site(seed,"minecraft:meadow",-side*.7,0.25,.55,100,0,.25,.1);
                var g=new TreeGrowthSolver(TreeSpecies.OAK,forces,seed,new TreeGrowthSolver.Space() {
                    @Override public int groundY(int x,int z) {return -1-(int)Math.round(.7*side*x);}
                }).growTo(TreeGrowthSolver.MAX_AGE);
                boolean swept=false, strut=false;
                for(int i=1;i<g.size();i++){
                    if(g.kind(i)==TRUNK && g.y(i)<=Math.ceil(top(g)*.35) && side*g.x(i)>0) swept=true;
                    if(g.kind(i)==ROOT && side*g.x(i)>0 && g.y(i)<0) strut=true;
                }
                assertTrue(swept,"vertical basal trunk, seed "+seed+" downhill sign "+side);
                assertTrue(strut,"missing downslope anchorage, seed "+seed+" downhill sign "+side);
                paired+=centroid(g,side,0);
            }
            assertTrue(paired>0,"paired crown offset uphill, seed "+seed);
        }
    }

    @Test void groundwaterIncreasesRealizedDrylandHeightAndWindShortensSnowlineTrees() {
        int water=0,dry=0;
        for(long seed:SEEDS) {
            var upland=site(seed,"freshgenerator:dry_woodland",0,.65,-.8,90,0,.25,.2);
            var gallery=site(seed,"freshgenerator:dry_woodland",0,.65,-.8,90,.9,.25,.2);
            int a=top(grown(TreeSpecies.ACACIA,upland,seed)), b=top(grown(TreeSpecies.ACACIA,gallery,seed));
            assertTrue(b>=a,"seed "+seed+" wet/dry "+b+"/"+a);
            dry+=a;water+=b;
            var alpine=site(seed,"freshgenerator:alpine_heath",0,-.5,.15,1,0,.35,.95);
            var low=meadow(seed,.35);
            assertTrue(top(grown(TreeSpecies.SPRUCE,alpine,seed))<top(grown(TreeSpecies.SPRUCE,low,seed)),
                    "exposed snowline spruce did not shorten, seed "+seed);
        }
        assertTrue(water>dry*1.15,"paired wet/dry heights "+water+"/"+dry);
    }

    @Test void ascendingLateralsCannotOccupyTheUnobstructedLeadersNextVoxel() {
        for(long seed:SEEDS) for(var species:new TreeSpecies[]{TreeSpecies.BIRCH,TreeSpecies.POPLAR}) {
            var site=meadow(seed,.35);
            int limit=site.heightLimit(species);
            var g=grown(species,site,seed);
            int leader=IntStream.range(0,g.size()).filter(i->g.kind(i)==TRUNK).map(g::y).max().orElseThrow();
            assertTrue(leader>=.8*(limit-1),species+"/"+seed+" leader stopped at "+leader+" of "+limit);
        }
    }

    @Test void bareCliffAndAnUnanchoredOriginRejectTheSeedling() {
        var site=meadow(157,.35);
        for(var space:new TreeGrowthSolver.Space[]{
                new TreeGrowthSolver.Space() {
                    @Override public boolean anchor(int x,int y,int z) {return false;}
                },
                new TreeGrowthSolver.Space() {
                    @Override public int groundY(int x,int z) {return x>0?-6:-1;}
                }}) {
            var g=new TreeGrowthSolver(TreeSpecies.OAK,site,157,space).growTo(TreeGrowthSolver.MAX_AGE);
            assertEquals(0,g.size());assertEquals(0,g.leafCount());
        }
    }

    @Test void bannerTreesBiasActualLeafMassDownwindOnExposedRidges() {
        double sum=0;
        for(long seed:SEEDS) {
            var ridge=site(seed,"minecraft:windswept_forest",0,.15,.45,75,0,.3,.92);
            assertEquals(TreeEcotype.FLAGGED,ridge.ecotype(TreeSpecies.PINE));
            var g=grown(TreeSpecies.PINE,ridge,seed);
            sum+=centroid(g,ridge.windX(),ridge.windZ());
        }
        assertTrue(sum>SEEDS.length*.5,"mean downwind offset "+sum/SEEDS.length+" blocks");
    }

    @Test void poplarColoursFollowClimateAndFormLocalPatches() {
        Set<TreeSiteForces.PoplarPalette> palettes=new HashSet<>();
        int warm=0,cold=0,localChanges=0,total=0;
        for(long seed:SEEDS) {
            TreeSiteForces.PoplarPalette last=null;
            for(int x=-128;x<=128;x++){
                var mild=TreeSiteForces.of(new TreeSiteForces.Site(seed,x,68,31,"minecraft:dappled_forest",
                        0,0,0,.7,.7,100,2,1,0,.35,.1,0,0,0,0,.65)).poplarPalette(.45,.6);
                var high=TreeSiteForces.of(new TreeSiteForces.Site(seed,x,184,31,"minecraft:dappled_forest",
                        0,0,0,-.6,.35,2,FAR,FAR,0,.35,.35,0,0,0,0,.65)).poplarPalette(.45,.6);
                var mid=TreeSiteForces.of(new TreeSiteForces.Site(seed,x,105,31,"minecraft:dappled_forest",
                        0,0,0,.05,.45,65,FAR,FAR,0,.35,.2,0,0,0,0,.65)).poplarPalette(.45,.6);
                palettes.add(mild);palettes.add(high);palettes.add(mid);
                if(mild==TreeSiteForces.PoplarPalette.YELLOW) warm++;
                if(high==TreeSiteForces.PoplarPalette.RED) cold++;
                if(last!=null && last!=mid) localChanges++;
                last=mid; total++;
            }
        }
        assertEquals(Set.of(TreeSiteForces.PoplarPalette.values()),palettes);
        assertTrue(warm>total*.65 && cold>total*.65,"warm yellow="+warm+" cold red="+cold+" of "+total);
        assertTrue(localChanges>0 && localChanges<total/6,"patch boundaries crossed "+localChanges+" of "+total);
    }

    record Node(Cell p, int parent,int radius,TreeVoxelGraph.Kind kind,int connections) {}
    record Snapshot(java.util.List<Node> nodes,Map<Cell,Integer> leaves) {}
    static Snapshot snapshot(TreeVoxelGraph g) {
        var nodes=IntStream.range(0,g.size()).mapToObj(i->new Node(wood(g,i),g.parent(i),g.radius(i),g.kind(i),g.connections(i))).toList();
        Map<Cell,Integer> leaves=new HashMap<>();
        for(int i=0;i<g.leafCount();i++) leaves.put(leaf(g,i),g.leafDistance(i));
        return new Snapshot(nodes,leaves);
    }

    @Test void acceleratedAndIncrementalGrowthAgreeEvenAcrossParallelSeedOrder() {
        var expected=IntStream.range(0,SEEDS.length).mapToObj(i->{
            long seed=SEEDS[i];
            return snapshot(grown(TreeSpecies.BIRCH,meadow(seed,.35),seed));
        }).toList();
        IntStream.range(0,SEEDS.length).parallel().forEach(k->{
            int i=SEEDS.length-1-k;long seed=SEEDS[i];
            var live=new TreeGrowthSolver(TreeSpecies.BIRCH,meadow(seed,.35),seed);
            int young=live.graph().size();
            while(live.age()<TreeGrowthSolver.MAX_AGE) {
                int before=live.age();
                live.pulse();
                assertEquals(before+1,live.age(),"growth stalled / skipped");
            }
            assertTrue(live.graph().size()>young);
            assertEquals(expected.get(i),snapshot(live.graph()),"seed "+seed);
        });
    }

    @Test void reachableForeignSameFamilyWoodGetsOneBlockOfSeparation() {
        long seed=SEEDS[0];
        var site=meadow(seed,.1);
        var unimpeded=grown(TreeSpecies.OAK,site,seed);
        // Place a plane of foreign wood immediately beyond the widest positive-x branch.
        int edge=0;
        for(int i=0;i<unimpeded.size();i++) if(unimpeded.kind(i)==BRANCH) edge=Math.max(edge,unimpeded.x(i));
        assertTrue(edge>1);
        final int wallX=edge+1;
        var g=new TreeGrowthSolver(TreeSpecies.OAK,site,seed,new TreeGrowthSolver.Space() {
            @Override public int foreignBranchDistance(int x,int y,int z){ return Math.abs(x-wallX); }
        }).growTo(TreeGrowthSolver.MAX_AGE);
        for(int i=0;i<g.size();i++) assertTrue(g.x(i)<wallX-1,"shyness violation at "+wood(g,i));
    }

    @Test void sprucesCoverWhorlsWithNeedlesAndFlatSlenderSpeciesAvoidSpiderRoots() {
        for (long seed : SEEDS) {
            var spruce = grown(TreeSpecies.SPRUCE, meadow(seed, .35), seed);
            int topY = top(spruce);
            int spireLeaves = 0, coveredBranches = 0, totalBranches = 0;
            for (int i = 0; i < spruce.leafCount(); i++) if (spruce.leafY(i) > topY) spireLeaves++;
            for (int i = 0; i < spruce.size(); i++) {
                if (spruce.kind(i) != BRANCH) continue;
                totalBranches++;
                if (spruce.leafIndexAt(spruce.x(i), spruce.y(i) + 1, spruce.z(i)) >= 0
                        || spruce.indexAt(spruce.x(i), spruce.y(i) + 1, spruce.z(i)) >= 0) coveredBranches++;
            }
            assertTrue(spireLeaves >= 1, "spruce missing conical spire peak, seed " + seed);
            assertTrue(totalBranches > 0 && coveredBranches >= totalBranches * 0.70,
                    "exposed naked spruce branches: " + coveredBranches + "/" + totalBranches);

            for (var slender : new TreeSpecies[]{TreeSpecies.BIRCH, TreeSpecies.POPLAR, TreeSpecies.ACACIA}) {
                var flatTree = grown(slender, meadow(seed, .35), seed);
                long roots = IntStream.range(0, flatTree.size()).filter(i -> flatTree.kind(i) == ROOT).count();
                assertEquals(0, roots, slender + " grew surface roots on flat dry meadow, seed " + seed);
            }
            var poplar = grown(TreeSpecies.POPLAR, meadow(seed, .35), seed);
            assertTrue(poplar.size() <= 68, "poplar wood chimney bloat: " + poplar.size() + " voxels, seed " + seed);
        }
    }

    @Test void orthotropicClearBolesHaveZeroHorizontalZJogsOnGentleGround() {
        TreeSpecies[] orthotropic = {
                TreeSpecies.BIRCH, TreeSpecies.POPLAR, TreeSpecies.SPRUCE,
                TreeSpecies.PINE, TreeSpecies.JUNGLE
        };
        for (TreeSpecies species : orthotropic) {
            assertFalse(species.decurrent(), species + " must be excurrent/orthotropic");
            for (long seed : SEEDS) {
                for (double crowd : new double[]{0.15, 0.75}) {
                    var g = grown(species, meadow(seed, crowd), seed);
                    int firstBranchY = lowestLimb(g);
                    for (int i = 0; i < g.size(); i++) {
                        if (g.kind(i) == TRUNK && g.y(i) < firstBranchY) {
                            assertEquals(0, g.x(i), species + " Z-jog X on clear bole at y=" + g.y(i) + " seed=" + seed);
                            assertEquals(0, g.z(i), species + " Z-jog Z on clear bole at y=" + g.y(i) + " seed=" + seed);
                        }
                    }
                }
            }
        }
    }

    @Test void decurrentBroadleavesGrowThickTaperingStructuralBoughsNotUniformTwigs() {
        TreeSpecies[] broadleaves = {
                TreeSpecies.OAK, TreeSpecies.DARK_OAK, TreeSpecies.PALE_OAK,
                TreeSpecies.CHERRY, TreeSpecies.ACACIA, TreeSpecies.MANGROVE
        };
        for (TreeSpecies species : broadleaves) {
            int maxSeenBranchR = 0;
            int treesWithStoutBoughs = 0;
            for (long seed : SEEDS) {
                var g = grown(species, meadow(seed, 0.18), seed);
                int treeMaxBranchR = 0;
                boolean sawMidBranch = false, sawTipTwig = false;
                for (int i = 0; i < g.size(); i++) {
                    if (g.kind(i) != BRANCH) continue;
                    int r = g.radius(i);
                    treeMaxBranchR = Math.max(treeMaxBranchR, r);
                    if (r >= 2) sawMidBranch = true;
                    if (r == 1) sawTipTwig = true;
                }
                assertTrue(sawMidBranch && sawTipTwig, species + "/" + seed + " lacked multi-radius branch taper");
                if (treeMaxBranchR >= 3) treesWithStoutBoughs++;
                maxSeenBranchR = Math.max(maxSeenBranchR, treeMaxBranchR);
            }
            assertTrue(treesWithStoutBoughs >= 3,
                    species + " branches degenerated into thin r<=2 twigs (stout count=" + treesWithStoutBoughs + ")");
            if (species == TreeSpecies.OAK || species == TreeSpecies.DARK_OAK || species == TreeSpecies.PALE_OAK) {
                assertTrue(maxSeenBranchR >= 4,
                        species + " primary scaffold boughs never reached r>=4 (max=" + maxSeenBranchR + ")");
            }
        }
    }

    @Test void nonMangroveRootsNeverHoverOverEmptyAirLikeStools() {
        var oldState = new dev.freshgenerator.core.ForestStandModel.State(
                0.90, 0.95, 0.92, 0.90,
                dev.freshgenerator.core.ForestStandModel.StandStage.OLD_GROWTH,
                dev.freshgenerator.core.ForestStandModel.CanopyStratum.EMERGENT);
        for (TreeSpecies species : TreeSpecies.values()) {
            if (species == TreeSpecies.MANGROVE) continue;
            for (long seed : SEEDS) {
                // Test flat swamp/fen, steep slope (0.65), and old-growth giant sites.
                TreeSiteForces[] sites = {
                        TreeSiteForces.of(new TreeSiteForces.Site(seed, 40, 68, -20, "minecraft:swamp",
                                0, 0, 0, .2, .6, 120, 2, 1, 0, .35, .05, 0, 0, 1, 0, .75)),
                        TreeSiteForces.of(new TreeSiteForces.Site(seed, 40, 110, -20, "minecraft:forest",
                                -0.65, 0, 0, .2, .45, 110, FAR, FAR, 0, .55, .10, 0, 0, 0, 0, .80)),
                        TreeSiteForces.of(new TreeSiteForces.Site(seed, 40, 84, -20, "minecraft:forest",
                                0, 0, -0.25, .25, .45, 120, 16, 4, 0, .72, .05, 0, 0, 0, 0, .88, oldState))
                };
                for (TreeSiteForces sf : sites) {
                    final double slopeX = sf.site().gx();
                    TreeGrowthSolver.Space terrain = new TreeGrowthSolver.Space() {
                        @Override public int groundY(int x, int z) { return -1 + (int) Math.round(slopeX * x); }
                    };
                    var g = new TreeGrowthSolver(species, sf, seed, terrain).growTo(TreeGrowthSolver.MAX_AGE);
                    for (int i = 0; i < g.size(); i++) {
                        if (g.kind(i) != ROOT) continue;
                        int x = g.x(i), y = g.y(i), z = g.z(i);
                        int gy = terrain.groundY(x, z);
                        if (y > gy + 1) {
                            int below = g.indexAt(x, y - 1, z);
                            assertTrue(below >= 0 && (g.kind(below) == ROOT || g.kind(below) == TRUNK),
                                    species + " floating stool root at (" + x + "," + y + "," + z + ") ground=" + gy);
                        }
                    }
                }
            }
        }
    }

    @Test void oldGrowthCoresReachRealWorldToweringScaleWithHighClearBoleWhileEdgesStayCompact() {
        var oldEmergent = new dev.freshgenerator.core.ForestStandModel.State(
                0.92, 0.96, 0.94, 0.92,
                dev.freshgenerator.core.ForestStandModel.StandStage.OLD_GROWTH,
                dev.freshgenerator.core.ForestStandModel.CanopyStratum.EMERGENT);
        var edgeYoung = new dev.freshgenerator.core.ForestStandModel.State(
                0.45, 0.15, 0.50, 0.18,
                dev.freshgenerator.core.ForestStandModel.StandStage.INITIATION,
                dev.freshgenerator.core.ForestStandModel.CanopyStratum.CODOMINANT);

        for (long seed : SEEDS) {
            var oldSite = TreeSiteForces.of(new TreeSiteForces.Site(seed, 96, 86, -48, "minecraft:forest",
                    0, 0, -0.3, 0.25, 0.50, 120, 14, 4, 0.2, 0.78, 0.05, 0, 0, 0, 0, 0.90, oldEmergent));
            var edgeSite = TreeSiteForces.of(new TreeSiteForces.Site(seed, 96, 86, -48, "minecraft:plains",
                    0, 0, 0.0, 0.20, 0.20, 120, FAR, FAR, 0.0, 0.12, 0.10, 0, 0, 0, 0, 0.55, edgeYoung));

            var giantOak = grown(TreeSpecies.OAK, oldSite, seed);
            var edgeOak = grown(TreeSpecies.OAK, edgeSite, seed);
            var giantSpruce = grown(TreeSpecies.SPRUCE, oldSite, seed);
            var giantPine = grown(TreeSpecies.PINE, oldSite, seed);
            var giantJungle = grown(TreeSpecies.JUNGLE, oldSite, seed);

            assertTrue(top(giantOak) >= 23, "old-growth oak too short: " + top(giantOak));
            assertTrue(lowestLimb(giantOak) >= 10, "old-growth oak clear bole too low: " + lowestLimb(giantOak));
            assertTrue(top(edgeOak) <= 16, "forest-edge oak too tall: " + top(edgeOak));
            int minEdgeLeafY = IntStream.range(0, edgeOak.leafCount()).map(edgeOak::leafY).min().orElse(0);
            assertTrue(minEdgeLeafY >= 3, "open oak leaf skirt blocks player headroom: minLeafY=" + minEdgeLeafY);

            assertTrue(top(giantSpruce) >= 30, "old-growth spruce too short: " + top(giantSpruce));
            assertTrue(top(giantPine) >= 26 && lowestLimb(giantPine) >= 13,
                    "old-growth pine height/bole: " + top(giantPine) + "/" + lowestLimb(giantPine));
            assertTrue(top(giantJungle) >= 32, "emergent jungle too short: " + top(giantJungle));
        }
    }

    @Test void steepSlopePistolButtNeverThrowsInvalidEdgeWhenDownslopeStepIsBlocked() {
        for (long seed : SEEDS) {
            var steep = site(seed, "minecraft:forest", -0.80, 0.20, 0.45, 110, 0, 0.55, 0.10);
            var blocked = new TreeGrowthSolver.Space() {
                @Override public int groundY(int x, int z) { return -1 - (int) Math.round(0.80 * x); }
                @Override public boolean canGrow(int x, int y, int z) { return !(x == 1 && y == 1 && z == 0); }
            };
            var g = new TreeGrowthSolver(TreeSpecies.OAK, steep, seed, blocked).growTo(TreeGrowthSolver.MAX_AGE);
            assertTrue(g.size() > 3 && g.leafCount() > 4, "blocked steep slope tree failed: seed=" + seed);
            verifyLeafDistances(g, "blocked-slope-" + seed);
        }
    }

    @Test void canopyStalledSubordinateTreesSpreadLateralSubcanopyInsteadOfBranchlessPoles() {
        TreeSpecies[] forest = {TreeSpecies.OAK, TreeSpecies.DARK_OAK, TreeSpecies.BIRCH, TreeSpecies.CHERRY, TreeSpecies.PINE};
        var overheadBough = new TreeGrowthSolver.Space() {
            @Override public int foreignBranchDistance(int x, int y, int z) { return y >= 7 ? 1 : 8; }
        };
        for (TreeSpecies sp : forest) {
            for (long seed : SEEDS) {
                var g = new TreeGrowthSolver(sp, meadow(seed, 0.55), seed, overheadBough).growTo(24);
                int branchNodes = 0, maxSpan = 0;
                for (int i = 0; i < g.size(); i++) {
                    if (g.kind(i) == ROOT) continue;
                    if (g.kind(i) == BRANCH) branchNodes++;
                    maxSpan = Math.max(maxSpan, Math.max(Math.abs(g.x(i)), Math.abs(g.z(i))));
                }
                assertTrue(branchNodes >= 4 && maxSpan >= 2,
                        sp + "/" + seed + " stalled into branchless pole: branches=" + branchNodes + " span=" + maxSpan);
                verifyLeafDistances(g, "subcanopy-" + sp + "-" + seed);
            }
        }
    }

    @Test void sympodialCrownForksTaperSmoothlyWithoutClubToTwigCliffs() {
        TreeSpecies[] sympodial = {TreeSpecies.OAK, TreeSpecies.DARK_OAK, TreeSpecies.CHERRY, TreeSpecies.PALE_OAK, TreeSpecies.ACACIA};
        for (TreeSpecies sp : sympodial) {
            for (long seed : SEEDS) {
                var g = grown(sp, meadow(seed, 0.25), seed);
                int apex = 0;
                for (int i = 1; i < g.size(); i++) {
                    if (g.kind(i) == TRUNK && g.y(i) >= g.y(apex)) apex = i;
                }
                int maxChildBranchR = 0;
                for (int i = 1; i < g.size(); i++) {
                    if (g.kind(i) == BRANCH && g.parent(i) >= 0 && g.kind(g.parent(i)) == TRUNK
                            && g.y(g.parent(i)) >= g.y(apex) - 1) {
                        maxChildBranchR = Math.max(maxChildBranchR, g.radius(i));
                    }
                }
                if (maxChildBranchR > 0) {
                    int jump = g.radius(apex) - maxChildBranchR;
                    assertTrue(jump <= 1,
                            sp + "/" + seed + " abrupt club-to-twig cliff at fork: trunkApexR="
                                    + g.radius(apex) + " -> maxPrimaryBranchR=" + maxChildBranchR);
                }
            }
        }
    }

    @Test void individualTreesRealizeRealisticStatureAndWidePerTreeVarianceOnSameSite() {
        var matureForest = new dev.freshgenerator.core.ForestStandModel.State(
                0.70, 0.78, 0.76, 0.64,
                dev.freshgenerator.core.ForestStandModel.StandStage.UNDERSTORY_REINITIATION,
                dev.freshgenerator.core.ForestStandModel.CanopyStratum.CODOMINANT);
        var sf = TreeSiteForces.of(new TreeSiteForces.Site(
                4242L, 128, 78, -64, "minecraft:forest", 0, 0, -0.05, 0.25, 0.45,
                130, 32, 10, 0.1, 0.48, 0.08, 0, 0, 0, 0, 0.68, matureForest));

        TreeSpecies[] checked = {
                TreeSpecies.OAK, TreeSpecies.DARK_OAK, TreeSpecies.BIRCH,
                TreeSpecies.PINE, TreeSpecies.SPRUCE
        };
        for (TreeSpecies sp : checked) {
            int[] totalHeights = new int[28];
            for (int k = 0; k < totalHeights.length; k++) {
                long indivSeed = dev.freshgenerator.core.GradientNoise.mix(9001L + k * 137L + sp.ordinal() * 977L);
                var g = new TreeGrowthSolver(sp, sf, indivSeed).growTo(TreeGrowthSolver.MAX_AGE);
                int h = 0;
                for (int i = 0; i < g.size(); i++) if (g.kind(i) != ROOT) h = Math.max(h, g.y(i) + 1);
                for (int i = 0; i < g.leafCount(); i++) h = Math.max(h, g.leafY(i) + 1);
                totalHeights[k] = h;
            }
            java.util.Arrays.sort(totalHeights);
            int minH = totalHeights[0];
            int medH = totalHeights[totalHeights.length / 2];
            int maxH = totalHeights[totalHeights.length - 1];
            int minExpectedMed = (sp == TreeSpecies.BIRCH || sp == TreeSpecies.DARK_OAK) ? 16
                    : sp == TreeSpecies.OAK ? 18 : 19;
            assertTrue(medH >= minExpectedMed,
                    sp + " median stature still stunted at " + medH + "m (min=" + minH + " max=" + maxH + ")");
            assertTrue(maxH - minH >= 6,
                    sp + " lacked individual tree-to-tree height diversity on same site: min=" + minH + " max=" + maxH);
        }
    }
}

