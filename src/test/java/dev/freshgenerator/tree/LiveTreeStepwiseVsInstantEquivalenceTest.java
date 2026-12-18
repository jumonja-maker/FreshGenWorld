package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeGrowthSolver;
import dev.freshgenerator.core.tree.TreeSiteForces;
import dev.freshgenerator.core.tree.TreeSpecies;
import dev.freshgenerator.core.tree.TreeVoxelGraph;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Regression lock for BUG-H02 (juvenile lower-trunk leaves left behind during stepwise growth) and BUG-M04
 * (STAGE == 15 stops random ticks and bonemeal on both DynamicRootySoilBlock and DynamicBranchBlock). */
class LiveTreeStepwiseVsInstantEquivalenceTest {
    @BeforeAll
    static void init() {
        TreeTestFixture.initBlocks();
    }

    @Test
    void stepwiseGrowthStage1To15MatchesInstantStage15WithoutJuvenileLowerLeavesForAllTwelveSpecies() {
        BlockPos origin = new BlockPos(0, 65, 0);
        long seed = 0x243F6A8885A308D3L;
        TreeSiteForces site = TreeSiteForces.flat();

        for (TreeSpecies species : TreeSpecies.values()) {
            // 1. Instant reference: growToStage(15) in one shot.
            TreeTestFixture.MiniWorld instantWorld = new TreeTestFixture.MiniWorld(64);
            var instantBuf = new LocalTreeBuffer(instantWorld.level, origin, species, site,
                    LocalTreeBuffer.Protection.ALLOW_ALL, false, Set.of(), Set.of());
            TreeVoxelGraph instantGraph = new TreeGrowthSolver(species, site, seed ^ species.ordinal(), instantBuf)
                    .growToStage(15);
            assertTrue(instantBuf.stage(instantGraph, 15, false) && instantBuf.flush(),
                    species + " instant stage 15 failed");

            // 2. Stepwise growth: STAGE 1 -> 2 -> ... -> 15 mirroring LiveTreeGrowthRuntime.pulse().
            TreeTestFixture.MiniWorld stepWorld = new TreeTestFixture.MiniWorld(64);
            for (int stage = 1; stage <= 15; stage++) {
                Set<BlockPos> ownWood = new HashSet<>();
                Set<BlockPos> ownLeaves = new HashSet<>();
                for (var e : stepWorld.blocks.entrySet()) {
                    BlockState s = e.getValue();
                    if (s.getBlock() instanceof DynamicBranchBlock) ownWood.add(e.getKey());
                    else if (s.getBlock() instanceof LeavesBlock) ownLeaves.add(e.getKey());
                }
                var buf = new LocalTreeBuffer(stepWorld.level, origin, species, site,
                        LocalTreeBuffer.Protection.ALLOW_ALL, false, ownWood, ownLeaves);
                var solver = new TreeGrowthSolver(species, site, seed ^ species.ordinal(), buf);
                if (stage > 1) buf.remember(solver.growToStage(stage - 1));
                TreeVoxelGraph g = solver.growToStage(stage);
                assertTrue(buf.stage(g, stage, false) && buf.flush(),
                        species + " stepwise stage " + stage + " failed");
            }

            // Compare ALL wood (exact BlockState: block, radius, and 6-way connections) and ALL leaves between stepwise and instant stage 15.
            Map<BlockPos, BlockState> instantWood = new HashMap<>();
            Map<BlockPos, BlockState> stepWood = new HashMap<>();
            Map<BlockPos, BlockState> instantLeaves = new HashMap<>();
            Map<BlockPos, BlockState> stepLeaves = new HashMap<>();
            int minInstantLeafY = Integer.MAX_VALUE;
            for (var e : instantWorld.blocks.entrySet()) {
                BlockState bs = e.getValue();
                if (bs.getBlock() instanceof DynamicBranchBlock || bs.getBlock() instanceof DynamicRootySoilBlock) {
                    instantWood.put(e.getKey(), bs);
                } else if (bs.getBlock() instanceof LeavesBlock) {
                    instantLeaves.put(e.getKey(), bs);
                    minInstantLeafY = Math.min(minInstantLeafY, e.getKey().getY());
                }
            }
            for (var e : stepWorld.blocks.entrySet()) {
                BlockState bs = e.getValue();
                if (bs.getBlock() instanceof DynamicBranchBlock || bs.getBlock() instanceof DynamicRootySoilBlock) {
                    stepWood.put(e.getKey(), bs);
                } else if (bs.getBlock() instanceof LeavesBlock) {
                    stepLeaves.put(e.getKey(), bs);
                }
            }
            assertEquals(instantWood, stepWood,
                    species + " stepwise STAGE 1->15 wood/root blocks, radii, or connections diverged from instant STAGE 15");
            assertEquals(instantLeaves.keySet(), stepLeaves.keySet(),
                    species + " stepwise STAGE 1->15 left residual juvenile leaves or diverged from instant STAGE 15");
            for (BlockPos lp : stepLeaves.keySet()) {
                assertTrue(lp.getY() >= minInstantLeafY,
                        species + " retained juvenile leaf below crown base at y=" + lp.getY() + " < " + minInstantLeafY);
            }
        }
    }

