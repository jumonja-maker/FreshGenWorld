package dev.freshgenerator.core.tree;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TreeFallPhysicsTest {
    private static final TreeFallPhysics.Terrain FLAT = (x, z, y) -> 63;
    private static final double EPSILON = 1e-10;

    private static double direction(TreeFallPhysics.Mass mass, double dx, double dz, double ux, double uz) {
        return TreeFallPhysics.angle(mass, dx, dz, ux, uz, 7L, 0, 0);
    }

    @Test void eastHeavyCrownAndTrunkWinOnLevelGround() {
        var tree = new TreeFallPhysics.Mass();
        tree.addWood(0, 0, 4, false);
        tree.addWood(3, 0, 4, false);
        tree.addWood(-6, 0, 6, true);
        tree.addLeaf(4, 0);
        assertEquals((48 + 1.0) / 32.25, tree.leanMagnitude(), EPSILON);
        assertEquals(0, direction(tree, 0, 0, 0, 0), EPSILON);
    }

    @Test void southSlopeAndNorthernWashoutAreNotRandom() {
        var upright = new TreeFallPhysics.Mass();
        assertEquals(Math.PI / 2, direction(upright, 0, 1.5, 0, 0), EPSILON);
        assertEquals(-Math.PI / 2, direction(upright, 0, 0, 0, -1), EPSILON);
        // Undermining dominates an opposing gentle slope.
        assertEquals(-Math.PI / 2, direction(upright, 0, 0.6, 0, -1), EPSILON);
        assertEquals(TreeFallPhysics.angle(upright, 0, 0, 0, 0, 17, -10, 33),
                TreeFallPhysics.angle(upright, 0, 0, 0, 0, 17, -48, 38));
    }

    @Test void obstacleTurnsLogAndFiveBlockedCorridorsCancelTheFall() {
        var east = TreeFallPhysics.planLaydown(0, 14, 6, false, 63, FLAT,
                p -> p.trunk().stream().noneMatch(s -> s.x() == 7 && s.z() == 0));
        assertNotNull(east);
        assertEquals(Math.toRadians(22), east.angle(), EPSILON);
        var seen = new ArrayList<Integer>();
        assertNull(TreeFallPhysics.planLaydown(0, 10, 4, true, 63, FLAT, p -> {
            seen.add((int) Math.round(Math.toDegrees(p.angle())));
            return false;
        }));
        assertEquals(List.of(0, 22, -22, 45, -45), seen);
    }

    @Test void narrowSupportedBridgesOnlyAndNoHangingTip() {
        // Number columns by distance along the digital ray, independent of candidate bearing.
        for (int width = 1; width <= 5; width++) {
            int span = width;
            var result = TreeFallPhysics.planLaydown(0, 14, 7, true, 63, (x, z, ref) -> {
                int i = Math.abs(x) + Math.abs(z);
                return i >= 3 && i < 3 + span ? 60 : 63;
            }, p -> true);
            if (width >= 4) {
                assertNull(result);
                continue;
            }
            assertNotNull(result);
            var line = result.trunk();
            assertTrue(line.getFirst().contact());
            assertTrue(line.getLast().contact());
            assertEquals(width, line.stream().filter(s -> s.gap() == 3).count());
            assertEquals(6, line.getFirst().radius());
            assertEquals(3, line.getLast().radius());
        }
        assertNull(TreeFallPhysics.planLaydown(0, 12, 5, true, 63,
                (x, z, ref) -> Math.abs(x) + Math.abs(z) == 3 ? 59 : 63, p -> true));
        assertNull(TreeFallPhysics.planLaydown(0, 12, 5, true, 63,
                (x, z, ref) -> TreeFallPhysics.NO_GROUND, p -> true));
    }

    @Test void slopeElbowsAlwaysHaveOneHorizontalStepAndRadiiOnlyNarrow() {
        for (int degrees = 0; degrees < 360; degrees += 5) {
            var plan = TreeFallPhysics.planLaydown(Math.toRadians(degrees), 26, 8, false, 63,
                    (x, z, ref) -> 63 - (Math.abs(x) + Math.abs(z)) / 3, p -> true);
            assertNotNull(plan);
            var line = plan.trunk();
            assertTrue(line.size() >= 4 && line.size() <= 16);
            assertTrue(line.getFirst().contact() && line.getLast().contact());
            for (int i = 1; i < line.size(); i++) {
                var a = line.get(i - 1);
                var b = line.get(i);
                assertEquals(1, Math.abs(b.x() - a.x()) + Math.abs(b.z() - a.z()));
                assertTrue(Math.abs(b.y() - a.y()) <= 1);
                assertTrue(b.radius() <= a.radius());
                assertTrue(Math.max(Math.abs(b.x()), Math.abs(b.z())) <= 16);
                assertTrue(b.gap() >= 0 && b.gap() <= 3);
            }
        }
    }

    @Test void aSingleSoftCrestFitsAndAnUphillWallBreaksOnlyTheTip() {
        var crest = TreeFallPhysics.planLaydown(0, 11, 5, true, 63,
                (x, z, ref) -> 63 + Math.max(0, 2 - Math.abs(5 - x)), p -> true);
        assertNotNull(crest);
        assertEquals(66, crest.trunk().get(4).y());
        var cliff = TreeFallPhysics.planLaydown(0, 14, 4, true, 63,
                (x, z, ref) -> x < 6 ? 63 : 66, p -> true);
        assertNotNull(cliff);
        assertEquals(5, cliff.trunk().size());
        assertTrue(cliff.trunk().getLast().contact());
        assertNull(TreeFallPhysics.planLaydown(0, 3, 4, true, 63, FLAT, p -> true));
    }
}
