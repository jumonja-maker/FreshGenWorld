package dev.freshgenerator.core;

import java.util.Objects;

/**
 * Deterministic ecosystem state of a forest site unifying geology (Craton, Karst, volcanic/crater
 * disturbance), hydrology (alluvial terraces, flood scour, mire hypoxia), macro-relief (wind/slope
 * shelter), climate (temperature, moisture, snowline), macro-forest interiority and anthropogenic
 * road/village clearings. Pure, allocation-free core model with no chunk or generation-order state.
 *
 * <p>Implements the four Oliver &amp; Larson (1996) stand development stages ({@link StandStage})
 * coupled to hydraulic site productivity ({@code siteIndex}, Koch et al. 2004) and multi-cohort
 * vertical canopy stratification ({@link CanopyStratum}).
 */
public final class ForestStandModel {
    private ForestStandModel() { }

    /** Signed height above the surrounding ground, in the units used by the stand and tree models. */
    public static double convexityFromBlocks(double heightDifference) {
        return Math.clamp(heightDifference / 5.5, -2.0, 2.0);
    }

    public enum StandStage {
        /** Forest margins, young riverbars, fire/crater/road succession, dry woodlands. */
        INITIATION,
        /** Dense middle-aged closed canopy with strong self-pruning and high crown base height. */
        STEM_EXCLUSION,
        /** Mature high forest opening canopy gaps for shade-tolerant subcanopy regeneration. */
        UNDERSTORY_REINITIATION,
        /** Rare (~8-15% of forested land) deep primeval massif core with 3-tier emergent stratification. */
        OLD_GROWTH
    }

    public enum CanopyStratum {
        /** Towering veteran individuals breaking above the main canopy matrix. */
        EMERGENT,
        /** Main upper canopy matrix forming the dominant forest ceiling. */
        CODOMINANT,
        /** Shade-tolerant mid-story trees growing in filtered light beneath the upper vault. */
        SUBCANOPY,
        /** Young regeneration saplings and shrubs occupying light gaps near the forest floor. */
        UNDERSTORY
    }

    /** Environmental inputs from all seven upstream systems of FreshGenerator.
     * Use {@link ForestStandModel#convexityFromBlocks} for convexity, leaving the slope unchanged. */
    public record Inputs(long seed, int x, int y, int z, String biome, double slope, double convexity,
                         double temperature, double moisture, double snowMargin, double wetDistance,
                         double aboveWater, double aquifer, double craton, double karst,
                         double disturbance, double interiority, double roadProximity) {
        public Inputs {
            Objects.requireNonNull(biome, "biome");
            if (!Double.isFinite(slope) || slope < 0 || !Double.isFinite(convexity)
                    || !Double.isFinite(temperature) || !Double.isFinite(moisture)
                    || Double.isNaN(snowMargin) || Double.isNaN(wetDistance) || wetDistance < 0
                    || Double.isNaN(aboveWater))
                throw new IllegalArgumentException("Invalid stand model input");
            aquifer = unit(aquifer);
            craton = unit(craton);
            karst = unit(karst);
            disturbance = unit(disturbance);
            interiority = unit(interiority);
            roadProximity = unit(roadProximity);
        }
    }

    /** Ecological state vector consumed by trees, forest spacing, deadwood, micro-decor and saplings. */
    public record State(double siteIndex, double interiority, double disturbanceShield, double maturity,
                        StandStage stage, CanopyStratum stratum) {
        public static final State DEFAULT = new State(0.52, 0.50, 0.62, 0.42,
                StandStage.STEM_EXCLUSION, CanopyStratum.CODOMINANT);

        public State {
            siteIndex = unit(siteIndex);
            interiority = unit(interiority);
            disturbanceShield = unit(disturbanceShield);
            maturity = unit(maturity);
            Objects.requireNonNull(stage, "stage");
            Objects.requireNonNull(stratum, "stratum");
        }

        public boolean oldGrowth() { return stage == StandStage.OLD_GROWTH; }
    }

