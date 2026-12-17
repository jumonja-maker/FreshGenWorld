package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeFallPhysics;
import dev.freshgenerator.core.tree.TreeSpecies;
import dev.freshgenerator.core.tree.TreeVitalityModel;
import dev.freshgenerator.core.tree.TreeVitalityModel.Action;
import dev.freshgenerator.core.tree.TreeVitalityModel.Decision;
import dev.freshgenerator.core.tree.TreeVitalityModel.SiteSnapshot;
import dev.freshgenerator.core.tree.TreeVitalityModel.Stage;
import dev.freshgenerator.core.tree.TreeVitalityModel.State;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.*;

/** Event-driven measurements on an already loaded, rooted tree. No state survives a visit
 * except the four physical stresses and stage stored with its chunk. */
public final class TreeVitalityRuntime {
    private TreeVitalityRuntime() { }
    private static final Direction[] FACES = Direction.values();
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;

    record Tree(ServerLevel level, BlockPos soil, TreeSpecies species, Set<BlockPos> wood,
                        Set<BlockPos> leaves, int height, int branches, int radius, TreeFallPhysics.Mass mass) {
        BlockPos origin() { return soil.above(); }
    }

    static Tree tree(ServerLevel level, BlockPos soil) {
        if (!TreeDynamicsScheduler.ready(level,soil)) return null;
        BlockState stock = level.getBlockState(soil);
        if (!(stock.getBlock() instanceof DynamicRootySoilBlock)) {
            TreeVitality.remove(level,soil);
            return null;
        }
        var wood = TreeFeller.ownedWood(level,soil);
        if (wood.isEmpty()) return null;
        int height = 0, count = 0;
        var mass = new TreeFallPhysics.Mass();
        for (var p : wood) {
            BlockState s = level.getBlockState(p);
            // A natural creaking heart is a block entity. Never amputate or displace it.
            // If the trunk base itself was stripped by a player, retire runtime tracking cleanly so attachments do not leak.
            if (!(s.getBlock() instanceof DynamicBranchBlock b) || b.stripped()) {
                if (p.equals(soil.above()) && s.getBlock() instanceof DynamicBranchBlock sb && sb.stripped()) {
                    TreeVitality.remove(level, soil);
                    CrownMemory.save(level, soil, CrownMemory.EMPTY);
                    TreeDynamicsScheduler.forget(level, soil);
                }
                return null;
            }
            if (b instanceof DynamicSurfaceRootBlock) continue;
            count++;
            height = Math.max(height,p.getY()-soil.getY());
            mass.addWood(p.getX()-soil.getX(),p.getZ()-soil.getZ(),DynamicBranchBlock.radius(s),false);
        }
        var leaves = TreeFeller.ownedLeaves(level,wood);
        for (var p : leaves) mass.addLeaf(p.getX()-soil.getX(),p.getZ()-soil.getZ());
        return new Tree(level,soil.immutable(),DynamicRootySoilBlock.species(stock),wood,leaves,height,count,
                DynamicBranchBlock.radius(level.getBlockState(soil.above())),mass);
    }

