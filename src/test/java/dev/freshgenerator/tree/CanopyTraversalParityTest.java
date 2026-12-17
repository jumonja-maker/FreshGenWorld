package dev.freshgenerator.tree;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A small, intentionally slow oracle. Compare ordered values as well as membership:
 * removal order can affect drops, scheduled ticks and the next RNG draw. */
class CanopyTraversalParityTest {
    @BeforeAll static void setup() { TreeTestFixture.initBlocks(); }

    private static Set<BlockPos> halo(TreeFeller.ReadView view, Set<BlockPos> starts, int depth) {
        Set<BlockPos> all = new LinkedHashSet<>();
        Collection<BlockPos> front = starts;
        for (int i=0; i<depth; i++) {
            var next = new ArrayList<BlockPos>();
            for (var p:front) for (var dir:Direction.values()) {
                var q=p.relative(dir);
                if (view.loaded(q) && view.leaf(q)!=0 && all.add(q)) next.add(q);
            }
            front=next;
        }
        return all;
    }

    private static Map<BlockPos,Integer> reference(TreeFeller.ReadView v, Set<BlockPos> cut, Set<BlockPos> shed) {
        var targets=halo(v,cut,6);
        targets.addAll(halo(v,shed,6));
        targets.addAll(shed);
        var alive=halo(v,targets,5);
        alive.addAll(targets);
        alive.removeAll(shed);
        var distance=new HashMap<BlockPos,Integer>();
        var border=new HashSet<BlockPos>();
        for (var leaf:alive) for (var d:Direction.values()) {
            var p=leaf.relative(d);
            if (!v.loaded(p)) border.add(leaf);
            else if (!cut.contains(p) && v.log(p)) distance.put(leaf,1);
        }
        for (int step=2; step<=6; step++) {
            for (var p:alive) if(!distance.containsKey(p)) for(var d:Direction.values()) {
                if(distance.getOrDefault(p.relative(d),0)==step-1) {
                    distance.put(p,step);
                    break;
                }
            }
        }
        var result=new LinkedHashMap<BlockPos,Integer>();
        for (var p:targets) if(v.leaf(p)==1)
            result.put(p,distance.getOrDefault(p,border.contains(p)?7:0));
        return result;
    }

    @Test void mixedCanopiesCutsAndUnloadedEdgesKeepTheSameValuesAndOrder() {
        var rng=new Random(6393229714630212995L);
        for(int trial=0;trial<160;trial++) {
            var v=new TreeFellerBoundaryAndCaveRootTest.BoundedGrove();
            var cut=new LinkedHashSet<BlockPos>();
            var shed=new LinkedHashSet<BlockPos>();
            var center=new BlockPos(-16,trial%2==0?300:-85,16);
            for(var pos:BlockPos.betweenClosed(center.offset(-8,-1,-5),center.offset(8,1,5))) {
                var p=pos.immutable();
                int n=rng.nextInt(100);
                if(n<4)v.unloaded.add(p);
                else if(n<8)v.logs.add(p);
                else if(n<12 && trial%4!=0)cut.add(p);
                else if(n<42+trial%52) {
                    v.leaf.put(p,n<20?2:1);
                    if(trial%3==0 && rng.nextInt(24)==0)shed.add(p);
                }
            }
            assertEquals(List.copyOf(reference(v,cut,shed).entrySet()),
                    List.copyOf(TreeFeller.leaves(v,cut,shed).entrySet()),"trial "+trial);
        }
    }
}

