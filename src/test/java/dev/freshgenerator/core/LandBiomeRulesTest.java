package dev.freshgenerator.core;

import org.junit.jupiter.api.Test;

import static dev.freshgenerator.core.LandBiomeRules.*;
import static org.junit.jupiter.api.Assertions.*;

/** The transitional land biomes (user request 03.12): each where its climate and ground say, never on water, shores or
 * caves, and never under the ground. */
class LandBiomeRulesTest {
    @Test void coolSlopesFollowOneTreelineEvenWhenTheLocalRidgeChangesSign() {
        // The dry shoulders on seeds -7683130367713245924 and 7816086013865205307.
        for (String id : new String[]{"minecraft:forest", "minecraft:plains", "minecraft:cherry_grove",
                "minecraft:meadow", "minecraft:grove", "minecraft:snowy_slopes"}) {
            for (double t : new double[]{.149, .15, .165, .197}) {
                assertEquals("minecraft:forest", classifySurface(id, false, 190, 202, t, -.21, 0));
                assertEquals(ALPINE_HEATH, classifySurface(id, false, 220, 207, t, -.29, 0));
            }
        }
        assertNull(coolMountain("minecraft:forest", 155, .16, -.25));
        assertNull(coolMountain("minecraft:forest", 210, .16, .05));
        assertNull(coolMountain("minecraft:forest", 210, -.14, -.25));
        assertNull(classifySurface("minecraft:forest", false, 190, 190, .16, -.3, 0, false));
        assertEquals(VOLCANIC_FIELD, classifySurface("minecraft:forest", false, 190, 190, .16, -.16, 1));
        for (String id : new String[]{"minecraft:frozen_peaks", "minecraft:jagged_peaks", "minecraft:stony_peaks",
                "minecraft:taiga", "minecraft:river", "other:forest", ALPINE_HEATH})
            assertNull(coolMountain(id, 220, .16, -.25));
    }

    @Test void onlyAnExposedHighlandHostGetsExtraSurfaceDepth() {
        assertTrue(mountainSkin("minecraft:forest", 202, 230));
        assertTrue(mountainSkin("minecraft:frozen_peaks", 182, 198));
        assertFalse(mountainSkin("minecraft:forest", 198, 230));
        assertFalse(mountainSkin("minecraft:forest", 110, 125));
        for (String id : new String[]{"minecraft:river", "minecraft:ocean", "minecraft:beach",
                "minecraft:dripstone_caves", "minecraft:deep_dark", "freshgenerator:lava_tubes",
                "other:forest", VOLCANIC_FIELD, SALT_FLAT})
            assertFalse(mountainSkin(id, 182, 198));
        assertEquals(12, DEPTH);
    }

    @Test void foothillsAllowOneExtraCellWithoutDeepeningOtherLayers() {
        // Seed 610157896210155411, near X 4459 Z -3728. The quart centre misses the face by 0.058 blocks.
        assertTrue(mountainSkin("minecraft:plains", 126, 138.058));
        assertTrue(mountainSkin("minecraft:plains", 122, 138));
        assertFalse(mountainSkin("minecraft:plains", 122, 138.058));
        assertFalse(mountainSkin("minecraft:plains", 110, 125));
        assertFalse(mountainSkin("minecraft:forest", 114, 139));
        for (String id : new String[]{"minecraft:river", "minecraft:beach", "minecraft:dripstone_caves",
                "minecraft:swamp", "minecraft:taiga", "other:plains", MIRE, SALT_FLAT})
            assertFalse(mountainSkin(id, 126, 138.058), id);
    }

