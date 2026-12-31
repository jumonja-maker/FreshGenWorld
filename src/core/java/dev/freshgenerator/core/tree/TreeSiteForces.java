package dev.freshgenerator.core.tree;

import dev.freshgenerator.core.ForestHabitat;
import dev.freshgenerator.core.ForestStandModel;
import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.climate.WindField;
import java.util.Objects;

/** Snapshot of the surroundings of a root. No world access, clock or mutable per-world cache. */
public final class TreeSiteForces {
    /** gx,gz point uphill locally. windGx,windGz describe the broader terrain slope (blocks/block).
     * The snow margin and both distances to water are in blocks;
     * pass +infinity for absent water. Temperatures and moisture are the signed FG climate fields.
     * Edge light components point toward the opening, with magnitude 0..1. toWater points at open water.
     * Aquifer is the measured shallow-water/karst influence, not the mere existence of deep caves. */
    public record Site(long seed, int x, int y, int z, String biome, double gx, double gz, double convexity,
                       double temperature, double moisture, double snowMargin, double wetDistance,
                       double aboveWater, double aquifer, double competition, double exposure,
                       double edgeLightX, double edgeLightZ, double toWaterX, double toWaterZ, double cohort,
                       ForestStandModel.State stand, double windGx, double windGz) {
        public Site {
            Objects.requireNonNull(biome, "biome");
            if (!Double.isFinite(gx) || !Double.isFinite(gz) || !Double.isFinite(convexity)
                    || !Double.isFinite(windGx) || !Double.isFinite(windGz)
                    || !Double.isFinite(temperature) || !Double.isFinite(moisture) || Double.isNaN(snowMargin)
                    || Double.isNaN(wetDistance) || wetDistance < 0 || Double.isNaN(aboveWater)
                    || !Double.isFinite(edgeLightX) || !Double.isFinite(edgeLightZ)
                    || !Double.isFinite(toWaterX) || !Double.isFinite(toWaterZ))
                throw new IllegalArgumentException("Invalid tree site");
            aquifer = bounded(aquifer); competition = bounded(competition);
            exposure = bounded(exposure); cohort = bounded(cohort);
            if (stand == null) {
                stand = ForestStandModel.fallback(seed, x, y, z, biome, Math.hypot(gx, gz), convexity,
                        temperature, moisture, snowMargin, wetDistance, aboveWater, aquifer, competition, exposure, cohort);
            }
        }

        /** Terrain providers without a separate height envelope use the supplied slope. */
        public Site(long seed, int x, int y, int z, String biome, double gx, double gz, double convexity,
                    double temperature, double moisture, double snowMargin, double wetDistance,
                    double aboveWater, double aquifer, double competition, double exposure,
                    double edgeLightX, double edgeLightZ, double toWaterX, double toWaterZ, double cohort,
                    ForestStandModel.State stand) {
            this(seed, x, y, z, biome, gx, gz, convexity, temperature, moisture, snowMargin, wetDistance,
                    aboveWater, aquifer, competition, exposure, edgeLightX, edgeLightZ, toWaterX, toWaterZ,
                    cohort, stand, gx, gz);
        }

        /** Backwards-compatible constructor for pure core tests without world-level geology/interiority inputs. */
        public Site(long seed, int x, int y, int z, String biome, double gx, double gz, double convexity,
                    double temperature, double moisture, double snowMargin, double wetDistance,
                    double aboveWater, double aquifer, double competition, double exposure,
                    double edgeLightX, double edgeLightZ, double toWaterX, double toWaterZ, double cohort) {
            this(seed, x, y, z, biome, gx, gz, convexity, temperature, moisture, snowMargin, wetDistance,
                    aboveWater, aquifer, competition, exposure, edgeLightX, edgeLightZ, toWaterX, toWaterZ, cohort, null);
        }
    }

    /** Radial surface root towards an anchor. solidButtress=true fills wood down to ground so
     * buttresses and slope roots never leave hollow rectangular stool-arches in midair. */
    public record RootRay(double dx, double dz, int reach, int startHeight, int radius, boolean solidButtress) {
        public RootRay(double dx, double dz, int reach, int startHeight, int radius) {
            this(dx, dz, reach, startHeight, radius, false);
        }
    }
    public enum PoplarPalette { YELLOW, ORANGE, RED }

