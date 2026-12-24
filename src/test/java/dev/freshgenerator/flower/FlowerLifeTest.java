package dev.freshgenerator.flower;

import com.mojang.serialization.JsonOps;
import dev.freshgenerator.core.tree.FreshWorldConfig;
import dev.freshgenerator.core.tree.FreshWorldConfig.DecorCategory;
import dev.freshgenerator.flower.FlowerLife.Root;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.FlowerBedBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FlowerLifeTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @Test void worldSwitchPausesBothSitesWithoutChangingTheBiomeDecorMask() {
        var defaults = FreshWorldConfig.INTENDED;
        var off = defaults.toBuilder().flowersEnabled(false).build();
        for (String id : List.of("minecraft:river", "minecraft:plains", "freshgenerator:mire")) {
            for (boolean bank : List.of(false, true)) {
                assertTrue(FlowerLife.enabled(defaults, id, bank));
                assertFalse(FlowerLife.enabled(off, id, bank));
            }
            for (var category : DecorCategory.values())
                assertEquals(defaults.isDecorEnabled(id, category), off.isDecorEnabled(id, category));
            var dryOnly = off.toBuilder().setDecorCategoryEnabled(id, DecorCategory.HYDRO_DECOR, false)
                    .flowersEnabled(true).build();
            assertFalse(FlowerLife.enabled(dryOnly, id, true));
            assertTrue(FlowerLife.enabled(dryOnly, id, false));
            var bare = defaults.toBuilder().setDecorCategoryEnabled(id, DecorCategory.GROUND_FLORA, false).build();
            assertFalse(FlowerLife.enabled(bare, id, false));
            assertFalse(FlowerLife.enabled(bare, id, true));
        }
    }

    @Test void disablingBetweenFeaturesAndSpawnDiscardsOnlyUnplantedProposals() {
        var proposal = new Root(2, "poppy", 2, -2, .36f, false, true);
        var waiting = new Root(3, "blue_orchid", 1, -1, .84f, true, true);
        var grown = new Root(5, "pink_petals", 3, 87324L, .61f, false, false, 1);
        var planted = List.of(waiting, grown);
        assertSame(planted, FlowerLife.plantedOnly(planted));
        assertEquals(planted, FlowerLife.plantedOnly(List.of(waiting, proposal, grown)));
        assertTrue(FlowerLife.plantedOnly(List.of(proposal)).isEmpty());
    }

    @Test void savesIdentityAndAgeAndRejectsBadStage() {
        var root = new Root(-358, "blue_orchid", 1, 87324L, .84f, true, true);
        var encoded = Root.CODEC.encodeStart(JsonOps.INSTANCE, root).getOrThrow();
        assertEquals(root, Root.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow());
        encoded.getAsJsonObject().addProperty("stage", 4);
        assertTrue(Root.CODEC.parse(JsonOps.INSTANCE, encoded).error().isPresent());
    }

    @Test void oldSavesKeepSpentSeedsAndGenerationsSurviveReload() {
        var old = new Root(-358, "blue_orchid", 1, 87324L, .84f, true, false);
        var encoded = Root.CODEC.encodeStart(JsonOps.INSTANCE, old).getOrThrow().getAsJsonObject();
        encoded.remove("generation");
        assertEquals(old, Root.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow());
        var child = new Root(42, "pink_petals", 0, 13000, .52f, false, true, 1);
        assertEquals(child, Root.CODEC.parse(JsonOps.INSTANCE,
                Root.CODEC.encodeStart(JsonOps.INSTANCE, child).getOrThrow()).getOrThrow());
        encoded.addProperty("generation", 3);
        assertTrue(Root.CODEC.parse(JsonOps.INSTANCE, encoded).error().isPresent());
    }

    @Test void retirementCannotReseedPickedFlowers() {
        var first = new Root(2, "poppy", 2, 5758, .36f, false, true);
        var second = new Root(9, "peony", 1, 8752, .55f, false, false);
        var pair = List.of(first, second);
        assertSame(pair, FlowerLife.retire(pair, 5));
        assertEquals(List.of(first.noSeed()), FlowerLife.retire(pair, 9));
        assertTrue(FlowerLife.retire(FlowerLife.retire(pair, 2), 9).isEmpty());
        assertTrue(first.seed());
    }

    @Test void sideLightAndTallCrownsControlWoodlandFlowers() {
        var daisy = FlowerKind.OXEYE_DAISY;
        var close = FlowerLife.canopyLight(6, 32);
        var gap = FlowerLife.canopyLight(4, 17);
        var edge = FlowerLife.canopyLight(4, 3);
        assertTrue(close < gap && gap < edge);
        assertNull(FlowerLife.underCanopy(daisy, .60f, close));
        assertNull(FlowerLife.underCanopy(daisy, .24f, gap));
        assertEquals(FlowerKind.LILY_OF_THE_VALLEY, FlowerLife.underCanopy(daisy, .60f, gap));
        assertEquals(daisy, FlowerLife.underCanopy(daisy, .60f, edge));
        assertEquals(1f, FlowerLife.canopyLight(0, 0));
        assertNull(FlowerLife.underCanopy(daisy, .60f, FlowerLife.lightAtRoot(0, 1)));
        assertNull(FlowerLife.underCanopy(daisy, .60f, FlowerLife.lightAtRoot(3, 1)));
        assertEquals(FlowerKind.LILY_OF_THE_VALLEY,
                FlowerLife.underCanopy(daisy, .60f, FlowerLife.lightAtRoot(7, close)));
        assertEquals(daisy, FlowerLife.underCanopy(daisy, .60f, FlowerLife.lightAtRoot(15, edge)));
    }

    @Test void seasonalHostsCanMixWithSmallFlowersAndSetTheLimit() {
        int hosts = 0;
        for (var k : FlowerKind.values()) {
            assertEquals(k.maxCount, k.stems(1, 1));
            boolean mixes = false;
            if (k.attached()) continue;
            assertEquals(1, k.stems(0, 1));
            assertEquals(1, k.stems(1, 0));
            for (float water : new float[]{.18f, .52f, .92f}) {
                for (float sky : new float[]{0f, .4f, .7f, 1f}) {
                    var side = k.companion(water, sky, .4f);
                    if (side == null) continue;
                    mixes = true;
                    assertTrue(k.seasonal() && side.ordinary() && side != k);
                    assertTrue(sky >= .24f && side.suitability(water, sky) >= .53f);
                }
            }
            assertEquals(k.seasonal(), mixes, k.key());
            if (mixes) hosts++;
        }
        assertEquals(18, hosts);
    }

    @Test void carpetsKeepTheirNativeOrientationAndCountWithoutAnUpperHalf() {
        for (var kind : List.of(FlowerKind.WILDFLOWERS, FlowerKind.PINK_PETALS)) {
            assertEquals(kind, FlowerLife.underCanopy(kind, kind.moisture, .51f));
            assertNull(FlowerLife.underCanopy(kind, kind.moisture, .1f));
            int seen = 0;
            for (int i = 0; i < 512; i++) {
                var p = new BlockPos(-90 + i, 70, 5);
                var state = FlowerLife.plantState(kind, p, 1, false);
                assertSame(state, FlowerLife.plantState(kind, p, 1, false));
                assertTrue(FlowerLife.intact(kind, state, Blocks.AIR.defaultBlockState()));
                assertEquals(1, FlowerLife.plantState(kind, p, 1, true).getValue(FlowerBedBlock.AMOUNT).intValue());
                assertEquals(1, FlowerLife.plantState(kind, p, .25f, false).getValue(FlowerBedBlock.AMOUNT).intValue());
                seen |= 1 << (4 * state.getValue(FlowerBedBlock.FACING).get2DDataValue()
                        + state.getValue(FlowerBedBlock.AMOUNT) - 1);
            }
            assertEquals(0xffff, seen);
        }
    }

    @Test void tallFlowersNeedBothHalvesInTheCorrectOrder() {
        for (var kind : List.of(FlowerKind.PEONY, FlowerKind.SUNFLOWER, FlowerKind.ROSE_BUSH, FlowerKind.LILAC)) {
            var lower = FlowerLife.plantState(kind, BlockPos.ZERO, 1, true);
            var upper = lower.setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER);
            assertTrue(FlowerLife.intact(kind, lower, upper));
            assertFalse(FlowerLife.intact(kind, upper, lower));
            assertFalse(FlowerLife.intact(kind, lower, lower));
            assertFalse(FlowerLife.intact(kind, lower, Blocks.AIR.defaultBlockState()));
        }
    }

    @Test void neighbourDecorationAlwaysWinsAtEitherPlantHeight() {
        var air = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        var soil = net.minecraft.world.level.block.Blocks.GRASS_BLOCK.defaultBlockState();
        assertTrue(FlowerLife.vacant(air, air, soil));
        assertFalse(FlowerLife.vacant(air, air, air));
        for (var block : List.of(net.minecraft.world.level.block.Blocks.SHORT_GRASS,
                net.minecraft.world.level.block.Blocks.TALL_GRASS, net.minecraft.world.level.block.Blocks.WATER,
                net.minecraft.world.level.block.Blocks.DANDELION, net.minecraft.world.level.block.Blocks.LILY_OF_THE_VALLEY)) {
            assertFalse(FlowerLife.vacant(block.defaultBlockState(), air, soil));
            assertFalse(FlowerLife.vacant(air, block.defaultBlockState(), soil));
        }
    }

    @Test void openFlowersPredominateAndSuboptimalSitesTakeLonger() {
        var counts = new int[4];
        for (int i = 0; i < 100; i++) counts[FlowerLife.initial((i + .5) / 100)]++;
        assertArrayEquals(new int[]{9, 16, 66, 9}, counts);
        for (int s = 0; s < 4; s++) {
            assertEquals(s == 2 ? 72_000 : 24_000, FlowerLife.duration(s, 1));
            assertTrue(FlowerLife.duration(s, .3f) > FlowerLife.duration(s, .9f));
            for (var kind : FlowerKind.values()) if (kind.seasonal()) {
                assertTrue(FlowerLife.duration(kind, s, 0) < 200_000);
                assertTrue(FlowerLife.duration(kind, s, .3f) > FlowerLife.duration(kind, s, .9f));
            }
        }
        assertTrue(FlowerLife.duration(FlowerKind.SUNFLOWER, 1, 1) > FlowerLife.duration(FlowerKind.DANDELION, 1, 1));
        assertTrue(FlowerLife.duration(FlowerKind.RED_TULIP, 2, 1) < FlowerLife.duration(FlowerKind.POPPY, 2, 1));
    }
}
