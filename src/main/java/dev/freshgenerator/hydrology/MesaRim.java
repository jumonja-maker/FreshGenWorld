package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.hydro.BaseTerrain;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.mixin.BadlandsBandAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.RandomState;

import static dev.freshgenerator.core.hydro.HydroClimate.smooth;

/** Remnants of dry grassland over the red beds. The summit itself has already
 * cooled into highland steppe, so look for the surrounding badlands at their
 * own elevations. A shared, chunk-aligned grid keeps this independent of order. */
final class MesaRim {
    private static final int GRID = 48;
    private final int x0, z0;
    private final BiomeMargins.Field beds = new BiomeMargins.Field();
    private final BaseTerrain terrain;
    private final BadlandsBandAccessor bands;

    MesaRim(RandomState state, BiomeSource source, BaseTerrain terrain, int x, int z) {
        this.terrain = terrain;
        bands = (BadlandsBandAccessor) state.materialSystem();
        x0 = Math.floorDiv(x, GRID) * GRID;
        z0 = Math.floorDiv(z, GRID) * GRID;
        var raw = source.createCachingResolver(state);
        for (int j = -1; j <= 2; j++) for (int i = -1; i <= 2; i++) {
            int sx = x0 + i * GRID, sz = z0 + j * GRID;
            int y = Math.min(316, (int) terrain.at(sx + 2, sz + 2) + 2);
            if (raw.getNoiseBiome(sx >> 2, y >> 2, sz >> 2).is(BiomeTags.IS_BADLANDS))
                beds.add(i, j, 1);
        }
    }

    private double share(int x, int z) {
        return beds.interpolate((x - x0) / (double) GRID, (z - z0) / (double) GRID);
    }

    boolean nearBadlands(int x, int z) {
        return share(x, z) > .06;
    }

    int cover(GradientNoise noise, int x, int z, double slope, double hollow) {
        return cover(noise, x, z, slope, hollow, share(x, z));
    }

    // -1 leaves the ordinary steppe profile alone. Soil persists on benches,
    // especially in sheltered hollows. Wind-scoured caps can be entirely bare.
    static int cover(GradientNoise noise, int x, int z, double slope, double hollow, double share) {
        if (share <= .06) return -1;
        double patch = noise.fractal(x + 739., z - 915., 33, 3);
        if (share < .17 + .14 * patch - .07 * smooth(.3, .9, slope)) return -1;
        double cap = noise.value((x - 472.) / 86, (z + 117.) / 86);
        double soil = .46 + .90 * patch + .84 * cap + .16 * hollow - 1.24 * smooth(.15, .85, slope);
        if (slope >= .88 || soil <= 0) return 0;
        return soil > .48 ? 2 : 1;
    }

    boolean paint(ChunkAccess chunk, BlockPos.MutableBlockPos pos, GradientNoise noise,
                  int x, int y, int z, double slope, double hollow, HydroField.Column c, int cover) {
        int cut = 0;
        if (cover == 0 && slope > .65 && c.wetDistance > 8 && Math.abs(y - c.terrain) <= 1) {
            cut = incision(terrain, noise, x, y, z, hollow);
            // Only cut into a continuous mantle with two solid blocks left.
            for (int d = 1; cut > 0 && d <= cut + 1; d++)
                if (!AridHighlandsSoil.replaceable(chunk.getBlockState(pos.set(x, y - d, z)).getBlock())) cut = 0;
        }
        for (int d = 0; d < cut; d++) chunk.setBlockState(pos.set(x, y - d, z), Blocks.AIR.defaultBlockState());
        int top = y - cut;
        int depth = Math.clamp((int) Math.ceil(2 * slope) + 2, 4, 8);
        for (int d = 0; d < depth; d++) {
            pos.set(x, top - d, z);
            var old = chunk.getBlockState(pos);
            if (!AridHighlandsSoil.replaceable(old.getBlock())) break;
            var next = d >= cover ? bands.freshgenerator$band(x, top - d, z)
                    : d == 0 && cover == 2 ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState();
            if (old != next) chunk.setBlockState(pos, next);
        }
        return cut > 0;
    }

    // Smooth a narrow erosion trace along the fall line. Use the immutable
    // relief across chunk borders and keep an outlet below the lowered lip.
    static int incision(BaseTerrain t, GradientNoise noise, int x, int y, int z, double hollow) {
        double dx = t.at(x + 4, z) - t.at(x - 4, z);
        double dz = t.at(x, z + 4) - t.at(x, z - 4);
        double length = Math.hypot(dx, dz);
        if (length < 5) return 0;
        double u = (x + 311.) / 11, v = (z - 647.) / 11;
        double du = dx / length * .35, dv = dz / length * .35;
        double trace = .5 * noise.value(u, v) + .25 * (noise.value(u - du, v - dv) + noise.value(u + du, v + dv));
        double strength = .085 + .055 * hollow - Math.abs(trace);
        if (strength <= 0) return 0;
        double low = Math.min(Math.min(t.at(x - 1, z), t.at(x + 1, z)), Math.min(t.at(x, z - 1), t.at(x, z + 1)));
        return low < y - 2 && strength > .065 ? 2 : low < y - 1 ? 1 : 0;
    }
}
