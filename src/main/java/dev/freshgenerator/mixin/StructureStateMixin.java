package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.freshgenerator.hydrology.StructureSets;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.List;
import java.util.stream.Stream;

/**
 * One coherent family of structure sets per world ({@link StructureSets}), merging third-party
 * entries from {@code minecraft:villages}, applying {@code villageFrequencyPercent}, and redirecting
 * {@code exclusion_zone: "minecraft:villages"} / {@code "minecraft:ocean_monuments"} to the world's
 * actual active sets.
 */
@Mixin(ChunkGeneratorStructureState.class)
abstract class StructureStateMixin {
    @Shadow @Final private List<Holder<StructureSet>> possibleStructureSets;

    @WrapOperation(method = "createForNormal", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/core/HolderLookup;listElements()Ljava/util/stream/Stream;"), require = 1)
    private static Stream<Holder.Reference<StructureSet>> freshgenerator$oneFamily(HolderLookup<StructureSet> sets,
                                                                                   Operation<Stream<Holder.Reference<StructureSet>>> original) {
        return StructureSets.filter(original.call(sets));
    }

    @ModifyArg(method = "createForNormal", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/chunk/ChunkGeneratorStructureState;<init>(Lnet/minecraft/world/level/levelgen/RandomState;Lnet/minecraft/world/level/biome/BiomeSource;JLnet/minecraft/world/level/ChunkPos;JLjava/util/List;)V"),
            index = 5, require = 1)
    private static List<Holder<StructureSet>> freshgenerator$adaptVillages(List<Holder<StructureSet>> filtered,
                                                                           @com.llamalad7.mixinextras.sugar.Local(argsOnly = true) HolderLookup<StructureSet> lookup) {
        return StructureSets.adaptList(filtered, lookup);
    }

    @ModifyVariable(method = "hasStructureChunkInRange", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private Holder<StructureSet> freshgenerator$redirectExclusionTarget(Holder<StructureSet> otherSet) {
        Identifier id = otherSet.unwrapKey().map(ResourceKey::identifier).orElse(null);
        if (StructureSets.MC_VILLAGES_ID.equals(id)) {
            for (Holder<StructureSet> candidate : this.possibleStructureSets) {
                if (StructureSets.isVillageSet(candidate)) return candidate;
            }
        } else if (StructureSets.MC_MONUMENTS_ID.equals(id)) {
            for (Holder<StructureSet> candidate : this.possibleStructureSets) {
                Identifier cid = candidate.unwrapKey().map(ResourceKey::identifier).orElse(null);
                if (StructureSets.FG_MONUMENTS_ID.equals(cid)) return candidate;
            }
        }
        return otherSet;
    }
}
