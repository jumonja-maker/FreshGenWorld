package dev.freshgenerator.tree;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.tree.TreeGrowthSolver;
import dev.freshgenerator.core.tree.TreeSiteForces;
import dev.freshgenerator.core.tree.TreeSpecies;
import dev.freshgenerator.core.tree.TreeVoxelGraph;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import net.minecraft.world.level.levelgen.feature.featuresize.TwoLayersFeatureSize;
import net.minecraft.world.level.levelgen.feature.foliageplacers.FoliagePlacer;
import net.minecraft.world.level.levelgen.feature.stateproviders.BlockStateProvider;
import net.minecraft.world.level.levelgen.feature.trunkplacers.TrunkPlacer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static dev.freshgenerator.core.tree.TreeSpecies.*;

class DynamicTreeSelectionTest {
    @BeforeAll static void bootstrap(){ SharedConstants.tryDetectVersion();Bootstrap.bootStrap(); }

    private static TreeFeature nativeTree(String id) throws Exception {
        JsonObject json;
        try(var in=DynamicTreeSelectionTest.class.getResourceAsStream("/data/minecraft/worldgen/feature/"+id+".json")) {
            assertNotNull(in,id);json=JsonParser.parseString(new String(in.readAllBytes(),StandardCharsets.UTF_8)).getAsJsonObject();
        }
        var ops=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY).createSerializationContext(JsonOps.INSTANCE);
        var wood=BlockStateProvider.DIRECT_CODEC.parse(ops,json.get("trunk_provider")).getOrThrow();
        var leaves=BlockStateProvider.DIRECT_CODEC.parse(ops,json.get("foliage_provider")).getOrThrow();
        var trunk=json.getAsJsonObject("trunk_placer");
        if(id.equals("mangrove")) {
            // The plain bootstrap has no reloadable tags. This field controls obstruction
            // passage, not the actual log/leaf providers or the native class under test.
            var passage=new com.google.gson.JsonArray();passage.add("minecraft:mangrove_leaves");
            trunk.add("can_grow_through",passage);
        }
        return new TreeFeature(Holder.direct(wood),TrunkPlacer.CODEC.parse(ops,trunk).getOrThrow(),
                Holder.direct(leaves),FoliagePlacer.CODEC.parse(ops,json.get("foliage_placer")).getOrThrow(),
                Optional.empty(),new TwoLayersFeatureSize(1,0,1),List.of(),false,BlockStateProvider.holderOf(Blocks.DIRT));
    }
    @Test void vanillaTrunkAndLeavesIdentifyEveryLivingSpeciesAndTheWeightedAzaleaPalette() throws Exception {
        String[] ids={"oak","dark_oak","birch","yellow_poplar","orange_poplar","red_poplar","spruce","pine",
                "mega_spruce","jungle_tree","jungle_bush","acacia","cherry","mangrove","pale_oak","azalea_tree"};
        TreeSpecies[] species={OAK,DARK_OAK,BIRCH,POPLAR,POPLAR,POPLAR,SPRUCE,PINE,SPRUCE,JUNGLE,JUNGLE,ACACIA,
                CHERRY,MANGROVE,PALE_OAK,AZALEA};
        for(int i=0;i<ids.length;i++)assertSame(species[i],DynamicTreeWorldgen.identify(nativeTree(ids[i]),"minecraft:forest"),ids[i]);
        assertSame(PINE,DynamicTreeWorldgen.identify(nativeTree("mega_pine"),"minecraft:old_growth_pine_taiga"));
        var nativeOak=nativeTree("oak");
        var unknown=new TreeFeature(BlockStateProvider.holderOf(Blocks.BAMBOO_BLOCK),nativeOak.trunkPlacer(),
                nativeOak.foliageProvider(),nativeOak.foliagePlacer(),Optional.empty(),
                new TwoLayersFeatureSize(1,0,1),List.of(),false,BlockStateProvider.holderOf(Blocks.DIRT));
        assertNull(DynamicTreeWorldgen.identify(unknown,"minecraft:forest"));
    }

    @Test void paleHeartsHaveMatureBearingWoodWithoutHeartwoodInJuvenileShoots() {
        int matureEligible=0,canopyTrees=0,selected=0,selectedEligible=0,juvenile=0;
        for(long n=0;n<192;n++) {
            var site=TreeSiteForces.of(new TreeSiteForces.Site(n,42,105,-21,"minecraft:pale_garden",
                    0,0,0,.2,.55,100,200,4,0,.60,.1,0,0,0,0,.70));
            boolean understory=site.stand().stratum()==dev.freshgenerator.core.ForestStandModel.CanopyStratum.UNDERSTORY;
            var solver=new TreeGrowthSolver(PALE_OAK,site,n);
            if(eligible(solver.growTo(10)))juvenile++;
            boolean fit=eligible(solver.growTo(30));
            if(!understory) {
                canopyTrees++;
                if(fit)matureEligible++;
                if((GradientNoise.mix(n^0x5A2FL)>>>11)*0x1.0p-53<.10) {selected++;if(fit)selectedEligible++;}
            }
        }
        assertEquals(0,juvenile);
        assertTrue(canopyTrees>=150 && matureEligible>=canopyTrees*.95,
                "eligible mature canopy pale oaks: "+matureEligible+"/"+canopyTrees);
        assertTrue(selected>=10 && selectedEligible>=selected*.9,"reserved hearts with real support");
    }
    private static boolean eligible(TreeVoxelGraph g) {
        for(int i=0;i<g.size();i++)if(g.y(i)>=2 && g.kind(i)==TreeVoxelGraph.Kind.TRUNK
                && g.radius(i)>=6 && g.connections(i)==3)return true;
        return false;
    }
}
