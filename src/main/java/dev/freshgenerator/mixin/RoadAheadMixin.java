package dev.freshgenerator.mixin;

import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.hydrology.HydrologyDensity;
import dev.freshgenerator.road.RoadNetwork;
import net.minecraft.core.HolderGetter;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import java.util.concurrent.CompletableFuture;

/** The roads that may cover a chunk are planned ahead when the chunk gets its structure starts (RoadNetwork.ahead, code
 * audit 01.12 V-3: they were planned by its decoration, a synchronous stage). Only in a world whose road network exists
 * already (created by the first decoration) and with structures on; nothing is written. */
@Mixin(ChunkGenerator.class)
abstract class RoadAheadMixin {
    @Inject(method = "createStructures", at = @At("TAIL"))
    private void freshgenerator$planRoadsAhead(HolderGetter.Provider registries, ChunkGeneratorStructureState structures, StructureManager manager,
                                               ChunkAccess chunk, StructureTemplateManager templates, ResourceKey<Level> level,
                                               CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        if (!((Object) this instanceof NoiseBasedChunkGenerator noise) || !manager.shouldGenerateStructures()) return;
        RandomState state = structures.randomState();
        if (!dev.freshgenerator.underground.FreshWorldSettings.of(state).villageRoadsEnabled()) return;
        RoadNetwork roads = RoadNetwork.existing(state);
        if (roads == null) return;
        HydroField field = HydrologyDensity.field(state, noise.generatorSettings().value());
        if (field == null) return;
        roads.ahead(state, field, chunk.getPos().x(), chunk.getPos().z());
    }
}
