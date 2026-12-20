package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeSpecies;
import dev.freshgenerator.forest.CrownCompetition;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DripleafCrownTest {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void crownCrossingLeavesOneHeadAndReturnsWater() {
        var root = new BlockPos(-16, 14, 31);
        var stem = Blocks.BIG_DRIPLEAF_STEM.defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.WEST)
                .setValue(BlockStateProperties.WATERLOGGED, true);
        var plant = new HashMap<BlockPos, BlockState>();
        for (int i = 0; i < 4; i++) plant.put(root.above(i), stem);
        plant.put(root.above(4), Blocks.BIG_DRIPLEAF.defaultBlockState());
        plant.put(root.above(5), Blocks.STONE.defaultBlockState());
        for (int cut = 0; cut <= 4; cut++) {
            var pending = new HashMap<BlockPos, BlockState>();
            BlockPos p = root.above(cut);
            pending.put(p, Blocks.AZALEA_LEAVES.defaultBlockState());
            LocalTreeBuffer.shortenDripleaf(p, plant.get(p), plant::get, pending);
            assertTrue(pending.get(p).is(Blocks.AZALEA_LEAVES));
            if (cut > 0) {
                var leaf = pending.get(p.below());
                assertTrue(leaf.is(Blocks.BIG_DRIPLEAF));
                assertEquals(Direction.WEST, leaf.getValue(BlockStateProperties.HORIZONTAL_FACING));
                assertTrue(leaf.getValue(BlockStateProperties.WATERLOGGED));
            }
            for (int i = cut + 1; i < 4; i++) assertTrue(pending.get(root.above(i)).is(Blocks.WATER));
            if (cut < 4) assertTrue(pending.get(root.above(4)).isAir());
            assertFalse(pending.containsKey(root.above(5)));
        }
    }

    @Test void doubleCutsInEitherOrderLeaveNoUnsupportedHead() {
        var leaf = Blocks.AZALEA_LEAVES.defaultBlockState();
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            for (boolean wet : new boolean[]{false, true}) {
                var base = new BlockPos(-16, 14, 31);
                var stem = Blocks.BIG_DRIPLEAF_STEM.defaultBlockState()
                        .setValue(BlockStateProperties.HORIZONTAL_FACING, dir)
                        .setValue(BlockStateProperties.WATERLOGGED, wet);
                var head = Blocks.BIG_DRIPLEAF.defaultBlockState()
                        .setValue(BlockStateProperties.HORIZONTAL_FACING, dir)
                        .setValue(BlockStateProperties.WATERLOGGED, wet);
                var original = new HashMap<BlockPos, BlockState>();
                original.put(base.below(), Blocks.CLAY.defaultBlockState());
                for (int y = 0; y < 4; y++) original.put(base.above(y), stem);
                original.put(base.above(4), Blocks.BIG_DRIPLEAF.defaultBlockState()
                        .setValue(BlockStateProperties.HORIZONTAL_FACING, dir));
                original.put(base.above(5), Blocks.STONE.defaultBlockState());
                for (int a = 0; a < 5; a++) {
                    for (int b = 0; b < 5; b++) {
                        if (a == b) continue;
                        var pending = new HashMap<BlockPos, BlockState>();
                        for (int cut : new int[]{a, b}) {
                            var p = base.above(cut);
                            pending.put(p, leaf);
                            LocalTreeBuffer.shortenDripleaf(p, original.get(p), original::get, pending);
                        }
                        var reader = (LevelReader) Proxy.newProxyInstance(
                                DripleafCrownTest.class.getClassLoader(), new Class<?>[]{LevelReader.class},
                                (proxy, method, argv) -> {
                                    if (method.getName().equals("getBlockState")) {
                                        return pending.getOrDefault(argv[0], original.getOrDefault(argv[0], Blocks.AIR.defaultBlockState()));
                                    }
                                    throw new UnsupportedOperationException(method.toString());
                                });
                        int low = Math.min(a, b);
                        assertFalse(pending.containsKey(base.above(5)));
                        for (int y = 0; y < 5; y++) {
                            var pos = base.above(y);
                            BlockState expected = (y == a || y == b) ? leaf
                                    : y == low - 1 ? head
                                    : y < low ? stem
                                    : original.get(pos).getFluidState().createLegacyBlock();
                            BlockState actual = reader.getBlockState(pos);
                            assertEquals(expected, actual, "dir=" + dir + " wet=" + wet + " cuts=" + a + "," + b + " y=" + y);
                            if (actual.is(Blocks.BIG_DRIPLEAF) && y > 0) {
                                assertTrue(actual.canSurvive(reader, pos));
                            }
                        }
                    }
                }
            }
        }
    }

    @Test void stackedIndependentDripleavesStayIsolated() {
        var base = new BlockPos(10, 20, -5);
        var stem = Blocks.BIG_DRIPLEAF_STEM.defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH);
        var head = Blocks.BIG_DRIPLEAF.defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH);
        var leaf = Blocks.AZALEA_LEAVES.defaultBlockState();
        var original = new HashMap<BlockPos, BlockState>();
        // Lower plant at y=0..1, upper independent plant directly above at y=2..3
        original.put(base.above(0), stem);
        original.put(base.above(1), head);
        original.put(base.above(2), stem);
        original.put(base.above(3), head);
        for (int[] order : new int[][]{{0, 3}, {3, 0}}) {
            var pending = new HashMap<BlockPos, BlockState>();
            for (int cut : order) {
                pending.put(base.above(cut), leaf);
                LocalTreeBuffer.shortenDripleaf(base.above(cut), original.get(base.above(cut)), original::get, pending);
            }
            assertEquals(leaf, pending.get(base.above(0)));
            assertTrue(pending.get(base.above(1)).isAir());
            assertEquals(head, pending.get(base.above(2)));
            assertEquals(leaf, pending.get(base.above(3)));
        }
    }

    @Test void bufferFlushResolvesDoubleCutsAndRollsBackOnProtectedCell() throws Exception {
        var write = LocalTreeBuffer.class.getDeclaredMethod("write", BlockPos.class, BlockState.class);
        write.setAccessible(true);
        var base = new BlockPos(-16, 14, 31);
        var root = base.west();
        var anchor = new CrownCompetition.Anchor(root.getX(), root.getZ(), 0, root.getY(), 4, "test", null);
        var leaf = Blocks.AZALEA_LEAVES.defaultBlockState();

        for (boolean wet : new boolean[]{false, true}) {
            for (int a = 0; a < 5; a++) {
                for (int b = 0; b < 5; b++) {
                    if (a == b) continue;
                    int first = a, second = b;
                    var world = new HashMap<BlockPos, BlockState>();
                    var stem = Blocks.BIG_DRIPLEAF_STEM.defaultBlockState()
                            .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH)
                            .setValue(BlockStateProperties.WATERLOGGED, wet);
                    for (int y = 0; y < 4; y++) world.put(base.above(y), stem);
                    world.put(base.above(4), Blocks.BIG_DRIPLEAF.defaultBlockState()
                            .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH));
                    world.put(base.below(), Blocks.CLAY.defaultBlockState());
                    var level = (WorldGenLevel) Proxy.newProxyInstance(
                            DripleafCrownTest.class.getClassLoader(), new Class<?>[]{WorldGenLevel.class},
                            (proxy, method, argv) -> switch (method.getName()) {
                                case "getBlockState" -> world.getOrDefault(argv[0], Blocks.AIR.defaultBlockState());
                                case "isInsideBuildHeight", "ensureCanWrite", "hasChunk" -> true;
                                case "setBlock" -> {
                                    world.put(((BlockPos) argv[0]).immutable(), (BlockState) argv[1]);
                                    yield true;
                                }
                                default -> throw new UnsupportedOperationException(method.toString());
                            });
                    boolean committed = CrownCompetition.run(level, anchor, (x, z) -> List.of(),
                            s -> new CrownCompetition.Guide(new long[0], 0, 0, 0), () -> {
                                var buffer = new LocalTreeBuffer(level, root, TreeSpecies.AZALEA, null,
                                        LocalTreeBuffer.Protection.ALLOW_ALL, false, Set.of(), Set.of());
                                try {
                                    write.invoke(buffer, base.above(first), leaf);
                                    write.invoke(buffer, base.above(second), leaf);
                                    return buffer.flush();
                                } catch (Exception e) {
                                    throw new RuntimeException(e);
                                }
                            });
                    assertTrue(committed);
                    int low = Math.min(a, b);
                    for (int y = 0; y < 5; y++) {
                        var pos = base.above(y);
                        var st = level.getBlockState(pos);
                        if (st.is(Blocks.BIG_DRIPLEAF)) {
                            assertEquals(low - 1, y);
                            if (y > 0) assertTrue(st.canSurvive(level, pos));
                        }
                    }
                }
            }
        }

        // Protected upper segment must roll back the whole tree instead of leaving an orphaned top
        var protectedPos = base.above(4);
        var world = new HashMap<BlockPos, BlockState>();
        var stem = Blocks.BIG_DRIPLEAF_STEM.defaultBlockState();
        for (int y = 0; y < 4; y++) world.put(base.above(y), stem);
        world.put(protectedPos, Blocks.BIG_DRIPLEAF.defaultBlockState());
        world.put(base.below(), Blocks.CLAY.defaultBlockState());
        var snapshot = new HashMap<>(world);
        var level = (WorldGenLevel) Proxy.newProxyInstance(
                DripleafCrownTest.class.getClassLoader(), new Class<?>[]{WorldGenLevel.class},
                (proxy, method, argv) -> switch (method.getName()) {
                    case "getBlockState" -> world.getOrDefault(argv[0], Blocks.AIR.defaultBlockState());
                    case "isInsideBuildHeight", "ensureCanWrite", "hasChunk" -> true;
                    case "setBlock" -> {
                        world.put(((BlockPos) argv[0]).immutable(), (BlockState) argv[1]);
                        yield true;
                    }
                    default -> throw new UnsupportedOperationException(method.toString());
                });
        boolean committed = CrownCompetition.run(level, anchor, (x, z) -> List.of(),
                s -> new CrownCompetition.Guide(new long[0], 0, 0, 0), () -> {
                    var buffer = new LocalTreeBuffer(level, root, TreeSpecies.AZALEA, null,
                            pos -> !pos.equals(protectedPos), false, Set.of(), Set.of());
                    try {
                        write.invoke(buffer, base.above(1), leaf);
                        return buffer.flush();
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });
        assertFalse(committed);
        assertEquals(snapshot, world);
    }
}
