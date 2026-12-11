package dev.freshgenerator.underground;

import dev.freshgenerator.core.CaveRooms;
import dev.freshgenerator.core.Craton;
import dev.freshgenerator.core.Dolines;
import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.hydro.BaseTerrain;
import dev.freshgenerator.core.hydro.HydroClimate;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroModel;
import dev.freshgenerator.landform.LandformDensity;
import dev.freshgenerator.landform.CaveHallDensity;
import net.minecraft.core.Holder;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biome;

/** The fields of the underground of the current world, shared by the cave biomes (CaveBiomes), the noise fill
 * (HydroAquifer: lava tubes, dolines, the tight deep dark, the dry karst) and the cave decoration (CaveDecor), so a
 * biome and its blocks never disagree (docs/underworld-ocean-1.0.md, sections 1, 3, 4, 5, 7). Pure seeded fields. */
public final class UnderLayers {
    /** Hot bottom: mean height of its upper boundary and the swing of the boundary; rise over geothermal ground. */
    public static final double HOT_TOP = -89, HOT_SWING = 5, HOT_RISE = 14;
    /** Deep dark band: top (mean) and the rock it keeps above the hot bottom. */
    public static final double DEEP_TOP = -22, DEEP_MARGIN = 6;
    /** Karst region threshold on the karst field. */
    public static final double KARST = dev.freshgenerator.core.Landforms.KARST;
    /** Below this height the karst holds no river (the native aquifer rules there). */
    public static final double KARST_FLOOR = -44;
    /** River levels of the karst: the upper and the main cave level (KarstCaveCompiler: upper centre 6, half-height 3.5;
     * main centre -24, half-height 7) - each formed at a water table; the water stands a few blocks over their floors. */
    public static final double TABLE_UPPER = 5, TABLE_MAIN = -28;

    public final Craton craton;
    private final GradientNoise hotNoise, deepNoise, quietNoise, karstNoise, edgeNoise, geoNoise, tableNoise;
    final GradientNoise lushNoise, iceNoise;
    private final long seed;
    /** The landforms of the world: the karst field is theirs (the ponors open in it), or null (tests: a field of its own).
     * Held weakly: the static memo below must not keep a closed world's samplers and caches alive (code review 30.11). */
    private final java.lang.ref.WeakReference<LandformDensity.World> landforms;
    private final boolean withLandforms;

    private UnderLayers(long seed, LandformDensity.World landforms) {
        this.seed = seed;
        this.landforms = new java.lang.ref.WeakReference<>(landforms);
        this.withLandforms = landforms != null;
        craton = new Craton(seed);
        long s = seed ^ 0x2F6B1D3C9A4E5F71L;
        hotNoise = new GradientNoise(s); deepNoise = new GradientNoise(s + 1); quietNoise = new GradientNoise(s + 2);
        lushNoise = new GradientNoise(s + 3); iceNoise = new GradientNoise(s + 4); karstNoise = new GradientNoise(s + 5);
        edgeNoise = new GradientNoise(s + 6); geoNoise = new GradientNoise(s + 7); tableNoise = new GradientNoise(s + 8);
    }
    private static volatile UnderLayers last;
    public static void clearLast() { last = null; }
    /** The fields of the world with this seed and these landforms (their karst field). */
    public static UnderLayers of(long seed, LandformDensity.World landforms) {
        UnderLayers u = last;
        if (u != null && u.seed == seed && u.landforms.get() == landforms) return u;
        u = new UnderLayers(seed, landforms);
        last = u;
        return u;
    }

    /** Ragged edge of every boundary: a 3-D wobble of about +-1. */
    public double edge(int x, int y, int z) { return edgeNoise.fractal(x + 0.5 * y, z - 0.5 * y, 48, 2); }

