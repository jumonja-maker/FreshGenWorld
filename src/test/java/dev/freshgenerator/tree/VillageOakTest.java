package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeSpecies;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class VillageOakTest {
    private static final BlockPos ORIGIN = new BlockPos(-16, 64, -16);
    private static final BoundingBox ALL = new BoundingBox(-40, 60, -40, 0, 80, 0);

    @BeforeAll static void setup() { TreeTestFixture.initBlocks(); }

    private static TreeTestFixture.MiniWorld square(BlockPos p) {
        var w = new TreeTestFixture.MiniWorld(64);
        w.blocks.put(p, Blocks.DIRT_PATH.defaultBlockState());
        for (int y = 1; y <= 7; y++) w.blocks.put(p.above(y), Blocks.OAK_LOG.defaultBlockState());
        w.blocks.put(p.above(8), Blocks.OAK_LEAVES.defaultBlockState());
        for (Direction side : Direction.Plane.HORIZONTAL) {
            for (int y = 5; y <= 6; y++) w.blocks.put(p.above(y).relative(side), Blocks.OAK_LEAVES.defaultBlockState());
        }
        w.blocks.put(p.east(), Blocks.COBBLESTONE_STAIRS.defaultBlockState());
        return w;
    }

    @Test void limitsTheChangeToTheTwoKnownTemplates() {
        for (var prefix : new String[]{"", "zombie/"}) {
            var id = "village/plains/" + prefix + "town_centers/plains_meeting_point_";
            assertTrue(VillageOak.matches(Identifier.withDefaultNamespace(id + "3")));
            assertFalse(VillageOak.matches(Identifier.withDefaultNamespace(id + "2")));
            assertFalse(VillageOak.matches(Identifier.fromNamespaceAndPath("custom", id + "3")));
        }
        assertFalse(VillageOak.matches(null));
    }

    @Test void matureOakWithReciprocalJointsAndAnIntactSquareInEveryRotation() {
        for (var rot : Rotation.values()) {
            var p = ORIGIN.offset(new BlockPos(5, 0, 5).rotate(rot));
            var w = square(p);
            assertTrue(VillageOak.replace(w.level, ORIGIN, rot, ALL, false));
            assertSame(TreeSpecies.OAK, DynamicRootySoilBlock.species(w.get(p)));
            assertEquals(15, w.get(p).getValue(DynamicRootySoilBlock.STAGE));
            assertTrue(w.get(p.east()).is(Blocks.COBBLESTONE_STAIRS));
            assertTrue(w.get(p.above(8)).is(Blocks.OAK_LEAVES));
            int count = 0;
            for (var e : w.blocks.entrySet()) {
                var state = e.getValue();
                if (!(state.getBlock() instanceof DynamicBranchBlock b)) continue;
                count++;
                assertEquals(WoodFamily.OAK, b.family());
                for (var d : Direction.values()) if (state.getValue(DynamicBranchBlock.connection(d)))
                    assertTrue(DynamicBranchBlock.canConnect(state, d, w.get(e.getKey().relative(d))));
            }
            assertEquals(11, count);
            for (Direction side : Direction.Plane.HORIZONTAL) assertTrue(w.get(p.above(3)).isFaceSturdy(w.level, p.above(3), side));
            var result = Map.copyOf(w.blocks);
            assertFalse(VillageOak.replace(w.level, ORIGIN, rot, ALL, false));
            assertEquals(result, w.blocks);
        }
    }

    @Test void leavesIncompleteAndForeignTreesAloneAndRespectsChunkBoundaries() {
        var p = ORIGIN.offset(5, 0, 5);
        var w = square(p);
        w.blocks.put(p.above(4), Blocks.BIRCH_LOG.defaultBlockState());
        var old = Map.copyOf(w.blocks);
        assertFalse(VillageOak.replace(w.level, ORIGIN, Rotation.NONE, ALL, false));
        assertEquals(old, w.blocks);
        w = square(p);
        var other = new BoundingBox(-10, 60, -23, 5, 80, -8);
        var owner = new BoundingBox(-26, 60, -23, -11, 80, -8);
        assertFalse(VillageOak.replace(w.level, ORIGIN, Rotation.NONE, other, false));
        assertTrue(VillageOak.replace(w.level, ORIGIN, Rotation.NONE, owner, false));
        assertTrue(w.get(p.above(5).east()).is(Blocks.OAK_LEAVES));
        assertFalse(w.get(p.above(5)).getValue(DynamicBranchBlock.connection(Direction.EAST)));
    }

    @Test void zombieProcessorCanReplaceAnyStemSegmentWithACobweb() {
        var p = ORIGIN.offset(5, 0, 5);
        var w = square(p);
        for (int h : new int[]{1, 2, 4, 7}) w.blocks.put(p.above(h), Blocks.COBWEB.defaultBlockState());
        w.blocks.put(p.west().above(3), Blocks.COBWEB.defaultBlockState());
        assertFalse(VillageOak.replace(w.level, ORIGIN, Rotation.NONE, ALL, false));
        assertTrue(VillageOak.replace(w.level, ORIGIN, Rotation.NONE, ALL, true));
        for (int h = 1; h <= 7; h++) assertSame(TreeBlocks.branch(WoodFamily.OAK, false), w.get(p.above(h)).getBlock());
        assertTrue(w.get(p.west().above(3)).is(Blocks.COBWEB));
    }

    @Test void zombieCobwebOnTopCrownStillConvertsAndUnpersistsTemplateLeaves() {
        var p = ORIGIN.offset(5, 0, 5);
        var w = square(p);
        // Simulate template leaves placed with PERSISTENT=true and zombie cobweb on top crown leaf.
        for (var e : Map.copyOf(w.blocks).entrySet()) {
            if (e.getValue().is(Blocks.OAK_LEAVES)) {
                w.blocks.put(e.getKey(), e.getValue().setValue(LeavesBlock.PERSISTENT, true).setValue(LeavesBlock.DISTANCE, 7));
            }
        }
        w.blocks.put(p.above(8), Blocks.COBWEB.defaultBlockState());
        w.blocks.put(p.above(5).east(2), Blocks.OAK_LEAVES.defaultBlockState()
                .setValue(LeavesBlock.PERSISTENT, true).setValue(LeavesBlock.DISTANCE, 7));
        assertFalse(VillageOak.replace(w.level, ORIGIN, Rotation.NONE, ALL, false));
        assertTrue(VillageOak.replace(w.level, ORIGIN, Rotation.NONE, ALL, true));
        VillageOak.unpersistCrown(w.level, ORIGIN, Rotation.NONE, ALL);
        assertFalse(w.get(p.above(5).east(2)).getValue(LeavesBlock.PERSISTENT));
        assertEquals(2, w.get(p.above(5).east(2)).getValue(LeavesBlock.DISTANCE));
        assertTrue(w.get(p.above(8)).is(Blocks.COBWEB));
    }
}
