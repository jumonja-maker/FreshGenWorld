package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.village.VillageDetails;
import dev.freshgenerator.village.VillageHousing;
import dev.freshgenerator.hydrology.HydrologyDensity;
import dev.freshgenerator.hydrology.VillageWater;
import dev.freshgenerator.road.RoadNetwork;
import dev.freshgenerator.village.VillageTerrainPlan;
import net.minecraft.core.Holder;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import org.spongepowered.asm.mixin.Mixin;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import java.util.function.Predicate;

/** No building over the water of the drainage network or the sea (current world only; VillageWater): a house over a
 * river cut it in two (user request 24.11), paths and houses stood on the ice of a frozen lake (audit 23.11 and FG3-06,
 * seed 31337 X-3560 Z-2520), an outpost stood in a lake and igloos on lake ice (audit 25.11 S-1). Streets keep the
 * native plank rule over water, dead-end piers go. The road planner builds its village plans through the same method,
 * so roads lead to the villages the world really has. Uses a single {@code @WrapMethod} so a pre-planned village handed
 * over by {@code RoadNetwork.takePending} returns directly without running {@code VillageWater.filter} twice. */
@Mixin(Structure.class)
abstract class VillageWaterMixin {
    @WrapMethod(method = "generate")
    private StructureStart freshgenerator$plannedAndFiltered(Holder<Structure> structure, ResourceKey<Level> level,
                                                             net.minecraft.core.HolderGetter.Provider registries,
                                                             ChunkGenerator generator, BiomeSource biomes, Climate.Sampler sampler,
                                                             RandomState state, StructureTemplateManager templates, long seed,
                                                             ChunkPos pos, LevelHeightAccessor height, Predicate<Holder<Biome>> valid,
                                                             Operation<StructureStart> original) {
        if (!(generator instanceof NoiseBasedChunkGenerator noise)) {
            return original.call(structure, level, registries, generator, biomes, sampler, state, templates, seed, pos, height, valid);
        }
        String id = structure.unwrapKey().map(k -> k.identifier().toString()).orElse("");
        boolean village = VillageTerrainPlan.villageId(id);
        if (village && !RoadNetwork.checkingBase()) {
            RoadNetwork roads = RoadNetwork.existing(state);
            if (roads != null) {
                StructureStart planned = roads.takePending(structure, pos);
                if (planned != null) return planned;
            }
        }
        StructureStart start = original.call(structure, level, registries, generator, biomes, sampler, state, templates, seed, pos, height, valid);
        if (start == null || start.getPieces().isEmpty()) return start;
        if (!village && !VillageWater.surfaceId(id)) return start;
        HydroField field = HydrologyDensity.field(state, noise.generatorSettings().value());
        if (field == null) return start;
        if (!village) return VillageWater.filterSurface(start, field, id);
        StructureStart out = VillageWater.filter(start, field);
        if (out == null || out.getPieces().isEmpty() || RoadNetwork.checkingBase()) return out;
        RoadNetwork roads = RoadNetwork.existing(state);
        var cfg = dev.freshgenerator.underground.FreshWorldSettings.of(state);
        var sizeMode = cfg.villageSizeMode();
        int tier = switch (sizeMode) {
            case VANILLA -> 0;
            case COMPACT -> roads == null ? 0 : Math.min(1, roads.villageTier(state, field, pos));
            case INTENDED -> roads == null ? 0 : roads.villageTier(state, field, pos);
            case METROPOLIS -> {
                int baseTier = roads == null ? 1 : roads.villageTier(state, field, pos);
                yield baseTier >= 1 ? 3 : 2;
            }
        };
        if (tier > 0) {
            StructureStart larger = dev.freshgenerator.village.VillageExpansion.expand(out, tier, field,
                    () -> original.call(structure, level, registries, generator, biomes, sampler, state, templates, seed, pos, height, valid));
            if (larger == out) tier = 0;
            out = larger;
        }
        int markTier = Math.min(2, tier);
        // Capacity and safety concern only accepted villages, never the expansion trial.
        if (VillageHousing.managed(out)) {
            out = VillageHousing.assign(out, templates);
            if (cfg.villageDetailsEnabled()) {
                VillageDetails.mark(out, markTier);
            }
        }
        if (roads != null && !RoadNetwork.isPlanning()) roads.record(structure, out.getChunkPos(), out);
        return out;
    }
}
