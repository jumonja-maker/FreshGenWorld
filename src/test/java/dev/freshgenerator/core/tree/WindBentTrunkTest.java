package dev.freshgenerator.core.tree;

import org.junit.jupiter.api.Test;

import static dev.freshgenerator.core.tree.TreeMorphologyCoreTest.*;
import static dev.freshgenerator.core.tree.TreeSpecies.*;
import static dev.freshgenerator.core.tree.TreeVoxelGraph.Kind.TRUNK;
import static org.junit.jupiter.api.Assertions.*;

class WindBentTrunkTest {
    // Synthetic ridge at the reported birch stand. Biomes and winds vary independently.
    private static final long FOREST_SEED = -5456521299137740194L;

    private static TreeSiteForces ridge(long seed, String biome, double margin, double cohort) {
        return TreeSiteForces.of(new TreeSiteForces.Site(seed, 2072, 159, 1027, biome, .31, .12, .8,
                .15, .45, margin, 90, 60, 0, .35, .76, 0, 0, 0, 0, cohort));
    }

    /** Count horizontal leader edges, excluding roots, buttresses and lateral branches. */
    private static int checkStem(TreeSpecies species, TreeSiteForces site, long seed) {
        var g = grown(species, site, seed);
        String id = site.site().biome() + "/" + species + "/" + seed;
        assertTrue(g.size() > 1 && g.leafCount() > 0, id);
        verifyLeafDistances(g, id);
        int shifts = 0, previous = -3;
        for (int i = 1; i < g.size(); i++) {
            int p = g.parent(i);
            assertTrue(p >= 0 && p < i, id);
            assertEquals(1, wood(g, i).distance(wood(g, p)), id);
            if (g.kind(i) != TRUNK || g.y(i) != g.y(p)) continue;
            assertTrue(g.y(i) - previous >= 3, id + " staircase at " + previous + " and " + g.y(i));
            previous = g.y(i);
            shifts++;
        }
        if (site.ecotype(species) == TreeEcotype.FLAGGED && (species == BIRCH || species == SPRUCE || species == PINE)) {
            assertTrue(shifts <= 1, id);
            assertTrue(shifts == 0 || previous > 2, id + " shifted lower trunk");
        }
        return shifts;
    }

    @Test void exposedForestRidgesKeepOrdinaryTrunks() {
        for (String biome : new String[]{"forest", "flower_forest", "birch_forest", "old_growth_birch_forest",
                "dark_forest", "taiga", "old_growth_pine_taiga", "old_growth_spruce_taiga"}) {
            for (long seed : new long[]{FOREST_SEED, 157}) {
                var site = ridge(seed, "minecraft:" + biome, 75, .82);
                assertTrue(site.exposure() > .60);
                for (var species : new TreeSpecies[]{BIRCH, SPRUCE, PINE, POPLAR, OAK}) {
                    assertNotEquals(TreeEcotype.FLAGGED, site.ecotype(species), biome + "/" + species);
                    int shifts = checkStem(species, site, seed);
                    if (species != OAK) assertEquals(0, shifts, biome + "/" + species);
                }
            }
        }
    }

    @Test void exposedWindsweptTreesKeepWindFormWithoutStaircases() {
        for (long seed : new long[]{FOREST_SEED, 157, -73193, 6593509349221L}) {
            var site = ridge(seed, "minecraft:windswept_forest", 75, .82);
            for (var species : new TreeSpecies[]{BIRCH, SPRUCE, PINE})
                assertEquals(TreeEcotype.FLAGGED, site.ecotype(species), species.name());
            for (var species : TreeSpecies.values()) checkStem(species, site, seed);
        }
    }

    @Test void shortAlpineAndUnderstoryFormsRemainViable() {
        var alpine = ridge(157, "freshgenerator:alpine_heath", 1, .82);
        for (var species : new TreeSpecies[]{BIRCH, SPRUCE, PINE}) {
            assertEquals(TreeEcotype.KRUMMHOLZ, alpine.ecotype(species));
            checkStem(species, alpine, 157);
        }
        var jungle = ridge(157, "minecraft:jungle", 75, .10);
        assertEquals(TreeEcotype.UNDERSTORY, jungle.ecotype(JUNGLE));
        checkStem(JUNGLE, jungle, 157);
    }
}
