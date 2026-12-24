package dev.freshgenerator.core.tree;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.SnowLine;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Pure, immutable per-world configuration model for the FreshGenWorld interactive editor.
 *
 * <p>Zero external dependencies (JDK 25 only) so both {@code core} models and {@code main}
 * Minecraft integrations read the exact same typed snapshot. When untouched, {@link #INTENDED}
 * represents the single canonical preset ("Задумано") with {@link #isIntendedDefault()} == true
 * and zero runtime drift or overhead.
 */
public final class FreshWorldConfig {
    public static final String FILE_NAME = "freshgenerator_world.json";
    public static final String GLOBAL_BIOME_KEY = "*";

    // ---- Ranges & Defaults ----
    public static final int MIN_MOUNTAIN_SCALE = 0, MAX_MOUNTAIN_SCALE = 250, DEF_MOUNTAIN_SCALE = 100;
    public static final int MIN_FOOTHILL_SCALE = 25, MAX_FOOTHILL_SCALE = 200, DEF_FOOTHILL_SCALE = 100;
    public static final int MIN_RELIEF_CONTRAST = 25, MAX_RELIEF_CONTRAST = 200, DEF_RELIEF_CONTRAST = 100;
    public static final int MIN_SURFACE_FLOODING = -25, MAX_SURFACE_FLOODING = 25, DEF_SURFACE_FLOODING = 0;
    public static final int MIN_FLOODING_BLOCKS = MIN_SURFACE_FLOODING, MAX_FLOODING_BLOCKS = MAX_SURFACE_FLOODING;

    public static final int MIN_TEMP_CENTIS = -60, MAX_TEMP_CENTIS = 60, DEF_TEMP_CENTIS = 0;
    public static final double MIN_TEMP_OFFSET = -0.60, MAX_TEMP_OFFSET = 0.60;
    public static final int MIN_MOISTURE_CENTIS = -50, MAX_MOISTURE_CENTIS = 50, DEF_MOISTURE_CENTIS = 0;
    public static final double MIN_MOISTURE_OFFSET = -0.50, MAX_MOISTURE_OFFSET = 0.50;
    public static final int MIN_CLIMATE_SCALE = 25, MAX_CLIMATE_SCALE = 300, DEF_CLIMATE_SCALE = 100;
    public static final int MIN_CLIMATE_STRETCH = 25, MAX_CLIMATE_STRETCH = 300, DEF_CLIMATE_STRETCH = 100;
    public static final int MIN_ALTITUDE_COOLING = 0, MAX_ALTITUDE_COOLING = 250, DEF_ALTITUDE_COOLING = 100;
    public static final int MIN_COOLING_PERCENT = MIN_ALTITUDE_COOLING, MAX_COOLING_PERCENT = MAX_ALTITUDE_COOLING;
    public static final int MIN_SNOW_LINE_OFFSET = -80, MAX_SNOW_LINE_OFFSET = 120, DEF_SNOW_LINE_OFFSET = 0;
    public static final int MIN_SNOWLINE_OFFSET = MIN_SNOW_LINE_OFFSET, MAX_SNOWLINE_OFFSET = MAX_SNOW_LINE_OFFSET;

    public static final int MIN_TREE_HEIGHT = 50, MAX_TREE_HEIGHT = 160, DEF_TREE_HEIGHT = 100;
    public static final int MIN_SPECIES_POP = 0, MAX_SPECIES_POP = 200, DEF_SPECIES_POP = 100;
    public static final int MIN_SPECIES_POPULATION = MIN_SPECIES_POP, MAX_SPECIES_POPULATION = MAX_SPECIES_POP;

    public static final int MIN_VILLAGE_FREQ = 0, MAX_VILLAGE_FREQ = 200, DEF_VILLAGE_FREQ = 100;
    public static final int MIN_VILLAGE_FREQUENCY = MIN_VILLAGE_FREQ, MAX_VILLAGE_FREQUENCY = MAX_VILLAGE_FREQ;
    /** Legacy 1.0.0 village spacing/frequency formula (preserved for existing saves and recreates). */
    public static final int VILLAGE_FORMULA_LEGACY = 1;
    /** Exact 1.0.1 village density formula (0/400 errors across 1..200% on FG & Vanilla grids). */
    public static final int VILLAGE_FORMULA_EXACT = 2;

    /** Soft hyperbolic build-ceiling parameters (identity <= 304, strict asymptote < 314 < Y=319). */
    public static final double SOFT_TOP_KNEE = 304.0, SOFT_TOP_ROOM = 10.0;

    /** Categories of FreshGenerator decoration that can be selectively disabled per biome (or globally via "*"). */
    public enum DecorCategory {
        SURFACE_DEBRIS("surface_debris"),
        UNDERSTORY("understory"),
        GROUND_FLORA("ground_flora"),
        FUNGI_LITTER("fungi_litter"),
        HYDRO_DECOR("hydro_decor"),
        CAVE_DECOR("cave_decor");

        private final String id;
        private final int bit;

        DecorCategory(String id) {
            this.id = id;
            this.bit = 1 << ordinal();
        }

        public String id() { return id; }
        public int bit() { return bit; }

        public static DecorCategory byId(String raw) {
            if (raw == null) return null;
            String clean = raw.trim().toLowerCase(Locale.ROOT);
            for (DecorCategory c : values()) {
                if (c.id.equals(clean) || c.name().toLowerCase(Locale.ROOT).equals(clean)) return c;
            }
            return null;
        }
    }

    /** Settlement expansion & regional town hierarchy mode. */
    public enum VillageSizeMode {
        VANILLA("vanilla"),
        COMPACT("compact"),
        INTENDED("intended"),
        METROPOLIS("metropolis");

        private final String id;

        VillageSizeMode(String id) { this.id = id; }
        public String id() { return id; }

        public static VillageSizeMode byId(String raw) {
            if (raw == null) return INTENDED;
            String clean = raw.trim().toLowerCase(Locale.ROOT);
            for (VillageSizeMode m : values()) {
                if (m.id.equals(clean) || m.name().toLowerCase(Locale.ROOT).equals(clean)) return m;
            }
            return INTENDED;
        }
    }

    private static final TreeSpecies[] SPECIES = TreeSpecies.values();
    public static final int ALL_DECOR_BITS = (1 << DecorCategory.values().length) - 1;

    /** The canonical "Задумано" ("As Intended") preset. */
    public static final FreshWorldConfig INTENDED = new Builder().build();

    // Tab 2: Terrain & Water
    private final boolean mountainsEnabled;
    private final int mountainScalePercent;
    private final int foothillScalePercent;
    private final int reliefContrastPercent;
    private final boolean softTopCompression;
    private final int surfaceFloodingBlocks;
    private final boolean hydrologyEnabled;

    // Tab 3: Climate XYZ
    private final int temperatureOffsetCentis;
    private final int moistureOffsetCentis;
    private final int climateScalePercent;
    private final int climateStretchXPercent;
    private final int climateStretchZPercent;
    private final int altitudeCoolingPercent;
    private final int snowLineOffsetBlocks;

    // Tab 4: Trees
    private final boolean dynamicTreesEnabled;
    private final int treeHeightPercent;
    private final boolean treeLiveGrowthEnabled;
    private final boolean treeSelfSeedingEnabled;
    private final int[] speciesPopulationPercent;
    private final boolean anySpeciesPopulationOverride;

    // Tab 5: Villages & Roads
    private final VillageSizeMode villageSizeMode;
    private final int villageFrequencyPercent;
    private final int villageSpreadFormulaVersion;
    private final boolean villageRoadsEnabled;
    private final boolean villageDetailsEnabled;

    // Tab 6: Biomes, Decor & Ores
    private final boolean geologyOresEnabled;
    private final boolean fgLandBiomesEnabled;
    private final boolean fgCaveBiomesEnabled;
    private final boolean flowersEnabled;
    private final Map<String, Integer> disabledBiomeDecorMasks;
    private final int globalDisabledDecorMask;

    // Tab 7: Compatibility
    private final boolean yieldTerrainToExternalMod;
    private final boolean allowLivingSystemsOnForeignTerrain;
    private final boolean terraBlenderCompatEnabled;
    private final boolean yieldStructureSets;
    private final boolean snowLineEnabled;

    // Precomputed fast-path flags
    private final boolean densityGraphOverrides;
    private final boolean snowLineCurveOverrides;
    private final int modifiedCount;
    private final boolean intendedDefault;

    private FreshWorldConfig(Builder b) {
        this.mountainsEnabled = b.mountainsEnabled;
        this.mountainScalePercent = Math.clamp(b.mountainScalePercent, MIN_MOUNTAIN_SCALE, MAX_MOUNTAIN_SCALE);
        this.foothillScalePercent = Math.clamp(b.foothillScalePercent, MIN_FOOTHILL_SCALE, MAX_FOOTHILL_SCALE);
        this.reliefContrastPercent = Math.clamp(b.reliefContrastPercent, MIN_RELIEF_CONTRAST, MAX_RELIEF_CONTRAST);
        this.softTopCompression = b.softTopCompression;
        this.surfaceFloodingBlocks = Math.clamp(b.surfaceFloodingBlocks, MIN_SURFACE_FLOODING, MAX_SURFACE_FLOODING);
        this.hydrologyEnabled = b.hydrologyEnabled;

        this.temperatureOffsetCentis = Math.clamp(b.temperatureOffsetCentis, MIN_TEMP_CENTIS, MAX_TEMP_CENTIS);
        this.moistureOffsetCentis = Math.clamp(b.moistureOffsetCentis, MIN_MOISTURE_CENTIS, MAX_MOISTURE_CENTIS);
        this.climateScalePercent = Math.clamp(b.climateScalePercent, MIN_CLIMATE_SCALE, MAX_CLIMATE_SCALE);
        this.climateStretchXPercent = Math.clamp(b.climateStretchXPercent, MIN_CLIMATE_STRETCH, MAX_CLIMATE_STRETCH);
        this.climateStretchZPercent = Math.clamp(b.climateStretchZPercent, MIN_CLIMATE_STRETCH, MAX_CLIMATE_STRETCH);
        this.altitudeCoolingPercent = Math.clamp(b.altitudeCoolingPercent, MIN_ALTITUDE_COOLING, MAX_ALTITUDE_COOLING);
        this.snowLineOffsetBlocks = Math.clamp(b.snowLineOffsetBlocks, MIN_SNOW_LINE_OFFSET, MAX_SNOW_LINE_OFFSET);

        this.dynamicTreesEnabled = b.dynamicTreesEnabled;
        this.treeHeightPercent = Math.clamp(b.treeHeightPercent, MIN_TREE_HEIGHT, MAX_TREE_HEIGHT);
        this.treeLiveGrowthEnabled = b.treeLiveGrowthEnabled;
        this.treeSelfSeedingEnabled = b.treeSelfSeedingEnabled;

        int[] pops = new int[SPECIES.length];
        boolean anyPop = false;
        for (int i = 0; i < SPECIES.length; i++) {
            int p = Math.clamp(b.speciesPopulationPercent[i], MIN_SPECIES_POP, MAX_SPECIES_POP);
            pops[i] = p;
            if (p != DEF_SPECIES_POP) anyPop = true;
        }
        this.speciesPopulationPercent = pops;
        this.anySpeciesPopulationOverride = anyPop;

        this.villageSizeMode = b.villageSizeMode == null ? VillageSizeMode.INTENDED : b.villageSizeMode;
        this.villageFrequencyPercent = Math.clamp(b.villageFrequencyPercent, MIN_VILLAGE_FREQ, MAX_VILLAGE_FREQ);
        this.villageSpreadFormulaVersion = b.villageSpreadFormulaVersion == VILLAGE_FORMULA_LEGACY
                ? VILLAGE_FORMULA_LEGACY : VILLAGE_FORMULA_EXACT;
        this.villageRoadsEnabled = b.villageRoadsEnabled;
        this.villageDetailsEnabled = b.villageDetailsEnabled;

        this.geologyOresEnabled = b.geologyOresEnabled;
        this.fgLandBiomesEnabled = b.fgLandBiomesEnabled;
        this.fgCaveBiomesEnabled = b.fgCaveBiomesEnabled;
        this.flowersEnabled = b.flowersEnabled;

        Map<String, Integer> cleanDecor = new LinkedHashMap<>();
        for (var e : b.disabledBiomeDecorMasks.entrySet()) {
            String k = normalizeBiomeKey(e.getKey());
            int m = (e.getValue() == null ? 0 : e.getValue()) & ALL_DECOR_BITS;
            if (!k.isEmpty() && m != 0) cleanDecor.put(k, m);
        }
        this.disabledBiomeDecorMasks = cleanDecor.isEmpty()
                ? Map.of()
                : Collections.unmodifiableMap(cleanDecor);
        this.globalDisabledDecorMask = this.disabledBiomeDecorMasks.getOrDefault(GLOBAL_BIOME_KEY, 0);

        this.yieldTerrainToExternalMod = b.yieldTerrainToExternalMod;
        this.allowLivingSystemsOnForeignTerrain = b.allowLivingSystemsOnForeignTerrain;
        this.terraBlenderCompatEnabled = b.terraBlenderCompatEnabled;
        this.yieldStructureSets = b.yieldStructureSets;
        this.snowLineEnabled = b.snowLineEnabled;

        this.densityGraphOverrides = !this.mountainsEnabled
                || this.mountainScalePercent != DEF_MOUNTAIN_SCALE
                || this.foothillScalePercent != DEF_FOOTHILL_SCALE
                || this.reliefContrastPercent != DEF_RELIEF_CONTRAST
                || this.surfaceFloodingBlocks != DEF_SURFACE_FLOODING
                || this.temperatureOffsetCentis != DEF_TEMP_CENTIS
                || this.moistureOffsetCentis != DEF_MOISTURE_CENTIS
                || this.climateScalePercent != DEF_CLIMATE_SCALE
                || this.climateStretchXPercent != DEF_CLIMATE_STRETCH
                || this.climateStretchZPercent != DEF_CLIMATE_STRETCH
                || this.altitudeCoolingPercent != DEF_ALTITUDE_COOLING
                || this.snowLineOffsetBlocks != DEF_SNOW_LINE_OFFSET;

        this.snowLineCurveOverrides = this.altitudeCoolingPercent != DEF_ALTITUDE_COOLING
                || this.snowLineOffsetBlocks != DEF_SNOW_LINE_OFFSET;

        this.modifiedCount = countDifferences();
        this.intendedDefault = this.modifiedCount == 0;
    }

    private int countDifferences() {
        int diff = 0;
        if (!mountainsEnabled) diff++;
        if (mountainScalePercent != DEF_MOUNTAIN_SCALE) diff++;
        if (foothillScalePercent != DEF_FOOTHILL_SCALE) diff++;
        if (reliefContrastPercent != DEF_RELIEF_CONTRAST) diff++;
        if (!softTopCompression) diff++;
        if (surfaceFloodingBlocks != DEF_SURFACE_FLOODING) diff++;
        if (!hydrologyEnabled) diff++;

        if (temperatureOffsetCentis != DEF_TEMP_CENTIS) diff++;
        if (moistureOffsetCentis != DEF_MOISTURE_CENTIS) diff++;
        if (climateScalePercent != DEF_CLIMATE_SCALE) diff++;
        if (climateStretchXPercent != DEF_CLIMATE_STRETCH) diff++;
        if (climateStretchZPercent != DEF_CLIMATE_STRETCH) diff++;
        if (altitudeCoolingPercent != DEF_ALTITUDE_COOLING) diff++;
        if (snowLineOffsetBlocks != DEF_SNOW_LINE_OFFSET) diff++;

        if (!dynamicTreesEnabled) diff++;
        if (treeHeightPercent != DEF_TREE_HEIGHT) diff++;
        if (!treeLiveGrowthEnabled) diff++;
        if (!treeSelfSeedingEnabled) diff++;
        for (int p : speciesPopulationPercent) if (p != DEF_SPECIES_POP) diff++;

        if (villageSizeMode != VillageSizeMode.INTENDED) diff++;
        if (villageFrequencyPercent != DEF_VILLAGE_FREQ) diff++;
        if (!villageRoadsEnabled) diff++;
        if (!villageDetailsEnabled) diff++;

        if (!geologyOresEnabled) diff++;
        if (!fgLandBiomesEnabled) diff++;
        if (!fgCaveBiomesEnabled) diff++;
        if (!flowersEnabled) diff++;
        diff += disabledBiomeDecorMasks.size();

        if (yieldTerrainToExternalMod) diff++;
        if (!allowLivingSystemsOnForeignTerrain) diff++;
        if (!terraBlenderCompatEnabled) diff++;
        if (yieldStructureSets) diff++;
        if (!snowLineEnabled) diff++;
        return diff;
    }

    public static String normalizeBiomeKey(String raw) {
        if (raw == null) return "";
        String t = raw.trim().toLowerCase(Locale.ROOT);
        if (t.isEmpty()) return "";
        if (t.equals(GLOBAL_BIOME_KEY)) return GLOBAL_BIOME_KEY;
        return t.indexOf(':') >= 0 ? t : "minecraft:" + t;
    }

    public static Builder builder() { return new Builder(); }
    public Builder toBuilder() { return new Builder(this); }

    // ---- Fast-path flags ----
    public boolean isIntendedDefault() { return intendedDefault; }
    public boolean hasDensityGraphOverrides() { return densityGraphOverrides; }
    public boolean hasSnowLineCurveOverrides() { return snowLineCurveOverrides; }
    public int modifiedCount() { return modifiedCount; }
    public int countOverrides() { return modifiedCount; }

    // ---- Tab 2 getters ----
    public boolean mountainsEnabled() { return mountainsEnabled; }
    public int mountainScalePercent() { return mountainScalePercent; }
    public float effectiveMountainScale() { return mountainsEnabled ? mountainScalePercent / 100.0f : 0.0f; }
    public int foothillScalePercent() { return foothillScalePercent; }
    public float foothillScale() { return foothillScalePercent / 100.0f; }
    public int reliefContrastPercent() { return reliefContrastPercent; }
    public float reliefContrast() { return reliefContrastPercent / 100.0f; }
    public boolean softTopCompression() { return softTopCompression; }
    public int surfaceFloodingBlocks() { return surfaceFloodingBlocks; }
    public boolean hydrologyEnabled() { return hydrologyEnabled; }

    // ---- Tab 3 getters ----
    public int temperatureOffsetCentis() { return temperatureOffsetCentis; }
    public float temperatureOffset() { return temperatureOffsetCentis / 100.0f; }
    public int moistureOffsetCentis() { return moistureOffsetCentis; }
    public float moistureOffset() { return moistureOffsetCentis / 100.0f; }
    public int climateScalePercent() { return climateScalePercent; }
    public int climateZoneScalePercent() { return climateScalePercent; }
    public int climateStretchXPercent() { return climateStretchXPercent; }
    public int climateStretchZPercent() { return climateStretchZPercent; }
    public double effectiveClimateScaleX() { return (climateScalePercent / 100.0) * (climateStretchXPercent / 100.0); }
    public double effectiveClimateScaleZ() { return (climateScalePercent / 100.0) * (climateStretchZPercent / 100.0); }
    public boolean hasClimateScaleOverride() {
        return climateScalePercent != DEF_CLIMATE_SCALE
                || climateStretchXPercent != DEF_CLIMATE_STRETCH
                || climateStretchZPercent != DEF_CLIMATE_STRETCH;
    }
    public int altitudeCoolingPercent() { return altitudeCoolingPercent; }
    public double altitudeCoolingFactor() { return altitudeCoolingPercent / 100.0; }
    public double altitudeCoolingScale() { return altitudeCoolingPercent / 100.0; }
    public int snowLineOffsetBlocks() { return snowLineOffsetBlocks; }

    // ---- Tab 4 getters ----
    public boolean dynamicTreesEnabled() { return dynamicTreesEnabled; }
    public int treeHeightPercent() { return treeHeightPercent; }
    public double treeHeightScale() { return treeHeightPercent / 100.0; }
    public boolean treeLiveGrowthEnabled() { return treeLiveGrowthEnabled; }
    public boolean treeSelfSeedingEnabled() { return treeSelfSeedingEnabled; }
    public boolean hasAnySpeciesPopulationOverride() { return anySpeciesPopulationOverride; }

    public int speciesPopulationPercent(TreeSpecies species) {
        return speciesPopulationPercent[Objects.requireNonNull(species).ordinal()];
    }

    /**
     * Deterministic coordinate-hashed thinning gate when a tree species' population is set below 100%.
     * At 100%..200% returns true (boost > 100% is handled at candidate retention); at 0% returns false.
     */
    public boolean retainsSpeciesAt(TreeSpecies species, long worldSeed, int x, int z) {
        int pct = speciesPopulationPercent(species);
        if (pct >= 100) return true;
        if (pct <= 0) return false;
        double u = GradientNoise.unit(worldSeed ^ (0x50EC_1E50L + species.ordinal() * 0x9E3779B9L), x, z);
        return u < (pct / 100.0);
    }

    // ---- Tab 5 getters ----
    public VillageSizeMode villageSizeMode() { return villageSizeMode; }
    public int villageFrequencyPercent() { return villageFrequencyPercent; }
    /** A local 0% remains saved for later, but cannot veto an externally managed village grid. */
    public boolean villageGridEnabled() { return yieldStructureSets || villageFrequencyPercent > 0; }
    public int villageSpreadFormulaVersion() { return villageSpreadFormulaVersion; }
    public boolean villageRoadsEnabled() { return villageRoadsEnabled; }
    public boolean villageDetailsEnabled() { return villageDetailsEnabled; }

    // ---- Tab 6 getters ----
    public boolean geologyOresEnabled() { return geologyOresEnabled; }
    public boolean fgLandBiomesEnabled() { return fgLandBiomesEnabled; }
    public boolean fgCaveBiomesEnabled() { return fgCaveBiomesEnabled; }
    /** World creation choice, independent of ground flora masks and each client's model preference. */
    public boolean flowersEnabled() { return flowersEnabled; }
    public Map<String, Integer> disabledBiomeDecorMasks() { return disabledBiomeDecorMasks; }
    public Map<String, Integer> disabledDecorByBiome() { return disabledBiomeDecorMasks; }

    /** Effective disabled decor bitmask for {@code biomeId}, including global {@code "*"} disables. */
    public int disabledDecorMask(String biomeId) {
        if (disabledBiomeDecorMasks.isEmpty()) return 0;
        String norm = normalizeBiomeKey(biomeId);
        return globalDisabledDecorMask | disabledBiomeDecorMasks.getOrDefault(norm, 0);
    }

    /** Own (biome-specific) disabled decor bitmask for {@code biomeId}, without ORing global {@code "*"} disables. */
    public int ownDisabledDecorMask(String biomeId) {
        if (disabledBiomeDecorMasks.isEmpty()) return 0;
        return disabledBiomeDecorMasks.getOrDefault(normalizeBiomeKey(biomeId), 0);
    }

    public boolean isDecorEnabled(String biomeId, DecorCategory category) {
        if (disabledBiomeDecorMasks.isEmpty()) return true;
        int bit = Objects.requireNonNull(category).bit();
        if ((globalDisabledDecorMask & bit) != 0) return false;
        if (biomeId == null || biomeId.isEmpty()) return true;
        Integer mask = disabledBiomeDecorMasks.get(normalizeBiomeKey(biomeId));
        return mask == null || (mask & bit) == 0;
    }

    // ---- Tab 7 getters ----
    public boolean yieldTerrainToExternalMod() { return yieldTerrainToExternalMod; }
    public boolean allowLivingSystemsOnForeignTerrain() { return allowLivingSystemsOnForeignTerrain; }
    public boolean terraBlenderCompatEnabled() { return terraBlenderCompatEnabled; }
    public boolean yieldStructureSets() { return yieldStructureSets; }
    public boolean snowLineEnabled() { return snowLineEnabled; }

    // ---- Mathematical helpers shared by runtime & preview widget ----

    /** Smooth hyperbolic build-ceiling compression: exact identity for h <= 304, strictly < 314 above 304. */
    public static double compressNearBuildTop(double h) {
        if (h <= SOFT_TOP_KNEE) return h;
        double excess = h - SOFT_TOP_KNEE;
        return SOFT_TOP_KNEE + SOFT_TOP_ROOM * (excess / (SOFT_TOP_ROOM + excess));
    }

    /** Evaluates SnowLine cold predicate honoring per-world altitudeCoolingPercent and snowLineOffsetBlocks. */
    public boolean isSnowCold(double zoneT, int x, int y, int z) {
        if (!snowLineEnabled) return false;
        if (!snowLineCurveOverrides) return SnowLine.cold(zoneT, x, y, z);
        return SnowLine.coldConfigured(zoneT, x, y, z, altitudeCoolingFactor(), snowLineOffsetBlocks);
    }

    public boolean isSnowBiomeCold(double zoneT, int x, double y, int z) {
        if (!snowLineCurveOverrides) return SnowLine.biomeCold(zoneT, x, y, z);
        return SnowLine.biomeColdConfigured(zoneT, x, y, z, altitudeCoolingFactor(), snowLineOffsetBlocks);
    }

    public double snowEffectiveTemperature(double zoneT, double y) {
        if (!snowLineCurveOverrides) return SnowLine.effective(zoneT, y);
        return SnowLine.effectiveConfigured(zoneT, y, altitudeCoolingFactor(), snowLineOffsetBlocks);
    }

    public double snowThreshold(double zoneT, double y) {
        if (!snowLineCurveOverrides) return SnowLine.threshold(zoneT, y);
        return SnowLine.thresholdConfigured(zoneT, y, snowLineOffsetBlocks);
    }

    /**
     * Deterministic synthetic cross-section height (u in 0..1 across ocean -> coast -> plains -> foothills -> mountains)
     * used by the live interactive WorldCrossSectionWidget in FreshWorldEditorScreen.
     */
    public double previewTerrainY(double u) {
        double x = Math.clamp(u, 0.0, 1.0);
        // Base ocean-to-land profile before flooding & mountain multipliers
        double oceanShelf = 30.0 + 38.0 * smoother(0.04, 0.28, x); // rises across Y=63 around u=0.22
        double floodShift = -surfaceFloodingBlocks * 0.85;
        double base = oceanShelf + floodShift;

        double landMask = smoother(62.5, 68.0, base);
        double hills = Math.sin(x * 23.0) * 4.5 + Math.cos(x * 41.0 + 0.8) * 2.4;
        double contrastHills = hills * reliefContrast() + (base > 63.5 ? (base - 66.0) * (reliefContrast() - 1.0) * 0.35 * landMask : 0.0);

        double footBell = smoother(0.40, 0.62, x) * (1.0 - smoother(0.84, 0.98, x));
        double foothills = 22.0 * footBell * foothillScale() * landMask;

        double mtnEnv = smoother(0.56, 0.82, x);
        double ridge = 0.55 + 0.45 * Math.sin((x - 0.56) * 29.0) * Math.sin((x - 0.50) * 13.0 + 0.6);
        double rawMtn = (142.0 * mtnEnv * Math.max(0.18, ridge)) * effectiveMountainScale() * landMask;

        double h = base + contrastHills * landMask + foothills + rawMtn;
        if (softTopCompression) {
            // Replicate ReliefShape + softTopCompression ceiling so user sees ceiling damping live!
            if (h > 296.0) {
                double ex = h - 296.0;
                h = 296.0 + 17.0 * (ex / (17.0 + ex));
            }
            h = compressNearBuildTop(h);
        } else {
            h = Math.min(319.0, h);
        }
        return Math.clamp(h, -54.0, 319.0);
    }

    /** Approximate temperate snow line Y for the live cross-section preview widget. */
    public int previewSnowLineY() {
        if (!snowLineEnabled) return 999;
        double zoneT = Math.clamp(-0.05 + temperatureOffset(), -1.0, 1.0);
        for (int y = 63; y <= 320; y += 2) {
            if (snowEffectiveTemperature(zoneT, y) < snowThreshold(zoneT, y)) return y;
        }
        return 340;
    }

    public double previewSnowLineY(double u) {
        if (!snowLineEnabled) return 999.0;
        double wave = 4.0 * Math.sin(u * 19.0 + 0.5);
        return previewSnowLineY() + wave;
    }

    private static double smoother(double lo, double hi, double v) {
        double t = Math.clamp((v - lo) / (hi - lo), 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof FreshWorldConfig that)) return false;
        return mountainsEnabled == that.mountainsEnabled
                && mountainScalePercent == that.mountainScalePercent
                && foothillScalePercent == that.foothillScalePercent
                && reliefContrastPercent == that.reliefContrastPercent
                && softTopCompression == that.softTopCompression
                && surfaceFloodingBlocks == that.surfaceFloodingBlocks
                && hydrologyEnabled == that.hydrologyEnabled
                && temperatureOffsetCentis == that.temperatureOffsetCentis
                && moistureOffsetCentis == that.moistureOffsetCentis
                && climateScalePercent == that.climateScalePercent
                && climateStretchXPercent == that.climateStretchXPercent
                && climateStretchZPercent == that.climateStretchZPercent
                && altitudeCoolingPercent == that.altitudeCoolingPercent
                && snowLineOffsetBlocks == that.snowLineOffsetBlocks
                && dynamicTreesEnabled == that.dynamicTreesEnabled
                && treeHeightPercent == that.treeHeightPercent
                && treeLiveGrowthEnabled == that.treeLiveGrowthEnabled
                && treeSelfSeedingEnabled == that.treeSelfSeedingEnabled
                && Arrays.equals(speciesPopulationPercent, that.speciesPopulationPercent)
                && villageSizeMode == that.villageSizeMode
                && villageFrequencyPercent == that.villageFrequencyPercent
                && villageSpreadFormulaVersion == that.villageSpreadFormulaVersion
                && villageRoadsEnabled == that.villageRoadsEnabled
                && villageDetailsEnabled == that.villageDetailsEnabled
                && geologyOresEnabled == that.geologyOresEnabled
                && fgLandBiomesEnabled == that.fgLandBiomesEnabled
                && fgCaveBiomesEnabled == that.fgCaveBiomesEnabled
                && flowersEnabled == that.flowersEnabled
                && disabledBiomeDecorMasks.equals(that.disabledBiomeDecorMasks)
                && yieldTerrainToExternalMod == that.yieldTerrainToExternalMod
                && allowLivingSystemsOnForeignTerrain == that.allowLivingSystemsOnForeignTerrain
                && terraBlenderCompatEnabled == that.terraBlenderCompatEnabled
                && yieldStructureSets == that.yieldStructureSets
                && snowLineEnabled == that.snowLineEnabled;
    }

    @Override
    public int hashCode() {
        int result = Objects.hash(mountainsEnabled, mountainScalePercent, foothillScalePercent, reliefContrastPercent,
                softTopCompression, surfaceFloodingBlocks, hydrologyEnabled, temperatureOffsetCentis,
                moistureOffsetCentis, climateScalePercent, climateStretchXPercent, climateStretchZPercent,
                altitudeCoolingPercent, snowLineOffsetBlocks, dynamicTreesEnabled, treeHeightPercent,
                treeLiveGrowthEnabled, treeSelfSeedingEnabled, villageSizeMode, villageFrequencyPercent,
                villageSpreadFormulaVersion, villageRoadsEnabled, villageDetailsEnabled, geologyOresEnabled, fgLandBiomesEnabled,
                fgCaveBiomesEnabled, flowersEnabled, disabledBiomeDecorMasks, yieldTerrainToExternalMod,
                allowLivingSystemsOnForeignTerrain, terraBlenderCompatEnabled, yieldStructureSets, snowLineEnabled);
        return 31 * result + Arrays.hashCode(speciesPopulationPercent);
    }

    /** Mutable builder used by JSON deserialization and the interactive FreshWorldEditorScreen. */
    public static final class Builder {
        public boolean mountainsEnabled = true;
        public int mountainScalePercent = DEF_MOUNTAIN_SCALE;
        public int foothillScalePercent = DEF_FOOTHILL_SCALE;
        public int reliefContrastPercent = DEF_RELIEF_CONTRAST;
        public boolean softTopCompression = true;
        public int surfaceFloodingBlocks = DEF_SURFACE_FLOODING;
        public boolean hydrologyEnabled = true;

        public int temperatureOffsetCentis = DEF_TEMP_CENTIS;
        public int moistureOffsetCentis = DEF_MOISTURE_CENTIS;
        public int climateScalePercent = DEF_CLIMATE_SCALE;
        public int climateStretchXPercent = DEF_CLIMATE_STRETCH;
        public int climateStretchZPercent = DEF_CLIMATE_STRETCH;
        public int altitudeCoolingPercent = DEF_ALTITUDE_COOLING;
        public int snowLineOffsetBlocks = DEF_SNOW_LINE_OFFSET;

        public boolean dynamicTreesEnabled = true;
        public int treeHeightPercent = DEF_TREE_HEIGHT;
        public boolean treeLiveGrowthEnabled = true;
        public boolean treeSelfSeedingEnabled = true;
        public final int[] speciesPopulationPercent = new int[SPECIES.length];

        public VillageSizeMode villageSizeMode = VillageSizeMode.INTENDED;
        public int villageFrequencyPercent = DEF_VILLAGE_FREQ;
        public int villageSpreadFormulaVersion = VILLAGE_FORMULA_EXACT;
        public boolean villageRoadsEnabled = true;
        public boolean villageDetailsEnabled = true;

        public boolean geologyOresEnabled = true;
        public boolean fgLandBiomesEnabled = true;
        public boolean fgCaveBiomesEnabled = true;
        public boolean flowersEnabled = true;
        public final Map<String, Integer> disabledBiomeDecorMasks = new LinkedHashMap<>();

        public boolean yieldTerrainToExternalMod = false;
        public boolean allowLivingSystemsOnForeignTerrain = true;
        public boolean terraBlenderCompatEnabled = true;
        public boolean yieldStructureSets = false;
        public boolean snowLineEnabled = true;

        public Builder() {
            Arrays.fill(this.speciesPopulationPercent, DEF_SPECIES_POP);
        }

        public Builder(FreshWorldConfig src) {
            Objects.requireNonNull(src, "src");
            this.mountainsEnabled = src.mountainsEnabled;
            this.mountainScalePercent = src.mountainScalePercent;
            this.foothillScalePercent = src.foothillScalePercent;
            this.reliefContrastPercent = src.reliefContrastPercent;
            this.softTopCompression = src.softTopCompression;
            this.surfaceFloodingBlocks = src.surfaceFloodingBlocks;
            this.hydrologyEnabled = src.hydrologyEnabled;

            this.temperatureOffsetCentis = src.temperatureOffsetCentis;
            this.moistureOffsetCentis = src.moistureOffsetCentis;
            this.climateScalePercent = src.climateScalePercent;
            this.climateStretchXPercent = src.climateStretchXPercent;
            this.climateStretchZPercent = src.climateStretchZPercent;
            this.altitudeCoolingPercent = src.altitudeCoolingPercent;
            this.snowLineOffsetBlocks = src.snowLineOffsetBlocks;

            this.dynamicTreesEnabled = src.dynamicTreesEnabled;
            this.treeHeightPercent = src.treeHeightPercent;
            this.treeLiveGrowthEnabled = src.treeLiveGrowthEnabled;
            this.treeSelfSeedingEnabled = src.treeSelfSeedingEnabled;
            System.arraycopy(src.speciesPopulationPercent, 0, this.speciesPopulationPercent, 0, SPECIES.length);

            this.villageSizeMode = src.villageSizeMode;
            this.villageFrequencyPercent = src.villageFrequencyPercent;
            this.villageSpreadFormulaVersion = src.villageSpreadFormulaVersion;
            this.villageRoadsEnabled = src.villageRoadsEnabled;
            this.villageDetailsEnabled = src.villageDetailsEnabled;

            this.geologyOresEnabled = src.geologyOresEnabled;
            this.fgLandBiomesEnabled = src.fgLandBiomesEnabled;
            this.fgCaveBiomesEnabled = src.fgCaveBiomesEnabled;
            this.flowersEnabled = src.flowersEnabled;
            this.disabledBiomeDecorMasks.putAll(src.disabledBiomeDecorMasks);

            this.yieldTerrainToExternalMod = src.yieldTerrainToExternalMod;
            this.allowLivingSystemsOnForeignTerrain = src.allowLivingSystemsOnForeignTerrain;
            this.terraBlenderCompatEnabled = src.terraBlenderCompatEnabled;
            this.yieldStructureSets = src.yieldStructureSets;
            this.snowLineEnabled = src.snowLineEnabled;
        }

        public Builder resetToIntended() {
            this.mountainsEnabled = true;
            this.mountainScalePercent = DEF_MOUNTAIN_SCALE;
            this.foothillScalePercent = DEF_FOOTHILL_SCALE;
            this.reliefContrastPercent = DEF_RELIEF_CONTRAST;
            this.softTopCompression = true;
            this.surfaceFloodingBlocks = DEF_SURFACE_FLOODING;
            this.hydrologyEnabled = true;

            this.temperatureOffsetCentis = DEF_TEMP_CENTIS;
            this.moistureOffsetCentis = DEF_MOISTURE_CENTIS;
            this.climateScalePercent = DEF_CLIMATE_SCALE;
            this.climateStretchXPercent = DEF_CLIMATE_STRETCH;
            this.climateStretchZPercent = DEF_CLIMATE_STRETCH;
            this.altitudeCoolingPercent = DEF_ALTITUDE_COOLING;
            this.snowLineOffsetBlocks = DEF_SNOW_LINE_OFFSET;

            this.dynamicTreesEnabled = true;
            this.treeHeightPercent = DEF_TREE_HEIGHT;
            this.treeLiveGrowthEnabled = true;
            this.treeSelfSeedingEnabled = true;
            Arrays.fill(this.speciesPopulationPercent, DEF_SPECIES_POP);

            this.villageSizeMode = VillageSizeMode.INTENDED;
            this.villageFrequencyPercent = DEF_VILLAGE_FREQ;
            this.villageSpreadFormulaVersion = VILLAGE_FORMULA_EXACT;
            this.villageRoadsEnabled = true;
            this.villageDetailsEnabled = true;

            this.geologyOresEnabled = true;
            this.fgLandBiomesEnabled = true;
            this.fgCaveBiomesEnabled = true;
            this.flowersEnabled = true;
            this.disabledBiomeDecorMasks.clear();

            this.yieldTerrainToExternalMod = false;
            this.allowLivingSystemsOnForeignTerrain = true;
            this.terraBlenderCompatEnabled = true;
            this.yieldStructureSets = false;
            this.snowLineEnabled = true;
            return this;
        }

        public Builder mountainsEnabled(boolean v) { this.mountainsEnabled = v; return this; }
        public Builder mountainScalePercent(int v) { this.mountainScalePercent = v; return this; }
        public Builder foothillScalePercent(int v) { this.foothillScalePercent = v; return this; }
        public Builder reliefContrastPercent(int v) { this.reliefContrastPercent = v; return this; }
        public Builder softTopCompression(boolean v) { this.softTopCompression = v; return this; }
        public Builder surfaceFloodingBlocks(int v) { this.surfaceFloodingBlocks = v; return this; }
        public Builder hydrologyEnabled(boolean v) { this.hydrologyEnabled = v; return this; }

        public Builder temperatureOffset(double v) { this.temperatureOffsetCentis = (int) Math.round(v * 100.0); return this; }
        public Builder moistureOffset(double v) { this.moistureOffsetCentis = (int) Math.round(v * 100.0); return this; }
        public Builder climateZoneScalePercent(int v) { this.climateScalePercent = v; return this; }
        public Builder climateStretchXPercent(int v) { this.climateStretchXPercent = v; return this; }
        public Builder climateStretchZPercent(int v) { this.climateStretchZPercent = v; return this; }
        public Builder altitudeCoolingPercent(int v) { this.altitudeCoolingPercent = v; return this; }
        public Builder snowLineOffsetBlocks(int v) { this.snowLineOffsetBlocks = v; return this; }

        public Builder dynamicTreesEnabled(boolean v) { this.dynamicTreesEnabled = v; return this; }
        public Builder treeHeightPercent(int v) { this.treeHeightPercent = v; return this; }
        public Builder treeLiveGrowthEnabled(boolean v) { this.treeLiveGrowthEnabled = v; return this; }
        public Builder treeSelfSeedingEnabled(boolean v) { this.treeSelfSeedingEnabled = v; return this; }

        public Builder villageSizeMode(VillageSizeMode v) { this.villageSizeMode = v; return this; }
        public Builder villageFrequencyPercent(int v) { this.villageFrequencyPercent = v; return this; }
        public Builder villageSpreadFormulaVersion(int v) { this.villageSpreadFormulaVersion = v; return this; }
        public Builder villageRoadsEnabled(boolean v) { this.villageRoadsEnabled = v; return this; }
        public Builder villageDetailsEnabled(boolean v) { this.villageDetailsEnabled = v; return this; }

        public Builder geologyOresEnabled(boolean v) { this.geologyOresEnabled = v; return this; }
        public Builder fgLandBiomesEnabled(boolean v) { this.fgLandBiomesEnabled = v; return this; }
        public Builder fgCaveBiomesEnabled(boolean v) { this.fgCaveBiomesEnabled = v; return this; }
        public Builder flowersEnabled(boolean v) { this.flowersEnabled = v; return this; }

        public Builder yieldTerrainToExternalMod(boolean v) { this.yieldTerrainToExternalMod = v; return this; }
        public Builder allowLivingSystemsOnForeignTerrain(boolean v) { this.allowLivingSystemsOnForeignTerrain = v; return this; }
        public Builder terraBlenderCompatEnabled(boolean v) { this.terraBlenderCompatEnabled = v; return this; }
        public Builder yieldStructureSets(boolean v) { this.yieldStructureSets = v; return this; }
        public Builder snowLineEnabled(boolean v) { this.snowLineEnabled = v; return this; }

        public int speciesPopulation(TreeSpecies species) {
            return speciesPopulationPercent[species.ordinal()];
        }

        public Builder speciesPopulation(TreeSpecies species, int percent) {
            return setSpeciesPopulation(species, percent);
        }

        public Builder setSpeciesPopulation(TreeSpecies species, int percent) {
            speciesPopulationPercent[species.ordinal()] = Math.clamp(percent, MIN_SPECIES_POP, MAX_SPECIES_POP);
            return this;
        }

        public boolean isDecorCategoryEnabled(String biomeKey, DecorCategory category) {
            String k = normalizeBiomeKey(biomeKey);
            int mask = disabledBiomeDecorMasks.getOrDefault(k, 0);
            return (mask & category.bit()) == 0;
        }

        public Builder setDecorEnabled(String biomeKey, DecorCategory category, boolean enabled) {
            return setDecorCategoryEnabled(biomeKey, category, enabled);
        }

        public Builder clearAllDisabledDecor() {
            this.disabledBiomeDecorMasks.clear();
            return this;
        }

        public Builder setDecorCategoryEnabled(String biomeKey, DecorCategory category, boolean enabled) {
            String k = normalizeBiomeKey(biomeKey);
            if (k.isEmpty()) return this;
            int mask = disabledBiomeDecorMasks.getOrDefault(k, 0) & ALL_DECOR_BITS;
            if (enabled) mask &= ~category.bit();
            else mask |= category.bit();
            if (mask == 0) disabledBiomeDecorMasks.remove(k);
            else disabledBiomeDecorMasks.put(k, mask);
            return this;
        }

        public FreshWorldConfig build() {
            return new FreshWorldConfig(this);
        }
    }
}
