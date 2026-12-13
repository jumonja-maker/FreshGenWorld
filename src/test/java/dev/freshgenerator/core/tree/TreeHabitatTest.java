package dev.freshgenerator.core.tree;

import org.junit.jupiter.api.Test;
import java.util.EnumSet;
import java.util.List;
import static dev.freshgenerator.core.tree.TreeSpecies.*;
import static org.junit.jupiter.api.Assertions.*;

/** The sampling adapter may offer a tree. These laws decide whether the local habitat supports it. */
final class TreeHabitatTest {
    private static TreeSiteForces site(String id,int x,int z,int height,double t,double snow,double water,double dz,double concavity) {
        return TreeSiteForces.of(new TreeSiteForces.Site(97531,x,height,z,id,0,0,concavity,t,-.4,snow,
                water,dz,0,.35,0,0,0,1,0,.65));
    }
    @Test void highBankAndDryDivideDoNotSupplyAStreamsideTree() {
        for (String id : List.of("cold_steppe","arid_highlands","semi_desert")) {
            String biome="freshgenerator:"+id;
            var bank=site(biome,25,36,70,.45,62,3,2,0);
            var cliff=site(biome,25,36,108,.45,62,3,40,0);
            var divide=site(biome,25,36,70,.45,62,40,2,0);
            assertNotNull(bank.recruit(OAK),id);
            assertNull(cliff.recruit(OAK),id);
            assertNull(divide.recruit(OAK),id);
            assertTrue(bank.stemX(.4) > cliff.stemX(.4)+.15,id);
        }
    }
    @Test void unsuitableSurfacesSuppressEveryCandidateWhileOtherNamespacesKeepTheirOwnPalette() {
        for(var sp:TreeSpecies.values()) {
            for(String biome:List.of("salt_flat","volcanic_field"))
                assertNull(site("freshgenerator:"+biome,0,0,74,.7,36,0,0,0).recruit(sp));
            assertSame(sp,site("different_mod:salt_flat",0,0,74,.7,36,0,0,0).recruit(sp));
        }
        assertNull(site("freshgenerator:mire",0,0,74,0,30,0,-1,0).recruit(BIRCH));
        assertNull(site("freshgenerator:paramo",0,0,215,0,0,30,25,-.5).recruit(OAK));
        assertNull(site("freshgenerator:alpine_heath",0,0,225,-.2,-8,30,25,0).recruit(PINE));
    }
    @Test void poplarCrownRespondsToClimateAtFixedCoordinatesWithoutChoosingEachLeafIndependently() {
        var all=EnumSet.noneOf(TreeSiteForces.PoplarPalette.class);
        int warmYellow=0,coldRed=0,n=0;
        for(int x=-240;x<=240;x+=19)for(int z=-120;z<=120;z+=17){
            var warm=site("minecraft:dappled_forest",x,z,63,.63,120,2,1,0);
            var cold=site("minecraft:dappled_forest",x,z,190,-.65,1,60,50,-.7);
            var a=warm.poplarPalette(.55,.7);var b=cold.poplarPalette(.55,.7);
            var temperate=site("minecraft:dappled_forest",x,z,112,.05,46,42,27,-.12).poplarPalette(.55,.7);
            all.add(a);all.add(temperate);all.add(b);n++;
            assertTrue(a.ordinal() <= temperate.ordinal() && temperate.ordinal() <= b.ordinal());
            if(a==TreeSiteForces.PoplarPalette.YELLOW)warmYellow++;
            if(b==TreeSiteForces.PoplarPalette.RED)coldRed++;
            assertTrue(b.ordinal() >= a.ordinal());
        }
        assertEquals(EnumSet.allOf(TreeSiteForces.PoplarPalette.class),all);
        assertTrue(warmYellow>.6*n);assertTrue(coldRed>.6*n);
    }
    @Test void regionalWindIsContinuousAcrossTheCoordinateOriginAndAtWorldBorder() {
        for(int x:new int[]{-29_999_950,-1,0,29_999_950}){
            var a=site("minecraft:taiga",x,-5,182,-.2,14,60,30,1);
            var b=site("minecraft:taiga",x+1,-5,182,-.2,14,60,30,1);
            assertEquals(1,Math.hypot(a.windX(),a.windZ()),1e-12);
            assertTrue(a.windX()*b.windX()+a.windZ()*b.windZ()>.99);
        }
    }
}
