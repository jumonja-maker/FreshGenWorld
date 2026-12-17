package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.hydro.CloudMoisture;
import dev.freshgenerator.core.tree.TreeSiteForces;
import dev.freshgenerator.core.tree.TreeSpecies;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CloudForestSoilTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    @Test void profileFollowsReliefAndAltitudeWithoutCreatingHydraulicShortcuts() {
        var noise = new GradientNoise(7908995125801171358L);
        int low = 0, high = 0, wet = 0, drier = 0, lenses = 0;
        for (int x = -91; x <= 91; x += 3) for (int z = -99; z < 100; z += 5) {
            var foot = CloudForestSoil.profile(noise, x, 115, z, .2, 0, .25, 0);
            var top = CloudForestSoil.profile(noise, x, 191, z, .2, 0, .25, 0);
            var gully = CloudForestSoil.profile(noise, x, 151, z, .2, .6, .35, .55);
            var steep = CloudForestSoil.profile(noise, x, 151, z, 1.1, -.6, .35, 0);
            assertEquals(foot, CloudForestSoil.profile(noise, x, 115, z, .2, 0, .25, 0));
            assertTrue(gully.soil() > steep.soil());
            low += foot.humus();
            high += top.humus();
            if (gully.top() == Blocks.MOSS_BLOCK) wet++;
            if (foot.top() == Blocks.MOSS_BLOCK) drier++;
            if (gully.clay() > 0) lenses++;
            for (var p : new CloudForestSoil.Profile[]{foot, top, gully, steep}) {
                assertTrue(CloudForestSoil.seedbed(p.top()));
                assertTrue(p.depth() <= 8 && p.soil() >= 2 && p.soil() <= p.depth());
                assertEquals(Blocks.STONE, p.layer(p.depth()));
                for (int k = 1; k <= p.depth(); k++) {
                    var b = p.layer(k);
                    assertTrue(b == Blocks.COARSE_DIRT || b == Blocks.CLAY || b == Blocks.DIRT || b == Blocks.STONE);
                }
            }
        }
        assertTrue(high > low && wet > drier && lenses > 0);
    }

    @Test void waterOresAirAndSpecialGroundStopSoilPass() {
        assertFalse(CloudForestSoil.seedbed(Blocks.STONE));
        assertFalse(CloudForestSoil.seedbed(Blocks.MOSSY_COBBLESTONE));
        for (var b : new net.minecraft.world.level.block.Block[]{Blocks.WATER, Blocks.LAVA, Blocks.AIR,
                Blocks.CAVE_AIR, Blocks.COPPER_ORE, Blocks.GRAVEL, Blocks.SAND, Blocks.DIRT_PATH, Blocks.SNOW})
            assertFalse(CloudForestSoil.replaceable(b));
    }

    @Test void fogNeedsFoliageHumidityAndCloudBeltAndSaturates() {
        double few = CloudMoisture.drip(.6, 15, 151, .3);
        assertTrue(few > 0 && few < CloudMoisture.drip(.6, 280, 151, .3));
        assertEquals(0, CloudMoisture.drip(.6, 0, 150, .4));
        assertEquals(0, CloudMoisture.drip(.6, 250, 150, -.2));
        assertEquals(0, CloudMoisture.drip(.6, 250, 70, .4));
        assertEquals(0, CloudMoisture.drip(.6, 250, 300, .4));
        assertEquals(.01, CloudMoisture.drip(.99, 880, 172, .5), 1e-10);
    }

    private static TreeSiteForces site(String biome, double convex, double wind, double cohort) {
        // The fallback stand also depends on the registry namespace. Use one actual stand
        // in both trials so the height correction is the only independent variable.
        var stand = new TreeSiteForces.Site(171L, 8, 154, 32, "freshgenerator:cloud_forest",
                .1, .2, convex, .42, .32, 80, 60, 40, .15, .4, wind, 0, 0, 0, 0, cohort).stand();
        return TreeSiteForces.of(new TreeSiteForces.Site(171L, 8, 154, 32, biome, .1, .2, convex,
                .42, .32, 80, 60, 40, .15, .4, wind, 0, 0, 0, 0, cohort, stand));
    }

    @Test void onlyNativeCanopyGetsExtraHeightContrast() {
        for (var s : TreeSpecies.values()) {
            int diff = 0;
            for (int k = 0; k <= 10; k++) {
                for (int j : new int[]{-1, 1}) {
                    double wind = j < 0 ? .06 : .72;
                    int reference = site("other:cloud_forest", j, wind, k / 10.).heightLimit(s);
                    int actual = site("freshgenerator:cloud_forest", j, wind, k / 10.).heightLimit(s);
                    if (s != TreeSpecies.OAK && s != TreeSpecies.JUNGLE) assertEquals(reference, actual);
                    else {
                        assertTrue(actual <= s.maxHeight() && (j < 0 ? actual >= reference : actual <= reference));
                        diff += Math.abs(actual - reference);
                    }
                }
            }
            if (s == TreeSpecies.OAK || s == TreeSpecies.JUNGLE) assertTrue(diff > 0);
        }
    }
}
