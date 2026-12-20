package dev.freshgenerator.tree;

import java.util.HashMap;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.BambooStalkBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BambooLeaves;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BambooCrownTest {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void crownFirstAndBambooFirstKeepTheSamePrefix() {
        for(int kept=0;kept<=16;kept++) {
            var root=new BlockPos(-16,68,31);
            var stem=Blocks.BAMBOO.defaultBlockState().setValue(BambooStalkBlock.AGE,1);
            var plant=new HashMap<BlockPos,BlockState>();
            plant.put(root.below(),Blocks.GRASS_BLOCK.defaultBlockState());
            for(int i=0;i<17;i++)plant.put(root.above(i),stem);
            plant.put(root.above(17),Blocks.STONE.defaultBlockState());
            var pending=new HashMap<BlockPos,BlockState>();
            var cut=root.above(kept);
            pending.put(cut,Blocks.JUNGLE_LEAVES.defaultBlockState());
            LocalTreeBuffer.trimBamboo(cut,plant::get,pending);
            plant.putAll(pending);
            assertTrue(plant.get(cut).is(Blocks.JUNGLE_LEAVES));
            for(int y=0;y<kept;y++) {
                var part=plant.get(root.above(y));
                assertEquals(1,part.getValue(BambooStalkBlock.AGE));
                assertEquals(kept>=3 && y==kept-1 ? 1 : 0,part.getValue(BambooStalkBlock.STAGE));
                assertEquals(kept<3 || y<kept-3 ? BambooLeaves.NONE :
                        y==kept-3 ? BambooLeaves.SMALL : BambooLeaves.LARGE,part.getValue(BambooStalkBlock.LEAVES));
            }
            for(int y=kept+1;y<17;y++)assertTrue(plant.get(root.above(y)).isAir());
            assertTrue(plant.get(root.above(17)).is(Blocks.STONE));
            assertTrue(plant.get(root.below()).is(Blocks.GRASS_BLOCK));
        }
    }

    @Test void twoIntersectionsRetainBothLeavesEvenInReverseOrder() {
        var root=BlockPos.ZERO;
        var leaf=Blocks.JUNGLE_LEAVES.defaultBlockState();
        for(boolean reverse:new boolean[]{false,true}) {
            var pending=new HashMap<BlockPos,BlockState>();
            pending.put(root.above(),leaf);
            pending.put(root.above(4),leaf);
            for(int y:reverse ? new int[]{4,1} : new int[]{1,4})
                LocalTreeBuffer.trimBamboo(root.above(y),q->q.getY()>=0 && q.getY()<8 ?
                        Blocks.BAMBOO.defaultBlockState() : Blocks.AIR.defaultBlockState(),pending);
            assertFalse(pending.containsKey(root));
            for(int y=1;y<8;y++)assertSame(y==1 || y==4 ? leaf : Blocks.AIR.defaultBlockState(),pending.get(root.above(y)));
        }
    }
}
