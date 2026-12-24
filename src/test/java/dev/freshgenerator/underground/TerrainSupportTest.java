package dev.freshgenerator.underground;

import com.mojang.serialization.Lifecycle;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PointedDripstoneBlock;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.*;

class TerrainSupportTest {
    private static PalettedContainerFactory factory;
    private static LevelReader neighbour;

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var biomes = new MappedRegistry<Biome>(Registries.BIOME, Lifecycle.stable());
        var vanilla = VanillaRegistries.createWorldLookup().lookupOrThrow(Registries.BIOME);
        biomes.register(Biomes.PLAINS, vanilla.getOrThrow(Biomes.PLAINS).value(), RegistrationInfo.BUILT_IN);
        biomes.freeze();
        factory = PalettedContainerFactory.create(biomes);
        neighbour = (LevelReader) Proxy.newProxyInstance(LevelReader.class.getClassLoader(),
                new Class<?>[]{LevelReader.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getBlockState")) return Blocks.AIR.defaultBlockState();
                    throw new AssertionError(method.getName());
                });
    }

    private ProtoChunk chunk() {
        return new ProtoChunk(new ChunkPos(-1, -2), UpgradeData.EMPTY, LevelHeightAccessor.create(-64, 144), factory, null);
    }

    @Test void gravelLensOverAShallowCaveKeepsItsSurfaceAndTheVoid() {
        var c = chunk();
        BlockPos roof = new BlockPos(-14, 64, -29);
        BlockPos solid = roof.east(3), buried = roof.east(5), deep = roof.below(44);
        for (var p : new BlockPos[]{roof, solid, buried, deep}) {
            c.setBlockState(p.below(), Blocks.CAVE_AIR.defaultBlockState(), 18);
            c.setBlockState(p, Blocks.GRAVEL.defaultBlockState(), 18);
            c.setBlockState(p.above(), Blocks.GRAVEL.defaultBlockState(), 18);
            c.setBlockState(p.above(2), Blocks.DIRT.defaultBlockState(), 18);
            c.setBlockState(p.above(3), Blocks.GRASS_BLOCK.defaultBlockState(), 18);
        }
        c.setBlockState(solid.below(), Blocks.DIRT.defaultBlockState(), 18);
        for (int dy = 3; dy <= 13; dy++) c.setBlockState(buried.above(dy), Blocks.DIRT.defaultBlockState(), 18);
        TerrainSupport.finish(neighbour, c);
        // A feature from the next chunk replaces an edge block after our own pass.
        BlockPos edge = new BlockPos(-1, 72, -24);
        c.setBlockState(edge.below(), Blocks.CAVE_AIR.defaultBlockState(), 18);
        for (int dy = 0; dy <= 6; dy++) c.setBlockState(edge.above(dy), Blocks.GRAVEL.defaultBlockState(), 18);
        TerrainSupport.braceGravel(c);
        assertTrue(c.getBlockState(edge.below()).is(Blocks.CAVE_AIR));
        assertTrue(c.getBlockState(edge).is(Blocks.STONE));
        assertTrue(c.getBlockState(edge.above()).is(Blocks.GRAVEL));
        assertTrue(c.getBlockState(roof.below()).is(Blocks.CAVE_AIR));
        assertTrue(c.getBlockState(roof).is(Blocks.STONE));
        assertTrue(c.getBlockState(roof.above()).is(Blocks.GRAVEL));
        assertTrue(c.getBlockState(roof.above(3)).is(Blocks.GRASS_BLOCK));
        for (var p : new BlockPos[]{solid, buried, deep}) assertTrue(c.getBlockState(p).is(Blocks.GRAVEL));
    }

    @Test void firstRowReadsTheSectionBelowAndShallowWaterIsNotSupport() {
        var c = chunk();
        BlockPos loose = new BlockPos(-14, -16, -29);
        BlockPos supported = loose.east(4);
        BlockPos crossing = loose.east(8);
        BlockPos wet = loose.above(8);
        for (BlockPos p : new BlockPos[]{loose, supported, crossing, crossing.below(), wet})
            c.setBlockState(p, Blocks.STONE.defaultBlockState(), 18);
        c.setBlockState(supported.below(), Blocks.DIRT.defaultBlockState(), 18);
        c.setBlockState(wet.below(), Blocks.WATER.defaultBlockState(), 18);
        TerrainSupport.finish(neighbour, c);
        assertTrue(c.getBlockState(loose).isAir());
        assertTrue(c.getBlockState(supported).is(Blocks.STONE));
        assertTrue(c.getBlockState(crossing).isAir());
        assertTrue(c.getBlockState(crossing.below()).isAir());
        assertTrue(c.getBlockState(wet).isAir());
        assertTrue(c.getBlockState(wet.below()).is(Blocks.WATER));
    }

    @Test void shorelineWritesAndScheduledUpdatesKeepTheirOwnCoordinates() {
        var c = chunk();
        var notches = new BlockPos[]{new BlockPos(-12, 62, -28), new BlockPos(-6, 62, -20)};
        for (BlockPos p : notches) {
            c.setBlockState(p.below(), Blocks.DIRT.defaultBlockState(), 18);
            c.setBlockState(p.east(), Blocks.WATER.defaultBlockState(), 18);
            c.setBlockState(p.east(2), Blocks.WATER.defaultBlockState(), 18);
        }
        TerrainSupport.finish(neighbour, c);
        for (BlockPos p : notches) {
            assertTrue(c.getBlockState(p).is(Blocks.WATER));
            assertFalse(c.getBlockState(p).getFluidState().isSource());
            assertTrue(c.getPostProcessing()[c.getSectionIndex(p.getY())].contains(ProtoChunk.packOffsetCoordinates(p)));
        }
        assertTrue(c.getBlockState(new BlockPos(-1, 62, -17)).isAir());
    }

    @Test void ruinedMasonryGetsAFoundationWithoutReplacingTilesOrSculk() {
        BlockPos top = new BlockPos(-8, -29, -23);
        for (var sole : new net.minecraft.world.level.block.Block[]{Blocks.CRACKED_DEEPSLATE_TILES, Blocks.SCULK}) {
            ProtoChunk c = chunk();
            c.setBlockState(top, Blocks.DEEPSLATE_BRICKS.defaultBlockState(), 18);
            c.setBlockState(top.east(), Blocks.CRACKED_DEEPSLATE_BRICKS.defaultBlockState(), 18);
            if (sole == Blocks.SCULK) {
                c.setBlockState(top.west(), Blocks.SCULK_VEIN.defaultBlockState(), 18);
                c.setBlockState(top.below(), Blocks.SCULK_VEIN.defaultBlockState(), 18);
            }
            c.setBlockState(top.below(4), Blocks.CRACKED_DEEPSLATE_BRICKS.defaultBlockState(), 18);
            c.setBlockState(top.below(5), sole.defaultBlockState(), 18);
            c.setBlockState(top.below(6), Blocks.DEEPSLATE.defaultBlockState(), 18);
            c.setBlockState(top.below(7), Blocks.DEEPSLATE.defaultBlockState(), 18);
            TerrainSupport.finish(neighbour, c);
            TerrainSupport.finish(neighbour, c);
            for (int h = 0; h <= 3; h++) {
                assertTrue(c.getBlockState(top.below(h)).is(Blocks.DEEPSLATE_BRICKS));
                if (h > 0) assertTrue(c.getBlockState(top.east().below(h)).isAir());
            }
            assertTrue(c.getBlockState(top.east()).is(Blocks.CRACKED_DEEPSLATE_BRICKS));
            assertTrue(c.getBlockState(top.below(4)).is(Blocks.CRACKED_DEEPSLATE_BRICKS));
            assertTrue(c.getBlockState(top.below(5)).is(sole));
        }
    }

    @Test void doNotDrillThroughOreOrLavaToMakeABrickPier() {
        BlockPos top = new BlockPos(-8, -29, -23);
        for (var obstacle : new net.minecraft.world.level.block.Block[]{Blocks.DEEPSLATE_IRON_ORE, Blocks.LAVA}) {
            ProtoChunk c = chunk();
            c.setBlockState(top, Blocks.CRACKED_DEEPSLATE_BRICKS.defaultBlockState(), 18);
            c.setBlockState(top.below(2), obstacle.defaultBlockState(), 18);
            c.setBlockState(top.below(4), Blocks.DEEPSLATE.defaultBlockState(), 18);
            c.setBlockState(top.below(5), Blocks.DEEPSLATE.defaultBlockState(), 18);
            TerrainSupport.finish(neighbour, c);
            assertTrue(c.getBlockState(top).is(Blocks.CRACKED_DEEPSLATE_BRICKS));
            assertTrue(c.getBlockState(top.below()).isAir());
            assertTrue(c.getBlockState(top.below(2)).is(obstacle));
        }
    }

    @Test void noTipOnUnsupportedCeilingButVerticalAndDiagonalAttachmentsSurvive() {
        BlockPos host = new BlockPos(-8, -30, -23);
        for (Direction side : Direction.Plane.HORIZONTAL) {
            var c = chunk();
            for (int n = -2; n <= 2; n++)
                c.setBlockState(host.relative(side, n), Blocks.DEEPSLATE.defaultBlockState(), 18);
            assertTrue(TerrainSupport.unsupportedCeiling(neighbour, c, host));
            BlockPos diagonal = host.above().relative(side.getClockWise());
            c.setBlockState(diagonal, Blocks.GRANITE.defaultBlockState(), 18);
            assertFalse(TerrainSupport.unsupportedCeiling(neighbour, c, host));
            c.setBlockState(diagonal, Blocks.AIR.defaultBlockState(), 18);
            c.setBlockState(host.above(), Blocks.STONE.defaultBlockState(), 18);
            assertFalse(TerrainSupport.unsupportedCeiling(neighbour, c, host));
            for (int n = 2; n <= 12; n++) c.setBlockState(host.above(n), Blocks.STONE.defaultBlockState(), 18);
            var point = Blocks.POINTED_DRIPSTONE.defaultBlockState().setValue(PointedDripstoneBlock.TIP_DIRECTION, Direction.DOWN);
            c.setBlockState(host, Blocks.DRIPSTONE_BLOCK.defaultBlockState(), 18);
            c.setBlockState(host.below(), point, 18);
            TerrainSupport.finish(neighbour, c);
            assertSame(point, c.getBlockState(host.below()));
            assertTrue(c.getBlockState(host).is(Blocks.DRIPSTONE_BLOCK));
        }
    }

    @Test void lavaBesideOneCellVetoesRemovalOfTheWholeFragment() {
        var c = chunk();
        BlockPos p = new BlockPos(-8, -30, -23);
        for (int i = 0; i < 4; i++) c.setBlockState(p.east(i), Blocks.DEEPSLATE.defaultBlockState(), 18);
        c.setBlockState(p.east(4), Blocks.LAVA.defaultBlockState(), 18);
        TerrainSupport.finish(neighbour, c);
        for (int i = 0; i < 4; i++) assertTrue(c.getBlockState(p.east(i)).is(Blocks.DEEPSLATE));
    }

    @Test void seamFragmentClearsOnlyOwnedBlocksInEitherOrder() {
        for (boolean reverse : new boolean[]{true, false}) {
            ProtoChunk west = chunk();
            ProtoChunk east = new ProtoChunk(new ChunkPos(0, -2), UpgradeData.EMPTY, LevelHeightAccessor.create(-64, 144), factory, null);
            BlockPos p = new BlockPos(-1, -28, -24);
            west.setBlockState(p, Blocks.DEEPSLATE.defaultBlockState(), 18);
            for (int i = 1; i <= 4; i++) east.setBlockState(p.east(i), Blocks.DEEPSLATE.defaultBlockState(), 18);
            LevelReader region = pair(west, east);
            TerrainSupport.finish(region, reverse ? east : west);
            assertEquals(reverse, east.getBlockState(p.east()).isAir());
            assertEquals(!reverse, west.getBlockState(p).isAir());
            TerrainSupport.finish(region, reverse ? west : east);
            assertTrue(west.getBlockState(p).isAir());
            for (int i = 1; i <= 4; i++) assertTrue(east.getBlockState(p.east(i)).isAir());
        }
    }

    @Test void abandonedRailCannotHangOverAnOpenShaft() {
        var c = chunk();
        BlockPos track = new BlockPos(-6, 74, -25);
        var rail = Blocks.RAIL.defaultBlockState();
        c.setBlockState(track, rail, 18);
        c.setBlockState(track.below(), Blocks.CAVE_AIR.defaultBlockState(), 18);
        c.setBlockState(track.west(4), rail, 18);
        c.setBlockState(track.west(4).below(), Blocks.CAVE_AIR.defaultBlockState(), 18);
        c.setBlockState(track.west(4).below(3), Blocks.DARK_OAK_PLANKS.defaultBlockState(), 18);
        c.setBlockState(track.east(4), rail, 18);
        c.setBlockState(track.east(4).below(), Blocks.DARK_OAK_PLANKS.defaultBlockState(), 18);
        c.setBlockState(track.east(4).below(2), Blocks.STONE.defaultBlockState(), 18);
        TerrainSupport.finish(neighbour, c);
        assertTrue(c.getBlockState(track).isAir());
        assertTrue(c.getBlockState(track.below()).isAir());
        assertTrue(c.getBlockState(track.west(4)).isAir());
        assertTrue(c.getBlockState(track.west(4).below()).isAir());
        assertTrue(c.getBlockState(track.west(4).below(3)).is(Blocks.DARK_OAK_PLANKS));
        assertSame(rail, c.getBlockState(track.east(4)));
        assertTrue(c.getBlockState(track.east(4).below()).is(Blocks.DARK_OAK_PLANKS));
    }

    private LevelReader pair(ProtoChunk west, ProtoChunk east) {
        return (LevelReader) Proxy.newProxyInstance(LevelReader.class.getClassLoader(),
                new Class<?>[]{LevelReader.class}, (proxy, method, args) -> {
                    if (!method.getName().equals("getBlockState")) throw new AssertionError(method.getName());
                    BlockPos q = (BlockPos) args[0];
                    return (q.getX() < 0 ? west : east).getBlockState(q);
                });
    }

    @Test void aDetachedRibbonMustNotGrowIntoALongNeedleAtAChunkSeam() {
        for (boolean dressFirst : new boolean[]{false, true}) for (boolean reverse : new boolean[]{false, true}) {
            ProtoChunk west = chunk();
            ProtoChunk east = new ProtoChunk(new ChunkPos(0, -2), UpgradeData.EMPTY, LevelHeightAccessor.create(-64, 144), factory, null);
            LevelReader region = pair(west, east);
            BlockPos p = new BlockPos(-1, -28, -24);
            west.setBlockState(p, Blocks.DEEPSLATE.defaultBlockState(), 18);
            // Five loose cells, a gap, four cells of natural overhang, then the wall.
            for (int i = 1; i <= 12; i++)
                if (i != 5) east.setBlockState(p.east(i), Blocks.DEEPSLATE.defaultBlockState(), 18);
            for (int i = 10; i <= 12; i++) east.setBlockState(p.east(i).south(), Blocks.DEEPSLATE.defaultBlockState(), 18);
            for (int i = 1; i <= 25; i++) east.setBlockState(p.east(12).below(i), Blocks.STONE.defaultBlockState(), 18);
            assertTrue(TerrainSupport.unsupportedCeiling(region, east, p.east(4)));
            assertFalse(TerrainSupport.unsupportedCeiling(region, east, p.east(7)));
            if (!dressFirst) TerrainSupport.finish(region, reverse ? east : west);
            east.setBlockState(p.east(7), Blocks.DRIPSTONE_BLOCK.defaultBlockState(), 18);
            var tip = Blocks.POINTED_DRIPSTONE.defaultBlockState().setValue(PointedDripstoneBlock.TIP_DIRECTION, Direction.DOWN);
            east.setBlockState(p.east(7).below(), tip, 18);
            if (dressFirst) TerrainSupport.finish(region, reverse ? east : west);
            TerrainSupport.finish(region, reverse ? west : east);
            for (int i = 0; i <= 5; i++) assertTrue(region.getBlockState(p.east(i)).isAir(), "needle at " + i);
            for (int i = 6; i <= 12; i++)
                assertTrue(region.getBlockState(p.east(i)).is(i == 7 ? Blocks.DRIPSTONE_BLOCK : Blocks.DEEPSLATE));
            assertSame(tip, region.getBlockState(p.east(7).below()));
        }
    }

    @Test void noLateralExtensionInAnyDirectionAndNoCutThroughAnExistingArch() {
        for (Direction side : Direction.Plane.HORIZONTAL) for (boolean connected : new boolean[]{false, true}) {
            ProtoChunk c = chunk();
            BlockPos p = new BlockPos(-8, -28, -24);
            for (int i = -5; i <= 6; i++)
                if (connected || i != 0) c.setBlockState(p.relative(side, i), Blocks.STONE.defaultBlockState(), 18);
            for (int i = 1; i <= 20; i++) {
                c.setBlockState(p.relative(side, 6).below(i), Blocks.STONE.defaultBlockState(), 18);
                if (connected) c.setBlockState(p.relative(side, -5).below(i), Blocks.STONE.defaultBlockState(), 18);
            }
            TerrainSupport.finish(neighbour, c);
            for (int i = -5; i <= 6; i++) {
                var cell = c.getBlockState(p.relative(side, i));
                assertTrue(connected || i > 0 ? cell.is(Blocks.STONE) : cell.isAir());
            }
        }
    }
}
