package dev.freshgenerator.core;

import java.util.EnumSet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ForestStandModelTest {
    @Test void convexityKeepsTheTreeScaleOnRidgesAndInHollows() {
        assertEquals(0.0, ForestStandModel.convexityFromBlocks(0.0));
        for (int sign : new int[]{-1, 1}) {
            assertEquals(sign * .15, ForestStandModel.convexityFromBlocks(sign * .825), 1e-12);
            assertEquals(sign * 1.0, ForestStandModel.convexityFromBlocks(sign * 5.5));
            assertEquals(sign * 2.0, ForestStandModel.convexityFromBlocks(sign * 11.0));
            assertEquals(sign * 2.0, ForestStandModel.convexityFromBlocks(sign * 48.0));
        }
    }

    @Test void shallowKarstHollowAtTheSteppeEdgeMatchesTheTreeSite() {
        // Seed 42. A depression of less than one block used to get nearly the full hollow bonus.
        var site = new ForestStandModel.Inputs(42L, 5868, 106, -1624, "freshgenerator:cold_steppe",
                .15857003994124047, ForestStandModel.convexityFromBlocks(-.9575233459472656),
                -.2271854430437088, -.26403748989105225, 78, 31, 6, 0,
                1, .23805020474230493, 0, .07460937567520887, 0);
        var stand = ForestStandModel.evaluate(site);
        assertEquals(.4173633509548767, stand.siteIndex(), 1e-6);
        assertEquals(.06772456941846117, stand.maturity(), 1e-6);
    }

    private static ForestStandModel.Inputs base(int x, int z) {
        return new ForestStandModel.Inputs(42L, x, 84, z, "minecraft:forest",
                0.08, -0.25, 0.25, 0.40, 120.0, 18.0, 4.0, 0.2,
                0.85, 0.0, 0.0, 0.96, 0.0);
    }

    @Test void onlyDeepShelteredProductiveMassifsReachOldGrowthWhileEdgesRoadsAndCratersStayYoung() {
        int oldCount = 0;
        var strata = EnumSet.noneOf(ForestStandModel.CanopyStratum.class);
        for (int x = -240; x <= 240; x += 24) {
            for (int z = -240; z <= 240; z += 24) {
                var core = ForestStandModel.evaluate(base(x, z));
                if (core.oldGrowth()) oldCount++;
                strata.add(core.stratum());

                var smallGrove = ForestStandModel.evaluate(new ForestStandModel.Inputs(
                        42L, x, 84, z, "minecraft:forest", 0.08, -0.25, 0.25, 0.40, 120.0, 18.0, 4.0, 0.2,
                        0.85, 0.0, 0.0, 0.18, 0.0));
                assertFalse(smallGrove.oldGrowth(), "small grove must never fake old growth");
                assertTrue(smallGrove.maturity() < core.maturity());

                var roadside = ForestStandModel.evaluate(new ForestStandModel.Inputs(
                        42L, x, 84, z, "minecraft:forest", 0.08, -0.25, 0.25, 0.40, 120.0, 18.0, 4.0, 0.2,
                        0.85, 0.0, 0.0, 0.96, 0.90));
                assertFalse(roadside.oldGrowth(), "roadside clearing must suppress old growth");

                var craterRing = ForestStandModel.evaluate(new ForestStandModel.Inputs(
                        42L, x, 84, z, "minecraft:forest", 0.08, -0.25, 0.25, 0.40, 120.0, 18.0, 4.0, 0.2,
                        0.85, 0.0, 0.85, 0.96, 0.0));
                assertEquals(ForestStandModel.StandStage.INITIATION, craterRing.stage(),
                        "fresh crater/volcano disturbance ring must reset stand to pioneer initiation");
            }
        }
        assertTrue(oldCount >= 25 && oldCount <= 220,
                "sheltered cratonic interior should host rare but real old-growth cores: " + oldCount);
        assertEquals(EnumSet.allOf(ForestStandModel.CanopyStratum.class), strata,
                "old-growth forest must stratify across all four canopy strata");
    }

    @Test void cratonKarstAndHydrologyDriveConsistentDirectionalResponses() {
        var lowCraton = ForestStandModel.evaluate(new ForestStandModel.Inputs(
                101L, 32, 82, 48, "minecraft:forest", 0.10, 0.0, 0.2, 0.3, 120, 40, 12, 0, 0.0, 0.0, 0.0, 0.85, 0.0));
        var highCraton = ForestStandModel.evaluate(new ForestStandModel.Inputs(
                101L, 32, 82, 48, "minecraft:forest", 0.10, 0.0, 0.2, 0.3, 120, 40, 12, 0, 1.0, 0.0, 0.0, 0.85, 0.0));
        assertTrue(highCraton.disturbanceShield() > lowCraton.disturbanceShield());
        assertTrue(highCraton.maturity() > lowCraton.maturity());

        var karstRidge = ForestStandModel.evaluate(new ForestStandModel.Inputs(
                101L, 32, 110, 48, "minecraft:forest", 0.15, 0.85, 0.2, -0.1, 120, 60, 20, 0, 0.5, 1.0, 0.0, 0.75, 0.0));
        var plainRidge = ForestStandModel.evaluate(new ForestStandModel.Inputs(
                101L, 32, 110, 48, "minecraft:forest", 0.15, 0.85, 0.2, -0.1, 120, 60, 20, 0, 0.5, 0.0, 0.0, 0.75, 0.0));
        assertTrue(karstRidge.siteIndex() < plainRidge.siteIndex(), "karst ridge should drain drier than non-karst ridge");

        var karstHollow = ForestStandModel.evaluate(new ForestStandModel.Inputs(
                101L, 32, 90, 48, "minecraft:forest", 0.10, -0.80, 0.2, -0.1, 120, 60, 20, 0, 0.5, 1.0, 0.0, 0.75, 0.0));
        var plainHollow = ForestStandModel.evaluate(new ForestStandModel.Inputs(
                101L, 32, 90, 48, "minecraft:forest", 0.10, -0.80, 0.2, -0.1, 120, 60, 20, 0, 0.5, 0.0, 0.0, 0.75, 0.0));
        assertTrue(karstHollow.siteIndex() > plainHollow.siteIndex(), "karst sinkhole bottom should hold more moisture");

        var terrace = ForestStandModel.evaluate(new ForestStandModel.Inputs(
                101L, 32, 74, 48, "minecraft:forest", 0.05, -0.1, 0.2, 0.0, 120, 12, 3.5, 0, 0.5, 0.0, 0.0, 0.75, 0.0));
        var floodBar = ForestStandModel.evaluate(new ForestStandModel.Inputs(
                101L, 32, 71, 48, "minecraft:forest", 0.05, -0.1, 0.2, 0.0, 120, 2, 0.8, 0, 0.5, 0.0, 0.0, 0.75, 0.0));
        var mire = ForestStandModel.evaluate(new ForestStandModel.Inputs(
                101L, 32, 71, 48, "freshgenerator:mire", 0.02, 0.0, 0.0, 0.6, 120, 8, 1.0, 0, 0.5, 0.0, 0.0, 0.75, 0.0));
        assertTrue(terrace.disturbanceShield() > floodBar.disturbanceShield(), "alluvial terrace beats flood-scoured bar");
        assertTrue(terrace.siteIndex() > mire.siteIndex() + 0.15, "alluvial terrace beats hypoxic mire");
    }
}
