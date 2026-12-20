package dev.freshgenerator.village;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;

/** After the centre protochunk's features, remove ice that arrived before the
 * street. TallIceSpikes handles the opposite order, when an adjacent chunk
 * decorates afterwards. Keep the path and the ice outside its footprint. */
public final class VillagePassages {
    private VillagePassages() { }

    /** A neighbouring decoration can run after the owner has finished. Guard
     * only the walking surface and the approach along the actual door axis. */
    public static boolean reservedForWalking(BlockGetter level, BlockPos pos) {
        if (level.getBlockState(pos.below()).is(Blocks.DIRT_PATH)) return true;
        for (var side : Direction.Plane.HORIZONTAL) {
            var neighbour = pos.relative(side);
            if (level instanceof WorldGenRegion region
                    && !dev.freshgenerator.tree.DynamicTreeWorldgen.canReadTerrain(region, neighbour)) continue;
            var state = level.getBlockState(neighbour);
            if (state.getBlock() instanceof DoorBlock
                    && state.getValue(DoorBlock.FACING).getAxis() == side.getAxis()) return true;
        }
        return false;
    }

    public static void finish(ChunkAccess chunk) {
        var sections = chunk.getSections();
        var pos = new BlockPos.MutableBlockPos();
        int x0 = chunk.getPos().getMinBlockX(), z0 = chunk.getPos().getMinBlockZ();
        for (int i = 0; i < sections.length; i++) {
            var sec = sections[i];
            if (sec.hasOnlyAir() || !sec.maybeHas(s -> s.is(Blocks.DIRT_PATH))) continue;
            if (!sec.maybeHas(s -> s.is(Blocks.PACKED_ICE))
                    && (i + 1 == sections.length || !sections[i+1].maybeHas(s -> s.is(Blocks.PACKED_ICE)))) continue;
            int y0 = chunk.getMinY() + (i << 4);
            for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                if (!sec.getBlockState(x,y,z).is(Blocks.DIRT_PATH)) continue;
                // Two blocks of headroom, including a snow cover on the paving. Take
                // the continuous tip too, to avoid leaving an unsupported ice needle.
                boolean cut = false;
                for (int h = 1; y0+y+h <= chunk.getMaxY(); h++) {
                    var state = chunk.getBlockState(pos.set(x0+x,y0+y+h,z0+z));
                    if (state.is(Blocks.PACKED_ICE)) {
                        chunk.setBlockState(pos, Blocks.AIR.defaultBlockState(), 18);
                        cut = true;
                    } else {
                        if (cut && state.is(Blocks.SNOW)) chunk.setBlockState(pos, Blocks.AIR.defaultBlockState(), 18);
                        if (cut || h >= 2 || !(state.isAir() || state.is(Blocks.SNOW))) break;
                    }
                }
            }
        }
    }
}
