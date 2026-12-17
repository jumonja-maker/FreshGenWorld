package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.LandBiomeRules;
import dev.freshgenerator.core.hydro.CloudMoisture;
import dev.freshgenerator.core.hydro.HydroField;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;

import static dev.freshgenerator.core.hydro.HydroClimate.smooth;

/** Surface and soil of montane cloud forest. Reads immutable pre-channel relief and water
 * proximity. Replaces only existing solid material in this chunk, before features. */
public final class CloudForestSoil {
    private CloudForestSoil() {}
    public static final ResourceKey<Biome> BIOME = ResourceKey.create(Registries.BIOME, Identifier.parse(LandBiomeRules.CLOUD_FOREST));

    public static void apply(ChunkAccess chunk, RandomState state, NoiseGeneratorSettings settings,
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
        applyPresent(chunk, state, settings);
    }

    public static void apply(ChunkAccess chunk, RandomState state, NoiseGeneratorSettings settings) {
        apply(chunk, state, settings, null);
    }

    private static void applyPresent(ChunkAccess chunk, RandomState state, NoiseGeneratorSettings settings) {
        HydroField field = HydrologyDensity.field(state, settings);
        if (field == null) return;
        int x0 = chunk.getPos().getMinBlockX(), z0 = chunk.getPos().getMinBlockZ();
        MountainRelief relief = new MountainRelief(field.model().terrain(), x0, z0);
        GradientNoise noise = DecorClearance.noiseOf(state.seed());
        var pos = new BlockPos.MutableBlockPos();
        var c = new HydroField.Column();
        for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
            int x = x0 + dx, z = z0 + dz;
            int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, dx, dz);
            if (y < settings.seaLevel() || !chunk.getBiome(x, y, z).is(BIOME)) continue;
            Block surface = chunk.getBlockState(pos.set(x, y, z)).getBlock();
            // Keep existing outcrops bare. Conversely, never turn an established seedbed
            // into a cliff just because the coarser relief grid samples a steep neighbour.
            if (!seedbed(surface)) continue;
            field.column(x, z, c);
            if (c.wetIncludingSea() || c.wetDistance < 2 || Math.abs(y - c.terrain) > 5) continue;
            double seep = c.nearWater >= y - 4 ? 1 - smooth(2, 13, c.wetDistance) : 0;
            Profile p = profile(noise, x, y, z, relief.slope(dx, dz), relief.hollow(dx, dz),
                    relief.moisture(dx, dz), seep);
            for (int depth = 0; depth <= p.depth; depth++) {
                pos.set(x, y - depth, z);
                Block old = chunk.getBlockState(pos).getBlock();
                if (!replaceable(old)) break;
                Block next = p.layer(depth);
                if (old != next) chunk.setBlockState(pos, next.defaultBlockState());
            }
        }
    }

    static boolean seedbed(Block b) {
        return b == Blocks.GRASS_BLOCK || b == Blocks.MOSS_BLOCK || b == Blocks.PODZOL
                || b == Blocks.DIRT || b == Blocks.ROOTED_DIRT;
    }

    static boolean replaceable(Block b) {
        return seedbed(b) || b == Blocks.CLAY || b == Blocks.STONE;
    }

    record Profile(Block top, int humus, int soil, int depth, int clay) {
        Block layer(int d) {
            if (d == 0) return top;
            if (d >= soil) return Blocks.STONE;
            // Reserve rooted dirt for actual tree roots. Sheets of it connect unrelated root networks.
            if (d < humus) return Blocks.COARSE_DIRT;
            if (d >= soil - clay) return Blocks.CLAY;
            return Blocks.DIRT;
        }
    }

    static Profile profile(GradientNoise noise, int x, int y, int z, double slope, double hollow,
                           double moisture, double seep) {
        // Warped, overlapping scales. No discrete contours at a height or a change of slope.
        double drift = noise.value((x + 173.) / 24, (z - 381.) / 24);
        double u = x + 6 * drift, v = z + 5 * noise.value((x - 523.) / 19, (z + 213.) / 19);
        double mat = noise.fractal(u, v, 12.5, 3);
        double litter = noise.fractal(v + 81, u - 347, 9.5, 2);
        double grain = noise.value((u + 51) / 3.8, (v - 28) / 3.8);
        double cloud = CloudMoisture.immersion(y + 9 * drift, moisture);
        double upper = smooth(105, 202, y + 13 * drift);
        double erosion = smooth(.30, 1.2, slope);
        double wet = .16 * cloud + .23 * hollow + .24 * seep - .08 * erosion + .13 * drift;
        double moss = wet + mat + .31 * grain;
        double detritus = litter - .22 * grain + .10 * upper - .07 * hollow;
        double exposed = erosion - .17 * hollow - .31 * mat + .23 * grain;
        Block top;
        if (moss > .11 && moss > detritus) top = Blocks.MOSS_BLOCK;
        else if (detritus > .125) top = Blocks.PODZOL;
        else top = Blocks.GRASS_BLOCK;

        // The organic mat can thicken on a cool ridge even where the mineral soil thins.
        // Clay accumulates near the base of sheltered, moist deposits, away from channels.
        int soil = Math.clamp((int)Math.round(
                4.7 + 1.3 * hollow + 1.8 * drift + seep - 2.55 * exposed), 2, 8);
        int humus = Math.clamp((int)Math.round(1.1 + 1.35 * upper - .5 * hollow
                + 1.6 * detritus + .54 * cloud - 1.3 * erosion), 0, Math.max(0, soil - 1));
        int clay = soil >= 4 && wet + .42 * mat > .25 ? (wet > .46 ? 2 : 1) : 0;
        return new Profile(top, humus, soil, Math.max(5, soil), Math.min(clay, soil - humus));
    }
}
