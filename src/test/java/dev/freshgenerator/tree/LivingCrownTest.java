package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeSpecies;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class LivingCrownTest {
    private final BlockPos p=new BlockPos(-17,245,15);

    @Test void twoBranchesCanSupportTheSameLeavesButAirAndSevenStepsBreakThePath() {
        var chain=new HashSet<BlockPos>();
        for(int n=1;n<=7;n++)chain.add(p.east(n));
        var a=LivingCrown.distribute(Map.of(p,80),chain);
        assertEquals(50,a.get(p.east(6)));
        assertFalse(a.containsKey(p.east(7)));
        var joint=LivingCrown.distribute(Map.of(p,80,p.east(8),100),chain);
        assertEquals(95,joint.get(p.east(7)));
        assertEquals(75,joint.get(p.east()));
        assertEquals(80,joint.get(p.east(4)));
        chain.remove(p.east(3));
        assertEquals(2,LivingCrown.distribute(Map.of(p,80),chain).size());
        assertTrue(LivingCrown.distribute(Map.of(p,0),chain).isEmpty());
    }

    @Test void partialShadeCanHealButDeadTipsDoNotReactivate() {
        for(var sp:TreeSpecies.values()){
            int a=0,b=0;
            for(int i=0;i<6;i++){
                a=LivingCrown.stress(a,0,sp.minBranchLight(),70);
                b=LivingCrown.stress(b,15,sp.minBranchLight(),70);
            }
            assertEquals(6,a);
            assertEquals(0,b);
            for(int i=0;i<3;i++)a=LivingCrown.stress(a,15,sp.minBranchLight(),60);
            assertEquals(0,a);
            for(int i=0;i<20;i++)a=LivingCrown.stress(a,15,sp.minBranchLight(),12);
            assertEquals(9,LivingCrown.stress(a,15,sp.minBranchLight(),98));
        }
    }

    @Test void warmingOrIrrigationCannotRemoveSpeciesHeightBound() {
        for(var sp:TreeSpecies.values())for(int h=3;h<=sp.maxHeight();h++){
            var dry=LivingCrown.ceiling(sp,h,.84,22,.2);
            var wet=LivingCrown.ceiling(sp,h,.84,95,.2);
            var cold=LivingCrown.ceiling(sp,h,.84,95,-1);
            assertEquals(h,dry);
            assertTrue(wet>=cold && cold>=dry && wet<=sp.maxHeight());
        }
    }

    @Test void crossChunkScarsAndBudMemoryRoundTripWithoutChunkOrBiomeLookups() {
        var h=new CrownMemory(9400000000L,22,31,4,82,Set.of(p.east(8),p.west(3)),Map.of(p.above(32),9,p.south(),102));
        var records=Map.of(p.asLong(),h,p.south().asLong(),CrownMemory.EMPTY);
        assertEquals(records,CrownMemory.decode(CrownMemory.encode(records)));
        assertEquals(Map.of(),CrownMemory.decode(List.of(List.of(0L),List.of(0L,0L,0L,0L,0L,0L,5L))));
    }
}
