package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeSpecies;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.MossyCarpetBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.WallSide;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class TreeSupportAndRecoveryTest {
    @BeforeAll static void init() { TreeTestFixture.initBlocks(); }

    @Test void cliffRootKeepsItsBuriedSideLinkAndOnlyTouchesAnActualFloor() {
        var world = new TreeTestFixture.MiniWorld(64);
        var rng = RandomSource.create(1L);
        var p = new BlockPos(-731, 77, -284);
        var east = DynamicBranchBlock.connection(Direction.EAST);
        var branch = TreeBlocks.branch(WoodFamily.JUNGLE, false);
        var top = branch.nodeState(2, false, (1 << Direction.DOWN.ordinal()) | (1 << Direction.EAST.ordinal()));
        var end = TreeBlocks.root(WoodFamily.JUNGLE).nodeState(1, false,
                (1 << Direction.UP.ordinal()) | (1 << Direction.EAST.ordinal()));
        world.blocks.put(p.below(), end);
        var conduit = Blocks.ROOTED_DIRT.defaultBlockState();
        assertSame(top, branch.updateShape(top, world.level, world.level, p, Direction.EAST, p.east(), conduit, rng));
        assertFalse(branch.updateShape(top, world.level, world.level, p, Direction.EAST, p.east(),
                Blocks.AIR.defaultBlockState(), rng).getValue(east));
        world.blocks.remove(p.below());
        assertFalse(branch.updateShape(top, world.level, world.level, p, Direction.EAST, p.east(), conduit, rng)
                .getValue(east));
        assertFalse(DynamicBranchBlock.rootFooting(world.level, p, Blocks.AIR.defaultBlockState()));
        assertFalse(DynamicBranchBlock.rootFooting(world.level, p, end));
        assertTrue(DynamicBranchBlock.rootFooting(world.level, p, Blocks.STONE.defaultBlockState()));
    }

    @Test void vinesNeedAFullSideOrASupportedStrandAbove() {
        var world = new TreeTestFixture.MiniWorld(64);
        var rng = RandomSource.create(2L);
        var p = new BlockPos(-741, 88, -328);
        var vine = Blocks.VINE.defaultBlockState().setValue(VineBlock.WEST, true);
        var wood = TreeBlocks.branch(WoodFamily.JUNGLE, false);
        int trunk = (1 << Direction.DOWN.ordinal()) | (1 << Direction.UP.ordinal());
        world.blocks.put(p.west(), wood.nodeState(7, false, trunk));
        assertTrue(VegetationSupport.clingingShape(world.level, p, vine, rng).isAir());
        world.blocks.put(p.west(), wood.nodeState(8, false, trunk));
        assertSame(vine, VegetationSupport.clingingShape(world.level, p, vine.setValue(VineBlock.EAST, true), rng));
        world.blocks.put(p, vine);
        assertSame(vine, VegetationSupport.clingingShape(world.level, p.below(), vine, rng));
    }

    @Test void paleCarpetClimbsOnlyTheAdjacentFacesAcrossChunkBorders() {
        var world = new TreeTestFixture.MiniWorld(64);
        var rng = RandomSource.create(3L);
        var p = new BlockPos(-16, 65, 15);
        var carpet = Blocks.PALE_MOSS_CARPET.defaultBlockState();
        world.blocks.put(p.west(), Blocks.PALE_MOSS_BLOCK.defaultBlockState());
        world.blocks.put(p.south(), Blocks.STONE.defaultBlockState());
        var next = VegetationSupport.clingingShape(world.level, p, carpet, rng);
        assertSame(carpet.setValue(MossyCarpetBlock.WEST, WallSide.LOW)
                .setValue(MossyCarpetBlock.SOUTH, WallSide.LOW), next);
        assertSame(next, VegetationSupport.clingingShape(world.level, p, next, rng));
        world.blocks.clear();
        assertSame(carpet, VegetationSupport.clingingShape(world.level, p, next, rng));
    }

    @Test void doNotSpendAPulseOrStealFoliageAcrossAMissingCorner() {
        for (Direction side : Direction.Plane.HORIZONTAL) {
            var g = new TreeFellerBoundaryAndCaveRootTest.BoundedGrove();
            BlockPos stem = new BlockPos(-16, 59, -16), leaf = stem.above();
            g.put(stem, 1, false, Direction.DOWN);
            g.leaf.put(leaf, 1);
            g.unloaded.add(leaf.relative(side));
            Set<BlockPos> own = Set.of(stem);
            assertEquals(7, TreeFeller.leaves(g, own, Set.of()).get(leaf));
            assertNull(TreeFeller.growthLeaves(g, own));
            g.unloaded.clear();
            g.unloaded.add(stem.below(3)); // irrelevant missing cell
            assertEquals(Set.of(leaf), TreeFeller.growthLeaves(g, own));
            g.logs.add(leaf.relative(side));
            assertEquals(Set.of(), TreeFeller.growthLeaves(g, own));
            g.logs.clear();
            g.leaf.put(leaf, 2);
            assertEquals(Set.of(), TreeFeller.growthLeaves(g, own));
        }
    }

    @Test void onlyAzaleaUsesLocalLightAndOnlyAtTheNightGrowthThreshold() {
        for (var species : TreeSpecies.values()) for (int sky = 0; sky < 16; sky++) {
            for (int block = 0; block < 16; block++) {
                int light = LiveTreeGrowthRuntime.growthLight(species, sky, block);
                assertEquals(species == TreeSpecies.AZALEA && block >= 9 ? Math.max(block, sky) : sky, light);
            }
        }
        int light = LiveTreeGrowthRuntime.growthLight(TreeSpecies.AZALEA, 0, 9);
        assertEquals(LiveTreeGrowthRuntime.ShadeResponse.GROW_NORMAL,
                LiveTreeGrowthRuntime.evaluateShade(light, 9, 1, TreeSpecies.AZALEA.minBranchLight(), 1, false, false));
    }

    @Test void strippedAndBarkedStumpsKeepTheirMaterialBearingAndWater() {
        for (int radius : new int[]{3, 4, 6}) for (boolean contact : new boolean[]{true, false}) {
            for (boolean stripped : new boolean[]{true, false}) {
                var part = new TreeFallExecutor.Part(radius, WoodFamily.OAK, contact);
                part.stripped = stripped;
                var state = part.state(true);
                assertEquals(stripped, ((DynamicBranchBlock) state.getBlock()).stripped());
                assertEquals(contact && radius >= 4 && !stripped, state.getBlock() instanceof DynamicSurfaceRootBlock);
                assertEquals(contact, state.getValue(DynamicBranchBlock.connection(Direction.DOWN)));
                assertEquals(radius, DynamicBranchBlock.radius(state));
                // Fixture blocks are unregistered. Their vanilla state caches are initialized only in-game.
                assertTrue(state.getValue(DynamicBranchBlock.WATERLOGGED));
                assertTrue(((DynamicBranchBlock) state.getBlock()).getFluidState(state).isSource());
            }
        }
    }

    @Test void aGiantPlacementCannotConsumeSaplingsOutsideItsTwoByTwoSquare() {
        var base = new BlockPos(-1, 65, -1);
        var world = new TreeTestFixture.MiniWorld(64);
        var buffer = new LocalTreeBuffer(world.level, base, TreeSpecies.SPRUCE,
                dev.freshgenerator.core.tree.TreeSiteForces.flat(), LocalTreeBuffer.Protection.ALLOW_ALL,
                true, Set.of(), Set.of());
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++)
            world.blocks.put(base.offset(x,0,z), Blocks.SPRUCE_SAPLING.defaultBlockState());
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++)
            assertEquals(x>=0 && x<=1 && z>=0 && z<=1, buffer.canGrow(x,0,z), x + "," + z);
    }

    @Test void theTrunkReplacesSnowAndDoesNotSaveItForLaterFelling() {
        var base = new BlockPos(-1, 65, -1);
        var world = new TreeTestFixture.MiniWorld(64);
        world.blocks.put(base.below(), Blocks.GRASS_BLOCK.defaultBlockState().setValue(
                net.minecraft.world.level.block.state.properties.BlockStateProperties.SNOWY,true));
        var site = dev.freshgenerator.core.tree.TreeSiteForces.flat();
        var buffer = new LocalTreeBuffer(world.level, base, TreeSpecies.SPRUCE, site,
                LocalTreeBuffer.Protection.ALLOW_ALL, false, Set.of(), Set.of());
        var graph = new dev.freshgenerator.core.tree.TreeGrowthSolver(TreeSpecies.SPRUCE,site,48365L,buffer)
                .growToStage(1);
        assertTrue(buffer.stage(graph,1,false));
        assertTrue(buffer.flush());
        var substrate=world.blocks.get(base.below());
        assertEquals(Blocks.GRASS_BLOCK.defaultBlockState(),DynamicRootySoilBlock.restore(substrate));
    }

    @Test void generationShadeUsesTheGapOnBothSidesOfAChunkSeam() {
        for (int x = -17; x <= 17; x++) {
            double gap = dev.freshgenerator.core.ForestStandModel.canopyGap(28L,x,-16,0.84);
            double shade = TreeSiteSampler.predictedShade(28L,x,-16,"minecraft:forest",0.84,0);
            assertEquals(1 - gap, shade, 1e-10);
            assertEquals(0,TreeSiteSampler.predictedShade(28L,x,-16,"minecraft:desert",0,3));
            assertEquals(.5,TreeSiteSampler.predictedShade(28L,x,-16,"minecraft:desert",0,4));
            assertEquals(1,TreeSiteSampler.predictedShade(28L,x,-16,"minecraft:forest",0.84,10));
        }
    }

    @Test void protectOnlyCrownCellsInsideAnActualMushroomStemOrCap() {
        var at = new BlockPos(-16, 65, 15);
        for (boolean red : new boolean[]{true, false}) {
            var world = new TreeTestFixture.MiniWorld(64);
            assertTrue(VegetationSupport.mushroomClear(world.level, at, 5, 2, red));
            for (Direction side : Direction.Plane.HORIZONTAL) {
                for (int y = 0; y <= 5; y++) for (int r = 0; r <= 3; r++) {
                    var p = at.above(y).relative(side,r);
                    world.blocks.put(p,Blocks.OAK_LEAVES.defaultBlockState());
                    boolean occupied = r == 0 || (y == 5 ? r <= (red ? 1 : 2) : red && y >= 2 && r == 2);
                    assertEquals(!occupied, VegetationSupport.mushroomClear(world.level, at, 5, 2, red));
                    world.blocks.remove(p);
                }
            }
            world.blocks.put(at.offset(2, 5, 2), Blocks.OAK_LEAVES.defaultBlockState());
            assertTrue(VegetationSupport.mushroomClear(world.level, at, 5, 2, red));
        }
    }

    @Test void reserveJustTheFutureMiningPassageBeforePlanting() {
        for (int x : new int[]{-160, -1, 0, 15, 16}) for (int z : new int[]{-2720, -1, 0, 31}) {
            var box = new net.minecraft.world.level.levelgen.structure.BoundingBox(x, 3, z, x+2, 5, z+9);
            for (int y = 0; y < 9; y++) {
                assertEquals(y>=2 && y<=6, DynamicTreeWorldgen.overlapsShaft(box,new BlockPos(x+2,y,z),1));
                assertEquals(y>=1 && y<=7, DynamicTreeWorldgen.overlapsShaft(box,new BlockPos(x,y,z+9),3));
                assertFalse(DynamicTreeWorldgen.overlapsShaft(box,new BlockPos(x-1,y,z),3));
                assertFalse(DynamicTreeWorldgen.overlapsShaft(box,new BlockPos(x,y,z+10),3));
            }
        }
    }

    @Test void aMissingSupportCannotBeHiddenByStaleDistancesAcrossChunks() {
        var probe = new BlockPos.MutableBlockPos();
        for (Direction face : Direction.values()) {
            var blocks = new HashMap<BlockPos, BlockState>();
            var p = new BlockPos(-16, 0, 15);
            for (int i = 0; i < 6; i++) blocks.put(p.relative(face, i),
                    Blocks.BIRCH_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 6 - i));
            var wood = TreeBlocks.branch(WoodFamily.BIRCH, true).defaultBlockState();
            var air = Blocks.AIR.defaultBlockState();
            blocks.put(p.relative(face, 6), wood);
            assertEquals(6, VegetationSupport.distance(q -> blocks.getOrDefault(q,air), p, 6, probe));
            blocks.put(p.relative(face, 6), Blocks.RED_MUSHROOM_BLOCK.defaultBlockState());
            assertEquals(7, VegetationSupport.distance(q -> blocks.getOrDefault(q,air), p, 6, probe));
            // An alternative route through a persistent leaf is real even with stale distances.
            blocks.put(p.relative(face.getOpposite()), Blocks.OAK_LEAVES.defaultBlockState()
                    .setValue(LeavesBlock.PERSISTENT, true));
            blocks.put(p.relative(face.getOpposite(), 2), wood);
            assertEquals(2, VegetationSupport.distance(q -> blocks.getOrDefault(q,air), p, 6, probe));
            assertEquals(2, VegetationSupport.distance(q -> blocks.getOrDefault(q,air), p, 7, probe));
        }
    }
}
