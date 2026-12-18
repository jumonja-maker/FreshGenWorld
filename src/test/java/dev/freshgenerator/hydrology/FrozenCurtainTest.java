package dev.freshgenerator.hydrology;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FrozenCurtainTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @Test void freezeBothTheLateralSpillAndTheFallingColumn() {
        var water = Blocks.WATER.defaultBlockState();
        for (int level = 1; level <= 15; level++)
            assertTrue(HydroIce.flowingWater(water.setValue(LiquidBlock.LEVEL, level)));
    }

    @Test void stopAtThePoolOrTheFirstObstruction() {
        assertFalse(HydroIce.flowingWater(Blocks.WATER.defaultBlockState()));
        assertFalse(HydroIce.flowingWater(Blocks.ICE.defaultBlockState()));
        assertFalse(HydroIce.flowingWater(Blocks.AIR.defaultBlockState()));
        assertFalse(HydroIce.flowingWater(Blocks.LAVA.defaultBlockState().setValue(LiquidBlock.LEVEL, 8)));
        assertFalse(HydroIce.flowingWater(Blocks.STONE_SLAB.defaultBlockState()
                .setValue(BlockStateProperties.WATERLOGGED, true)));
    }
}