    @Test
    void matureStage15RejectsRandomTicksAndBonemealOnRootySoilAndThinBranches() {
        TreeTestFixture.MiniWorld w = new TreeTestFixture.MiniWorld(64);
        BlockPos soilPos = new BlockPos(0, 64, 0);
        BlockPos trunkPos = new BlockPos(0, 65, 0);

        BlockState youngSoil = TreeBlocks.ROOTY_SOIL.defaultBlockState()
                .setValue(DynamicRootySoilBlock.STAGE, 6)
                .setValue(DynamicRootySoilBlock.SPECIES, DynamicRootySoilBlock.Species.OAK);
        BlockState matureSoil = youngSoil.setValue(DynamicRootySoilBlock.STAGE, 15);

        assertTrue(TreeBlocks.ROOTY_SOIL.isRandomlyTicking(youngSoil), "young rooty_soil must randomly tick");
        assertTrue(TreeBlocks.ROOTY_SOIL.isRandomlyTicking(matureSoil), "mature STAGE=15 rooty_soil ticks rarely for gap self-seeding");

        w.blocks.put(soilPos, youngSoil);
        BlockState thinTrunk = TreeBlocks.branch(WoodFamily.OAK, false).defaultBlockState()
                .setValue(DynamicBranchBlock.RADIUS, 3);
        w.blocks.put(trunkPos, thinTrunk);
        var bonemeal = net.minecraft.world.level.block.BonemealSource.values()[0];
        assertTrue(TreeBlocks.ROOTY_SOIL.isValidBonemealTarget(w.level, soilPos, youngSoil, bonemeal),
                "young rooty_soil must accept bonemeal");
        assertTrue(TreeBlocks.branch(WoodFamily.OAK, false).isValidBonemealTarget(w.level, trunkPos, thinTrunk, bonemeal),
                "young thin branch over young soil must accept bonemeal");

        w.blocks.put(soilPos, matureSoil);
        assertFalse(TreeBlocks.ROOTY_SOIL.isValidBonemealTarget(w.level, soilPos, matureSoil, bonemeal),
                "mature STAGE=15 rooty_soil must reject bonemeal");
        assertFalse(TreeBlocks.branch(WoodFamily.OAK, false).isValidBonemealTarget(w.level, trunkPos, thinTrunk, bonemeal),
                "thin branch over mature STAGE=15 rooty_soil must reject bonemeal");

        // Also check thick branch (radius > 4) still rejects bonemeal even over young soil.
        w.blocks.put(soilPos, youngSoil);
        BlockState thickTrunk = TreeBlocks.branch(WoodFamily.OAK, false).defaultBlockState()
                .setValue(DynamicBranchBlock.RADIUS, 5);
        w.blocks.put(trunkPos, thickTrunk);
        assertFalse(TreeBlocks.branch(WoodFamily.OAK, false).isValidBonemealTarget(w.level, trunkPos, thickTrunk, bonemeal),
                "thick branch (r > 4) must reject bonemeal");
        assertFalse(TreeBlocks.ROOTY_SOIL.isValidBonemealTarget(w.level, soilPos, Blocks.DIRT.defaultBlockState(), bonemeal));
    }
}
