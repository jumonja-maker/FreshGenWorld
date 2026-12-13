package dev.freshgenerator.road;

import dev.freshgenerator.core.road.RoadLampPlan;
import dev.freshgenerator.core.road.RoadLampPlan.Wear;
import dev.freshgenerator.tree.WoodFamily;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RoadLanternsTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @Test void gravelAndDirtAreTheSameCandidatesAtBothRoadChecks() {
        assertTrue(RoadLanterns.path(Blocks.GRAVEL.defaultBlockState()));
        assertTrue(RoadLanterns.path(Blocks.DIRT_PATH.defaultBlockState()));
        assertFalse(RoadLanterns.path(Blocks.DIRT.defaultBlockState()));
        assertFalse(RoadLanterns.path(Blocks.COBBLESTONE.defaultBlockState()));
        assertFalse(RoadLanterns.path(Blocks.WATER.defaultBlockState()));
    }

    @Test void aNameOrLoneTreeIsInsufficient() {
        assertFalse(RoadLampPlan.woodland(0, 0, Integer.MAX_VALUE));
        assertFalse(RoadLampPlan.woodland(1, 210, 9));
        assertFalse(RoadLampPlan.woodland(6, 39, 16));
        assertFalse(RoadLampPlan.woodland(4, 156, 101));
        assertTrue(RoadLampPlan.woodland(2, 40, 100));
        var fringe = new RoadLanterns.Stand(3, 70, 9, WoodFamily.BIRCH, 65, 35);
        assertTrue(fringe.gateway(4, 1));
        assertTrue(fringe.gateway(-4, -1));
        assertFalse(fringe.gateway(0, -4));
        assertFalse(new RoadLanterns.Stand(1, 120, 1, WoodFamily.OAK, 0, 100).woodland());
    }

    @Test void slotsAreStableInEitherChunkOrderAndBiasedTowardsDenserWoods() {
        int edge = 0, medium = 0, distantRuins = 0;
        for (long id = -500; id < 500; id++) {
            int a = RoadLampPlan.anchor(id, 8), b = RoadLampPlan.anchor(id, 9);
            assertTrue(b-a >= 34 && b-a <= 50);
            var plan = RoadLampPlan.design(id, a, 920, false);
            RoadLampPlan.design(id, b, 920, true);
            assertEquals(plan, RoadLampPlan.design(id, RoadLampPlan.anchor(id, 8), 920, false));
            assertTrue(RoadLampPlan.keep(id, a, 3, 120, false));
            assertTrue(RoadLampPlan.keep(id, a, 2, 40, true));
            if (RoadLampPlan.keep(id, a, 2, 40, false)) edge++;
            if (RoadLampPlan.keep(id, a, 2, 100, false)) medium++;
            if (!plan.lit()) distantRuins++;
            assertTrue(RoadLampPlan.design(id, 0, 920, false).lit());
        }
        assertTrue(edge > 400 && edge < medium && medium < 880);
        assertTrue(distantRuins > 0 && distantRuins < 180);
    }

    @Test void everyNativeTimberAndOrientationHasAContinuousFenceAndSupportedHook() {
        var foot = new BlockPos(-8, 70, -8);
        Set<Integer> styles = new HashSet<>();
        for (long id = 0; styles.size() < 6 && id < 200; id++) {
            var first = RoadLampPlan.design(id, 130, 410, false);
            if (!styles.add(first.style())) continue;
            for (var wear : Wear.values()) for (var wood : WoodFamily.values()) for (var dir : Direction.Plane.HORIZONTAL) {
                var design = new RoadLampPlan.Design(first.style(), wear, -1, first.reach(), first.height());
                var parts = RoadLanterns.build(foot, dir, foot.getY() - 1 + design.height(), design, wood);
                Set<BlockPos> seen = new HashSet<>();
                seen.add(foot.below());
                int lamps = 0, fences = 0;
                for (var p : parts) {
                    assertFalse(p.state().isAir(), wood + " registry name");
                    boolean connected = false;
                    for (Direction d : Direction.values()) connected |= seen.contains(p.pos().relative(d));
                    assertTrue(connected, () -> "detached " + p);
                    assertTrue(seen.add(p.pos()));
                    if (p.state().getBlock() instanceof FenceBlock) fences++;
                    if (p.state().is(Blocks.LANTERN)) {
                        assertTrue(p.state().getValue(BlockStateProperties.HANGING));
                        assertTrue(seen.contains(p.pos().above()));
                        assertTrue(p.pos().getY() >= foot.getY() + 3);
                        lamps++;
                    }
                }
                assertEquals(design.lit() ? 1 : 0, lamps);
                if (wear != Wear.STUMP) assertTrue(fences >= 2);
            }
        }
        assertEquals(6, styles.size());
    }
}
