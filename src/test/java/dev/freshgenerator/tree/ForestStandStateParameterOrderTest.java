package dev.freshgenerator.tree;

import dev.freshgenerator.core.ForestStandModel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Regression lock for BUG-H13: ForestStandModel.State(siteIndex, interiority, disturbanceShield, maturity, stage, stratum)
 * distinguishes stand interiority from disturbance-reduced maturity, so disturbed deep-interior stands (high interiority,
 * low maturity) do NOT undergo false old-growth thinning. */
class ForestStandStateParameterOrderTest {
    @Test
    void highInteriorityWithSevereVolcanicDisturbanceProducesLowMaturityAndNoOldGrowthThinning() {
        var stand = ForestStandModel.evaluate(new ForestStandModel.Inputs(
                777L, 512, 92, -320, "minecraft:forest",
                0.08, 0.0, 0.25, 0.55, 140.0,
                40.0, 8.0, 0.0, 0.85,
                0.0,   // roadDisturbance
                0.95,  // volcanicDisturbance -> low disturbanceShield, low maturity
                0.90,  // macroInteriority -> high interiority
                0.0));

        assertEquals(0.90, stand.interiority(), 1e-6, "interiority must preserve macroInteriority");
        assertTrue(stand.disturbanceShield() < 0.15,
                "severe volcanic disturbance must suppress disturbanceShield: " + stand.disturbanceShield());
        assertTrue(stand.maturity() < 0.25,
                "disturbed stand must have low maturity despite high interiority: " + stand.maturity());

        // Old-growth thinning and understory enrichment must read maturity, NOT interiority!
        assertEquals(1.0, ForestStandModel.oldGrowthThinning(stand.maturity()), 1e-9,
                "disturbed stand with maturity=" + stand.maturity() + " must not be old-growth thinned");
        assertTrue(ForestStandModel.oldGrowthThinning(stand.interiority()) < 0.95,
                "control check: passing interiority=0.90 would falsely thin!");
        assertTrue(ForestStandModel.understoryEnrichment(stand.maturity()) < ForestStandModel.understoryEnrichment(0.90),
                "disturbed young stand must have lower fern/understory enrichment than mature old-growth");
    }

    @Test
    void explicitStateConstructorPreservesFieldOrder() {
        var s = new ForestStandModel.State(
                0.61, // siteIndex
                0.91, // interiority
                0.05, // disturbanceShield
                0.14, // maturity
                ForestStandModel.StandStage.INITIATION,
                ForestStandModel.CanopyStratum.CODOMINANT);
        assertEquals(0.61, s.siteIndex(), 1e-9);
        assertEquals(0.91, s.interiority(), 1e-9);
        assertEquals(0.05, s.disturbanceShield(), 1e-9);
        assertEquals(0.14, s.maturity(), 1e-9);
        assertEquals(1.0, ForestStandModel.oldGrowthThinning(s.maturity()), 1e-9);
    }
}
