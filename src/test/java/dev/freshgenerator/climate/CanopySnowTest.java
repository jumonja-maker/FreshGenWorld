package dev.freshgenerator.climate;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CanopySnowTest {
    private static final long SEED = 6393229714630212995L;
    private static final int X = 29933, Z = 54074;

    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @Test void crownSnowBreaksUpInCoherentPatchesAtTipsAndIsRepeatableAcrossChunkEdges() {
        var support = Blocks.SPRUCE_LEAVES.defaultBlockState();
        var air = Blocks.AIR.defaultBlockState();
        for (long seed : new long[]{SEED, -8316755123L, 194344257L}) {
            int total = 0, near = 0, tips = 0, edges = 0;
            for (int x = X - 48; x <= X + 48; x++) {
                for (int z = Z - 48; z <= Z + 48; z++) {
                    boolean anchor = SnowCover.holdsSnow(seed, x, z, true, 1, support);
                    boolean tip = SnowCover.holdsSnow(seed, x, z, true, 4, air);
                    assertEquals(tip, SnowCover.holdsSnow(seed, x, z, true, 4, air));
                    assertFalse(tip && !anchor);
                    assertFalse(SnowCover.holdsSnow(seed, x, z, true, 7, support));
                    if (anchor) near++;
                    if (tip) tips++;
                    if (tip != SnowCover.holdsSnow(seed, x + 1, z, true, 4, air)) edges++;
                    total++;
                }
            }
            assertTrue(near > total * .60 && near < total * .98);
            assertTrue(tips > total * .06 && tips < total * .50);
            assertTrue(edges > total * .02 && edges < total * .30);
        }
    }

    @Test void groundReceivesMoreSnowWithColdWeatherSparseFoliageAndSnowShedFromTips() {
        int single = 0, triple = 0, dense = 0, winter = 0, shed = 0, deciduous = 0;
        for (int x = X - 48; x <= X + 48; x++) {
            for (int z = Z - 48; z <= Z + 48; z++) {
                int one = SnowCover.floorLayers(SEED, x, z, .04, 1, 0, true);
                int three = SnowCover.floorLayers(SEED, x, z, .04, 3, 0, true);
                int six = SnowCover.floorLayers(SEED, x, z, .04, 6, 0, true);
                int cold = SnowCover.floorLayers(SEED, x, z, .18, 3, 0, true);
                int bare = SnowCover.floorLayers(SEED, x, z, .04, 3, 0, false);
                int broadleaf = SnowCover.floorLayers(SEED, x, z, .04, 0, 3, true);
                assertTrue(one >= three && three >= six && six >= 0);
                assertTrue(cold >= three && cold <= 2 && bare >= three && broadleaf >= three);
                single += one; triple += three; dense += six;
                winter += cold; shed += bare; deciduous += broadleaf;
            }
        }
        assertTrue(single > triple && triple > dense && dense > 0);
        assertTrue(winter > triple && shed > triple && deciduous > triple);
    }

    private static int sample(BlockState middle, int height) {
        var view = (LevelReader) Proxy.newProxyInstance(LevelReader.class.getClassLoader(),
                new Class<?>[]{LevelReader.class}, (proxy, method, args) -> {
                    if (!method.getName().equals("getBlockState")) throw new AssertionError(method.getName());
                    int y = ((BlockPos)args[0]).getY();
                    if (y == 100 + height - 1) return Blocks.SPRUCE_LEAVES.defaultBlockState();
                    if (y == 105) return middle;
                    return Blocks.AIR.defaultBlockState();
                });
        return SnowCover.underCrown(view, new BlockPos(X, 100, Z), new BlockPos.MutableBlockPos(),
                100 + height, SEED, .08);
    }

    @Test void noThroughfallIntoBuildingsThroughFluidsOrAcrossIncompleteScans() {
        for (var b : List.of(Blocks.OAK_PLANKS, Blocks.OAK_LOG, Blocks.STONE, Blocks.BEE_NEST,
                Blocks.GLASS, Blocks.WATER, Blocks.LAVA)) assertEquals(-1, sample(b.defaultBlockState(), 12));
        assertEquals(-1, sample(Blocks.BIRCH_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true), 12));
        assertEquals(-1, sample(Blocks.AIR.defaultBlockState(), SnowCover.TRUNK_SCAN + 1));
        assertTrue(sample(Blocks.AIR.defaultBlockState(), 56) >= 0);
        assertTrue(sample(Blocks.BIRCH_LEAVES.defaultBlockState(), 13) >= 0);
    }
}
