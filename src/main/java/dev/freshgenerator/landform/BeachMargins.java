package dev.freshgenerator.landform;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.LandBiomeRules;
import dev.freshgenerator.core.hydro.BaseTerrain;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroModel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;

/** Vegetated landward edge of a sandy beach. Read only the terrain model and
 * stored biomes in the loaded 3x3 neighbourhood, never a neighbour's decoration. */
final class BeachMargins {
    private BeachMargins() {}

    private static final int SEA = HydroModel.SEA_WATER;
    private static final int[] STEPS = {1, 2, 3, 4, 8, 12, 15};
    enum Cell { BEACH, PLAINS, WOODLAND, FOREST_EDGE, WINDSWEPT, WATER, OTHER }
    enum Cover { SAND, TURF, COARSE }
    interface Samples { Cell at(int x, int z); }

    private static final class Neighbours implements Samples {
        private final SurfaceDebris.Context context;
        private final Cell[] cells = new Cell[48 * 48];

        Neighbours(SurfaceDebris.Context context) { this.context = context; }

        public Cell at(int x, int z) {
            int i = (z - context.z0 + 16) * 48 + x - context.x0 + 16;
            if (cells[i] == null) cells[i] = sample(x, z);
            return cells[i];
        }

        private Cell sample(int x, int z) {
            int y = (int) Math.ceil(context.model(x, z)) - 1;
            if (y < SEA) return Cell.WATER;
            var biome = context.biome(x, y, z);
            if (biome.is(Biomes.BEACH)) return Cell.BEACH;
            if (biome.is(Biomes.PLAINS)) return Cell.PLAINS;
            if (biome.is(BiomeTags.IS_OCEAN)) return Cell.WATER;
            if (biome.is(Biomes.WINDSWEPT_HILLS)) return Cell.WINDSWEPT;
            if (biome.is(Biomes.FOREST)) return Cell.FOREST_EDGE;
            var key = biome.unwrapKey().orElse(null);
            return key != null && LandBiomeRules.DRY_WOODLAND.equals(key.identifier().toString())
                    ? Cell.WOODLAND : Cell.OTHER;
        }
    }

    static Cover cover(Samples samples, GradientNoise noise, int x, int y, int z) {
        return cover(samples, noise, x, y, z, null);
    }

