package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeSiteForces;
import dev.freshgenerator.core.tree.TreeSpecies;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class LocalTreeBufferCaveGroundTest {
    @BeforeAll static void setup() { TreeTestFixture.initBlocks(); }

    private static TreeSiteForces neutralSite(BlockPos origin) {
        return TreeSiteForces.of(new TreeSiteForces.Site(42L, origin.getX(), origin.getY(), origin.getZ(),
                "minecraft:lush_caves", 0, 0, 0, .4, .5, 16, 16, 16, 0, 0, 0, 0, 0, 0, 0, .5));
    }

    @Test void caveCeilingReturnsCaveFloorNotMountainSurface() {
        var w = new TreeTestFixture.MiniWorld(10); // cave floor at y=10
        BlockPos origin = new BlockPos(0, 11, 0);
        // Solid stone roof at y=22..75 above the cave chamber (open air at y=11..21).
        for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) {
            for (int y = 22; y <= 75; y++) w.blocks.put(new BlockPos(dx, y, dz), Blocks.STONE.defaultBlockState());
        }
        var buf = new LocalTreeBuffer(w.level, origin, TreeSpecies.AZALEA, neutralSite(origin), p -> true, false, Set.of(), Set.of());
        assertEquals(-1, buf.groundY(0, 0), "cave floor at y=10 is -1 relative to origin y=11, not roof y=75");
        assertEquals(-1, buf.groundY(2, -2), "adjacent cave column also resolves to cave floor");
    }

    @Test void steepOpenAirUphillSlopeIsNotClippedAsCeiling() {
        var w = new TreeTestFixture.MiniWorld(64);
        BlockPos origin = new BlockPos(0, 65, 0);
        // Solid uphill slope rising continuously to y=77 at (4, *, 0) with open air above.
        for (int y = 65; y <= 76; y++) w.blocks.put(new BlockPos(4, y, 0), Blocks.DIRT.defaultBlockState());
        w.blocks.put(new BlockPos(4, 77, 0), Blocks.GRASS_BLOCK.defaultBlockState());
        var buf = new LocalTreeBuffer(w.level, origin, TreeSpecies.OAK, neutralSite(origin), p -> true, false, Set.of(), Set.of());
        assertEquals(12, buf.groundY(4, 0), "solid uphill slope at y=77 (+12 above origin y=65) must not be clipped");
    }
}
