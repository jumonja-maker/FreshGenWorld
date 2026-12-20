package dev.freshgenerator.underground;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import dev.freshgenerator.forest.CrownCompetition;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GardenFloorTest {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void onlyDryDripleafIsGroundCover() {
        for (var b : new net.minecraft.world.level.block.Block[]{Blocks.BIG_DRIPLEAF, Blocks.BIG_DRIPLEAF_STEM}) {
            var dry = b.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, false);
            assertTrue(CrownCompetition.cover(dry));
            assertFalse(CrownCompetition.cover(dry.setValue(BlockStateProperties.WATERLOGGED, true)));
        }
    }

    @Test void moistureFollowsTheLocalFloor() {
        for (double floor : new double[]{-81, 0, 27.5, 95}) {
            assertTrue(CaveGardenDecor.dampFloor(floor, floor, 0.1));
            assertFalse(CaveGardenDecor.dampFloor(floor, floor, 0.04));
            assertFalse(CaveGardenDecor.dampFloor(floor + 1, floor, 0.1));
            assertTrue(CaveGardenDecor.dampFloor(floor - 2.5, floor, 0.1));
            assertFalse(CaveGardenDecor.dampFloor(floor - 3, floor, 1));
            assertFalse(CaveGardenDecor.dampFloor(floor + 3, floor, 1));
        }
        assertFalse(CaveGardenDecor.dampFloor(0, Double.NaN, 1));
    }
}