    /** Evaluates the complete ecosystem state at a site. */
    public static State evaluate(Inputs in) {
        Objects.requireNonNull(in, "inputs");
        String raw = in.biome();
        int ns = raw.indexOf(':');
        String id = ns < 0 ? raw : raw.substring(ns + 1);
        ForestHabitat habitat = ForestHabitat.forBiome(raw);

        // 1. Karst edaphic hydrology: rapid limestone drainage on convex crests vs. cool humid sinkholes.
        double ridge = smooth(0.15, 1.10, in.convexity());
        double hollow = smooth(0.18, 1.05, -in.convexity());
        double effMoisture = in.moisture()
                - 0.12 * in.karst() * ridge
                + 0.14 * in.karst() * hollow;

        // 2. Hydrology (HydroField): fertile phreatic river terraces vs. flood-scoured bars vs. bog hypoxia.
        double alluvialTerrace = (1.0 - smooth(4.0, 38.0, in.wetDistance()))
                * smooth(1.0, 2.6, in.aboveWater())
                * (1.0 - smooth(6.5, 14.0, in.aboveWater()));
        double floodScour = (1.0 - smooth(1.5, 4.5, in.wetDistance()))
                * (1.0 - smooth(0.4, 2.2, in.aboveWater()));
        double hypoxia = id.equals("mire") ? 0.72
                : (id.equals("fen") || id.equals("swamp")) && in.aboveWater() < 1.2 && Math.abs(in.convexity()) < 0.16 ? 0.24
                : 0.0;

        // 3. Hydraulic site productivity index (Koch et al. 2004 / Ryan & Yoder 1997).
        double thermal = (0.36 + 0.64 * smooth(-0.92, 0.32, in.temperature()))
                * (0.18 + 0.82 * smooth(-4.0, 42.0, in.snowMargin()));
        // Snow cover spans entire lowland taigas. Treating it as the alpine timberline everywhere
        // compounded the cold penalty twice, preventing a mature stand even in a sheltered valley.
        if (id.equals("taiga") || id.equals("snowy_taiga") || id.equals("old_growth_spruce_taiga")
                || id.equals("old_growth_pine_taiga")) {
            double boreal = (0.42 + 0.50 * smooth(-1.10, -0.18, in.temperature()))
                    * (1.0 - smooth(100, 185, in.y())) * (1.0 - ridge);
            thermal = Math.max(thermal, boreal);
        }
        double waterSupply = smooth(-0.85, 0.34, effMoisture + 0.20 * alluvialTerrace + 0.18 * in.aquifer() + 0.08 * hollow);
        double rooting = 1.0 - 0.52 * smooth(0.32, 1.45, in.slope()) - 0.22 * ridge;
        double biomeFertility = switch (id) {
            case "jungle", "bamboo_jungle", "cloud_forest", "old_growth_spruce_taiga",
                 "old_growth_pine_taiga", "dark_forest" -> 0.08 * smooth(0.30, 0.78, in.interiority());
            case "monsoon_forest", "old_growth_birch_forest", "dappled_forest", "pale_garden" -> 0.04 * smooth(0.25, 0.72, in.interiority());
            default -> 0.0;
        };
        double siteIndex = unit(0.10 + 0.68 * thermal * (0.18 + 0.82 * waterSupply) * Math.max(0.22, rooting)
                * (1.0 - 0.65 * hypoxia) + 0.14 * alluvialTerrace + 0.08 * hollow + biomeFertility);

        // 4. Long-term disturbance shield: fire, windthrow, avalanches, flood scour, volcanic/crater, roads + craton age.
        double fireRisk = smooth(-0.12, -0.72, effMoisture) * smooth(-0.10, 0.55, in.temperature());
        double fireShield = 1.0 - 0.70 * fireRisk;
        double windRisk = unit(ridge * (0.42 + 0.58 * smooth(96.0, 224.0, in.y()))
                + 0.52 * smooth(0.45, 1.35, in.slope()));
        double coldSlopeRisk = smooth(0.42, 1.10, in.slope()) * (1.0 - smooth(4.0, 32.0, in.snowMargin()));
        double shieldBase = fireShield
                * (1.0 - 0.62 * windRisk)
                * (1.0 - 0.50 * coldSlopeRisk)
                * (1.0 - 0.56 * floodScour)
                * (1.0 - 0.66 * in.roadProximity())
                * (1.0 - 0.94 * in.disturbance());
        double cratonBonus = 0.14 * in.craton() * fireShield * (1.0 - in.disturbance()) * (1.0 - in.roadProximity());
        double disturbanceShield = unit(0.86 * shieldBase + cratonBonus);

        // 5. Landscape stand-age mosaic (domain-warped broad patches so old-growth cores stay genuinely rare ~12-18%).
        double wx = in.x() + 26.0 * ForestEcology.noise(in.seed() ^ 0x41A9C2L, in.x() / 191.0, in.z() / 191.0);
        double wz = in.z() + 26.0 * ForestEcology.noise(in.seed() ^ 0x73D1E5L, in.x() / 191.0, in.z() / 191.0);
        double ageNoise = 0.65 * ForestEcology.noise(in.seed() ^ 0x2F88B1L, wx / 263.0, wz / 263.0)
                + 0.35 * ForestEcology.noise(in.seed() ^ 0x6C4419L, wx / 101.0, wz / 101.0);
        double ageMosaic = 0.78 + 0.36 * ageNoise;

        boolean nativeOldBiome = id.startsWith("old_growth_") || id.equals("dark_forest")
                || id.equals("pale_garden") || id.equals("jungle") || id.equals("cloud_forest");
        double oldBiomeBonus = nativeOldBiome ? 0.12 * smooth(0.54, 0.90, in.interiority()) * disturbanceShield : 0.0;

        double rawMaturity = Math.pow(in.interiority(), 0.68) * disturbanceShield
                * (0.34 + 0.66 * siteIndex) * ageMosaic + oldBiomeBonus;
        // Strict ecological ceilings: small groves, roads, craters/volcanoes, and open biomes cannot fake old-growth cores.
        double cap = Math.min(0.22 + 0.86 * in.interiority(), 1.0 - 0.90 * in.disturbance());
        cap = Math.min(cap, 1.0 - 0.52 * in.roadProximity());
        if (habitat != null && habitat.open() && !id.equals("sparse_jungle") && !id.equals("monsoon_forest")) {
            cap = Math.min(cap, 0.44 + 0.14 * alluvialTerrace);
        }
        if (id.equals("salt_flat") || id.equals("volcanic_field")) cap = 0.0;
        double maturity = unit(Math.min(rawMaturity, cap));

        StandStage stage = maturity < 0.28 ? StandStage.INITIATION
                : maturity < 0.56 ? StandStage.STEM_EXCLUSION
                : (maturity >= 0.74 && siteIndex >= 0.62) ? StandStage.OLD_GROWTH
                : StandStage.UNDERSTORY_REINITIATION;

        // 6. Individual vertical canopy role (local micro-gap peak spacing prevents emergent clumping).
        CanopyStratum stratum = stratumAt(in, stage, habitat, id, siteIndex, disturbanceShield);
        return new State(siteIndex, in.interiority(), disturbanceShield, maturity, stage, stratum);
    }

