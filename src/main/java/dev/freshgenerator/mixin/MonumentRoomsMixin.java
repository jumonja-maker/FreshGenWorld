package dev.freshgenerator.mixin;

import dev.freshgenerator.ocean.MonumentFloor;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.structures.OceanMonumentPieces;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.List;

/** A monument building moves with its rooms. The rooms are not pieces of the structure start: the building keeps them and
 * draws them in its own postProcess, so the native move shifted the shell alone (nothing moved a monument before the
 * deep ocean of the current world, MonumentFloor). */
@Mixin(OceanMonumentPieces.MonumentBuilding.class)
abstract class MonumentRoomsMixin extends StructurePiece {
    @Shadow @Final private List<? extends StructurePiece> childPieces;

    private MonumentRoomsMixin(CompoundTag tag) { super(null, tag); }

    /** The water box of a lowered building keeps its native height above the base (code review 29.11 #3): the native
     * box reaches from the base to Y64 and replaces every block of the 58x58 footprint but water and ice, so on the
     * deep floor it cut a square shaft of 90 blocks through any floor or island slope above the building. Above the
     * native height there is only the sea the box would have made. */
    @ModifyArg(method = "postProcess", at = @At(value = "INVOKE", ordinal = 0, target = "Lnet/minecraft/world/level/levelgen/structure/structures/OceanMonumentPieces$MonumentBuilding;generateWaterBox(Lnet/minecraft/world/level/WorldGenLevel;Lnet/minecraft/world/level/levelgen/structure/BoundingBox;IIIIII)V"), index = 6, require = 1)
    private int freshgenerator$nativeWaterBox(int y1) {
        return boundingBox.minY() < MonumentFloor.NATIVE_BASE ? Math.min(y1, MonumentFloor.NATIVE_WATER_BOX) : y1;
    }

    @Override
    public void move(int x, int y, int z) {
        super.move(x, y, z);
        for (StructurePiece room : childPieces) room.move(x, y, z);
    }
}
