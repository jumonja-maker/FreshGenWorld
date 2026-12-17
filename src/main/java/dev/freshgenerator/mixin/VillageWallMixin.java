package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.freshgenerator.village.VillageNoiseAccess;
import dev.freshgenerator.village.VillageTerrainPlan;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.NoiseChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Retaining walls of hillside village plots (VillageTerrainPlan.wall): a solid block of the noise fill (NoiseColumn.SOLID,
 * which is null) on the face of a terrace step becomes dry stone. Only the block choice of the fill: the grading itself
 * stays in NoiseChunkVillageMixin. */
@Mixin(NoiseChunk.class)
abstract class VillageWallMixin {
    @WrapOperation(method="prepareColumn",at=@At(value="INVOKE",target="Lnet/minecraft/world/level/levelgen/Aquifer;computeSubstance(IIID)Lnet/minecraft/world/level/block/state/BlockState;"),require=1)
    private BlockState freshgenerator$wall(Aquifer aquifer,int x,int y,int z,double density,Operation<BlockState> original) {
        BlockState state=original.call(aquifer,x,y,z,density);
        if(state!=null)return state;
        VillageTerrainPlan plan=((VillageNoiseAccess)this).freshgenerator$villagePlan();
        if(plan==VillageTerrainPlan.EMPTY || !dev.freshgenerator.underground.FreshWorldSettings.activeOrIntended().villageDetailsEnabled())return null;
        return plan.wall(x,y,z);
    }
}
