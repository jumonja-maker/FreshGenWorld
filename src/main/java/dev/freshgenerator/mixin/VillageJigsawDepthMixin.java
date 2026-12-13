package dev.freshgenerator.mixin;

import dev.freshgenerator.village.VillageExpansion;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** More generations of native children, with the same placement seed and radius. */
@Mixin(JigsawStructure.class)
abstract class VillageJigsawDepthMixin {
    @ModifyArg(method = "findGenerationPoint", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/structure/pools/JigsawPlacement;addPieces("
                    + "Lnet/minecraft/world/level/levelgen/structure/Structure$GenerationContext;"
                    + "Lnet/minecraft/core/Holder;Ljava/util/Optional;ILnet/minecraft/core/BlockPos;ZLjava/util/Optional;"
                    + "Lnet/minecraft/world/level/levelgen/structure/structures/JigsawStructure$MaxDistance;"
                    + "Lnet/minecraft/world/level/levelgen/structure/pools/alias/PoolAliasLookup;"
                    + "Lnet/minecraft/world/level/levelgen/structure/pools/DimensionPadding;"
                    + "Lnet/minecraft/world/level/levelgen/structure/templatesystem/LiquidSettings;)Ljava/util/Optional;"),
            index = 3, require = 1)
    private int freshgenerator$villageDepth(int vanilla) {
        return VillageExpansion.depth(vanilla);
    }
}
