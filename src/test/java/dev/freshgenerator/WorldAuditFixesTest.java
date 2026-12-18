package dev.freshgenerator;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Lifecycle;
import dev.freshgenerator.core.GlacialIce;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroInputs;
import dev.freshgenerator.core.hydro.HydroModel;
import dev.freshgenerator.hydrology.CoastBiomes;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Regression tests for the World-10 & 3-seed river/village/road audit fixes. */
class WorldAuditFixesTest {

    @Test void icebergsRespectHydrostaticFreeboardInShallowAndMediumSeas() {
        int checked = 0;
        for (int floor : new int[]{40, 25, 10, -20, -55}) {
            for (int z = -768; z <= 768; z += 16) {
                for (int x = -768; x <= 768; x += 16) {
                    var c = GlacialIce.ocean(42, x, z, 63, floor, 1.0);
                    if (!c.present()) continue;
                    checked++;
                    int draft = 63 - c.baseY();
                    int freeboard = c.topY() - 63;
                    int cap = Math.max(1, (int) Math.floor(draft * 0.50));
                    assertTrue(freeboard <= cap,
                            "Iceberg freeboard " + freeboard + " exceeds hydrostatic cap " + cap
                                    + " for draft " + draft + " at floor=" + floor + " (" + x + "," + z + ")");
                }
            }
        }
        assertTrue(checked > 500, "Checked enough iceberg columns: " + checked);
    }

    @Test void dryOceanCellsAboveSeaLevelAreReplacedByLandBiome() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var lookup = VanillaRegistries.createWorldLookup();
        var settings = lookup.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(NoiseGeneratorSettings.OVERWORLD).value();
        RandomState state = RandomState.createForTesting(lookup.lookupOrThrow(Registries.NOISE), 77L, settings);
        var biomes = lookup.lookupOrThrow(Registries.BIOME);
        var registry = new MappedRegistry<Biome>(Registries.BIOME, Lifecycle.stable());
        Holder.Reference<Biome> plains = registry.register(Biomes.PLAINS, biomes.getOrThrow(Biomes.PLAINS).value(), RegistrationInfo.BUILT_IN);
        Holder.Reference<Biome> ocean = registry.register(Biomes.OCEAN, biomes.getOrThrow(Biomes.OCEAN).value(), RegistrationInfo.BUILT_IN);
        registry.bindAllTagsToEmpty();
        registry.bindTags(Map.of(BiomeTags.IS_OCEAN, List.of(ocean)));
        registry.freeze();
        assertTrue(ocean.is(BiomeTags.IS_OCEAN));
        var source = MultiNoiseBiomeSource.createFromList(new Climate.ParameterList<>(List.of(
                Pair.of(Climate.parameters(0, 0, 0, 0, 0, 0, 0), plains))));
        // Open sea west of x = 0 (floor Y 30), dry coastal plain east of x = 0 (height Y 65).
        HydroInputs coastInputs = new HydroInputs() {
            public double height(int x, int z) { return x < 0 ? 30.0 : 65.0; }
            public double continents(int x, int z) { return x < 0 ? -0.5 : 0.2; }
            public double temperature(int x, int z) { return 0; }
            public double moisture(int x, int z) { return 0; }
            public double erosion(int x, int z) { return 0; }
        };
        var field = new HydroField(new HydroModel(coastInputs, 77L));
        var coast = CoastBiomes.of(state, settings, source, field);
        // Column at x=6 (dry land at Y=65, directly next to the open sea): an ocean biome cell MUST become land!
        Holder<Biome> resolvedDry = coast.on(ocean, 1, 16, 0, 65.0);
        assertFalse(resolvedDry.is(BiomeTags.IS_OCEAN), "Dry land cell at Y65 must never remain an ocean biome");
        // Column at x=-10 (actual open sea at Y=30): stays ocean!
        Holder<Biome> resolvedWet = coast.on(ocean, -3, 16, 0, 30.0);
        assertTrue(resolvedWet.is(BiomeTags.IS_OCEAN), "Wet open sea cell at Y30 must stay ocean");
    }

    @Test void deepRiftFloorRiverKeepsItsCarvedBedBelowSeaLevel() {
        // An island surrounded by sea beyond r = 1200, crossed by a deep dry rift trough at Y=10..24 (well below sea level 63)
        // sloping gently toward a pit at x = 400: rivers inside the dry rift sink must NOT have their bed erased by the
        // ocean-mouth fade!
        HydroInputs riftInputs = new HydroInputs() {
            public double height(int x, int z) {
                double r = Math.hypot(x, z);
                if (r > 1200) return 45.0;
                if (Math.abs(z) <= 64 && x >= -700 && x <= 700) {
                    // Rift trough sloping gently into a basin at (500, 0), staying well below sea level 63
                    double along = 28.0 - 0.015 * (x + 700);
                    double bowl = x > 460 ? (x - 460) * 0.08 : 0;
                    return along + bowl + 0.06 * Math.abs(z);
                }
                // Uplands drain toward the rift trough at z = 0 so rivers pour in and flow along the deep floor.
                return 84.0 + 0.03 * Math.abs(z) - 0.008 * x;
            }
            public double continents(int x, int z) { return Math.hypot(x, z) > 1200 ? -0.5 : 0.4; }
            public double temperature(int x, int z) { return 0.1; }
            public double moisture(int x, int z) { return 0.65; }
            public double erosion(int x, int z) { return 0.0; }
            @Override public boolean sink(int x, int z) { return Math.abs(z) <= 64 && x >= -700 && x <= 700; }
            @Override public boolean seaFree(int x, int z) { return Math.abs(z) <= 80 && x >= -720 && x <= 720; }
            @Override public double sinkInside(int x, int z) {
                if (Math.abs(z) <= 64 && x >= -700 && x <= 700) {
                    return Math.min(64.0 - Math.abs(z), Math.min(x + 700.0, 700.0 - x));
                }
                return Double.POSITIVE_INFINITY;
            }
        };
        HydroModel model = new HydroModel(riftInputs, 19L);
        HydroField field = new HydroField(model);
        HydroField.Column col = new HydroField.Column();
        int wetBelowSea = 0, carvedBelowWater = 0;
        for (int x = -500; x <= 420; x += 2) {
            for (int z = -24; z <= 24; z++) {
                field.column(x, z, col);
                if (col.wet() && col.water <= 35 && col.base <= 35) {
                    wetBelowSea++;
                    if (col.terrain < col.water) carvedBelowWater++;
                }
            }
        }
        assertTrue(wetBelowSea > 20, "Should find wet river columns on deep rift floor, found " + wetBelowSea);
        assertTrue(carvedBelowWater > wetBelowSea * 0.7,
                "Deep rift floor river must carve below its water surface (" + carvedBelowWater + "/" + wetBelowSea + ")");
    }
}
