package dev.freshgenerator.village;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ProtoChunk;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The vanilla baby villager template places the child at local Z 1.0698 in a one-block
 * wide plot. A rotated plot can put the child inside its house wall. Correct only new
 * structure entities in this protochunk, before they ever become live entities. */
public final class VillageResidents {
    private VillageResidents() { }

    public static List<CompoundTag> pending(WorldGenLevel level, ChunkPos chunk) {
        if (level instanceof WorldGenRegion region && region.getChunk(chunk.x(), chunk.z()) instanceof ProtoChunk proto)
            return proto.getEntities();
        return List.of();
    }

    public static void clearWalls(WorldGenLevel level, ChunkPos chunk, List<CompoundTag> tags, int first) {
        seat(level, chunk, tags, first, false);
    }

    // The marker exists only on a pending structure spawn. Consumed before the
    // protochunk NBT is converted to live entities, never attached to existing mobs.
    private static final String PENDING = "freshgenerator:pending_village_spawn";

    public static void finish(ProtoChunk chunk) {
        var tags = chunk.getEntities();
        for (int i = 0; i < tags.size(); i++) {
            if (tags.get(i).getBooleanOr(PENDING, false)) {
                seat(chunk, chunk.getPos(), tags, i, true);
                return;
            }
        }
    }

    static void seat(BlockGetter level, ChunkPos chunk, List<CompoundTag> tags, int first, boolean last) {
        if (tags.size() <= first) return;
        Set<BlockPos> taken = new HashSet<>();
        Set<BlockPos> guards = new HashSet<>();
        for (int i = first; i < tags.size(); i++) {
            CompoundTag tag = tags.get(i);
            if (last) {
                if (!tag.getBooleanOr(PENDING, false)) continue;
                tag.remove(PENDING);
            }
            String id = tag.getStringOr("id", "");
            boolean guard = id.equals("minecraft:iron_golem");
            if (!guard && !id.equals("minecraft:villager")) continue;
            var pos = tag.getListOrEmpty("Pos");
            if (pos.size() != 3) continue;
            double x = pos.getDoubleOr(0, Double.NaN), y = pos.getDoubleOr(1, Double.NaN), z = pos.getDoubleOr(2, Double.NaN);
            if (!Double.isFinite(x + y + z)) continue;
            int bx = (int) Math.floor(x), by = (int) Math.floor(y), bz = (int) Math.floor(z);
            if (bx >> 4 != chunk.x() || bz >> 4 != chunk.z()) continue;
            if (!last) tag.putBoolean(PENDING, true);
            // The vanilla template puts the golem a block above the ground before its first
            // tick. Seat it on the nearest supported 2x2 footprint, entirely in this chunk.
            if (guard) {
                BlockPos target = guardFloor(level, chunk, x, by, z, guards, 5);
                if (last && target == null) {
                    // A later decorator may have filled every nearby space. Try the rest of
                    // this protochunk before declining just this pending structure spawn.
                    target = guardFloor(level, chunk, x, by, z, guards, 15);
                    if (target == null) tags.remove(i--);
                }
                if (target != null) {
                    guards.add(target);
                    pos.set(0, DoubleTag.valueOf(target.getX()));
                    pos.set(1, DoubleTag.valueOf(target.getY()));
                    pos.set(2, DoubleTag.valueOf(target.getZ()));
                }
                continue;
            }
            // Even a child needs an adult-sized landing. Recenter fractional offsets,
            // including markers grazing the next chunk, before the entity is loaded.
            BlockPos target = findFloor(level, chunk, x, by, z, taken);
            if (target == null) {
                // No safe spot here. Skip only this pending structure spawn. These
                // tags have never been live entities or part of an existing save.
                if (last) tags.remove(i--);
                continue;
            }
            taken.add(target);
            pos.set(0, DoubleTag.valueOf(target.getX() + 0.5));
            pos.set(1, DoubleTag.valueOf(target.getY()));
            pos.set(2, DoubleTag.valueOf(target.getZ() + 0.5));
        }
    }

    private static BlockPos guardFloor(BlockGetter level, ChunkPos chunk, double x, int y, double z,
                                       Set<BlockPos> guards, int radius) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        var at = new BlockPos.MutableBlockPos();
        BlockPos target = null;
        double best = Double.POSITIVE_INFINITY;
        for (int tx = Math.max(bx - radius, chunk.getMinBlockX() + 1); tx <= Math.min(bx + radius, chunk.getMaxBlockX()); tx++)
            for (int tz = Math.max(bz - radius, chunk.getMinBlockZ() + 1); tz <= Math.min(bz + radius, chunk.getMaxBlockZ()); tz++) {
                boolean clear = true;
                for (var other : guards) {
                    if (Math.abs(other.getX() - tx) <= 1 && Math.abs(other.getZ() - tz) <= 1) clear = false;
                }
                if (!clear) continue;
                for (int dy = -3; dy <= 2; dy++) {
                    double cost = (tx - x) * (tx - x) + (tz - z) * (tz - z) + dy * dy;
                    if (cost >= best || !VillageDetails.safe(level, at, tx, y + dy, tz)) continue;
                    best = cost;
                    target = new BlockPos(tx, y + dy, tz);
                }
            }
        return target;
    }

    private static BlockPos findFloor(BlockGetter level, ChunkPos chunk, double x, int y, double z,
                                      Set<BlockPos> taken) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        double best = Double.POSITIVE_INFINITY;
        BlockPos target = null;
        for (int radius : new int[]{0, 2, 5}) {
            for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz > radius * radius) continue;
                int tx = bx + dx, tz = bz + dz;
                if (tx >> 4 != chunk.x() || tz >> 4 != chunk.z()) continue;
                int reach = radius == 0 ? 0 : radius == 2 ? 1 : 3;
                // Cap upward search at +1 so an indoor villager never teleports through a ceiling onto the roof.
                int maxUp = Math.min(1, reach);
                for (int dy = -reach; dy <= maxUp; dy++) {
                    double cost = Math.pow(tx + 0.5 - x, 2) + Math.pow(tz + 0.5 - z, 2) + 4 * dy * dy;
                    if (cost >= best || !safe(level, chunk, tx, y + dy, tz)) continue;
                    BlockPos candidate = new BlockPos(tx, y + dy, tz);
                    if (taken.contains(candidate)) continue;
                    best = cost;
                    target = candidate;
                }
            }
            if (target != null) return target;
        }
        return null;
    }

    private static boolean safe(BlockGetter level, ChunkPos chunk, int x, int y, int z) {
        var at = new BlockPos.MutableBlockPos();
        if (x >> 4 != chunk.x() || z >> 4 != chunk.z()) return false;
        var floor = level.getBlockState(at.set(x, y - 1, z));
        if (!floor.getFluidState().isEmpty() || floor.is(Blocks.MAGMA_BLOCK) || floor.is(Blocks.CACTUS)
                || floor.is(Blocks.POWDER_SNOW) || floor.is(Blocks.CAMPFIRE) || floor.is(Blocks.SOUL_CAMPFIRE)
                || floor.is(net.minecraft.tags.BlockTags.LEAVES)
                || (!floor.is(Blocks.DIRT_PATH) && !floor.isFaceSturdy(level, at, Direction.UP))) return false;
        for (int h = 0; h < 2; h++) {
            var state = level.getBlockState(at.set(x, y + h, z));
            if (!VillageDetails.passable(level, at, state, h == 0)) return false;
        }
        return true;
    }
}
