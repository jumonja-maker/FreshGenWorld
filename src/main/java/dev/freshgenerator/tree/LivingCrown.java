package dev.freshgenerator.tree;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.hydro.CloudMoisture;
import dev.freshgenerator.hydrology.CloudForestSoil;
import dev.freshgenerator.core.tree.TreeSpecies;
import dev.freshgenerator.tree.TreeVitalityRuntime.Tree;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import java.util.*;

/** Slow post-maturity development. A visit uses the standing graph, never a replay of the juvenile solver.
 * Exactly one budgeted local extension is possible and missed days are never replayed. */
final class LivingCrown {
    private static final Direction[] FACES=Direction.values();
    private static final int FLAGS=Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE|Block.UPDATE_SUPPRESS_DROPS;
    private static final int DEAD=9;
    private final Tree tree;
    private final TreeSpecies species;
    private final ServerLevel level;
    private final BlockPos soil;
    private final CrownMemory old;
    private final long seed;
    private final Map<BlockPos,Integer> buds=new HashMap<>();
    private final Map<BlockPos,BlockPos> parent=new LinkedHashMap<>();
    private final Map<BlockPos,Integer> feed=new HashMap<>();
    private final Set<BlockPos> tips=new LinkedHashSet<>();
    private final Set<BlockPos> scaffold=new LinkedHashSet<>();
    private final Set<BlockPos> scars;
    private final int initial,age;
    private int reserve;
    private record Shoot(BlockPos from,Direction face,double score) {
        BlockPos end(){return from.relative(face);}
    }

    private LivingCrown(Tree tree,CrownMemory old) {
        this.tree=tree;
        this.old=old;
        level=tree.level();
        soil=tree.soil();
        species=tree.species();
        seed=LiveTreeGrowthRuntime.individualSeed(level.getSeed(),soil.above(),species);
        initial=old.initialHeight()==0?tree.height():old.initialHeight();
        age=old.visits()+1;
        scars=new HashSet<>(old.scars());
    }

    static void visit(Tree tree,long now) {
        var h=CrownMemory.get(tree.level(),tree.soil());
        if(now-h.lastTick()<24000 || tree.height()<3 || tree.wood().size()>1536 || tree.leaves().size()>4096)return;
        var water=RootWater.sample(tree.level(),tree.soil(),tree.species());
        if(water.complete())new LivingCrown(tree,h).step(water,now);
    }

    static int stress(int before,int light,int needed,int supply) {
        if(before>=DEAD)return DEAD;
        if(light+1<needed || supply<20)return Math.min(DEAD,before+1);
        if(light>=needed && supply>=27)return Math.max(0,before-2);
        return before;
    }

    static int ceiling(TreeSpecies species,int initial,double potential,int water,double temperature) {
        double cold=switch(species) {
            case SPRUCE,PINE,BIRCH -> -.66;
            case JUNGLE,MANGROVE,ACACIA -> .02;
            default -> -.35;
        };
        double warmth=Math.clamp((temperature-cold+.32)/.45,.15,1);
        double budget=(.08+.24*potential)*Math.clamp((water-30)/45.,0,1)*warmth;
        return Math.min(species.maxHeight(),initial+(int)Math.round(initial*budget));
    }

    private int light(BlockPos p) {
        int best=0;
        for(var d:FACES) {
            if(d==Direction.DOWN)continue;
            var q=p.relative(d);
            if(!level.hasChunkAt(q))continue;
            // A shoot sees the sky past its own small leaf pad. It must not see through another crown.
            for(int i=0;i<species.leafDepth() && tree.leaves().contains(q);i++)q=q.above();
            best=Math.max(best,level.getBrightness(LightLayer.SKY,q));
        }
        return best;
    }

