package dev.freshgenerator.underground;

import dev.freshgenerator.core.Craton;
import dev.freshgenerator.core.Landforms;
import dev.freshgenerator.landform.LandformDensity;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.levelgen.Heightmap;

/** Geological provinces of the current world (user request 30.11, docs/underworld-ocean-1.0.md, section 2): what kind of
 * rock lies under a place, read from the real ground and surface biome there, the volcanoes of the landform model and the
 * ancient massifs. Weights 0..1:
 * <ul><li>sedimentary - lowland basins, plains, swamps and floodplains, the coal measures;</li>
 * <li>mountain - mountain belts and high massifs, the veins of copper and gold;</li>
 * <li>volcanic - volcanoes and their roots, porphyry copper and epithermal gold;</li>
 * <li>massif - the ancient crystalline basement near the surface (iron, kimberlites);</li>
 * <li>marine - the sea floor (no coal: coal is the peat of swamps on land).</li></ul>
 * Weights are read at the corners of a chunk (shared with its neighbours) and interpolated inside it, so a seam or a
 * province never changes at a chunk border. */
public final class Geology {
    private Geology() { }

    /** Province weights of a point. */
    public record Weights(double sedimentary, double mountain, double volcanic, double massif, double marine, double ground) {
        static Weights lerp(Weights a, Weights b, double t) {
            return new Weights(a.sedimentary + (b.sedimentary - a.sedimentary) * t, a.mountain + (b.mountain - a.mountain) * t,
                    a.volcanic + (b.volcanic - a.volcanic) * t, a.massif + (b.massif - a.massif) * t,
                    a.marine + (b.marine - a.marine) * t, a.ground + (b.ground - a.ground) * t);
        }
    }

    /** The weights at the four corners of a chunk, interpolated inside it. */
    public static final class Chunk {
        private final Weights c00, c10, c01, c11;
        public final Weights mean;
        Chunk(Weights c00, Weights c10, Weights c01, Weights c11) {
            this.c00 = c00; this.c10 = c10; this.c01 = c01; this.c11 = c11;
            mean = Weights.lerp(Weights.lerp(c00, c10, 0.5), Weights.lerp(c01, c11, 0.5), 0.5);
        }
        /** Weights at block (dx, dz) of the chunk (0..15). */
        public Weights at(int dx, int dz) {
            double fx = (dx + 0.5) / 16, fz = (dz + 0.5) / 16;
            return Weights.lerp(Weights.lerp(c00, c10, fx), Weights.lerp(c01, c11, fx), fz);
        }
    }

    /** The provinces of the chunk at (x0, z0); the ground comes from the drainage field (field, null: the heightmaps). */
    public static Chunk chunk(WorldGenLevel level, LandformDensity.World landforms, Craton craton, dev.freshgenerator.core.hydro.HydroField field, int x0, int z0) {
        return new Chunk(at(level, landforms, craton, field, x0, z0), at(level, landforms, craton, field, x0 + 16, z0),
                at(level, landforms, craton, field, x0, z0 + 16), at(level, landforms, craton, field, x0 + 16, z0 + 16));
    }

