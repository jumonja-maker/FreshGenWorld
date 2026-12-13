package dev.freshgenerator.tree;

import com.google.gson.JsonParser;
import dev.freshgenerator.core.tree.TreeSpecies;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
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