    private record Light(int sky, boolean roof, int liveLeaves) { }
    /** Read the sky immediately above the tree's own crown, not at the foot under its own wood.
     * Select a leading shoot and the high shoots towards four sides. A dark sky alone is insufficient:
     * without actual overhead natural foliage there is no competing canopy. */
    private static Light light(Tree t) {
        var level = t.level;
        int top = t.soil.getY()+t.height;
        // A leaf supported by two crowns is live for light measurements but never ours to shed.
        var crown = new HashSet<>(t.leaves);
        for (var p : t.wood) {
            if (p.getY() < top-2 || level.getBlockState(p).getBlock() instanceof DynamicSurfaceRootBlock) continue;
            for (var d : FACES) {
                var q = p.relative(d);
                if (!level.hasChunkAt(q)) continue;
                var s = level.getBlockState(q);
                if (naturalLeaf(s) && s.getValue(LeavesBlock.DISTANCE)==1) crown.add(q);
            }
        }
        BlockPos[] tips = new BlockPos[5];
        for (var p : crown.isEmpty() ? t.wood : crown) {
            if (p.getY() < top-2) continue;
            for (int k=0; k<tips.length; k++) {
                if (tips[k]==null || score(p,k)>score(tips[k],k)) tips[k]=p;
            }
        }
        if (tips[0]==null) for (var p:t.wood) if (p.getY()==top) { tips[0]=p; break; }
        int sky=0, count=0;
        var seen = new HashSet<BlockPos>();
        for (BlockPos p : tips) {
            if (p==null) continue;
            // Step over an intervening air pocket to the actual top of our own column.
            for (int h=top+6; h>p.getY(); h--) {
                var q=p.atY(h);
                if (crown.contains(q) || t.wood.contains(q)) { p=q; break; }
            }
            if (!seen.add(p)) continue;
            if (PlayerBuildGuard.isShadedByArtificial(level,p)) return new Light(15,true,crown.size());
            boolean canopy=false;
            for (int n=1; n<=16 && p.getY()+n<=level.getMaxY(); n++) {
                var q=p.above(n);
                var s=level.getBlockState(q);
                if (s.isAir()) continue;
                if (s.is(BlockTags.LEAVES) && s.hasProperty(LeavesBlock.PERSISTENT) && !s.getValue(LeavesBlock.PERSISTENT)) {
                    canopy=true;
                    break;
                }
                if (!(s.getBlock() instanceof DynamicBranchBlock) && !s.is(BlockTags.LOGS)
                        && s.isFaceSturdy(level,q,Direction.DOWN)) break;
            }
            sky += canopy ? level.getBrightness(LightLayer.SKY,p.above()) : 15;
            count++;
        }
        return new Light(count==0 ? 15 : Math.round((float)sky/count),false,crown.size());
    }

    private static long score(BlockPos p,int k) {
        return (long)p.getY() * (k==0 ? 4 : 1) + switch(k) {
            case 1 -> 2L*p.getX();
            case 2 -> -2L*p.getX();
            case 3 -> 2L*p.getZ();
            case 4 -> -2L*p.getZ();
            default -> 0L;
        };
    }

    private static boolean water(BlockState s) { return s.getFluidState().is(FluidTags.WATER); }
    static boolean unsupported(BlockState s) { return s.isAir() || water(s); }

    private record Site(SiteSnapshot snapshot, double downX, double downZ, double erosionX, double erosionZ) { }

    private static int floor(ServerLevel level,BlockPos p) {
        for (int dy=5;dy>=-6;dy--) {
            var q=p.above(dy);
            var s=level.getBlockState(q);
            if (s.isAir() || s.getBlock() instanceof DynamicBranchBlock || s.is(BlockTags.LOGS)
                    || s.is(BlockTags.LEAVES) || water(s)) continue;
            if (s.getBlock() instanceof DynamicRootySoilBlock || s.isFaceSturdy(level,q,Direction.UP)) return dy;
        }
        return -7;
    }

    private static Site measure(Tree t,int fire) {
        ServerLevel level=t.level;
        BlockPos soil=t.soil, origin=t.origin();
        boolean near=PlayerBuildGuard.nearBuild(level,soil,t.wood);
        var light=light(t);
        boolean submerged=water(level.getBlockState(origin)) || water(level.getBlockState(origin.above()));
        boolean lost=unsupported(level.getBlockState(soil.below()));
        int wet=0, missing=0, uphill=0;
        double dx=0,dz=0,ux=0,uz=0;
        for (int x=-1;x<=1;x++) for(int z=-1;z<=1;z++) {
            if (x==0 && z==0) continue;
            BlockPos p=soil.offset(x,0,z);
            BlockState ground=level.getBlockState(p);
            if ((x==0 || z==0) && (water(ground) || water(level.getBlockState(p.above())))) wet++;
            // One open cell above solid ground is an ordinary step in a hillside.
            boolean cavity=unsupported(level.getBlockState(p.below()));
            if (cavity) { missing++; ux+=x; uz+=z; }
            double norm=x*x+z*z;
            for (int r=2;r<=4;r+=2) {
                int h=floor(level,soil.offset(x*r,0,z*r));
                if (r==2 && h>0 && !cavity) uphill++;
                dx-=x*h/(norm*r*8);
                dz-=z*h/(norm*r*8);
            }
        }
        double slope=Math.hypot(dx,dz);
        if (!lost && uphill>=2 && wet==0 && missing<=4) missing=0;
        double u=Math.max(1,Math.hypot(ux,uz));
        var snap=new SiteSnapshot(light.sky,light.roof,Math.min(1,light.liveLeaves/Math.max(1.0,t.branches*0.5)),
                submerged,wet,lost,missing,slope,t.mass.leanMagnitude(),fire,level.isThundering(),near,
                t.branches,t.height,t.radius,soil.asLong(),level.getGameTime()/12000L,day(level));
        return new Site(snap,dx,dz,ux/u,uz/u);
    }