    /** The ground of a column for the provinces: the carved ground of the drainage model - a pure function of the seed.
     * The heightmaps of the neighbouring chunks carry the trees of those already decorated, so the provinces (and every
     * ore of the chunk, drawn from one random sequence) depended on the order of generation (audit 30.11, risk 8). */
    static int ground(WorldGenLevel level, dev.freshgenerator.core.hydro.HydroField field, dev.freshgenerator.core.hydro.HydroField.Column c, int x, int z) {
        if (field == null) return level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z);
        field.column(x, z, c);
        return (int) Math.ceil(c.terrain);
    }

    private static final int[][] AROUND = {{-6, -6}, {6, -6}, {-6, 6}, {6, 6}};

    /** Province weights at (x, z), from the ground of four columns round it, the surface biome there, the volcanoes and the
     * ancient massifs. */
    public static Weights at(WorldGenLevel level, LandformDensity.World landforms, Craton craton, dev.freshgenerator.core.hydro.HydroField field, int x, int z) {
        double mean = 0, hi = -1e9, lo = 1e9;
        dev.freshgenerator.core.hydro.HydroField.Column c = new dev.freshgenerator.core.hydro.HydroField.Column();
        for (int[] o : AROUND) {
            int h = ground(level, field, c, x + o[0], z + o[1]);
            mean += h; hi = Math.max(hi, h); lo = Math.min(lo, h);
        }
        mean /= AROUND.length;
        Holder<Biome> b = level.getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock((int) mean + 1), QuartPos.fromBlock(z));
        return weights(mean, hi - lo, b, volcanic(landforms, x, z), craton.weight(x, z));
    }

    /** The weights for known inputs (package-private for the tests). */
    static Weights weights(double ground, double relief, Holder<Biome> b, double volcanic, double massifField) {
        boolean mountainBiome = b.is(BiomeTags.IS_MOUNTAIN), hill = b.is(BiomeTags.IS_HILL), ocean = b.is(BiomeTags.IS_OCEAN),
                badlands = b.is(BiomeTags.IS_BADLANDS), beach = b.is(BiomeTags.IS_BEACH);
        boolean swamp = b.is(Biomes.SWAMP) || b.is(Biomes.MANGROVE_SWAMP), desert = b.is(Biomes.DESERT);
        double m = Math.max(smooth(118, 178, ground), Math.max(mountainBiome ? 0.75 : 0, hill ? 0.45 : 0));
        m = Math.min(1, m + 0.25 * smooth(12, 40, relief));
        double marine = ocean ? smooth(58, 44, ground) : 0;
        double a = massifField * (1 - 0.6 * m) * (1 - volcanic) * (1 - marine);
        double humid = swamp ? 1.25 : desert ? 0.55 : badlands ? 0.6 : beach ? 0.5 : 1.0;
        double sed = (1 - m) * (1 - volcanic) * (1 - 0.65 * a) * (1 - marine) * smooth(150, 104, ground) * humid;
        return new Weights(Math.min(1, sed), m, volcanic, a, marine, ground);
    }

    /** Volcanic weight at (x, z): 1 on and under a volcano, fading out to 2.6 radii (the roots and the porphyry halo of a
     * stratovolcano are wider than its cone); a field of cinder cones counts over its whole spread, an extinct volcano a
     * little less than a live one. */
    /** The volcanic weight of (x, z) for other systems (the rock strata of the surface, StrataRule). */
    public static double volcanicWeight(LandformDensity.World w, int x, int z) { return volcanic(w, x, z); }
    static double volcanic(LandformDensity.World w, int x, int z) {
        if (w == null) return 0;
        int vi = Math.floorDiv(x, Landforms.VOLCANO_CELL), vj = Math.floorDiv(z, Landforms.VOLCANO_CELL);
        double best = 0;
        for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
            Landforms.Volcano v = w.volcano(vi + di, vj + dj, w.model, w);
            if (v == null) continue;
            double r = v.kind == Landforms.Kind.CINDER ? Math.max(40, 0.8 * v.reach()) : Math.max(30, v.radius);
            double d = Math.hypot(x - v.x, z - v.z) / r;
            if (d >= 2.6) continue;
            double stage = v.stage == Landforms.Stage.ACTIVE ? 1 : v.stage == Landforms.Stage.DORMANT ? 0.95 : 0.8;
            best = Math.max(best, (1 - smooth(1.0, 2.6, d)) * stage);
        }
        return best;
    }

    static double smooth(double a, double b, double v) {
        double t = (v - a) / (b - a);
        t = t < 0 ? 0 : t > 1 ? 1 : t;
        return t * t * (3 - 2 * t);
    }
}