    /** Fallback evaluation for pure core tests constructing legacy Site records without world geology/interiority. */
    public static State fallback(long seed, int x, int y, int z, String biome, double slope, double convexity,
                                 double temperature, double moisture, double snowMargin, double wetDistance,
                                 double aboveWater, double aquifer, double competition, double exposure, double cohort) {
        String raw = biome == null ? "minecraft:plains" : biome;
        int ns = raw.indexOf(':');
        String id = ns < 0 ? raw : raw.substring(ns + 1);
        ForestHabitat habitat = ForestHabitat.forBiome(raw);
        double inferredInterior = habitat != null && habitat.open() ? 0.18 + 0.25 * competition
                : id.startsWith("old_growth_") || id.equals("dark_forest") || id.equals("jungle")
                || id.equals("cloud_forest") || id.equals("pale_garden") ? Math.max(0.62, 0.42 + 0.55 * competition)
                : 0.24 + 0.66 * competition;
        double inferredDisturb = unit(0.45 * smooth(0.55, 0.95, exposure));
        double inferredCraton = 0.5 + 0.5 * ForestEcology.noise(seed ^ 0x1F83D9ABFB41BD6BL, x / 3400.0, z / 3400.0);
        return evaluate(new Inputs(seed, x, y, z, raw, slope, convexity, temperature, moisture, snowMargin,
                wetDistance, aboveWater, aquifer, inferredCraton, 0.0, inferredDisturb,
                unit(inferredInterior * (0.75 + 0.30 * cohort)), 0.0));
    }

