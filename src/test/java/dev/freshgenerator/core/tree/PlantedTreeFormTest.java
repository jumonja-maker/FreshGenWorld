package dev.freshgenerator.core.tree;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlantedTreeFormTest {
    @Test void groupPlantingGivesGiantPotentialAndStillObeysTheSnowLine(){
        var warm=new TreeSiteForces.Site(42,12,70,9,"minecraft:plains",0,0,0,.2,.5,100,45,20,0,.2,0,0,0,0,0,1);
        var single=TreeSiteForces.of(warm);var group=TreeSiteForces.of(warm,true);
        assertTrue(group.heightLimit(TreeSpecies.SPRUCE)>single.heightLimit(TreeSpecies.SPRUCE)+6);
        assertEquals(TreeEcotype.EMERGENT,group.ecotype(TreeSpecies.JUNGLE));
        var cold=new TreeSiteForces.Site(42,12,212,9,"freshgenerator:alpine_heath",.25,0,.6,-.2,.1,1,45,20,0,.2,.8,0,0,0,0,1);
        assertEquals(TreeEcotype.KRUMMHOLZ,TreeSiteForces.of(cold,true).ecotype(TreeSpecies.SPRUCE));
    }
}