    /** Follow the actual vascular path. Thin, long horizontal pipes cost more than thick trunk cells.
     * A dead terminal cannot seed the leaf wave. The undamaged scaffold can still feed another limb. */
    private void pipes() {
        var start=soil.above();
        var queue=new ArrayDeque<BlockPos>();
        queue.add(start);
        parent.put(start,start);
        var capacity=new HashMap<BlockPos,Double>();
        capacity.put(start,(double)reserve);
        while(!queue.isEmpty()) {
            var p=queue.removeFirst();
            var state=level.getBlockState(p);
            double amount=capacity.get(p);
            boolean terminal=true;
            for(var d:FACES) {
                var q=p.relative(d);
                if(parent.containsKey(q) || !tree.wood().contains(q) || !state.getValue(DynamicBranchBlock.connection(d)))continue;
                var child=level.getBlockState(q);
                if(child.getBlock() instanceof DynamicSurfaceRootBlock ||
                        !child.getValue(DynamicBranchBlock.connection(d.getOpposite())))continue;
                terminal=false;
                parent.put(q,p);
                int r=DynamicBranchBlock.radius(child);
                capacity.put(q,amount-(d==Direction.UP?.15:.32)-1.45/(r*r));
                queue.addLast(q);
            }
            int flow=Math.max(0,(int)Math.round(amount));
            if(terminal && p.getY()>=soil.getY()+3) {
                tips.add(p);
                int before=old.buds().getOrDefault(p,0)&15;
                int load=stress(before,light(p),species.minBranchLight(),flow);
                if(load>0)buds.put(p,load);
                flow=load>=DEAD?0:Math.max(0,flow-load*5);
            }
            // Dormant lateral buds on the upper stem can respond even when no side shoots remain.
            if(!terminal && p.getY()>=soil.getY()+Math.max(4,tree.height()*2/3)
                    && p.getY()<soil.getY()+tree.height()-1 && distance(p)<=2
                    && DynamicBranchBlock.radius(state)>=2 && (p.getY()-soil.getY())%2==0)
                scaffold.add(p);
            feed.put(p,flow);
        }
    }

    /** Six synchronous face-connected fronts. Only leaves exclusively supported by this tree participate.
     * At a join, the best supply wins; no double counting, infinite recirculation or transfer across air. */
    static Map<BlockPos,Integer> distribute(Map<BlockPos,Integer> sources,Set<BlockPos> owned) {
        var result=new HashMap<BlockPos,Integer>();
        var front=sources;
        for(int n=0;n<6 && !front.isEmpty();n++) {
            var next=new HashMap<BlockPos,Integer>();
            for(var entry:front.entrySet()) {
                int available=entry.getValue()-5;
                if(available<=0)continue;
                for(var d:FACES) {
                    var q=entry.getKey().relative(d);
                    if(owned.contains(q) && available>result.getOrDefault(q,0))next.merge(q,available,Math::max);
                }
            }
            result.putAll(next);
            front=next;
        }
        return result;
    }

    private boolean clear(BlockPos q) {
        if(!level.getWorldBorder().isWithinBounds(q) || q.getY()>=level.getMaxY() || !level.hasChunkAt(q) || scars.contains(q))return false;
        var state=level.getBlockState(q);
        return state.isAir() || state.getBlock() instanceof LeavesBlock && tree.leaves().contains(q) && state.getFluidState().isEmpty();
    }

    private int distance(BlockPos p) {
        int x=p.getX()-soil.getX(),z=p.getZ()-soil.getZ();
        return x*x+z*z;
    }

    /** A surviving end of a pruned lateral cherry limb can release a single upright bud.
     * No exception for a topped stem, an undamaged leader or a cut across the trunk. A
     * successful extension makes the old end nonterminal, consuming this opportunity. */
    static boolean cherryRenewal(TreeSpecies species,BlockPos soil,BlockPos tip,Set<BlockPos> scars) {
        if(species!=TreeSpecies.CHERRY || scars.isEmpty() || tip.getY()<soil.getY()+3)return false;
        int dx=tip.getX()-soil.getX(),dz=tip.getZ()-soil.getZ();
        if(dx*dx+dz*dz<9 || scars.contains(tip) || scars.contains(tip.above()))return false;
        return dx!=0 && scars.contains(dx>0?tip.east():tip.west())
                || dz!=0 && scars.contains(dz>0?tip.south():tip.north());
    }

