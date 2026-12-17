package dev.freshgenerator.underground;

import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SpeleothemBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VolcanicCaveDecorTest {
    @BeforeAll static void setup() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @FunctionalInterface interface Terrain { Block block(int x, int y, int z); }

    /** No neighbours, live climate queries or light engine available at this stage. */
    static final class Site {
        final Terrain terrain;
        final Map<BlockPos, BlockState> writes = new HashMap<>();
        final WorldGenLevel level;

        Site(Terrain terrain) {
            this.terrain = terrain;
            level = (WorldGenLevel) Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                    new Class<?>[]{WorldGenLevel.class}, (proxy, method, args) -> {
                        BlockPos p = (BlockPos) args[0];
                        return switch (method.getName()) {
                            case "getBlockState" -> get(p);
                            case "getFluidState" -> get(p).getFluidState();
                            case "isEmptyBlock" -> get(p).isAir();
                            case "setBlock" -> {
                                writes.put(p.immutable(), (BlockState) args[1]);
                                yield true;
                            }
                            default -> throw new AssertionError(method.getName());
                        };
                    });
        }

        BlockState get(BlockPos p) {
            BlockState s = writes.get(p);
            return s == null ? terrain.block(p.getX(), p.getY(), p.getZ()).defaultBlockState() : s;
        }

        void check(int x0, int z0) {
            writes.forEach((p, s) -> {
                assertEquals(x0 >> 4, p.getX() >> 4);
                assertEquals(z0 >> 4, p.getZ() >> 4);
                assertTrue(s.getFluidState().isEmpty());
                assertTrue(s.canSurvive(level, p), () -> s + " at " + p);
            });
        }
    }

    @Test void tubeRetainsThreeBlocksOfHeadroomAndAFreeCentre() {
        int drip = 0, curb = 0, mineral = 0;
        for (int j = -24; j < 24; j++) {
            int z0 = j * 16;
            Site s = new Site((x, y, z) -> x >= 5 && x <= 10 && y > 100 && y <= 105 ? Blocks.AIR : Blocks.BASALT);
            var tube = new TubeInterior(s.level, j, 0, z0, List.of());
            for (int z = z0; z < z0 + 16; z++) for (int x = 5; x <= 10; x++)
                tube.column(x, 100, 105, z, 119, true, false);
            s.check(0, z0);
            for (var entry : s.writes.entrySet()) {
                var p = entry.getKey();
                BlockState b = entry.getValue();
                if (p.getY() == 101) {
                    assertTrue(p.getX() == 5 || p.getX() == 10);
                    assertTrue(b.is(Blocks.BLACKSTONE_SLAB) || b.is(Blocks.TUFF_SLAB));
                    curb++;
                } else if (p.getY() == 100) {
                    assertTrue(b.is(Blocks.BLACKSTONE) || b.is(Blocks.OBSIDIAN));
                    mineral++;
                } else {
                    assertTrue(p.getY() >= 104);
                    if (b.is(Blocks.POINTED_DRIPSTONE))
                        assertEquals(Direction.DOWN, b.getValue(SpeleothemBlock.TIP_DIRECTION));
                    if (p.getY() == 105 && (b.is(Blocks.BASALT) || b.is(Blocks.POINTED_DRIPSTONE))) drip++;
                }
            }
        }
        assertTrue(drip >= 120 && drip <= 500, "lavacicles " + drip);
        assertTrue(curb >= 230 && curb <= 640, "curbs " + curb);
        assertTrue(mineral >= 40 && mineral <= 240, "glassy floor " + mineral);
    }

    @Test void aLowTubeGetsNeitherPendantsNorCurtains() {
        var s = new Site((x, y, z) -> y >= 100 && y <= 102 ? Blocks.AIR : Blocks.BASALT);
        var tube = new TubeInterior(s.level, 42, 0, 0, List.of());
        for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) tube.column(x, 99, 102, z, 109, true, true);
        for (BlockPos p : s.writes.keySet()) assertEquals(99, p.getY());
    }

    @Test void collapseRubbleNeedsSupportAndClimate() {
        for (boolean dry : new boolean[]{true, false}) {
            Site s = new Site((x, y, z) -> y == 102 || x > 6 && y == 101 ? Blocks.BASALT : Blocks.AIR);
            var tube = new TubeInterior(s.level, 42, 0, 0, List.of());
            for (int x = 1; x < 15; x++) for (int z = 1; z < 15; z++) tube.oasis(x, 102, z, dry);
            s.check(0, 0);
            assertFalse(s.writes.isEmpty());
            for (var e : s.writes.entrySet()) {
                assertTrue(e.getKey().getX() > 6);
                if (dry) {
                    assertTrue(e.getValue().is(Blocks.GRAVEL) || e.getValue().is(Blocks.SAND) || e.getValue().is(Blocks.DEAD_BUSH));
                } else assertFalse(e.getValue().is(Blocks.GRAVEL) || e.getValue().is(Blocks.SAND));
            }
        }
    }

    @Test void aHighRoofCarriesGroupsOfUnevenPendants() {
        int[] dry = new int[256];
        Arrays.fill(dry, -80 + CaveDressing.HEAT);
        int longRoots = 0, shortRoots = 0;
        for (int j = 0; j < 8; j++) {
            Site s = new Site((x, y, z) -> y < -91 && y > -99 ? Blocks.AIR : Blocks.BASALT);
            var vents = new MagmaVents(s.level, j, 0, 0, List.of());
            for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) vents.exposed(x, -91, z, false, true);
            vents.finish(dry, List.of());
            s.check(0, 0);
            for (var e : s.writes.entrySet()) {
                if (!e.getValue().is(Blocks.BASALT)) continue;
                BlockPos p = e.getKey();
                assertTrue(p.getY() >= -95 && p.getY() < -91);
                assertTrue(s.get(p.above()).is(Blocks.BASALT));
                if (p.getY() == -95) longRoots++;
                if (p.getY() == -92) shortRoots++;
            }
        }
        assertTrue(longRoots > 0);
        assertTrue(shortRoots >= 2 * longRoots);
    }

    @Test void ventsFollowHeatAndProtectTheLavaChannel() {
        int[] dry = new int[256];
        Arrays.fill(dry, -86 + CaveDressing.HEAT);
        int deposits = 0, spikes = 0, glass = 0;
        for (int j = -24; j < 24; j++) {
            int z0 = 16 * j;
            Site s = new Site((x, y, z) -> y > -98 ? Blocks.AIR : y == -98 && x == 5 ? Blocks.LAVA
                    : y == -98 && x == 12 ? Blocks.MAGMA_BLOCK : Blocks.BLACKSTONE);
            var vents = new MagmaVents(s.level, j, 0, z0, List.of());
            for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) vents.exposed(x, -98, z, true, false);
            vents.finish(dry, List.of());
            s.check(0, z0);
            for (var e : s.writes.entrySet()) {
                int x = e.getKey().getX();
                assertNotEquals(5, x);
                assertNotEquals(12, x);
                BlockState state = e.getValue();
                if (state.is(Blocks.SULFUR_SPIKE)) {
                    assertEquals(Direction.UP, state.getValue(SpeleothemBlock.TIP_DIRECTION));
                    spikes++;
                } else if (state.is(Blocks.OBSIDIAN) || state.is(Blocks.CRYING_OBSIDIAN)) {
                    assertEquals(1, Math.abs(x - 5));
                    glass++;
                } else {
                    assertTrue(state.is(Blocks.SULFUR) || state.is(Blocks.POTENT_SULFUR));
                    deposits++;
                }
            }
        }
        assertTrue(glass >= 15 && glass < 150, "glassy rim " + glass);
        assertTrue(deposits >= 350 && deposits <= 1750, "fumaroles " + deposits);
        assertTrue(spikes >= 100 && spikes < deposits, "spikes " + spikes);
    }

    @Test void aStructureOrAbsenceOfHeatPreventsFumaroles() {
        int[] dry = new int[256];
        Arrays.fill(dry, -85 + CaveDressing.HEAT);
        for (boolean hot : new boolean[]{false, true}) {
            Site s = new Site((x, y, z) -> y > -98 ? Blocks.AIR : hot && x == 8 ? Blocks.MAGMA_BLOCK : Blocks.BLACKSTONE);
            var vents = new MagmaVents(s.level, 42, 0, 0,
                    hot ? List.of(new BoundingBox(0, -99, 0, 15, -95, 15)) : List.of());
            for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) vents.exposed(x, -98, z, true, false);
            vents.finish(dry, List.of());
            assertTrue(s.writes.isEmpty());
        }
    }
}
