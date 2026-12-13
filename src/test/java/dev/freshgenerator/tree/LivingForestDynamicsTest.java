package dev.freshgenerator.tree;

import dev.freshgenerator.core.ForestStandModel;
import dev.freshgenerator.core.tree.TreeSpecies;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BonemealSource;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Regression contracts for canopy-coupled understory, live sapling shade response,
 * sapling mappings, mature-tree bonemeal/randomTick contract, and fire-charred snag sizing. */
final class LivingForestDynamicsTest {
    @BeforeAll static void bootstrap() {
        TreeTestFixture.initBlocks();
    }

    @Test void canopyUnderstoryFactorContrastsConiferShadeBroadleafAndSunlitGaps() {
        // Old conifer canopy strongly suppresses sun-loving grass while still allowing sparse ferns.
        double oldSpruceGrass = ForestStandModel.canopyUnderstoryFactor(1.0, 0.0, 0.30, 0.90, false);
        double oldSpruceFern = ForestStandModel.canopyUnderstoryFactor(1.0, 0.0, 0.30, 0.90, true);
        assertTrue(oldSpruceGrass < 0.30, "Grass under old conifer should be strongly suppressed: " + oldSpruceGrass);
        assertTrue(oldSpruceFern > oldSpruceGrass, "Ferns should tolerate conifer shade better than grass");

        // Broadleaf vault favours shade-tolerant ferns while gently thinning grass.
        double oakFern = ForestStandModel.canopyUnderstoryFactor(0.0, 1.0, 0.40, 0.70, true);
        double oakGrass = ForestStandModel.canopyUnderstoryFactor(0.0, 1.0, 0.40, 0.70, false);
        assertTrue(oakFern > 1.15, "Ferns should thrive under dappled broadleaf vault: " + oakFern);
        assertTrue(oakGrass < 0.80, "Grass should thin under broadleaf shade: " + oakGrass);

        // Sunlit canopy gap inside a mature closed forest triggers an understory flush.
        double gapFern = ForestStandModel.canopyUnderstoryFactor(0.0, 0.0, 0.85, 0.80, true);
        double gapGrass = ForestStandModel.canopyUnderstoryFactor(0.0, 0.0, 0.85, 0.80, false);
        double noGapGrass = ForestStandModel.canopyUnderstoryFactor(0.0, 0.0, 0.25, 0.80, false);
        assertTrue(gapFern > 1.25, "Sunlit canopy gap should boost fern regeneration: " + gapFern);
        assertTrue(gapGrass > noGapGrass + 0.20, "Sunlit canopy gap should exceed non-gap floor");
    }

    @Test void shadeResponseRespectsBonemealTorchesPlayerBuildsAndEstablishedTrees() {
        // Bonemeal always forces growth even in shade.
        assertEquals(LiveTreeGrowthRuntime.ShadeResponse.GROW_NORMAL,
                LiveTreeGrowthRuntime.evaluateShade(2, 0, 2, 7, 3, true, false));
        // Open sky grows normally.
        assertEquals(LiveTreeGrowthRuntime.ShadeResponse.GROW_NORMAL,
                LiveTreeGrowthRuntime.evaluateShade(14, 0, 2, 7, 3, false, false));
        // Filtered canopy shade slows understory saplings rather than killing them.
        assertEquals(LiveTreeGrowthRuntime.ShadeResponse.GROW_SLOW,
                LiveTreeGrowthRuntime.evaluateShade(6, 0, 2, 7, 3, false, false));
        // Pitch-dark wild sapling cleanly withers.
        assertEquals(LiveTreeGrowthRuntime.ShadeResponse.WITHER,
                LiveTreeGrowthRuntime.evaluateShade(3, 0, 2, 7, 4, false, false));
        // Torch-lit indoor sapling, sapling near player build, or established tree stalls safely instead of vanishing.
        assertEquals(LiveTreeGrowthRuntime.ShadeResponse.STALL,
                LiveTreeGrowthRuntime.evaluateShade(2, 10, 2, 7, 4, false, false));
        assertEquals(LiveTreeGrowthRuntime.ShadeResponse.STALL,
                LiveTreeGrowthRuntime.evaluateShade(2, 0, 2, 7, 4, false, true));
        assertEquals(LiveTreeGrowthRuntime.ShadeResponse.STALL,
                LiveTreeGrowthRuntime.evaluateShade(2, 0, 8, 7, 22, false, false));
    }

    @Test void saplingBlockCoversEverySpeciesAndWoodFamily() {
        for (TreeSpecies sp : TreeSpecies.values()) {
            Block b = TreeSaplings.saplingBlock(sp);
            assertNotNull(b);
            assertNotEquals(Blocks.AIR, b);
        }
        for (WoodFamily wf : WoodFamily.values()) {
            Block b = TreeSaplings.saplingBlock(wf);
            assertNotNull(b);
            assertNotEquals(Blocks.AIR, b);
        }
    }

    @Test void fireCharredSnagHeightSparesThickTrunksAndBurnsThinSaplings() {
        assertEquals(0, TreeFireHandler.charredSnagHeight(42L, 6, 3));
        assertEquals(0, TreeFireHandler.charredSnagHeight(42L, 1, 6));
        for (long seed = 0; seed < 50; seed++) {
            int h = TreeFireHandler.charredSnagHeight(seed * 9973L, 8, 6);
            assertTrue(h >= 3 && h <= 5, "Mature snag height must stay in 3..5: " + h);
            int capped = TreeFireHandler.charredSnagHeight(seed * 9973L, 2, 5);
            assertEquals(2, capped);
        }
    }

    @Test void matureRootySoilRandomlyTicksForSelfSeedingWhileRejectingBonemeal() {
        BlockState mature = TreeBlocks.ROOTY_SOIL.defaultBlockState().setValue(DynamicRootySoilBlock.STAGE, 15);
        assertTrue(TreeBlocks.ROOTY_SOIL.isRandomlyTicking(mature), "Mature rooty soil must tick rarely for natural gap self-seeding");
        assertFalse(TreeBlocks.ROOTY_SOIL.isValidBonemealTarget(null, BlockPos.ZERO, mature, BonemealSource.INTERACTION),
                "Mature stage-15 rooty soil must still reject bonemeal");
    }
}
