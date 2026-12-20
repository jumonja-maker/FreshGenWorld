package dev.freshgenerator.underground;

import com.mojang.serialization.Lifecycle;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.tags.BiomeTags;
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

class FloodedGeodeTest {
    private static PalettedContainerFactory factory;
    private static Holder<Biome> marine, land;

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var biomes = new MappedRegistry<Biome>(Registries.BIOME, Lifecycle.stable());
        var vanilla = VanillaRegistries.createWorldLookup().lookupOrThrow(Registries.BIOME);
        land = biomes.register(Biomes.PLAINS, vanilla.getOrThrow(Biomes.PLAINS).value(), RegistrationInfo.BUILT_IN);
        marine = biomes.register(Biomes.OCEAN, vanilla.getOrThrow(Biomes.OCEAN).value(), RegistrationInfo.BUILT_IN);
        biomes.bindAllTagsToEmpty();
        biomes.bindTags(java.util.Map.of(BiomeTags.IS_OCEAN, java.util.List.of(marine)));
        biomes.freeze();
        factory = PalettedContainerFactory.create(biomes);
    }

    private static final class Basin {
        final java.util.Map<BlockPos, BlockState> states = new java.util.HashMap<>();
        final java.util.Map<ChunkPos, ProtoChunk> chunks = new java.util.HashMap<>();
        final BlockPos air, bud, inlet;
        final ChunkPos center;
        boolean ocean = true;
        ChunkPos unavailable, blocked;
        int writes;

        Basin(int x, int z, Direction dir) {
            center = new ChunkPos(x >> 4, z >> 4);
            air = new BlockPos(x, 12, z);
            bud = air.relative(dir);
            inlet = bud.relative(dir);
            states.put(air, Blocks.AIR.defaultBlockState());
            states.put(air.below(), Blocks.BUDDING_AMETHYST.defaultBlockState());
            states.put(bud, Blocks.LARGE_AMETHYST_BUD.defaultBlockState().setValue(BlockStateProperties.FACING, Direction.UP));
            states.put(bud.below(), Blocks.AMETHYST_BLOCK.defaultBlockState());
            for (int y = 12; y <= 62; y++) states.put(inlet.atY(y), Blocks.WATER.defaultBlockState());
        }

        boolean available(ChunkPos pos) {
            return center.getChessboardDistance(pos) <= 1 && !pos.equals(unavailable);
        }

        WorldGenLevel level() {
            var biome = ocean ? marine : land;
            return (WorldGenLevel) Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                    new Class<?>[]{WorldGenLevel.class}, (proxy, method, args) -> switch (method.getName()) {
                        case "isInsideBuildHeight" -> true;
                        case "getBiome" -> biome;
                        case "hasChunk" -> available(new ChunkPos((int) args[0], (int) args[1]));
                        case "getChunk" -> {
                            var key = new ChunkPos((int) args[0], (int) args[1]);
                            assertTrue(available(key));
                            yield blocked != null && blocked.equals(key) ? null : chunks.computeIfAbsent(key,
                                    k -> new ProtoChunk(k, UpgradeData.EMPTY, LevelHeightAccessor.create(-64, 144), factory, null));
                        }
                        case "getBlockState" -> {
                            var p = (BlockPos) args[0];
                            assertTrue(available(new ChunkPos(p.getX() >> 4, p.getZ() >> 4)), p.toString());
                            yield states.getOrDefault(p, Blocks.STONE.defaultBlockState());
                        }
                        case "ensureCanWrite" -> true;
                        case "setBlock" -> {
                            writes++;
                            states.put(((BlockPos) args[0]).immutable(), (BlockState) args[1]);
                            yield true;
                        }
                        default -> throw new AssertionError(method.getName());
                    });
        }

        void place(boolean reverse) {
            var feature = new FloodedGeode();
            BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
            feature.note(cursor.set(reverse ? air : bud));
            feature.note(cursor.set(reverse ? bud : air));
            feature.finish(level(), center);
        }
    }

    @Test void oceanFloodsOnlyTheCarvedPocketPreservingBudsAcrossChunkSeams() {
        for (boolean reverse : new boolean[]{true, false}) {
            for (var side : Direction.Plane.HORIZONTAL) {
                Basin b = new Basin(side.getStepX() > 0 ? 15 : -16, side.getStepZ() > 0 ? 15 : -16, side);
                var bud = b.states.get(b.bud);
                b.place(reverse);
                assertEquals(2, b.writes);
                assertTrue(b.states.get(b.air).is(Blocks.WATER));
                assertEquals(bud.setValue(BlockStateProperties.WATERLOGGED, true), b.states.get(b.bud));
                assertTrue(b.states.get(b.air.below()).is(Blocks.BUDDING_AMETHYST));
            }
        }
    }

    @Test void preservesDryGeodesAndRejectsUnprovenBoundaries() {
        for (int variant = 0; variant < 9; variant++) {
            Basin b = new Basin(15, -16, Direction.EAST);
            switch (variant) {
                case 0 -> b.states.put(b.inlet, Blocks.CALCITE.defaultBlockState());
                case 1 -> b.states.put(b.air.west(), Blocks.CAVE_AIR.defaultBlockState());
                case 2 -> b.states.put(b.air.west(), Blocks.AIR.defaultBlockState());
                case 3 -> b.states.put(b.air.west(), Blocks.LAVA.defaultBlockState());
                case 4 -> b.states.put(b.inlet.atY(30), Blocks.STONE.defaultBlockState());
                case 5 -> b.ocean = false;
                case 6 -> b.unavailable = new ChunkPos(1, -1);
                case 7 -> b.blocked = new ChunkPos(1, -1);
                case 8 -> b.states.put(b.air.west(), Blocks.SCULK_VEIN.defaultBlockState());
            }
            var before = java.util.Map.copyOf(b.states);
            b.place(false);
            assertEquals(0, b.writes, "case " + variant);
            assertEquals(before, b.states);
        }
    }
}