    /** A gap must still be open on a subsequent visit. Compare light at the *outside* of the crown.
     * Lateral light can win over the leading bud, particularly in spreading deciduous species. */
    private Shoot choose(int limit) {
        Shoot best=null;
        int reach=Math.min(species.decurrent()?7:5,Math.max(2,(int)Math.round(initial*(species.decurrent()?.36:.24))));
        var sites=new LinkedHashSet<>(tips);
        sites.addAll(scaffold);
        for(var p:sites) {
            int status=buds.getOrDefault(p,0);
            if(status!=0 || feed.get(p)<24 || p.getY()<soil.getY()+Math.max(3,tree.height()*species.openClearFraction()))continue;
            boolean wounded=cherryRenewal(species,soil,p,scars) && tips.contains(p)
                    && level.getBlockState(p).is(TreeBlocks.branch(WoodFamily.CHERRY,false));
            int mask=0;
            for(var d:FACES) {
                if(d==Direction.DOWN)continue;
                var q=p.relative(d);
                boolean up=d==Direction.UP;
                // A wide, existing limb may lie beyond the adult spread budget. Turn up
                // there without extending the footprint or growing through the old wound.
                boolean renewal=up && wounded;
                if(!clear(q) || q.getY()>soil.getY()+limit || (!renewal && distance(q)>reach*reach))continue;
                if(up && scaffold.contains(p))continue;
                if(!up && distance(q)<=distance(p))continue;
                boolean open=true;
                for(int n=1;n<=species.leafRadius();n++)if(!clear(q.relative(d,n)))open=false;
                if(!open)continue;
                if(scaffold.contains(p) && !level.getBlockState(q.relative(d,species.leafRadius())).isAir())continue;
                var outer=q.relative(d,species.leafRadius());
                if(!clear(outer.above()))continue;
                int sky=level.getBrightness(LightLayer.SKY,outer.above());
                if(sky<Math.max(10,species.minBranchLight()))continue;
                int bit=1<<(4+d.ordinal());
                mask|=bit;
                int previous=old.buds().getOrDefault(p,0);
                if((previous&bit)==0)continue;
                double shape=up ? species.apicalDominance() : 1-species.apicalDominance();
                double score=sky-(scaffold.contains(p)?1.5:0)+shape*3+feed.get(p)*.018+GradientNoise.unit(seed,q.asLong(),age)*1.7;
                if(renewal)score+=2.5;
                // Favour the brighter free side where an adjacent crown used to be.
                if(!up && level.getBlockState(outer).isAir())score+=1.1;
                if(best==null || score>best.score)best=new Shoot(p,d,score);
            }
            if(mask!=0)buds.put(p,mask);
        }
        return best;
    }
    private boolean safe(BlockPos p) {
        return !PlayerBuildGuard.nearArtificial(level,p,2)
                && !PlayerBuildGuard.isShadedByArtificial(level,p)
                && level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,new AABB(p)).isEmpty();
    }

    private boolean extend(Shoot shoot) {
        var q=shoot.end();
        var p=shoot.from;
        if(!safe(q))return false;
        var before=level.getBlockState(q);
        var below=level.getBlockState(q.below());
        if(below.is(Blocks.MANGROVE_PROPAGULE) || below.is(Blocks.PALE_HANGING_MOSS))return false;
        var s=level.getBlockState(p);
        var link=DynamicBranchBlock.connection(shoot.face);
        var child=TreeBlocks.branch(WoodFamily.of(species),false)
                .nodeState(1,false,1<<shoot.face.getOpposite().ordinal());
        if(!level.setBlock(q,child,FLAGS))return false;
        if(!s.getValue(link) && !level.setBlock(p,s.setValue(link,true),FLAGS)) {
            level.setBlock(q,before,FLAGS);
            return false;
        }
        // Replacing a full-block leaf with a thin r=1 twig under UPDATE_KNOWN_SHAPE can orphan snow/carpets/vines.
        var topQ = q.above();
        if (level.hasChunkAt(topQ)) {
            var topState = level.getBlockState(topQ);
            if ((topState.is(Blocks.SNOW) || topState.is(Blocks.MOSS_CARPET) || topState.is(Blocks.PALE_MOSS_CARPET))
                    && !topState.canSurvive(level, topQ)) {
                level.setBlock(topQ, topState.getFluidState().createLegacyBlock(), FLAGS);
            }
        }
        for (var sideDir : Direction.Plane.HORIZONTAL) {
            var sidePos = q.relative(sideDir);
            if (!level.hasChunkAt(sidePos)) continue;
            var sideState = level.getBlockState(sidePos);
            if ((sideState.is(Blocks.VINE) || sideState.is(Blocks.GLOW_LICHEN)) && !sideState.canSurvive(level, sidePos)) {
                level.setBlock(sidePos, sideState.getFluidState().createLegacyBlock(), FLAGS);
            }
        }
        buds.remove(p);
        // Widen a thin elbow and the supporting trunk only after real new demand.
        if(DynamicBranchBlock.radius(s)==1 && DynamicBranchBlock.radius(level.getBlockState(parent.get(p)))>=2)
            thicken(p);
        if(old.shoots()%3==2)thickenLeader();
        for(var d:FACES) {
            var side=q.relative(d);
            if(tree.leaves().contains(side) && level.getBlockState(side).hasProperty(LeavesBlock.DISTANCE)) {
                var state=level.getBlockState(side);
                if(state.getValue(LeavesBlock.DISTANCE)>1)
                    level.setBlock(side,state.setValue(LeavesBlock.DISTANCE,1),Block.UPDATE_CLIENTS);
            }
        }
        TreeFeller.clearCache();
        return true;
    }

    // One increment per pulse. If the base is already wider, pass the
    // increment to a supporting section above it, never across a fork or gap.
    static int taperIndex(int[] radii, int length) {
        return taperIndex(radii,length,8);
    }

    static int taperIndex(int[] radii, int length, int basalLimit) {
        for (int i=0;i<length;i++) {
            int radius=radii[i];
            if (i>0 && radius>=radii[i-1]) continue;
            // New wood must not rebuild a column of full blocks after maturity.
            // Narrow the allowance up the leader. Never shrink existing wood.
            int limit=Math.max(2,basalLimit-(i+2)/3);
            if (radius<limit && (i+1==length || radius<=radii[i+1]+1)) return i;
        }
        return -1;
    }

    static int adultLimit(TreeSpecies species,int height) {
        int ceiling=switch(species) {
            case AZALEA -> 5;
            case BIRCH, POPLAR -> 7;
            default -> 8;
        };
        return Math.min(ceiling,4+height/6);
    }

    private void thickenLeader() {
        int[] radii=new int[8];
        int n=0;
        for (var p=soil.above(); n<radii.length && parent.containsKey(p); p=p.above()) {
            if (n>0 && !p.below().equals(parent.get(p))) break;
            var s=level.getBlockState(p);
            if (!(s.getBlock() instanceof DynamicBranchBlock b) || b.stripped() || b instanceof DynamicSurfaceRootBlock) break;
            radii[n++]=DynamicBranchBlock.radius(s);
        }
        int index=taperIndex(radii,n,adultLimit(species,tree.height()));
        if (index>=0) thicken(soil.above(index+1));
    }

    private void thicken(BlockPos p) {
        var state=level.getBlockState(p);
        int r=DynamicBranchBlock.radius(state);
        if(r==7 && state.getValue(DynamicBranchBlock.WATERLOGGED))return;
        if(r<8 && safe(p))level.setBlock(p,state.setValue(DynamicBranchBlock.RADIUS,r+1),FLAGS);
    }

    /** Fill a small incomplete pad before making more wood. Every new leaf touches living wood
     * or a hydrated leaf and has a valid vanilla distance even before the scheduled leaf update. */
    private void flush(BlockPos tip,Map<BlockPos,Integer> hydration,int quota) {
        var family=WoodFamily.of(species);
        Block leaf=family.leaves();
        for(var d:FACES) {
            var q=tip.relative(d);
            if(tree.leaves().contains(q) && level.getBlockState(q).getBlock() instanceof LeavesBlock) {
                leaf=level.getBlockState(q).getBlock();
                break;
            }
        }
        var candidates=new ArrayList<BlockPos>();
        int radius=species.leafRadius();
        for(int y=-1;y<=Math.min(2,species.leafDepth());y++)
            for(int x=-radius;x<=radius;x++)for(int z=-radius;z<=radius;z++) {
                int r2=x*x+z*z+2*y*y;
                if(r2==0 || r2>radius*radius || Math.abs(x)+Math.abs(y)+Math.abs(z)>5
                        || r2>2 && GradientNoise.unit(seed,tip.offset(x,y,z).asLong(),8)<species.porosity())continue;
                var q=tip.offset(x,y,z);
                if(q.getY()<soil.getY()+3 || !clear(q) || !level.getBlockState(q).isAir())continue;
                if(level.getBrightness(LightLayer.SKY,q)>=species.minBranchLight())candidates.add(q);
            }
        candidates.sort(Comparator.comparingDouble(q->q.distSqr(tip)+GradientNoise.unit(seed,q.asLong(),7)));
        for(var q:candidates) {
            int dist=7;
            for(var d:FACES) {
                var p=q.relative(d);
                if(!level.hasChunkAt(p))continue;
                if(p.equals(tip) || feed.getOrDefault(p,0)>=24 && level.getBlockState(p).getBlock() instanceof DynamicBranchBlock) {dist=1;break;}
                var s=level.getBlockState(p);
                if(hydration.getOrDefault(p,0)>=21 && s.hasProperty(LeavesBlock.DISTANCE))
                    dist=Math.min(dist,s.getValue(LeavesBlock.DISTANCE)+1);
            }
            if(dist>4 || !safe(q))continue;
            if(level.setBlock(q,leaf.defaultBlockState().setValue(LeavesBlock.PERSISTENT,false)
                    .setValue(LeavesBlock.DISTANCE,dist),Block.UPDATE_CLIENTS) && --quota<=0)return;
        }
    }

    // One measurement on the existing daily visit. Only naturally owned foliage collects
    // fog. Skylight estimates exposure to open air without tracing rays into unloaded chunks.
    static double fogDrip(Tree tree, RootWater water, double moisture) {
        if (!water.complete() || water.supply() >= 1 || tree.leaves().isEmpty()) return 0;
        var level = tree.level();
        var soil = tree.soil();
        if (!level.getBiome(soil).is(CloudForestSoil.BIOME)) return 0;
        int units = 0, weightedY = 0;
        for (var p : tree.leaves()) {
            int open = Math.max(0, level.getBrightness(LightLayer.SKY, p) - 8);
            units += open;
            weightedY += open * p.getY();
        }
        if (units == 0) return 0;
        return CloudMoisture.drip(water.supply(), units, weightedY / units, moisture);
    }

    private void step(RootWater water,long now) {
        var climate=TreeSiteSampler.climate(level,soil);
        int target=(int)Math.round(100*(water.supply() + fogDrip(tree,water,climate.moisture())));
        reserve=age==1?target:old.reserve()+Math.clamp(target-old.reserve(),-12,16);
        pipes();
        if(!tips.isEmpty() && tree.leaves().isEmpty() && reserve<20 &&
                tips.stream().allMatch(p->(old.buds().getOrDefault(p,0)&15)==DEAD)) {
            // Shared foliage at a crown join is deliberately absent from ownedLeaves.
            boolean bare=true;
            for(var p:parent.keySet())for(var d:FACES) {
                var q=p.relative(d);
                if(!level.hasChunkAt(q) || level.getBlockState(q).getBlock() instanceof LeavesBlock)bare=false;
            }
            if(bare) {
                TreeVitalityRuntime.desiccate(tree);
                return;
            }
        }
        var hydration=distribute(feed,tree.leaves());
        int energy=0;
        var wilt=new ArrayList<BlockPos>();
        for(var p:tree.leaves()) {
            int supply=hydration.getOrDefault(p,0);
            if(supply>=18 && level.getBrightness(LightLayer.SKY,p)>=species.minBranchLight())energy++;
            if(supply<10 && level.getBlockState(p).getFluidState().isEmpty())wilt.add(p);
        }
        int limit=ceiling(species,initial,GradientNoise.unit(seed,21,0),reserve,climate.temperature());
        Shoot selected=choose(limit);
        int shoots=old.shoots();
        // A bare dead twig can break away later. The scar prevents the new endpoint
        // simply tracing the same path once the obstruction vanishes.
        var broken=new LinkedHashSet<BlockPos>();
        for(var p:tips) {
            if((old.buds().getOrDefault(p,0)&15)!=DEAD || age%5!=0
                    || DynamicBranchBlock.radius(level.getBlockState(p))>2 || !safe(p))continue;
            boolean bare=true;
            for(var d:FACES)if(level.getBlockState(p.relative(d)).getBlock() instanceof LeavesBlock)bare=false;
            if(bare) {
                broken.add(p);
                buds.remove(p);
                scars.add(p);
                break;
            }
        }
        if(!wilt.isEmpty() || !broken.isEmpty()) {
            wilt.sort(Comparator.<BlockPos>comparingInt(p->hydration.getOrDefault(p,0))
                    .thenComparingInt(p->level.getBrightness(LightLayer.SKY,p)).thenComparing(BlockPos::compareTo));
            var shed=new LinkedHashSet<BlockPos>();
            for(var p:wilt) {
                if(!PlayerBuildGuard.nearArtificial(level,p,1))shed.add(p);
                if(shed.size()==3)break;
            }
            TreeVitalityRuntime.remove(level,broken,shed);
            // Cut and shed may change ownership. Refresh only a surviving shoot on the opposite side.
            if(!broken.isEmpty() || !shed.isEmpty()) {
                hydration.keySet().removeIf(q->!(level.getBlockState(q).getBlock() instanceof LeavesBlock));
            }
        }
        if(reserve>=34 && !tips.isEmpty()) {
            int interval=(reserve>=70?3:5)+shoots/4;
            int allowance=Math.clamp(initial/2+(species.decurrent()?4:1),3,16);
            if(selected!=null && !broken.contains(selected.from) && energy>=Math.max(3,tree.branches()/5) && shoots<allowance
                    && age%interval==0 && clear(selected.end()) && extend(selected)) {
                shoots++;
                flush(selected.end(),hydration,4);
                TreeDynamicsScheduler.growth(level,soil);
            } else {
                // Rotate the repair budget rather than favouring the first stable endpoint forever.
                BlockPos repair=null;
                double best=-1;
                for(var p:tips) {
                    if(broken.contains(p) || feed.get(p)<25 || (buds.getOrDefault(p,0)&15)>0 || scars.contains(p))continue;
                    double score=GradientNoise.unit(seed,p.asLong(),age);
                    if(score>best){best=score;repair=p;}
                }
                if(repair!=null && safe(repair))flush(repair,hydration,2);
            }
        }
        if(water.contacts()==0 && age%2==0)RootWater.seek(level,soil,species,now/24000);
        CrownMemory.save(level,soil,new CrownMemory(now,initial,age,shoots,reserve,Set.copyOf(scars),Map.copyOf(buds)));
    }
}
