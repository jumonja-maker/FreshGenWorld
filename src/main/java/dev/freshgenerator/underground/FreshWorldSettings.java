package dev.freshgenerator.underground;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.freshgenerator.core.tree.FreshWorldConfig;
import dev.freshgenerator.core.tree.FreshWorldConfig.DecorCategory;
import dev.freshgenerator.core.tree.FreshWorldConfig.VillageSizeMode;
import dev.freshgenerator.core.tree.TreeSpecies;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.LinkOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * Per-world persistence and O(1) lookup of {@link FreshWorldConfig}.
 *
 * <p>Each world owns its isolated {@code <worldRoot>/freshgenerator_world.json}.
 * Existing saves without that file (or untouched new worlds) receive {@link FreshWorldConfig#INTENDED}.
 * Dedicated headless servers creating a new world optionally inherit {@code config/freshgenerator_world_default.json}
 * when present, and immediately persist a copy into {@code <worldRoot>/freshgenerator_world.json} so later config
 * edits never mutate already-created worlds.
 */
public final class FreshWorldSettings {
    private static final Logger LOG = LoggerFactory.getLogger("FreshGenerator");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    public static final String SERVER_DEFAULT_TEMPLATE = "freshgenerator_world_default.json";
    private static final String FLOWERS_DISABLED = "freshgenerator_flowers.disabled";
    public static final long MAX_CONFIG_BYTES = 2L * 1024L * 1024L;

    /** Implemented by {@code RandomStateFrostMixin} for lock-free O(1) per-world config lookup. */
    public interface StateHolder {
        FreshWorldConfig freshgenerator$worldConfig();
        void freshgenerator$setWorldConfig(FreshWorldConfig config);
    }

    /** Implemented by {@code MinecraftServerWorldConfigMixin}. */
    public interface ServerHolder {
        FreshWorldConfig freshgenerator$worldConfig();
        FreshWorldConfig freshgenerator$ensureLoaded();
    }

    /** Active server during {@code MinecraftServer.createLevels()} so {@code RandomState.createForGenerator} captures it. */
    private static final ThreadLocal<FreshWorldConfig> CREATING_SERVER_CONFIG = new ThreadLocal<>();
    /** Fallback reference to the running server's config (for hooks without direct RandomState/ServerLevel parameter). */
    private static volatile FreshWorldConfig activeServerConfig = FreshWorldConfig.INTENDED;

    private FreshWorldSettings() { }

    public static FreshWorldConfig enterServerCreation(FreshWorldConfig cfg) {
        FreshWorldConfig prev = CREATING_SERVER_CONFIG.get();
        CREATING_SERVER_CONFIG.set(cfg == null ? FreshWorldConfig.INTENDED : cfg);
        activeServerConfig = cfg == null ? FreshWorldConfig.INTENDED : cfg;
        return prev;
    }

    public static void leaveServerCreation(FreshWorldConfig prev) {
        if (prev == null) CREATING_SERVER_CONFIG.remove();
        else CREATING_SERVER_CONFIG.set(prev);
    }

    public static void setActiveServerConfig(FreshWorldConfig cfg) {
        activeServerConfig = cfg == null ? FreshWorldConfig.INTENDED : cfg;
    }

    public static void clearOnStop() {
        CREATING_SERVER_CONFIG.remove();
        activeServerConfig = FreshWorldConfig.INTENDED;
    }

    /** Captures the enclosing server's config when {@code RandomState} is constructed. */
    public static FreshWorldConfig captureForNewRandomState() {
        FreshWorldConfig tl = CREATING_SERVER_CONFIG.get();
        return tl != null ? tl : activeServerConfig;
    }

    public static FreshWorldConfig of(RandomState state) {
        if ((Object) state instanceof StateHolder h) {
            FreshWorldConfig cfg = h.freshgenerator$worldConfig();
            if (cfg != null) return cfg;
        }
        return FreshWorldConfig.INTENDED;
    }

    public static FreshWorldConfig of(MinecraftServer server) {
        if (server instanceof ServerHolder h) {
            FreshWorldConfig cfg = h.freshgenerator$ensureLoaded();
            if (cfg != null) return cfg;
        }
        return activeServerConfig;
    }

    public static FreshWorldConfig of(ServerLevel level) {
        if (level == null) return FreshWorldConfig.INTENDED;
        FreshWorldConfig fromServer = of(level.getServer());
        if (fromServer != null) return fromServer;
        return of(level.getChunkSource().randomState());
    }

    public static FreshWorldConfig of(WorldGenLevel level) {
        if (level == null) return FreshWorldConfig.INTENDED;
        if (level instanceof ServerLevel sl) return of(sl);
        if (level instanceof WorldGenRegion region) return of(region.getLevel());
        return of(level.getLevel());
    }

    public static FreshWorldConfig of(LevelReader reader) {
        if (reader instanceof ServerLevel sl) return of(sl);
        if (reader instanceof WorldGenLevel wgl) return of(wgl);
        return activeServerConfig;
    }

    public static FreshWorldConfig activeOrIntended() {
        FreshWorldConfig tl = CREATING_SERVER_CONFIG.get();
        return tl != null ? tl : activeServerConfig;
    }

    /**
     * Whether FreshGenerator's living dynamic tree runtime should operate in this Overworld:
     * true either on native FreshGenWorld terrain when dynamicTreesEnabled is true,
     * OR on a foreign Overworld generator (Tectonic / Terralith / Continents / Lithosphere / Vanilla)
     * when the player enabled yieldTerrainToExternalMod + allowLivingSystemsOnForeignTerrain + dynamicTreesEnabled.
     */
    public static boolean supportsLivingTrees(ServerLevel level, ChunkGenerator generator) {
        if (level == null || level.dimension() != Level.OVERWORLD) return false;
        FreshWorldConfig cfg = of(level);
        if (!cfg.dynamicTreesEnabled()) return false;
        if (FreshWorld.is(generator)) return true;
        return cfg.yieldTerrainToExternalMod() && cfg.allowLivingSystemsOnForeignTerrain();
    }

    public static boolean supportsLivingTrees(WorldGenLevel level, ChunkGenerator generator) {
        if (level == null) return false;
        return supportsLivingTrees(level.getLevel(), generator);
    }

    // ---- File Persistence (<worldRoot>/freshgenerator_world.json) ----

    public static Path worldConfigFile(Path worldRoot) {
        return worldRoot.resolve(FreshWorldConfig.FILE_NAME);
    }

    /**
     * Resolves the world root directory from the path passed into
     * {@code CreateWorldScreen.createTempDataPackDirFromExistingWorld} (normally {@code <worldRoot>/datapacks}).
     * Null-safe for filesystem roots and distinguishes a world literally named {@code "datapacks"}.
     */
    public static Path resolveWorldRootFromRecreatePath(Path inputPath) {
        if (inputPath == null) return null;
        Path fileName = inputPath.getFileName();
        if (fileName != null && "datapacks".equals(fileName.toString())) {
            Path parent = inputPath.getParent();
            if (parent != null && hasWorldMarkers(parent)) {
                return parent;
            }
            if (hasWorldMarkers(inputPath)) {
                return inputPath;
            }
            return parent != null ? parent : inputPath;
        }
        return inputPath;
    }

    private static boolean hasWorldMarkers(Path dir) {
        return Files.isRegularFile(worldConfigFile(dir))
                || Files.isRegularFile(dir.resolve("level.dat"))
                || Files.isRegularFile(dir.resolve("level.dat_old"));
    }

    /** Outcome of attempting to materialize {@code config/freshgenerator_world_default.json} into a new world. */
    public enum AdoptResult {
        ADOPTED,
        ALREADY_EXISTS,
        NO_TEMPLATE,
        INVALID_TEMPLATE,
        FAILED
    }

    /** Read-only with respect to the flower choice, including when preparing a new world via Re-create. */
    public static FreshWorldConfig loadForWorld(Path worldRoot, boolean dedicatedServer) {
        if (worldRoot == null) return FreshWorldConfig.INTENDED;
        FreshWorldConfig config = readConfig(worldConfigFile(worldRoot));
        if (config.flowersEnabled() && flowersLockedOff(worldRoot)) {
            return config.toBuilder().flowersEnabled(false).build();
        }
        return config;
    }

    private static boolean flowersLockedOff(Path root) {
        return Files.exists(root.resolve(FLOWERS_DISABLED), LinkOption.NOFOLLOW_LINKS);
    }

    /** Commit only when the server owns the world, before any chunks are generated.
     * A template reset or missing JSON must never start new colonies in an opted-out world. */
    public static FreshWorldConfig loadForServer(Path root, boolean dedicatedServer) {
        FreshWorldConfig config = loadForWorld(root, dedicatedServer);
        if (!config.flowersEnabled() && !flowersLockedOff(root)) {
            try {
                Files.createFile(root.resolve(FLOWERS_DISABLED));
            } catch (FileAlreadyExistsException ignored) {
                // Another loader has already recorded the same decision.
            } catch (IOException e) {
                throw new IllegalStateException("Cannot persist the disabled flower system in " + root, e);
            }
        }
        return config;
    }

    private static FreshWorldConfig readConfig(Path file) {
        if (Files.isRegularFile(file)) {
            try {
                long size = Files.size(file);
                if (size > MAX_CONFIG_BYTES) {
                    throw new IOException("Config file exceeds " + MAX_CONFIG_BYTES + " bytes (" + size + ")");
                }
                String raw = Files.readString(file, StandardCharsets.UTF_8);
                return fromJson(raw, FreshWorldConfig.VILLAGE_FORMULA_LEGACY);
            } catch (Exception e) {
                backupCorruptConfig(file);
                LOG.error("FreshGenerator: failed to read {}, backed up if possible and falling back to default: {}", file, e.toString());
                return FreshWorldConfig.INTENDED;
            }
        }
        return FreshWorldConfig.INTENDED;
    }

    /**
     * Adopts {@code config/freshgenerator_world_default.json} into {@code <worldRoot>/freshgenerator_world.json}
     * for a brand-new dedicated server world (called from {@code DedicatedServerTemplateMixin} when
     * {@code hasWorldData()} returns {@code false}). Never overwrites an existing personal world config.
     */
    public static AdoptResult adoptDedicatedTemplateIfNew(Path worldRoot) {
        if (worldRoot == null) return AdoptResult.FAILED;
        Path tpl;
        try {
            tpl = FabricLoader.getInstance().getConfigDir().resolve(SERVER_DEFAULT_TEMPLATE);
        } catch (Throwable t) {
            return AdoptResult.NO_TEMPLATE;
        }
        return adoptDedicatedTemplateIfNew(worldRoot, tpl);
    }

    /**
     * NTFS/POSIX-safe atomic adoption of a dedicated server template without ever overwriting an existing
     * {@code <worldRoot>/freshgenerator_world.json} (even corrupt or racing files).
     */
    public static AdoptResult adoptDedicatedTemplateIfNew(Path worldRoot, Path templatePath) {
        if (worldRoot == null) return AdoptResult.FAILED;
        if (templatePath == null || !Files.isRegularFile(templatePath)) return AdoptResult.NO_TEMPLATE;
        Path target = worldConfigFile(worldRoot);
        if (Files.exists(target)) return AdoptResult.ALREADY_EXISTS;

        FreshWorldConfig adopted;
        try {
            long size = Files.size(templatePath);
            if (size <= 0L || size > MAX_CONFIG_BYTES) {
                LOG.warn("FreshGenerator: ignoring dedicated-server template {} with invalid size ({} bytes)", templatePath, size);
                return AdoptResult.INVALID_TEMPLATE;
            }
            String raw = Files.readString(templatePath, StandardCharsets.UTF_8);
            if (raw.isBlank()) {
                LOG.warn("FreshGenerator: ignoring blank dedicated-server template {}", templatePath);
                return AdoptResult.INVALID_TEMPLATE;
            }
            JsonElement parsed = JsonParser.parseString(raw);
            if (parsed == null || !parsed.isJsonObject()) {
                LOG.warn("FreshGenerator: ignoring non-object dedicated-server template {}", templatePath);
                return AdoptResult.INVALID_TEMPLATE;
            }
            adopted = fromJson(raw, FreshWorldConfig.VILLAGE_FORMULA_EXACT);
        } catch (Exception e) {
            LOG.warn("FreshGenerator: failed to parse dedicated-server template {}: {}", templatePath, e.toString());
            return AdoptResult.INVALID_TEMPLATE;
        }

        String serialized = toJson(adopted);
        Path tmp = null;
        try {
            Files.createDirectories(worldRoot);
            tmp = Files.createTempFile(worldRoot, FreshWorldConfig.FILE_NAME + ".", ".tmp");
            Files.writeString(tmp, serialized, StandardCharsets.UTF_8);
            try {
                // Atomic hardlink fails with FileAlreadyExistsException on both NTFS and POSIX if target exists!
                Files.createLink(target, tmp);
                LOG.info("FreshGenerator: adopted dedicated-server template {} into {}", templatePath.getFileName(), target.toAbsolutePath().normalize());
                return AdoptResult.ADOPTED;
            } catch (FileAlreadyExistsException exists) {
                return AdoptResult.ALREADY_EXISTS;
            } catch (UnsupportedOperationException | SecurityException unsupported) {
                try {
                    Files.writeString(target, serialized, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
                    LOG.info("FreshGenerator: adopted dedicated-server template {} into {}", templatePath.getFileName(), target.toAbsolutePath().normalize());
                    return AdoptResult.ADOPTED;
                } catch (FileAlreadyExistsException exists) {
                    return AdoptResult.ALREADY_EXISTS;
                }
            }
        } catch (IOException e) {
            LOG.warn("FreshGenerator: failed to publish dedicated-server template into {}: {}", worldRoot, e.toString());
            return AdoptResult.FAILED;
        } finally {
            if (tmp != null) {
                try { Files.deleteIfExists(tmp); } catch (IOException ignored) { }
            }
        }
    }

    private static void backupCorruptConfig(Path file) {
        try {
            if (Files.size(file) > MAX_CONFIG_BYTES) return;
            Path backup = file.resolveSibling(file.getFileName().toString() + ".corrupt");
            if (!Files.exists(backup)) {
                Files.copy(file, backup);
            }
        } catch (IOException ignored) {
        }
    }

    /** Publish only a complete config which survives the same read path as server startup. */
    public static boolean saveToWorld(Path worldRoot, FreshWorldConfig config) {
        if (worldRoot == null || config == null) return false;
        if (config.flowersEnabled() && flowersLockedOff(worldRoot)) return false;
        return saveValidated(worldConfigFile(worldRoot), toJson(config),
                json -> config.equals(fromJson(json, FreshWorldConfig.VILLAGE_FORMULA_LEGACY)));
    }

    /** Common commit protocol for the world and particle settings. Temporary files share
     * the target's filesystem. Neither malformed output nor a blocked path replaces a good file. */
    public static boolean saveValidated(Path target, String json, Predicate<String> verify) {
        if (target == null) return false;
        Path tmp = null;
        try {
            Path parent = target.toAbsolutePath().getParent();
            Files.createDirectories(parent);
            // Do not replace directories or follow a world-supplied link.
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)
                    && !Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("Not a regular config file: " + target);
            }
            tmp = Files.createTempFile(parent, target.getFileName() + ".", ".tmp");
            Files.writeString(tmp, json, StandardCharsets.UTF_8, StandardOpenOption.TRUNCATE_EXISTING);
            if (Files.size(tmp) > MAX_CONFIG_BYTES || !verify.test(Files.readString(tmp))) {
                throw new IOException("Config failed readback");
            }
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                replaceWithBackup(tmp, target);
            }
            return true;
        } catch (IOException | RuntimeException e) {
            LOG.warn("FreshGenerator: failed to save config {}: {}", target, e.toString());
            return false;
        } finally {
            discardTemporary(tmp);
        }
    }

    /** Keep the backup for manual recovery if a non-atomic provider also fails to restore it. */
    static void replaceWithBackup(Path tmp, Path target) throws IOException {
        if (Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) {
            Files.move(tmp, target);
            return;
        }
        Path backup = Files.createTempFile(target.toAbsolutePath().getParent(), target.getFileName() + ".", ".bak");
        boolean keepBackup = false;
        try {
            Files.copy(target, backup, StandardCopyOption.REPLACE_EXISTING);
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException | RuntimeException failure) {
                try {
                    if (Files.notExists(target) || Files.mismatch(backup, target) != -1) {
                        Files.copy(backup, target, StandardCopyOption.REPLACE_EXISTING);
                    }
                } catch (IOException | RuntimeException restoreFailure) {
                    keepBackup = true;
                    failure.addSuppressed(restoreFailure);
                    LOG.error("FreshGenerator: retained original config at {}", backup, restoreFailure);
                }
                throw failure;
            }
        } finally {
            if (!keepBackup) discardTemporary(backup);
        }
    }

    private static void discardTemporary(Path file) {
        if (file == null) return;
        try {
            Files.deleteIfExists(file);
        } catch (IOException | SecurityException cleanup) {
            LOG.warn("FreshGenerator: could not remove temporary file {}", file, cleanup);
        }
    }

    // ---- JSON Serialization / Deserialization ----

    public static String toJson(FreshWorldConfig cfg) {
        JsonObject root = new JsonObject();
        root.addProperty("schemaVersion", 1);
        root.addProperty("preset", cfg.isIntendedDefault() ? "intended" : "custom");

        JsonObject terrain = new JsonObject();
        terrain.addProperty("mountainsEnabled", cfg.mountainsEnabled());
        terrain.addProperty("mountainScalePercent", cfg.mountainScalePercent());
        terrain.addProperty("foothillScalePercent", cfg.foothillScalePercent());
        terrain.addProperty("reliefContrastPercent", cfg.reliefContrastPercent());
        terrain.addProperty("softTopCompression", cfg.softTopCompression());
        terrain.addProperty("surfaceFloodingBlocks", cfg.surfaceFloodingBlocks());
        terrain.addProperty("hydrologyEnabled", cfg.hydrologyEnabled());
        root.add("terrain", terrain);

        JsonObject climate = new JsonObject();
        climate.addProperty("temperatureOffsetCentis", cfg.temperatureOffsetCentis());
        climate.addProperty("moistureOffsetCentis", cfg.moistureOffsetCentis());
        climate.addProperty("climateScalePercent", cfg.climateScalePercent());
        climate.addProperty("climateStretchXPercent", cfg.climateStretchXPercent());
        climate.addProperty("climateStretchZPercent", cfg.climateStretchZPercent());
        climate.addProperty("altitudeCoolingPercent", cfg.altitudeCoolingPercent());
        climate.addProperty("snowLineOffsetBlocks", cfg.snowLineOffsetBlocks());
        root.add("climate", climate);

        JsonObject trees = new JsonObject();
        trees.addProperty("dynamicTreesEnabled", cfg.dynamicTreesEnabled());
        trees.addProperty("treeHeightPercent", cfg.treeHeightPercent());
        trees.addProperty("treeLiveGrowthEnabled", cfg.treeLiveGrowthEnabled());
        trees.addProperty("treeSelfSeedingEnabled", cfg.treeSelfSeedingEnabled());
        JsonObject speciesObj = new JsonObject();
        for (TreeSpecies sp : TreeSpecies.values()) {
            speciesObj.addProperty(sp.id(), cfg.speciesPopulationPercent(sp));
        }
        trees.add("speciesPopulationPercent", speciesObj);
        root.add("trees", trees);

        JsonObject villages = new JsonObject();
        villages.addProperty("villageSizeMode", cfg.villageSizeMode().id());
        villages.addProperty("villageFrequencyPercent", cfg.villageFrequencyPercent());
        villages.addProperty("villageSpreadFormulaVersion", cfg.villageSpreadFormulaVersion());
        villages.addProperty("villageRoadsEnabled", cfg.villageRoadsEnabled());
        villages.addProperty("villageDetailsEnabled", cfg.villageDetailsEnabled());
        root.add("villages", villages);

        JsonObject biomes = new JsonObject();
        biomes.addProperty("geologyOresEnabled", cfg.geologyOresEnabled());
        biomes.addProperty("fgLandBiomesEnabled", cfg.fgLandBiomesEnabled());
        biomes.addProperty("fgCaveBiomesEnabled", cfg.fgCaveBiomesEnabled());
        biomes.addProperty("flowersEnabled", cfg.flowersEnabled());
        JsonObject disabledDecor = new JsonObject();
        for (var entry : cfg.disabledBiomeDecorMasks().entrySet()) {
            int mask = entry.getValue();
            if (mask == 0) continue;
            JsonArray arr = new JsonArray();
            for (DecorCategory cat : DecorCategory.values()) {
                if ((mask & cat.bit()) != 0) arr.add(cat.id());
            }
            disabledDecor.add(entry.getKey(), arr);
        }
        biomes.add("disabledBiomeDecor", disabledDecor);
        root.add("biomesAndOres", biomes);

        JsonObject compat = new JsonObject();
        compat.addProperty("yieldTerrainToExternalMod", cfg.yieldTerrainToExternalMod());
        compat.addProperty("allowLivingSystemsOnForeignTerrain", cfg.allowLivingSystemsOnForeignTerrain());
        compat.addProperty("terraBlenderCompatEnabled", cfg.terraBlenderCompatEnabled());
        compat.addProperty("yieldStructureSets", cfg.yieldStructureSets());
        compat.addProperty("snowLineEnabled", cfg.snowLineEnabled());
        root.add("compatibility", compat);

        return GSON.toJson(root);
    }

    public static FreshWorldConfig fromJson(String jsonText) {
        return fromJson(jsonText, FreshWorldConfig.VILLAGE_FORMULA_LEGACY);
    }

    public static FreshWorldConfig fromJson(String jsonText, int defaultVillageFormulaVersion) {
        int fallbackFormula = defaultVillageFormulaVersion == FreshWorldConfig.VILLAGE_FORMULA_LEGACY
                ? FreshWorldConfig.VILLAGE_FORMULA_LEGACY
                : FreshWorldConfig.VILLAGE_FORMULA_EXACT;
        if (jsonText == null || jsonText.isBlank()) return FreshWorldConfig.INTENDED;
        JsonElement parsed = JsonParser.parseString(jsonText);
        if (!parsed.isJsonObject()) return FreshWorldConfig.INTENDED;
        JsonObject root = parsed.getAsJsonObject();
        FreshWorldConfig.Builder b = new FreshWorldConfig.Builder();
        b.villageSpreadFormulaVersion = fallbackFormula;

        if (root.has("terrain") && root.get("terrain").isJsonObject()) {
            JsonObject t = root.getAsJsonObject("terrain");
            b.mountainsEnabled = bool(t, "mountainsEnabled", b.mountainsEnabled);
            b.mountainScalePercent = integer(t, "mountainScalePercent", b.mountainScalePercent);
            b.foothillScalePercent = integer(t, "foothillScalePercent", b.foothillScalePercent);
            b.reliefContrastPercent = integer(t, "reliefContrastPercent", b.reliefContrastPercent);
            b.softTopCompression = bool(t, "softTopCompression", b.softTopCompression);
            b.surfaceFloodingBlocks = integer(t, "surfaceFloodingBlocks", b.surfaceFloodingBlocks);
            b.hydrologyEnabled = bool(t, "hydrologyEnabled", b.hydrologyEnabled);
        }

        if (root.has("climate") && root.get("climate").isJsonObject()) {
            JsonObject c = root.getAsJsonObject("climate");
            b.temperatureOffsetCentis = integer(c, "temperatureOffsetCentis", b.temperatureOffsetCentis);
            b.moistureOffsetCentis = integer(c, "moistureOffsetCentis", b.moistureOffsetCentis);
            b.climateScalePercent = integer(c, "climateScalePercent", b.climateScalePercent);
            b.climateStretchXPercent = integer(c, "climateStretchXPercent", b.climateStretchXPercent);
            b.climateStretchZPercent = integer(c, "climateStretchZPercent", b.climateStretchZPercent);
            b.altitudeCoolingPercent = integer(c, "altitudeCoolingPercent", b.altitudeCoolingPercent);
            b.snowLineOffsetBlocks = integer(c, "snowLineOffsetBlocks", b.snowLineOffsetBlocks);
        }

        if (root.has("trees") && root.get("trees").isJsonObject()) {
            JsonObject tr = root.getAsJsonObject("trees");
            b.dynamicTreesEnabled = bool(tr, "dynamicTreesEnabled", b.dynamicTreesEnabled);
            b.treeHeightPercent = integer(tr, "treeHeightPercent", b.treeHeightPercent);
            b.treeLiveGrowthEnabled = bool(tr, "treeLiveGrowthEnabled", b.treeLiveGrowthEnabled);
            b.treeSelfSeedingEnabled = bool(tr, "treeSelfSeedingEnabled", b.treeSelfSeedingEnabled);
            if (tr.has("speciesPopulationPercent") && tr.get("speciesPopulationPercent").isJsonObject()) {
                JsonObject spObj = tr.getAsJsonObject("speciesPopulationPercent");
                for (TreeSpecies sp : TreeSpecies.values()) {
                    if (spObj.has(sp.id())) {
                        b.setSpeciesPopulation(sp, integer(spObj, sp.id(), FreshWorldConfig.DEF_SPECIES_POP));
                    } else if (spObj.has(sp.name().toLowerCase(Locale.ROOT))) {
                        b.setSpeciesPopulation(sp, integer(spObj, sp.name().toLowerCase(Locale.ROOT), FreshWorldConfig.DEF_SPECIES_POP));
                    }
                }
            }
        }

        if (root.has("villages") && root.get("villages").isJsonObject()) {
            JsonObject v = root.getAsJsonObject("villages");
            if (v.has("villageSizeMode") && v.get("villageSizeMode").isJsonPrimitive()) {
                b.villageSizeMode = VillageSizeMode.byId(v.get("villageSizeMode").getAsString());
            }
            b.villageFrequencyPercent = integer(v, "villageFrequencyPercent", b.villageFrequencyPercent);
            b.villageSpreadFormulaVersion = strictFormulaVersion(v, "villageSpreadFormulaVersion", fallbackFormula);
            b.villageRoadsEnabled = bool(v, "villageRoadsEnabled", b.villageRoadsEnabled);
            b.villageDetailsEnabled = bool(v, "villageDetailsEnabled", b.villageDetailsEnabled);
        }

        if (root.has("biomesAndOres") && root.get("biomesAndOres").isJsonObject()) {
            JsonObject bo = root.getAsJsonObject("biomesAndOres");
            b.geologyOresEnabled = bool(bo, "geologyOresEnabled", b.geologyOresEnabled);
            b.fgLandBiomesEnabled = bool(bo, "fgLandBiomesEnabled", b.fgLandBiomesEnabled);
            b.fgCaveBiomesEnabled = bool(bo, "fgCaveBiomesEnabled", b.fgCaveBiomesEnabled);
            b.flowersEnabled = bool(bo, "flowersEnabled", b.flowersEnabled);
            if (bo.has("disabledBiomeDecor") && bo.get("disabledBiomeDecor").isJsonObject()) {
                JsonObject dd = bo.getAsJsonObject("disabledBiomeDecor");
                for (var entry : dd.entrySet()) {
                    String biomeKey = FreshWorldConfig.normalizeBiomeKey(entry.getKey());
                    JsonElement val = entry.getValue();
                    if (val.isJsonArray()) {
                        for (JsonElement item : val.getAsJsonArray()) {
                            if (item.isJsonPrimitive()) {
                                DecorCategory cat = DecorCategory.byId(item.getAsString());
                                if (cat != null) b.setDecorCategoryEnabled(biomeKey, cat, false);
                            }
                        }
                    } else if (val.isJsonPrimitive() && val.getAsJsonPrimitive().isNumber()) {
                        int mask = val.getAsInt() & FreshWorldConfig.ALL_DECOR_BITS;
                        if (mask != 0) b.disabledBiomeDecorMasks.put(biomeKey, mask);
                    }
                }
            }
        }

        if (root.has("compatibility") && root.get("compatibility").isJsonObject()) {
            JsonObject cp = root.getAsJsonObject("compatibility");
            b.yieldTerrainToExternalMod = bool(cp, "yieldTerrainToExternalMod", b.yieldTerrainToExternalMod);
            b.allowLivingSystemsOnForeignTerrain = bool(cp, "allowLivingSystemsOnForeignTerrain", b.allowLivingSystemsOnForeignTerrain);
            b.terraBlenderCompatEnabled = bool(cp, "terraBlenderCompatEnabled", b.terraBlenderCompatEnabled);
            b.yieldStructureSets = bool(cp, "yieldStructureSets", b.yieldStructureSets);
            b.snowLineEnabled = bool(cp, "snowLineEnabled", b.snowLineEnabled);
        }

        return b.build();
    }

    private static boolean bool(JsonObject o, String key, boolean def) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isBoolean() ? e.getAsBoolean() : def;
    }

    private static int strictFormulaVersion(JsonObject o, String key, int def) {
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) return def;
        try {
            BigDecimal bd = e.getAsJsonPrimitive().getAsBigDecimal();
            if (bd.stripTrailingZeros().scale() > 0) return def;
            int val = bd.intValueExact();
            return (val == FreshWorldConfig.VILLAGE_FORMULA_LEGACY || val == FreshWorldConfig.VILLAGE_FORMULA_EXACT)
                    ? val : def;
        } catch (RuntimeException ex) {
            return def;
        }
    }

    private static int integer(JsonObject o, String key, int def) {
        JsonElement e = o.get(key);
        if (e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) {
            double d = e.getAsDouble();
            return Double.isFinite(d) ? (int) Math.round(d) : def;
        }
        return def;
    }
}