    private static int day(ServerLevel level) { return (int)(level.getGameTime()/1200L)&255; }

    static SiteSnapshot snapshot(ServerLevel level,BlockPos soil) {
        var tree=tree(level,soil);
        return tree==null ? null : measure(tree,0).snapshot;
    }

    public static void evaluate(ServerLevel level,BlockPos soil,int fireDamageDelta) {
        var t=tree(level,soil);
        if (t==null) return;
        var site=measure(t,fireDamageDelta);
        var previous=TreeVitality.get(level,soil);
        var decision=TreeVitalityModel.step(t.species,previous,site.snapshot);
        apply(t,site,previous,decision,false);
        if (decision.action()==Action.NONE && decision.state().stage()==Stage.HEALTHY
                && !site.snapshot.nearPlayerBuild() && !site.snapshot.shadedByArtificial()
                && level.getBlockState(soil).getValue(DynamicRootySoilBlock.STAGE)==15)
            LivingCrown.visit(t,level.getGameTime());
    }

    /** A storm check during cooldown cannot advance stress or repair a tree. */
    public static void storm(ServerLevel level,BlockPos soil) {
        if (!level.isThundering() || !TreeDynamicsScheduler.ready(level,soil)) return;
        State state=TreeVitality.get(level,soil);
        if (state.stage()!=Stage.SNAG && state.stage()!=Stage.DECLINING) return;
        var t=tree(level,soil);
        if (t==null) return;
        var site=measure(t,0);
        if (TreeVitalityModel.shouldFall(t.species,state,site.snapshot)) collapse(t,site,state);
    }

    /** A fire hit is an impulse even if shade and soil were already assessed during this period. */
    public static void fire(ServerLevel level,BlockPos soil,int amount) {
        if (amount<=0) return;
        Tree t=tree(level,soil);
        if (t==null) return;
        var previous=TreeVitality.get(level,soil);
        apply(t,measure(t,0),previous,TreeVitalityModel.impulse(previous,amount,day(level)),false);
    }

    private static boolean collapse(Tree t,Site site,State state) {
        return TreeFallExecutor.execute(t.level,t.soil,t.wood,t.leaves,state.causeMask(),
                site.downX,site.downZ,site.erosionX,site.erosionZ);
    }

