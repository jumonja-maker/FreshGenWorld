package dev.freshgenerator.flower;

import java.util.HashSet;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static dev.freshgenerator.flower.FlowerKind.*;
import static org.junit.jupiter.api.Assertions.*;

class FlowerDispersalTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @Test void wildHostsCanStartOneShortLineageEvenAtPerfectSites() {
        int hosts = 0;
        for (var kind : values()) if (kind.seasonal()) {
            hosts++;
            var root = new FlowerLife.Root(5, kind.key(), 2, 1, kind.moisture, kind == BLUE_ORCHID, true);
            float fitness = kind.suitability(kind.moisture, kind.light);
            assertTrue(root.canScatter(kind.light, fitness));
            var child = root.offspring(7, 25000, kind.moisture, fitness, fitness);
            assertEquals(1, child.generation());
            assertTrue(child.seed());
            assertFalse(child.noSeed().seed());
            assertEquals(1, child.noSeed().generation());
            assertTrue(child.canScatter(kind.light, fitness));
            assertFalse(child.canScatter(kind.light, .79f));
            var last = child.offspring(9, 125000, kind.moisture, fitness, fitness);
            assertEquals(2, last.generation());
            assertFalse(last.seed());
            assertFalse(last.canScatter(kind.light, fitness));
            assertEquals(root.species(), last.species());
            assertEquals(root.bank(), last.bank());
            assertEquals(0, last.stage());
            assertFalse(root.offspring(7, 25000, kind.moisture, .79f, 1).seed());
            assertFalse(root.offspring(7, 25000, kind.moisture, 1, .79f).seed());
        }
        assertEquals(18, hosts);
    }

    @Test void landingLightMatchesSpecies() {
        float shade = 6 / 15f;
        assertTrue(FlowerLife.canSeed(shade, LILY_OF_THE_VALLEY.suitability(.72f, shade)));
        assertFalse(FlowerLife.canSeed(shade, POPPY.suitability(.35f, shade)));
        assertFalse(FlowerLife.canSeed(1, LILY_OF_THE_VALLEY.suitability(.72f, 1)));
        assertTrue(FlowerLife.canSeed(1, POPPY.suitability(.35f, 1)));
        assertFalse(FlowerLife.canSeed(3 / 15f, LILY_OF_THE_VALLEY.suitability(.72f, 3 / 15f)));
    }

    @Test void exposedBankFavoursOrchidsOverDryFieldFlowers() {
        float wet = .904f;
        assertTrue(FlowerLife.canSeed(.65f, BLUE_ORCHID.suitability(wet, .65f)));
        assertFalse(FlowerLife.canSeed(.65f, POPPY.suitability(wet, .65f)));
        assertTrue(FlowerLife.duration(0, BLUE_ORCHID.suitability(wet, 1)) >
                FlowerLife.duration(0, BLUE_ORCHID.suitability(wet, .65f)));
    }

    @Test void everyDirectionHasThreeDistinctLandingColumnsOutsideTheParentHalo() {
        var origin = new BlockPos(-17, 74, 15);
        for (int start = 0; start < 12; start++) {
            var seen = new HashSet<BlockPos>();
            for (int k = 0; k < 12; k++) {
                var p = FlowerLife.landingColumn(origin, (start + k * 5) % 12);
                assertTrue(seen.add(p));
                assertEquals(origin.getY(), p.getY());
                int dx = Math.abs(p.getX() - origin.getX()), dz = Math.abs(p.getZ() - origin.getZ());
                assertEquals(2, Math.max(dx, dz));
                assertTrue(Math.min(dx, dz) <= 1);
            }
        }
    }
}
