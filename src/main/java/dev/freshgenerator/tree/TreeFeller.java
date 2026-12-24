package dev.freshgenerator.tree;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CreakingHeartBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import java.lang.ref.WeakReference;
import java.util.*;

/** Harvests only confirmed edges of the rooted graph. A vanilla log may support leaves but is
 * never a harvestable graph node. No positions or block readers survive a cut. */
public final class TreeFeller {
    private TreeFeller() { }
    private static final Direction[] FACES=Direction.values();
    public record Node(WoodFamily family,int radius,int mask,boolean stripped,boolean surfaceRoot,boolean heart,
                       WoodFamily timber) {
        public Node(WoodFamily family,int radius,int mask,boolean stripped,boolean surfaceRoot,boolean heart) {
            this(family,radius,mask,stripped,surfaceRoot,heart,family);
        }
    }
    public interface ReadView {
        Node wood(BlockPos pos);
        boolean rooted(BlockPos wood,WoodFamily family);
        /** Zero for other blocks, one for naturally decaying leaves, two for persistent leaves. */
        int leaf(BlockPos pos);
        boolean log(BlockPos pos);
        default boolean loaded(BlockPos pos) { return true; }
    }
    public record Cut(Map<BlockPos,Node> wood,Map<BlockPos,Integer> foliage,double volume) { }
    static ReadView read(BlockGetter level) {
        return new ReadView() {
            public boolean loaded(BlockPos p) { return !(level instanceof LevelReader r) || r.hasChunkAt(p); }
            public Node wood(BlockPos p) {
                var s=level.getBlockState(p);
                if (s.getBlock() instanceof DynamicBranchBlock b) {
                    int mask=0;
                    for (Direction d:FACES) if (s.getValue(DynamicBranchBlock.connection(d))) mask |= 1<<d.ordinal();
                    return new Node(b.family(),DynamicBranchBlock.radius(s),mask,b.stripped(),b instanceof DynamicSurfaceRootBlock,false,
                            level instanceof ServerLevel server ? CharredWood.timber(server,p,b.family()) : b.family());
                }
                if (s.is(Blocks.CREAKING_HEART) && s.getValue(CreakingHeartBlock.NATURAL)
                        && s.getValue(CreakingHeartBlock.AXIS)==Direction.Axis.Y)
                    return new Node(WoodFamily.PALE_OAK,0,3,false,false,true);
                return null;
            }
            public boolean rooted(BlockPos p,WoodFamily f) {
                var s=level.getBlockState(p.below());
                return CharredWood.matchesRoot(level,p,f,s);
            }
            public int leaf(BlockPos p) {
                var s=level.getBlockState(p);
                return !s.is(BlockTags.LEAVES) || !s.hasProperty(LeavesBlock.DISTANCE)
                        || !s.hasProperty(LeavesBlock.PERSISTENT) ? 0 : s.getValue(LeavesBlock.PERSISTENT) ? 2 : 1;
            }
            public boolean log(BlockPos p) { return level.getBlockState(p).is(BlockTags.PREVENTS_NEARBY_LEAF_DECAY); }
        };
    }

