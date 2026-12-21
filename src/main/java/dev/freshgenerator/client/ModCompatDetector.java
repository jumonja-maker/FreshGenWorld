package dev.freshgenerator.client;

import dev.freshgenerator.core.tree.FreshWorldConfig;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * Runtime detector of installed third-party worldgen, biome, structure, tree, weather,
 * and performance mods for the Compatibility tab of {@link FreshWorldEditorScreen}.
 */
public final class ModCompatDetector {
    public enum ModGroup {
        TERRAIN_GENERATOR,
        BIOME_MOD,
        TREE_MOD,
        STRUCTURE_MOD,
        SEASON_SNOW_MOD,
        PERFORMANCE_MOD,
        OVERWORLD_RESOURCE
    }

    public record KnownMod(String modId, String displayName, ModGroup group, String noteKey) { }

    public record DetectedMod(String modId, String displayName, String version, ModGroup group, String noteKey) { }

    private static final List<KnownMod> KNOWN_MODS = List.of(
            // Global Overworld terrain generators
            new KnownMod("tectonic", "Tectonic", ModGroup.TERRAIN_GENERATOR, "worldeditor.freshgenerator.compat.note.terrain"),
            new KnownMod("terralith", "Terralith", ModGroup.TERRAIN_GENERATOR, "worldeditor.freshgenerator.compat.note.terrain"),
            new KnownMod("clifftree", "CliffTree", ModGroup.TERRAIN_GENERATOR, "worldeditor.freshgenerator.compat.note.terrain"),
            new KnownMod("continents", "Continents", ModGroup.TERRAIN_GENERATOR, "worldeditor.freshgenerator.compat.note.terrain"),
            new KnownMod("mr_lithosphere", "Lithosphere", ModGroup.TERRAIN_GENERATOR, "worldeditor.freshgenerator.compat.note.terrain"),
            new KnownMod("lithosphere", "Lithosphere", ModGroup.TERRAIN_GENERATOR, "worldeditor.freshgenerator.compat.note.terrain"),
            new KnownMod("wwoo", "William Wythers' Overhauled Overworld", ModGroup.TERRAIN_GENERATOR, "worldeditor.freshgenerator.compat.note.terrain"),
            new KnownMod("bigglobe", "Big Globe", ModGroup.TERRAIN_GENERATOR, "worldeditor.freshgenerator.compat.note.bigglobe"),

            // Biome & TerraBlender ecosystem mods
            new KnownMod("terrablender", "TerraBlender", ModGroup.BIOME_MOD, "worldeditor.freshgenerator.compat.note.terrablender"),
            new KnownMod("biomesoplenty", "Biomes O' Plenty", ModGroup.BIOME_MOD, "worldeditor.freshgenerator.compat.note.terrablender"),
            new KnownMod("regions_unexplored", "Regions Unexplored", ModGroup.BIOME_MOD, "worldeditor.freshgenerator.compat.note.terrablender"),
            new KnownMod("natures_spirit", "Nature's Spirit", ModGroup.BIOME_MOD, "worldeditor.freshgenerator.compat.note.naturesspirit"),
            new KnownMod("geophilic", "Geophilic", ModGroup.BIOME_MOD, "worldeditor.freshgenerator.compat.note.decor_ok"),
            new KnownMod("ecologics", "Ecologics", ModGroup.BIOME_MOD, "worldeditor.freshgenerator.compat.note.decor_ok"),

            // Tree replacement mods
            new KnownMod("mr_better_trees", "Better Trees", ModGroup.TREE_MOD, "worldeditor.freshgenerator.compat.note.trees"),
            new KnownMod("dynamictrees", "Dynamic Trees", ModGroup.TREE_MOD, "worldeditor.freshgenerator.compat.note.trees"),

            // Structure & village mods
            new KnownMod("t_and_t", "Towns and Towers", ModGroup.STRUCTURE_MOD, "worldeditor.freshgenerator.compat.note.structures"),
            new KnownMod("mr_dungeons_andtaverns", "Dungeons and Taverns", ModGroup.STRUCTURE_MOD, "worldeditor.freshgenerator.compat.note.structures"),
            new KnownMod("ctov", "ChoiceTheorem's Overhauled Village", ModGroup.STRUCTURE_MOD, "worldeditor.freshgenerator.compat.note.structures"),
            new KnownMod("bettervillages", "Better Villages", ModGroup.STRUCTURE_MOD, "worldeditor.freshgenerator.compat.note.structures"),
            new KnownMod("cristellib", "Cristel Lib", ModGroup.STRUCTURE_MOD, "worldeditor.freshgenerator.compat.note.structures"),
            new KnownMod("yungsapi", "YUNG's Structure Mods", ModGroup.STRUCTURE_MOD, "worldeditor.freshgenerator.compat.note.decor_ok"),
            new KnownMod("structory", "Structory", ModGroup.STRUCTURE_MOD, "worldeditor.freshgenerator.compat.note.decor_ok"),
            new KnownMod("tidal_towns", "Tidal Towns", ModGroup.STRUCTURE_MOD, "worldeditor.freshgenerator.compat.note.decor_ok"),
            new KnownMod("explorify", "Explorify", ModGroup.STRUCTURE_MOD, "worldeditor.freshgenerator.compat.note.decor_ok"),
            new KnownMod("moogs_voyager_structures", "Moog's Structures", ModGroup.STRUCTURE_MOD, "worldeditor.freshgenerator.compat.note.decor_ok"),
            new KnownMod("mvs", "Moog's Voyager Structures", ModGroup.STRUCTURE_MOD, "worldeditor.freshgenerator.compat.note.decor_ok"),

            // Seasons & snow mods
            new KnownMod("sereneseasons", "Serene Seasons", ModGroup.SEASON_SNOW_MOD, "worldeditor.freshgenerator.compat.note.seasons"),
            new KnownMod("snowrealmagic", "Snow! Real Magic!", ModGroup.SEASON_SNOW_MOD, "worldeditor.freshgenerator.compat.note.seasons"),

            // Performance & rendering mods (auto-compatible)
            new KnownMod("c2me", "C2ME", ModGroup.PERFORMANCE_MOD, "worldeditor.freshgenerator.compat.note.perf_ok"),
            new KnownMod("distanthorizons", "Distant Horizons", ModGroup.PERFORMANCE_MOD, "worldeditor.freshgenerator.compat.note.perf_ok"),
            new KnownMod("sodium", "Sodium", ModGroup.PERFORMANCE_MOD, "worldeditor.freshgenerator.compat.note.perf_ok"),
            new KnownMod("iris", "Iris Shaders", ModGroup.PERFORMANCE_MOD, "worldeditor.freshgenerator.compat.note.perf_ok"),
            new KnownMod("lithium", "Lithium", ModGroup.PERFORMANCE_MOD, "worldeditor.freshgenerator.compat.note.perf_ok"),
            new KnownMod("noisiumed", "Noisiumed", ModGroup.PERFORMANCE_MOD, "worldeditor.freshgenerator.compat.note.perf_ok"),
            new KnownMod("noisium", "Noisium", ModGroup.PERFORMANCE_MOD, "worldeditor.freshgenerator.compat.note.perf_ok")
    );

