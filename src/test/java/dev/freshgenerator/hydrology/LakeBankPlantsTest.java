package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.hydro.HydroClimate.Setting;
import dev.freshgenerator.core.hydro.HydroField;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LakeBankPlantsTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @Test void onlyLowDryMarginsInSuitableClimatesAreCandidates() {
        var c = new HydroField.Column();
        c.nearWater = 67;
        c.terrain = 67.5;
        c.wetDistance = 1;
        for (Setting s : Setting.values()) {
            boolean suitable = s == Setting.BOREAL || s == Setting.WETLAND || s == Setting.TEMPERATE || s == Setting.TROPICAL;
            assertEquals(suitable, LakeBankPlants.candidate(c, s), s.name());
        }
        c.wetDistance = 3;
        assertTrue(LakeBankPlants.candidate(c, Setting.WETLAND));
        c.wetDistance = 3.25;
        assertFalse(LakeBankPlants.candidate(c, Setting.WETLAND));
        c.wetDistance = 2;
        c.terrain = 69.25;
        assertFalse(LakeBankPlants.candidate(c, Setting.WETLAND));
        c.terrain = 68;
        for (int kind : new int[]{HydroField.LAKE, HydroField.RIVER, HydroField.DRY, HydroField.POOL}) {
            c.kind = kind;
            assertFalse(LakeBankPlants.candidate(c, Setting.WETLAND));
        }
        c.kind = HydroField.NONE;
        c.nearWater = 62;
        c.terrain = 63;
        assertFalse(LakeBankPlants.candidate(c, Setting.WETLAND));
    }

    @Test void groundAndClimateDifferentiateSmallStands() {
        assertSame(Blocks.BLUE_ORCHID, LakeBankPlants.species(Setting.TEMPERATE, true, .07));
        assertSame(Blocks.AZURE_BLUET, LakeBankPlants.species(Setting.TEMPERATE, false, .07));
        assertSame(Blocks.BLUE_ORCHID, LakeBankPlants.species(Setting.WETLAND, false, .07));
        assertSame(Blocks.FERN, LakeBankPlants.species(Setting.BOREAL, true, .07));
        assertSame(Blocks.SHORT_GRASS, LakeBankPlants.species(Setting.BOREAL, false, .90));
        assertSame(Blocks.BUSH, LakeBankPlants.species(Setting.TROPICAL, false, .90));
    }
}
