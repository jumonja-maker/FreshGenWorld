package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.freshgenerator.village.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.NoiseChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import java.util.Objects;

@Mixin(NoiseChunk.class)
abstract class NoiseChunkVillageMixin implements VillageNoiseAccess {
    @Unique private VillageTerrainPlan freshgenerator$plan=VillageTerrainPlan.EMPTY;
    @Override public VillageTerrainPlan freshgenerator$villagePlan(){return freshgenerator$plan;}
    @Override public void freshgenerator$villagePlan(VillageTerrainPlan plan){freshgenerator$plan=Objects.requireNonNull(plan);}

    @WrapOperation(method="prepareColumn",at=@At(value="INVOKE",target="Lnet/minecraft/world/level/levelgen/Aquifer;computeSubstance(IIID)Lnet/minecraft/world/level/block/state/BlockState;"),require=1)
    private BlockState freshgenerator$grade(Aquifer aquifer,int x,int y,int z,double density,Operation<BlockState> original) {
        return original.call(aquifer,x,y,z,this.freshgenerator$plan.density(density,x,y,z));
    }

    @WrapOperation(method="findColumnMaxY",at=@At(value="INVOKE",target="Lnet/minecraft/world/level/levelgen/Aquifer;computeSubstance(IIID)Lnet/minecraft/world/level/block/state/BlockState;"),require=1)
    private static BlockState freshgenerator$gradeMaxY(Aquifer aquifer,int x,int y,int z,double density,Operation<BlockState> original) {
        return original.call(aquifer,x,y,z,VillageTerrainPlan.current().density(density,x,y,z));
    }
}
