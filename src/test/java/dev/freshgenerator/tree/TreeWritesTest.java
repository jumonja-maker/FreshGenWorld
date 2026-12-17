package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeGrowthSolver;
import dev.freshgenerator.core.tree.TreeSiteForces;
import dev.freshgenerator.core.tree.TreeSpecies;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TreeWritesTest {
    @BeforeAll static void init() { TreeTestFixture.initBlocks(); }

    private static final BlockPos SOIL = new BlockPos(15,64,-16);

    private static LocalTreeBuffer growth(TreeTestFixture.MiniWorld world,int stage) {
        var wood = new HashSet<BlockPos>();
        var leaves = new HashSet<BlockPos>();
        world.blocks.forEach((p,s) -> {
            if (s.getBlock() instanceof DynamicBranchBlock) wood.add(p);
            if (s.getBlock() instanceof LeavesBlock) leaves.add(p);
        });
        var site = TreeSiteForces.flat();
        var buffer = new LocalTreeBuffer(world.level, SOIL.above(), TreeSpecies.SPRUCE, site,
                LocalTreeBuffer.Protection.ALLOW_ALL,true,wood,leaves);
        var solver = new TreeGrowthSolver(TreeSpecies.SPRUCE,site,238741L,buffer);
        if (!wood.isEmpty()) buffer.remember(solver.growToStage(stage-1));
        assertTrue(buffer.stage(solver.growToStage(stage),stage,false));
        return buffer;
    }

    @Test void refusedGrowthNeverWritesAYoungerStageAndCanRetry() {
        var world = new TreeTestFixture.MiniWorld(64);
        assertTrue(growth(world,7).flush());
        var old = Map.copyOf(world.blocks);
        var touched = new ArrayList<BlockPos>();
        world.allowWrite = (p,s) -> {
            touched.add(p);
            return !p.equals(SOIL);
        };
        assertFalse(growth(world,8).flush());
        int last = touched.indexOf(SOIL);
        assertTrue(last > 1, "refuse the root only after the other growth writes");
        assertEquals(old,world.blocks);
        for (int failAt : new int[]{0,last-1}) {
            touched.clear();
            world.allowWrite = (p,s) -> {
                touched.add(p);
                return touched.size()-1 != failAt;
            };
            assertFalse(growth(world,8).flush());
            assertEquals(old,world.blocks);
            assertFalse(touched.contains(SOIL));
        }
        touched.clear();
        world.allowWrite = (p,s) -> touched.add(p);
        assertTrue(growth(world,8).flush());
        assertEquals(SOIL,touched.getLast());
        assertEquals(8,world.get(SOIL).getValue(DynamicRootySoilBlock.STAGE));
    }

    @Test void exceptionAfterSoilMutationProtectsBothCleanupHooksUntilCommit() {
        var world = new TreeTestFixture.MiniWorld(64);
        var soil = DynamicRootySoilBlock.stateFor(world.get(SOIL),TreeSpecies.SPRUCE,7);
        var growth = soil.setValue(DynamicRootySoilBlock.STAGE,8);
        var fall = Blocks.COARSE_DIRT.defaultBlockState();
        world.blocks.put(SOIL,soil);
        var cleared = new ArrayList<BlockPos>();
        var changes = new LinkedHashMap<BlockPos,BlockState>();
        for (var desired : new BlockState[]{growth,fall}) {
            changes.put(SOIL,desired);
            world.allowWrite = (p,next) -> {
                var old = world.get(p);
                world.blocks.put(p,next);
                if (next == fall || old == growth && next == soil) {
                    TreeWrites.afterRemoval(world.level,p,cleared::add);
                    TreeWrites.afterRemoval(world.level,p,cleared::add);
                }
                if (next == desired) {
                    TreeWrites.afterRemoval(world.level,p.east(),cleared::add);
                    throw new IllegalStateException("after setBlock");
                }
                return true;
            };
            assertThrows(IllegalStateException.class,
                    () -> TreeWrites.commit(world.level,changes,p -> soil,new Origins(),null));
            assertSame(soil,world.get(SOIL));
            assertEquals(java.util.List.of(SOIL.east()),cleared);
            cleared.clear();
        }
        world.allowWrite = (p,next) -> {
            TreeWrites.afterRemoval(world.level,p,cleared::add);
            TreeWrites.afterRemoval(world.level,p,cleared::add);
            assertTrue(cleared.isEmpty());
            return true;
        };
        assertTrue(TreeWrites.commit(world.level,changes,p -> soil,new Origins(),WoodFamily.SPRUCE));
        assertEquals(java.util.List.of(SOIL),cleared);
        TreeWrites.afterRemoval(world.level,SOIL,cleared::add);
        assertEquals(2,cleared.size());
    }

    private static final class Origins implements TreeWrites.Origins {
        final Map<BlockPos,WoodFamily> records = new HashMap<>();
        public WoodFamily read(BlockPos p) { return records.getOrDefault(p,WoodFamily.DARK_OAK); }
        public boolean write(BlockPos p,WoodFamily timber) {
            if (timber == WoodFamily.DARK_OAK) records.remove(p);
            else records.put(p,timber);
            return true;
        }
    }

    @Test void lateWoodFailureRestoresCharredNodesThenSuccessfulFallTransfersTheirFamily() {
        for (var species : TreeSpecies.values()) {
            var world = new TreeTestFixture.MiniWorld(64);
            var origins = new Origins();
            var family = WoodFamily.of(species);
            var trunk = TreeBlocks.branch(family,false).nodeState(5,false,3);
            var burnt = TreeBlocks.branch(WoodFamily.DARK_OAK,false).nodeState(4,false,3);
            var stump = TreeBlocks.root(WoodFamily.DARK_OAK).nodeState(5,false,1);
            world.blocks.put(SOIL,DynamicRootySoilBlock.stateFor(world.get(SOIL),species,15));
            for (int i=1;i<=8;i++) world.blocks.put(SOIL.above(i),i>=6 ? burnt : trunk);
            for (int i=6;i<=8;i++) origins.write(SOIL.above(i),family);
            var changes = new LinkedHashMap<BlockPos,BlockState>();
            changes.put(SOIL.above(),stump);
            changes.put(SOIL.above().east(),burnt);
            changes.put(SOIL.above().east(2),burnt);
            changes.put(SOIL.above().east(3),trunk);
            for (int i=8;i>=2;i--) changes.put(SOIL.above(i),Blocks.AIR.defaultBlockState());
            changes.put(SOIL,Blocks.COARSE_DIRT.defaultBlockState());
            var original = Map.copyOf(world.blocks);
            var provenance = Map.copyOf(origins.records);
            var before = new HashMap<BlockPos,BlockState>();
            changes.keySet().forEach(p -> before.put(p,world.get(p)));
            for (boolean refuse : new boolean[]{true,false}) {
                world.allowWrite = (p,next) -> {
                    if (refuse && p.equals(SOIL.above(2))) return false;
                    // Model the LevelChunk replacement callback for this in-memory fixture.
                    var old = world.get(p);
                    if (old.getBlock() instanceof DynamicBranchBlock
                            && (next.getBlock()!=old.getBlock() || DynamicBranchBlock.radius(next)!=DynamicBranchBlock.radius(old)))
                        origins.records.remove(p);
                    return true;
                };
                assertEquals(!refuse,TreeWrites.commit(world.level,changes,before::get,origins,family));
                if (refuse) {
                    assertEquals(original,world.blocks);
                    assertEquals(provenance,origins.records);
                }
            }
            assertEquals(family == WoodFamily.DARK_OAK ? 0 : 3,origins.records.size());
            for (int x=0;x<3;x++) assertEquals(family,origins.read(SOIL.above().east(x)));
        }
    }
}
