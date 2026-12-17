package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.tree.FreshWorldConfig;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.placement.AbstractSpreadingStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadType;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.stream.Stream;

/**
 * Keeps each world on one coherent family of structure sets while preserving third-party village
 * additions (e.g. Nature's Spirit) and honoring per-world {@link FreshWorldConfig} settings
 * ({@code yieldStructureSets} and {@code villageFrequencyPercent}).
 */
public final class StructureSets {
    private static final Set<String> NAMES = Set.of("shipwrecks", "ocean_ruins", "ocean_monuments", "villages", "pillager_outposts");
    public static final Identifier FG_VILLAGES_ID = Identifier.parse("freshgenerator:villages");
    public static final Identifier MC_VILLAGES_ID = Identifier.withDefaultNamespace("villages");
    public static final Identifier FG_MONUMENTS_ID = Identifier.parse("freshgenerator:ocean_monuments");
    public static final Identifier MC_MONUMENTS_ID = Identifier.withDefaultNamespace("ocean_monuments");

    private record Context(boolean currentWorld, FreshWorldConfig config) { }
    private static final ThreadLocal<Context> ACTIVE = new ThreadLocal<>();
    private static final Set<StructureSet> ADAPTED_VILLAGE_SETS =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    private StructureSets() { }

    public static void begin(boolean currentWorld, FreshWorldConfig config) {
        ACTIVE.set(new Context(currentWorld, config == null ? FreshWorldConfig.INTENDED : config));
    }

    public static void end() {
        ACTIVE.remove();
    }

    /** Filters raw registry elements before biome matching (must return {@code Holder.Reference} elements only). */
    public static Stream<Holder.Reference<StructureSet>> filter(Stream<Holder.Reference<StructureSet>> sets) {
        Context ctx = ACTIVE.get();
        boolean useFg = ctx != null && ctx.currentWorld && !ctx.config.yieldStructureSets();
        int villageFreq = ctx == null ? 100 : ctx.config.villageFrequencyPercent();
        return sets.filter(h -> {
            var id = h.key().identifier();
            String path = id.getPath();
            if (!NAMES.contains(path)) return true;
            if (path.equals("villages") && villageFreq <= 0) return false;
            String ns = id.getNamespace();
            if (ns.equals("freshgenerator")) return useFg;
            if (ns.equals("minecraft")) return !useFg;
            return true;
        });
    }

    /**
     * Post-processes the filtered {@code List<Holder<StructureSet>>} for {@code ChunkGeneratorStructureState}:
     * 1) Merges any third-party structures injected into {@code minecraft:villages} (such as Nature's Spirit villages)
     *    into active {@code freshgenerator:villages} so modded villages are never lost;
     * 2) Scales village spacing/separation when {@code villageFrequencyPercent != 100}.
     * On a pure default world with no third-party entries in {@code minecraft:villages}, returns {@code list} unchanged.
     */
    public static List<Holder<StructureSet>> adaptList(List<Holder<StructureSet>> list, HolderLookup<StructureSet> lookup) {
        Context ctx = ACTIVE.get();
        if (ctx == null || list.isEmpty()) return list;
        FreshWorldConfig cfg = ctx.config;
        int freqPct = cfg.villageFrequencyPercent();
        if (freqPct <= 0) return list;

        boolean useFg = ctx.currentWorld && !cfg.yieldStructureSets();
        Optional<Holder.Reference<StructureSet>> mcVillagesOpt =
                lookup.get(ResourceKey.create(Registries.STRUCTURE_SET, MC_VILLAGES_ID));

        List<Holder<StructureSet>> out = null;
        for (int i = 0; i < list.size(); i++) {
            Holder<StructureSet> h = list.get(i);
            Identifier keyId = h.unwrapKey().map(ResourceKey::identifier).orElse(null);
            boolean isActiveVillages = (useFg && FG_VILLAGES_ID.equals(keyId))
                    || (!useFg && MC_VILLAGES_ID.equals(keyId));
            if (!isActiveVillages) continue;

            StructureSet base = h.value();
            List<StructureSet.StructureSelectionEntry> mergedEntries = base.structures();
            if (useFg && mcVillagesOpt.isPresent()) {
                mergedEntries = mergeForeignStructures(base.structures(), mcVillagesOpt.get().value().structures());
            }
            StructurePlacement placement = base.placement();
            if (freqPct != FreshWorldConfig.DEF_VILLAGE_FREQ
                    && placement instanceof RandomSpreadStructurePlacement spread) {
                placement = scaleVillageSpread(spread, freqPct);
            }
            if (mergedEntries != base.structures() || placement != base.placement()) {
                if (out == null) out = new ArrayList<>(list);
                StructureSet adapted = new StructureSet(mergedEntries, placement);
                ADAPTED_VILLAGE_SETS.add(adapted);
                out.set(i, Holder.direct(adapted));
            }
        }
        return out == null ? list : List.copyOf(out);
    }

    /** True if {@code holder} is the world's active village set (native, FreshGenerator, or adapted direct holder). */
    public static boolean isVillageSet(Holder<StructureSet> holder) {
        if (holder == null) return false;
        Identifier id = holder.unwrapKey().map(ResourceKey::identifier).orElse(null);
        if (FG_VILLAGES_ID.equals(id) || MC_VILLAGES_ID.equals(id)) return true;
        return holder.isBound() && ADAPTED_VILLAGE_SETS.contains(holder.value());
    }

    private static List<StructureSet.StructureSelectionEntry> mergeForeignStructures(
            List<StructureSet.StructureSelectionEntry> fgEntries,
            List<StructureSet.StructureSelectionEntry> mcEntries) {
        Set<Structure> existing = new HashSet<>();
        for (var e : fgEntries) existing.add(e.structure().value());
        List<StructureSet.StructureSelectionEntry> extra = null;
        for (var e : mcEntries) {
            if (!existing.contains(e.structure().value())) {
                if (extra == null) {
                    extra = new ArrayList<>(fgEntries);
                }
                extra.add(e);
                existing.add(e.structure().value());
            }
        }
        return extra == null ? fgEntries : List.copyOf(extra);
    }

    @SuppressWarnings("deprecation")
    private static RandomSpreadStructurePlacement scaleVillageSpread(RandomSpreadStructurePlacement base, int freqPct) {
        // Density scales as 1 / spacing^2 -> linear spacing scales by 1 / sqrt(freqPct / 100).
        double factor = Math.sqrt(Math.clamp(freqPct, 10, 200) / 100.0);
        int newSpacing = Math.clamp((int) Math.round(base.spacing() / factor), 10, 128);
        int newSeparation = Math.clamp((int) Math.round(base.separation() / factor), 2, newSpacing - 2);
        return new RandomSpreadStructurePlacement(
                Vec3i.ZERO,
                AbstractSpreadingStructurePlacement.FrequencyReductionMethod.DEFAULT,
                freqPct > 100 ? Math.min(1.0f, 0.56f * (float) factor) : 0.56f,
                10387312,
                Optional.empty(),
                newSpacing,
                newSeparation,
                RandomSpreadType.LINEAR);
    }
}
