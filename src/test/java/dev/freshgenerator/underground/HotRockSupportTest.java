package dev.freshgenerator.underground;

import com.mojang.serialization.Lifecycle;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import dev.freshgenerator.core.GradientNoise;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.*;

class HotRockSupportTest {
    private static PalettedContainerFactory factory;

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var biomes = new MappedRegistry<Biome>(Registries.BIOME, Lifecycle.stable());
        var vanilla = VanillaRegistries.createWorldLookup().lookupOrThrow(Registries.BIOME);
        biomes.register(Biomes.PLAINS, vanilla.getOrThrow(Biomes.PLAINS).value(), RegistrationInfo.BUILT_IN);
        biomes.freeze();
        factory = PalettedContainerFactory.create(biomes);
    }

    private static final long SEED = 7101285364523083379L;
    private static final int MIN = -112, CELLS = 16;

    private static ProtoChunk chunk(int x, int z) {
        return new ProtoChunk(new ChunkPos(x >> 4, z >> 4), UpgradeData.EMPTY,
                LevelHeightAccessor.create(MIN, CELLS * 4), factory, null);
    }

    private static WorldGenLevel level(ProtoChunk chunk) {
        return (WorldGenLevel) Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getBlockState" -> chunk.getBlockState((BlockPos) args[0]);
                    case "setBlock" -> { chunk.setBlockState((BlockPos) args[0], (BlockState) args[1], 18); yield true; }
                    default -> throw new AssertionError(method.getName());
                });
    }

    private static int[] cells(int biome) {
        int[] kind = new int[16 * CELLS];
        java.util.Arrays.fill(kind, biome);
        return kind;
    }

    private static void decorate(ProtoChunk c, BlockPos p) {
        CaveDecor.hotRock(level(c), c, cells(CaveDecor.MAGMA), null, CELLS,
                p.getX() & ~15, p.getZ() & ~15, MIN, SEED, new BlockPos.MutableBlockPos());
    }

    @Test void basaltPendantsNeedARealCeilingEvenWhenAVeinHasBackingRock() {
        var vein = Blocks.SCULK_VEIN.defaultBlockState().setValue(BlockStateProperties.UP, true);
        assertTrue(CaveWater.solid(vein));
        for (BlockPos roof : new BlockPos[]{new BlockPos(61, -86, -3057), new BlockPos(55, -86, -3055)}) {
            for (var material : new BlockState[]{Blocks.DEEPSLATE.defaultBlockState(), Blocks.SCULK.defaultBlockState(), vein}) {
                var c = chunk(roof.getX(), roof.getZ());
                c.setBlockState(roof.above(), Blocks.DEEPSLATE.defaultBlockState(), 18);
                c.setBlockState(roof, material, 18);
                decorate(c, roof);
                assertEquals(material, c.getBlockState(roof));
                int expected = material == vein ? 0 : roof.getX() == 61 ? 3 : 2;
                for (int i = 1; i <= 4; i++) {
                    assertTrue(c.getBlockState(roof.below(i)).is(i <= expected ? Blocks.BASALT : Blocks.AIR),
                            material + " at " + roof + ", offset " + i);
                }
            }
        }
    }

    @Test void floorKnobsNeedASturdyTopFace() {
        int found = 0;
        var vein = Blocks.SCULK_VEIN.defaultBlockState().setValue(BlockStateProperties.DOWN, true);
        for (int x = -200; x < 200 && found < 4; x++) for (int z = 0; z < 64 && found < 4; z++) {
            if (CaveDecor.unit(SEED ^ 0x6A7EL, x, -87, z) >= 0.012 || !CaveDecor.hotFloorSafe(SEED, x, z)) continue;
            found++;
            for (var support : new BlockState[]{Blocks.DEEPSLATE.defaultBlockState(), vein}) {
                var c = chunk(x, z);
                BlockPos floor = new BlockPos(x, -88, z);
                c.setBlockState(floor, support, 18);
                decorate(c, floor);
                assertEquals(support == vein, c.getBlockState(floor.above()).isAir(), floor.toString());
            }
        }
        assertEquals(4, found);
    }

    @Test void filmsCannotSealTheFloorOrWallsOfAHotPool() {
        var c = chunk(0, 0);
        var level = level(c);
        var q = new BlockPos.MutableBlockPos();
        BlockPos bowl = new BlockPos(5, -81, 5);
        var stone = Blocks.DEEPSLATE.defaultBlockState();
        BlockPos[] shell = {bowl.below(), bowl.north(), bowl.south(), bowl.east(), bowl.west()};
        for (var p : shell) c.setBlockState(p, stone, 18);
        for (var p : shell) {
            assertTrue(CaveDecor.held(level, 5, -81, 5, q));
            c.setBlockState(p, Blocks.SCULK_VEIN.defaultBlockState().setValue(BlockStateProperties.DOWN, true), 18);
            assertFalse(CaveDecor.held(level, 5, -81, 5, q), p.toString());
            c.setBlockState(p, stone, 18);
        }
        c.setBlockState(bowl.west(), Blocks.WATER.defaultBlockState(), 18);
        assertTrue(CaveDecor.held(level, 5, -81, 5, q));
    }

    @Test void crystalBasesCannotReplaceWaterOrFilms() {
        int placed = 0;
        for (var floor : new BlockState[]{Blocks.DEEPSLATE.defaultBlockState(), Blocks.WATER.defaultBlockState(),
                Blocks.SCULK_VEIN.defaultBlockState().setValue(BlockStateProperties.DOWN, true)}) {
            var c = chunk(0, 0);
            for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                c.setBlockState(new BlockPos(x, -84, z), floor, 18);
            }
            long seed = 0;
            while (GradientNoise.unit(GradientNoise.mix(seed ^ 0x3C6EF372FE94F82BL ^ GradientNoise.mix(0)), 1, 0)
                    >= CaveDecor.CRYSTAL_CHANCE) seed++;
            CaveDecor.crystals(level(c), cells(CaveDecor.SULFUR), null, CELLS, 0, 0, MIN, seed, new BlockPos.MutableBlockPos());
            for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                var p = new BlockPos(x, -84, z);
                var actual = c.getBlockState(p);
                if (floor.is(Blocks.DEEPSLATE) && actual.is(Blocks.CALCITE)) {
                    assertFalse(c.getBlockState(p.above()).isAir());
                    placed++;
                } else assertEquals(floor, actual, p.toString());
            }
        }
        assertTrue(placed > 0);
    }
}