    private static CanopyStratum stratumAt(Inputs in, StandStage stage, ForestHabitat habitat, String id,
                                           double siteIndex, double disturbanceShield) {
        if (habitat == null || habitat.open() || habitat == ForestHabitat.MANGROVE || id.equals("azalea")) {
            return CanopyStratum.CODOMINANT;
        }
        double roll = GradientNoise.unit(in.seed() ^ 0x57A7A101L, in.x(), in.z());
        double emergentPeak = 0.5 + 0.5 * ForestEcology.noise(in.seed() ^ 0xE3E26E01L, in.x() / 21.0, in.z() / 21.0);
        // A few trees can win the race for light before a whole patch reaches old growth.
        // Only promote upper-canopy slots, leaving the original understory and sapling rolls intact.
        if ((stage == StandStage.STEM_EXCLUSION || stage == StandStage.UNDERSTORY_REINITIATION)
                && (habitat == ForestHabitat.WOODLAND || habitat == ForestHabitat.CLOSED_FOREST
                    || habitat == ForestHabitat.TROPICAL_CANOPY)) {
            double shelter = smooth(.28, .82, in.interiority()) * smooth(.36, .84, disturbanceShield);
            double winners = .22 * shelter * smooth(.16, .54, siteIndex) * smooth(.16, .75, emergentPeak);
            if (roll < winners) return CanopyStratum.EMERGENT;
        }
        if (stage == StandStage.INITIATION
                && (habitat == ForestHabitat.WOODLAND || habitat == ForestHabitat.CLOSED_FOREST
                    || habitat == ForestHabitat.TROPICAL_CANOPY)) {
            double pioneer = .08 * smooth(.28, .78, in.interiority()) * smooth(.45, .86, emergentPeak)
                    * smooth(.25, .65, siteIndex);
            if (roll < pioneer) return CanopyStratum.EMERGENT;
        }
        return switch (stage) {
            case OLD_GROWTH -> {
                if (emergentPeak > 0.56 && roll < 0.38 || roll < 0.15) yield CanopyStratum.EMERGENT;
                if (roll < 0.60) yield CanopyStratum.CODOMINANT;
                if (roll < 0.83) yield CanopyStratum.SUBCANOPY;
                yield CanopyStratum.UNDERSTORY;
            }
            case UNDERSTORY_REINITIATION -> {
                if (emergentPeak > 0.66 && roll < 0.25) yield CanopyStratum.EMERGENT;
                if (roll < 0.63) yield CanopyStratum.CODOMINANT;
                if (roll < 0.85) yield CanopyStratum.SUBCANOPY;
                yield CanopyStratum.UNDERSTORY;
            }
            case STEM_EXCLUSION -> roll < 0.68 ? CanopyStratum.CODOMINANT : roll < 0.88 ? CanopyStratum.SUBCANOPY : CanopyStratum.UNDERSTORY;
            case INITIATION -> roll < 0.65 ? CanopyStratum.CODOMINANT : roll < 0.86 ? CanopyStratum.SUBCANOPY : CanopyStratum.UNDERSTORY;
        };
    }

