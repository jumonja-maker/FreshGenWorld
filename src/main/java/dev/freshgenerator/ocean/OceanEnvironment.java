package dev.freshgenerator.ocean;

import dev.freshgenerator.core.EcotoneModel;
import dev.freshgenerator.core.OceanEcology;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;

/** 0.9.1: per-decoration-pass ocean community filter for the FreshGenerator world only.
 * Reads the generated floor height and substrate of the target column; never writes. */
public final class OceanEnvironment {
    private final WorldGenLevel level;
    private final long seed;
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private String lastFeature;
    private OceanEcology.Community lastCommunity;
    private OceanEnvironment(WorldGenLevel level, long seed) { this.level = level; this.seed = seed; }

    public static OceanEnvironment create(WorldGenLevel level, ChunkGenerator generator) {
        if (!(generator instanceof NoiseBasedChunkGenerator noise)) return null;
        String id = noise.generatorSettings().unwrapKey().map(k -> k.identifier().toString()).orElse("");
        if (!id.equals("freshgenerator:highlands_v2")) return null;
        return new OceanEnvironment(level, level.getSeed());
    }
    public static boolean hint(String configuredFeature) { return OceanEcology.community(configuredFeature) != OceanEcology.Community.NONE; }

    private static boolean isWaterFluid(net.minecraft.world.level.material.FluidState fs) {
        if (fs.isEmpty()) return false;
        var t = fs.getType();
        return t == net.minecraft.world.level.material.Fluids.WATER
                || t == net.minecraft.world.level.material.Fluids.FLOWING_WATER
                || fs.is(FluidTags.WATER);
    }

    public boolean retain(String configuredFeature, BlockPos at) {
        OceanEcology.Community community;
        if (configuredFeature == lastFeature) community = lastCommunity;
        else { lastFeature = configuredFeature; community = lastCommunity = OceanEcology.community(configuredFeature); }
        if (community == OceanEcology.Community.NONE) return true;
        int x = at.getX(), z = at.getZ();
        // Audit R8 D-03: judge the candidate where it is placed. The native placement already put it
        // on the current floor (OCEAN_FLOOR heightmap for seagrass, kelp and pickles); the worldgen
        // heightmap is not updated after the terrain stage, so a structure or reef on the floor
        // made it read 0 water, and 0 used to pass the filter unchecked.
        int top = at.getY();
        // The real water column above the floor, wherever its surface is (0.9.1 audit E1:
        // depth from the sea level misjudged rivers, lakes and swamps above or below it). The scan stops where the light
        // of the community is gone (code audit 01.12, 06 2.9: on the abyssal floor every candidate read 64 blocks of
        // water in the sequential decoration stage, for a suitability of 0 from 18-34 blocks down).
        int zero = (int) Math.ceil(zero(community));
        int depth = 0;
        var chunk = level instanceof net.minecraft.server.level.WorldGenRegion ? level.getChunk(x >> 4, z >> 4) : null;
        if (chunk != null) {
            int minY = chunk.getMinY(), maxY = minY + chunk.getHeight();
            int lx = x & 15, lz = z & 15;
            var sections = chunk.getSections();
            while (depth < zero) {
                int y = top + depth;
                if (y < minY || y >= maxY) break;
                if (!isWaterFluid(sections[(y - minY) >> 4].getBlockState(lx, y & 15, lz).getFluidState())) break;
                depth++;
            }
            if (depth <= 0 || depth >= zero) return false;
            int fy = top - 1;
            BlockState floor = fy >= minY && fy < maxY ? sections[(fy - minY) >> 4].getBlockState(lx, fy & 15, lz) : Blocks.AIR.defaultBlockState();
            var ground = ground(floor);
            double patch = EcotoneModel.noise(seed ^ 0x6B3E1F5AL, x / 56.0, z / 56.0);
            double keep = OceanEcology.suitability(community, depth, ground, patch);
            return OceanEcology.roll(seed, x, z, community.ordinal() + 17) < keep;
        }
        cursor.set(x, top, z);
        while (depth < zero && isWaterFluid(level.getFluidState(cursor))) { depth++; cursor.move(0, 1, 0); }
        // No water at the candidate: a sea plant cannot grow there (the native feature would fail too).
        if (depth <= 0) return false;
        // As deep as the light limit or deeper: no community (suitability 0), as before.
        if (depth >= zero) return false;
        var ground = ground(level.getBlockState(cursor.set(x, top - 1, z)));
        double patch = EcotoneModel.noise(seed ^ 0x6B3E1F5AL, x / 56.0, z / 56.0);
        double keep = OceanEcology.suitability(community, depth, ground, patch);
        return OceanEcology.roll(seed, x, z, community.ordinal() + 17) < keep;
    }
    /** Water depth where a community is gone (OceanEcology: suitability 0 from here down). */
    static double zero(OceanEcology.Community community) {
        // Comparisons, not an enum switch: a switch adds a synthetic switch-map class to the JAR.
        if (community == OceanEcology.Community.SEAGRASS) return OceanEcology.SEAGRASS_ZERO;
        if (community == OceanEcology.Community.KELP) return OceanEcology.KELP_ZERO;
        if (community == OceanEcology.Community.REEF) return OceanEcology.REEF_ZERO;
        return 64;
    }
    private static OceanEcology.Ground ground(BlockState s) {
        if (s.is(Blocks.SAND) || s.is(Blocks.GRAVEL) || s.is(Blocks.RED_SAND)) return OceanEcology.Ground.SEDIMENT;
        if (s.is(Blocks.CLAY) || s.is(Blocks.MUD)) return OceanEcology.Ground.FINE;
        if (s.is(BlockTags.BASE_STONE_OVERWORLD) || s.is(Blocks.SMOOTH_BASALT)) return OceanEcology.Ground.ROCK;
        return OceanEcology.Ground.OTHER;
    }
}
