package dev.freshgenerator.underground;

import com.mojang.serialization.Lifecycle;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderSet;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.feature.SpringFeature;
import net.minecraft.world.level.material.Fluids;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class IceSpringsTest {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void candidateCheckCoversAdjacentChunkAndRejectsDistantOrdinaryColumns() {
        int costlySites = 0;
        for (int x = -2048; x <= 2048; x += 16) for (int z = -2048; z <= 2048; z += 16)
            if (IceLavaCraters.possibleThermal(42, x, -54, z, x, -54, z)) costlySites++;
        assertTrue(costlySites > 0 && costlySites < 660, "Grid checks reaching the climate model: " + costlySites);
        for (int i = -15; i <= 15; i++) for (int j = -15; j <= 15; j++) {
            var c = IceLavaCraters.candidate(42, i, j);
            if (c == null) continue;
            int outside = c.x() + (int)c.rThermal() + 2;
            if (IceLavaCraters.possibleThermal(42, outside, -54, c.z())) continue;
            assertTrue(IceLavaCraters.possibleThermal(42, outside-6,-60,c.z()-6, outside+6,-50,c.z()+6));
            assertFalse(IceLavaCraters.possibleThermal(42, outside-6,120,c.z()-6, outside+6,125,c.z()+6));
            return;
        }
        fail("Missing isolated boundary candidate");
    }

    @Test void precheckMatchesNativeWaterSpringForEveryNeighbourArrangement() {
        var hosts = HolderSet.direct(Blocks.STONE.builtInRegistryHolder());
        var spring = new SpringFeature(Fluids.WATER.defaultFluidState(), true, 4, 1, hosts);
        var at = new BlockPos(9,-51,7);
        var neighbours = new BlockPos[]{at.above(),at.below(),at.east(),at.west(),at.north(),at.south(),at};
        Map<BlockPos,BlockState> blocks = new HashMap<>();
        var level = (WorldGenLevel)Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{WorldGenLevel.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getBlockState" -> blocks.get(args[0]);
                    case "isEmptyBlock" -> blocks.get(args[0]).isAir();
                    case "setBlock" -> true;
                    case "scheduleTick" -> null;
                    default -> throw new AssertionError(method.getName());
                });
        int feasible = 0;
        for (int mask = 0; mask < 128; mask++) {
            for (int i = 0; i < neighbours.length; i++)
                blocks.put(neighbours[i], ((mask & (1<<i)) != 0 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
            boolean nativeResult = spring.place(level, null, RandomSource.create(1), at);
            assertEquals(nativeResult, IceSprings.canPlaceSpring(spring, level, at), "mask " + mask);
            if (nativeResult) feasible++;
        }
        assertTrue(feasible > 0 && feasible < 128);
    }

    @Test void nativeLakeFindsSingleIceBlockBetweenQuartSamples() {
        var biomes = new MappedRegistry<Biome>(Registries.BIOME, Lifecycle.stable());
        var vanilla = VanillaRegistries.createWorldLookup().lookupOrThrow(Registries.BIOME);
        var plain = biomes.register(Biomes.PLAINS, vanilla.getOrThrow(Biomes.PLAINS).value(), RegistrationInfo.BUILT_IN);
        var ice = biomes.register(CaveBiomes.ICE_CAVES, vanilla.getOrThrow(CaveBiomes.ICE_CAVES).value(), RegistrationInfo.BUILT_IN);
        biomes.freeze();
        var chunk = new ProtoChunk(new ChunkPos(0,0), UpgradeData.EMPTY, LevelHeightAccessor.create(0,16),
                PalettedContainerFactory.create(biomes), null);
        var level = (WorldGenLevel)Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{WorldGenLevel.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getChunk" -> chunk;
                    case "hasChunk" -> true;
                    case "getMinY" -> 0;
                    case "getMaxY" -> 15;
                    default -> throw new AssertionError(method.getName());
                });
        chunk.getSection(0).fillBiome((x,y,z) -> x == 3 && y == 7 && z == 11 ? ice : plain,0,0,0);
        assertTrue(IceSprings.lakeTouchesIce(level,new BlockPos(8,8,8)));
        assertFalse(IceSprings.lakeTouchesIce(level,new BlockPos(8,12,8)));
    }
}