    private static final class Component {
        final Map<BlockPos,Node> nodes=new LinkedHashMap<>();
        BlockPos root,base;
        boolean unsafe,truncated;
    }
    private static boolean pairedHeart(ReadView v,BlockPos p) {
        for(Direction d:new Direction[]{Direction.UP,Direction.DOWN}) {
            var q=p.relative(d);
            if(!v.loaded(q))return false;
            Node n=v.wood(q);
            if(n==null || n.heart || n.surfaceRoot || n.family!=WoodFamily.PALE_OAK
                    || (n.mask & (1<<d.getOpposite().ordinal()))==0)return false;
        }
        return true;
    }
    private static Component discover(ReadView v,BlockPos cut,int limit) {
        var g=new Component();
        if (!v.loaded(cut)) return g;
        Node initial=v.wood(cut);
        if (initial==null || initial.heart) return g;
        var queue=new ArrayDeque<BlockPos>();
        queue.add(cut); g.nodes.put(cut,initial); g.base=cut;
        while (!queue.isEmpty()) {
            var p=queue.removeFirst(); var n=g.nodes.get(p);
            if (!n.surfaceRoot && !n.heart && v.rooted(p,n.timber)) {
                if (g.root!=null && !g.root.equals(p)) g.unsafe=true;
                g.root=p;
            }
            var baseNode=g.nodes.get(g.base);
            if (!n.heart && (n.radius>baseNode.radius || n.radius==baseNode.radius && p.compareTo(g.base)<0)) g.base=p;
            for (Direction d:FACES) {
                if ((n.mask & (1<<d.ordinal()))==0) continue;
                BlockPos q=p.relative(d);
                if (!v.loaded(q)) {g.unsafe=true;continue;}
                if (g.nodes.containsKey(q)) continue;
                Node other=v.wood(q);
                if(other==null || (other.mask & (1<<d.getOpposite().ordinal()))==0) continue;
                // Scorching replaces the material at a break, retaining both explicit graph links.
                if(n.family!=other.family && n.family!=WoodFamily.DARK_OAK && other.family!=WoodFamily.DARK_OAK) continue;
                if ((n.heart || other.heart) && d.getAxis()!=Direction.Axis.Y) continue;
                if (other.heart && !pairedHeart(v,q)) continue;
                if (g.nodes.size()>=limit) {g.truncated=true;continue;}
                g.nodes.put(q,other);
                queue.addLast(q);
            }
        }
        // Ceiling-anchored underground cave roots (all surfaceRoot, no rooty_soil): anchor base at the highest node
        // connected UP to the cave ceiling so cutting the top root removes the entire hanging chandelier cleanly.
        if (g.root==null && !g.nodes.isEmpty()) {
            boolean allRoots=true;
            BlockPos ceilingAnchor=null;
            for (var e:g.nodes.entrySet()) {
                var n=e.getValue();
                if (!n.surfaceRoot) { allRoots=false; break; }
                if ((n.mask & (1<<Direction.UP.ordinal()))!=0 && !g.nodes.containsKey(e.getKey().above())) {
                    if (ceilingAnchor==null || e.getKey().getY()>ceilingAnchor.getY()) ceilingAnchor=e.getKey();
                }
            }
            if (allRoots && ceilingAnchor!=null) g.base=ceilingAnchor;
        }
        return g;
    }
    /** The whole component is inspected to identify the root side. A dry snag uses its thickest,
     * lowest member as its base. Multiple live rootstocks mean corrupted ownership: cut one node only. */
    private static Map<BlockPos,Node> distal(ReadView v,BlockPos cut,int limit) {
        var g=discover(v,cut,limit);
        if(g.nodes.isEmpty())return Map.of();
        if(g.unsafe)return Map.of(cut,g.nodes.get(cut));
        BlockPos root=g.root==null?g.base:g.root;
        if(root.equals(cut))return g.nodes;
        // Keep every node still reachable from the soil without stepping over the cut.
        // This also does the conservative thing on an externally edited graph containing a loop.
        var keep=new HashSet<BlockPos>();var queue=new ArrayDeque<BlockPos>();
        keep.add(root);queue.add(root);
        while(!queue.isEmpty()){
            var p=queue.removeFirst();var n=g.nodes.get(p);
            for(Direction d:FACES) {
                if((n.mask & (1<<d.ordinal()))==0)continue;
                var q=p.relative(d);var neighbor=g.nodes.get(q);
                if(q.equals(cut)||neighbor==null||(neighbor.mask & (1<<d.getOpposite().ordinal()))==0
                        || !keep.add(q))continue;
                queue.addLast(q);
            }
        }
        g.nodes.keySet().removeAll(keep);
        return g.nodes;
    }
    static final int MAX_TREE_WOOD_NODES = 4096;

    /** Fire may remove side branches but must not leave the protected heart suspended.
     * Check the same reciprocal graph as a real cut, without building the leaf halo. */
    static boolean supportsHeart(LevelReader level, BlockPos pos) {
        var view = read(level);
        var below = pos.below();
        if (view.loaded(below)) {
            var n = view.wood(below);
            if (n != null && n.heart && pairedHeart(view, below)) return true; // top framing log
        }
        for (var n : distal(view, pos.immutable(), MAX_TREE_WOOD_NODES).values()) if (n.heart) return true;
        return false;
    }

    /** Never infer a root from proximity. A strike can hit a leaning stem crossing another crown. */
    static BlockPos rootOf(ServerLevel level,BlockPos wood) {
        var graph=discover(read(level),wood.immutable(),MAX_TREE_WOOD_NODES);
        return graph.unsafe || graph.truncated || graph.root==null ? null : graph.root.below();
    }

    public static Set<BlockPos> ownedWood(WorldGenLevel level,BlockPos soil) {
        return ownedWood(level,soil,MAX_TREE_WOOD_NODES);
    }
    public static Set<BlockPos> ownedWood(WorldGenLevel level,BlockPos soil,int maxNodes) {
        if(maxNodes<1)throw new IllegalArgumentException("Empty tree scan budget");
        var stem=soil.above();
        var g=discover(read(level),stem,maxNodes);
        return !g.unsafe && !g.truncated && stem.equals(g.root)?Collections.unmodifiableSet(g.nodes.keySet()):Set.of();
    }

