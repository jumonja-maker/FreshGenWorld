package dev.freshgenerator.landform;

import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroInputs;
import dev.freshgenerator.core.hydro.HydroModel;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class TidalFlatsTest {
    /** A sheltered pool. The flat bank is solid at Y62 although the
     * model still reports a possible sea level of 62 at height 62.6. */
    private record Ground(boolean channel) implements HydroInputs {
        public double height(int x, int z) {
            if (Math.abs(x) > 180 || Math.abs(z) > 180) return 40;
            if (x >= 8 && (x < 24 || channel) && z >= 0 && z <= 16) return 61;
            if (x >= -8 && x < 8 && z >= 0 && z <= 16) return 62.6;
            return 70;
        }
        public double continents(int x, int z) { return -0.3; }
        public double temperature(int x, int z) { return 0; }
        public double moisture(int x, int z) { return 0; }
        public double erosion(int x, int z) { return 0; }
    }

    private Set<BlockPos> dress(boolean channel, BlockState liquid) {
        var lookup = VanillaRegistries.createWorldLookup();
        var settings = lookup.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(NoiseGeneratorSettings.OVERWORLD).value();
        var state = RandomState.createForTesting(lookup.lookupOrThrow(Registries.NOISE), 121L, settings);
        var field = new HydroField(new HydroModel(new Ground(channel), 121L));
        Set<BlockPos> writes = new HashSet<>();
        WorldGenLevel world = (WorldGenLevel) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{WorldGenLevel.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getSeed" -> 121L;
                    case "getMinY" -> -112;
                    case "getHeight" -> (int) args[1] >= 8 ? 62 : 63;
                    case "getBlockState" -> {
                        BlockPos pos = (BlockPos) args[0];
                        int y = pos.getX() >= 8 ? 61 : 62;
                        if (pos.getY() <= y) yield Blocks.SAND.defaultBlockState();
                        yield pos.getY() == 62 ? liquid : Blocks.AIR.defaultBlockState();
                    }
                    case "setBlock" -> writes.add(((BlockPos) args[0]).immutable());
                    default -> throw new AssertionError(method.getName());
                });
        var context = new SurfaceDebris.Context(world, state, settings, field, BlockPos.ZERO);
        assertEquals(context.tidalFlats(), !writes.isEmpty());
        return writes;
    }

    @Test void siltRequiresActualTidalWaterAndStaysAtTheWatersEdge() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        assertTrue(dress(false, Blocks.WATER.defaultBlockState()).isEmpty(), "inland pool");
        assertTrue(dress(true, Blocks.AIR.defaultBlockState()).isEmpty(), "dry bed");
        assertTrue(dress(true, Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, 2)).isEmpty(), "runoff");
        var bay = dress(true, Blocks.WATER.defaultBlockState());
        assertTrue(bay.stream().anyMatch(p -> p.getY() == 61), "submerged bed");
        assertTrue(bay.stream().anyMatch(p -> p.getX() == 7 && p.getY() == 62), "bank");
        assertTrue(bay.stream().allMatch(p -> p.getX() >= 7), "no inland extension");
    }
}
