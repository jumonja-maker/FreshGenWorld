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
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IcicleStabilityTest {
    private static PalettedContainerFactory factory;
    private static net.minecraft.core.Holder<Biome> cold;

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var registry = new MappedRegistry<Biome>(Registries.BIOME, Lifecycle.stable());
        var vanilla = VanillaRegistries.createWorldLookup().lookupOrThrow(Registries.BIOME);
        registry.register(Biomes.PLAINS, vanilla.getOrThrow(Biomes.PLAINS).value(), RegistrationInfo.BUILT_IN);
        cold = registry.register(CaveBiomes.ICE_CAVES, vanilla.getOrThrow(CaveBiomes.ICE_CAVES).value(), RegistrationInfo.BUILT_IN);
        registry.freeze();
        factory = PalettedContainerFactory.create(registry);
    }

    private ChunkAccess[] neighbourhood() {
        var chunks = new ChunkAccess[9];
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++)
            chunks[(dz+1)*3+dx+1] = new ProtoChunk(new ChunkPos(dx,dz), UpgradeData.EMPTY,
                    LevelHeightAccessor.create(-16,48), factory, null);
        return chunks;
    }

    @Test void coldDebrisMustBeCompletelySurroundedByAir() {
        var chunks=neighbourhood();
        var home=chunks[4];
        ((ProtoChunk)home).setPersistedStatus(net.minecraft.world.level.chunk.status.ChunkStatus.BIOMES);
        int section=home.getSectionIndex(0);
        home.getSection(section).fillBiome((x,y,z)->cold,0,0,0);
        var packed=Blocks.PACKED_ICE.defaultBlockState();
        var isolated=new BlockPos(3,2,3);
        home.setBlockState(isolated,packed,2);
        home.setBlockState(isolated.above(),packed,2);
        home.setBlockState(isolated.above(2),Blocks.SNOW.defaultBlockState(),2);
        var pond=new BlockPos(6,2,3);
        home.setBlockState(pond,packed,2);
        home.setBlockState(pond.below(),Blocks.WATER.defaultBlockState(),2);
        var bridge=new BlockPos(9,2,3);
        home.setBlockState(bridge,Blocks.BRITTLE_ICE.defaultBlockState(),2);
        home.setBlockState(bridge.east(),Blocks.STONE.defaultBlockState(),2);
        var piece=new BlockPos(12,2,3);
        home.setBlockState(piece,packed,2);
        var edge=new BlockPos(15,2,7);
        home.setBlockState(edge,packed,2);
        chunks[5].setBlockState(edge.east(),packed,2);
        var wide=new BlockPos(2,3,12);
        for(int i=0;i<5;i++) home.setBlockState(wide.east(i),packed,2);
        var boxes=java.util.List.of(new net.minecraft.world.level.levelgen.structure.BoundingBox(piece));
        IcicleStability.removeDetached(home,section,chunks,boxes);
        for(int i=0;i<3;i++) assertTrue(home.getBlockState(isolated.above(i)).isAir());
        assertTrue(home.getBlockState(pond).is(Blocks.PACKED_ICE));
        assertTrue(home.getBlockState(bridge).is(Blocks.BRITTLE_ICE));
        assertTrue(home.getBlockState(piece).is(Blocks.PACKED_ICE));
        assertTrue(home.getBlockState(edge).is(Blocks.PACKED_ICE));
        for(int i=0;i<5;i++) assertTrue(home.getBlockState(wide.east(i)).is(Blocks.PACKED_ICE));
        chunks[5]=null;
        IcicleStability.removeDetached(home,section,chunks,boxes);
        assertTrue(home.getBlockState(edge).is(Blocks.PACKED_ICE));
    }

    @Test void unfinishedNeighbourLightStillSeesLichenAndPreservesOccludedIce() {
        for (boolean wall : new boolean[]{false,true}) {
            var chunks = neighbourhood();
            var home = chunks[4];
            var east = chunks[5];
            var root = new BlockPos(15,0,8);
            var ice = Blocks.ICICLE.defaultBlockState().setValue(BlockStateProperties.VERTICAL_DIRECTION,Direction.DOWN);
            home.setBlockState(root, ice, 2);
            home.setBlockState(root.below(), ice.setValue(BlockStateProperties.WATERLOGGED,true), 2);
            east.setBlockState(root.east(2), Blocks.GLOW_LICHEN.defaultBlockState().setValue(BlockStateProperties.UP,true), 2);
            if (wall) east.setBlockState(root.east(), Blocks.STONE.defaultBlockState(), 2);
            IcicleStability.cleanSection(home,home.getSectionIndex(0),chunks,p -> 0);
            assertEquals(wall, home.getBlockState(root).is(Blocks.ICICLE));
            assertEquals(!wall, home.getBlockState(root.below()).is(Blocks.WATER));
            assertTrue(east.getBlockState(root.east(2)).is(Blocks.GLOW_LICHEN));
        }
    }

    @Test void magmaOneOrTwoBlocksBelowMeltsTheTipEvenInTheDark() {
        var chunks = neighbourhood();
        var home = chunks[4];
        for (int distance = 1; distance <= 3; distance++) {
            var tip = new BlockPos(3*distance, 0, 7);
            home.setBlockState(tip, Blocks.ICICLE.defaultBlockState(), 2);
            home.setBlockState(tip.below(distance), Blocks.MAGMA_BLOCK.defaultBlockState(), 2);
            IcicleStability.cleanSection(home, home.getSectionIndex(0), chunks, p -> 0);
            assertEquals(distance > 2, home.getBlockState(tip).is(Blocks.ICICLE));
        }
    }

    @Test void completedLightFindsAnUnsafeTipAndStopsAtOppositeChain() {
        var chunks = neighbourhood();
        var home = chunks[4];
        var tip = new BlockPos(4,-1,8);
        var ice = Blocks.ICICLE.defaultBlockState().setValue(BlockStateProperties.VERTICAL_DIRECTION,Direction.DOWN);
        home.setBlockState(tip,ice,2);
        home.setBlockState(tip.above(),ice,2);
        home.setBlockState(tip.below(),ice.setValue(BlockStateProperties.VERTICAL_DIRECTION,Direction.UP),2);
        IcicleStability.cleanSection(home,home.getSectionIndex(-1),chunks,p -> p.equals(tip) ? 5 : 4);
        assertTrue(home.getBlockState(tip).isAir());
        assertTrue(home.getBlockState(tip.above()).isAir());
        assertTrue(home.getBlockState(tip.below()).is(Blocks.ICICLE));
    }
}
