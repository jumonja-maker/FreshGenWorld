package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.LandBiomeRules;
import dev.freshgenerator.core.hydro.BaseTerrain;
import dev.freshgenerator.core.hydro.HydroField;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Biomes;
import dev.freshgenerator.landform.IslandBiomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;

import static dev.freshgenerator.core.hydro.HydroClimate.smooth;

/** Soil catena of the semi-desert. The drainage field and pre-incision terrain are immutable inputs.
 * Only the contiguous ground under the open sky is replaced, before features and structures. */
public final class SemiDesertSoil {
    private SemiDesertSoil() {}
    public static final ResourceKey<Biome> BIOME = ResourceKey.create(Registries.BIOME, Identifier.parse(LandBiomeRules.SEMI_DESERT));

    public static void apply(ChunkAccess chunk, RandomState state, NoiseGeneratorSettings settings, BiomeSource source,
                             java.util.Set<net.minecraft.core.Holder<Biome>> possibleBiomes) {
        if (possibleBiomes != null) {
            boolean present = false;
            for (var b : possibleBiomes) if (b.is(BIOME)) { present = true; break; }
            if (!present) return;
        } else {
            boolean present = false;
            for (var section : chunk.getSections()) {
                if (section.getBiomes().maybeHas(b -> b.is(BIOME))) { present = true; break; }
            }
            if (!present) return;
        }
        applyPresent(chunk, state, settings, source);
    }

    public static void apply(ChunkAccess chunk, RandomState state, NoiseGeneratorSettings settings, BiomeSource source) {
        apply(chunk, state, settings, source, null);
    }

