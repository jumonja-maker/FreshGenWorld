package dev.freshgenerator.core.tree;

import dev.freshgenerator.core.ForestStandModel;
import java.util.HashSet;
import org.junit.jupiter.api.Test;

import static dev.freshgenerator.core.tree.TreeMorphologyCoreTest.*;
import static dev.freshgenerator.core.tree.TreeSpecies.*;
import static org.junit.jupiter.api.Assertions.*;

class SpruceArchitectureTest {
    private static TreeSiteForces site(String biome, int y, double wind, double slope, double crowd) {
        boolean grove = biome.equals("grove");
        var stand = new ForestStandModel.State(grove ? .15 : .58, grove ? .39 : .88,
                .82, grove ? .14 : .62, grove ? ForestStandModel.StandStage.INITIATION
                        : ForestStandModel.StandStage.UNDERSTORY_REINITIATION,
                ForestStandModel.CanopyStratum.CODOMINANT);
        return TreeSiteForces.of(new TreeSiteForces.Site(7600412963615293143L, 8154, y, 5762,
                "minecraft:" + biome, 0, slope, -.10, -.54, .15, grove ? -265 : 70, 50, 15, 0,
                crowd, wind, 0, 0, 0, 0, .57, stand));
    }

    @Test void snowAloneDoesNotTurnShelteredSprucesIntoKrummholz() {
        var sheltered = site("grove", 153, .08, .25, .36);
        assertNotEquals(TreeEcotype.KRUMMHOLZ, sheltered.ecotype(SPRUCE));
        assertEquals(TreeEcotype.KRUMMHOLZ, sheltered.ecotype(PINE));
        assertEquals(TreeEcotype.KRUMMHOLZ, sheltered.ecotype(BIRCH));
        for (var harsh : new TreeSiteForces[]{site("grove", 153, .86, .25, .36),
                site("grove", 210, .08, .25, .36), site("grove", 153, .08, 1.2, .36)}) {
            assertEquals(TreeEcotype.KRUMMHOLZ, harsh.ecotype(SPRUCE));
            assertTrue(harsh.heightLimit(SPRUCE) <= 5);
        }
        assertTrue(sheltered.heightLimit(SPRUCE) >= 12);
        assertTrue(TreeSiteForces.of(sheltered.site(), false, .5).heightLimit(SPRUCE)
                < sheltered.heightLimit(SPRUCE));
    }

    @Test void stoppedLeaderFitsItsWhorlsBelowTheObstacle() {
        var dense = site("taiga", 85, .10, .25, .82);
        var overhang = new TreeGrowthSolver.Space() {
            @Override public boolean canGrow(int x, int y, int z) {
                return x != 0 || z != 0 || y != 15;
            }
        };
        var bases = new HashSet<Integer>();
        for (int seed = 0; seed < 64; seed++) {
            var tree = new TreeGrowthSolver(SPRUCE, dense, seed, overhang).growToStage(15);
            assertTrue(tree.indexAt(0, 14, 0) >= 0);
            assertTrue(tree.indexAt(0, 15, 0) < 0);
            int first = lowestLimb(tree);
            assertTrue(first >= 7 && first <= 10, "crown starts at " + first);
            bases.add(first);
            verifyLeafDistances(tree, "stopped " + seed);
        }
        assertTrue(bases.size() >= 2);
    }

    @Test void sameSiteAllowsSeveralLeaderHeightsAndCrownBases() {
        for (var station : new TreeSiteForces[]{site("grove", 153, .08, .25, .36),
                site("windswept_forest", 78, .10, .08, .28), site("taiga", 85, .08, .10, .53)}) {
            var heights = new HashSet<Integer>();
            var crownBases = new HashSet<Integer>();
            for (int seed = 0; seed < 64; seed++) {
                var tree = grown(SPRUCE, station, seed);
                int h = top(tree);
                heights.add(h);
                crownBases.add(lowestLimb(tree));
                assertTrue(h < SPRUCE.maxHeight());
                assertTrue(tree.leafIndexAt(0, h + 1, 0) >= 0, "missing spruce tip " + seed);
                verifyLeafDistances(tree, station.site().biome() + " " + seed);
            }
            assertTrue(heights.size() >= 7, station.site().biome() + " heights " + heights);
            assertTrue(crownBases.size() >= 3, station.site().biome() + " whorls " + crownBases);
        }
    }
}
