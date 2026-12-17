package dev.freshgenerator.tree;

import com.google.gson.JsonParser;
import dev.freshgenerator.core.tree.TreeSpecies;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.world.level.block.BeehiveBlock;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TreeCrownDecorTest {
    @BeforeAll static void bootstrap(){SharedConstants.tryDetectVersion();Bootstrap.bootStrap();}

    @Test void aMarkedNaturalNestKeepsItsBeesAndDoesNotClaimAnotherSupport(){
        BlockPos nest=new BlockPos(-30_000,105,1892),support=nest.north();
        var hive=new BeehiveBlockEntity(nest,Blocks.BEE_NEST.defaultBlockState());
        var unrelated=new CompoundTag();unrelated.putString("other_mod","untouched");
        hive.setComponents(DataComponentMap.builder().set(DataComponents.CUSTOM_DATA,CustomData.of(unrelated)).build());
        hive.storeBee(BeehiveBlockEntity.Occupant.create(113));hive.storeBee(BeehiveBlockEntity.Occupant.create(407));
        assertFalse(TreeCrownDecor.belongsTo(hive,nest,support));
        TreeCrownDecor.mark(hive,nest,support);
        assertTrue(TreeCrownDecor.belongsTo(hive,nest,support));
        assertFalse(TreeCrownDecor.belongsTo(hive,nest,support.above()));
        assertFalse(TreeCrownDecor.belongsTo(hive,nest.east(),support.east()));
        assertEquals(2,hive.getOccupantCount());
        var data=hive.collectComponents();
        assertEquals(2,data.get(DataComponents.BEES).bees().size());
        assertEquals("untouched",data.get(DataComponents.CUSTOM_DATA).copyTag().getStringOr("other_mod",""));
    }

    @Test void occupiedNestCarriesExactlyItsRemainingOccupantsAndHoney(){
        var pos=new BlockPos(-16,75,15);
        var state=Blocks.BEE_NEST.defaultBlockState().setValue(BeehiveBlock.HONEY_LEVEL,3);
        var hive=new BeehiveBlockEntity(pos,state);
        assertTrue(TreeCrownDecor.colonyContents(state,hive).isEmpty());
        hive.storeBee(BeehiveBlockEntity.Occupant.create(71));
        hive.storeBee(BeehiveBlockEntity.Occupant.create(208));
        var item=TreeCrownDecor.colonyContents(state,hive);
        assertEquals(2,item.get(DataComponents.BEES).bees().size());
        assertEquals(3,item.get(DataComponents.BLOCK_STATE).apply(Blocks.BEE_NEST.defaultBlockState())
                .getValue(BeehiveBlock.HONEY_LEVEL));
        assertEquals(2,hive.getOccupantCount());
    }

    @Test void disabledDropsCanLandTheColonyWithoutReplacingWaterOrStandingOnTheRemovedTree(){
        var world=new TreeTestFixture.MiniWorld(64);
        var nest=new BlockPos(-16,75,15);
        var state=Blocks.BEE_NEST.defaultBlockState();
        var rest=nest.below(10);
        assertEquals(rest,TreeCrownDecor.landing(world.level,nest,state,Set.of(),Map.of()));
        // A diagonal missing chunk would be read by BeehiveBlockEntity.setChanged after landing.
        world.loaded=p -> p.getX()>=-16 || p.getZ()<16;
        var safe=TreeCrownDecor.landing(world.level,nest,state,Set.of(),Map.of());
        assertNotNull(safe);
        assertNotEquals(rest,safe);
        assertTrue(world.loaded.test(safe.offset(-1,0,1)));
        world.loaded=p -> true;
        assertNotEquals(rest,TreeCrownDecor.landing(world.level,nest,state,Set.of(rest.below()),Map.of()));
        assertNotEquals(rest,TreeCrownDecor.landing(world.level,nest,state,Set.of(),Map.of(rest.below(),0)));
        world.blocks.put(rest,Blocks.WATER.defaultBlockState());
        var alternate=TreeCrownDecor.landing(world.level,nest,state,Set.of(),Map.of());
        assertNotNull(alternate);
        assertNotEquals(rest,alternate);
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)
            world.blocks.put(rest.offset(x,0,z),Blocks.WATER.defaultBlockState());
        assertNull(TreeCrownDecor.landing(world.level,nest,state,Set.of(),Map.of()));
    }

    @Test void beeNestsUseNativeRarityWhereTheSameSpeciesOccurs() throws Exception {
        record Sample(String feature,TreeSpecies species,String biome) {}
        for(var s:List.of(new Sample("cherry_bees_005",TreeSpecies.CHERRY,"cherry_grove"),
                new Sample("oak_bees_0002_leaf_litter",TreeSpecies.OAK,"forest"),
                new Sample("birch_bees_002",TreeSpecies.BIRCH,"flower_forest"),
                new Sample("mangrove",TreeSpecies.MANGROVE,"mangrove_swamp"))){
            try(var in=getClass().getResourceAsStream("/data/minecraft/worldgen/feature/"+s.feature+".json")){
                assertNotNull(in,s.feature);var feature=JsonParser.parseReader(new InputStreamReader(in,StandardCharsets.UTF_8)).getAsJsonObject();
                var bees=feature.getAsJsonArray("decorators").asList().stream().map(e->e.getAsJsonObject())
                        .filter(d->d.get("type").getAsString().equals("minecraft:beehive")).findFirst().orElseThrow();
                assertEquals(bees.get("probability").getAsDouble(),TreeCrownDecor.nestChance(s.species,s.biome),1e-6);
            }
        }
        assertEquals(0,TreeCrownDecor.nestChance(TreeSpecies.PINE,"old_growth_pine_taiga"));
    }
}

