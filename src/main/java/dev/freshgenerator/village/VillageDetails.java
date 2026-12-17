package dev.freshgenerator.village;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;

import java.util.ArrayList;
import java.util.List;

/** Generation-only additions. All pieces in a column are finished before choosing lights and
 * guard positions. No shared RNG, loaded-chunk queries, extra structures or later respawn loop. */
public final class VillageDetails {
    private VillageDetails() { }

    public interface Tagged {
        int freshgenerator$tier();
        void freshgenerator$tier(int tier);
    }

    public static int tier(StructureStart start) {
        return (Object) start instanceof Tagged tagged ? tagged.freshgenerator$tier() : 0;
    }

    public static void mark(StructureStart start, int tier) {
        if (tier >= 0 && tier <= 2) ((Tagged) (Object) start).freshgenerator$tier(tier);
    }

    static int additionalGuards(int tier, int nativeCount) {
        return tier == 1 || tier == 2 ? Math.max(0, 1 + tier - nativeCount) : 0;
    }

    /** All lamps in a house use the same style. A medium village lights the market, the streets
     * and houses around the square, leaving outlying homes with their original lights. */
    static boolean relight(int tier, String path, int dx, int dz) {
        // Street and resident bounding boxes can overlap other pieces while being placed.
        // Only vanilla templates that actually contain lights may change them.
        if (!path.contains("/houses/") && !path.contains("/town_centers/") && !path.contains("lamp")) return false;
        if (tier == 2) return true;
        if (tier != 1) return false;
        return !path.contains("/houses/") || dx * dx + dz * dz <= 27 * 27;
    }

    public static void place(StructureStart start, int tier, WorldGenLevel level, BoundingBox bounds, ChunkPos chunk) {
        if (!(level instanceof WorldGenRegion)) return;
        if (start.getPieces().isEmpty()) return;
        BlockPos origin = start.getPieces().getFirst().getBoundingBox().getCenter();
        BoundingBox square = null;
        List<BlockPos> guards = new ArrayList<>(3);
        // Reuse only the anchors supplied by the templates. Deriving an extra verge
        // post from a transient heightmap made decoration depend on chunk order.
        for (StructurePiece piece : start.getPieces()) {
            if (!(piece instanceof PoolElementStructurePiece p) || !(p.getElement() instanceof SinglePoolElement element)) continue;
            net.minecraft.resources.Identifier id;
            try { id = element.getTemplateLocation(); }
            catch (RuntimeException inlineTemplate) { continue; }
            if (!id.getNamespace().equals("minecraft") || !id.getPath().startsWith("village/")) continue;
            String path = id.getPath();
            var box = piece.getBoundingBox();
            if (path.contains("/town_centers/")) square = box;
            if (path.equals("village/common/iron_golem")) guards.add(box.getCenter());
            if (box.intersects(bounds)) {
                BlockPos mid = box.getCenter();
                if (relight(tier, path, mid.getX() - origin.getX(), mid.getZ() - origin.getZ()))
                    lights(level, bounds, box, path);
            }
        }
        if (square == null) return;
        BlockPos center = square.getCenter();
        // One and only one decoration pass owns all extra guards. Each vanilla golem
        // template contains one persistent golem, even when its chunk is generated later.
        if (center.getX() >> 4 != chunk.x() || center.getZ() >> 4 != chunk.z()) return;
        int count = additionalGuards(tier, guards.size());
        for (int n = 0; n < count; n++) {
            BlockPos feet = guardPosition(start, level, bounds, center, square.minY() + 1, guards);
            if (feet == null) break;
            var guard = EntityTypes.IRON_GOLEM.create(level.getLevel(), EntitySpawnReason.STRUCTURE);
            if (guard == null) break;
            // Feet are at the junction of four cleared columns (width 1.4).
            guard.snapTo(feet.getX(), feet.getY(), feet.getZ(), n * 120.0F, 0);
            guard.setPersistenceRequired();
            if (!level.addFreshEntity(guard)) break;
            guards.add(feet);
        }
    }