    /** Append breadth-first rings in the original face order. Only immutable positions
     * enter the queue. A mutable probe never escapes a lookup. */
    private static int extendHalo(ReadView v, List<BlockPos> order, int start, int depth, Set<BlockPos> found) {
        var probe = new BlockPos.MutableBlockPos();
        for (int ring=0; ring<depth && start<order.size(); ring++) {
            int end=order.size();
            for (int j=start; j<end; j++) for (Direction d:FACES) {
                probe.setWithOffset(order.get(j),d);
                if (!found.contains(probe) && v.loaded(probe) && v.leaf(probe)!=0) {
                    var q=probe.immutable();
                    found.add(q);
                    order.add(q);
                }
            }
            start=end;
        }
        return start;
    }
    private static Map<BlockPos,Integer> leaves(ReadView v,Set<BlockPos> removed) {
        return leaves(v,removed,Set.of());
    }
    /** Recompute support across the canopy as it will be after a partial cut. A removed leaf
     * cannot transmit distance from another crown. Persistent leaves participate but are never removed. */
    static Map<BlockPos,Integer> afterPruning(ServerLevel level,Set<BlockPos> removed,Set<BlockPos> shed) {
        return leaves(read(level),removed,shed);
    }
    static Map<BlockPos,Integer> leaves(ReadView v,Set<BlockPos> removed,Set<BlockPos> shed) {
        if(removed.isEmpty() && shed.isEmpty())return Map.of();
        // A stale vanilla distance can still hold leaves out to six after a cut or earlier pruning.
        // A path of six to surviving wood can extend five leaves beyond the candidate boundary.
        // The first six rings define removal order. For a plain cut only ring six can
        // reach new foliage: continue the same search instead of re-scanning the canopy.
        var region=new HashSet<BlockPos>();
        var order=new ArrayList<>(removed);
        int first=order.size();
        int boundary=extendHalo(v,order,0,6,region);
        if (!shed.isEmpty()) {
            // Shed leaves are independent seeds. Their paths may cross the first halo.
            var other=new ArrayList<>(shed);
            extendHalo(v,other,0,6,new HashSet<>());
            for(int j=shed.size(); j<other.size(); j++) if(region.add(other.get(j)))order.add(other.get(j));
            for(var p:shed)if(region.add(p))order.add(p);
            boundary=first;
        }
        if (region.isEmpty()) return Map.of();
        int last=order.size();
        extendHalo(v,order,boundary,5,region);
        region.removeAll(shed);
        var dist=new HashMap<BlockPos,Integer>();
        var unloadedEdge=new HashSet<BlockPos>();
        var queue=new ArrayDeque<BlockPos>();
        var probe=new BlockPos.MutableBlockPos();
        for (var p:region) for (var d:FACES) {
            probe.setWithOffset(p,d);
            if (!v.loaded(probe)) {
                unloadedEdge.add(p);
            } else if (!removed.contains(probe) && v.log(probe)) {
                dist.put(p,1);queue.addLast(p);break;
            }
        }
        while(!queue.isEmpty()){
            var p=queue.removeFirst();int step=dist.get(p)+1;
            if(step>6)continue;
            for(var d:FACES) {
                probe.setWithOffset(p,d);
                if(region.contains(probe) && !dist.containsKey(probe)){
                    var q=probe.immutable();
                    dist.put(q,step);queue.addLast(q);
                }
            }
        }
        var result=new LinkedHashMap<BlockPos,Integer>();
        for(int j=first;j<last;j++) {
            var p=order.get(j);
            if(v.leaf(p)!=1)continue;
            int d=dist.getOrDefault(p,0);
            // An unloaded border needs a scheduled decay check, never permanent support.
            if(d==0 && !shed.contains(p) && unloadedEdge.contains(p)) d=7;
            result.put(p,d);
        }
        return result;
    }
    public static Set<BlockPos> ownedLeaves(WorldGenLevel level,Set<BlockPos> wood) {
        var found=new LinkedHashSet<BlockPos>();
        leaves(read(level),wood).forEach((p,n)->{if(n==0)found.add(p);});
        return found;
    }
    /** Ownership at a missing border is deliberately conservative for cutting. For growth
     * such a leaf cannot safely be treated as either an obstacle or a replaceable leaf.
     * Defer just this crown until the next pulse. No chunk is requested by this check. */
    static Set<BlockPos> growthLeaves(ReadView view,Set<BlockPos> wood) {
        var ownership=leaves(view,wood);
        var found=new LinkedHashSet<BlockPos>();
        for(var e:ownership.entrySet()) {
            if(e.getValue()==7)return null;
            if(e.getValue()==0)found.add(e.getKey());
        }
        return found;
    }
    private static double volume(Map<BlockPos,Node> wood) {
        double v=0;
        for(Node n:wood.values()) if(!n.heart)v+=n.radius*n.radius/64.0;
        return v;
    }
    public static Cut plan(ReadView v,BlockPos cut) {
        var wood=distal(v,cut.immutable(),Integer.MAX_VALUE);
        return new Cut(Collections.unmodifiableMap(wood),Collections.unmodifiableMap(leaves(v,wood.keySet())),volume(wood));
    }
    public static int logs(double volume,boolean hasTrunk,double roll) {
        int whole=(int)Math.floor(volume);
        return Math.max(hasTrunk?1:0,whole+(roll<volume-whole?1:0));
    }
    public static int wear(double volume) { return Math.clamp((int)Math.ceil(volume*.6),1,16); }
    public static double work(double volume) { return Math.clamp(.35+.85*Math.pow(volume,.78),.35,24); }
    private record WorkMemo(WeakReference<BlockGetter> level,long epoch,BlockPos pos,BlockState state,double work) { }
    private static volatile WorkMemo lastWork;
    public static void clearCache() { lastWork=null; }
    static double workAt(BlockGetter view,BlockPos pos,BlockState state) {
        long epoch=view instanceof Level level?level.getGameTime()/10:Long.MIN_VALUE;
        var memo=lastWork;
        if(memo!=null&&memo.level.get()==view&&memo.epoch==epoch&&memo.pos.equals(pos)&&memo.state==state)return memo.work;
        double value=work(volume(distal(read(view),pos.immutable(),2048)));
        lastWork=new WorkMemo(new WeakReference<>(view),epoch,pos.immutable(),state,value);
        return value;
    }
    /** Called after vanilla permission checks but before removeBlock. The cut itself stays in place until
     * the native call so block-breaking effects, statistics, the first point of wear and item hooks still run. */
    public static void fell(ServerLevel level,BlockPos cut,Player player) {
        var plan=plan(read(level),cut);
        if(plan.wood.isEmpty())return;
        CrownMemory.cut(level,rootOf(level,cut),cut);
        TreeCrownDecor.releaseNests(level,plan.wood.keySet(),plan.foliage,player);
        boolean drops=!player.preventsBlockDrops();
        var tool=player.getMainHandItem();
        for(var e:plan.wood.entrySet()) {
            var p=e.getKey();var n=e.getValue();
            if(n.heart) {
                var heartState=level.getBlockState(p);
                if(drops) {
                    Block.dropResources(heartState,level,p,level.getBlockEntity(p),player,tool);
                    heartState.spawnAfterBreak(level,p,tool,true,player);
                }
            }
            if(!p.equals(cut))level.removeBlock(p,false);
        }
        for(var e:plan.foliage.entrySet()){
            var p=e.getKey();var s=level.getBlockState(p);
            if(!s.hasProperty(LeavesBlock.PERSISTENT)||s.getValue(LeavesBlock.PERSISTENT))continue;
            if(e.getValue()==0){
                if(drops)Block.dropResources(s,level,p,null,player,ItemStack.EMPTY);
                level.removeBlock(p,false);
            }else if(s.hasProperty(LeavesBlock.DISTANCE)) {
                int targetDist=e.getValue();
                if(s.getValue(LeavesBlock.DISTANCE).intValue()!=targetDist) {
                    level.setBlock(p,s.setValue(LeavesBlock.DISTANCE,targetDist),Block.UPDATE_CLIENTS);
                }
                if(targetDist==7) level.scheduleTick(p,s.getBlock(),1);
            }
        }
        if(drops){
            TreeDestruction.loot(plan.wood,level.getRandom(),0,cut,
                    (item,count,pos)->Block.popResource(level,pos,new ItemStack(item,count)));
            // Vanilla still applies the ordinary mining cost, including a shovel digging rooty soil.
            // Only a felling axe pays the additional cost proportional to harvested wood.
            if (tool.isDamageableItem() && tool.is(ItemTags.AXES)) {
                int extra = wear(plan.volume) - 1;
                if (extra > 0) tool.hurtAndBreak(extra, player, InteractionHand.MAIN_HAND);
            }
        }
        clearCache();
    }
}