    @Test void alpineAndMontaneSourcesShareTheMoistureThreshold() {
        for (String id : new String[]{"minecraft:forest", "minecraft:stony_peaks", "minecraft:meadow",
                "minecraft:cherry_grove", "minecraft:snowy_slopes", "minecraft:grove"}) {
            assertNull(classifySurface(id, false, 190, 190, .20, -.20, 0), id);
            assertNull(classifySurface(id, false, 190, 190, .25, -.26, 0), id);
            assertEquals(ARID_HIGHLANDS, classifySurface(id, false, 190, 190, .25, -.28, 0), id);
            assertNull(classifySurface(id, false, 190, 190, .37, DRY_WOOD_M_DRY, 0), id);
            assertEquals(ARID_HIGHLANDS, classifySurface(id, false, 190, 190, .37, -.171, 0), id);
            assertEquals(ARID_HIGHLANDS, classifySurface(id, false, 190, 190, .44, HIGH_DRY, 0), id);
        }
        assertEquals(ARID_HIGHLANDS, classifySurface("minecraft:meadow", false, 190, 190, .56, -.20, 0));
    }

    @Test void woodlandSummitsKeepRainAboveTheTreeCover() {
        // Seed 4973465418510362370, the dry rim above the woodland near X -3584 Z 6784.
        for (String id : new String[]{"minecraft:savanna", SAVANNA_PLATEAU}) {
            assertEquals(DRY_WOODLAND, classifySurface(id, false, 151, 162, .372, -.125, 0));
            assertEquals("minecraft:plains", classifySurface(id, false, 151, 165, .372, -.125, 0));
            assertEquals("minecraft:meadow", classifySurface(id, false, 180, 180, .372, -.125, 0));
            assertNull(classifySurface(id, false, 151, 165, .372, -.125, 0, false));
            assertNull(classifySurface(id, false, 155, 165, .25, -.21, 0));
            assertEquals(ARID_HIGHLANDS, classifySurface(id, false, 180, 180, .372, -.20, 0));
            assertEquals(CLOUD_FOREST, classifySurface(id, false, 180, 180, .37, .08, 0));
            assertEquals(MONSOON_FOREST, classifySurface(id, false, 150, 152, .37, .10, 0));
        }
        assertNull(classifySurface("minecraft:windswept_savanna", false, 151, 165, .372, -.125, 0));
    }

    @Test void drySlopesUseOneRegionalBeltAcrossLocalTemperatureChanges() {
        // A forest band crossed the same arid mountain twice on seed 7600412963615293143.
        assertEquals(ARID_HIGHLANDS, classifySurface("minecraft:forest", false, 184, 189, .412, -.349, 0));
        assertEquals(ARID_HIGHLANDS, classifySurface("minecraft:cherry_grove", false, 199, 200, .413, -.342, 0));
        assertEquals(ARID_HIGHLANDS, classifySurface("minecraft:forest", false, 181, 179, .416, -.338, 0));
        assertEquals(ARID_HIGHLANDS, dryMountain(snowLine("minecraft:frozen_peaks", 232, false), 229, .42, -.37));
        assertNull(snowLine("minecraft:frozen_peaks", 232, true));
        for (String id : new String[]{"minecraft:forest", "minecraft:plains", "minecraft:meadow", "minecraft:cherry_grove"}) {
            assertEquals(SAVANNA_PLATEAU, classifySurface(id, false, 155, 151, .418, -.363, 0));
            assertEquals(ARID_HIGHLANDS, classifySurface(id, false, 169, 166, .418, -.363, 0));
            assertEquals(SEMI_DESERT, classifySurface(id, false, 155, 151, .465, -.363, 0));
        }
        assertNull(classifySurface(SAVANNA_PLATEAU, false, 155, 151, .418, -.363, 0));
    }

    @Test void woodlandFollowsWarmthWithoutClimbingIntoTheAlpineBelt() {
        assertNull(classifySurface(SAVANNA_PLATEAU, false, 158, 158, .36, -.18, 0));
        for (double m : new double[]{-.06, -.04, -.03, .0, .04})
            assertEquals(DRY_WOODLAND, classifySurface(SAVANNA_PLATEAU, false, 158, 158, .36, m, 0));
        assertEquals(CLOUD_FOREST, classifySurface(SAVANNA_PLATEAU, false, 158, 158, .36, .06, 0));
        for (String id : new String[]{"minecraft:forest", "minecraft:plains", "minecraft:savanna", SAVANNA_PLATEAU}) {
            assertEquals(DRY_WOODLAND, classifySurface(id, false, 155, 158, .37, -.12, 0));
            assertEquals(ARID_HIGHLANDS, classifySurface(id, false, 200, 202, .47, -.13, 0));
            assertNotEquals(DRY_WOODLAND, classifySurface(id, false, 175, 172, .37, -.12, 0));
            assertNotEquals(DRY_WOODLAND, classifySurface(id, false, 155, 158, .20, -.12, 0));
        }
    }

