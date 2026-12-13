package dev.freshgenerator;

import dev.freshgenerator.core.road.RoadGraph.Site;
import dev.freshgenerator.core.road.VillageRegion;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class VillageRegionTest {
    final Site centre=new Site(1,0,0,80), east=new Site(2,512,0,80), west=new Site(3,-512,0,85),
            north=new Site(4,0,-640,76), south=new Site(5,0,640,82);
    @Test void onlyMiddleOfThreeGrows() {
        assertEquals(0,VillageRegion.tier(centre,List.of(east)));
        assertEquals(1,VillageRegion.tier(centre,List.of(west,east)));
        assertEquals(0,VillageRegion.tier(east,List.of(centre,west)));
        assertEquals(0,VillageRegion.tier(west,List.of(centre,east)));
        assertEquals(0,VillageRegion.tier(centre,List.of(north,east)));
    }
    @Test void fourSurroundingNeighboursAndNoOneSidedRibbon() {
        assertEquals(2,VillageRegion.tier(centre,List.of(east,north,south,west)));
        assertEquals(2,VillageRegion.tier(centre,List.of(west,south,east,north)));
        assertEquals(1,VillageRegion.tier(centre,List.of(west,east,new Site(6,920,0,85),new Site(7,-922,20,72))));
        assertEquals(1,VillageRegion.tier(centre,List.of(west,east,north)));
    }
    @Test void steepAndDistantSitesDoNotQualify() {
        assertEquals(0,VillageRegion.tier(centre,List.of(west,new Site(6,500,0,200),new Site(7,1301,0,80))));
    }
    @Test void neighbouringCandidatesHaveOneWinner() {
        for(long seed=-120;seed<120;seed++){
            assertNotEquals(VillageRegion.wins(seed,east,1,west,1), VillageRegion.wins(seed,west,1,east,1));
            assertTrue(VillageRegion.wins(seed,east,2,west,1));
            assertFalse(VillageRegion.wins(seed,west,1,east,2));
        }
    }
}
