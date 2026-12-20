package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.LandBiomeRules;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.landform.IslandBiomes;
import dev.freshgenerator.landform.LandformDensity;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;

/** The four corners of a chunk share their 3x3 neighbourhood with adjacent chunks.
 * Sample the land model only, so features and chunk generation order cannot move the edge. */
final class BiomeMargins {
    final Field aridity = new Field(), taiga = new Field(), badlands = new Field();
    final Field woodland = new Field(), monsoon = new Field();

    static final class Field {
        private final double[] corners = new double[4];

        void add(int i, int j, double value) {
            for (int a = 0; a < 4; a++) {
                int weight = (2 - Math.abs(i - (a & 1))) * (2 - Math.abs(j - (a >> 1)));
                corners[a] += weight * value / 16;
            }
        }

        double at(int dx, int dz) {
            return interpolate(dx / 16.0, dz / 16.0);
        }

        double interpolate(double u, double v) {
            return (corners[0] + (corners[1] - corners[0]) * u) * (1 - v)
                    + (corners[2] + (corners[3] - corners[2]) * u) * v;
        }
    }

    // Break up a straight band into connected lobes. Never import material from an absent neighbour.
    static double fringe(GradientNoise noise, int x, int z, double share) {
        if (share <= 0) return 0;
        double patch = noise.value((x + 71.5) / 11, (z - 57.5) / 11);
        return share + Math.min(1, share * 6) * .46 * patch;
    }

    static BiomeMargins sample(RandomState state, NoiseGeneratorSettings settings, BiomeSource source,
                               HydroField field, int x0, int z0) {
        var result = new BiomeMargins();
        var islands = IslandBiomes.of(state, settings, source);
        if (islands == null) return result;
        var terrain = field.model().terrain();
        var coast = CoastBiomes.of(state, settings, source, field);
        var world = LandformDensity.boundWorld(state);
        var raw = source.createCachingResolver(state);
        for (int j = -1; j <= 2; j++) for (int i = -1; i <= 2; i++) {
            int x = x0 + 16*i, z = z0 + 16*j;
            double h = terrain.at(x + 2, z + 2);
            int qy = Math.min(312, (int)h + 2) >> 2;
            var b = HydroBiomes.landAbove(raw, x>>2, qy, z>>2, h, world != null && world.seaFree(x+2, z+2), islands, coast);
            if (b.is(Biomes.DESERT)) result.aridity.add(i, j, 1.62);
            else if (b.is(Biomes.SAVANNA) || b.is(Biomes.SAVANNA_PLATEAU) || b.is(Biomes.WINDSWEPT_SAVANNA)
                    || b.is(Biomes.PLAINS) || b.is(Biomes.SUNFLOWER_PLAINS) || b.is(BiomeTags.IS_FOREST))
                result.aridity.add(i, j, -.96);
            if (b.is(BiomeTags.IS_TAIGA)) result.taiga.add(i, j, 1);
            if (b.is(BiomeTags.IS_BADLANDS)) result.badlands.add(i, j, 1);
            switch (DecorClearance.biomeId(b)) {
                case LandBiomeRules.MONSOON_FOREST -> result.monsoon.add(i, j, 1);
                case LandBiomeRules.DRY_WOODLAND -> result.woodland.add(i, j, 1);
            }
        }
        return result;
    }
}
