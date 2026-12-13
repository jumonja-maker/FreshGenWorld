package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeSpecies;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import java.util.LinkedHashMap;

/** A mature, pollarded oak fitted to the existing plains meeting square. No second feature roll. */
public final class VillageOak {
    private VillageOak() {}

    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
    private static final BlockPos FOOT = new BlockPos(5, 0, 5);
    private static final Direction[] SIDES = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};

    public static boolean matches(Identifier template) {
        if (template == null || !template.getNamespace().equals("minecraft")) return false;
        return switch (template.getPath()) {
            case "village/plains/town_centers/plains_meeting_point_3",
                 "village/plains/zombie/town_centers/plains_meeting_point_3" -> true;
            default -> false;
        };
    }

    public static boolean replace(WorldGenLevel world, BlockPos origin, Rotation rotation, BoundingBox bounds, boolean abandoned) {
        BlockPos soil = origin.offset(FOOT.rotate(rotation));
        // All cuts of the template except the one owning the trunk must be no-ops.
        if (!bounds.isInside(soil) || !bounds.isInside(soil.above(8))) return false;
        BlockState ground = world.getBlockState(soil);
        if (ground.is(Blocks.DIRT_PATH)) ground = Blocks.DIRT.defaultBlockState();
        BlockState root = DynamicRootySoilBlock.stateFor(ground, TreeSpecies.OAK, 15);
        if (root == null || !world.getBlockState(soil.above(8)).is(Blocks.OAK_LEAVES)) return false;
        for (int y = 1; y <= 7; y++) {
            BlockState old = world.getBlockState(soil.above(y));
            // zombie_plains can swap individual oak logs for cobwebs. Reconnect only
            // these seven template cells, preserving all webs elsewhere in the village.
            if (abandoned && old.is(Blocks.COBWEB)) continue;
            if (!old.is(Blocks.OAK_LOG) || old.getValue(RotatedPillarBlock.AXIS) != Direction.Axis.Y) return false;
        }

        var oak = TreeBlocks.branch(WoodFamily.OAK, false);
        var planned = new LinkedHashMap<BlockPos, BlockState>();
        // The original four wall torches need full faces at height three. Keep the
        // shaft broad up to that point, then taper into two alternating pairs of limbs.
        for (int y = 7; y >= 1; y--) {
            BlockPos p = soil.above(y);
            int links = 1 << Direction.DOWN.ordinal();
            if (y < 7) links |= 1 << Direction.UP.ordinal();
            if (y == 5 || y == 6) {
                for (Direction local : SIDES) {
                    if ((local.getAxis() == Direction.Axis.X) != (y == 5)) continue;
                    Direction side = rotation.rotate(local);
                    BlockPos tip = p.relative(side);
                    if (!bounds.isInside(tip) || !world.getBlockState(tip).is(Blocks.OAK_LEAVES)) continue;
                    links |= 1 << side.ordinal();
                    planned.put(tip, oak.nodeState(2, false, 1 << side.getOpposite().ordinal()));
                }
            }
            int radius = switch (y) {
                case 7 -> 2;
                case 6 -> 3;
                case 5 -> 4;
                case 4 -> abandoned ? 5 : 6;
                default -> abandoned ? 6 : 8;
            };
            planned.put(p, oak.nodeState(radius, false, links));
        }
        planned.put(soil, root);
        var undo = new LinkedHashMap<BlockPos, BlockState>();
        for (var entry : planned.entrySet()) {
            BlockPos pos = entry.getKey();
            BlockState old = world.getBlockState(pos);
            if (!world.setBlock(pos, entry.getValue(), FLAGS)) {
                for (var saved : undo.entrySet()) world.setBlock(saved.getKey(), saved.getValue(), FLAGS);
                return false;
            }
            undo.put(pos, old);
        }
        return true;
    }
}
