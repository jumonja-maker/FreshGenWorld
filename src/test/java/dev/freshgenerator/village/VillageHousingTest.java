package dev.freshgenerator.village;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VillageHousingTest {
    @Test void prioritizesHouseholdsBeforeExtraSquareAndSecondChild() {
        assertArrayEquals(new boolean[]{false, false, true, true, true, false},
                VillageHousing.allocate(new int[]{1, 2}, new int[]{-1, 0, 1, 0, 1, -1},
                        new boolean[]{false, true, false, false, true, false}));
    }
    @Test void householdCanTakeInOneFromSquare() {
        assertArrayEquals(new boolean[]{true, false, true}, VillageHousing.allocate(
                new int[]{2}, new int[]{-1,-1,0}, new boolean[3]));
    }
    @Test void noUnhousedSpawnAndNoExtraPeopleInHalfEmptyHouse() {
        assertArrayEquals(new boolean[2], VillageHousing.allocate(new int[]{}, new int[]{-1,-1}, new boolean[2]));
        assertArrayEquals(new boolean[]{true}, VillageHousing.allocate(new int[]{4}, new int[]{0}, new boolean[1]));
    }
    @Test void allVanillaStylesAndNoOtherMarkers() {
        for (var type : new String[]{"desert","plains","snowy","taiga","savanna"}) {
            var path="village/" + type + "/villagers/";
            assertTrue(VillageHousing.resident(path+"baby"));
            assertTrue(VillageHousing.resident(path+"nitwit"));
            assertTrue(VillageHousing.resident(path+"unemployed"));
            assertFalse(VillageHousing.resident("village/"+type+"/zombie/villagers/baby"));
        }
        assertFalse(VillageHousing.resident("village/common/iron_golem"));
    }
}