    // Seed-specific translation of immutable noise tables keeps local variation stable across reloads.
    private static final GradientNoise WIND = new GradientNoise(0x57C72A34L);
    private static final GradientNoise CLONE = new GradientNoise(0xC10E33L);
    private static final double TAU = 2.0 * Math.PI;
    private final Site site;
    private final String biome;
    private final double slope, downX, downZ, windX, windZ, groundwater, exposure, snow, photoX, photoZ, clone;
    private final boolean dry, wet, alpine;
    private final boolean plantedGroup;
    private final double heightScale;

    private TreeSiteForces(Site site, boolean plantedGroup) {
        this(site, plantedGroup, 1.0);
    }

    private TreeSiteForces(Site site, boolean plantedGroup, double heightScale) {
        this.plantedGroup = plantedGroup;
        this.heightScale = Double.isFinite(heightScale) && heightScale > 0 ? heightScale : 1.0;
        this.site = site;
        String key = site.biome();
        int ns = key.indexOf(':');
        biome = ns < 0 ? key : key.substring(ns + 1);
        slope = Math.hypot(site.gx, site.gz);
        downX = slope == 0 ? 0 : -site.gx / slope;
        downZ = slope == 0 ? 0 : -site.gz / slope;
        dry = switch (biome) {
            case "savanna", "savanna_plateau", "windswept_savanna", "dry_woodland", "cold_steppe",
                 "arid_highlands", "semi_desert", "desert", "badlands", "wooded_badlands" -> true;
            default -> site.moisture < -.25 && site.temperature > .3;
        };
        wet = switch (biome) {
            case "fen", "mire", "swamp", "mangrove_swamp" -> true;
            default -> false;
        };
        alpine = biome.equals("alpine_heath") || biome.equals("paramo") || biome.equals("tundra")
                || biome.equals("grove") || biome.equals("snowy_slopes");
        double wetBank = (1 - ramp(6, 28, site.wetDistance)) * (1 - ramp(2, 7, site.aboveWater));
        // A concave drainage line can support a perched water table. Limit its influence in arid ground.
        double hollow = ramp(.20, 1.0, -site.convexity) * (.44 + .26 * ramp(-.8, .3, site.moisture));
        groundwater = Math.max(wetBank, Math.max(site.aquifer, hollow));
        snow = 1 - ramp(-2, 32, site.snowMargin);
        boolean coast = biome.equals("beach") || biome.equals("stony_shore") || biome.equals("snowy_beach");
        double ridge = ramp(.08, 1.2, site.convexity);
        exposure = unit(site.exposure + (1 - site.exposure) * unit(.43 * ridge + .27 * snow
                + (coast ? .38 : 0) + (biome.startsWith("windswept_") ? .35 : 0)));
        long salt = GradientNoise.mix(site.seed);
        double ox = (salt & 65535L) / 37.0, oz = ((salt >>> 16) & 65535L) / 37.0;
        double regional = WindField.prevailingAngle(site.seed, site.x, site.z);
        double local = WIND.value(site.x / 380.0 + ox, site.z / 380.0 + oz);
        double wa = regional + terrainTurn(regional, site.windGx, site.windGz)
                + Math.toRadians(8) * Math.clamp(local, -1.0, 1.0);
        windX = Math.cos(wa); windZ = Math.sin(wa);
        clone = CLONE.value(site.x / 30.0 + ox, site.z / 30.0 + oz);
        double topographic = .22 * unit(slope - .15);
        double photoLen = Math.max(1.0, Math.hypot(site.edgeLightX, site.edgeLightZ));
        double riverLen = Math.hypot(site.toWaterX, site.toWaterZ);
        // Distance is to an actual water edge. A cliff high above the same channel does not lean like a bank.
        double lean = riverLen == 0 ? 0 : (1 - ramp(6, 9, site.wetDistance)) * (1 - ramp(4, 8, site.aboveWater))
                * (.176 + .26 * (1 - ramp(0, 6, site.wetDistance))) / riverLen;
        photoX = topographic * downX + .26 * site.edgeLightX / photoLen + lean * site.toWaterX;
        photoZ = topographic * downZ + .26 * site.edgeLightZ / photoLen + lean * site.toWaterZ;
    }