    /** Spatial canopy-gap signal [0..1]: peaks in ~12-24 block windthrow/senescence light wells inside forests
     * where young regeneration saplings and shrubs naturally recruit alongside mature trees. */
    public static double canopyGap(long seed, int x, int z, double interiority) {
        double n1 = 0.5 + 0.5 * ForestEcology.noise(seed ^ 0x6A90_4C11L, x / 31.0, z / 31.0);
        double n2 = 0.5 + 0.5 * ForestEcology.noise(seed ^ 0x2B41_9E73L, x / 13.0, z / 13.0);
        double raw = 0.72 * n1 + 0.28 * n2;
        return unit(raw * (0.65 + 0.35 * smooth(0.35, 0.85, interiority)));
    }

    /** Forest-cover score of a biome ID for macro-interiority sampling (0 = open/treeless, 1 = continuous forest). */
    public static double forestCoverWeight(String biomeId) {
        if (biomeId == null || biomeId.isEmpty()) return 0.0;
        if (biomeId.equals("freshgenerator:cloud_forest")) return 1.0;
        if (biomeId.equals("freshgenerator:monsoon_forest")) return 0.80;
        ForestHabitat h = ForestHabitat.forBiome(biomeId);
        if (h == null) return 0.0;
        return switch (h) {
            case CLOSED_FOREST, TROPICAL_CANOPY, WOODLAND -> 1.0;
            case WETLAND, MANGROVE -> 0.78;
            case OPEN_GROVE -> 0.28;
            case SPARSE_TROPICAL -> 0.24;
            case ALPINE_EDGE -> 0.22;
            case DRY_SAVANNA -> 0.12;
            default -> 0.0;
        };
    }

    /** Gentle self-thinning inside primeval old-growth cores so massive crowns have room without leaving barren gaps. */
    public static double oldGrowthThinning(double maturity) {
        return 1.0 - 0.10 * smooth(0.76, 0.96, maturity);
    }

    /** Understory fern/bush enrichment factor beneath high mature and old-growth vaults. */
    public static double understoryEnrichment(double maturity) {
        return 1.0 + 0.32 * smooth(0.55, 0.90, maturity);
    }

    /** Modulates understory plant density by real overhead canopy type and spatial canopy-gap signal.
     * Old conifer needle floors suppress sun-loving grass; broadleaf vaults mildly favour ferns;
     * sunlit canopy gaps inside closed forests trigger a regeneration flush of ferns, bushes and herbs. */
    public static double canopyUnderstoryFactor(double coniferShade, double broadleafShade,
                                                double gap, double maturity, boolean shadeTolerant) {
        double conifer = unit(coniferShade);
        double broadleaf = unit(broadleafShade);
        double g = unit(gap);
        double m = unit(maturity);
        double shadeFactor;
        if (conifer > 0.0) {
            double drop = shadeTolerant ? (0.28 + 0.22 * m) : (0.58 + 0.24 * m);
            shadeFactor = 1.0 - conifer * drop;
        } else if (broadleaf > 0.0) {
            shadeFactor = shadeTolerant
                    ? 1.0 + broadleaf * (0.14 + 0.14 * m)
                    : 1.0 - broadleaf * (0.22 + 0.18 * m);
        } else {
            double gapFlush = smooth(0.48, 0.86, g) * (0.45 + 0.55 * m);
            shadeFactor = 1.0 + (shadeTolerant ? 0.42 : 0.34) * gapFlush;
        }
        return Math.clamp(shadeFactor, 0.12, 1.55);
    }

    private static double unit(double t) { return Math.clamp(t, 0.0, 1.0); }
    private static double smooth(double lo, double hi, double v) {
        double t = unit((v - lo) / (hi - lo));
        return t * t * (3.0 - 2.0 * t);
    }
}