    @Test void dryBeltKeepsWetColdLowAndProtectedHabitats() {
        assertEquals("minecraft:snowy_taiga", classifySurface("minecraft:forest", false, 240, 240, .20, -.35, 0));
        for (String id : new String[]{"minecraft:river", "minecraft:beach", "minecraft:desert",
                "minecraft:badlands", "minecraft:swamp", "minecraft:frozen_peaks", "minecraft:grove",
                "minecraft:dripstone_caves", "minecraft:birch_forest", "other:forest", MIRE, SALT_FLAT})
            assertNull(dryMountain(id, 180, .41, -.36), id);
        assertNull(classifySurface("minecraft:forest", true, 180, 180, .41, -.36, 0));
        assertNull(classify("minecraft:forest", false, 110, 180, .41, -.36, 0));
        assertNull(dryMountain("minecraft:forest", 85, .41, -.36));
        assertNull(dryMountain("minecraft:forest", 155, .25, -.22));
        assertNull(dryMountain("minecraft:forest", 155, .41, -.12));
        assertNull(dryMountain("minecraft:forest", 155, .10, -.45));
        assertNull(dryMountain("minecraft:forest", 155, .60, -.45));
        assertEquals(VOLCANIC_FIELD, classifySurface("minecraft:forest", false, 160, 160, .41, -.19, 1));
    }

    @Test void eachBiomeTakesItsPlace() {
        // A dry plain of a cool zone is a cold steppe, of the warm margin of a desert a semi-desert.
        assertEquals(COLD_STEPPE, classify("minecraft:plains", false, 70, 70, -.2, -.3, 0));
        assertEquals(SEMI_DESERT, classify("minecraft:savanna", false, 70, 70, .5, -.3, 0));
        // The alpine belt of a dry mountain is the arid highlands, of a humid tropical one the paramo.
        assertEquals(ARID_HIGHLANDS, classify("minecraft:meadow", false, 230, 230, .3, -.3, 0));
        assertEquals(PARAMO, classify("minecraft:meadow", false, 230, 230, .5, .3, 0));
        // The montane forest of a humid tropical mountain is a cloud forest, the lowland rainforest stays.
        assertEquals(CLOUD_FOREST, classify("minecraft:jungle", false, 150, 150, .5, .3, 0));
        assertNull(classify("minecraft:jungle", false, 90, 90, .5, .3, 0));
        // A volcano of a temperate zone is a volcanic field; of a cold zone it keeps its snowy biome; at sea it stays sea.
        assertEquals(VOLCANIC_FIELD, classify("minecraft:taiga", false, 120, 120, .1, 0, 1));
        assertNull(classify("minecraft:snowy_taiga", false, 120, 120, -.4, 0, 1));
        assertNull(classify("minecraft:ocean", true, 40, 40, .1, 0, 1));
    }

    /** Audits of c3dd6c0b: islands of dappled forest in the mountain tundra. Broadleaf forests of the temperate column on high
     * ground of the cold column take the cold column's row (the snow line then decides tundra or taiga); low or warm they stay. */
    @Test void broadleafForestsKeepOffHighColdGround() {
        assertEquals("minecraft:snowy_plains", classify("minecraft:dappled_forest", false, 172, 172, -.3, -.2, 0));
        assertEquals("minecraft:snowy_taiga", classify("minecraft:forest", false, 172, 172, -.3, .1, 0));
        assertEquals("minecraft:taiga", classify("minecraft:dark_forest", false, 172, 172, -.3, .3, 0));
        assertNull(classify("minecraft:dappled_forest", false, 120, 120, -.3, -.2, 0), "low ground keeps its forest");
        assertNull(classify("minecraft:dappled_forest", false, 172, 172, .2, -.2, 0), "a warm zone keeps its montane forest");
        assertEquals(ALPINE_HEATH, snowLine("minecraft:snowy_plains", 172, false), "snowless mountain flank becomes alpine heath");
        assertEquals(TUNDRA, snowLine("minecraft:snowy_plains", 80, false, -.5), "snowless polar lowland stays tundra");
        assertTrue(climateSensitive("minecraft:dappled_forest"));
    }