    // Bend oblique flow toward the contour, fading on gentle slopes. The double-angle term
    // vanishes for head-on and parallel flow and bounds the turn to 15 degrees on steep terrain.
    private static double terrainTurn(double angle, double gx, double gz) {
        double x = Math.cos(angle), z = Math.sin(angle);
        double along = gx * x + gz * z;
        double across = gz * x - gx * z;
        return -Math.toRadians(15) * (2 * along * across) / (0.25 + gx * gx + gz * gz);
    }

    public static TreeSiteForces of(Site site) { return of(site, false); }
    public static TreeSiteForces of(Site site, boolean plantedGroup) { return new TreeSiteForces(Objects.requireNonNull(site), plantedGroup, 1.0); }
    public static TreeSiteForces of(Site site, boolean plantedGroup, double heightScale) {
        return new TreeSiteForces(Objects.requireNonNull(site), plantedGroup, heightScale);
    }
    public double heightScale() { return heightScale; }
    public static TreeSiteForces flat() {
        return of(new Site(0, 0, 72, 0, "plains", 0, 0, 0, .1, .1, 128, Double.POSITIVE_INFINITY,
                Double.POSITIVE_INFINITY, 0, .1, 0, 0, 0, 0, 0, .5));
    }

    public Site site() { return site; }
    public ForestStandModel.State stand() { return site.stand(); }
    public double slope() { return slope; }
    public double downX() { return downX; }
    public double downZ() { return downZ; }
    public double windX() { return windX; }
    public double windZ() { return windZ; }
    public double exposure() { return exposure; }
    public double competition() { return site.competition; }
    public double groundwater() { return groundwater; }
    public double internodeScale() { return 1 - .42 * exposure; }
    public double taper() { return .12 + .48 * exposure; }
    private double creep(double h) {
        double u = 1 - unit(h / .32);
        return (slope < .08 ? 0 : Math.min(1.4, slope)) * (.38 + .45 * snow) * u * u;
    }
    private double crownWind(double h) { return .38 * ramp(.36, .92, exposure) * (.16 + .84 * unit(h)); }
    public double stemX(double h) { return downX * creep(h) + photoX + windX * crownWind(h); }
    public double stemZ(double h) { return downZ * creep(h) + photoZ + windZ * crownWind(h); }

    /** Relative probability of extension in a heading; the windward hemisphere may lose 75% of buds. */
    public double branchVigor(double dx, double dz) {
        double len = Math.hypot(dx, dz);
        if (len == 0) return 1;
        double windDot = (dx * windX + dz * windZ) / len;
        double phototropism = (dx * photoX + dz * photoZ) / len;
        return Math.clamp((1 + Math.clamp(phototropism, -.44, .44)) *
                (1 + ramp(.55, 1, exposure) * windDot * (windDot < 0 ? .75 : .60)), .12, 2.2);
    }

    /** Natural recruitment after the native feature and FG stand-density filters. Player-planted trees
     * keep their identity. A null result means unsuitable ground for this natural candidate; do not retry. */
    public TreeSpecies recruit(TreeSpecies proposed) {
        Objects.requireNonNull(proposed);
        if (site.biome.indexOf(':') >= 0 && !site.biome.startsWith("freshgenerator:")) return proposed;
        double roll = GradientNoise.unit(site.seed ^ 0x35ecc017L, site.x, site.z);
        return switch (biome) {
            case "salt_flat", "volcanic_field" -> null;
            case "cloud_forest" -> roll < .76 ? TreeSpecies.JUNGLE : roll < .98 ? TreeSpecies.OAK : TreeSpecies.AZALEA;
            case "monsoon_forest" -> site.convexity > .2 && groundwater < .25 && roll < .36 ? TreeSpecies.ACACIA
                    : roll < .75 ? TreeSpecies.JUNGLE
                    : (groundwater > .45 && roll >= .982) ? TreeSpecies.AZALEA : TreeSpecies.OAK;
            case "dry_woodland" -> roll < .4 ? TreeSpecies.ACACIA : TreeSpecies.OAK;
            case "alpine_heath" -> site.snowMargin < -3 || site.exposure > .92 ? null
                    : roll < .44 ? TreeSpecies.SPRUCE : roll < .73 ? TreeSpecies.PINE : TreeSpecies.BIRCH;
            case "fen" -> roll < .6 ? TreeSpecies.BIRCH : TreeSpecies.OAK;
            case "mire" -> site.aboveWater <= 0 || site.convexity < -.20 ? null
                    : roll < .42 ? TreeSpecies.PINE : TreeSpecies.BIRCH;
            case "tundra" -> (groundwater > .35 && exposure < .45 || site.temperature > -.43 && site.convexity < -.2)
                    && site.snowMargin > -1 ? (roll < .68 ? TreeSpecies.BIRCH : TreeSpecies.SPRUCE) : null;
            case "cold_steppe" -> groundwater <= .35 ? null
                    : roll < .47 ? TreeSpecies.BIRCH : roll < .83 ? TreeSpecies.POPLAR : TreeSpecies.PINE;
            case "paramo" -> site.snowMargin <= 0 || site.convexity >= -.15 || exposure > .55 ? null : TreeSpecies.OAK;
            case "arid_highlands" -> groundwater <= .35 ? null : roll < .55 ? TreeSpecies.ACACIA : TreeSpecies.PINE;
            case "semi_desert" -> groundwater <= .35 ? null : TreeSpecies.ACACIA;
            default -> proposed;
        };
    }

