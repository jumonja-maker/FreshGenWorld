package dev.freshgenerator.village;

import dev.freshgenerator.village.VillageTerrainModel.Site;
import org.junit.jupiter.api.Test;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class VillageStreetGradeTest {
    @Test void aSteepStreetBetweenJunctionsCanClimbWithoutAnAdjacentHouse() {
        Site first = new Site(-2,-2,2,2,98,false);
        Site second = new Site(9,-2,13,2,107,false);
        Site road = new Site(3,-1,8,1,103,false);
        var sites = List.of(first,second,road);
        var grade = new VillageTerrainModel(sites,sites);
        double h = grade.column(0,0,98,63).height();
        assertEquals(98, h);
        for (int x = 1; x <= 11; x++) {
            double next = grade.column(x,0,Math.clamp(93 + 2*x,98,107),63).height();
            assertTrue(Math.abs(next - h) <= 1.00001);
            h = next;
        }
        assertEquals(107,h);
    }

    @Test void conflictingApronsLeaveRoomForAReversibleStaircase() {
        Site first = new Site(-11,-15,-2,0,72,true);
        Site second = new Site(3,1,11,11,67,true);
        Site street = new Site(-1,-10,2,9,67,false);
        var grade = new VillageTerrainModel(List.of(first,second,street),List.of(street));
        var reverse = new VillageTerrainModel(List.of(street,second,first),List.of(street));
        var old = new VillageTerrainModel(List.of(first,second,street));
        int worst = 0;
        for (int z = 0; z <= 2; z++) {
            for (int x = -1; x <= 2; x++) {
                double h = grade.column(x,z,68,63).height();
                assertEquals(h, reverse.column(x,z,68,63).height());
                assertTrue(Math.abs(h-grade.column(x-1,z,68,63).height()) <= 1.00001);
                assertTrue(Math.abs(h-grade.column(x+1,z,68,63).height()) <= 1.00001);
                assertTrue(Math.abs(h-grade.column(x,z-1,68,63).height()) <= 1.00001);
                worst = Math.max(worst,(int)Math.abs(old.column(x,z,68,63).height()-old.column(x-1,z,68,63).height()));
            }
        }
        assertTrue(worst >= 2);
        assertEquals(72, grade.column(-2,0,68,63).height());
        assertEquals(67, grade.column(3,1,68,63).height());
        assertEquals(old.column(0,0,57,63), grade.column(0,0,57,63));
        assertEquals(old.column(1,0,57,63), grade.column(1,0,57,63));
    }
}