    private static void apply(Tree t, Site site, State previous, Decision d, boolean strike) {
        State state=d.state();
        if (d.action()==Action.FALL) {
            if (!collapse(t,site,state)) {
                if (state.stage()==Stage.SNAG && previous.stage()!=Stage.SNAG) {
                    // All 5 laydown angles were blocked; convert honestly to a standing snag rather than keeping a green crown.
                    snag(t, (state.causeMask() & TreeVitalityModel.FIRE_LIGHTNING)!=0);
                    TreeVitality.put(t.level,t.soil,state);
                } else {
                    TreeVitality.put(t.level,t.soil,new State(state.shadeStress(),state.waterStress(),state.rootLoss(),
                            state.fireTrauma(),previous.stage(),state.causeMask(),state.lastEvalDay()));
                }
            }
            return;
        }
        if (strike || d.action()==Action.CONVERT_TO_SNAG) {
            snag(t, (state.causeMask() & TreeVitalityModel.FIRE_LIGHTNING)!=0);
        } else if (d.action()==Action.SHED_SHADED_LEAVES || d.action()==Action.PRUNE_DEAD_TWIGS) {
            boolean declining=d.action()==Action.PRUNE_DEAD_TWIGS;
            var leaves=new ArrayList<>(t.leaves);
            // Prefer low, dark outer leaves, not the sunlit leader. Scores are read only on actual damage.
            var scores=new HashMap<BlockPos,Integer>();
            for (var p:leaves) scores.put(p,2*(p.getY()-t.soil.getY())
                    + t.level.getBrightness(LightLayer.SKY,p) - t.level.getBlockState(p).getValue(LeavesBlock.DISTANCE));
            leaves.sort(Comparator.<BlockPos>comparingInt(scores::get)
                    .thenComparing(BlockPos::compareTo));
            int quota=declining ? Math.clamp(leaves.size()/7,4,10) : Math.clamp(leaves.size()/12,2,6);
            var shed=new LinkedHashSet<>(leaves.subList(0,Math.min(quota,leaves.size())));
            var cut=declining ? deadTips(t,shed) : Set.<BlockPos>of();
            remove(t.level,cut,shed);
        }
        TreeVitality.put(t.level,t.soil,state);
    }

    /** Only reciprocal, live wood links count, not a touching neighbour's branches. */
    private static boolean linked(Tree t,BlockPos p,Direction d) {
        var q=p.relative(d);
        return t.wood.contains(q) && t.level.getBlockState(p).getValue(DynamicBranchBlock.connection(d))
                && t.level.getBlockState(q).getValue(DynamicBranchBlock.connection(d.getOpposite()));
    }

    private static Set<BlockPos> deadTips(Tree t,Set<BlockPos> shed) {
        var cut=new LinkedHashSet<BlockPos>();
        var level=t.level;
        for (BlockPos p:t.wood) {
            var s=level.getBlockState(p);
            if (p.equals(t.origin()) || s.getBlock() instanceof DynamicSurfaceRootBlock
                    || DynamicBranchBlock.radius(s)>2) continue;
            int degree=0;
            for (Direction d:FACES) if (linked(t,p,d)) degree++;
            if (degree!=1) continue;
            boolean bare=true;
            for (var leaf:BlockPos.betweenClosed(p.offset(-2,-2,-2),p.offset(2,2,2))) {
                if (!level.hasChunkAt(leaf) || (!shed.contains(leaf) && level.getBlockState(leaf).is(BlockTags.LEAVES))) {
                    bare=false;break;
                }
            }
            if (bare) cut.add(p);
            if (cut.size()==3) break;
        }
        return cut;
    }

    static void desiccate(Tree tree) {
        snag(tree,false);
        TreeVitality.put(tree.level,tree.soil,new State(0,0,0,0,Stage.SNAG,TreeVitalityModel.WATER,day(tree.level)));
    }