    int stiltLaunch() {
        return biome.equals("mangrove_swamp") ? WetlandTrees.launch(site) : 2;
    }

    // Snow can reach the valley floor in a cold grove. Only a sheltered shoulder
    // below the treeline can carry a full spruce through that snow cover.
    private double groveShelter() {
        return (1 - ramp(155, 195, site.y)) * (1 - ramp(.36, .62, exposure))
                * (1 - ramp(.44, 1.05, slope)) * ramp(.12, .78, stand().disturbanceShield());
    }

    public TreeEcotype ecotype(TreeSpecies species) {
        if (species == TreeSpecies.MANGROVE) return TreeEcotype.STILT;
        boolean hardy = species == TreeSpecies.BIRCH || species == TreeSpecies.SPRUCE || species == TreeSpecies.PINE;
        if (biome.equals("mire") && hardy) return TreeEcotype.BOG_DWARF;
        if ((hardy || alpine) && (snow > .84 && (alpine || exposure > .62)
                || biome.equals("tundra") || biome.equals("paramo"))) {
            if (species != TreeSpecies.SPRUCE || !biome.equals("grove") || groveShelter() <= .12)
                return TreeEcotype.KRUMMHOLZ;
        }
        if (exposure > .60 && (hardy || biome.startsWith("windswept_") || alpine
                || species == TreeSpecies.ACACIA && biome.equals("arid_highlands"))) return TreeEcotype.FLAGGED;
        if (biome.equals("cloud_forest")) return TreeEcotype.CLOUD;
        if (wet) return TreeEcotype.WETLAND;
        if (dry && groundwater > .35) return TreeEcotype.GALLERY;
        if (dry) return TreeEcotype.DRY;
        if (plantedGroup && (species == TreeSpecies.SPRUCE || species == TreeSpecies.PINE)) return TreeEcotype.OLD_GROWTH;
        if (plantedGroup && species == TreeSpecies.JUNGLE) return TreeEcotype.EMERGENT;
        ForestStandModel.State st = site.stand();
        if (plantedGroup && st.oldGrowth() && (species == TreeSpecies.DARK_OAK || species == TreeSpecies.OAK)) return TreeEcotype.OLD_GROWTH;
        boolean naturalUnderstory = !plantedGroup && st.stratum() == ForestStandModel.CanopyStratum.UNDERSTORY;
        if (species == TreeSpecies.JUNGLE) {
            if (site.cohort < .18) return TreeEcotype.UNDERSTORY;
            if (!naturalUnderstory && ((st.oldGrowth() && st.stratum() == ForestStandModel.CanopyStratum.EMERGENT && st.interiority() >= 0.58)
                    || (site.cohort > .78 && site.moisture > .05 && st.maturity() > .62 && st.interiority() >= 0.64)))
                return TreeEcotype.EMERGENT;
        }
        if (!naturalUnderstory && st.oldGrowth() && st.stratum() == ForestStandModel.CanopyStratum.EMERGENT && st.interiority() >= 0.54
                && (species == TreeSpecies.OAK || species == TreeSpecies.DARK_OAK || species == TreeSpecies.BIRCH
                || species == TreeSpecies.POPLAR || species == TreeSpecies.SPRUCE || species == TreeSpecies.PINE))
            return TreeEcotype.OLD_GROWTH;
        if (!naturalUnderstory && ((biome.startsWith("old_growth_") && st.interiority() >= 0.48) || (site.convexity < -.15 && exposure < .2
                && site.moisture > .2 && st.maturity() > .55 && st.interiority() >= 0.52
                && (species == TreeSpecies.BIRCH || species == TreeSpecies.SPRUCE || species == TreeSpecies.PINE))))
            return TreeEcotype.OLD_GROWTH;
        if (site.wetDistance <= 6 && site.aboveWater <= 7) return TreeEcotype.RIPARIAN;
        if (competition() > .55) return TreeEcotype.CLOSED_STAND;
        if (competition() < .25) return TreeEcotype.OPEN_GROWN;
        return TreeEcotype.STANDARD;
    }

