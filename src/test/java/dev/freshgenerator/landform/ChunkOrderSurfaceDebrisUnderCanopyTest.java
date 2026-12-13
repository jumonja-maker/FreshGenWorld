package dev.freshgenerator.landform;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Regression lock for BUG-H08: SurfaceDebris.findGround/sandGround and CoastFormDressing.floor ignore tall overhanging
 * tree canopies (>8..35 blocks above the ground) so chunk decoration order never clips terrain dressing. */
class ChunkOrderSurfaceDebrisUnderCanopyTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static WorldGenLevel mockColumn(Map<BlockPos, BlockState> blocks, int topHeight) {
        return (WorldGenLevel) Proxy.newProxyInstance(
                ChunkOrderSurfaceDebrisUnderCanopyTest.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getMinY" -> -64;
                    case "getMaxY" -> 319;
                    case "getHeight" -> {
                        if (args != null && args.length == 3 && args[0] instanceof Heightmap.Types) yield topHeight + 1;
                        yield 384;
                    }
                    case "getBlockState" -> blocks.getOrDefault(args[0], Blocks.AIR.defaultBlockState());
                    default -> throw new AssertionError(method.getName());
                });
    }

    @Test
    void findGroundSandGroundAndCoastFloorMatchWithAndWithoutTallOverhangingCanopy() {
        int groundY = 72;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

        // Order A: chunk (0,0) generated BEFORE neighbor (1,0)'s canopy overhangs x=15.
        Map<BlockPos, BlockState> bareGrass = new HashMap<>();
        bareGrass.put(new BlockPos(15, groundY, 8), Blocks.GRASS_BLOCK.defaultBlockState());
        WorldGenLevel bareGrassLevel = mockColumn(bareGrass, groundY);

        Map<BlockPos, BlockState> bareSand = new HashMap<>();
        bareSand.put(new BlockPos(15, groundY, 8), Blocks.SAND.defaultBlockState());
        WorldGenLevel bareSandLevel = mockColumn(bareSand, groundY);

        // Order B: neighbor chunk (1,0) already decorated a 28-block-tall overhanging canopy above (15, 72, 8).
        Map<BlockPos, BlockState> canopyGrass = new HashMap<>(bareGrass);
        Map<BlockPos, BlockState> canopySand = new HashMap<>(bareSand);
        int canopyTop = groundY + 28;
        for (int y = groundY + 18; y <= canopyTop; y++) {
            BlockState s = Blocks.OAK_LEAVES.defaultBlockState();
            canopyGrass.put(new BlockPos(15, y, 8), s);
            canopySand.put(new BlockPos(15, y, 8), s);
        }
        WorldGenLevel canopyGrassLevel = mockColumn(canopyGrass, canopyTop);
        WorldGenLevel canopySandLevel = mockColumn(canopySand, canopyTop);

        // Must return the EXACT same groundY regardless of chunk generation order!
        assertEquals(groundY, SurfaceDebris.findGround(bareGrassLevel, cursor, 15, 8));
        assertEquals(groundY, SurfaceDebris.findGround(canopyGrassLevel, cursor, 15, 8),
                "SurfaceDebris.findGround must ignore 28-block overhanging canopy");

        assertEquals(groundY, SurfaceDebris.sandGround(bareSandLevel, cursor, 15, 8));
        assertEquals(groundY, SurfaceDebris.sandGround(canopySandLevel, cursor, 15, 8),
                "SurfaceDebris.sandGround must ignore 28-block overhanging canopy");

        assertEquals(groundY, CoastFormDressing.floor(bareGrassLevel, cursor, 15, 8));
        assertEquals(groundY, CoastFormDressing.floor(canopyGrassLevel, cursor, 15, 8),
                "CoastFormDressing.floor must ignore 28-block overhanging canopy");
    }
}
