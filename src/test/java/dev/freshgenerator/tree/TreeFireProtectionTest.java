package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeSpecies;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CreakingHeartBlock;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TreeFireProtectionTest {
    @BeforeAll static void init() { TreeTestFixture.initBlocks(); }

    @Test void highHeartVetoesConversionEvenOutsideTheBaseGuard() {
        var world = new TreeTestFixture.MiniWorld(64);
        var soil = new BlockPos(0, 64, 0);
        world.blocks.put(soil, DynamicRootySoilBlock.stateFor(Blocks.DIRT.defaultBlockState(), TreeSpecies.PALE_OAK, 15));
        int vertical = (1 << Direction.UP.ordinal()) | (1 << Direction.DOWN.ordinal());
        var log = TreeBlocks.branch(WoodFamily.PALE_OAK, false).nodeState(8, false, vertical);
        for (int i = 1; i <= 9; i++) world.blocks.put(soil.above(i), log);
        var wood = TreeFeller.ownedWood(world.level, soil);
        assertEquals(9, wood.size());
        assertTrue(TreeFireHandler.canCharWood(world.level, wood));
        var heart = soil.above(7);
        world.blocks.put(heart, Blocks.CREAKING_HEART.defaultBlockState()
                .setValue(CreakingHeartBlock.AXIS, Direction.Axis.Y)
                .setValue(CreakingHeartBlock.NATURAL, true));
        var withHeart = TreeFeller.ownedWood(world.level, soil);
        assertTrue(withHeart.contains(heart));
        assertFalse(TreeFireHandler.canCharWood(world.level, withHeart));
        assertTrue(world.get(heart).is(Blocks.CREAKING_HEART));
    }

    @Test void onlyNaturalHeartLoadPathAndFramingLogsAreProtectedFromFire() {
        var world = new TreeTestFixture.MiniWorld(64);
        var soil = new BlockPos(0, 64, 0);
        world.blocks.put(soil, DynamicRootySoilBlock.stateFor(Blocks.DIRT.defaultBlockState(), TreeSpecies.PALE_OAK, 15));
        var branch = TreeBlocks.branch(WoodFamily.PALE_OAK, false);
        for (int i = 1; i <= 9; i++) world.blocks.put(soil.above(i), branch.nodeState(8, false, 3));
        var fork = soil.above(3);
        world.blocks.put(fork, branch.nodeState(8, false, 3 | 1 << Direction.EAST.ordinal()));
        world.blocks.put(fork.east(), branch.nodeState(2, false, 1 << Direction.WEST.ordinal()));
        var heart = soil.above(5);
        var s = Blocks.CREAKING_HEART.defaultBlockState().setValue(CreakingHeartBlock.AXIS, Direction.Axis.Y);
        world.blocks.put(heart, s.setValue(CreakingHeartBlock.NATURAL, true));
        assertTrue(TreeFeller.supportsHeart(world.level, soil.above()));
        assertTrue(TreeFeller.supportsHeart(world.level, fork));
        assertTrue(TreeFeller.supportsHeart(world.level, heart.below()));
        assertTrue(TreeFeller.supportsHeart(world.level, heart.above()));
        assertFalse(TreeFeller.supportsHeart(world.level, fork.east()));
        assertFalse(TreeFeller.supportsHeart(world.level, heart.above(2)));
        world.blocks.put(heart, s.setValue(CreakingHeartBlock.NATURAL, false));
        assertFalse(TreeFeller.supportsHeart(world.level, soil.above()));
        assertFalse(TreeFeller.supportsHeart(world.level, heart.above()));
    }

    @Test void unsupportedRootsCannotAnchorFloatingBranches() {
        var world = new TreeTestFixture.MiniWorld(64);
        var pos = new BlockPos(0, 70, 0);
        var root = TreeBlocks.root(WoodFamily.MANGROVE).nodeState(3, false, 1 << Direction.EAST.ordinal());
        world.blocks.put(pos, root);
        world.blocks.put(pos.west(), Blocks.STONE.defaultBlockState());
        assertFalse(TreeFireHandler.rootSupported(world.level, pos, root), "wall without a link");
        world.blocks.put(pos.below(), Blocks.WATER.defaultBlockState());
        assertFalse(TreeFireHandler.rootSupported(world.level, pos, root), "water is not an anchor");
        world.blocks.put(pos.below(), TreeBlocks.branch(WoodFamily.MANGROVE, false).nodeState(8, false, 0));
        assertFalse(TreeFireHandler.rootSupported(world.level, pos, root), "a full-width branch must be traversed");
        world.blocks.put(pos.below(), Blocks.DIRT.defaultBlockState());
        assertTrue(TreeFireHandler.rootSupported(world.level, pos, root));
        world.blocks.remove(pos.below());
        world.blocks.put(pos.east(), Blocks.STONE.defaultBlockState());
        assertTrue(TreeFireHandler.rootSupported(world.level, pos, root), "cave wall");
        world.blocks.remove(pos.east());
        world.blocks.put(pos.above(), Blocks.STONE.defaultBlockState());
        assertTrue(TreeFireHandler.rootSupported(world.level, pos,
                root.setValue(DynamicBranchBlock.connection(Direction.UP), true)), "cave ceiling");
    }
}
