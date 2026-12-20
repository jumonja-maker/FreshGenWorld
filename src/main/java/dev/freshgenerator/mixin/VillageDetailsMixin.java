package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.freshgenerator.village.VillageDetails;
import dev.freshgenerator.village.VillageResidents;
import dev.freshgenerator.village.VillageFixtures;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Keep the approved tier with the start. A neighbouring chunk may be decorated after
 * a restart, long after the road planner discarded its cached plans. */
@Mixin(StructureStart.class)
abstract class VillageDetailsMixin implements VillageDetails.Tagged {
    // Zero is a managed ordinary village. All other structures and legacy unmarked
    // starts must bypass the village post-pass, including those outside FreshGenerator.
    @Unique private int freshgenerator$villageTier = -1;

    @Override public int freshgenerator$tier() { return Math.max(0, freshgenerator$villageTier); }
    @Override public void freshgenerator$tier(int tier) { freshgenerator$villageTier = tier; }

    @Inject(method = "createTag", at = @At("RETURN"), require = 1)
    private void freshgenerator$saveTier(StructurePieceSerializationContext context, ChunkPos chunk,
                                         CallbackInfoReturnable<CompoundTag> result) {
        if (freshgenerator$villageTier >= 0)
            result.getReturnValue().putInt("freshgenerator:village_tier", freshgenerator$villageTier);
    }

    @Inject(method = "load", at = @At("RETURN"), require = 1)
    private static void freshgenerator$loadTier(StructurePieceSerializationContext context, CompoundTag tag, long seed,
                                               Structure structure, CallbackInfoReturnable<StructureStart> result) {
        int tier = tag.getIntOr("freshgenerator:village_tier", -1);
        if (tier >= 0 && result.getReturnValue() != null && !result.getReturnValue().getPieces().isEmpty()) VillageDetails.mark(result.getReturnValue(), tier);
    }

    @WrapMethod(method = "placeInChunk")
    private void freshgenerator$villageDetails(WorldGenLevel level, StructureManager manager, ChunkGenerator generator,
                                               RandomSource random, BoundingBox bounds, ChunkPos chunk, Operation<Void> original) {
        if (freshgenerator$villageTier < 0) {
            original.call(level, manager, generator, random, bounds, chunk);
            return;
        }
        var pending = VillageResidents.pending(level, chunk);
        int first = pending.size();
        original.call(level, manager, generator, random, bounds, chunk);
        StructureStart village = (StructureStart) (Object) this;
        // Restore dirt under doors/torches and clean invalid dirt_path overlaps BEFORE lantern conversion.
        VillageFixtures.adjust(village, level, bounds);
        if (freshgenerator$villageTier > 0 && dev.freshgenerator.underground.FreshWorldSettings.of(level).villageDetailsEnabled()) {
            VillageDetails.place(village, freshgenerator$villageTier, level, bounds, chunk);
        }
        // Freeing the entrance is a safety pass for all managed tiers, independent of extra lights.
        VillageFixtures.clearDoorways(village, level, bounds);
        VillageResidents.clearWalls(level, chunk, pending, first);
    }
}
