package dev.freshgenerator.landform;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static dev.freshgenerator.landform.SurfacePatches.*;

class SurfacePatchesTest {
    private static Node cell(int x, int z, String id) { return new Node(x, z, id, 70, 0, false); }
    private static String at(Grid grid, int x, int z) { return new SurfacePatches(grid).resolve(grid.get(x, z)); }

    private static final String CHERRY = "minecraft:cherry_grove", WOOD = "freshgenerator:dry_woodland";

    @Test void onlyTheLastQuartOfALargeWoodlandTipMovesInEitherDirection() {
        for (String own : new String[]{CHERRY, WOOD}) {
            String other = own.equals(CHERRY) ? WOOD : CHERRY;
            var original = net.minecraft.core.Holder.<net.minecraft.world.level.biome.Biome>direct(null);
            var replacement = net.minecraft.core.Holder.<net.minecraft.world.level.biome.Biome>direct(null);
            for (int dir : new int[]{-1, 1}) {
                var cells = new java.util.HashMap<Long, Node>();
                Grid grid = (x,z) -> cells.computeIfAbsent(((long)x<<32) ^ (z&0xffffffffL), k -> {
                    boolean inside = x <= -4 || x <= 0 && z == 0;
                    return new Node(x,z,inside ? own : other,inside ? original : replacement,110,0,false);
                });
                var rule = new SurfacePatches(grid, grid);
                var tip = grid.get(0,0);
                if (dir < 0) assertSame(replacement, rule.edgeMacro(tip));
                for (int i = 0; i <= 4; i++) {
                    int x = dir < 0 ? -i : i - 4;
                    assertEquals(x == 0 ? other : own, rule.resolve(grid.get(x,0)));
                }
                assertSame(replacement, rule.resolveBiome(tip));
                assertSame(replacement, rule.edgeMacro(tip));
                assertSame(original, rule.resolveBiome(grid.get(-1,0)));
                assertTrue(tip.large);
            }
        }
    }

    @Test void alternatingTeethChooseOneStableEdgeInBothOrders() {
        for (String[] pair : new String[][]{{CHERRY,WOOD},{"minecraft:savanna_plateau","freshgenerator:arid_highlands"},
                {"minecraft:forest","freshgenerator:alpine_heath"},{"minecraft:taiga","minecraft:forest"}}) {
            for (int dir : new int[]{-1,1}) {
                var cells = new java.util.HashMap<Long, Node>();
                Grid grid = (x,z) -> cells.computeIfAbsent(((long)x<<32) ^ (z&0xffffffffL),
                        k -> cell(x,z,pair[z == 0 ? (x & 1) : z*dir > 0 ? 1 : 0]));
                var rule = new SurfacePatches(grid, (x,z) -> cells.get(((long)x<<32) ^ (z&0xffffffffL)));
                for (int x = -8; x <= 8; x++) {
                    int k = x*dir;
                    assertEquals(pair[1], rule.resolve(grid.get(k,0)));
                    assertEquals(pair[0], rule.resolve(grid.get(k,-dir)));
                    assertEquals(pair[1], rule.resolve(grid.get(k,dir)));
                }
            }
        }
    }

    @Test void edgeVoteProtectsBridgesSensitiveBiomesAndDisabledLandRules() {
        Grid strip = (x,z) -> cell(x,z,z == 0 ? CHERRY : WOOD);
        Grid diagonal = (x,z) -> cell(x,z,x-z == 0 || x-z == 1 ? CHERRY : WOOD);
        assertEquals(CHERRY, at(strip,0,0));
        assertEquals(CHERRY, at(diagonal,0,0));
        Grid tip = (x,z) -> cell(x,z,x < 0 || x == 0 && z == 0 ? CHERRY : WOOD);
        assertEquals(CHERRY, new SurfacePatches(tip,null,false).resolve(tip.get(0,0)));
        for (String protectedId : new String[]{"minecraft:frozen_peaks","minecraft:snowy_slopes",
                "minecraft:plains","freshgenerator:mire","freshgenerator:volcanic_field","other:forest",
                "freshgenerator:arid_highlands"}) {
            Grid grid = (x,z) -> cell(x,z,x < 0 || x == 0 && z == 0 ? CHERRY : protectedId);
            assertEquals(CHERRY, at(grid,0,0));
        }
        for (int flag : new int[]{OCEAN, BEACH, KEEP}) {
            Grid grid = (x,z) -> x==1 && z==1 ? new Node(x,z,WOOD,70,flag,false) : tip.get(x,z);
            assertEquals(CHERRY, at(grid,0,0));
        }
    }

    @Test void interiorStopsAfterTwoNeighboursAndCachesTheAnswer() {
        int[] reads = {0};
        Grid grid = (x,z) -> { reads[0]++; return cell(x,z,"minecraft:forest"); };
        var start = cell(0,0,"minecraft:forest");
        start.large = true;
        var patches = new SurfacePatches(grid);
        assertEquals(start.id,patches.resolve(start));
        assertEquals(start.id,patches.resolve(start));
        assertEquals(2,reads[0]);
    }