    @Test void waterShoresCavesAndTheUndergroundKeepTheirBiome() {
        for (String keep : new String[]{"minecraft:river", "minecraft:beach", "minecraft:stony_shore", "minecraft:lush_caves", "freshgenerator:ice_caves"})
            assertNull(classify(keep, false, 70, 70, -.2, -.3, 1), keep);
        // Deep under the ground the cave layer answers.
        assertNull(classify("minecraft:plains", false, 20, 70, -.2, -.3, 0));
        // A humid plain and a temperate meadow stay native.
        assertNull(classify("minecraft:plains", false, 70, 70, -.2, .2, 0));
        assertNull(classify("minecraft:meadow", false, 230, 230, .1, 0, 0));
        // A meadow of low hills is no alpine belt; a dry plateau of a desert zone grows no cloud forest (review of 03.12).
        assertNull(classify("minecraft:meadow", false, 110, 110, .3, -.3, 0));
        assertNull(classify("minecraft:savanna_plateau", false, 150, 150, .6, .3, 0));
        assertNull(classify("minecraft:forest", false, 150, 150, .6, .3, 0));
        // The dither of the borders stays small.
        for (int i = 0; i < 1000; i++) {
            assertTrue(Math.abs(ditherM(i * 37, i * 91)) <= 2 * DITHER_M);
            assertTrue(Math.abs(ditherT(i * 53, -i * 17)) <= 2 * DITHER_T);
            assertTrue(Math.abs(ditherH(i * 41, -i * 29)) <= DITHER_H);
        }
        // The rules never replace a biome of their own (the layer may run twice on one cell).
        for (String id : BIOMES) assertNull(classify(id, false, 70, 70, .5, -.3, 1), id);
    }

    /** Biome-neighbourhood audit of 379a0822: corrections of the native table and volcanic fields out of deserts. */
    @org.junit.jupiter.api.Test void nativeTableCorrections() {
        assertNull(correct("minecraft:mangrove_swamp", .6, 64, true), "mangroves by the sea stay");
        assertEquals(REREAD, correct("minecraft:mangrove_swamp", .6, 64, false), "mangroves away from the sea");
        assertEquals(MIRE, correct("minecraft:swamp", -.4, 64, true), "swamp in a cold zone: a mire");
        assertEquals(REREAD, correct("minecraft:swamp", -.8, 64, true), "and in the frozen core no bog at all");
        assertEquals(TUNDRA, classify("minecraft:plains", false, 70, 70, -.4, 0, 0), "humid plains at the cold edge");
        assertEquals(COLD_STEPPE, classify("minecraft:plains", false, 70, 70, -.4, -.3, 0), "dry ones stay steppe");
        assertNull(classify("minecraft:plains", false, 70, 70, -.1, 0, 0), "warmer plains stay plains");
        assertNull(classify("minecraft:plains", false, 110, 110, -.34, 0, 0), "the cool zone is no tundra (user 05.12)");
        assertNull(correct("minecraft:swamp", 0, 64, true));
        assertEquals("minecraft:windswept_hills", correct("minecraft:windswept_savanna", .1, 120, true));
        assertNull(correct("minecraft:windswept_savanna", .4, 120, true));
        assertEquals("minecraft:snowy_plains", correct("minecraft:meadow", -.5, 95, true));
        assertNull(correct("minecraft:meadow", -.36, 95, true), "a cool-zone meadow stays (user 05.12: snowy plains beside a cherry grove)");
        assertNull(correct("minecraft:meadow", -.4, 200, true), "the alpine belt keeps its meadow");
        assertNull(classify("minecraft:desert", false, 120, 120, .7, 0, 1), "no volcanic field in the desert zone");
        assertNull(classify("minecraft:savanna", false, 120, 120, .3, -.3, 1), "nor in a dry zone");
    }

