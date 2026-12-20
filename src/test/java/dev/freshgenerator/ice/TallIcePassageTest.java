package dev.freshgenerator.ice;

import java.lang.reflect.Proxy;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TallIcePassageTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @Test void aRealSpikeCrossesTheSeamOnlyWhereNoStreetIsPresent() {
        for (int sign : new int[]{-1,1}) {
            int x = sign > 0 ? 15 : -16;
            int edge = x + sign;
            for (boolean street : new boolean[]{true,false}) {
                var placed = new java.util.HashSet<BlockPos>();
                Class<?> type = net.minecraft.world.level.WorldGenLevel.class;
                var world = (net.minecraft.world.level.WorldGenLevel) Proxy.newProxyInstance(type.getClassLoader(),
                        new Class<?>[]{type}, (proxy,m,args) -> {
                            if (m.getName().equals("getMinY")) return -112;
                            BlockPos p = (BlockPos) args[0];
                            if (m.getName().equals("setBlock")) {
                                placed.add(p.immutable());
                                return true;
                            }
                            var state = placed.contains(p) ? Blocks.PACKED_ICE
                                    : street && p.getX() == edge && p.getY() == 83 ? Blocks.DIRT_PATH
                                    : p.getY() > 83 ? Blocks.AIR : Blocks.SNOW_BLOCK;
                            return switch (m.getName()) {
                                case "getBlockState" -> state.defaultBlockState();
                                case "isEmptyBlock" -> state == Blocks.AIR;
                                default -> throw new AssertionError(m.getName());
                            };
                        });
                var snow = net.minecraft.world.level.levelgen.blockpredicates.BlockPredicate.matchesBlocks(Blocks.SNOW_BLOCK);
                assertTrue(TallIceSpikes.place(world, net.minecraft.util.RandomSource.create(32L),
                        new BlockPos(x,85,0), Blocks.PACKED_ICE.defaultBlockState(), snow, snow));
                assertTrue(placed.stream().anyMatch(p -> p.getX() == x && p.getY() > 86));
                assertEquals(!street, placed.stream().anyMatch(p -> p.getX() == edge && p.getY() > 83));
            }
        }
    }

    @Test void iceFromALateNeighbourRespectsTheSecondBlockOfHeadroom() {
        for (int x : new int[]{-17,-16,15,16}) for (int z : new int[]{-1,0,15,16}) {
            BlockGetter world = (BlockGetter) Proxy.newProxyInstance(BlockGetter.class.getClassLoader(),
                    new Class<?>[]{BlockGetter.class}, (proxy,m,args) -> {
                        if (!m.getName().equals("getBlockState")) throw new AssertionError(m.getName());
                        BlockPos p = (BlockPos) args[0];
                        return (p.getY() == 83 && p.getX() == x && p.getZ() == z
                                ? Blocks.DIRT_PATH : Blocks.AIR).defaultBlockState();
                    });
            assertTrue(TallIceSpikes.passage(world,x,z,84,86));
            assertTrue(TallIceSpikes.passage(world,x,z,85,86));
            assertFalse(TallIceSpikes.passage(world,x,z,86,87));
            assertFalse(TallIceSpikes.passage(world,x+1,z,84,86));
        }
    }
}
