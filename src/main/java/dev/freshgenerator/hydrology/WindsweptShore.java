package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroModel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;

import static dev.freshgenerator.core.hydro.HydroClimate.smooth;

/** Low soil ridges on exposed coastal shelves. Runs before plants and roots.
 * Never cut into the underlying terrain or raise a submerged column. */
final class WindsweptShore {
    private static final int SEA = HydroModel.SEA_WATER;

    private WindsweptShore() {}

    static int rise(GradientNoise noise, int x, int z, double height, double slope) {
        double inland = height - SEA;
        if (inland <= 0 || inland >= 4 || slope >= .18) return 0;
        double weight = smooth(0, .22, inland) * (1 - smooth(2, 4, inland))
                * (1 - smooth(.06, .18, slope));
        double ridge = noise.fractal(x + .47 * z, z * .68 - .36 * x, 24, 2);
        double shoulder = noise.fractal(x - 647., z + 112., 11, 2);
        return (int) Math.clamp(Math.round(weight * (.72 + 2.8 * ridge + .65 * shoulder)), 0, 2);
    }

    static void apply(ChunkAccess chunk, RandomState state, NoiseGeneratorSettings settings) {
        var field = HydrologyDensity.field(state, settings);
        if (field == null) return;
        int x0 = chunk.getPos().getMinBlockX(), z0 = chunk.getPos().getMinBlockZ();
        var pos = new BlockPos.MutableBlockPos();
        var col = new HydroField.Column();
        var terrain = field.model().terrain();
        var noise = DecorClearance.noiseOf(state.seed());
        MountainRelief relief = null;
        for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
            int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, dx, dz);
            if (y < SEA || y >= SEA + 4) continue;
            int x = x0 + dx, z = z0 + dz;
            if (!chunk.getBiome(x, y, z).is(Biomes.WINDSWEPT_HILLS)) continue;
            var surface = chunk.getBlockState(pos.set(x, y, z));
            boolean wet = surface.is(Blocks.WATER) && surface.getFluidState().isSource() && y == SEA;
            if (wet) y--;
            Block old = chunk.getBlockState(pos.set(x, y, z)).getBlock();
            if (old != Blocks.STONE && old != Blocks.GRASS_BLOCK && old != Blocks.DIRT) continue;
            field.column(x, z, col);
            if (col.kind != HydroField.NONE || col.seaFree || col.wetDistance <= 8
                    || col.playa != HydroModel.NO_WATER || col.hold != HydroModel.NO_WATER
                    || Math.ceil(col.terrain) - 1 != y || !terrain.inputs().coastalBank(x, z)
                    || terrain.inputs().riftShore(x, z)) continue;
            if (relief == null) relief = new MountainRelief(terrain, x0, z0);
            double slope = relief.slope(dx, dz);
            if (slope >= .18) continue;
            double patch = noise.fractal(x - 431., z + 89., 14, 2);
            if (wet) {
                if (old == Blocks.STONE && patch < .24)
                    chunk.setBlockState(pos.set(x, y, z), (patch < -.16 ? Blocks.CLAY : Blocks.DIRT).defaultBlockState());
                continue;
            }
            int rise = rise(noise, x, z, col.terrain, slope);
            // No double step at a cut bank, even on a chunk border.
            if (rise == 2 && (terrain.at(x - 2, z) <= y || terrain.at(x + 2, z) <= y
                    || terrain.at(x, z - 2) <= y || terrain.at(x, z + 2) <= y)) rise--;
            if (rise == 0 && old == Blocks.GRASS_BLOCK) continue;
            Block cover = patch < -.12 ? Blocks.COARSE_DIRT : Blocks.GRASS_BLOCK;
            if (old == Blocks.STONE && rise == 0 && patch > .12) continue;
            if (rise > 0 && old == Blocks.GRASS_BLOCK)
                chunk.setBlockState(pos.set(x, y, z), Blocks.DIRT.defaultBlockState());
            for (int i = 1; i < rise; i++) chunk.setBlockState(pos.set(x, y + i, z), Blocks.DIRT.defaultBlockState());
            chunk.setBlockState(pos.set(x, y + rise, z), cover.defaultBlockState());
        }
    }
}