    /** Cold steppe against tundra (audit of ef0fbd02): in the cool zone the moisture limit decides as before; at the polar
     * edge a shallow dip under it stays tundra, only a much drier plain is steppe. */
    @Test void coldSteppeNeedsAWarmSummerOrRealDryness() {
        assertEquals(COLD_STEPPE, classify("minecraft:plains", false, 70, 70, -.2, -.20, 0));
        assertEquals(TUNDRA, classify("minecraft:plains", false, 70, 70, -.43, -.18, 0));
        assertEquals(TUNDRA, classify("minecraft:plains", false, 70, 70, -.43, -.24, 0));
        assertEquals(COLD_STEPPE, classify("minecraft:plains", false, 70, 70, -.43, -.35, 0));
        // The limit is continuous in temperature (no seam at TUNDRA_T1).
        assertEquals(STEPPE_M, steppeDry(TUNDRA_T1), 1e-12);
        assertTrue(steppeDry(TUNDRA_T1 - .01) < STEPPE_M && steppeDry(TUNDRA_T1 - .01) > STEPPE_M - .02);
    }

    /** Snowy biomes only where snow lies (audit of d1251369 items 1, 2, 5, 9): the same land without snow under the snow
     * line, ice spikes only on frozen lowland, nothing else touched. */
    @Test void snowyBiomesStandOnlyWhereSnowLies() {
        for (String id : SNOWY) {
            assertTrue(snowy(id), id);
            if (!id.equals("minecraft:ice_spikes")) assertNull(snowLine(id, 180, true), "the cold side keeps " + id);
            String warm = snowLine(id, 180, false);
            assertNotNull(warm, "no snow, no " + id);
            assertFalse(SNOWY.contains(warm), id + " -> " + warm + " is snowless");
        }
        assertEquals("minecraft:taiga", snowLine("minecraft:grove", 175, false));
        assertEquals(ALPINE_HEATH, snowLine("minecraft:snowy_slopes", 190, false));
        assertEquals(ALPINE_HEATH, snowLine("minecraft:snowy_plains", 140, false));
        assertEquals(TUNDRA, snowLine("minecraft:snowy_plains", 90, false, -.5));
        assertEquals(ALPINE_HEATH, snowLine("minecraft:snowy_plains", 90, false, -.2), "warmer snowless plain is alpine heath, not polar tundra");
        assertEquals("minecraft:stony_peaks", snowLine("minecraft:frozen_peaks", 240, false));
        assertNull(snowLine("minecraft:ice_spikes", 70, true), "ice spikes on a frozen plain");
        assertEquals("minecraft:snowy_slopes", snowLine("minecraft:ice_spikes", 180, true), "no ice spikes on a mountain flank");
        assertEquals(ALPINE_HEATH, snowLine("minecraft:ice_spikes", 180, false, -.5));
        assertNull(snowLine("minecraft:taiga", 180, true), "snow on a taiga is weather");
        assertNull(snowLine("minecraft:meadow", 180, false));
    }

