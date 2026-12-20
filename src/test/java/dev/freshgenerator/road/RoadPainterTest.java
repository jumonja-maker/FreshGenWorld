package dev.freshgenerator.road;

import dev.freshgenerator.core.road.RoadLine;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** The blocks of a worn path (code audit 01.12: dirt_path alone, holes on the axis where trees grew). */
class RoadPainterTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @Test void nativeBlocksAndNothingTakesRootOnTheAxis() {
        Set<Block> path = Set.of(Blocks.DIRT_PATH, Blocks.GRAVEL, Blocks.COARSE_DIRT, Blocks.PODZOL, Blocks.ROOTED_DIRT, Blocks.MUD);
        Map<String, Map<Block, Integer>> edges = new HashMap<>();
        int axisPath = 0, axisAll = 0;
        for (String climate : List.of("open", "conifer", "forest", "dry", "arid", "cold"))
            for (int surface = 0; surface < 4; surface++)
                for (int x = -150; x < 150; x++) for (int z = -40; z < 40; z++) {
                    Block a = RoadPainter.material(RoadPainter.AXIS, surface, climate, 42, x, z).getBlock();
                    Block e = RoadPainter.material(RoadPainter.EDGE, surface, climate, 42, x, z).getBlock();
                    assertTrue(a == Blocks.DIRT_PATH || a == Blocks.GRAVEL, "no soil a tree or plant takes root in on the axis: " + a);
                    assertTrue(path.contains(e), "a native path block: " + e);
                    if (surface == 0) { axisAll++; if (a == Blocks.DIRT_PATH) axisPath++; }
                    edges.computeIfAbsent(climate + "/" + surface, k -> new HashMap<>()).merge(e, 1, Integer::sum);
                }
        assertTrue(axisPath > 0.85 * axisAll, "mostly a dirt path on level dry ground: " + axisPath + " of " + axisAll);
        assertTrue(edges.get("conifer/0").containsKey(Blocks.PODZOL), "podzol at the edges in the taiga");
        assertTrue(edges.get("forest/0").containsKey(Blocks.ROOTED_DIRT), "rooted dirt in forests");
        assertTrue(edges.get("open/1").containsKey(Blocks.MUD) && !edges.get("open/0").containsKey(Blocks.MUD), "mud only by the water");
        assertTrue(edges.get("dry/0").getOrDefault(Blocks.COARSE_DIRT, 0) > edges.get("cold/0").getOrDefault(Blocks.COARSE_DIRT, 0), "coarse dirt on dry land");
        assertTrue(edges.get("open/2").getOrDefault(Blocks.GRAVEL, 0) > 2 * edges.get("open/0").getOrDefault(Blocks.GRAVEL, 0), "gravel on slopes");
    }

    @Test void theAxisOfAPaintedStretchHasNoHoles() {
        for (float density : new float[]{0.75f, 0.8f, 1f}) {
            assertEquals(1, RoadLine.chance(0.3, 1.0, density), 1e-9);
            assertEquals(1, RoadLine.chance(RoadLine.AXIS, 0.55, density), 1e-9);
        }
        assertTrue(RoadLine.chance(0.3, 1.0, 0.25f) < 0.5, "fading into a gap");
        assertEquals(0.9 * 0.8, RoadLine.chance(0.9, 1.0, 0.8f), 1e-6);
        assertEquals(0.45 * 0.8, RoadLine.chance(1.3, 1.0, 0.8f), 1e-6);
        assertEquals(0, RoadLine.chance(1.6, 1.0, 0.8f), 1e-9);
    }

    @Test void aFrozenRiverStillNeedsPiersToTheBed() {
        for (Block b : List.of(Blocks.AIR, Blocks.ICE, Blocks.FROSTED_ICE, Blocks.PACKED_ICE, Blocks.BLUE_ICE, Blocks.WATER))
            assertTrue(RoadPainter.pierVoid(b.defaultBlockState()), b.toString());
        for (Block b : List.of(Blocks.LAVA, Blocks.STONE, Blocks.OAK_SLAB, Blocks.OAK_PLANKS))
            assertFalse(RoadPainter.pierVoid(b.defaultBlockState()), b.toString());
        assertFalse(RoadPainter.pierVoid(Blocks.OAK_SLAB.defaultBlockState()
                .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED, true)));
    }

    @Test void thresholdsFollowTheShares() {
        double last = -1;
        for (double share = 0; share <= 1; share += 0.01) {
            double t = RoadPainter.threshold(share);
            assertTrue(t >= last, "monotonic at " + share);
            last = t;
        }
        assertEquals(0.501, RoadPainter.threshold(0.5), 1e-9);
    }

    private WorldGenLevel terrain(Map<BlockPos, BlockState> blocks) {
        return (WorldGenLevel) java.lang.reflect.Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getBlockState" -> blocks.getOrDefault(args[0], Blocks.AIR.defaultBlockState());
                    case "getMinY" -> -112;
                    case "getHeight" -> blocks.keySet().stream()
                            .filter(p -> p.getX() == (int) args[1] && p.getZ() == (int) args[2])
                            .mapToInt(p -> p.getY() + 1).max().orElse(-112);
                    case "setBlock" -> {
                        blocks.put(((BlockPos) args[0]).immutable(), (BlockState) args[1]);
                        yield true;
                    }
                    default -> throw new AssertionError(method.getName());
                });
    }

    @Test void exitGradeUsesBothCornersAndTheActualRecessedPathHeight() {
        for (Direction side : Direction.Plane.HORIZONTAL) for (boolean down : new boolean[]{true, false}) {
            BlockPos low = new BlockPos(-8, 101, -9);
            BlockPos high = low.relative(side).above(2);
            BlockPos before = low.relative(side.getOpposite()).relative(side.getClockWise());
            BlockPos after = high.relative(side).relative(side.getClockWise()).above();
            for (int mode = 0; mode <= 6; mode++) {
                Map<BlockPos, BlockState> blocks = new HashMap<>();
                blocks.put(low, Blocks.GRASS_BLOCK.defaultBlockState());
                blocks.put(high, Blocks.GRASS_BLOCK.defaultBlockState());
                blocks.put(before, Blocks.DIRT_PATH.defaultBlockState());
                blocks.put(after, Blocks.DIRT_PATH.defaultBlockState());
                if (mode != 1) blocks.put(low.relative(side.getOpposite()), Blocks.GRASS_BLOCK.defaultBlockState());
                if (mode != 2) blocks.put(high.relative(side), Blocks.DIRT_PATH.defaultBlockState());
                if (mode == 3) blocks.put(low.above(), Blocks.WATER.defaultBlockState());
                if (mode == 4) blocks.put(low.above(3), Blocks.OAK_LOG.defaultBlockState());
                if (mode == 5) blocks.put(high, Blocks.STONE.defaultBlockState());
                // Full gravel at the upper end would require a 1 + 1/16 ascent.
                if (mode == 6) blocks.put(after, Blocks.GRAVEL.defaultBlockState());
                var original = Map.copyOf(blocks);
                var level = terrain(blocks);
                var at = new BlockPos.MutableBlockPos();
                boolean changed = down ? RoadPainter.joinStep(level, after, high, low, before, at)
                        : RoadPainter.joinStep(level, before, low, high, after, at);
                assertEquals(mode == 0, changed, "case " + mode + " " + side + " " + down);
                if (changed) {
                    assertTrue(blocks.get(low).is(Blocks.DIRT));
                    assertTrue(blocks.get(low.above()).is(Blocks.DIRT_PATH));
                    assertTrue(blocks.get(high).is(Blocks.DIRT_PATH));
                    assertSame(original.get(before), blocks.get(before));
                    assertSame(original.get(after), blocks.get(after));
                } else assertEquals(original, blocks);
            }
        }
    }
}