    static Cover cover(Samples samples, GradientNoise noise, int x, int y, int z, BaseTerrain terrain) {
        int plains = 0, woodland = Integer.MAX_VALUE, edge = Integer.MAX_VALUE, backing = 0;
        int hills = 0;
        boolean open = false, facingWater = false;
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            if (dx == 0 && dz == 0) continue;
            for (int step : STEPS) {
                Cell cell = samples.at(x + dx * step, z + dz * step);
                if (cell == Cell.BEACH) continue;
                if (cell == Cell.PLAINS) plains++;
                if (cell == Cell.WATER) {
                    open = true;
                    if (step <= 8) facingWater = true;
                }
                if (cell == Cell.WOODLAND) woodland = Math.min(woodland, step * step * (dx * dx + dz * dz));
                if ((cell == Cell.FOREST_EDGE || cell == Cell.WINDSWEPT) && step <= 4) {
                    edge = Math.min(edge, step * step * (dx * dx + dz * dz));
                    backing++;
                    if (cell == Cell.WINDSWEPT) hills++;
                }
                break;
            }
        }
        // A narrow remnant of the climate band cut off from the sea by plains.
        // A real beach facing open water must keep its sand even on a headland.
        if (y > SEA && !open && plains >= 6) return buffered(terrain, x, z, Cover.TURF);
        // A flat, dry strand can be level with the sea. Let soil extend into
        // the sand in lobes, with smaller, independently shaped grassy cores.
        // Require land on multiple bearings to avoid growing isolated pixels.
        if (backing >= 2 && edge <= 16 && edge <= woodland) {
            double inland = 2.45 + 5.2 * noise.fractal(x - 183., z + 732., 10, 2) - Math.sqrt(edge);
            // A strip of dry hills can separate this sand from a bay. Clipping
            // the soil to the bay's square buffer leaves right-angled cutouts.
            boolean sheltered = y == SEA && hills >= 3 && edge <= 9 && !facingWater;
            if (inland <= 0 && !(sheltered && hills >= 4)) return Cover.SAND;
            double grass = noise.fractal(x + 318., z - 468., 7, 2);
            Cover soil = inland > 1 && grass > 0.06 ? Cover.TURF : Cover.COARSE;
            if (terrain != null && nearWater(terrain, x, z)) {
                if (!sheltered) return Cover.SAND;
                if (atWaterline(terrain, x, z)) return Cover.SAND;
                return hills >= 6 ? Cover.TURF : soil;
            }
            return inland <= 0 ? Cover.SAND : soil;
        }
        if (y == SEA || woodland > 16) return Cover.SAND;
        double reach = 2.0 + 5.0 * noise.fractal(x + 716., z - 182., 10, 2);
        return reach > 0 && woodland <= reach * reach ? buffered(terrain, x, z, Cover.COARSE) : Cover.SAND;
    }

    private static Cover buffered(BaseTerrain terrain, int x, int z, Cover soil) {
        return terrain != null && nearWater(terrain, x, z) ? Cover.SAND : soil;
    }

    // Always retain a three-block radius around actual sea-level lows,
    // including diagonals between the sampled bearings.
    static boolean atWaterline(BaseTerrain terrain, int x, int z) {
        for (int dz = -3; dz <= 3; dz++) for (int dx = -3; dx <= 3; dx++)
            if (dx * dx + dz * dz <= 9 && terrain.at(x + dx, z + dz) <= SEA) return true;
        return false;
    }

    // The minimum of each bilinear cell clipped to the 8-block buffer lies at
    // a corner. Include the clipped end points as well as native grid nodes.
    static boolean nearWater(BaseTerrain terrain, int x, int z) {
        for (int pz = z - 8; ; pz = Math.min(z + 8, (pz & ~3) + 4)) {
            for (int px = x - 8; ; px = Math.min(x + 8, (px & ~3) + 4)) {
                if (terrain.at(px, pz) <= SEA) return true;
                if (px == x + 8) break;
            }
            if (pz == z + 8) return false;
        }
    }

    static boolean dress(SurfaceDebris.Context c) {
        var chunk = c.level.getChunk(c.x0 >> 4, c.z0 >> 4);
        boolean beach = false;
        for (int i = chunk.getSectionIndex(SEA); i <= chunk.getSectionIndex(SEA + 6); i++)
            if (chunk.getSection(i).getBiomes().maybeHas(b -> b.is(Biomes.BEACH))) { beach = true; break; }
        if (!beach) return false;
        Neighbours samples = null;
        boolean any = false;
        for (int z = c.z0; z < c.z0 + 16; z++) for (int x = c.x0; x < c.x0 + 16; x++) {
            // Sand is deliberately absent from the general debris ground cache.
            if (c.groundAt(x, z) != Integer.MIN_VALUE) continue;
            int y = (int) Math.ceil(c.model(x, z)) - 1;
            if (y < SEA || y > SEA + 6 || !c.get(x, y, z).is(Blocks.SAND)
                    || !c.biome(x, y, z).is(Biomes.BEACH) || c.sandGround(x, z) != y
                    || !c.get(x, y + 1, z).isAir()) continue;
            var under = c.get(x, y - 1, z);
            if (!under.is(Blocks.SAND) && !under.is(Blocks.DIRT)) continue;
            if (samples == null) samples = new Neighbours(c);
            Cover cover = cover(samples, c.patches, x, y, z, c.terrain);
            if (cover == Cover.SAND) continue;
            c.field.column(x, z, c.scanCol);
            if (c.scanCol.kind != HydroField.NONE || c.scanCol.wetDistance <= 8 || c.scanCol.seaFree
                    || c.clearance(x, z) < 1) continue;
            if (under.is(Blocks.SAND)) c.set(x, y - 1, z, Blocks.DIRT.defaultBlockState());
            c.set(x, y, z, (cover == Cover.TURF ? Blocks.GRASS_BLOCK : Blocks.COARSE_DIRT).defaultBlockState());
            any = true;
        }
        return any;
    }
}