    @Test void woodlandTipNeedsThreeMatureSidesAndNoJunctionOrUncertainShore() {
        Grid straight = (x,z) -> cell(x,z,x <= 0 ? CHERRY : WOOD);
        assertEquals(CHERRY, at(straight,0,0));
        Grid third = (x,z) -> cell(x,z,x < 0 || x == 0 && z == 0 ? CHERRY
                : x == 1 && z == 0 ? "minecraft:plains" : WOOD);
        assertEquals(CHERRY, at(third,0,0));
        Grid tiny = (x,z) -> cell(x,z,Math.abs(x)+Math.abs(z)==1 && x != -1 ? WOOD : CHERRY);
        assertEquals(CHERRY, at(tiny,0,0));
        Node start = cell(0,0,CHERRY);
        start.large = true;
        Grid pending = (x,z) -> x==0 && z==0 ? start : new Node(x,z,x<0 ? CHERRY : WOOD,90,0,x==1);
        var rule = new SurfacePatches(pending);
        assertEquals(CHERRY, rule.resolve(start));
        assertTrue(rule.provisional());
        assertNull(start.target);
        Grid settled = (x,z) -> x==0 && z==0 ? start : cell(x,z,x<0 ? CHERRY : WOOD);
        assertEquals(WOOD, at(settled,0,0));
    }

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

    @Test void narrowTransitionCannotIsolateAnIslandBehindOneUnresolvedFringe() {
        // Original pre-river labels at a taiga / snowy-slope junction. The upper
        // eight tundra cells have thirteen direct forest edges and one through
        // a small plains label. The isolated lower forest cell has no direct
        // mature neighbour at all. Exercise both along reversed axes.
        String[] data = {
                "FFFFFFFFFFFFFFFFFFFFFFF",
                "FFFFFFFFFFFFFFFFFFFFFFF",
                "FFFFFFFFFFFFFFFFFFFFFFF",
                "FFFFFFFFFFFFFFFFFFFFFFF",
                "FFFFFFFFFFFFFFFFFFFFFFF",
                "FFFFFFFFFFFFFFFFFFFFFFF",
                "FFFFFFFFFFFFFFFFFFFFFFF",
                "FFFFFFFFTTTTFFFFFFFFFFF",
                "FFFFFFFFTTTFFFFFFFFFFFF",
                "FFFFFFFFFFTFFFPSTFFFFFF",
                "FFFFFFFFFfPFFfSSSPfFFFF",
                "FFFFFFFFFffPfPSSSSSPffF",
                "FffFFFFFFFfPPPSSSSSSSSS",
                "PSSSPfFFfPPPPfPSSSSSSSS",
                "SSSSSSPPSSSSSfFfSSSSSSS",
                "SSSSSSSSSSSSSSPPSSSSSSS",
                "SSSPfPSSSSSSSSSSSSSSSSS",
                "SSSSPfSSSSSSSSSSSSSSSSS",
                "SSSSSSSSSSSSSSSSSSSSSSS",
                "SSSSSSSSSSSSSMMSSSSMSSS",
                "SSSSSSSSSSSSMMMSSSMMSSS",
                "SSSSSSSSSSSSSMMMSSMMMSM",
                "SSSSSSSSSSSMMMMMMMMMMMM"
        };
        for (int dir : new int[]{-1, 1}) {
            Grid grid = (x,z) -> {
                int i = dir * (x + 31), j = z - 7;
                String label = i >= 0 && i < 23 && j >= 0 && j < 23
                        ? data[j].substring(i, i + 1) : "outside";
                return cell(x, z, label);
            };
            for (int j = 7; j <= 9; j++) for (int i = 8; i <= 11; i++)
                if (data[j].charAt(i) == 'T') assertEquals("F", at(grid, dir*i - 31, j + 7));
            assertEquals("S", at(grid, dir*14 - 31, 21));
        }
    }

    @Test void onlyConfirmedWaterCellsCanAnswerAnUnloadedBiomeQuery() {
        var original = net.minecraft.core.Holder.<net.minecraft.world.level.biome.Biome>direct(null);
        var other = net.minecraft.core.Holder.<net.minecraft.world.level.biome.Biome>direct(null);
        var pocket = net.minecraft.core.Holder.<net.minecraft.world.level.biome.Biome>direct(null);
        var cells = new IslandBiomes.SpeckleCache();
        var column = new IslandBiomes.SurfaceCell(-7, 23, original, 60);
        int slot = IslandBiomes.SpeckleCache.slot(-7, 23);
        cells.table.setRelease(slot, column);
        assertNull(column.knownPocket(original));
        var pending = new Node(-7, 23, "guess", other, 60, 0, true, true);
        column.publish(pending);
        assertNull(column.resolved);
        assertNull(column.knownPocket(original));
        var resolved = new Node(-7, 23, "land", pocket, 60, 0, false, true);
        column.publish(resolved);
        assertSame(pocket, column.knownPocket(original));
        assertNull(column.knownPocket(other));
        column.publish(pending);
        assertSame(resolved, column.resolved);
        assertSame(pocket, column.knownPocket(original));
        var shifted = new IslandBiomes.SurfaceCell(-7 + 128, 23, original, 60);
        assertEquals(slot, IslandBiomes.SpeckleCache.slot(shifted.qx, shifted.qz));
        cells.table.setRelease(slot, shifted);
        assertNull(cells.get(-7, 23));
        assertNull(cells.get(121, 23).knownPocket(original));
        shifted.publish(new Node(121, 23, "land", other, 60, 0, false));
        assertNull(shifted.knownPocket(original));
        assertNull(new IslandBiomes.SpeckleCache().get(-7, 23));
    }
}
