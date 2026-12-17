package dev.freshgenerator.core.tree;

import static dev.freshgenerator.core.tree.TreeSpecies.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.EnumSet;
import org.junit.jupiter.api.Test;

class TreeEcotypeTest {
    private static TreeSiteForces site(int x, String biome, double convex, double margin, double water,
                                       double exposure) {
        return TreeSiteForces.of(new TreeSiteForces.Site(1597351,x,100,8,"freshgenerator:"+biome,
                .1,.05,convex,.12,.25,margin,Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY,
                water,.30,exposure,0,0,0,0,.78));
    }
    private static EnumSet<TreeSpecies> recruits(String biome, double convex, double margin, double water,
                                                 double exposure) {
        var found = EnumSet.noneOf(TreeSpecies.class);
        for (int x = -96; x < 96; x++) {
            var result = site(x,biome,convex,margin,water,exposure).recruit(SPRUCE);
            if (result != null) found.add(result);
        }
        return found;
    }
    @Test void closedForestFenAndWoodlandHaveDistinctPalettes() {
        assertEquals(EnumSet.of(JUNGLE,OAK,AZALEA),recruits("cloud_forest",-.1,80,.4,.1));
        assertEquals(EnumSet.of(JUNGLE,OAK,ACACIA),recruits("monsoon_forest",.3,99,.1,.14));
        assertEquals(EnumSet.of(JUNGLE,OAK,AZALEA),recruits("monsoon_forest",-.5,99,.8,.1));
        assertEquals(EnumSet.of(ACACIA,OAK),recruits("dry_woodland",.12,70,0,.14));
        assertEquals(EnumSet.of(BIRCH,OAK),recruits("fen",-.1,55,.8,.12));
    }
    @Test void borealAndAlpineEdgesRecruitOnlyInSuitableMicrosites() {
        assertEquals(EnumSet.of(BIRCH,PINE),recruits("mire",.2,30,.3,.18));
        assertTrue(recruits("mire",-.5,30,.85,.1).isEmpty());
        assertEquals(EnumSet.of(BIRCH,PINE,SPRUCE),recruits("alpine_heath",.05,8,.1,.3));
        assertTrue(recruits("alpine_heath",.05,-8,.1,.3).isEmpty());
        assertEquals(EnumSet.of(BIRCH,SPRUCE),recruits("tundra",-.3,4,.8,.1));
        assertTrue(recruits("tundra",.8,4,.05,.7).isEmpty());
        assertEquals(EnumSet.of(OAK),recruits("paramo",-.3,5,.6,.1));
        assertTrue(recruits("paramo",.3,5,.6,.6).isEmpty());
    }
    @Test void dryOpenBiomesConfineTreeRecruitmentToGroundwater() {
        assertEquals(EnumSet.of(BIRCH,POPLAR,PINE),recruits("cold_steppe",0,80,.65,.15));
        assertEquals(EnumSet.of(ACACIA,PINE),recruits("arid_highlands",0,80,.65,.15));
        assertEquals(EnumSet.of(ACACIA),recruits("semi_desert",0,80,.65,.15));
        for (String biome : new String[]{"cold_steppe","arid_highlands","semi_desert"})
            assertTrue(recruits(biome,0,80,0,.15).isEmpty(),biome);
    }
}
