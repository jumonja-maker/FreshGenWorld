package dev.freshgenerator.core.hydro;

import dev.freshgenerator.hydrology.HydroAquifer;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Aquifer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RiverSurfaceTest {
    @Test void pressureBarrierCannotCapAnOpenRiver() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var field = new HydroField(new HydroModel(HydroModelTest.pitPlane(0, 0.15), 7));
        var col = new HydroField.Column();
        // Simulate native pressure returning a solid barrier even at negative density.
        Aquifer barriers = new Aquifer() {
            public BlockState computeSubstance(int x, int y, int z, double density) { return null; }
            public boolean shouldScheduleFluidUpdate() { return true; }
        };
        var aquifer = new HydroAquifer(barriers, field, null, null, -102, null);
        int x = 700, z = -178;
        field.column(x, z, col);
        assertEquals(HydroField.RIVER, col.kind);
        assertTrue(col.wet());
        assertEquals(62, col.water);
        assertSame(Blocks.WATER.defaultBlockState(), aquifer.computeSubstance(x, 62, z, -0.03));
        assertSame(Blocks.AIR.defaultBlockState(), aquifer.computeSubstance(x, 63, z, -0.07));
        assertFalse(aquifer.shouldScheduleFluidUpdate());
        assertNull(aquifer.computeSubstance(x, 63, z, 0.1), "solid terrain");
        assertNull(aquifer.computeSubstance(x, 40, z, -0.1), "underground barrier");
        field.column(0, 0, col);
        assertFalse(col.wet());
        assertNull(aquifer.computeSubstance(0, 180, 0, -0.1), "outside the river");
    }
}