    private ModCompatDetector() { }

    // Fabric's mod list stays fixed for the session. Only inspect it on the first editor open.
    private static final class Installed {
        static final List<DetectedMod> MODS = discover();
    }

    public static List<DetectedMod> detectInstalled() {
        return Installed.MODS;
    }

    private static List<DetectedMod> discover() {
        List<DetectedMod> out = new ArrayList<>();
        for (ModContainer mod : FabricLoader.getInstance().getAllMods()) {
            var meta = mod.getMetadata();
            detect(meta.getId(), meta.getName(), meta.getVersion().getFriendlyString(),
                    meta.getProvides(), mod::findPath).ifPresent(out::add);
        }
        out.sort(Comparator.comparing(DetectedMod::group).thenComparing(DetectedMod::displayName));
        return List.copyOf(out);
    }

    static Optional<DetectedMod> detect(String id, String name, String version, Collection<String> provides,
                                        Function<String, Optional<Path>> findPath) {
        if (id.equals("minecraft") || id.equals("freshgenerator") || id.equals("fabricloader") || id.equals("java")) {
            return Optional.empty();
        }
        KnownMod alias = null;
        for (KnownMod known : KNOWN_MODS) {
            if (known.modId().equals(id)) {
                return Optional.of(new DetectedMod(id, known.displayName(), version, known.group(), known.noteKey()));
            }
            if (alias == null && provides.contains(known.modId())) alias = known;
        }
        if (alias != null) {
            return Optional.of(new DetectedMod(alias.modId(), name, version, alias.group(), alias.noteKey()));
        }

        // A bundled file may be shadowed by another data pack. Report it without changing settings.
        try {
            if (findPath.apply("data/minecraft/worldgen/noise_settings/overworld.json")
                    .filter(Files::isRegularFile).isPresent()) {
                return Optional.of(new DetectedMod(id, name, version, ModGroup.OVERWORLD_RESOURCE,
                        "worldeditor.freshgenerator.compat.status.overworld_resource"));
            }
        } catch (RuntimeException unavailable) {
            // An inaccessible optional mod root must not prevent opening the editor.
        }
        return Optional.empty();
    }

