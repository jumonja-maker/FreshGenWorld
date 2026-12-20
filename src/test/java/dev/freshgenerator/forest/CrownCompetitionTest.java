package dev.freshgenerator.forest;

import dev.freshgenerator.forest.CrownCompetition.Anchor;
import dev.freshgenerator.forest.CrownCompetition.Guide;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CrownCompetitionTest {
    @Test void wildflowersCannotHideTheGroundOrGrantExtraWriteAccess() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        var root = tree(-103,-2735,1);
        var contest = plan(root,List.of(root),Map.of());
        var peony = Blocks.PEONY.defaultBlockState();
        assertFalse(CrownCompetition.ignoresCover(null,peony));
        assertTrue(contest.place(() -> {
            for (var flower : List.of(Blocks.PEONY, Blocks.ROSE_BUSH, Blocks.LILAC, Blocks.DANDELION)) {
                var plant = flower.defaultBlockState();
                assertTrue(CrownCompetition.ignoresCover(null,plant));
                assertFalse(CrownCompetition.cover(plant));
            }
            for (var solid : List.of(Blocks.STONE, Blocks.GRASS_BLOCK, Blocks.DIRT_PATH,
                    Blocks.WATER, Blocks.SEAGRASS, Blocks.OAK_PLANKS))
                assertFalse(CrownCompetition.ignoresCover(null,solid.defaultBlockState()));
            return true;
        }));
        assertFalse(CrownCompetition.ignoresCover(null,peony));
    }

    private static Anchor tree(int x, int z, long rank) {
        return new Anchor(x,z,rank,64,18,"minecraft:jungle",null);
    }

    private static Guide tip(int x, int y, int z) {
        return new Guide(new long[]{BlockPos.asLong(x,y,z)},14,y,y);
    }

    private static CrownCompetition plan(Anchor root, List<Anchor> forest, Map<Anchor,Guide> guides) {
        return new CrownCompetition(null, root,
                (cx,cz) -> forest.stream().filter(a -> (a.x() >> 4) == cx && (a.z() >> 4) == cz).toList(),
                a -> guides.getOrDefault(a,tip(a.x(),64,a.z())));
    }

    @Test void boundedContestMatchesLargerFieldWithNegativeCoordinatesAndTies() {
        var random = new Random(7101285364523083379L);
        int accepted = 0, rejected = 0;
        for (int origin : new int[]{-160,-145,-16,-1,0,15,16,145}) {
            var forest = new ArrayList<Anchor>();
            var root = tree(origin, -origin, 4L);
            forest.add(root);
            for (int i = 0; i < 180; i++) {
                int dx = random.nextInt(121)-60, dz = random.nextInt(121)-60;
                if (dx != 0 || dz != 0) forest.add(tree(origin+dx,-origin+dz,random.nextInt(10)));
            }
            boolean expected = forest.stream().noneMatch(a -> {
                int dx = a.x()-origin, dz = a.z()+origin;
                return dx*dx + dz*dz < 18 && (a.rank()<4 || a.rank()==4 && (dx<0 || dx==0 && dz<0));
            });
            assertEquals(expected,plan(root,forest,Map.of()).place(() -> true));
            if (expected) accepted++;
            // Exactly four away interferes, five away cannot. The stronger stem
            // keeps the weaker stem out even when a third stem suppresses it.
            forest.add(tree(origin-4,-origin,4L));
            forest.add(tree(origin-8,-origin,0L));
            Collections.shuffle(forest,random);
            assertFalse(plan(root,forest,Map.of()).place(() -> fail("loser grew")));
            rejected++;
        }
        assertTrue(accepted>0 && rejected>0);
        assertThrows(IllegalArgumentException.class, () -> new Anchor(0,0,0,64,26,"",null));
    }

    @Test void outermostCompetitionCanChangeContactButCannotPropagateIndefinitely() {
        for (int sign : new int[]{-1,1}) for (int x : new int[]{-33,-16,0,15}) {
            var root = tree(x,0,10);
            var distal = tree(x+29*sign,0,5);
            var contest = tree(x+33*sign,0,3);
            var farther = tree(x+37*sign,0,0);
            var claims = Map.of(root,tip(x+14*sign,84,0),distal,tip(x+15*sign,84,0));
            var pair = plan(root,List.of(root,distal),claims);
            assertFalse(pair.ownsWood(14*sign,84,0));
            var enlarged = plan(root,List.of(farther,distal,contest,root),claims);
            assertTrue(enlarged.ownsWood(14*sign,84,0));
        }
    }

    @Test void tallCrownCanSpanShrubButCompetingBranchesCannotShareOrTouch() {
        var left = tree(-1,15,1);
        var right = tree(4,15,2);
        var projection = Map.of(left,tip(3,88,15),right,tip(3,67,15));
        var a = plan(left,List.of(left,right),projection);
        var b = plan(right,List.of(right,left),projection);
        assertTrue(a.ownsWood(4,88,0));
        assertTrue(b.ownsWood(-1,67,0));
        for (int x = -6; x <= 8; x++) for (int y = 66; y <= 89; y++) {
            if (!a.ownsWood(x+1,y,0)) continue;
            for (int[] d : new int[][]{{0,0},{1,0},{-1,0},{0,1},{0,-1}}) {
                assertFalse(b.ownsWood(x-4+d[0],y+d[1],0));
            }
        }
        var same = Map.of(left,tip(3,88,15),right,tip(3,88,15));
        assertTrue(plan(left,List.of(right,left),same).ownsWood(4,88,0));
        assertFalse(plan(right,List.of(left,right),same).ownsWood(-1,88,0));
    }

    @Test void nestedPlacementAndExceptionsRestoreThePreviousScope() {
        var first = tree(-1,15,1);
        var other = tree(4,15,2);
        var a = plan(first,List.of(first),Map.of());
        var b = plan(other,List.of(other),Map.of());
        var p = new BlockPos(-1,64,15);
        assertNull(CrownCompetition.current(null,p));
        assertTrue(a.place(() -> {
            assertSame(a,CrownCompetition.current(null,p));
            assertThrows(IllegalStateException.class, () -> b.place(() -> {
                assertNull(CrownCompetition.current(null,p));
                throw new IllegalStateException();
            }));
            return CrownCompetition.current(null,p) == a;
        }));
        assertNull(CrownCompetition.current(null,p));
    }
}