    /** Height budget (1 block = 1 m) coupling hydraulic SiteIndex, StandMaturity, and vertical canopy stratum. */
    public int heightLimit(TreeSpecies species) {
        TreeEcotype type = ecotype(species);
        ForestStandModel.State st = site.stand();
        double cohort = site.cohort;
        double sIdx = st.siteIndex();
        double mat = st.maturity();
        double intDepth = ramp(0.16, 0.88, st.interiority());
        // Tall, light-seeking species express their distinct architecture in the upper layer.
        // Keep margins, regeneration, planted groups and exposed or disturbed stands compact.
        var habitat = ForestHabitat.forBiome(site.biome());
        boolean highForest = habitat == ForestHabitat.WOODLAND || habitat == ForestHabitat.CLOSED_FOREST
                || habitat == ForestHabitat.TROPICAL_CANOPY || biome.equals("monsoon_forest");
        boolean upper = st.stratum() == ForestStandModel.CanopyStratum.CODOMINANT
                || st.stratum() == ForestStandModel.CanopyStratum.EMERGENT;
        double canopy = !plantedGroup && highForest && upper && !dry && type != TreeEcotype.FLAGGED
                ? intDepth * ramp(.38, .86, st.disturbanceShield()) : 0;
        double base = switch (species) {
            case OAK -> 21.5 + 3.5 * canopy;
            case DARK_OAK -> 19.5 + 2.5 * canopy;
            case PALE_OAK -> 18.5 + 2.5 * canopy;
            case BIRCH -> 17.2 + 2.0 * canopy;
            case POPLAR -> 18.8 + 5.8 * canopy;
            case SPRUCE -> 20.8 + 7.6 * canopy;
            case PINE -> 19.0 + 5.4 * canopy;
            // The tropical emergent already receives a separate giant envelope below.
            case JUNGLE -> 20.8 + (st.stratum() == ForestStandModel.CanopyStratum.EMERGENT ? 2.4 : 5.8) * canopy;
            case ACACIA -> 11.5;
            case CHERRY -> {
                // Grove maturity is capped for open habitats. Only sheltered, well-fed trees
                // can substantially overtop the lower canopy.
                double vigour = GradientNoise.unit(site.seed ^ 0x42B9E47AL, site.x, site.z);
                double depth = ramp(.16, .94, st.interiority());
                double shelter = ramp(.15, .82, st.disturbanceShield()) * (1 - .62 * exposure);
                double resource = ramp(.18, .72, sIdx);
                double upperShare = ramp(.12, .8, .72 * vigour + .28 * cohort);
                double release = depth * shelter * (.35 + .65 * resource) * (.34 + .66 * upperShare);
                double suppressed = ramp(.48, .94, competition()) * (1 - upperShare);
                double bog = (1 - ramp(.5, 2.4, site.aboveWater)) * (1 - ramp(1, 5, site.wetDistance));
                yield (11.5 + 3.5 * vigour + 9.0 * release) * (1 - .32 * suppressed)
                        * (1 - .24 * bog) * (1 - .25 * snow);
            }
            case MANGROVE -> 16.5;
            case AZALEA -> 7.5;
        };
        double effMat = species == TreeSpecies.CHERRY ? .49 + .35 * mat : mat;
        double h = base * (0.70 + 0.40 * sIdx) * (0.78 + 0.42 * effMat) * (0.86 + 0.25 * cohort);
        // Smooth edge-to-interior stature ramp so forest margins taper naturally into open biomes and deep massifs grow tall.
        if (!plantedGroup && species != TreeSpecies.ACACIA && species != TreeSpecies.AZALEA
                && species != TreeSpecies.MANGROVE && species != TreeSpecies.CHERRY) {
            h *= (0.79 + 0.43 * intDepth);
        }
        if (site.convexity < -.15 && exposure < .2 && site.moisture > .05) h *= 1.10 + .10 * cohort;
        double drought = dry ? .34 + .20 * ramp(-.25, .7, -site.moisture) : 0;
        h *= (1 - drought * (1 - ramp(0, .55, groundwater))) * internodeScale();

        boolean shelteredEmergent = canopy > 0 && st.stratum() == ForestStandModel.CanopyStratum.EMERGENT;
        boolean dwarfOrSpecial = type == TreeEcotype.KRUMMHOLZ || type == TreeEcotype.BOG_DWARF
                || type == TreeEcotype.UNDERSTORY || type == TreeEcotype.FLAGGED
                || type == TreeEcotype.DRY || type == TreeEcotype.GALLERY
                || (type == TreeEcotype.OPEN_GROWN && !shelteredEmergent);
        if (!plantedGroup && !dwarfOrSpecial && species != TreeSpecies.AZALEA
                && species != TreeSpecies.CHERRY && species != TreeSpecies.MANGROVE && species != TreeSpecies.ACACIA) {
            h *= switch (st.stratum()) {
                case EMERGENT -> {
                    double og = ramp(0.45, 0.85, mat);
                    yield (1.10 + 0.14 * intDepth) + og * (0.10 + 0.10 * intDepth * (0.5 + 0.5 * sIdx));
                }
                case CODOMINANT -> 1.0;
                case SUBCANOPY -> 0.58 + 0.18 * cohort;
                case UNDERSTORY -> 0.34 + 0.14 * cohort;
            };
        }

        double deepCore = plantedGroup ? 1.0 : ramp(0.45, 0.88, st.interiority());
        h = switch (type) {
            case KRUMMHOLZ -> 3 + 2 * cohort;
            case BOG_DWARF -> 3 + 3 * cohort;
            case OLD_GROWTH -> switch (species) {
                case SPRUCE -> Math.max(h, plantedGroup ? 28 + 12 * cohort : 18 + (10 + 12 * cohort * (0.55 + 0.45 * sIdx)) * deepCore);
                case PINE -> Math.max(h, plantedGroup ? 24 + 11 * cohort : 17 + (9 + 11 * cohort * (0.55 + 0.45 * sIdx)) * deepCore);
                case BIRCH -> Math.max(h, 16 + (7 + 8 * cohort * (0.55 + 0.45 * sIdx)) * deepCore);
                case POPLAR -> Math.max(h, 17 + (8 + 10 * cohort * (0.55 + 0.45 * sIdx)) * deepCore);
                case OAK, DARK_OAK -> Math.max(h, 17 + (7 + 9 * cohort * (0.55 + 0.45 * sIdx)) * deepCore);
                default -> h;
            };
            case FLAGGED -> Math.min(h, species == TreeSpecies.ACACIA ? 6 + 3 * cohort : 7 + 5 * cohort);
            case CLOUD -> {
                double limit = 11 + 10 * cohort;
                if ((!site.biome.equals("freshgenerator:cloud_forest") && !site.biome.equals("cloud_forest"))
                        || (species != TreeSpecies.OAK && species != TreeSpecies.JUNGLE))
                    yield Math.min(h, limit);
                // Sheltered ravines can support taller crowns. Keep the existing stratum and
                // cohort, but let exposed upper ridges limit even dominant, mature trees.
                double ridge = ramp(.03, .95, site.convexity);
                double altitude = ramp(122, 200, site.y);
                double wind = unit(.48 * ridge + .32 * exposure + .20 * altitude);
                double shelter = (1 - wind) * (.40 + .60 * ramp(-.08, .78, -site.convexity))
                        * ramp(-.06, .23, site.moisture);
                yield Math.min(h * (1 + .20 * shelter - .18 * wind),
                        limit + (5 + 3 * cohort) * shelter - (4 + 3 * cohort) * wind);
            }
            case EMERGENT -> Math.max(h, plantedGroup ? 31 + 13 * cohort : 21 + (11 + 13 * cohort * (0.55 + 0.45 * sIdx)) * deepCore * ramp(0.50, 0.90, mat));
            case UNDERSTORY -> 2 + 2 * cohort;
            case DRY -> species == TreeSpecies.OAK ? Math.min(h, 6 + 3.5 * cohort) : h;
            case GALLERY -> h * (1 + .22 * groundwater);
            case OPEN_GROWN -> species == TreeSpecies.OAK || species == TreeSpecies.BIRCH || species == TreeSpecies.POPLAR
                    || species == TreeSpecies.JUNGLE
                    ? Math.min(h, 13.0 + 5.8 * cohort + 5.5 * intDepth + (species.maxHeight() - 22) * canopy) : h;
            case STILT -> biome.equals("mangrove_swamp")
                    ? WetlandTrees.height(site, h, groundwater, exposure, true) : Math.max(h, 9 + 4 * cohort);
            case WETLAND -> biome.equals("swamp")
                    ? WetlandTrees.height(site, h, groundwater, exposure, false) : h;
            default -> h;
        };
        if (species == TreeSpecies.SPRUCE && !plantedGroup && type != TreeEcotype.OLD_GROWTH
                && type != TreeEcotype.KRUMMHOLZ && !dry && !wet) {
            if (biome.equals("grove") && snow > .84) {
                // Blend back into the low wind-pruned form as shelter runs out.
                double layer = upper ? 1 : st.stratum() == ForestStandModel.CanopyStratum.SUBCANOPY ? .66 : .30;
                h = 3 + 2 * cohort + (9 + 5 * cohort + 4 * sIdx) * layer * groveShelter();
            } else if (habitat == ForestHabitat.ALPINE_EDGE || habitat == ForestHabitat.COLD_OPEN) {
                // These sites lack the woodland canopy bonus. Give sheltered trees
                // room to grow above the lower tier, without lifting exposed ridges.
                double shelter = (1 - ramp(.43, .78, exposure)) * (1 - ramp(135, 195, site.y))
                        * ramp(.18, .70, st.disturbanceShield());
                h *= 1 + (upper ? .38 : .18) * shelter;
            }
        }
        if (heightScale != 1.0) h *= heightScale;
        return Math.clamp((int) Math.round(h), 2, species.maxHeight());
    }

