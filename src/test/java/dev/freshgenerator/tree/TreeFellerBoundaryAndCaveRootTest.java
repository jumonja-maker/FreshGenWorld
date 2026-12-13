package dev.freshgenerator.tree;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Regression lock for BUG-H05 (ceiling-anchored cave root felling & UP support removal) and BUG-H07
 * (leaf BFS limit 6 preserves adjacent vanilla oak leaves at distance 5-6; unloaded-border leaves get DISTANCE 7
 * instead of permanent DISTANCE 1). */
class TreeFellerBoundaryAndCaveRootTest {
    @BeforeAll
    static void init() {
        TreeTestFixture.initBlocks();
    }

    private static BlockPos p(int x, int y, int z) { return new BlockPos(x, y, z); }

    static final class BoundedGrove implements TreeFeller.ReadView {
        final Map<BlockPos, TreeFeller.Node> nodes = new HashMap<>();
        final Set<BlockPos> bases = new HashSet<>(), logs = new HashSet<>(), unloaded = new HashSet<>();
        final Map<BlockPos, Integer> leaf = new HashMap<>();

        void put(BlockPos pos, int radius, boolean surfaceRoot, Direction... links) {
            int mask = 0;
            for (Direction d : links) mask |= 1 << d.ordinal();
            nodes.put(pos, new TreeFeller.Node(WoodFamily.OAK, radius, mask, false, surfaceRoot, false));
        }

        @Override public boolean loaded(BlockPos pos) { return !unloaded.contains(pos); }
        @Override public TreeFeller.Node wood(BlockPos pos) { return nodes.get(pos); }
        @Override public boolean rooted(BlockPos pos, WoodFamily f) { return f == WoodFamily.OAK && bases.contains(pos); }
        @Override public int leaf(BlockPos pos) { return leaf.getOrDefault(pos, 0); }
        @Override public boolean log(BlockPos pos) { return logs.contains(pos) || nodes.containsKey(pos); }
    }

    @Test
    void remoteSupportSurvivesAcrossBothCanopyHalos() {
        var g = new BoundedGrove();
        var cut = p(0, 8, 0);
        g.bases.add(cut);
        g.put(cut, 5, false, Direction.DOWN);
        g.logs.add(p(12, 8, 0));
        for (int i = 1; i < 12; i++) g.leaf.put(p(i, 8, 0), 1);
        var foliage = TreeFeller.plan(g, cut).foliage();
        assertEquals(0, foliage.get(p(5, 8, 0)));
        assertEquals(6, foliage.get(p(6, 8, 0)));
    }

    @Test
    void unloadedBorderLeafGetsDistanceSevenAndAdjacentVanillaCanopyAtDistanceFiveAndSixSurvives() {
        // 1. Adjacent vanilla oak at x=0 supports leaves out to x=6 (distance 1..6), cut tree at x=8 has leaf at x=7.
        BoundedGrove g = new BoundedGrove();
        BlockPos cut = p(8, 5, 0);
        g.bases.add(cut);
        g.put(cut, 6, false, Direction.DOWN);
        g.logs.add(p(0, 5, 0)); // Vanilla oak log outside our dynamic tree
        for (int x = 1; x <= 7; x++) g.leaf.put(p(x, 5, 0), 1);

        var plan = TreeFeller.plan(g, cut);
        assertEquals(5, plan.foliage().get(p(5, 5, 0)), "vanilla oak leaf at distance 5 must be preserved");
        assertEquals(6, plan.foliage().get(p(6, 5, 0)), "vanilla oak leaf at distance 6 must be preserved");
        assertEquals(0, plan.foliage().get(p(7, 5, 0)), "leaf at distance 7 from vanilla log must be cleared");

        // 2. Cut tree right beside an unloaded chunk edge: leaf touching unloaded neighbor must get DISTANCE 7 (not 1!).
        BoundedGrove border = new BoundedGrove();
        BlockPos edgeCut = p(15, 5, 0);
        border.bases.add(edgeCut);
        border.put(edgeCut, 5, false, Direction.DOWN);
        border.leaf.put(p(15, 6, 0), 1);
        border.unloaded.add(p(16, 6, 0)); // Adjacent unloaded chunk cell

        var borderPlan = TreeFeller.plan(border, edgeCut);
        assertEquals(7, borderPlan.foliage().get(p(15, 6, 0)),
                "leaf next to unloaded chunk with no loaded anchor must decay via DISTANCE 7, never freeze at 1");
    }