    /** This screen edits a draft. An installed mod and an enabled switch do not prove an integration ran. */
    static String status(DetectedMod mod, FreshWorldConfig cfg, List<DetectedMod> installed) {
        return switch (mod.group()) {
            case BIOME_MOD -> switch (mod.modId()) {
                case "terrablender", "biomesoplenty", "regions_unexplored", "natures_spirit" -> {
                    if (installed.stream().noneMatch(entry -> entry.modId().equals("terrablender"))) yield "tb_missing";
                    if (cfg.yieldTerrainToExternalMod()) yield "tb_external";
                    yield cfg.terraBlenderCompatEnabled() ? "tb_pending" : "tb_off";
                }
                default -> "detected";
            };
            case TERRAIN_GENERATOR -> mod.modId().equals("bigglobe") ? "separate"
                    : cfg.yieldTerrainToExternalMod() ? "external" : "local";
            case TREE_MOD -> cfg.dynamicTreesEnabled()
                    && (!cfg.yieldTerrainToExternalMod() || cfg.allowLivingSystemsOnForeignTerrain())
                    ? "tree_overlap" : "tree_off";
            case SEASON_SNOW_MOD -> cfg.snowLineEnabled() ? "snow_overlap" : "snow_off";
            case STRUCTURE_MOD -> cfg.yieldStructureSets() ? "structures_external" : "structures_local";
            case PERFORMANCE_MOD -> "detected";
            case OVERWORLD_RESOURCE -> "overworld_resource";
        };
    }

    public static List<DetectedMod> filterByGroup(List<DetectedMod> mods, ModGroup group) {
        List<DetectedMod> res = new ArrayList<>();
        for (DetectedMod m : mods) {
            if (m.group() == group) res.add(m);
        }
        return res;
    }

    public static String joinNames(List<DetectedMod> mods) {
        if (mods.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < mods.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(mods.get(i).displayName());
        }
        return sb.toString();
    }

    /**
     * Applies recommended non-destructive compatibility switches for detected mods
     * and returns the number of settings changed.
     */
    public static int applyRecommended(FreshWorldConfig.Builder builder, List<DetectedMod> detected) {
        FreshWorldConfig before = builder.build();
        int changes = 0;

        boolean hasExternalTerrain = false;
        boolean hasTerraBlender = false;
        boolean hasTreeReplacement = false;
        boolean hasVillageOverhaul = false;
        boolean hasSeasonSnow = false;

        for (DetectedMod m : detected) {
            switch (m.group()) {
                case TERRAIN_GENERATOR -> {
                    if (!"bigglobe".equals(m.modId())) hasExternalTerrain = true;
                }
                case BIOME_MOD -> {
                    if ("terrablender".equals(m.modId()) || "biomesoplenty".equals(m.modId())
                            || "regions_unexplored".equals(m.modId()) || "natures_spirit".equals(m.modId())) {
                        hasTerraBlender = true;
                    }
                }
                case TREE_MOD -> hasTreeReplacement = true;
                case STRUCTURE_MOD -> {
                    if ("ctov".equals(m.modId()) || "bettervillages".equals(m.modId())) {
                        hasVillageOverhaul = true;
                    }
                }
                case SEASON_SNOW_MOD -> hasSeasonSnow = true;
                case PERFORMANCE_MOD, OVERWORLD_RESOURCE -> { }
            }
        }

        if (hasExternalTerrain && !before.yieldTerrainToExternalMod()) {
            builder.yieldTerrainToExternalMod(true);
            changes++;
        }
        if (hasTerraBlender && !before.terraBlenderCompatEnabled()) {
            builder.terraBlenderCompatEnabled(true);
            changes++;
        }
        if (hasTreeReplacement && before.dynamicTreesEnabled()) {
            builder.dynamicTreesEnabled(false);
            changes++;
        }
        if (hasVillageOverhaul && !before.yieldStructureSets()) {
            builder.yieldStructureSets(true);
            changes++;
        }
        if (hasSeasonSnow && before.snowLineEnabled()) {
            builder.snowLineEnabled(false);
            changes++;
        }
        return changes;
    }
}