    /** Geothermal weight of (x, z): volcanoes and their roots (Geology.volcanic) and patches of the volcanic provinces. */
    public double geothermal(LandformDensity.World landforms, int x, int z) {
        if (landforms == null) return 0;
        double v = Geology.volcanic(landforms, x, z);
        double province = landforms.model.province(x, z);
        if (province > 0) v = Math.max(v, 0.8 * province * smooth(0.06, 0.34, geoNoise.fractal(x, z, 900, 2)));
        return v;
    }
    /** Height of the sulfur plume over the hot bottom at the conduit of an active volcano (blocks). */
    public static final double PLUME = 50;
    /** Top of the sulfur plume at (x, z) over the hot bottom hot, or -infinity: the hydrothermal root of a stratovolcano,
     * shield or caldera (not of cinder fields or seamounts) - a cone round the conduit, highest under the vent (about
     * Y-20 under an active volcano, lower under dormant and extinct ones) and a few hundred blocks across at its foot
     * (3.2 crater radii, 80-260 blocks), never the whole edifice: the plume of the first build spread over 2.6 radii of
     * the cone, 2-5 km, and filled 66-74% of the rock from Y-80 to Y+27 with sulfur and cinnabar (audits 30.11, seeds 7,
     * 99999, 123456789). The patches of the volcanic provinces away from volcanoes have none. */
    public double sulfurTop(LandformDensity.World w, int x, int z, double hot) {
        if (w == null) return Double.NEGATIVE_INFINITY;
        int vi = Math.floorDiv(x, dev.freshgenerator.core.Landforms.VOLCANO_CELL), vj = Math.floorDiv(z, dev.freshgenerator.core.Landforms.VOLCANO_CELL);
        double best = Double.NEGATIVE_INFINITY;
        for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
            dev.freshgenerator.core.Landforms.Volcano v = w.volcano(vi + di, vj + dj, w.model, w);
            if (v == null || v.kind == dev.freshgenerator.core.Landforms.Kind.CINDER) continue;
            if (v.ocean && v.base + v.height <= HydroModel.SEA_LEVEL + 2) continue;
            double foot = Math.max(80, Math.min(260, 3.2 * v.craterR)), d = Math.hypot(x - v.x, z - v.z);
            if (d >= foot * 1.2) continue;
            d /= foot * (1 + 0.15 * geoNoise.fractal(x, z, 120, 2));
            if (d >= 1) continue;
            double stage = v.stage == dev.freshgenerator.core.Landforms.Stage.ACTIVE ? 1 : v.stage == dev.freshgenerator.core.Landforms.Stage.DORMANT ? 0.85 : 0.6;
            best = Math.max(best, hot + 6 + PLUME * stage * (1 - d));
        }
        return best;
    }

    /** Rock kept over a lava tube under and beside river, lake and sea water (blocks), and how near the water counts. */
    public static final double TUBE_SEAL = 3, TUBE_WET_REACH = 8;
    /** The air span of a lava tube in column (x, z) as the noise fill cuts it (HydroAquifer) and the decoration dresses it
     * (CaveDecor): {bottom, top, open, mound} - top +infinity under an open window. The tube lies under the surface of its
     * flow, and a river cut into the flow deeper than the tube's roof drained into it; a window shut beside water was cut
     * from the ground before the rivers, and the decoration dressed the soil round it in basalt anyway (code review 30.11).
     * Under and beside water the roof stays TUBE_SEAL blocks under the carved ground and no window opens. Null where no
     * tube passes or the seal leaves no room. */
    public static double[] tube(LandformDensity.World landforms, HydroField field, HydroField.Column c, int x, int z) {
        return tube(landforms, field, c, x, z, false);
    }
    /** The same; builtOnly (the biome search on the server thread, CaveSpot): where the drainage model has not built the
     * column (HydroBiomes.readable) the tube is taken as on dry land - its water is not known, and reading it built the
     * model there (code review 01.12). */
    public static double[] tube(LandformDensity.World landforms, HydroField field, HydroField.Column c, int x, int z, boolean builtOnly) {
        // Most columns have no volcano with old flows within reach: told from the cached sites of the area, without the list
        // of sites touching the column (a new list per column).
        if (!landforms.tubesPossible(x, z)) return null;
        double[] t = dev.freshgenerator.core.LavaTubes.span(landforms.near(x, z), x, z);
        if (t == null) return null;
        double bottom = Math.floor(t[0]), top = Math.ceil(t[1]) - 1, mound = t[3];
        boolean window = t[2] > 0;
        if (builtOnly && !dev.freshgenerator.hydrology.HydroBiomes.readable(field, x, z))
            return new double[]{bottom, window ? Double.POSITIVE_INFINITY : top, window ? 1 : 0, mound};
        field.column(x, z, c);
        if (c.wetIncludingSea() || c.wetDistance < TUBE_WET_REACH) {
            top = Math.min(top, Math.floor(c.terrain) - TUBE_SEAL - 1);
            window = false; mound = 0;
        } else if (window) top = Double.POSITIVE_INFINITY;
        if (top < bottom) return null;
        return new double[]{bottom, top, window ? 1 : 0, mound};
    }

    /** Whether (x, z) lies on or by the sea: the ground before the rivers there or 16 blocks away lies below the sea
     * level. The karst keeps its native water there - the sea stands over the shore and the caves under it are flooded
     * (the dry karst of the first build took the sea water off shores at Y58-62 and left the sea standing in a wall of 5
     * blocks, audit 30.11, seeds 55555, 99999, 271828, 424242). */
    public static boolean coastal(BaseTerrain terrain, int x, int z) {
        double sea = HydroModel.SEA_LEVEL + 1;
        return terrain.at(x, z) < sea || terrain.at(x + 16, z) < sea || terrain.at(x - 16, z) < sea
                || terrain.at(x, z + 16) < sea || terrain.at(x, z - 16) < sea;
    }

    /** Reference depths before drainage. READY/PURE searches and chunk generation share these curves. */
    public record IceBand(double bottom, double split) {
        public static final IceBand NONE = new IceBand(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY);
        public boolean present() { return Double.isFinite(bottom); }
        public double oreBoost() { return present() ? (bottom <= -35 ? 0.25 : 0.15) : 0; }
    }

    static boolean arctic(int x, int z, float t, CaveHallDensity.Model halls) {
        return t < CaveBiomes.ARCTIC_T && (halls == null ? t <= 0 : halls.setting(x, z) == HydroClimate.Setting.ARCTIC);
    }

    static boolean frozen(double base, float t, boolean arctic, boolean marine) {
        return !marine && (arctic || t <= -0.05f && base >= 92 || t <= -0.45f);
    }

    public double iceScore(int x, int z, double temperature, boolean arctic) {
        double cold = Math.max(smooth(0, -0.7, temperature), arctic ? 0.35 : 0);
        return cold + 0.45 * iceNoise.fractal(x, z, 320, 2);
    }

    /** Surface is the biome of the land at base + 2; this calculation reads no drainage tiles. */
    public IceBand iceBand(int x, int z, double base, Holder<Biome> surface, CaveHallDensity.Model halls,
                           LandformDensity.World world) {
        float t = surface.value().getBaseTemperature();
        boolean arctic = arctic(x, z, t, halls);
        if (!frozen(base, t, arctic, base < 58 || surface.is(BiomeTags.IS_OCEAN))) return IceBand.NONE;
        double score = iceScore(x, z, t, arctic);
        if (score <= 0.55) return IceBand.NONE;
        double geo = geothermal(world, x, z);
        return iceBand(x, z, base, score, hotTop(x, z, geo), geo);
    }

    /** The permafrost lens occupies roughly 60% of the underground column (tapering gently from ~52% at the cold
     * fringe to ~69% in the deepest Arctic/mountain cores, where deep cathedrals and volcanic collapses sit), divided
     * roughly 1:2 (~20% upper freshgenerator:ice_caves, ~40% deep minecraft:ice_caves). Geothermal rock pushes the
     * frozen toe upward. Extra height in a high mountain peak thickens the alpine upper tier without distorting the
     * deep gallery floor. */
    public IceBand iceBand(int x, int z, double base, double iceScore, double hot, double geo) {
        if (iceScore <= 0.55) return IceBand.NONE;
        double top = base - CaveBiomes.SHALLOW;
        double core = smooth(0.55, 1.05, iceScore);
        // Underground crust below typical plain surface (Y 68 down to deep lava floor Y -104 = 172 blocks).
        // Fringe cold: ~52% (Y -21); typical cold: ~61% (Y -37); deep cold core: ~70% (Y -53, with wave down to -61).
        double coldFraction = 0.51 + 0.19 * core;
        double rawBottom = 68.0 - coldFraction * 172.0
                + 6.5 * iceNoise.fractal(z + 317, x - 193, 210, 2)
                + 2.5 * iceNoise.fractal(x + 91, z - 611, 72, 1);
        double bottom = Math.max(hot + 16 + 10 * geo, rawBottom);
        if (top - bottom < 24) return IceBand.NONE;
        double splitTop = Math.min(top, 76);
        double wave = 7.5 * iceNoise.fractal(x - 509, z + 271, 136, 2)
                + 2.5 * iceNoise.fractal(z - 173, x + 419, 54, 1);
        double split = Math.clamp(splitTop - (splitTop - bottom) / 3.0 + wave, bottom + 14, top - 10);
        return new IceBand(bottom, split);
    }

    /** Top of the hot bottom at (x, z), raised over geothermal ground. */
    public double hotTop(int x, int z, double geo) { return HOT_TOP + HOT_SWING * 1.6 * hotNoise.fractal(x, z, 700, 2) + HOT_RISE * geo; }
    /** Quietness of the deep rock: the ancient massifs, away from heat and the sea floor. */
    public double quiet(int x, int z, double geo, boolean marine) {
        return (craton.weight(x, z) + 0.35 * quietNoise.fractal(x, z, 600, 2)) * (1 - geo) * (marine ? 0.3 : 1);
    }
    /** Top of the deep dark band at (x, z). */
    public double deepTop(int x, int z) { return DEEP_TOP + 6 * 1.6 * quietNoise.fractal(z, x, 500, 2); }
    /** Whether a quiet value makes deep dark there. */
    public static boolean deepDark(double quiet, double edge) { return quiet > 0.5 + 0.1 * edge; }
    /** The karst field (regions where it exceeds KARST hold karst: dripstone caves, karst water, ponors): the landforms'
     * own (Landforms.karst), so the caves of a karst region and the ponors of its valleys agree. */
    public double karst(int x, int z) {
        if (!withLandforms) return karstNoise.fractal(x, z, 1000, 2);
        LandformDensity.World w = landforms.get();
        // The world of these layers is closed (only a stale caller can still ask): no karst.
        return w != null ? w.karst(x, z) : -1;
    }
    /** Whether (x, z) is karst for a known surface: not frozen, not volcanic, not under the sea. */
    public boolean karstRegion(int x, int z, double edge, boolean marine, boolean frozen, double geo) {
        return !marine && !frozen && geo < 0.2 && karst(x, z) > KARST + 0.05 * edge;
    }

    /** The water table of the karst at (x, z): the upper cave level under lowland karst, the main level under the
     * uplands (the water drains deeper where the base of erosion lies deeper), from the ground before the rivers smoothed
     * over 48 blocks. */
    public double table(BaseTerrain terrain, int x, int z) {
        double g = 0;
        for (int dz = -48; dz <= 48; dz += 48) for (int dx = -48; dx <= 48; dx += 48) g += terrain.at(x + dx, z + dz);
        g /= 9;
        double w = smooth(82, 122, g);
        return TABLE_UPPER + (TABLE_MAIN - TABLE_UPPER) * w + 2.2 * tableNoise.fractal(x, z, 420, 2);
    }

    /** Whether a chamber's doline breaks open at this world: a thin enough roof, dry land around its mouth (no river,
     * lake or sea within its funnel and a margin), not on volcanoes, not in deserts, badlands or the arctic. */
    public boolean dolineOpen(Dolines.Doline d, CaveRooms.Room room, BaseTerrain terrain, HydroField field, LandformDensity.World landforms) {
        if (d == null) return false;
        double ground = terrain.at(d.topX(), d.topZ());
        // The mouth: where the leaning axis meets the ground.
        double mx = d.axisX(ground), mz = d.axisZ(ground);
        ground = terrain.at(mx, mz);
        double roof = ground - d.topY();
        if (roof < Dolines.ROOF_MIN || roof > Dolines.ROOF_MAX || ground < 68) return false;
        // No sea near the mouth: the funnel of a column widens with the height above that column's own ground, and on the
        // sea floor beside a coast (ground about Y50) it reached 20-30 blocks round the axis at Y55-62 - air instead of sea
        // water (code review 30.11).
        for (double rr = d.radius() + 10; rr <= d.radius() + 40; rr += 10)
            for (int k = 0; k < 16; k++) {
                double a = k * Math.PI / 8;
                if (terrain.at(mx + Math.cos(a) * rr, mz + Math.sin(a) * rr) < HydroModel.SEA_LEVEL + 1) return false;
            }
        if (landforms != null && Geology.volcanic(landforms, (int) mx, (int) mz) > 0.15) return false;
        if (field != null) {
            HydroField.Column c = new HydroField.Column();
            field.column((int) Math.floor(mx), (int) Math.floor(mz), c);
            if (c.wet() || c.wetDistance < d.radius() + 30) return false;
            HydroClimate.Setting s = field.model().setting(HydroModel.nodeAt((int) mx, (int) mz));
            if (s == HydroClimate.Setting.DESERT || s == HydroClimate.Setting.BADLANDS || s == HydroClimate.Setting.ARCTIC) return false;
        }
        return true;
    }

    static double smooth(double a, double b, double v) {
        double t = (v - a) / (b - a);
        t = t < 0 ? 0 : t > 1 ? 1 : t;
        return t * t * (3 - 2 * t);
    }
}
