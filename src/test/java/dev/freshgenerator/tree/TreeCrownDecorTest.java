package dev.freshgenerator.tree;

import com.google.gson.JsonParser;
import dev.freshgenerator.core.ForestStandModel;
import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.tree.TreeGrowthSolver;
import dev.freshgenerator.core.tree.TreeSiteForces;
import dev.freshgenerator.core.tree.TreeSpecies;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.world.level.block.BeehiveBlock;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.CreakingHeartBlock;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
    @BeforeAll static void bootstrap(){SharedConstants.tryDetectVersion();Bootstrap.bootStrap();TreeTestFixture.initBlocks();}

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

    @Test void paleGardenOaksReliablySeatNaturalCreakingHeartsAcrossStatures() {
        var origin = new BlockPos(0, 65, 0);
        var stand = new ForestStandModel.State(.82, .88, 1.0, .86,
                ForestStandModel.StandStage.OLD_GROWTH, ForestStandModel.CanopyStratum.CODOMINANT);
        int eligibleRolls = 0, placedHearts = 0;
        for (long s = 1; s <= 400 && eligibleRolls < 16; s++) {
            double roll = (GradientNoise.mix(s ^ 0x5A2FL) >>> 11) * 0x1.0p-53;
            if (roll >= 0.10) continue;
            eligibleRolls++;
            var world = new TreeTestFixture.MiniWorld(64);
            var site = TreeSiteForces.of(new TreeSiteForces.Site(s, 0, 65, 0, "minecraft:pale_garden",
                    0, 0, 0, .25, .60, 60, 20, 12, .1, .35, .10, 0, 0, 0, 0, .65, stand));
            var guard = LocalTreeBuffer.Protection.ALLOW_ALL;
            var buffer = new LocalTreeBuffer(world.level, origin, TreeSpecies.PALE_OAK, site, guard, false, Set.of(), Set.of());
            var graph = new TreeGrowthSolver(TreeSpecies.PALE_OAK, site, s, buffer).growToStage(15);
            assertTrue(buffer.stage(graph, 15, false) && buffer.flush());
            TreeCrownDecor.decorate(world.level, origin, TreeSpecies.PALE_OAK, site, graph, s, guard);

            BlockPos heartPos = null;
            for (var e : world.blocks.entrySet()) {
                if (e.getValue().is(Blocks.CREAKING_HEART)) {
                    heartPos = e.getKey();
                    break;
                }
            }
            if (heartPos != null) {
                placedHearts++;
                var hs = world.get(heartPos);
                assertTrue(hs.getValue(CreakingHeartBlock.NATURAL));
                assertEquals(8, DynamicBranchBlock.radius(world.get(heartPos.above())));
                assertEquals(8, DynamicBranchBlock.radius(world.get(heartPos.below())));
                assertTrue(CreakingHeartBlock.hasRequiredLogs(hs, world.level, heartPos));
            }
        }
        assertEquals(16, eligibleRolls);
        assertTrue(placedHearts >= 13, "Expected >=13/16 rolled pale_garden oaks to host a valid Creaking Heart, got " + placedHearts);
    }

    @Test void matureJungleTreesFormSturdyCocoaBolesAndGiantTreesStayWithinFellerBudget() {
        var origin = new BlockPos(0, 65, 0);
        var stand = new ForestStandModel.State(.88, .92, 1.0, .90,
                ForestStandModel.StandStage.OLD_GROWTH, ForestStandModel.CanopyStratum.EMERGENT);
        int treesWithCocoa = 0, totalCocoa = 0, maxGiantHeight = 0;
        for (long s = 10; s < 34; s++) {
            var world = new TreeTestFixture.MiniWorld(64);
            var site = TreeSiteForces.of(new TreeSiteForces.Site(s, 0, 65, 0, "minecraft:jungle",
                    0, 0, 0, .85, .88, 90, 12, 10, .2, .38, .12, 0, 0, 0, 0, .82, stand));
            var guard = LocalTreeBuffer.Protection.ALLOW_ALL;
            var buffer = new LocalTreeBuffer(world.level, origin, TreeSpecies.JUNGLE, site, guard, false, Set.of(), Set.of());
            var skel = new TreeGrowthSolver(TreeSpecies.JUNGLE, site, s, buffer).growSkeletonTo(TreeGrowthSolver.MAX_AGE);
            assertEquals(0, skel.leafCount(), "growSkeletonTo must skip foliage generation");
            var graph = new TreeGrowthSolver(TreeSpecies.JUNGLE, site, s, buffer).growToStage(15);
            assertEquals(skel.size(), graph.size(), "growSkeletonTo must match full growTo wood skeleton size");
            assertTrue(buffer.stage(graph, 15, false) && buffer.flush());
            TreeCrownDecor.decorate(world.level, origin, TreeSpecies.JUNGLE, site, graph, s, guard);

            int h = 0;
            for (int i = 0; i < graph.size(); i++) h = Math.max(h, graph.y(i) + 1);
            maxGiantHeight = Math.max(maxGiantHeight, h);

            // TreeFeller.ownedWood must discover 100% of wood nodes even on 35m+ emergent giants
            var owned = TreeFeller.ownedWood(world.level, origin.below());
            assertEquals(graph.size(), owned.size(), "TreeFeller.ownedWood truncated a giant jungle tree at seed " + s);

            int podsHere = 0;
            for (var e : world.blocks.entrySet()) {
                if (e.getValue().is(Blocks.COCOA)) {
                    podsHere++;
                    Direction towardTrunk = e.getValue().getValue(CocoaBlock.FACING);
                    BlockPos host = e.getKey().relative(towardTrunk);
                    assertTrue(world.get(host).isFaceSturdy(world.level, host, towardTrunk.getOpposite()),
                            "Cocoa pod placed against non-sturdy face at " + e.getKey());
                    assertTrue(e.getValue().canSurvive(world.level, e.getKey()));
                }
            }
            if (podsHere > 0) treesWithCocoa++;
            totalCocoa += podsHere;
        }
        assertTrue(maxGiantHeight >= 32, "Expected emergent jungle giants >= 32 m, got " + maxGiantHeight);
        assertTrue(treesWithCocoa >= 14 && totalCocoa >= 24,
                "Expected reliable flush cocoa pods on mature jungle boles, got trees=" + treesWithCocoa + " pods=" + totalCocoa);
    }

    @Test void replacingLeafAbovePaleHangingMossClearsOrphanedMossChain() {
        var world = new TreeTestFixture.MiniWorld(64);
        var origin = new BlockPos(0, 65, 0);
        var stand = new ForestStandModel.State(.80, .85, 1.0, .85,
                ForestStandModel.StandStage.OLD_GROWTH, ForestStandModel.CanopyStratum.CODOMINANT);
        var site = TreeSiteForces.of(new TreeSiteForces.Site(77L, 0, 65, 0, "minecraft:pale_garden",
                0, 0, 0, .25, .60, 60, 20, 12, .1, .35, .10, 0, 0, 0, 0, .65, stand));
        var guard = LocalTreeBuffer.Protection.ALLOW_ALL;
        var graph = new TreeGrowthSolver(TreeSpecies.PALE_OAK, site, 77L).growToStage(15);
        // Find a horizontal thin branch node (radius <= 3) with no own wood directly below it, and pre-populate a leaf + moss beard
        BlockPos target = null;
        for (int i = 1; i < graph.size(); i++) {
            int gx = graph.x(i), gy = graph.y(i), gz = graph.z(i);
            if (graph.radius(i) <= 3 && gy >= 6
                    && graph.indexAt(gx, gy - 1, gz) < 0 && graph.indexAt(gx, gy - 2, gz) < 0) {
                target = origin.offset(gx, gy, gz);
                break;
            }
        }
        assertNotNull(target);
        world.blocks.put(target, Blocks.PALE_OAK_LEAVES.defaultBlockState());
        world.blocks.put(target.below(1), Blocks.PALE_HANGING_MOSS.defaultBlockState().setValue(net.minecraft.world.level.block.HangingMossBlock.TIP, false));
        world.blocks.put(target.below(2), Blocks.PALE_HANGING_MOSS.defaultBlockState().setValue(net.minecraft.world.level.block.HangingMossBlock.TIP, true));

        var buffer = new LocalTreeBuffer(world.level, origin, TreeSpecies.PALE_OAK, site, guard, false, Set.of(), Set.of(target));
        assertTrue(buffer.stage(graph, 15, false) && buffer.flush());

        for (var e : world.blocks.entrySet()) {
            if (e.getValue().is(Blocks.PALE_HANGING_MOSS)) {
                assertTrue(e.getValue().canSurvive(world.level, e.getKey()),
                        "Orphaned pale_hanging_moss remained at " + e.getKey() + " below " + world.get(e.getKey().above()));
            }
        }
    }
}

