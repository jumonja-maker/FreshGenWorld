package dev.freshgenerator.climate;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SnowGroundTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    private static int sample(BlockState top, BlockState floor) {
        var view = (LevelReader) Proxy.newProxyInstance(LevelReader.class.getClassLoader(),
                new Class<?>[]{LevelReader.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getHeight" -> 257;
                    case "getMinY" -> -112;
                    case "getBlockState" -> switch (((BlockPos) args[0]).getY()) {
                        case 256 -> top;
                        case 241 -> floor;
                        default -> Blocks.AIR.defaultBlockState();
                    };
                    default -> throw new AssertionError(method.getName());
                });
        return SnowCover.ground(view, 0, 0);
    }

    @Test void canopyAndWildNestsUseTheFloorButBuildingsKeepTheirOwnHeight() {
        for (var top : List.of(Blocks.OAK_LOG, Blocks.PALE_OAK_LOG, Blocks.POPLAR_LOG,
                Blocks.BEE_NEST, Blocks.MUSHROOM_STEM,
                Blocks.RED_MUSHROOM_BLOCK, Blocks.BROWN_MUSHROOM_BLOCK)) {
            assertEquals(242, sample(top.defaultBlockState(), Blocks.DIRT.defaultBlockState()));
            assertEquals(242, sample(top.defaultBlockState(), Blocks.WATER.defaultBlockState()));
            assertEquals(257, sample(top.defaultBlockState(), Blocks.AIR.defaultBlockState()));
        }
        for (var roof : List.of(Blocks.OAK_PLANKS, Blocks.BEEHIVE, Blocks.STONE, Blocks.STRIPPED_OAK_LOG))
            assertEquals(257, sample(roof.defaultBlockState(), Blocks.DIRT.defaultBlockState()));
        assertEquals(257, sample(Blocks.OAK_LOG.defaultBlockState().setValue(BlockStateProperties.AXIS,
                Direction.Axis.X), Blocks.DIRT.defaultBlockState()));
    }
}
