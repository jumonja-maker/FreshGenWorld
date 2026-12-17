package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.GradientNoise;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.*;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static net.minecraft.world.level.block.Blocks.*;
import static org.junit.jupiter.api.Assertions.*;

class HabitatDecorTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @Test void groundScatterUsesTheRightPropertiesForEachBlock() {
        for (var dir : Direction.Plane.HORIZONTAL) for (int n=1; n<=4; n++) {
            var leaves = HabitatDecor.scatter(LEAF_LITTER,n,dir);
            var flowers = HabitatDecor.scatter(WILDFLOWERS,n,dir);
            assertEquals(n,leaves.getValue(SegmentableBlock.AMOUNT));
            assertEquals(n,flowers.getValue(FlowerBedBlock.AMOUNT));
            assertEquals(dir,leaves.getValue(LeafLitterBlock.FACING));
            assertEquals(dir,flowers.getValue(FlowerBedBlock.FACING));
        }
    }

    @Test void poolsKeepTwoColumnsOfClearanceInEveryChunk() {
        int n = 0;
        for (int x=-1;x<=16;x++) for (int z=-1;z<=16;z++) {
            if (!HabitatDecor.poolInterior(x,z)) continue;
            n++;
            for (var d : Direction.Plane.HORIZONTAL) {
                assertTrue(x+d.getStepX()>=1 && x+d.getStepX()<=14);
                assertTrue(z+d.getStepZ()>=1 && z+d.getStepZ()<=14);
            }
        }
        assertEquals(144,n);
    }

    @Test void poolSidesAndBedMustBeNaturalNonFallingSolids() {
        for (Block b : new Block[]{AIR,WATER,LAVA,ROOTED_DIRT,SAND,GRAVEL,RED_SAND,DIRT_PATH,OAK_LOG,OAK_LEAVES,
                STONE_SLAB,OAK_PLANKS,SHORT_GRASS,BAMBOO,MOSS_CARPET,SNOW})
            assertFalse(HabitatDecor.bank(b.defaultBlockState()),b::toString);
        for (Block b : new Block[]{MUD,CLAY,GRASS_BLOCK,TUFF,STONE,MOSS_BLOCK,PALE_MOSS_BLOCK,CALCITE})
            assertTrue(HabitatDecor.bank(b.defaultBlockState()),b::toString);
    }

    @Test void slabClearanceNeverExtendsIntoAnotherChunk() {
        for (int x = -17; x <= 17; x++) for (int z = -17; z <= 17; z++) {
            boolean same = (x-1 >> 4) == (x+1 >> 4) && (z-1 >> 4) == (z+1 >> 4);
            assertEquals(same, HabitatDecor.slabInterior(x & 15,z & 15));
        }
    }

    @Test void cementOnlyLooseSedimentAndNeverAddGravity() {
        assertSame(SANDSTONE, HabitatDecor.cement(SAND));
        assertSame(RED_SANDSTONE, HabitatDecor.cement(RED_SAND));
        assertSame(STONE, HabitatDecor.cement(GRAVEL));
        for (Block b : new Block[]{AIR, WATER, LAVA, ROOTED_DIRT, CALCITE, CLAY, TUFF, OAK_PLANKS, STONE, SANDSTONE})
            assertNull(HabitatDecor.cement(b));
    }

    @Test void onlyCustomLandReceivesTheNewGroundPass() {
        for (var key : new String[]{"arid_highlands","cold_steppe","dry_woodland","fen","mire","monsoon_forest",
                "semi_desert","alpine_heath","tundra","paramo","volcanic_field","salt_flat"}) {
            assertTrue(HabitatDecor.handles("freshgenerator:"+key));
            assertFalse(HabitatDecor.handles("other:"+key));
        }
        for (var key : new String[]{"minecraft:swamp","minecraft:river","minecraft:plains","freshgenerator:ice_caves",
                "freshgenerator:cloud_forest","freshgenerator:lava_tubes","freshgenerator:magma_caves"})
            assertFalse(HabitatDecor.handles(key));
    }

    @Test void windProducesBandsRatherThanIsotropicNoise() {
        double along=0,across=0;
        for (long seed : new long[]{42,8675309,-7612}) {
            GradientNoise n = new GradientNoise(seed);
            for (int x=-175;x<175;x++) for (int z=-119;z<119;z++) {
                double center = HabitatDecor.wind(n,x,z);
                along += Math.abs(center-HabitatDecor.wind(n,x+3,z+1));
                across += Math.abs(center-HabitatDecor.wind(n,x-1,z+3));
            }
        }
        assertTrue(across > 1.8*along);
    }

    @Test void patchesStaySparseButReactToShelter() {
        GradientNoise n = new GradientNoise(42);
        int open=0,lee=0,steppe=0;
        for(int x=-128;x<128;x++) for(int z=-128;z<128;z++) {
            double u=GradientNoise.unit(73,x,z);
            double patch=HabitatDecor.wind(n,x,z);
            double local=n.fractal(x+188,z-599,6,2);
            if(u < .104*HabitatDecor.stand(patch,local,-.12)) open++;
            if(u < .104*HabitatDecor.stand(patch,local,.16)) lee++;
            if(u < .104*HabitatDecor.stand(patch,local,.04)) steppe++;
        }
        assertTrue(open < steppe && steppe < lee && lee > 2*open);
        assertTrue(steppe > 65536*.075 && steppe < 65536*.14);
    }

    @Test void evenTheHottestFieldHasSeparateMineralPatches() {
        for (long seed : new long[]{42,-91,672036877554023617L}) {
            for (int i=-6; i<6; i++) for (int j=-6; j<6; j++) {
                int core=0, tips=0, minerals=0;
                for (int x=0; x<24; x++) for (int z=0; z<24; z++) {
                    int slot=HabitatDecor.ventSlot(seed,i*24+x,j*24+z);
                    if (slot==0) continue;
                    assertTrue(x>0 && x<23 && z>0 && z<23);
                    if (slot==HabitatDecor.VENT_CORE) core++;
                    if (slot==HabitatDecor.VENT_TIP) tips++;
                    if (slot!=HabitatDecor.VENT_RIM) minerals++;
                }
                assertEquals(1,core);
                assertTrue(tips>=1 && tips<=3);
                assertTrue(minerals>=5 && minerals<=13);
            }
        }
    }

    @Test void mayActNeverDropsVolcanicVentSlotsOrActiveColumns() {
        var dryCol = new dev.freshgenerator.core.hydro.HydroField.Column();
        dryCol.wetDistance = 30.0;
        var bankCol = new dev.freshgenerator.core.hydro.HydroField.Column();
        bankCol.wetDistance = 2.0;
        int ventChecked = 0, steppeDry = 0, steppeBank = 0;
        for (int x = -96; x < 96; x++) for (int z = -96; z < 96; z++) {
            if (HabitatDecor.ventSlot(42L, x, z) != 0) {
                assertTrue(HabitatDecor.mayAct("freshgenerator:volcanic_field", 42L, x, z, dryCol),
                        "ventSlot cell must never be dropped by mayAct");
                ventChecked++;
            }
            if (HabitatDecor.mayAct("freshgenerator:cold_steppe", 42L, x, z, dryCol)) steppeDry++;
            if (HabitatDecor.mayAct("freshgenerator:cold_steppe", 42L, x, z, bankCol)) steppeBank++;
        }
        assertTrue(ventChecked > 400);
        // Dry cold_steppe skips > 80% of columns before scanning ground, while banks preserve <= 0.36.
        assertTrue(steppeDry < 192 * 192 * 0.20, "dry steppe active share too high: " + steppeDry);
        assertTrue(steppeBank > steppeDry * 1.7, "bank steppe must stay richer than dry steppe");
    }
}