    /** Iteration 51: 4 transitional 3D biomes, swamp height cap, widened semi-desert/paramo/mire, capped cold steppe
     * and arid highlands, and dry host gate for salt flats. */
    @Test void iter51TransitionalBiomesAndRefinements() {
        // Swamp stays below SWAMP_TOP, transitions to fen up to SWAMP_FEN_TOP, and rereads on hills.
        assertNull(correct("minecraft:swamp", 0, 68, true));
        assertEquals(FEN, correct("minecraft:swamp", 0, 70, true));
        assertEquals(REREAD, correct("minecraft:swamp", 0, 75, true));
        // Fen collar around temperate swamps and boreal mires (flat low wet ground only).
        assertTrue(fen("minecraft:plains", 0.0, 0.1, 66, 0.48, 0.03));
        assertFalse(fen("minecraft:plains", 0.0, 0.1, 74, 0.48, 0.03), "too high for fen");
        assertFalse(fen("minecraft:plains", 0.0, 0.1, 66, 0.48, 0.10), "too steep for fen");
        assertTrue(fen("minecraft:taiga", -.35, 0.05, 66, 0.16, 0.02));
        assertTrue(fen("minecraft:taiga", -.28, 0.05, 66, 0.16, 0.02), "boreal fen collar works in [-0.30, -0.25) overlap");
        // Mire accepts relaxed boreal erosion/moisture.
        assertTrue(mire("minecraft:taiga", -.35, 0.02, 70, 0.26, 0.04));
        // Cold steppe capped at STEPPE_TOP; higher cool plains become alpine heath.
        assertEquals(COLD_STEPPE, classify("minecraft:plains", false, 130, 130, -.2, -.25, 0));
        assertEquals(ALPINE_HEATH, classify("minecraft:plains", false, 155, 155, -.2, -.25, 0));
        assertEquals(ALPINE_HEATH, classify("minecraft:meadow", false, 185, 185, -.15, 0, 0));
        // Arid highlands stay warm (no collision with cool cherry_grove/frozen_peaks).
        assertNull(classify("minecraft:meadow", false, 200, 200, .05, -.2, 0));
        assertNull(classify("minecraft:meadow", false, 200, 200, .20, -.2, 0), "the cool margin still has precipitation");
        assertEquals(ARID_HIGHLANDS, classify("minecraft:meadow", false, 200, 200, .20, -.33, 0));
        // Semi-desert covers savanna plateaus and the hot dry belt before deserts/badlands.
        assertEquals(SEMI_DESERT, classify("minecraft:savanna_plateau", false, 95, 95, .46, -.12, 0));
        assertEquals(SEMI_DESERT, classify("minecraft:savanna", false, 80, 80, .50, -.05, 0));
        // Dry woodland bridges temperate forest/plains and savanna.
        assertEquals(DRY_WOODLAND, classify("minecraft:forest", false, 85, 85, .30, -.10, 0));
        assertEquals(DRY_WOODLAND, classify("minecraft:savanna", false, 85, 85, .30, -.10, 0));
        assertNull(classify("minecraft:forest", false, 85, 85, .30, .20, 0), "humid warm forest stays outside dry woodland");
        // Monsoon forest bridges temperate forest and savanna/dry woodland into rainforest below cloud forest.
        assertEquals(MONSOON_FOREST, classify("minecraft:forest", false, 80, 80, .22, .25, 0));
        assertEquals(MONSOON_FOREST, classify("minecraft:jungle", false, 80, 80, .35, .05, 0));
        assertEquals(CLOUD_FOREST, classify("minecraft:jungle", false, 140, 140, .40, .25, 0));
        // Paramo caps humid tropical summits above cloud forest (including forest and stony_peaks).
        assertEquals(PARAMO, classify("minecraft:jungle", false, 205, 205, .42, .25, 0));
        assertEquals(PARAMO, classify("minecraft:stony_peaks", false, 210, 210, .42, .25, 0));
        // Salt flats obey evaporite climate rules (iter52): desert, badlands, semi-desert and arid highlands only —
        // never cool/green savanna, cold steppe, bamboo_jungle or forest.
        assertTrue(saltFlatHost("minecraft:desert"));
        assertTrue(saltFlatHost("minecraft:badlands"));
        assertTrue(saltFlatHost(SEMI_DESERT));
        assertTrue(saltFlatHost(ARID_HIGHLANDS));
        assertFalse(saltFlatHost("minecraft:savanna"));
        assertFalse(saltFlatHost("minecraft:savanna_plateau"));
        assertFalse(saltFlatHost(COLD_STEPPE));
        assertFalse(saltFlatHost("minecraft:bamboo_jungle"));
        assertFalse(saltFlatHost("minecraft:forest"));
        assertTrue(playaClimate(1.0, 0.0, 0.65, -0.30, 80), "desert playa allowed");
        assertTrue(playaClimate(0.0, 1.0, 0.46, -0.25, 85), "hot semi-desert playa allowed");
        assertTrue(playaClimate(0.0, 0.0, 0.25, -0.25, 175), "high dry rain-shadow basin playa allowed");
        assertFalse(playaClimate(0.0, 1.0, 0.22, -0.40, 92), "cool savanna beside forests/cherry groves cannot be a playa");
    }

