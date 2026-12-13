package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.freshgenerator.village.VillageExpansion;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/** Native 26.4 placement. Only an explicitly scoped second layout influences these choices. */
@Mixin(targets = "net.minecraft.world.level.levelgen.structure.pools.JigsawPlacement$Placer")
abstract class VillageJigsawPlotMixin {
    @Shadow @Final private List<?> pieces;

    @ModifyExpressionValue(method = "tryPlacingChildren", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lnet/minecraft/world/level/levelgen/structure/pools/StructureTemplatePool;"
                    + "getShuffledTemplates(Lnet/minecraft/util/RandomSource;)Ljava/util/List;"), require = 1)
    private List<StructurePoolElement> freshgenerator$preferHomes(List<StructurePoolElement> options,
            @Local(ordinal = 2) BlockPos socket, @Local(ordinal = 0) Direction facing,
            @Local(ordinal = 0) StructurePoolElement parent) {
        return VillageExpansion.prefer(options, pieces, socket, facing, parent);
    }

    @ModifyExpressionValue(method = "tryPlacingChildren", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/phys/shapes/Shapes;joinIsNotEmpty("
                    + "Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/VoxelShape;"
                    + "Lnet/minecraft/world/phys/shapes/BooleanOp;)Z"), require = 1)
    private boolean freshgenerator$spaceWorkshops(boolean blocked,
            @Local(ordinal = 1) StructurePoolElement targetElement, @Local(ordinal = 3) BoundingBox targetBox) {
        return blocked || VillageExpansion.conflicts(targetElement, targetBox, pieces);
    }
}
