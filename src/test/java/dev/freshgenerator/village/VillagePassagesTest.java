package dev.freshgenerator.village;

import com.mojang.serialization.Lifecycle;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VillagePassagesTest {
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

    @Test void aLatePileMustRespectTheStreetAndBothSidesOfADoor() {
        var owner = new ProtoChunk(new ChunkPos(-163, 186), UpgradeData.EMPTY, LevelHeightAccessor.create(64, 64), factory, null);
        var road = new BlockPos(-2602, 88, 2976);
        owner.setBlockState(road, Blocks.DIRT_PATH.defaultBlockState(), 18);
        assertTrue(VillagePassages.reservedForWalking(owner, road.above()));
        assertFalse(VillagePassages.reservedForWalking(owner, road.west().above()));
        var doorway = road.south(6).above();
        for (var face : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            var door = Blocks.SPRUCE_DOOR.defaultBlockState().setValue(net.minecraft.world.level.block.DoorBlock.FACING, face);
            owner.setBlockState(doorway, door, 18);
            assertTrue(VillagePassages.reservedForWalking(owner, doorway.relative(face)));
            assertTrue(VillagePassages.reservedForWalking(owner, doorway.relative(face.getOpposite())));
            assertFalse(VillagePassages.reservedForWalking(owner, doorway.relative(face.getClockWise())));
            assertFalse(VillagePassages.reservedForWalking(owner, doorway.relative(face, 2)));
        }
    }

    @Test void aPilePlacedBeforeTheStreetDoesNotEraseThePathBeforeItsClearancePass() {
        var owner = new ProtoChunk(new ChunkPos(-163, 186), UpgradeData.EMPTY, LevelHeightAccessor.create(64, 64), factory, null);
        var road = new BlockPos(-2602, 88, 2976);
        var bounds = new BoundingBox(-2608, 64, 2976, -2593, 127, 2991);
        var level = (WorldGenLevel) java.lang.reflect.Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(),
                new Class<?>[]{WorldGenLevel.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getBlockState" -> owner.getBlockState((BlockPos) args[0]);
                    case "setBlock" -> owner.setBlockState((BlockPos) args[0], (BlockState) args[1], (int) args[2]) != null;
                    default -> throw new AssertionError(method);
                });
        owner.setBlockState(road.above(), Blocks.PACKED_ICE.defaultBlockState(), 18);
        owner.setBlockState(road.above(2), Blocks.SNOW.defaultBlockState(), 18);
        owner.setBlockState(road.west().above(), Blocks.COBBLESTONE.defaultBlockState(), 18);
        for (var p : new BlockPos[]{road, road.west()}) {
            owner.setBlockState(p, Blocks.DIRT_PATH.defaultBlockState(), 18);
            assertFalse(owner.getBlockState(p).canSurvive(level, p));
            VillageFixtures.reconcilePath(level, bounds, p, owner.getBlockState(p));
        }
        VillagePassages.finish(owner);
        assertTrue(owner.getBlockState(road).is(Blocks.DIRT_PATH));
        assertTrue(owner.getBlockState(road).canSurvive(level, road));
        assertTrue(owner.getBlockState(road.above()).isAir());
        assertTrue(owner.getBlockState(road.above(2)).isAir());
        assertTrue(owner.getBlockState(road.west()).is(Blocks.DIRT));
        assertTrue(owner.getBlockState(road.west().above()).is(Blocks.COBBLESTONE));
    }

    @Test void lateIceIsRemovedOnlyOverTheOwnerStreetEvenAcrossASectionBoundary() {
        for (var road : new BlockPos[]{new BlockPos(-2602, 88, 2976), new BlockPos(15, 95, -16)}) {
            var owner = new ProtoChunk(new ChunkPos(road.getX() >> 4, road.getZ() >> 4), UpgradeData.EMPTY, LevelHeightAccessor.create(64, 64), factory, null);
            owner.setBlockState(road.below(), Blocks.DIRT.defaultBlockState(), 18);
            owner.setBlockState(road, Blocks.DIRT_PATH.defaultBlockState(), 18);
            VillagePassages.finish(owner);
            for (int h = 1; h <= 2; h++) {
                owner.setBlockState(road.above(h), Blocks.PACKED_ICE.defaultBlockState(), 18);
                owner.setBlockState(road.west().above(h), Blocks.PACKED_ICE.defaultBlockState(), 18);
            }
            owner.setBlockState(road.above(3), Blocks.SNOW.defaultBlockState(), 18);
            owner.setBlockState(road.above(5), Blocks.PACKED_ICE.defaultBlockState(), 18);
            assertTrue(owner.getBlockState(road.above()).is(Blocks.PACKED_ICE));
            VillagePassages.finish(owner);
            VillagePassages.finish(owner);
            assertTrue(owner.getBlockState(road).is(Blocks.DIRT_PATH));
            assertTrue(owner.getBlockState(road.below()).is(Blocks.DIRT));
            for (int h = 1; h <= 3; h++) assertTrue(owner.getBlockState(road.above(h)).isAir());
            for (int h = 1; h <= 2; h++) assertTrue(owner.getBlockState(road.west().above(h)).is(Blocks.PACKED_ICE));
            assertTrue(owner.getBlockState(road.above(5)).is(Blocks.PACKED_ICE));
        }
    }
}
