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
        var edges = BiomeMargins.sample(state, settings, source, field, x0, z0);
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
            double edge = edges.aridity.at(dx, dz);
            double w = terrain.at(x - 6, z), e = terrain.at(x + 6, z);
            double n = terrain.at(x, z - 6), s = terrain.at(x, z + 6);
            double slope = Math.hypot(e - w, n - s) / 12;
            double hollow = (w + e + n + s) * .25 - c.base;
            double bank = c.nearWater >= y - 4 ? 1 - smooth(2, 18, c.wetDistance) : 0;
            Profile profile = profile(noise, state.seed(), x, z, dry + edge, slope, hollow, bank, c.kind == HydroField.DRY);
            if (bank < .2 && c.kind != HydroField.DRY && slope < .5)
                profile = redApron(profile, BiomeMargins.fringe(noise, x, z, edges.badlands.at(dx, dz)));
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

    // Rust-coloured fines feather out before the actual mesa. Retain the local
    // sediment thickness, carbonate horizon and rock, including under the sand.
    static Profile redApron(Profile p, double edge) {
        if (edge < .16 || p.top == Blocks.STONE || p.top == Blocks.ANDESITE || p.top == Blocks.GRAVEL
                || p.top == Blocks.RED_SAND || p.top == Blocks.TERRACOTTA) return p;
        if (p.top == Blocks.GRASS_BLOCK && edge < .36) return p;
        Block top = edge > .43 && p.top == Blocks.SAND ? Blocks.RED_SAND
                : edge > .28 ? Blocks.TERRACOTTA : Blocks.PACKED_MUD;
        return new Profile(top, p.cover, p.carbonate, p.depth, p.red);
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