    @Test
    void ceilingAnchoredCaveRootFellsCompletelyFromTopAndDropsWhenCeilingBreaks() {
        // Ceiling cave root chandelier hanging down from y=40 to y=36 (no rooty_soil, UP connected into ceiling stone).
        BoundedGrove cave = new BoundedGrove();
        cave.put(p(0, 40, 0), 3, true, Direction.UP, Direction.DOWN);
        cave.put(p(0, 39, 0), 2, true, Direction.UP, Direction.DOWN, Direction.EAST);
        cave.put(p(1, 39, 0), 1, true, Direction.WEST, Direction.DOWN);
        cave.put(p(1, 38, 0), 1, true, Direction.UP);
        cave.put(p(0, 38, 0), 2, true, Direction.UP, Direction.DOWN);
        cave.put(p(0, 37, 0), 1, true, Direction.UP);

        // Cutting top node (0, 40, 0) must collect the entire hanging chandelier!
        var topCut = TreeFeller.plan(cave, p(0, 40, 0));
        assertEquals(cave.nodes.keySet(), topCut.wood().keySet(),
                "breaking the ceiling root anchor must fell the entire hanging cave root");

        // Cutting a lower hanging tip (0, 38, 0) must leave the upper anchor (0, 40, 0) intact and drop only distal nodes.
        var midCut = TreeFeller.plan(cave, p(0, 38, 0));
        assertEquals(Set.of(p(0, 38, 0), p(0, 37, 0)), midCut.wood().keySet(),
                "breaking mid hanging root must drop only the lower distal part");

        // DynamicBranchBlock.updateShape: breaking ceiling stone above a hanging surfaceRoot cascades it to AIR.
        DynamicSurfaceRootBlock rootBlock = TreeBlocks.root(WoodFamily.OAK);
        TreeTestFixture.MiniWorld world = new TreeTestFixture.MiniWorld(30);
        BlockPos rootPos = p(0, 40, 0);
        BlockPos abovePos = p(0, 41, 0);
        BlockState hangingState = rootBlock.defaultBlockState()
                .setValue(DynamicSurfaceRootBlock.ROOT_RADIUS, 2)
                .setValue(DynamicBranchBlock.connection(Direction.UP), true)
                .setValue(DynamicBranchBlock.connection(Direction.DOWN), true);
        world.blocks.put(rootPos, hangingState);
        world.blocks.put(abovePos, Blocks.AIR.defaultBlockState());

        BlockState updated = rootBlock.updateShape(
                hangingState, world.level, world.level, rootPos, Direction.UP,
                abovePos, Blocks.AIR.defaultBlockState(), RandomSource.create(1L));
        assertTrue(updated.isAir(), "hanging ceiling surfaceRoot must drop to AIR when its UP ceiling block breaks");
    }

    @Test
    void thinDeadwoodTipRetainsGroundContactUntilFloorRemoved() {
        DynamicBranchBlock branch = TreeBlocks.branch(WoodFamily.SPRUCE, false);
        TreeTestFixture.MiniWorld world = new TreeTestFixture.MiniWorld(64);
        BlockPos tipPos = p(0, 65, 0);
        BlockPos groundPos = p(0, 64, 0);
        BlockState tipState = branch.nodeState(2, false,
                (1 << Direction.DOWN.ordinal()) | (1 << Direction.NORTH.ordinal()));
        world.blocks.put(tipPos, tipState);
        world.blocks.put(groundPos, Blocks.GRASS_BLOCK.defaultBlockState());

        // Standing on sturdy grass: DOWN contact must stay true (no shape mismatch in audit_area).
        BlockState onGrass = branch.updateShape(
                tipState, world.level, world.level, tipPos, Direction.DOWN,
                groundPos, Blocks.GRASS_BLOCK.defaultBlockState(), RandomSource.create(2L));
        assertTrue(onGrass.getValue(DynamicBranchBlock.connection(Direction.DOWN)),
                "thin deadwood tip resting on sturdy grass must keep DOWN=true across updateShape");

        // Mining grass below: DOWN contact must cleanly clear to false.
        BlockState overAir = branch.updateShape(
                tipState, world.level, world.level, tipPos, Direction.DOWN,
                groundPos, Blocks.AIR.defaultBlockState(), RandomSource.create(2L));
        assertFalse(overAir.getValue(DynamicBranchBlock.connection(Direction.DOWN)),
                "thin deadwood tip over air must drop DOWN=false");

        // Living vertical trunk (UP=true) resting on plain grass (not rooty_soil) must NOT falsely keep DOWN=true.
        BlockState vertical = branch.nodeState(2, false,
                (1 << Direction.DOWN.ordinal()) | (1 << Direction.UP.ordinal()));
        BlockState verticalUpdated = branch.updateShape(
                vertical, world.level, world.level, tipPos, Direction.DOWN,
                groundPos, Blocks.GRASS_BLOCK.defaultBlockState(), RandomSource.create(2L));
        assertFalse(verticalUpdated.getValue(DynamicBranchBlock.connection(Direction.DOWN)),
                "living vertical trunk with UP=true must not falsely ground onto grass_block");
    }
}