    /** Keep one continuous leader and a few anchored, blunt side shoots. The path follows the actual
     * graph, including horizontal elbows on a leaning trunk. A planar Y cut alone would leave islands. */
    private static void snag(Tree t,boolean charred) {
        var parent=new LinkedHashMap<BlockPos,BlockPos>();
        var queue=new ArrayDeque<BlockPos>();
        var origin=t.origin();
        var peak=origin;
        parent.put(origin,origin);
        queue.add(origin);
        while (!queue.isEmpty()) {
            var p=queue.remove();
            for (var d:FACES) {
                var q=p.relative(d);
                if (parent.containsKey(q) || !linked(t,p,d)) continue;
                parent.put(q,p);
                queue.add(q);
                if (q.getY()>peak.getY() && !(t.level.getBlockState(q).getBlock() instanceof DynamicSurfaceRootBlock))
                    peak=q;
            }
        }
        int limit=charred ? origin.getY()+Math.max(0,(int)Math.round(t.height*0.67)-1) : peak.getY();
        var path=new ArrayList<BlockPos>();
        for (var p=peak;!p.equals(origin);p=parent.get(p)) path.add(p);
        path.add(origin);
        Collections.reverse(path);
        var keep=new LinkedHashSet<BlockPos>();
        for (var p:path) {
            if (p.getY()>limit || !p.equals(origin) && DynamicBranchBlock.radius(t.level.getBlockState(p))==1) break;
            keep.add(p);
        }
        var leader=new ArrayList<>(keep);
        int stubs=0;
        for (var e:parent.entrySet()) {
            BlockPos p=e.getKey();
            if (keep.contains(p) || !keep.contains(e.getValue())) continue;
            BlockState s=t.level.getBlockState(p);
            if (s.getBlock() instanceof DynamicSurfaceRootBlock) {
                keep.add(p);
            } else if (stubs<3 && !path.contains(p) && p.getY()<=limit && p.getY()>origin.getY()
                    && DynamicBranchBlock.radius(s)>1 && leader.contains(e.getValue())) {
                keep.add(p);
                stubs++;
            }
        }
        var cut=new LinkedHashSet<>(t.wood);
        cut.removeAll(keep);
        remove(t.level,cut,t.leaves);
        if (charred) {
            // Keep the live soil's species link at the foot for felling and later storm checks.
            for (int i=leader.size()-1;i>=Math.max(1,leader.size()-3);i--) {
                var p=leader.get(i);
                var old=t.level.getBlockState(p);
                CharredWood.scorch(t.level,p,TreeBlocks.branch(WoodFamily.DARK_OAK,false).withPropertiesOf(old),FLAGS);
            }
        }
        CrownMemory.save(t.level,t.soil,CrownMemory.EMPTY);
        TreeFeller.clearCache();
    }

    /** Known-shape writes deliberately skip neighbour destruction. Once the last support is in
     * its final state, revisit just the natural attachments on the cut boundary, top to bottom. */
    static void finishCut(ServerLevel level,Set<BlockPos> wood,Map<BlockPos,Integer> foliage) {
        TreeCrownDecor.releaseNests(level,wood,foliage,null);
        var boundary=new HashSet<>(wood);
        foliage.forEach((p,d)->{ if (d==0) boundary.add(p); });
        var queue=new ArrayDeque<>(boundary);
        while (!queue.isEmpty()) {
            var p=queue.removeFirst();
            for (var d:FACES) {
                var q=p.relative(d);
                if (boundary.contains(q) || !level.hasChunkAt(q)) continue;
                var s=level.getBlockState(q);
                if (!(s.is(Blocks.VINE) || s.is(Blocks.PALE_HANGING_MOSS) || s.is(Blocks.MANGROVE_PROPAGULE)
                        || s.is(Blocks.COCOA) || s.is(Blocks.MOSS_CARPET) || s.is(Blocks.PALE_MOSS_CARPET)
                        || s.is(Blocks.SNOW) || s.is(Blocks.GLOW_LICHEN))) continue;
                // VineBlock.canSurvive reads the adjacent faces, including across a chunk edge.
                if (!level.hasChunkAt(q.east()) || !level.hasChunkAt(q.west())
                        || !level.hasChunkAt(q.north()) || !level.hasChunkAt(q.south())) continue;
                if (!s.canSurvive(level,q) && level.setBlock(q,s.getFluidState().createLegacyBlock(),FLAGS)) {
                    boundary.add(q);
                    queue.addLast(q);
                }
            }
        }
    }

