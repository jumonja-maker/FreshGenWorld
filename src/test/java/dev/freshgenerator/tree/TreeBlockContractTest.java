package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeSpecies;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Tests vanilla state transitions and hitboxes without modifying a frozen registry.
 * We use a registered vanilla owner with the production state declarations. This fixture does
 * not claim to register a mod block. Actual registered owners are checked on the Fabric server.
 */
class TreeBlockContractTest {
    private static StateDefinition<Block, BlockState> branch, root, soil;

    @BeforeAll static void vanillaDefinitions() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        // Plain owners have no additional map-color callback requiring an AXIS or snowy state.
        var first = new StateDefinition.Builder<Block, BlockState>(Blocks.STONE);
        DynamicBranchBlock.declareState(first,false);
        branch = first.create(Block::defaultBlockState,BlockState::new);
        var second = new StateDefinition.Builder<Block, BlockState>(Blocks.MUD);
        DynamicBranchBlock.declareState(second,true);
        root = second.create(Block::defaultBlockState,BlockState::new);
        var third = new StateDefinition.Builder<Block, BlockState>(Blocks.DIRT);
        DynamicRootySoilBlock.declareState(third);
        soil = third.create(Block::defaultBlockState,BlockState::new);
    }

    @Test void everyRadiusConnectionAndWaterStateRoundTripsThroughVanillaStateTable() {
        verifyWood(branch,DynamicBranchBlock.RADIUS,8);
        verifyWood(root,DynamicSurfaceRootBlock.ROOT_RADIUS,6);
    }

    private static void verifyWood(StateDefinition<Block,BlockState> def, IntegerProperty radius, int max) {
        assertSame(BlockStateProperties.WATERLOGGED,DynamicBranchBlock.WATERLOGGED);
        assertEquals(8,def.getProperties().size());
        assertEquals(64*2*max,def.getPossibleStates().size());
        Set<BlockState> all = new HashSet<>();
        for (int r=1; r<=max; r++) for (int mask=0; mask<64; mask++) for (boolean filled : List.of(false,true)) {
            var actual = def.any().setValue(radius,r).setValue(DynamicBranchBlock.WATERLOGGED,filled);
            for (var d : Direction.values()) {
                var key = DynamicBranchBlock.connection(d);
                assertEquals(d.getSerializedName(),key.getName());
                actual = actual.setValue(key,(mask & 1<<d.ordinal())!=0);
            }
            int reconstructed = 0;
            for (var d : Direction.values()) if (actual.getValue(DynamicBranchBlock.connection(d)))
                reconstructed |= 1<<d.ordinal();
            assertEquals(mask,reconstructed);
            assertEquals(r,actual.getValue(radius).intValue());
            assertEquals(filled,actual.getValue(DynamicBranchBlock.WATERLOGGED));
            assertTrue(all.add(actual));
        }
        assertEquals(Set.copyOf(def.getPossibleStates()),all);
        assertThrows(IllegalArgumentException.class,()->def.any().setValue(radius,0));
        assertThrows(IllegalArgumentException.class,()->def.any().setValue(radius,max+1));
    }

    @Test void rootSoilRemembersEverySubstrateSpeciesAndAgeCombination() {
        assertEquals(3,soil.getProperties().size());
        assertEquals(2304,soil.getPossibleStates().size());
        Set<BlockState> all = new HashSet<>();
        for (var substrate : DynamicRootySoilBlock.Substrate.values()) {
            var restored=substrate.vanillaState();
            assertSame(substrate,DynamicRootySoilBlock.Substrate.from(restored));
            for (var species : DynamicRootySoilBlock.Species.values()) for (int stage=0; stage<16; stage++) {
                BlockState state=soil.any().setValue(DynamicRootySoilBlock.SUBSTRATE,substrate)
                        .setValue(DynamicRootySoilBlock.SPECIES,species).setValue(DynamicRootySoilBlock.STAGE,stage);
                assertTrue(all.add(state));
                assertSame(restored,DynamicRootySoilBlock.restore(state));
                assertEquals(species.name(),DynamicRootySoilBlock.species(state).name());
            }
        }
        assertEquals(Set.copyOf(soil.getPossibleStates()),all);
        assertSame(Blocks.GRASS_BLOCK.defaultBlockState().setValue(BlockStateProperties.SNOWY,true),
                DynamicRootySoilBlock.Substrate.SNOWY_GRASS.vanillaState());
        assertNotSame(DynamicRootySoilBlock.Substrate.GRASS.vanillaState(),
                DynamicRootySoilBlock.Substrate.SNOWY_GRASS.vanillaState());
        assertNull(DynamicRootySoilBlock.Substrate.from(Blocks.CRAFTING_TABLE.defaultBlockState()));
    }

    @Test void coresGrowFromTwoPixelsToAFullBlockAndSleevesTaperToTheirNeighbor() {
        for (int r=1; r<=8; r++) {
            VoxelShape core=DynamicBranchBlock.coreShape(r);
            assertSame(core,DynamicBranchBlock.coreShape(r));
            for (var axis : Direction.Axis.values()) {
                assertEquals((8-r)/16.0,core.min(axis),1e-8);
                assertEquals((8+r)/16.0,core.max(axis),1e-8);
            }
            for (var face : Direction.values()) for (int neighbor=1; neighbor<=8; neighbor++) {
                var sleeve=DynamicBranchBlock.sleeveShape(r,neighbor,face);
                if (r==8) { assertTrue(sleeve.isEmpty()); continue; } // The full core already touches all faces.
                int small=Math.min(r,neighbor);
                for (var axis : Direction.Axis.values()) {
                    if (axis!=face.getAxis()) {
                        assertEquals((8-small)/16.0,sleeve.min(axis),1e-8);
                        assertEquals((8+small)/16.0,sleeve.max(axis),1e-8);
                    } else if (face.getAxisDirection()==Direction.AxisDirection.POSITIVE) {
                        assertEquals((8+r)/16.0,sleeve.min(axis),1e-8);
                        assertEquals(1.0,sleeve.max(axis),1e-8);
                    } else {
                        assertEquals(0.0,sleeve.min(axis),1e-8);
                        assertEquals((8-r)/16.0,sleeve.max(axis),1e-8);
                    }
                }
            }
        }
    }

    @Test void twelveSpeciesSelectElevenDistinctFamiliesAndRealVanillaMaterials() {
        Set<String> expectedIds=new HashSet<>(Set.of("rooty_soil"));
        Set<WoodFamily> families=new HashSet<>();
        for (TreeSpecies species : TreeSpecies.values()) {
            WoodFamily family=WoodFamily.of(species);
            families.add(family);
            assertEquals(species.family(),family.id());
            String log=(family==WoodFamily.AZALEA ? "oak" : family.id())+"_log";
            assertEquals("minecraft:"+log,BuiltInRegistries.BLOCK.getKey(family.log(false)).toString());
            assertEquals("minecraft:stripped_"+log,BuiltInRegistries.BLOCK.getKey(family.log(true)).toString());
            assertInstanceOf(LeavesBlock.class,family.leaves());
            String leaves=(family==WoodFamily.POPLAR ? "yellow_poplar" : family.id())+"_leaves";
            assertEquals("minecraft:"+leaves,BuiltInRegistries.BLOCK.getKey(family.leaves()).toString());
            expectedIds.add(family.id()+"_branch");
            expectedIds.add("stripped_"+family.id()+"_branch");
            expectedIds.add(family.id()+"_root");
        }
        assertEquals(11,families.size());
        assertEquals(34,expectedIds.size());
        assertSame(WoodFamily.of(TreeSpecies.SPRUCE),WoodFamily.of(TreeSpecies.PINE));
        assertNotSame(WoodFamily.of(TreeSpecies.OAK),WoodFamily.of(TreeSpecies.AZALEA));
    }
}
