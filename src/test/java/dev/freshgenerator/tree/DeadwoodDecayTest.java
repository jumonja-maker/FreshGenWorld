package dev.freshgenerator.tree;

import dev.freshgenerator.tree.DeadwoodDecay.Links;
import dev.freshgenerator.tree.DeadwoodDecay.Piece;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DeadwoodDecayTest {
    @BeforeAll static void init() { TreeTestFixture.initBlocks(); }

    @Test void soilContactHumidityTemperatureAndSuspensionChangeTheRate() {
        int moist = DeadwoodDecay.rate(.3, .28, 4, true, true, true, false);
        assertTrue(moist > DeadwoodDecay.rate(.3, .28, 4, true, false, true, false));
        assertTrue(moist > DeadwoodDecay.rate(.3, .28, 4, true, true, true, true));
        assertTrue(moist > DeadwoodDecay.rate(-.45, .28, 4, true, true, true, false));
        assertTrue(moist > DeadwoodDecay.rate(.3, -.4, 4, false, true, false, false));
        assertTrue(moist > DeadwoodDecay.rate(.3, .28, 6, true, true, true, false));
        for (int r=1; r<=8; r++) {
            assertTrue(DeadwoodDecay.rate(-1, -1, r, false, false, false, true) >= 1);
            assertTrue(DeadwoodDecay.rate(1, 1, r, true, true, true, false) <= 45);
        }
    }

    @Test void weatheringCrossesEachThresholdOnceAndRetainsGroundedGeometry() {
        for (int radius=1; radius<=6; radius++) {
            int r = radius;
            for (int age=0; age<1000; age++) r = DeadwoodDecay.weathered(r, false, age, age+1);
            assertEquals(DeadwoodDecay.weathered(radius, false, 0, 1000), r);
            assertEquals(Math.min(radius,4), DeadwoodDecay.weathered(radius, true, 0, 1000));
            assertTrue(r >= Math.min(radius,3));
            assertTrue(r <= radius);
        }
        assertEquals(4, DeadwoodDecay.weathered(6, false, 0, 900));
    }

    @Test void generatedDurationsAreSharedButSitesAgeAtDifferentRates() {
        var warm = new TreeSiteSampler.Climate(.45,.25);
        var frost = new TreeSiteSampler.Climate(-.6,.25);
        int young = 0, old = 0;
        for(long seed = -100; seed<100; seed++) {
            int age = DeadwoodDecay.history(seed, warm, true, 4, WoodFamily.OAK);
            assertEquals(age, DeadwoodDecay.history(seed, warm, true, 4, WoodFamily.OAK));
            assertTrue(age >= DeadwoodDecay.history(seed, frost, true, 4, WoodFamily.OAK));
            assertTrue(age >= DeadwoodDecay.history(seed, warm, false, 4, WoodFamily.OAK));
            assertTrue(age <= DeadwoodDecay.history(seed, warm, true, 4, WoodFamily.BIRCH));
            assertTrue(age >= 0 && age <= 900);
            if(age < DeadwoodDecay.COLONIZE) young++;
            if(age >= 780) old++;
        }
        assertTrue(young>0 && old>0);
    }

    @Test void provenanceRejectsStrippedWoodAndVanillaBuildingMaterials() {
        assertEquals(-1, DeadwoodDecay.signature(Blocks.OAK_LOG.defaultBlockState()));
        assertEquals(-1, DeadwoodDecay.signature(Blocks.OAK_PLANKS.defaultBlockState()));
        var ids = new java.util.HashSet<Integer>();
        for(var family:WoodFamily.values()) {
            var branch=TreeBlocks.branch(family,false);
            for(int r=1;r<=6;r++) {
                int id = DeadwoodDecay.signature(branch.nodeState(r,false,13));
                assertTrue(ids.add(id));
                assertEquals(id, DeadwoodDecay.signature(branch.nodeState(r,true,5)));
                assertTrue(ids.add(DeadwoodDecay.signature(TreeBlocks.root(family).nodeState(r,false,1))));
                assertEquals(-1,DeadwoodDecay.signature(TreeBlocks.branch(family,true).nodeState(r,false,13)));
            }
        }
    }

    @Test void persistenceRoundTripIncludesLongClockAndIgnoresInvalidAgeAndTruncatedTail() {
        long anchor = new BlockPos(-128, -87, 15).asLong(), tip = new BlockPos(-129, -88, 15).asLong();
        Map<Long, Piece> records = Map.of(
                anchor, new Piece(anchor, 3, 0, 0),
                tip, new Piece(anchor, 6, 1000, (long)Integer.MAX_VALUE * 16));
        List<Long> packed = DeadwoodDecay.encode(records);
        assertEquals(records, DeadwoodDecay.decode(packed));
        assertEquals(packed, DeadwoodDecay.encode(DeadwoodDecay.decode(packed)));
        assertEquals(Map.of(), DeadwoodDecay.decode(List.of(0L,0L,2047L,100L,4L)));
        assertThrows(UnsupportedOperationException.class, () -> DeadwoodDecay.decode(packed).clear());
    }

    private static int bit(Direction d) { return 1 << d.ordinal(); }

    @Test void allLinearCutsRequireEverySurvivingPartToHaveIndependentBearing() {
        var graph = new HashMap<BlockPos, Links>();
        var base = new BlockPos(-1, -45, 15);
        int west = bit(Direction.WEST), east = bit(Direction.EAST);
        for(int length=1; length<=9; length++) {
            for(int contacts=1; contacts < (1<<length); contacts++) {
                graph.clear();
                for(int i=0;i<length;i++) {
                    int mask = (i == 0 ? 0 : west) | (i == length-1 ? 0 : east);
                    graph.put(base.east(i),new Links(mask,(contacts & 1<<i)!=0));
                }
                for(int i=0;i<length;i++) {
                    boolean left = i == 0 || (contacts & ((1<<i)-1)) != 0;
                    boolean right = i == length-1 || (contacts >> (i+1)) != 0;
                    assertEquals(left && right, DeadwoodDecay.supportedAfterCut(base.east(i), graph::get));
                }
            }
        }
    }

    @Test void spursMustFallBeforeTheirSupportAndUnknownOrOneSidedLinksDeferRemoval() {
        var graph = new HashMap<BlockPos, Links>();
        var center = new BlockPos(15, 150, 15);
        graph.put(center, new Links(bit(Direction.EAST)|bit(Direction.UP), true));
        graph.put(center.east(), new Links(bit(Direction.WEST),true));
        graph.put(center.above(),new Links(bit(Direction.DOWN),false));
        assertFalse(DeadwoodDecay.supportedAfterCut(center,graph::get));
        assertTrue(DeadwoodDecay.supportedAfterCut(center.above(),graph::get));
        graph.remove(center.east());
        assertFalse(DeadwoodDecay.supportedAfterCut(center.above(),graph::get));
        graph.put(center.east(),new Links(0,true));
        assertFalse(DeadwoodDecay.supportedAfterCut(center.above(),graph::get));
    }
}