    /** Re-evaluate leaf support with the prospective cuts excluded before mutating the graph. Do not
     * broadcast normal neighbour destruction into a half-written tree, or drop items for natural litter. */
    static void remove(ServerLevel level,Set<BlockPos> wood,Set<BlockPos> shed) {
        if (wood.isEmpty() && shed.isEmpty()) return;
        var foliage=TreeFeller.afterPruning(level,wood,shed);
        for (var p:wood) {
            var s=level.getBlockState(p);
            if (!(s.getBlock() instanceof DynamicBranchBlock)) continue;
            for (var d:FACES) {
                if (!s.getValue(DynamicBranchBlock.connection(d))) continue;
                var q=p.relative(d);
                if (wood.contains(q) || !level.hasChunkAt(q)) continue;
                var parent=level.getBlockState(q);
                var back=DynamicBranchBlock.connection(d.getOpposite());
                if (parent.getBlock() instanceof DynamicBranchBlock && parent.getValue(back)
                        && DynamicBranchBlock.canConnect(s,d,parent))
                    level.setBlock(q,parent.setValue(back,false),FLAGS);
            }
            level.setBlock(p,s.getFluidState().createLegacyBlock(),FLAGS);
        }
        for (var e:foliage.entrySet()) {
            var p=e.getKey();
            var s=level.getBlockState(p);
            if (!s.hasProperty(LeavesBlock.PERSISTENT) || s.getValue(LeavesBlock.PERSISTENT)) continue;
            int distance=e.getValue();
            if (distance==0) {
                level.setBlock(p,s.getFluidState().createLegacyBlock(),FLAGS);
            } else {
                if (s.getValue(LeavesBlock.DISTANCE)!=distance)
                    level.setBlock(p,s.setValue(LeavesBlock.DISTANCE,distance),FLAGS);
                if (distance==7) level.scheduleTick(p,s.getBlock(),1);
            }
        }
        finishCut(level,wood,foliage);
        TreeFeller.clearCache();
    }

    /** Resolve the nearest struck crown through real foliage links, never through a hedge or an air gap. */
    public static void lightning(ServerLevel level,BlockPos strikePos) {
        if (!TreeDynamicsScheduler.ready(level,strikePos)) return;
        var hits=new ArrayList<BlockPos>();
        for (var p:BlockPos.betweenClosed(strikePos.offset(-3,-3,-3),strikePos.offset(3,3,3))) {
            if (p.distSqr(strikePos)>9) continue;
            var s=level.getBlockState(p);
            if (s.getBlock() instanceof DynamicBranchBlock || naturalLeaf(s)) hits.add(p.immutable());
        }
        hits.sort(Comparator.comparingDouble(p->p.distSqr(strikePos)));
        var seen=new HashSet<BlockPos>();
        var queue=new ArrayDeque<BlockPos>();
        for (BlockPos p:hits) {
            if (level.getBlockState(p).getBlock() instanceof DynamicBranchBlock) {
                var soil=TreeFeller.rootOf(level,p);
                if (soil!=null) { onLightningStrike(level,strikePos,soil); return; }
            } else if (seen.add(p)) queue.add(p);
        }
        for (int depth=1;depth<=6 && !queue.isEmpty();depth++) {
            for (int n=queue.size();n>0;n--) {
                var p=queue.remove();
                for (var d:FACES) {
                    var q=p.relative(d);
                    if (!seen.add(q) || !level.hasChunkAt(q)) continue;
                    var s=level.getBlockState(q);
                    if (s.getBlock() instanceof DynamicBranchBlock) {
                        var soil=TreeFeller.rootOf(level,q);
                        if (soil!=null) { onLightningStrike(level,strikePos,soil); return; }
                    } else if (naturalLeaf(s)) queue.add(q);
                }
            }
        }
    }

    private static boolean naturalLeaf(BlockState s) {
        return s.is(BlockTags.LEAVES) && s.hasProperty(LeavesBlock.PERSISTENT) && !s.getValue(LeavesBlock.PERSISTENT);
    }

    public static void onLightningStrike(ServerLevel level,BlockPos strikePos,BlockPos soil) {
        Tree t=tree(level,soil);
        if (t==null) return;
        var site=measure(t,10);
        if (site.snapshot.nearPlayerBuild()) return;
        State previous=TreeVitality.get(level,soil);
        if (previous.stage()==Stage.SNAG && (previous.causeMask() & TreeVitalityModel.FIRE_LIGHTNING)!=0) return;
        apply(t,site,previous,TreeVitalityModel.impulse(previous,10,day(level)),true);
    }
}
