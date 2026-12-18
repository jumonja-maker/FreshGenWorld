package dev.freshgenerator.hydrology;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static dev.freshgenerator.core.LandBiomeRules.*;
import static net.minecraft.world.level.block.Blocks.*;
import static org.junit.jupiter.api.Assertions.*;

class SmallPoolTest {
    private static final long SEED = 8605871460711074316L;

    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @Test void noMoreSingleCellHolesInTheReportedGravelStrip() {
        for (int[] xz : new int[][] {{-357,-506}, {-358,-504}, {-358,-502}, {-357,-501}}) {
            BlockPos pos = new BlockPos(xz[0], 63, xz[1]);
            assertTrue(SmallPool.footprint(SEED, pos,
                    p -> SmallPool.substrate(SmallPool.SHORE, GRAVEL.defaultBlockState(), GRAVEL.defaultBlockState()))
                    .isEmpty());
        }
        for (Block b : new Block[]{GRAVEL, SAND, RED_SAND, ROOTED_DIRT, MUD, OAK_LOG, WATER, AIR, STONE_SLAB}) {
            assertFalse(SmallPool.substrate(SmallPool.SHORE, b.defaultBlockState(), STONE.defaultBlockState()));
            assertFalse(SmallPool.substrate(SmallPool.SHORE, CALCITE.defaultBlockState(), b.defaultBlockState()));
        }
    }

    @Test void stoneAndWetlandPoolsRespectTheirOwnSubstrate() {
        for (Block b : new Block[]{STONE, GRANITE, ANDESITE, DIORITE, TUFF, CALCITE}) {
            assertTrue(SmallPool.substrate(SmallPool.SHORE, b.defaultBlockState(), CALCITE.defaultBlockState()));
        }
        for (String id : List.of(TUNDRA, PARAMO, FEN)) {
            assertTrue(SmallPool.substrate(id, GRASS_BLOCK.defaultBlockState(), DIRT.defaultBlockState()));
            assertTrue(SmallPool.substrate(id, MOSS_BLOCK.defaultBlockState(), MUD.defaultBlockState()));
            assertFalse(SmallPool.substrate(id, ROOTED_DIRT.defaultBlockState(), DIRT.defaultBlockState()));
            assertFalse(SmallPool.substrate(id, DIRT.defaultBlockState(), GRAVEL.defaultBlockState()));
            assertFalse(SmallPool.substrate(id, STONE.defaultBlockState(), STONE.defaultBlockState()));
        }
        assertTrue(SmallPool.substrate(SALT_FLAT, CALCITE.defaultBlockState(), CALCITE.defaultBlockState()));
        assertFalse(SmallPool.substrate(SALT_FLAT, GRASS_BLOCK.defaultBlockState(), CLAY.defaultBlockState()));
        assertFalse(SmallPool.substrate("minecraft:forest", DIRT.defaultBlockState(), DIRT.defaultBlockState()));
    }

    @Test void aNarrowShelfFitsExactlyOrIsLeftIntact() {
        BlockPos start = new BlockPos(-175, 64, -389);
        Set<BlockPos> shelf = Set.of(start, start.east(), start.north(), start.east().north(), start.east(2).north());
        assertEquals(shelf, Set.copyOf(SmallPool.footprint(SEED, start, shelf::contains)));
        for (BlockPos hole : shelf) {
            assertTrue(SmallPool.footprint(SEED, start, p -> shelf.contains(p) && !p.equals(hole)).isEmpty());
        }
        assertTrue(SmallPool.footprint(SEED, start, p -> p.getX() == start.getX()).isEmpty());
    }

    @Test void everyShapeHasAConnectedCoreAndNoStraightRectangularCut() {
        BlockPos start = new BlockPos(-358, 63, -504);
        Set<Set<BlockPos>> variants = new HashSet<>();
        Set<Integer> sizes = new HashSet<>();
        for (long seed = SEED; seed < SEED + 512; seed++) {
            List<BlockPos> cells = SmallPool.footprint(seed, start, p -> true);
            assertEquals(cells, SmallPool.footprint(seed, start, p -> true));
            checkShape(cells);
            variants.add(Set.copyOf(cells));
            sizes.add(cells.size());
        }
        assertEquals(Set.of(5, 7, 9), sizes);
        assertTrue(variants.size() > 40);
    }

    @Test void completePoolAndRimStayWithinTheSameChunkAcrossZero() {
        for (boolean coast : new boolean[]{true, false}) {
            int margin = coast ? 1 : 2;
            for (int x = -17; x <= 16; x++) for (int z = -17; z <= 16; z++) {
                int x0 = x & ~15, z0 = z & ~15;
                BlockPos origin = new BlockPos(x, 64, z);
                var cells = SmallPool.footprint(SEED, origin,
                        p -> SmallPool.interior(coast, p.getX() - x0, p.getZ() - z0));
                boolean inside = x - x0 >= margin && x - x0 < 16 - margin
                        && z - z0 >= margin && z - z0 < 16 - margin;
                assertEquals(inside, !cells.isEmpty());
                if (!inside) continue;
                checkShape(cells);
                for (BlockPos p : cells) {
                    assertTrue(p.getX() >= x0 + margin && p.getX() < x0 + 16 - margin);
                    assertTrue(p.getZ() >= z0 + margin && p.getZ() < z0 + 16 - margin);
                }
            }
        }
    }

    private static void checkShape(List<BlockPos> cells) {
        assertTrue(Set.of(5, 7, 9).contains(cells.size()));
        assertEquals(cells.size(), Set.copyOf(cells).size());
        assertTrue(cells.stream().anyMatch(p -> cells.contains(p.east())
                && cells.contains(p.south()) && cells.contains(p.east().south())));
        int xMin = Integer.MAX_VALUE, xMax = Integer.MIN_VALUE, zMin = xMin, zMax = xMax;
        for (int i = 0; i < cells.size(); i++) {
            BlockPos p = cells.get(i);
            assertEquals(cells.getFirst().getY(), p.getY());
            if (i > 0) assertTrue(cells.subList(0, i).stream().anyMatch(q ->
                    Math.abs(p.getX() - q.getX()) + Math.abs(p.getZ() - q.getZ()) == 1));
            xMin = Math.min(xMin, p.getX());
            zMin = Math.min(zMin, p.getZ());
            xMax = Math.max(xMax, p.getX());
            zMax = Math.max(zMax, p.getZ());
        }
        assertTrue((xMax - xMin + 1) * (zMax - zMin + 1) > cells.size());
    }
}
