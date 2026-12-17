package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroInputs;
import dev.freshgenerator.core.hydro.HydroModel;
import dev.freshgenerator.underground.UnderLayers;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Aquifer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HydroAquiferColumnTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    private record Island() implements HydroInputs {
        public double height(int x, int z) { return Math.max(32, 98 - .18 * Math.hypot(x, z)); }
        public double continents(int x, int z) { return Math.hypot(x, z) < 194 ? .3 : -.6; }
        public double temperature(int x, int z) { return .3; }
        public double moisture(int x, int z) { return .2; }
        public double erosion(int x, int z) { return 0; }
    }

    @Test void plainColumnsStayDryAndSpringsCutSolidRockOnlyWithinReach() throws ReflectiveOperationException {
        var field = new HydroField(new HydroModel(new Island(), 7));
        var sea = new Aquifer.FluidStatus(63, Blocks.WATER.defaultBlockState());
        var nativeWater = Aquifer.createDisabled((x, y, z) -> sea);
        var aquifer = new HydroAquifer(nativeWater, field, null, null, -103, UnderLayers.of(7, null));

        // Start one chunk and supply a known spring at its near corner. Keep all production selectors intact.
        assertSame(Blocks.AIR.defaultBlockState(), aquifer.computeSubstance(14, 20, 15, -1));
        var springs = HydroAquifer.class.getDeclaredField("chunkSprings");
        springs.setAccessible(true);
        springs.set(aquifer, List.of(new double[]{0, 0, 2, 88, 1, 0}));
        assertSame(Blocks.WATER.defaultBlockState(), aquifer.computeSubstance(0, 82, 0, 1));
        assertFalse(aquifer.shouldScheduleFluidUpdate());
        assertNull(aquifer.computeSubstance(15, 82, 15, 1));
        assertSame(Blocks.WATER.defaultBlockState(), aquifer.computeSubstance(0, 82, 0, 1));

        // Same direct-mapped slot in another chunk must not inherit a spring or its fluid tick.
        assertNull(aquifer.computeSubstance(16, 82, 0, 1));
        assertFalse(aquifer.shouldScheduleFluidUpdate());
        assertSame(Blocks.WATER.defaultBlockState(), aquifer.computeSubstance(-512, 20, 0, -1));
        assertSame(Blocks.AIR.defaultBlockState(), aquifer.computeSubstance(0, 20, 0, -1));
    }
}

