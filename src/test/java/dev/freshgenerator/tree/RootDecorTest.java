package dev.freshgenerator.tree;

import dev.freshgenerator.core.ForestStandModel;
import dev.freshgenerator.core.tree.TreeGrowthSolver;
import dev.freshgenerator.core.tree.TreeSiteForces;
import dev.freshgenerator.core.tree.TreeSpecies;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RootDecorTest {
    @BeforeAll static void init() { TreeTestFixture.initBlocks(); }

    @Test void matureWetDarkOaksNeverCarryCarpetsOnTheirRoots() {
        var origin = new BlockPos(15, 65, -16);
        var stand = new ForestStandModel.State(.85, .95, 1, .93,
                ForestStandModel.StandStage.OLD_GROWTH, ForestStandModel.CanopyStratum.CODOMINANT);
        var species = TreeSpecies.DARK_OAK;
        int thick = 0;
        for (int n = 0; n < 12; n++) {
            var world = new TreeTestFixture.MiniWorld(64);
            var site = TreeSiteForces.of(new TreeSiteForces.Site(n, 15, 65, -16, "minecraft:dark_forest",
                    0, 0, 0, .3, .55, 60, 24, 14, .1, .2, .05, 0, 0, 0, 0, .88, stand));
            var guard = LocalTreeBuffer.Protection.ALLOW_ALL;
            var buffer = new LocalTreeBuffer(world.level, origin, species, site, guard, false, Set.of(), Set.of());
            var graph = new TreeGrowthSolver(species, site, n, buffer).growToStage(15);
            assertTrue(buffer.stage(graph, 15, false) && buffer.flush());
            TreeCrownDecor.decorate(world.level, origin, species, site, graph, n, guard);
            for (var entry : world.blocks.entrySet()) {
                var root = entry.getValue();
                if (!(root.getBlock() instanceof DynamicSurfaceRootBlock)) continue;
                var above = world.get(entry.getKey().above());
                if (DynamicBranchBlock.radius(root) >= 4 && (above.isAir() || above.is(Blocks.MOSS_CARPET))) thick++;
                assertFalse(above.is(Blocks.MOSS_CARPET) || above.is(Blocks.PALE_MOSS_CARPET),
                        "carpet over root at " + entry.getKey());
            }
        }
        assertTrue(thick > 0, "test needs exposed thick roots");
    }
}
