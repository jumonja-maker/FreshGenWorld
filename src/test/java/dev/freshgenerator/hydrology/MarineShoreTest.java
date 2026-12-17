package dev.freshgenerator.hydrology;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Lifecycle;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroModel;
import dev.freshgenerator.core.hydro.HydroInputs;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MarineShoreTest {
    @Test void aLowHollowMustNotCreateABeachButANarrowInletCan() {
        checkShore(false);
        checkShore(true);
    }

    private void checkShore(boolean open) {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var lookup = VanillaRegistries.createWorldLookup();
        var settings = lookup.lookupOrThrow(Registries.NOISE_SETTINGS).getOrThrow(NoiseGeneratorSettings.OVERWORLD).value();
        RandomState state = RandomState.createForTesting(lookup.lookupOrThrow(Registries.NOISE), 121L, settings);
        var biomes = lookup.lookupOrThrow(Registries.BIOME);
        var registry = new MappedRegistry<Biome>(Registries.BIOME, Lifecycle.stable());
        Holder<Biome> plains = registry.register(Biomes.PLAINS, biomes.getOrThrow(Biomes.PLAINS).value(), RegistrationInfo.BUILT_IN);
        Holder<Biome> shore = registry.register(Biomes.STONY_SHORE, biomes.getOrThrow(Biomes.STONY_SHORE).value(), RegistrationInfo.BUILT_IN);
        registry.bindAllTagsToEmpty();
        registry.freeze();
        var source = MultiNoiseBiomeSource.createFromList(new Climate.ParameterList<>(List.of(
                Pair.of(Climate.parameters(0, 0, 0, 0, 0, 0, 0), plains))));
        // Same depression at the shore in both worlds. Only one has an
        // eight-block-wide path to the sea beyond the coarse search radius.
        HydroInputs input = new HydroInputs() {
            public double height(int x, int z) {
                if (x >= 192) return 40;
                if (Math.abs(z) <= 4 && x >= 8 && (open || x <= 20)) return 62.25;
                return 62.75;
            }
            public double continents(int x, int z) { return 0.1; }
            public double temperature(int x, int z) { return 0; }
            public double moisture(int x, int z) { return 0; }
            public double erosion(int x, int z) { return 0; }
        };
        var field = new HydroField(new HydroModel(input, 121L));
        var coast = CoastBiomes.of(state, settings, source, field);
        var sea = SeaReach.of(state, field.model().terrain());
        assertEquals(SeaReach.NO_WATER, sea.reach(2, 2));
        assertSame(open ? shore : plains, coast.on(shore, 0, 16, 0, 62.75));
        assertEquals(open, sea.fineSea(8, 0));
        assertSame(open ? shore : plains, coast.on(shore, 0, 17, 0, 62.75));
        assertFalse(field.ready(2, 2));
    }
}
