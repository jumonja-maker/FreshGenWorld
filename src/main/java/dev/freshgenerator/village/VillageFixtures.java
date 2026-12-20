package dev.freshgenerator.village;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.Heightmap;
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
        boolean[] cleanedSurface = new boolean[256];
        for (var piece : start.getPieces()) {
            var box = piece.getBoundingBox();
            if (!box.intersects(bounds)) continue;
            String path = VillageExpansion.path(piece);
            boolean houseOrCenter = eligible(path);
            int x0 = Math.max(box.minX(), bounds.minX()), x1 = Math.min(box.maxX(), bounds.maxX());
            int z0 = Math.max(box.minZ(), bounds.minZ()), z1 = Math.min(box.maxZ(), bounds.maxZ());
            int y0 = Math.max(box.minY(), bounds.minY() + 1), y1 = Math.min(box.maxY(), bounds.maxY());
            for (int x = x0; x <= x1; x++)
                for (int z = z0; z <= z1; z++) {
                    // Terrain-matching street pieces can project dirt_path / cobble outside box.minY..maxY,
                    // stranding short/tall grass placed earlier by an already-decorated neighbouring chunk.
                    int col = ((z - bounds.minZ()) << 4) | (x - bounds.minX());
                    if (col >= 0 && col < 256 && !cleanedSurface[col]) {
                        cleanedSurface[col] = true;
                        cleanSurfaceColumn(level, bounds, at, x, z);
                    }
                    for (int y = y0; y <= y1; y++) {
                        BlockState state = level.getBlockState(at.set(x, y, z));
                        // Overlapping street processors + house foundations can bury dirt_path under stone/walls
                        // or leave grass/flowers sitting on top of dirt_path without a neighbor update.
                        if (state.is(Blocks.DIRT_PATH)) {
                            reconcilePath(level, bounds, at, state);
                            continue;
                        }
                        if (!houseOrCenter) continue;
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
        clearDoorways(start, level, bounds);
    }

    private static void cleanSurfaceColumn(WorldGenLevel level, BoundingBox bounds,
                                           BlockPos.MutableBlockPos at, int x, int z) {
        int top = Math.min(bounds.maxY(), level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z) - 1);
        int floor = Math.max(bounds.minY() + 1, top - 24);
        for (int y = top; y >= floor; y--) {
            BlockState s = level.getBlockState(at.set(x, y, z));
            if (s.isAir() || s.is(BlockTags.LEAVES) || s.is(BlockTags.LOGS) || s.is(Blocks.SNOW)) continue;
            if (s.getFluidState().isEmpty() && s.getCollisionShape(level, at).isEmpty()) continue;
            if (s.is(Blocks.DIRT_PATH)) {
                reconcilePath(level, bounds, at, s);
            } else if (s.is(Blocks.COBBLESTONE) || s.is(Blocks.MOSSY_COBBLESTONE)
                    || s.is(Blocks.SMOOTH_SANDSTONE) || s.is(Blocks.SANDSTONE)) {
                clearUnsurvivableFloraAbove(level, bounds, x, y, z);
            }
            return;
        }
    }

    static void reconcilePath(WorldGenLevel level, BoundingBox bounds, BlockPos at, BlockState path) {
        if (path.canSurvive(level, at)) {
            clearUnsurvivableFloraAbove(level, bounds, at.getX(), at.getY(), at.getZ());
        } else if (!level.getBlockState(at.above()).is(Blocks.PACKED_ICE)) {
            // Keep the paving under a pile stamped before the street. VillagePassages.finish
            // needs it to identify and clear that column after decoration. Other solid
            // obstructions (e.g. building foundations) still require ordinary dirt.
            level.setBlock(at, Blocks.DIRT.defaultBlockState(), FLAGS);
        }
    }

    private static void clearUnsurvivableFloraAbove(WorldGenLevel level, BoundingBox bounds, int x, int y, int z) {
        for (int dy = 1; dy <= 2 && y + dy <= bounds.maxY(); dy++) {
            BlockPos up = new BlockPos(x, y + dy, z);
            BlockState above = level.getBlockState(up);
            if (above.isAir() || !above.getFluidState().isEmpty()
                    || !above.getCollisionShape(level, up).isEmpty()) return;
            if (!above.canSurvive(level, up)) {
                level.setBlock(up, Blocks.AIR.defaultBlockState(), FLAGS);
                if (above.getBlock() instanceof DoublePlantBlock && above.hasProperty(DoublePlantBlock.HALF)
                        && above.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.LOWER
                        && y + dy + 1 <= bounds.maxY() && level.getBlockState(up.above()).is(above.getBlock())) {
                    level.setBlock(up.above(), Blocks.AIR.defaultBlockState(), FLAGS);
                }
            }
        }
    }

    /** Clears head-height hanging lanterns on snowy lamp posts right outside doors, including when the
     * door itself lies 1 block across a chunk boundary from the lamp post. */
    public static void clearDoorways(StructureStart start, WorldGenLevel level, BoundingBox bounds) {
        if (!(level instanceof WorldGenRegion)) return;
        var at = new BlockPos.MutableBlockPos();
        for (var piece : start.getPieces()) {
            var box = piece.getBoundingBox();
            if (!eligible(VillageExpansion.path(piece))) continue;
            if (box.maxX() < bounds.minX() - 1 || box.minX() > bounds.maxX() + 1
                    || box.maxZ() < bounds.minZ() - 1 || box.minZ() > bounds.maxZ() + 1) continue;
            int x0 = Math.max(box.minX(), bounds.minX() - 1), x1 = Math.min(box.maxX(), bounds.maxX() + 1);
            int z0 = Math.max(box.minZ(), bounds.minZ() - 1), z1 = Math.min(box.maxZ(), bounds.maxZ() + 1);
            int y0 = Math.max(box.minY(), bounds.minY() + 1), y1 = Math.min(box.maxY(), bounds.maxY());
            for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
                if (!dev.freshgenerator.tree.DynamicTreeWorldgen.canReadTerrain(level, at.set(x, y0, z))) continue;
                for (int y = y0; y <= y1; y++) {
                    BlockState state = level.getBlockState(at.set(x, y, z));
                    if (!(state.getBlock() instanceof DoorBlock) || state.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER) continue;
                    var face = state.getValue(DoorBlock.FACING);
                    clearDoorway(start, level, bounds, at.above().relative(face));
                    clearDoorway(start, level, bounds, at.above().relative(face.getOpposite()));
                }
            }
        }
    }

    /** A short snowy street post can put a lantern at head height in front of a door.
     * Swap the hanging seat for the top of the same fence, with no new post or bracket. */
    private static void clearDoorway(StructureStart start, WorldGenLevel level, BoundingBox bounds, BlockPos pos) {
        if (!bounds.isInside(pos) || !bounds.isInside(pos.below())) return;
        // A rotated hay pile can overlap either side of the door at foot height,
        // including the stair on its outside. Remove only the conflicting stack.
        // Keeping an upper bale would leave it suspended over the cleared step.
        BlockPos feet = pos.below();
        for (BlockPos q = feet; bounds.isInside(q); q = q.above()) {
            if (level.getBlockState(q).is(Blocks.HAY_BLOCK)) level.setBlock(q, Blocks.AIR.defaultBlockState(), FLAGS);
            else if (!q.equals(feet)) break;
        }
        if (!bounds.isInside(pos.above(2))) return;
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
