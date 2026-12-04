package dev.freshgenerator.mixin;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** A structure template palette fills its block lists lazily into a plain HashMap (Palette.blocks, and through it the
 * jigsaw list of Palette.jigsaws: Maps.newHashMap and computeIfAbsent in 26.3). The native structure starts run one at a
 * time, but the village planner of the roads (RoadNetwork.prefetch) builds several villages side by side from the same
 * templates: two first calls filled one map at once and one of them failed with a ConcurrentModificationException - the
 * village plan was skipped, and the road with it (13 lab logs 28-30.11, "village plan for village roads failed"). A
 * concurrent map makes the fill safe for every caller; the lists are the same. */
@Mixin(StructureTemplate.Palette.class)
abstract class TemplatePaletteMixin {
    @Shadow @Final @Mutable private Map<Block, List<StructureTemplate.StructureBlockInfo>> cache;

    @Inject(method = "<init>", at = @At("RETURN"), require = 1)
    private void freshgenerator$concurrentCache(List<StructureTemplate.StructureBlockInfo> blocks, CallbackInfo ci) {
        this.cache = new ConcurrentHashMap<>();
    }
}
