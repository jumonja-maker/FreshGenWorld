package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeGrowthSolver;
import dev.freshgenerator.core.tree.TreeSiteForces;
import dev.freshgenerator.core.tree.TreeSpecies;
import dev.freshgenerator.core.tree.TreeVoxelGraph;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Regression lock for BUG-H03: when site forces shift mid-growth (e.g. a neighbor crown starts shading from (+4, +4)
 * after STAGE 3), Kind.TRUNK nodes are never falsely blocked by previous.contains(...) so the tree still reaches its
 * full target height without decapitation. */
class LiveTreeSiteShiftResilienceTest {
    @BeforeAll
    static void init() {
        TreeTestFixture.initBlocks();
    }

    @Test
    void midGrowthNeighborShadeShiftNeverDecapitatesTrunkViaPreviousSet() {
        BlockPos origin = new BlockPos(0, 65, 0);
        long seed = 0x517CC1B727220A95L;
        double far = Double.POSITIVE_INFINITY;

        TreeSiteForces openSite = TreeSiteForces.of(new TreeSiteForces.Site(
                seed, 0, 65, 0, "minecraft:forest",
                0.0, 0.0, 0.0, 0.25, 0.45, 140.0, far, far, 0.0,
                0.15, 0.15, 0.0, 0.0, 0.0, 0.0, 0.72));

        // Neighbor shading from (+4, +4) increases competition and shifts phototropic edgeLight vector toward (-1, -1).
        TreeSiteForces shadedSite = TreeSiteForces.of(new TreeSiteForces.Site(
                seed, 0, 65, 0, "minecraft:forest",
                0.0, 0.0, 0.0, 0.25, 0.45, 140.0, far, far, 0.0,
                0.68, 0.12, -0.85, -0.85, 0.0, 0.0, 0.72));

        for (TreeSpecies species : new TreeSpecies[]{TreeSpecies.OAK, TreeSpecies.BIRCH, TreeSpecies.SPRUCE, TreeSpecies.CHERRY}) {
            TreeTestFixture.MiniWorld world = new TreeTestFixture.MiniWorld(64);
            // Grow stages 1..3 in open field.
            for (int stage = 1; stage <= 3; stage++) {
                Set<BlockPos> ownWood = collectWood(world);
                Set<BlockPos> ownLeaves = collectLeaves(world);
                var buf = new LocalTreeBuffer(world.level, origin, species, openSite,
                        LocalTreeBuffer.Protection.ALLOW_ALL, false, ownWood, ownLeaves);
                var solver = new TreeGrowthSolver(species, openSite, seed ^ species.ordinal(), buf);
                if (stage > 1) buf.remember(solver.growToStage(stage - 1));
                assertTrue(buf.stage(solver.growToStage(stage), stage, false) && buf.flush(),
                        species + " open stage " + stage + " failed");
            }

            // Now add a physical neighbor crown at (+4, +4) and shift site forces for stages 4..15.
            for (int stage = 4; stage <= 15; stage++) {
                Set<BlockPos> ownWood = collectWood(world);
                Set<BlockPos> ownLeaves = collectLeaves(world);
                var buf = new LocalTreeBuffer(world.level, origin, species, shadedSite,
                        LocalTreeBuffer.Protection.ALLOW_ALL, false, ownWood, ownLeaves);
                var solver = new TreeGrowthSolver(species, shadedSite, seed ^ species.ordinal(), buf);
                buf.remember(solver.growToStage(stage - 1));
                TreeVoxelGraph g = solver.growToStage(stage);
                assertTrue(buf.stage(g, stage, false) && buf.flush(),
                        species + " shifted stage " + stage + " failed");
            }

            int actualTopWoodY = 0;
            for (BlockPos bp : collectWood(world)) {
                actualTopWoodY = Math.max(actualTopWoodY, bp.getY() - origin.getY());
            }
            int expectedTopWoodY = 0;
            TreeVoxelGraph ref = new TreeGrowthSolver(species, shadedSite, seed ^ species.ordinal()).growToStage(15);
            for (int i = 0; i < ref.size(); i++) {
                expectedTopWoodY = Math.max(expectedTopWoodY, ref.y(i));
            }
            assertTrue(actualTopWoodY >= expectedTopWoodY - 2,
                    species + " was decapitated after site shift: actualTop=" + actualTopWoodY + " expected=" + expectedTopWoodY);
            assertTrue(collectLeaves(world).size() >= 15,
                    species + " lost crown foliage after site shift: " + collectLeaves(world).size());
        }
    }

    private static Set<BlockPos> collectWood(TreeTestFixture.MiniWorld w) {
        Set<BlockPos> out = new HashSet<>();
        for (var e : w.blocks.entrySet()) if (e.getValue().getBlock() instanceof DynamicBranchBlock) out.add(e.getKey());
        return out;
    }

    private static Set<BlockPos> collectLeaves(TreeTestFixture.MiniWorld w) {
        Set<BlockPos> out = new HashSet<>();
        for (var e : w.blocks.entrySet()) if (e.getValue().getBlock() instanceof LeavesBlock) out.add(e.getKey());
        return out;
    }
}
