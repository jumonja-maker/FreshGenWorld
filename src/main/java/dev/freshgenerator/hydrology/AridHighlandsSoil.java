package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.LandBiomeRules;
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

/** Surface and soil of the dry mountain steppe. Reads immutable pre-channel relief and water
 * proximity. Replaces only existing solid material in this chunk, before features. */
public final class AridHighlandsSoil {
    private AridHighlandsSoil() {}
    static final ResourceKey<Biome> BIOME = ResourceKey.create(Registries.BIOME, Identifier.parse(LandBiomeRules.ARID_HIGHLANDS));

    public static void apply(ChunkAccess chunk, RandomState state, NoiseGeneratorSettings settings,
                             java.util.Set<net.minecraft.core.Holder<Biome>> possibleBiomes) {
        apply(chunk, state, settings, null, possibleBiomes);
    }

    public static void apply(ChunkAccess chunk, RandomState state, NoiseGeneratorSettings settings,
                             BiomeSource source, java.util.Set<net.minecraft.core.Holder<Biome>> possibleBiomes) {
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

    public static void apply(ChunkAccess chunk, RandomState state, NoiseGeneratorSettings settings) {
        apply(chunk, state, settings, null);
    }

    private static void applyPresent(ChunkAccess chunk, RandomState state, NoiseGeneratorSettings settings, BiomeSource source) {
        HydroField field = HydrologyDensity.field(state, settings);
        if (field == null) return;
        int x0 = chunk.getPos().getMinBlockX(), z0 = chunk.getPos().getMinBlockZ();
        MountainRelief relief = new MountainRelief(field.model().terrain(), x0, z0);
        GradientNoise noise = DecorClearance.noiseOf(state.seed());
        var pos = new BlockPos.MutableBlockPos();
        var c = new HydroField.Column();
        MesaRim rim = null;
        int ceiling = chunk.getHighestSectionPosition() + 15;
        boolean refreshHeights = false;
        for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
            int x = x0 + dx, z = z0 + dz;
            int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, dx, dz);
            // During fillChunk some protochunks still report minY-1 even though
            // their sections contain the whole cliff. Read the actual sky-facing
            // block only for the mesa pass. Leave unrelated profiles unchanged.
            boolean missingHeight = y < chunk.getMinY();
            if (missingHeight && source != null) {
                if (rim == null) rim = new MesaRim(state, source, field.model().terrain(), x0, z0);
                if (!rim.nearBadlands(x, z)) continue;
                y = ceiling;
                while (y >= settings.seaLevel() && chunk.getBlockState(pos.set(x, y, z)).isAir()) y--;
            }
            if (y < settings.seaLevel() || !chunk.getBiome(x, y, z).is(BIOME)) continue;
            if (!replaceable(chunk.getBlockState(pos.set(x, y, z)).getBlock())) continue;
            field.column(x, z, c);
            if (c.wetIncludingSea() || c.wetDistance < 2 || Math.abs(y - c.terrain) > 5) continue;
            double bank = c.nearWater >= y - 4 ? 1 - smooth(2, 15, c.wetDistance) : 0;
            double sl = relief.slope(dx, dz);
            double hollow = relief.hollow(dx, dz);
            if (source != null && c.kind == HydroField.NONE && !c.seaFree && bank == 0) {
                if (rim == null) rim = new MesaRim(state, source, field.model().terrain(), x0, z0);
                int cover = rim.cover(noise, x, z, sl, hollow);
                if (cover >= 0) {
                    boolean cut = rim.paint(chunk, pos, noise, x, y, z, sl, hollow, c, cover);
                    refreshHeights |= cut && !missingHeight;
                    continue;
                }
            }
            if (missingHeight) continue;
            Profile p = profile(noise, x, y, z, sl, hollow,
                    relief.dry(dx, dz), bank);
            // Keep StrataRule horizontal cliff bands intact on steep bare rock faces.
            if (sl >= .75 && p.soil == 0) continue;
            for (int depth = 0; depth <= p.depth; depth++) {
                pos.set(x, y - depth, z);
                Block old = chunk.getBlockState(pos).getBlock();
                if (!replaceable(old)) break;
                if (sl >= .75 && depth >= p.soil && (old == Blocks.STONE || old == Blocks.ANDESITE)) break;
                Block next = p.layer(depth);
                if (next == Blocks.GRAVEL) {
                    var support = chunk.getBlockState(pos.below());
                    if (!support.isSolidRender() || !support.getFluidState().isEmpty()) next = p.rock;
                }
                if (old != next) chunk.setBlockState(pos, next.defaultBlockState());
            }
        }
        // Empty maps will be populated by the terrain task after this pass.
        if (refreshHeights) Heightmap.primeHeightmaps(chunk, java.util.EnumSet.of(
                Heightmap.Types.WORLD_SURFACE_WG, Heightmap.Types.OCEAN_FLOOR_WG));
    }

    static boolean replaceable(Block b) {
        return b == Blocks.STONE || b == Blocks.ANDESITE || b == Blocks.COARSE_DIRT
                || b == Blocks.GRASS_BLOCK || b == Blocks.DIRT || b == Blocks.GRAVEL;
    }

    record Profile(Block top, Block rock, int soil, int depth) {
        Block layer(int d) {
            if (d == 0) return top;
            if (d < soil) return top == Blocks.GRASS_BLOCK && d == 1 ? Blocks.DIRT : Blocks.COARSE_DIRT;
            return rock;
        }
    }

    static Profile profile(GradientNoise noise, int x, int y, int z, double slope, double hollow,
                           double dry, double bank) {
        double deposit = noise.fractal(x + 739., z - 915., 33, 3);
        double grit = noise.value((x - 203.) / 5.5, (z + 478.) / 5.5);
        double upland = smooth(158, 238, y + 14 * deposit);
        double erosion = smooth(.20, .95, slope);
        // Keep the lithology continuous across both bare and turf-covered slopes.
        double bed = noise.value((x + 328.) / 55, (z - 622.) / 55);
        Block rock = bed < -.29 ? Blocks.TUFF : bed > .06 ? Blocks.ANDESITE : Blocks.STONE;
        double exposure = erosion + .22 * upland - .23 * hollow - .38 * deposit + .23 * grit - .30 * bank;
        double moisture = .16 - .30 * dry + .34 * hollow + .64 * bank - .38 * erosion
                + deposit + .36 * grit;
        Block top;
        if (slope >= 1.12 || exposure > .88) top = rock;
        else if (exposure > .54 || (slope > .22 && hollow > .45 && grit < -.12 && bank < .3))
            top = Blocks.GRAVEL;
        else top = moisture > 0 ? Blocks.GRASS_BLOCK : Blocks.COARSE_DIRT;

        int depth = Math.clamp((int)Math.round(5.2 + 1.7 * hollow + 2.3 * deposit - 2.8 * erosion), 2, 8);
        int soil = top == rock ? 0 : top == Blocks.GRAVEL ? 1 :
                Math.clamp((int)Math.round(2.3 + hollow + deposit + bank - erosion), 1, depth - 1);
        return new Profile(top, rock, soil, depth);
    }
}