    private static void applyPresent(ChunkAccess chunk, RandomState state, NoiseGeneratorSettings settings, BiomeSource source) {
        HydroField field = HydrologyDensity.field(state, settings);
        if (field == null) return;
        var terrain = field.model().terrain();
        int x0 = chunk.getPos().getMinBlockX(), z0 = chunk.getPos().getMinBlockZ();
        // Adjacent chunks share the same two endpoint samples on each common edge.
        double nw = aridity(terrain, x0, z0), ne = aridity(terrain, x0 + 16, z0);
        double sw = aridity(terrain, x0, z0 + 16), se = aridity(terrain, x0 + 16, z0 + 16);
        var edges = margins(state, settings, source, field, x0, z0);
        var noise = DecorClearance.noiseOf(state.seed());
        var pos = new BlockPos.MutableBlockPos();
        var c = new HydroField.Column();
        for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
            int x = x0 + dx, z = z0 + dz;
            int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, dx, dz);
            if (y < settings.seaLevel() || !chunk.getBiome(x, y, z).is(BIOME)) continue;
            if (!soil(chunk.getBlockState(pos.set(x, y, z)).getBlock())) continue;
            field.column(x, z, c);
            if (c.wetIncludingSea() || c.wetDistance < 2 || Math.abs(y - c.terrain) > 5) continue;
            double u = dx / 16.0, v = dz / 16.0;
            double dry = (nw + (ne - nw) * u) * (1 - v) + (sw + (se - sw) * u) * v;
            double edge = (edges[0] + (edges[1] - edges[0]) * u) * (1 - v)
                    + (edges[2] + (edges[3] - edges[2]) * u) * v;
            double w = terrain.at(x - 6, z), e = terrain.at(x + 6, z);
            double n = terrain.at(x, z - 6), s = terrain.at(x, z + 6);
            double slope = Math.hypot(e - w, n - s) / 12;
            double hollow = (w + e + n + s) * .25 - c.base;
            double bank = c.nearWater >= y - 4 ? 1 - smooth(2, 18, c.wetDistance) : 0;
            Profile profile = profile(noise, state.seed(), x, z, dry + edge, slope, hollow, bank, c.kind == HydroField.DRY);
            for (int depth = 0; depth <= profile.depth; depth++) {
                pos.set(x, y - depth, z);
                Block old = chunk.getBlockState(pos).getBlock();
                if (!soil(old)) break;
                Block next = profile.layer(depth);
                // No gravity blocks on a cave roof, even if the original surface rule chose sand.
                if (loose(next)) {
                    var under = chunk.getBlockState(pos.below());
                    if (!under.isSolidRender() || !under.getFluidState().isEmpty()) next = profile.rock();
                }
                if (next != old) chunk.setBlockState(pos, next.defaultBlockState());
            }
        }
    }

    // Sparse lattice of the same climate/land rules as the forest. No request for a neighbouring chunk.
    // Convolve with a tent at shared nodes, then interpolate inside each chunk.
    private static double[] margins(RandomState state, NoiseGeneratorSettings settings, BiomeSource source,
                                    HydroField field, int x0, int z0) {
        var terrain = field.model().terrain();
        var coast = CoastBiomes.of(state, settings, source, field);
        var world = dev.freshgenerator.landform.LandformDensity.boundWorld(state);
        double[] result = new double[4];
        var islands = IslandBiomes.of(state, settings, source);
        if (islands == null) return result;
        var raw = source.createCachingResolver(state);
        for (int j = -1; j <= 2; j++) for (int i = -1; i <= 2; i++) {
            int x = x0 + 16*i, z = z0 + 16*j;
            double h = terrain.at(x + 2, z + 2);
            int qy = Math.min(312, (int)h + 2) >> 2;
            var b = HydroBiomes.landAbove(raw, x>>2, qy, z>>2, h, world != null && world.seaFree(x+2, z+2), islands, coast);
            double influence;
            if (b.is(Biomes.DESERT)) influence = 1.62;
            else if (b.is(Biomes.SAVANNA) || b.is(Biomes.SAVANNA_PLATEAU) || b.is(Biomes.WINDSWEPT_SAVANNA)
                    || b.is(Biomes.PLAINS) || b.is(Biomes.SUNFLOWER_PLAINS)
                    || b.is(net.minecraft.tags.BiomeTags.IS_FOREST)) influence = -.96;
            else continue;
            for (int a = 0; a < 4; a++) {
                int weight = (2 - Math.abs(i - (a & 1))) * (2 - Math.abs(j - (a >> 1)));
                result[a] += weight * influence / 16;
            }
        }
        return result;
    }

    private static double aridity(BaseTerrain terrain, int x, int z) {
        var site = terrain.inputs();
        return .67 * smooth(.445, .565, site.temperature(x,z)) + .33 * (1 - smooth(-.22, .04, site.moisture(x,z)));
    }

    static boolean soil(Block b) {
        return b == Blocks.COARSE_DIRT || b == Blocks.DIRT || b == Blocks.GRASS_BLOCK || loose(b)
                || b == Blocks.STONE || b == Blocks.CALCITE || b == Blocks.SANDSTONE || b == Blocks.RED_SANDSTONE;
    }

    private static boolean loose(Block b) {
        return b == Blocks.SAND || b == Blocks.RED_SAND || b == Blocks.GRAVEL;
    }

    record Profile(Block top, int cover, int carbonate, int depth, boolean red) {
        Block rock() {
            if (top == Blocks.STONE) return Blocks.STONE;
            return red ? Blocks.RED_SANDSTONE : Blocks.SANDSTONE;
        }
        Block layer(int d) {
            if (d == 0) return top;
            if (d < cover) {
                if (top == Blocks.GRASS_BLOCK) return Blocks.DIRT;
                if (top == Blocks.GRAVEL) return Blocks.ANDESITE;
                if (top == Blocks.PACKED_MUD) return Blocks.COARSE_DIRT;
                return top;
            }
            if (d < cover + carbonate) return Blocks.CALCITE;
            return rock();
        }
    }

    static Profile profile(GradientNoise noise, long seed, int x, int z, double dry, double slope,
                           double hollow, double bank, boolean wash) {
        // Sand provenance varies at regional scale. Local runoff and relief decide where it can accumulate.
        double source = noise.value((x + 123.0) / 240, (z - 731.0) / 240);
        double drift = noise.fractal(x + 703.0, z - 91.0, 49, 3);
        double cover = noise.fractal(x - 255.0, z + 491.0, 32, 3);
        double grit = noise.value(x / 5.5, z / 5.5) + .25 * (GradientNoise.unit(seed, x, z) - .5);
        double scour = smooth(.21, .90, slope);
        double basin = Math.clamp(hollow, -1.0, 1.0);
        double water = .26 * basin + .58 * bank + (wash ? .28 : 0);
        double turf = .27 - .40 * dry + cover + .32 * grit + water - .26 * scour;
        double sand = .45 * dry + .74 * drift + .24 * grit - .28 * scour - .44 * water;
        boolean red = source + .09 * grit > .35 && dry < 1.03;
        Block surface;
        if (slope > .91 + .20 * grit + .24 * cover) surface = Blocks.STONE;
        else if (wash && drift + .32 * grit > .08) surface = Blocks.GRAVEL;
        else if (scour + .25 * basin + .58 * grit + .66 * drift - .37 * cover > .79)
            surface = drift > .15 ? Blocks.GRAVEL : grit < .08 ? Blocks.ANDESITE : Blocks.TERRACOTTA;
        else if (turf > .13) surface = Blocks.GRASS_BLOCK;
        else if (sand > .615 && !wash) surface = red ? Blocks.RED_SAND : Blocks.SAND;
        else if (sand > .49 + .16 * cover && !wash) surface = red ? Blocks.TERRACOTTA : Blocks.PACKED_MUD;
        else surface = Blocks.COARSE_DIRT;

        double bed = noise.value(x / 29.0, z / 29.0);
        // Regionally continuous sediment base. Small-scale surface grit must not produce
        // vertical plugs through the whole sandstone layer.
        int depth = Math.clamp((int)Math.round(5.7 + 1.6 * basin + 4.2 * bed - 3.6 * scour), 3, 9);
        int skin = Math.clamp((int)Math.round(2.0 + basin + 1.6 * drift - scour), 1, depth - 1);
        boolean rocky = surface == Blocks.GRAVEL || surface == Blocks.STONE || surface == Blocks.ANDESITE;
        int lime = rocky || bank > .4 || wash || bed < -.10 ? 0 : bed > .24 ? 2 : 1;
        boolean ironRich = surface == Blocks.RED_SAND || (surface != Blocks.SAND && source > .35);
        return new Profile(surface, skin, Math.min(lime, depth - skin), depth, ironRich);
    }
}
