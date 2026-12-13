package dev.freshgenerator.village;

import dev.freshgenerator.pack.VanillaAssets;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class VillageExpansionTest {
    @Test void everyHomeHasABedAndAVillagerSocketInAllFiveNativePools() throws IOException {
        var assets = new VanillaAssets();
        for (String family : List.of("plains", "desert", "savanna", "taiga", "snowy")) {
            String path = VanillaAssets.path("template_pool", "minecraft:village/" + family + "/houses");
            int homes = 0;
            for (var entry : assets.read(path).getAsJsonObject().getAsJsonArray("elements")) {
                var element = entry.getAsJsonObject().getAsJsonObject("element");
                if (!element.has("location")) continue;
                String id = element.get("location").getAsString();
                String resource = "/data/minecraft/structure/" + id.substring("minecraft:".length()) + ".nbt";
                try (var stream = VillageExpansionTest.class.getResourceAsStream(resource)) {
                    assertNotNull(stream, id);
                    var template = NbtIo.readCompressed(stream, NbtAccounter.unlimitedHeap());
                    boolean bed = template.getListOrEmpty("palette").compoundStream()
                            .anyMatch(state -> state.getStringOr("id", "").endsWith("_bed"));
                    boolean villager = template.getListOrEmpty("blocks").compoundStream()
                            .anyMatch(b -> b.getCompoundOrEmpty("nbt").getStringOr("pool", "").endsWith("/villagers"));
                    assertEquals(bed, VillageExpansion.dwelling(id), id);
                    assertEquals(villager, VillageExpansion.dwelling(id), id);
                    if (bed) homes++;
                }
            }
            assertTrue(homes >= 3, family);
        }
    }

    @Test void countSmithsTogetherAndKeepTwoDifferentDistricts() {
        for (String role : List.of("armorer_house_2", "weapon_smith_1", "weaponsmith_2", "tool_smith_1")) {
            assertEquals("smith", VillageExpansion.specialty("village/plains/houses/plains_" + role));
        }
        assertNull(VillageExpansion.specialty("village/plains/houses/plains_medium_house_2"));
        assertFalse(VillageExpansion.separate(12, 0, 20, 0, 0, 0));
        assertFalse(VillageExpansion.separate(28, 0, -28, 0, 0, 0));
        assertFalse(VillageExpansion.separate(44, 0, -53, 0, 0, 0));
        assertFalse(VillageExpansion.separate(26, 0, 42, 0, 0, 0));
        assertTrue(VillageExpansion.separate(14, 0, -42, 0, 0, 0));
        assertTrue(VillageExpansion.separate(-142, 500, -86, 500, -100, 500));
    }

    @Test void ordinaryLayoutLeavesVanillaDepthAndPoolUntouched() {
        assertEquals(6, VillageExpansion.depth(6));
        var pool = List.<net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement>of();
        assertSame(pool, VillageExpansion.prefer(pool, List.of(), null, null, null));
        assertNull(VillageExpansion.expand(null, 0, null, () -> fail("ordinary village rerolled")));
    }

    @Test void failedCapacityCheckKeepsOrdinaryVillageEvenIfDistrictOrderCouldFit() {
        var ordinary = new Object();
        assertSame(ordinary, VillageExpansion.chooseLayout(ordinary, () -> ordinary,
                () -> fail("district preferences cannot promote the original village")));
    }

    @Test void failedDistrictFitRetainsTheValidatedExpansion() {
        var ordinary = new Object();
        var expanded = new Object();
        assertSame(expanded, VillageExpansion.chooseLayout(ordinary, () -> expanded, () -> ordinary));
    }

    @Test void districtLayoutStillWinsWhenBothLayoutsFit() {
        var preferred = new Object();
        assertSame(preferred, VillageExpansion.chooseLayout(new Object(), Object::new, () -> preferred));
    }
}
