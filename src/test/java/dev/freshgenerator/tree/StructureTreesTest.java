package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeSpecies;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class StructureTreesTest {
    @BeforeAll static void setup() { TreeTestFixture.initBlocks(); }

    @Test void matchesOnlyVanillaAbandonedCampTemplates() {
        assertTrue(StructureTrees.matches(Identifier.withDefaultNamespace("abandoned_camp/abandoned_camp_plains")));
        assertTrue(StructureTrees.matches(Identifier.withDefaultNamespace("abandoned_camp/abandoned_camp_savanna")));
        assertFalse(StructureTrees.matches(Identifier.withDefaultNamespace("village/plains/houses/plains_small_house_1")));
        assertFalse(StructureTrees.matches(Identifier.fromNamespaceAndPath("custom", "abandoned_camp/x")));
        assertFalse(StructureTrees.matches(null));
    }

    @Test void convertsDiagonalAcaciaTreePreservesTentPoleAndClipsDeterministicallyAcrossChunks() {
        var w = new TreeTestFixture.MiniWorld(64);
        Map<BlockPos, WoodFamily> logs = new LinkedHashMap<>();
        Map<BlockPos, Block> leaves = new LinkedHashMap<>();

        // Diagonal savanna acacia straddling chunk border x=15 | x=16:
        // trunk (15,65,5)->(15,67,5), diagonal lean (16,68,5)->(16,69,5), leaves around (16,70,5) & (17,70,5).
        BlockPos[] treeLogs = {
                new BlockPos(15, 65, 5), new BlockPos(15, 66, 5), new BlockPos(15, 67, 5),
                new BlockPos(16, 68, 5), new BlockPos(16, 69, 5)
        };
        for (BlockPos p : treeLogs) {
            logs.put(p, WoodFamily.ACACIA);
            w.blocks.put(p, Blocks.ACACIA_LOG.defaultBlockState());
        }
        BlockPos[] treeLeaves = {
                new BlockPos(16, 70, 5), new BlockPos(17, 70, 5), new BlockPos(15, 70, 5)
        };
        for (BlockPos p : treeLeaves) {
            leaves.put(p, Blocks.ACACIA_LEAVES);
            w.blocks.put(p, Blocks.ACACIA_LEAVES.defaultBlockState()
                    .setValue(LeavesBlock.PERSISTENT, true).setValue(LeavesBlock.DISTANCE, 7));
        }

        // Campfire bench / tent pole with NO adjacent leaves must stay vanilla logs.
        BlockPos pole = new BlockPos(10, 65, 5);
        logs.put(pole, WoodFamily.ACACIA);
        w.blocks.put(pole, Blocks.ACACIA_LOG.defaultBlockState());
        logs.put(pole.above(), WoodFamily.ACACIA);
        w.blocks.put(pole.above(), Blocks.ACACIA_LOG.defaultBlockState());

        // Apply chunk-by-chunk across the x=15 | x=16 split.
        BoundingBox chunkA = new BoundingBox(0, 60, 0, 15, 80, 15);
        BoundingBox chunkB = new BoundingBox(16, 60, 0, 31, 80, 15);
        assertTrue(StructureTrees.replaceBlocks(w.level, chunkA, logs, leaves));
        assertTrue(StructureTrees.replaceBlocks(w.level, chunkB, logs, leaves));

        // Tent pole untouched.
        assertTrue(w.get(pole).is(Blocks.ACACIA_LOG));
        assertTrue(w.get(pole.above()).is(Blocks.ACACIA_LOG));

        // Rooty soil placed at (15,64,5), STAGE=15, ACACIA.
        var soil = w.get(new BlockPos(15, 64, 5));
        assertSame(TreeSpecies.ACACIA, DynamicRootySoilBlock.species(soil));
        assertEquals(15, soil.getValue(DynamicRootySoilBlock.STAGE));

        // All tree logs converted to dynamic ACACIA branches + diagonal elbow inserted with reciprocal links.
        int branchCount = 0;
        for (var e : w.blocks.entrySet()) {
            var st = e.getValue();
            if (!(st.getBlock() instanceof DynamicBranchBlock b)) continue;
            branchCount++;
            assertEquals(WoodFamily.ACACIA, b.family());
            for (Direction d : Direction.values()) {
                if (st.getValue(DynamicBranchBlock.connection(d))) {
                    assertTrue(DynamicBranchBlock.canConnect(st, d, w.get(e.getKey().relative(d))),
                            "broken reciprocal link at " + e.getKey() + " -> " + d);
                }
            }
        }
        assertEquals(6, branchCount, "5 tree logs + 1 elbow bridging (15,67,5) to (16,68,5)");

        // All leaves non-persistent with exact BFS distance from nearest branch.
        assertFalse(w.get(new BlockPos(16, 70, 5)).getValue(LeavesBlock.PERSISTENT));
        assertEquals(1, w.get(new BlockPos(16, 70, 5)).getValue(LeavesBlock.DISTANCE));
        assertFalse(w.get(new BlockPos(17, 70, 5)).getValue(LeavesBlock.PERSISTENT));
        assertEquals(2, w.get(new BlockPos(17, 70, 5)).getValue(LeavesBlock.DISTANCE));
    }
}