    /** Iteration 53 (A-2): humid dry-belt savanna (M > 0) transitions via monsoon_forest -> dry_woodland -> semi_desert
     * instead of colliding directly with sparse_jungle/jungle (seed -294716385042 X-12044 Z-8756, T=0.482 M=+0.100). */
    @Test void humidDryBeltTransitionsThroughMonsoonAndDryWoodland() {
        assertEquals(MONSOON_FOREST, classify("minecraft:savanna", false, 80, 80, .482, .100, 0));
        assertEquals(DRY_WOODLAND, classify("minecraft:savanna", false, 80, 80, .510, .100, 0));
        assertEquals(SEMI_DESERT, classify("minecraft:savanna", false, 80, 80, .530, .100, 0), "desert collar kept above SEMI_HUMID_T");
        assertEquals(MONSOON_FOREST, classify("minecraft:savanna", false, 80, 80, .35, .15, 0), "humid savanna bridges toward jungle");
        assertEquals(DRY_WOODLAND, classify("minecraft:savanna", false, 80, 80, .35, .02, 0));
        assertEquals(SEMI_DESERT, classify("minecraft:savanna", false, 80, 80, .50, -.05, 0), "dry/sub-dry belt stays semi_desert");
        // Iteration 53 (R1-1 & R1-3): windswept_savanna bridges in humid warm climates from T=0.20, and altitude-cooled
        // savanna inside dry desert zones (T >= 0.55, M <= -0.10) becomes arid_highlands / semi_desert around salt flats.
        assertEquals(MONSOON_FOREST, classify("minecraft:windswept_savanna", false, 64, 64, .246, .093, 0));
        assertEquals(MONSOON_FOREST, classify("minecraft:windswept_savanna", false, 64, 64, .428, .294, 0));
        assertEquals(DRY_WOODLAND, classify("minecraft:windswept_savanna", false, 80, 80, .30, -.10, 0));
        assertEquals(CLOUD_FOREST, classify("minecraft:savanna", false, 165, 165, .45, .25, 0));
        assertEquals(ARID_HIGHLANDS, classify("minecraft:savanna", false, 169, 169, .661, -.350, 0));
        assertEquals(SEMI_DESERT, classify("minecraft:savanna", false, 120, 120, .661, -.350, 0));
        // Iteration 53 (R3-1): humid mountain hollows whose rim altitude-cools into green savanna (seed 917462835029
        // X3856 Z6204 & X3536 Z7740) and humid dry-belt savanna hollows cannot spawn white evaporite salt flats.
        assertFalse(playaClimate(0.8, 0.0, 0.599, 0.152, 134), "humid desert-margin mountain hollow cools rim to savanna");
        assertFalse(playaClimate(1.0, 0.0, 0.573, 0.083, 144), "humid savanna-plateau rim cannot hold salt flat");
        assertFalse(playaClimate(0.4, 0.65, 0.547, 0.027, 120), "humid dry-belt savanna cannot hold salt flat");
        assertFalse(playaClimate(1.0, 0.0, 0.560, 0.131, 86), "humid desert-edge margin stays clear of savanna border");
        assertTrue(playaClimate(1.0, 0.0, 0.638, -0.034, 74), "lowland hot desert playa stays allowed");
        assertTrue(playaClimate(1.0, 0.0, 0.759, -0.165, 173), "dry arid highland desert playa stays allowed");
    }
}
