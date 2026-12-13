package dev.freshgenerator.village;

import org.junit.jupiter.api.Test;
import static dev.freshgenerator.village.VillageDistrict.*;
import static org.junit.jupiter.api.Assertions.*;

class VillageDistrictTest {
    private static double at(String role, double distance) {
        return suitability(role, distance, true, false, true, false);
    }

    @Test void rolesInAllLocalFamilies() {
        for (String biome : new String[]{"plains","taiga","savanna","desert","snowy"}) {
            String p = "village/" + biome + "/houses/" + biome + "_";
            assertEquals("house", role(p + "medium_house_1"));
            assertEquals("cottage", role(p + "small_house_1"));
            assertEquals("farm", role(p + "farm_1"));
            assertEquals("farm", role(p + "large_farm_1"));
            assertEquals("pen", role(p + "animal_pen_1"));
            assertEquals("pen", role(p + "stable_2"));
            assertEquals("smith", role(p + "armorer_house_2"));
            assertEquals("temple", role(p + "temple_1"));
            assertEquals("library", role(p + "library_2"));
            assertEquals("fisher", role(p + "fisher_cottage_1"));
        }
    }

    @Test void publicBuildingsAndLargerDwellingsPreferTheSquare() {
        for (String r : new String[]{"house","library","temple"}) {
            assertTrue(at(r, 14) > at("cottage", 14));
            assertTrue(at(r, 14) > at(r, 50));
            assertTrue(at(r, 50) < at("cottage", 50));
        }
        assertTrue(at("smith", 35) > at("smith", 12));
        assertTrue(at("pen", 55) > at("pen", 20));
        assertTrue(at("farm", 55) > at("farm", 20));
    }

    @Test void terrainAndStreetContextBreakRadialSymmetry() {
        assertTrue(at("farm", 55) > suitability("farm", 55, true, false, false, false));
        assertTrue(at("fisher", 35) < suitability("fisher", 35, true, false, true, true));
        assertTrue(at("cartographer", 30) < suitability("cartographer", 30, true, true, true, false));
        assertTrue(at("house", 30) > suitability("house", 30, false, false, true, false));
        assertTrue(at("cottage", 30) < suitability("cottage", 30, true, false, false, false));
    }
}
