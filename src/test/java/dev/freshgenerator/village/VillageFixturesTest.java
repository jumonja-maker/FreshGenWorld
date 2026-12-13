package dev.freshgenerator.village;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

class VillageFixturesTest {
    @Test void repairsOnlyOccupiedVillageBuildingsAndSquares() {
        assertTrue(VillageFixtures.eligible("village/plains/town_centers/plains_fountain_01"));
        assertTrue(VillageFixtures.eligible("village/snowy/houses/snowy_medium_house_3"));
        assertFalse(VillageFixtures.eligible("village/snowy/zombie/houses/snowy_medium_house_3"));
        assertFalse(VillageFixtures.eligible("village/plains/streets/crossroad_01"));
        assertFalse(VillageFixtures.eligible("other/houses/house"));
        assertFalse(VillageFixtures.eligible(""));
    }

    @Test void floorTorchStaysOnTheSameLedgeAndPrefersAnEdgeOverADiagonal() {
        var seat = new BlockPos(-1046, 102, -3718);
        BlockPos diagonal = seat.offset(-1, 0, -1);
        assertEquals(seat.east(), VillageFixtures.nearest(seat, p -> p.equals(diagonal) || p.equals(seat.east())));
        assertEquals(diagonal, VillageFixtures.nearest(seat, diagonal::equals));
        var checked = new HashSet<BlockPos>();
        assertNull(VillageFixtures.nearest(seat, p -> {
            checked.add(p);
            return false;
        }));
        assertEquals(8, checked.size());
        for (BlockPos p : checked) {
            assertNotEquals(seat, p);
            assertEquals(seat.getY(), p.getY());
            assertTrue(Math.abs(seat.getX() - p.getX()) <= 1);
            assertTrue(Math.abs(seat.getZ() - p.getZ()) <= 1);
        }
    }
}
