package dev.freshgenerator.underground;

import com.mojang.serialization.Lifecycle;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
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
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Regression lock for BUG-H06: IceSprings blocks minecraft:spring_lava_frozen and blocks glow_lichen up to 6
 * Manhattan blocks away from Blocks.ICICLE even when glow_lichen's center is outside freshgenerator:ice_caves. */
class IceSpringsFrozenLavaAndLichenTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void kindOfMapsSpringLavaFrozenToLavaSpring() {
        var reg = new MappedRegistry<PlacedFeature>(Registries.PLACED_FEATURE, Lifecycle.stable());
        PlacedFeature lava = new PlacedFeature(Holder.direct(null), List.of());
        PlacedFeature lavaFrozen = new PlacedFeature(Holder.direct(null), List.of());
        PlacedFeature glowLichen = new PlacedFeature(Holder.direct(null), List.of());
        PlacedFeature other = new PlacedFeature(Holder.direct(null), List.of());

        reg.register(ResourceKey.create(Registries.PLACED_FEATURE, Identifier.withDefaultNamespace("spring_lava")),
                lava, RegistrationInfo.BUILT_IN);
        reg.register(ResourceKey.create(Registries.PLACED_FEATURE, Identifier.withDefaultNamespace("spring_lava_frozen")),
                lavaFrozen, RegistrationInfo.BUILT_IN);
        reg.register(ResourceKey.create(Registries.PLACED_FEATURE, Identifier.withDefaultNamespace("glow_lichen")),
                glowLichen, RegistrationInfo.BUILT_IN);
        reg.register(ResourceKey.create(Registries.PLACED_FEATURE, Identifier.withDefaultNamespace("trees_plains")),
                other, RegistrationInfo.BUILT_IN);
        reg.freeze();

        RegistryAccess access = new RegistryAccess.ImmutableRegistryAccess(List.of(reg));
        assertEquals(IceSprings.K_SPRING_LAVA, IceSprings.kindOf(access, lava));
        assertEquals(IceSprings.K_SPRING_LAVA, IceSprings.kindOf(access, lavaFrozen),
                "minecraft:spring_lava_frozen must be classified as K_SPRING_LAVA");
        assertEquals(IceSprings.K_GLOW_LICHEN, IceSprings.kindOf(access, glowLichen));
        assertEquals(0, IceSprings.kindOf(access, other));
        IceSprings.clearLast();
    }

    @Test
    void glowLichenIsBlockedWithinSixBlocksOfIcicleEvenOutsideIceCavesBiome() {
        var biomes = new MappedRegistry<Biome>(Registries.BIOME, Lifecycle.stable());
        var vanilla = VanillaRegistries.createWorldLookup().lookupOrThrow(Registries.BIOME);
        biomes.register(Biomes.PLAINS, vanilla.getOrThrow(Biomes.PLAINS).value(), RegistrationInfo.BUILT_IN);
        var dripstone = biomes.register(Biomes.DRIPSTONE_CAVES, vanilla.getOrThrow(Biomes.DRIPSTONE_CAVES).value(), RegistrationInfo.BUILT_IN);
        var ice = biomes.register(CaveBiomes.UPPER_ICE_CAVES, vanilla.getOrThrow(CaveBiomes.ICE_CAVES).value(), RegistrationInfo.BUILT_IN);
        biomes.freeze();

        var chunk = new ProtoChunk(new ChunkPos(0, 0), UpgradeData.EMPTY, LevelHeightAccessor.create(0, 16),
                PalettedContainerFactory.create(biomes), null);
        // Put ice_caves in x <= 5, dripstone_caves in x >= 6.
        chunk.getSection(0).fillBiome((qx, qy, qz) -> qx <= 1 ? ice : dripstone, 0, 0, 0);

        Map<BlockPos, BlockState> blocks = new HashMap<>();
        blocks.put(new BlockPos(5, 8, 8), Blocks.ICICLE.defaultBlockState());

        var level = (WorldGenLevel) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{WorldGenLevel.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getChunk" -> chunk;
                    case "hasChunk" -> true;
                    case "getMinY" -> 0;
                    case "getMaxY" -> 15;
                    case "getBlockState" -> blocks.getOrDefault(args[0], Blocks.AIR.defaultBlockState());
                    default -> throw new AssertionError(method.getName());
                });

        // glow_lichen centers 1..6 blocks OUTSIDE ice_caves (in dripstone_caves, inIce == false) must be blocked!
        for (int dist = 1; dist <= 6; dist++) {
            BlockPos center = new BlockPos(5 + dist, 8, 8);
            assertTrue(IceSprings.glowLichenNearIcicle(level, center, false),
                    "glow_lichen at distance " + dist + " outside ice_caves near icicle must be blocked");
        }
        // At Manhattan distance 7, glow_lichen is allowed.
        assertFalse(IceSprings.glowLichenNearIcicle(level, new BlockPos(12, 8, 8), false),
                "glow_lichen at distance 7 from icicle must be allowed");
    }
}
