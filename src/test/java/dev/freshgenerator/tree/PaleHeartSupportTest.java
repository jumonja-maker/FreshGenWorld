package dev.freshgenerator.tree;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PaleHeartSupportTest {
    @BeforeAll static void init() { TreeTestFixture.initBlocks(); }

    @Test void onlyThickConnectedWoodSupportsTheHeartAndOnlyFullFacesCarryResin() {
        for (boolean stripped : new boolean[]{false,true}) {
            var branch=TreeBlocks.branch(WoodFamily.PALE_OAK,stripped);
            for (var side:Direction.values()) for (int radius=1;radius<=8;radius++) {
                var state=branch.nodeState(radius,false,1<<side.ordinal());
                assertEquals(radius>=6,DynamicBranchBlock.supportsHeart(state,side));
                assertFalse(DynamicBranchBlock.supportsHeart(state,side.getOpposite()));
                assertEquals(radius==8,DynamicBranchBlock.supportsResin(state));
            }
        }
        for(var side:Direction.values()) {
            var root=TreeBlocks.root(WoodFamily.PALE_OAK).nodeState(6,false,63);
            assertFalse(DynamicBranchBlock.supportsHeart(root,side));
            assertFalse(DynamicBranchBlock.supportsResin(root));
        }
        var vanilla=Blocks.PALE_OAK_LOG.defaultBlockState();
        assertTrue(DynamicBranchBlock.supportsHeart(vanilla,Direction.UP));
        assertTrue(DynamicBranchBlock.supportsResin(vanilla));
    }
}