    private static BlockPos guardPosition(StructureStart start, WorldGenLevel level, BoundingBox bounds,
                                          BlockPos center, int y, List<BlockPos> guards) {
        int best = Integer.MIN_VALUE;
        BlockPos result = null;
        var at = new BlockPos.MutableBlockPos();
        for (int x = bounds.minX() + 1; x <= bounds.maxX(); x++)
            for (int z = bounds.minZ() + 1; z <= bounds.maxZ(); z++) {
                int dx = x - center.getX(), dz = z - center.getZ(), separation = 64;
                for (BlockPos other : guards) {
                    int gx = x - other.getX(), gz = z - other.getZ();
                    separation = Math.min(separation, gx * gx + gz * gz);
                }
                if (separation < 9) continue;
                for (int dy = -4; dy <= 3; dy++) {
                    int score = separation - dx * dx - dz * dz - 12 * Math.abs(dy);
                    if (score <= best || !safe(level, at, x, y + dy, z)
                            || enclosed(start, level, at, x, y + dy, z)) continue;
                    result = new BlockPos(x, y + dy, z);
                    best = score;
                }
            }
        return result;
    }

    /** Keep extra golems in open squares/streets rather than trapped inside house interiors or fenced pens. */
    private static boolean enclosed(StructureStart start, WorldGenLevel level, BlockPos.MutableBlockPos at,
                                    int x, int y, int z) {
        for (StructurePiece piece : start.getPieces()) {
            String path = VillageExpansion.path(piece);
            if ((path.contains("/houses/") || path.contains("animal_pen"))
                    && piece.getBoundingBox().isInside(x, y, z)) return true;
        }
        int maxY = Math.min(level.getMaxY(), y + 9);
        for (int i = x - 1; i <= x; i++) for (int j = z - 1; j <= z; j++) {
            for (int cy = y + 3; cy <= maxY; cy++) {
                BlockState s = level.getBlockState(at.set(i, cy, j));
                if (!s.isAir() && !s.is(BlockTags.LEAVES) && !s.getCollisionShape(level, at).isEmpty()) return true;
            }
        }
        return false;
    }

    /** True for air and non-hazardous walk-through ground cover (flowers, ferns, leaf litter, low snow,
     * and carpets at foot level). Keeps villagers on carpeted house floors and golems on wildflower squares. */
    static boolean passable(net.minecraft.world.level.BlockGetter level, BlockPos at, BlockState s, boolean feet) {
        if (s.isAir()) return true;
        if (!s.getFluidState().isEmpty() || s.is(Blocks.FIRE) || s.is(Blocks.SOUL_FIRE)
                || s.is(Blocks.SWEET_BERRY_BUSH) || s.is(Blocks.COBWEB) || s.is(Blocks.POWDER_SNOW)
                || s.is(Blocks.WITHER_ROSE)) return false;
        if (feet && s.getBlock() instanceof net.minecraft.world.level.block.CarpetBlock) return true;
        return s.getCollisionShape(level, at).isEmpty();
    }

    static boolean safe(net.minecraft.world.level.BlockGetter level, BlockPos.MutableBlockPos at, int x, int y, int z) {
        for (int i = x - 1; i <= x; i++) for (int j = z - 1; j <= z; j++) {
            BlockState floor = level.getBlockState(at.set(i, y - 1, j));
            if (!floor.getFluidState().isEmpty() || floor.is(Blocks.MAGMA_BLOCK) || floor.is(Blocks.POWDER_SNOW)
                    || floor.is(Blocks.CACTUS) || floor.is(Blocks.CAMPFIRE) || floor.is(Blocks.SOUL_CAMPFIRE)
                    || floor.is(BlockTags.LEAVES) || floor.is(BlockTags.FENCES) || floor.is(BlockTags.WALLS)) return false;
            if (!floor.is(Blocks.DIRT_PATH) && !floor.isFaceSturdy(level, at, Direction.UP)) return false;
            for (int h = 0; h < 3; h++) {
                BlockState s = level.getBlockState(at.set(i, y + h, j));
                if (!passable(level, at, s, h == 0)) return false;
            }
        }
        return true;
    }

    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private static void lights(WorldGenLevel level, BoundingBox bounds, BoundingBox box, String path) {
        var at = new BlockPos.MutableBlockPos();
        boolean plainsPost = path.endsWith("/plains_lamp_1");
        boolean lowPost = path.endsWith("/taiga_lamp_post_1") || path.endsWith("/savanna_lamp_post_01");
        BlockState lamp = Blocks.LANTERN.defaultBlockState();
        BlockState hanging = lamp.setValue(BlockStateProperties.HANGING, true);
        for (int x = Math.max(box.minX(), bounds.minX()); x <= Math.min(box.maxX(), bounds.maxX()); x++)
            for (int z = Math.max(box.minZ(), bounds.minZ()); z <= Math.min(box.maxZ(), bounds.maxZ()); z++)
                for (int y = Math.max(box.minY(), bounds.minY()); y <= Math.min(box.maxY(), bounds.maxY()); y++) {
                    BlockState s = level.getBlockState(at.set(x, y, z));
                    // The plains post is a log cap with four wall torches. Put one lamp on the
                    // upright instead. All five positions are owned independently across borders.
                    if (plainsPost && s.is(Blocks.STRIPPED_OAK_WOOD) && lamp.canSurvive(level, at)) {
                        level.setBlock(at, lamp, FLAGS);
                    } else if (s.is(Blocks.TORCH)) {
                        if (!lamp.canSurvive(level, at)) {
                            if (hanging.canSurvive(level, at)) level.setBlock(at, hanging, FLAGS);
                            else level.setBlock(at, Blocks.AIR.defaultBlockState(), FLAGS);
                            continue;
                        }
                        if (lowPost && level.getBlockState(at.above()).isAir() && level.getBlockState(at.above(2)).isAir()) {
                            BlockState post = fence(path).defaultBlockState();
                            level.setBlock(at, post, FLAGS);
                            level.setBlock(at.above(), post, FLAGS);
                            level.setBlock(at.above(2), lamp, FLAGS);
                        } else level.setBlock(at, lamp, FLAGS);
                    } else if (s.is(Blocks.WALL_TORCH)) {
                        if (plainsPost) level.setBlock(at, Blocks.AIR.defaultBlockState(), FLAGS);
                        else wallLight(level, bounds, at.immutable(), s, hanging, path);
                    }
                }
    }

