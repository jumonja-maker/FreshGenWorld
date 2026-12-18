package dev.freshgenerator.mixin;

import com.mojang.datafixers.util.Either;
import dev.freshgenerator.tree.StructureTrees;
import dev.freshgenerator.tree.VillageOak;
import dev.freshgenerator.underground.FreshWorld;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.level.levelgen.structure.templatesystem.LiquidSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Abandoned villages skip the residents and lighting pass, so handle the actual template here. */
@Mixin(SinglePoolElement.class)
abstract class VillageOakMixin {
    @Shadow @Final protected Either<Identifier, StructureTemplate> template;

    @Inject(method = "place", at = @At("RETURN"), require = 1)
    private void freshgenerator$meetingOak(StructureTemplateManager manager, WorldGenLevel level,
            StructureManager structures, ChunkGenerator generator, BlockPos origin, BlockPos pivot, Rotation rotation,
            BoundingBox bounds, RandomSource random, LiquidSettings liquids, boolean keepJigsaws,
            CallbackInfoReturnable<Boolean> result) {
        if (!result.getReturnValue() || !FreshWorld.is(generator)
                || !dev.freshgenerator.underground.FreshWorldSettings.supportsLivingTrees(level, generator)) return;
        var id = template.left().orElse(null);
        if (VillageOak.matches(id)) {
            if (!VillageOak.replace(level, origin, rotation, bounds, id.getPath().contains("/zombie/"))) {
                VillageOak.unpersistCrown(level, origin, rotation, bounds);
            }
        } else if (StructureTrees.matches(id)) {
            StructureTrees.replace(manager.get(id).orElse(null), level, origin, rotation, bounds);
        }
    }
}

