package dev.freshgenerator.mixin;

import dev.freshgenerator.ocean.MonumentFloor;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePiecesBuilder;
import net.minecraft.world.level.levelgen.structure.structures.OceanMonumentStructure;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Ocean monuments on the deep sea floor of the current world (MonumentFloor): lowered when generated, and rebuilt on load
 * at the height they were saved with (the native rebuild puts a fresh building at Y39). */
@Mixin(OceanMonumentStructure.class)
abstract class MonumentFloorMixin {
    @Inject(method = "generatePieces", at = @At("TAIL"), require = 1)
    private static void freshgenerator$onTheFloor(StructurePiecesBuilder builder, Structure.GenerationContext context, CallbackInfo ci) {
        int dy = MonumentFloor.offset(context);
        if (dy != 0) builder.offsetPiecesVertically(dy);
    }

    @Inject(method = "regeneratePiecesAfterLoad", at = @At("RETURN"), require = 1)
    private static void freshgenerator$savedHeight(ChunkPos pos, long seed, PiecesContainer saved, CallbackInfoReturnable<PiecesContainer> cir) {
        PiecesContainer rebuilt = cir.getReturnValue();
        if (rebuilt == saved || saved.pieces().isEmpty() || rebuilt.pieces().isEmpty()) return;
        int dy = saved.pieces().get(0).getBoundingBox().minY() - rebuilt.pieces().get(0).getBoundingBox().minY();
        if (dy != 0) for (StructurePiece p : rebuilt.pieces()) p.move(0, dy, 0);
    }
}
