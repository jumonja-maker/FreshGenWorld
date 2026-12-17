package dev.freshgenerator.hydrology;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Lifecycle;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroModel;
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

class CoastReadinessTest {
    @Test void fallbackRetriesUnknownShoreWithoutExploringTheSeaItself() {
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
        var field = new HydroField(new HydroModel(new SeaReachTest.Ground(), 121L));
        var sea = SeaReach.forTerrain(field.model().terrain());
        var coast = CoastBiomes.of(state, settings, source, field, true);
        assertSame(sea, SeaReach.of(state, field.model().terrain()));
        assertSame(shore, coast.on(shore, 0, 17, 0, 70));
        assertEquals(-1, sea.known(2, 2));
        assertEquals(SeaReach.NO_WATER, sea.reach(2, 2));
        assertSame(plains, coast.on(shore, 0, 17, 0, 70));
        assertFalse(field.ready(2, 2));
    }
}
