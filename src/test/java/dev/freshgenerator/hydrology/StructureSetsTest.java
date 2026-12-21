package dev.freshgenerator.hydrology;

import com.mojang.serialization.Lifecycle;
import dev.freshgenerator.core.tree.FreshWorldConfig;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class StructureSetsTest {
    private static MappedRegistry<StructureSet> registry;
    private static Holder.Reference<StructureSet> vanilla, fresh, other;

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        registry = new MappedRegistry<>(Registries.STRUCTURE_SET, Lifecycle.stable());
        vanilla = register("minecraft:villages", 1);
        fresh = register("freshgenerator:villages", 2);
        other = register("othermod:villages", 3);
        registry.freeze();
    }

    private static Holder.Reference<StructureSet> register(String id, int salt) {
        var spread = new RandomSpreadStructurePlacement(34, 8, RandomSpreadType.LINEAR, salt);
        return registry.register(ResourceKey.create(Registries.STRUCTURE_SET, Identifier.parse(id)),
                new StructureSet(List.of(), spread), RegistrationInfo.BUILT_IN);
    }

    private static List<Holder<StructureSet>> active(boolean fgWorld, boolean delegate, int percent) {
        var cfg = FreshWorldConfig.INTENDED.toBuilder()
                .yieldStructureSets(delegate).villageFrequencyPercent(percent).build();
        StructureSets.begin(fgWorld, cfg);
        try {
            var filtered = StructureSets.filter(Stream.of(vanilla, fresh, other)).toList();
            return StructureSets.adaptList(new ArrayList<>(filtered), registry);
        } finally {
            StructureSets.end();
        }
    }

    @Test
    void delegationKeepsOriginalHoldersRegardlessOfSavedFrequency() {
        for (boolean fgWorld : new boolean[]{true, false}) {
            for (int percent : new int[]{0, 50, 100, 200}) {
                var sets = active(fgWorld, true, percent);
                assertEquals(2, sets.size());
                assertSame(vanilla, sets.get(0));
                assertSame(other, sets.get(1));
            }
        }
    }

    @Test
    void delegationLeavesSavedZeroForWhenLocalControlResumes() {
        var original = FreshWorldConfig.builder().villageFrequencyPercent(0).build();
        var delegated = original.toBuilder().yieldStructureSets(true).build();
        assertTrue(delegated.villageGridEnabled());
        assertEquals(0, delegated.villageFrequencyPercent());
        assertFalse(delegated.toBuilder().yieldStructureSets(false).build().villageGridEnabled());
    }

    @Test
    void localFrequencyOnlyControlsTheSelectedGrid() {
        for (boolean fgWorld : new boolean[]{true, false}) {
            assertEquals(List.of(other), active(fgWorld, false, 0));
            assertEquals(List.of(fgWorld ? fresh : vanilla, other), active(fgWorld, false, 100));
            var reduced = active(fgWorld, false, 50);
            assertEquals(2, reduced.size());
            assertSame(other, reduced.get(1));
            var spread = assertInstanceOf(RandomSpreadStructurePlacement.class, reduced.get(0).value().placement());
            assertTrue(spread.spacing() > 34);
        }
    }
}
