package dev.freshgenerator.village;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructureStart;

import java.util.function.Predicate;

/** Reconcile the village's own fixtures once the native pieces of this chunk have been stamped.
 * Never raise a support, cut a hole, or touch a neighbour's chunk. */
public final class VillageFixtures {
    private VillageFixtures() { }

    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    static boolean eligible(String path) {
        return path.startsWith("village/") && !path.contains("/zombie/")
                && (path.contains("/houses/") || path.contains("/town_centers/"));
    }

    public static void adjust(StructureStart start, WorldGenLevel level, BoundingBox bounds) {
        if (!(level instanceof WorldGenRegion)) return;
        var at = new BlockPos.MutableBlockPos();
        for (var piece : start.getPieces()) {
            var box = piece.getBoundingBox();
            if (!box.intersects(bounds) || !eligible(VillageExpansion.path(piece))) continue;
            for (int x = Math.max(box.minX(), bounds.minX()); x <= Math.min(box.maxX(), bounds.maxX()); x++)
                for (int z = Math.max(box.minZ(), bounds.minZ()); z <= Math.min(box.maxZ(), bounds.maxZ()); z++)
                    for (int y = Math.max(box.minY(), bounds.minY() + 1); y <= Math.min(box.maxY(), bounds.maxY()); y++) {
                        BlockState state = level.getBlockState(at.set(x, y, z));
                        boolean torch = state.is(Blocks.TORCH);
                        if (!torch && (!(state.getBlock() instanceof DoorBlock)
                                || state.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER)) continue;
                        if (!torch) {
                            var face = state.getValue(DoorBlock.FACING);
                            clearDoorway(start, level, bounds, at.above().relative(face));
                            clearDoorway(start, level, bounds, at.above().relative(face.getOpposite()));
                        }
                        if (state.canSurvive(level, at)) continue;

                        // The street processor can turn a threshold into a 15/16-height path.
                        // Restore the existing soil at that single spot, never fill empty space.
                        BlockPos below = at.below();
                        if (level.getBlockState(below).is(Blocks.DIRT_PATH)) {
                            level.setBlock(below, Blocks.DIRT.defaultBlockState(), FLAGS);
                        } else if (torch) {
                            // Only move a displaced floor torch onto another free, supported
                            // part of its own ledge. Preserve its elevation and block count.
                            BlockPos to = nearest(at, dest -> {
                                if (!bounds.isInside(dest) || !box.isInside(dest)) return false;
                                return level.getBlockState(dest).isAir() && state.canSurvive(level, dest);
                            });
                            if (to != null && level.setBlock(to, state, FLAGS))
                                level.setBlock(at, Blocks.AIR.defaultBlockState(), FLAGS);
                        }
                    }
        }
    }

    /** A short snowy street post can put a lantern at head height in front of a door.
     * Swap the hanging seat for the top of the same fence, with no new post or bracket. */
    private static void clearDoorway(StructureStart start, WorldGenLevel level, BoundingBox bounds, BlockPos pos) {
        if (!bounds.isInside(pos) || !bounds.isInside(pos.above(2))) return;
        BlockState lamp = level.getBlockState(pos);
        if (!lamp.is(Blocks.LANTERN) || !lamp.getValue(BlockStateProperties.HANGING)
                || !lamp.getFluidState().isEmpty() || !level.getBlockState(pos.above()).is(Blocks.SPRUCE_FENCE)) return;
        BlockPos top = pos.above(2);
        BlockState standing = lamp.setValue(BlockStateProperties.HANGING, false);
        if (!level.getBlockState(top).isAir() || !standing.canSurvive(level, top)) return;
        for (var piece : start.getPieces()) {
            if (!piece.getBoundingBox().isInside(pos)
                    || !VillageExpansion.path(piece).contains("/snowy_lamp_post_")) continue;
            if (level.setBlock(top, standing, FLAGS)) level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
            return;
        }
    }

    /** Try the edges of the original seat before its diagonals. */
    static BlockPos nearest(BlockPos seat, Predicate<BlockPos> free) {
        for (int d = 1; d <= 2; d++)
            for (int dx = -1; dx <= 1; dx++)
                for (int dz = -1; dz <= 1; dz++)
                    if (Math.abs(dx) + Math.abs(dz) == d) {
                        BlockPos dest = seat.offset(dx, 0, dz);
                        if (free.test(dest)) return dest;
                    }
        return null;
    }
}
