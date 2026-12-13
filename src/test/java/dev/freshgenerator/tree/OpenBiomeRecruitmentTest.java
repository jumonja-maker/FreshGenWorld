package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeSpecies;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OpenBiomeRecruitmentTest {
    @Test void supplementaryRecruitmentDoesNotDoubleTheNativeForestOrPopulateSaltAndLava() {
        assertEquals(TreeSpecies.BIRCH,OpenBiomeRecruitment.proposal("cold_steppe"));
        assertEquals(TreeSpecies.OAK,OpenBiomeRecruitment.proposal("paramo"));
        assertEquals(TreeSpecies.ACACIA,OpenBiomeRecruitment.proposal("arid_highlands"));
        assertEquals(TreeSpecies.ACACIA,OpenBiomeRecruitment.proposal("semi_desert"));
        for(String b:new String[]{"cloud_forest","monsoon_forest","dry_woodland","fen","mire","tundra",
                "alpine_heath","salt_flat","volcanic_field","forest","desert"})assertNull(OpenBiomeRecruitment.proposal(b),b);
    }
    @Test void densityAndOffsetAreSeededIncludingNegativeChunks() {
        int visited=0,different=0;
        int[] offsets=new int[256];
        for(int x=-100;x<=100;x++)for(int z=-100;z<=100;z++){
            int slot=OpenBiomeRecruitment.slot(75171L,x,z);
            assertEquals(slot,OpenBiomeRecruitment.slot(75171L,x,z));
            if(slot>=0){assertTrue(slot<=255);offsets[slot]++;visited++;}
            if(slot!=OpenBiomeRecruitment.slot(75172L,x,z))different++;
        }
        assertTrue(visited>9500 && visited<10600);
        assertTrue(different>14500);
        for(int count:offsets)assertTrue(count>10);
    }
}
