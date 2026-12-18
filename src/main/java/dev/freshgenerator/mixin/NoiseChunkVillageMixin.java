package dev.freshgenerator.mixin;

import dev.freshgenerator.village.VillageNoiseAccess;
import dev.freshgenerator.village.VillageTerrainPlan;
import net.minecraft.world.level.levelgen.NoiseChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.Objects;

/**
 * Feeds village terrain grading directly into {@code Aquifer.computeSubstance(IIID)} via primitive
 * {@code @ModifyArg} hooks (zero varargs/Integer/Double boxing regardless of C2 JIT inlining).
 */
@Mixin(NoiseChunk.class)
abstract class NoiseChunkVillageMixin implements VillageNoiseAccess {
    @Unique private VillageTerrainPlan freshgenerator$plan = VillageTerrainPlan.EMPTY;
    @Override public VillageTerrainPlan freshgenerator$villagePlan() { return freshgenerator$plan; }
    @Override public void freshgenerator$villagePlan(VillageTerrainPlan plan) { freshgenerator$plan = Objects.requireNonNull(plan); }

    @ModifyArg(
            method = "prepareColumn",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/level/levelgen/Aquifer;computeSubstance(IIID)Lnet/minecraft/world/level/block/state/BlockState;"),
            index = 3, require = 1)
    private double freshgenerator$grade(int x, int y, int z, double density) {
        VillageTerrainPlan plan = this.freshgenerator$plan;
        return plan == VillageTerrainPlan.EMPTY ? density : plan.density(density, x, y, z);
    }

    @ModifyArg(
            method = "findColumnMaxY",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/world/level/levelgen/Aquifer;computeSubstance(IIID)Lnet/minecraft/world/level/block/state/BlockState;"),
            index = 3, require = 1)
    private static double freshgenerator$gradeMaxY(int x, int y, int z, double density) {
        VillageTerrainPlan plan = VillageTerrainPlan.current();
        return plan == VillageTerrainPlan.EMPTY ? density : plan.density(density, x, y, z);
    }
}
