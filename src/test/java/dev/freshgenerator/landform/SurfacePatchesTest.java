package dev.freshgenerator.landform;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static dev.freshgenerator.landform.SurfacePatches.*;

class SurfacePatchesTest {
    private static Node cell(int x, int z, String id) { return new Node(x, z, id, 70, 0, false); }
    private static String at(Grid grid, int x, int z) { return new SurfacePatches(grid).resolve(grid.get(x, z)); }

    @Test void aOneQuartTongueAndSeventeenCellIsletKeepTheirEnds() {
        Grid tongue = (x,z) -> cell(x,z,x <= -32 || x <= 0 && z == 0 ? "forest" : "meadow");
        Grid islet = (x,z) -> cell(x,z,x >= 0 && x < 17 && z == 0 ? "forest" : "meadow");
        for (int x = 0; x < 17; x++) {
            assertEquals("forest", at(tongue, -x, 0));
            assertEquals("forest", at(islet, x, 0));
        }
    }

    @Test void isolatedAndMixedClustersHaveTheSameAnswerFromEveryCell() {
        Grid patch = (x,z) -> cell(x,z,x >= 0 && x < 4 && z >= 0 && z < 4 ? "fen" : "birch");
        Grid mixed = (x,z) -> cell(x,z,x >= 0 && x < 8 && z >= 0 && z < 4 ? (x < 4 ? "fen" : "mire") : "birch");
        for (int z=0; z<4; z++) for (int x=0; x<8; x++) {
            assertEquals("birch", at(patch, x, z));
            assertEquals("birch", at(mixed, x, z));
        }
    }

    @Test void tiesUseIdFromEveryStartAndSevenQuartEcotoneSurvives() {
        for (int width=1; width<=7; width++) {
            int n=width;
            Grid tie = (x,z) -> cell(x,z,z == 0 && x >= 0 && x < n ? "x" : z < 0 || z == 0 && x < 0 ? "z" : "a");
            for (int x=0; x<n; x++) assertEquals(n<=6 ? "a" : "x", at(tie, x, 0));
        }
    }

    @Test void votesCountSharedEdgesAndRespectCoastsAndProtectedCells() {
        Grid majority = (x,z) -> cell(x,z,x == 0 && z == 0 ? "fen" : x < 0 ? "a" : "z");
        assertEquals("z", at(majority, 0, 0));
        for (int flag : new int[]{OCEAN, BEACH, KEEP}) for (int height : new int[]{60, 67, 85}) {
            Grid coast = (x,z) -> x == 0 && z == 0 ? new Node(x,z,"land",height,0,false)
                    : new Node(x,z,"shore",60,flag,false);
            assertEquals(flag==BEACH && height<=78 || flag==OCEAN && height<63 ? "shore" : "land",at(coast,0,0));
        }
        Grid core = (x,z) -> x==0 && z==0 ? new Node(x,z,"volcano",94,KEEP,false) : cell(x,z,"forest");
        assertEquals("volcano", at(core,0,0));
    }

    @Test void nineLowCellsInsideOneBeachButNotAHeadland() {
        for (int height : new int[]{61, 70, 81}) {
            Grid coast = (x,z) -> Math.abs(x)<=1 && Math.abs(z)<=1
                    ? new Node(x,z,"monsoon",height,0,false) : new Node(x,z,"beach",64,BEACH,false);
            assertEquals(height==61 ? "beach" : "monsoon", at(coast,0,0));
        }
    }

    @Test void twoAdjacentSliversDoNotProtectOneAnotherAtAJunction() {
        Grid grid = (x,z) -> cell(x,z,z==0 && x>=0 && x<10 ? (x<5 ? "p" : "q") : x<5 ? "a" : "b");
        for (int x=0; x<10; x++) assertEquals(x<5 ? "a" : "b", at(grid,x,0));
    }

    @Test void aProvisionalShoreCannotPoisonMembershipOrReplacement() {
        Node center = cell(0,0,"plain");
        Grid unknown = (x,z) -> x==0 && z==0 ? center : new Node(x,z,"plain",70,0,true);
        assertEquals("plain", at(unknown,0,0));
        assertFalse(center.large);
        Grid provisional = (x,z) -> x==0 && z==0 ? center : new Node(x,z,"beach",65,BEACH,true);
        assertEquals("beach", at(provisional,0,0));
        assertNull(center.target);
        Grid definitive = (x,z) -> x==0 && z==0 ? center : cell(x,z,"forest");
        assertEquals("forest", at(definitive,0,0));
    }
}