    /** All leaves at a site share a clonal baseline. Only a minority of transitional crowns show a
     * subtle sunlit top blush so ordinary groves display coherent gold, amber and crimson stands
     * instead of uniform two-tone caps. */
    public PoplarPalette poplarPalette(double relativeHeight, double skyLightFraction) {
        double cold = .36 * ramp(-.45, .65, -site.temperature) + .22 * ramp(62, 185, site.y)
                + .22 * snow + .10 * ramp(.15, 1, -site.convexity) - .11 * groundwater + .36 * clone
                + .045 * ramp(.74, .96, relativeHeight) * ramp(.55, .90, skyLightFraction);
        return cold < .22 ? PoplarPalette.YELLOW : cold < .56 ? PoplarPalette.ORANGE : PoplarPalette.RED;
    }

    /**
     * Biomechanical surface roots and buttresses with deterministic non-overlapping priority across all 12 species:
     * 1. UNDERSTORY / AZALEA -> no surface roots.
     * 2. STILT (MANGROVE) -> open aerial prop arches (solidButtress=false).
     * 3. tropicalButtress (JUNGLE EMERGENT / tall OLD_GROWTH) -> solid plank buttresses (rise 1..3).
     * 4. sloped (steep hillsides) -> ground-hugging downslope stabilization roots (rise 0).
     * 5. temperateButtress (mature OAK/DARK_OAK/PALE_OAK/SPRUCE/PINE) -> low grounded buttress toes.
     * 6. skirt (wetland/riparian non-slender) -> low grounded spread roots (rise 0).
     * 7. veteranToe (mature open/veteran OAK) -> low grounded surface toes (rise 0).
     */
    public RootRay[] roots(TreeSpecies species) {
        int arch = stiltLaunch();
        TreeEcotype type = ecotype(species);
        if (type == TreeEcotype.UNDERSTORY || species == TreeSpecies.AZALEA) return new RootRay[0];

        boolean stilt = type == TreeEcotype.STILT;
        boolean slender = species == TreeSpecies.BIRCH || species == TreeSpecies.POPLAR;
        int hLim = heightLimit(species);
        boolean tropicalButtress = !stilt && species == TreeSpecies.JUNGLE
                && (type == TreeEcotype.EMERGENT || (type == TreeEcotype.OLD_GROWTH && hLim >= 26));
        boolean sloped = !stilt && !tropicalButtress && (slender ? slope >= .65 : slope >= .52);
        boolean temperateButtress = !stilt && !tropicalButtress && !sloped
                && (species == TreeSpecies.OAK || species == TreeSpecies.DARK_OAK || species == TreeSpecies.PALE_OAK
                        || species == TreeSpecies.SPRUCE || species == TreeSpecies.PINE)
                && ((type == TreeEcotype.OLD_GROWTH && hLim >= 23)
                        || ((species == TreeSpecies.DARK_OAK || species == TreeSpecies.PALE_OAK)
                                && site.stand().stratum() != ForestStandModel.CanopyStratum.UNDERSTORY
                                && hLim >= 18));
        boolean skirt = !stilt && !tropicalButtress && !sloped && !temperateButtress
                && !slender && hLim >= 16 && (wet || (site.wetDistance <= 3 && site.aboveWater <= 2));
        boolean veteranToe = !stilt && !tropicalButtress && !sloped && !temperateButtress && !skirt
                && species == TreeSpecies.OAK && hLim >= 22
                && (type == TreeEcotype.OPEN_GROWN || site.stand().maturity() > .78);
        if (!stilt && !tropicalButtress && !sloped && !temperateButtress && !skirt && !veteranToe) {
            return new RootRay[0];
        }

        double uCount = GradientNoise.unit(site.seed ^ 0x5A06L, site.x, site.z);
        int count = stilt ? 4 + (int) (4 * uCount)
                : tropicalButtress ? 4 + (int) (2 * uCount)
                : sloped ? (slender ? 2 : (slope >= .60 ? 4 : 3))
                : temperateButtress ? 3 + (int) (2 * uCount)
                : 3;
        RootRay[] rays = new RootRay[count];
        boolean downslopeOriented = sloped || (tropicalButtress && slope >= .38);
        double base = downslopeOriented
                ? Math.atan2(downZ, downX)
                : TAU * GradientNoise.unit(site.seed ^ 0x57E1L, site.x, site.z);
        for (int i = 0; i < count; i++) {
            double individual = GradientNoise.unit(site.seed + i * 7L, site.x, site.z);
            double angle = base + i * TAU / count + (individual - .5) * .32;
            double dx = Math.cos(angle), dz = Math.sin(angle);
            double fall = slope * (dx * downX + dz * downZ);
            int reach = stilt ? 2 + (int) (3 * individual)
                    : tropicalButtress ? 2 + (int) (2 * individual)
                    : sloped ? (slender ? 1 : (fall > .15 ? 2 + (int) (1.5 * individual) : 1))
                    : temperateButtress ? 1 + (int) (2 * individual)
                    : 1 + (int) (1.5 * individual);
            int rise = stilt ? Math.max(arch - 1, 2 + (int) (4 * individual))
                    : tropicalButtress ? 1 + (int) (2.2 * individual)
                    : temperateButtress ? ((hLim >= 28 && (species == TreeSpecies.DARK_OAK || species == TreeSpecies.OAK) && individual > .72) ? 1 : 0)
                    : 0;
            int radius = stilt ? 4 + (int) (2.5 * individual)
                    : tropicalButtress ? 4 + (int) (2 * individual)
                    : sloped ? (slender ? 3 : (fall > .15 ? 3 + (int) (1.5 * individual) : 3))
                    : temperateButtress ? 3 + (int) (2 * individual)
                    : 3 + (int) (1.2 * individual);
            rays[i] = new RootRay(dx, dz, reach, rise, radius, !stilt);
        }
        return rays;
    }

    private static double bounded(double v) {
        if (!Double.isFinite(v)) throw new IllegalArgumentException("Non-finite tree site field");
        return unit(v);
    }
    private static double unit(double t) { return Math.clamp(t, 0, 1); }
    private static double ramp(double lo, double hi, double t) {
        double u = unit((t - lo) / (hi - lo));
        return u * u * (3 - 2 * u);
    }
}