    private static Block fence(String path) {
        if (path.startsWith("village/taiga/") || path.startsWith("village/snowy/")) return Blocks.SPRUCE_FENCE;
        if (path.startsWith("village/savanna/")) return Blocks.ACACIA_FENCE;
        return Blocks.OAK_FENCE;
    }

    /** Raise wall lights under the eaves. A writable wall can take a short timber bracket.
     * A lantern never occupies the head space of a doorway or replaces any part of the house. */
    private static void wallLight(WorldGenLevel level, BoundingBox bounds, BlockPos pos, BlockState torch,
                                  BlockState hanging, String path) {
        Direction toward = torch.getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite();
        for (int step = 0; step <= 2; step++) {
            BlockPos spot = pos.above(step);
            if (step > 0 && !level.getBlockState(spot).isAir()) break;
            if (!level.getBlockState(spot.below()).getCollisionShape(level, spot.below()).isEmpty()
                    || !level.getBlockState(spot.below(2)).getCollisionShape(level, spot.below(2)).isEmpty()) continue;
            if (hanging.canSurvive(level, spot)) {
                if (step != 0) level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
                level.setBlock(spot, hanging, FLAGS);
                return;
            }
        }
        BlockPos hook = pos.above(2), back = hook.relative(toward);
        boolean backReadable = bounds.isInside(back)
                || dev.freshgenerator.tree.DynamicTreeWorldgen.canReadTerrain(level, back);
        if (backReadable && level.getBlockState(hook).isAir() && level.getBlockState(pos.above()).isAir()
                && level.getBlockState(back).isFaceSturdy(level, back, toward.getOpposite())) {
            var connection = toward == Direction.NORTH ? BlockStateProperties.NORTH
                    : toward == Direction.SOUTH ? BlockStateProperties.SOUTH
                    : toward == Direction.EAST ? BlockStateProperties.EAST : BlockStateProperties.WEST;
            level.setBlock(hook, fence(path).defaultBlockState().setValue(connection, true), FLAGS);
            if (hanging.canSurvive(level, pos.above())) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
                level.setBlock(pos.above(), hanging, FLAGS);
                return;
            }
            level.setBlock(hook, Blocks.AIR.defaultBlockState(), FLAGS);
        }
        // Put a standing lantern on a sill if possible; otherwise keep the valid wall torch so rooms
        // and the plains meeting-point oak are never plunged into mob-spawning darkness.
        BlockState lamp = Blocks.LANTERN.defaultBlockState();
        if (lamp.canSurvive(level, pos)) level.setBlock(pos, lamp, FLAGS);
        else if (!torch.canSurvive(level, pos)) level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
    }
}
