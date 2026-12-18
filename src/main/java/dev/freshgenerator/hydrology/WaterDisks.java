package dev.freshgenerator.hydrology;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;

/** Sand, gravel and clay disks of the current world stay on the bed of the water they were placed in. The native
 * disks (radius 2-6) are sized for the vanilla rivers, 7+ blocks wide: in a creek 2-4 wide they spread over the
 * banks as round patches of sand and gravel on grass (player report 23.11). A disk placed under water here changes
 * only the columns that hold water and the columns right beside them - a sand or gravel bar along the stream, not a
 * circle. Disks not placed under water (grass on mud) and other worlds keep the native rule. */
public final class WaterDisks {
    private static final int[] DX = {0, 1, -1, 0, 0}, DZ = {0, 0, 0, 1, -1};
    private WaterDisks() { }

    /** Whether a disk may change the column (x, z) between bottom (exclusive) and top. */
    public static boolean allowed(WorldGenLevel level, ChunkGenerator generator, BlockPos origin, int x, int z, int top, int bottom) {
        if (!(generator instanceof NoiseBasedChunkGenerator noise)) return true;
        if (!level.getFluidState(origin).is(FluidTags.WATER)) return true;
        RandomState state = level.getLevel().getChunkSource().randomState();
        var field = HydrologyDensity.field(state, noise.generatorSettings().value());
        if (field == null) return true;
        var c = new dev.freshgenerator.core.hydro.HydroField.Column();
        field.column(origin.getX(), origin.getZ(), c);
        boolean coastalShallow = c.kind == dev.freshgenerator.core.hydro.HydroField.NONE && top >= 58;
        if (coastalShallow) {
            // Break up circular vanilla clay/gravel/sand polka-dot disks across 1-3 block coastal flats
            // and keep coastal sediment strictly inside wetted columns (never creeping onto dry Y62 turf).
            var patchNoise = DecorClearance.noiseOf(state.seed());
            double patch = patchNoise.fractal(x + 217.0, z - 419.0, 14.0, 2);
            double edge = patchNoise.value((x - 91.0) / 4.5, (z + 163.0) / 4.5);
            if (patch + 0.35 * edge < 0.28) return false;
            BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
            for (int y = bottom + 1; y <= top + 1; y++) {
                p.set(x, y, z);
                if (level.getFluidState(p).is(FluidTags.WATER) || level.getBlockState(p).is(net.minecraft.world.level.block.Blocks.ICE)) return true;
            }
            return false;
        }
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int d = 0; d < DX.length; d++) {
            // Native disks against both banks of a narrow torrent form two parallel sand
            // parapets. Leave the wetted bed eligible but keep sediment off its high banks.
            if (d == 1) {
                if (c.kind == dev.freshgenerator.core.hydro.HydroField.POOL
                        || c.kind == dev.freshgenerator.core.hydro.HydroField.RIVER && c.width < 6) return false;
            }
            for (int y = bottom + 1; y <= top + 1; y++) {
                p.set(x + DX[d], y, z + DZ[d]);
                // Ice is the water a neighbour decorated before froze (its top layer): the disk keeps the same shape whichever
                // chunk is decorated first (code review 01.12).
                if (level.getFluidState(p).is(FluidTags.WATER) || level.getBlockState(p).is(net.minecraft.world.level.block.Blocks.ICE)) return true;
            }
        }
        return false;
    }

    /** Clears soft plants left stranded on sand/gravel/clay when a disk spills across a chunk border after vegetation. */
    public static void clearUnsurvivingAbove(WorldGenLevel level, int x, int z, int top, int bottom) {
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        int maxY = Math.min(level.getMaxY() - 1, top + 1);
        int minY = Math.max(level.getMinY() + 1, bottom + 1);
        for (int y = maxY; y >= minY; y--) {
            p.set(x, y, z);
            var s = level.getBlockState(p);
            if (s.isAir() || !s.getFluidState().isEmpty() || s.isSolid()) continue;
            if (!s.canSurvive(level, p)) {
                if (s.getBlock() instanceof net.minecraft.world.level.block.DoublePlantBlock
                        && s.getValue(net.minecraft.world.level.block.DoublePlantBlock.HALF)
                        == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER) {
                    var upPos = p.above();
                    if (level.getBlockState(upPos).is(s.getBlock())) {
                        level.setBlock(upPos, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 2);
                    }
                }
                level.setBlock(p, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 2);
            }
        }
    }
}
