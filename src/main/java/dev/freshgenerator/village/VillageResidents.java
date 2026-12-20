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

import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.phys.AABB;
import java.util.ArrayList;
import java.util.List;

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
        // A 1.4-wide guard is centred on a junction, a 0.6-wide resident in a cell.
        // Different block positions can therefore overlap. Reserve the actual adult
        // envelopes, including pending residents from earlier pieces on the first pass.
        var occupied = new ArrayList<AABB>();
        var moving = new ArrayList<CompoundTag>();
        for (int i = 0; i < tags.size(); i++) {
            CompoundTag tag = tags.get(i);
            boolean pending = last && i >= first && tag.getBooleanOr(PENDING, false);
            if (pending) tag.remove(PENDING);
            var pos = tag.getListOrEmpty("Pos");
            if (pos.size() != 3) continue;
            double x = pos.getDoubleOr(0, Double.NaN), y = pos.getDoubleOr(1, Double.NaN), z = pos.getDoubleOr(2, Double.NaN);
            if (!Double.isFinite(x + y + z)) continue;
            String id = tag.getStringOr("id", "");
            boolean resident = id.equals("minecraft:iron_golem") || id.equals("minecraft:villager");
            if (resident && (last ? pending : i >= first)
                    && (int) Math.floor(x) >> 4 == chunk.x() && (int) Math.floor(z) >> 4 == chunk.z()) {
                if (!last) tag.putBoolean(PENDING, true);
                moving.add(tag);
            } else {
                var key = net.minecraft.resources.Identifier.tryParse(id);
                if (key == null) continue;
                var type = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getOptional(key);
                type.ifPresent(t -> occupied.add(t.getDimensions().makeBoundingBox(x, y, z)));
            }
        }
        // Keep the original NBT order. Use identity for rejected tags: two spawns can
        // have identical contents and only the unplaced one may be removed.
        for (int pass = 0; pass < 2; pass++) for (CompoundTag tag : moving) {
            boolean guard = tag.getStringOr("id", "").equals("minecraft:iron_golem");
            if (guard != (pass == 0)) continue;
            var pos = tag.getListOrEmpty("Pos");
            double x = pos.getDoubleOr(0, 0), z = pos.getDoubleOr(2, 0);
            int y = (int)Math.floor(pos.getDoubleOr(1, 0));
            BlockPos target = guard ? guardFloor(level, chunk, x, y, z, occupied, 5)
                                    : findFloor(level, chunk, x, y, z, occupied, last);
            if (guard && last && target == null) target = guardFloor(level, chunk, x, y, z, occupied, 15);
            if (target == null) {
                if (last) {
                    dev.freshgenerator.core.Diagnostics.warnOnce("unplaced-" + tag.getStringOr("id", ""),
                            "No supported, unoccupied village spawn for " + tag.getStringOr("id", "")
                                    + " near " + x + ", " + y + ", " + z + " in " + chunk
                                    + " after the final placement pass");
                    tags.removeIf(t -> t == tag);
                }
                continue;
            }
            double cx = target.getX() + (guard ? 0 : .5), cz = target.getZ() + (guard ? 0 : .5);
            occupied.add(body(guard, cx, target.getY(), cz));
            pos.set(0, DoubleTag.valueOf(cx));
            pos.set(1, DoubleTag.valueOf(target.getY()));
            pos.set(2, DoubleTag.valueOf(cz));
        }
    }

    private static AABB body(boolean guard, double x, int y, double z) {
        return (guard ? EntityTypes.IRON_GOLEM : EntityTypes.VILLAGER).getDimensions().makeBoundingBox(x, y, z);
    }

    private static boolean overlaps(List<AABB> occupied, AABB candidate) {
        for (var other : occupied) if (other.intersects(candidate)) return true;
        return false;
    }

    private static BlockPos guardFloor(BlockGetter level, ChunkPos chunk, double x, int y, double z,
                                       List<AABB> occupied, int radius) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        var at = new BlockPos.MutableBlockPos();
        BlockPos target = null;
        double best = Double.POSITIVE_INFINITY;
        for (int tx = Math.max(bx - radius, chunk.getMinBlockX() + 1); tx <= Math.min(bx + radius, chunk.getMaxBlockX()); tx++)
            for (int tz = Math.max(bz - radius, chunk.getMinBlockZ() + 1); tz <= Math.min(bz + radius, chunk.getMaxBlockZ()); tz++) {
                for (int dy = -3; dy <= 2; dy++) {
                    double cost = (tx - x) * (tx - x) + (tz - z) * (tz - z) + dy * dy;
                    if (cost >= best || overlaps(occupied, body(true, tx, y + dy, tz)) || !VillageDetails.safe(level, at, tx, y + dy, tz)) continue;
                    best = cost;
                    target = new BlockPos(tx, y + dy, tz);
                }
            }
        return target;
    }

    private static BlockPos findFloor(BlockGetter level, ChunkPos chunk, double x, int y, double z,
                                      List<AABB> occupied, boolean last) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        double best = Double.POSITIVE_INFINITY;
        BlockPos target = null;
        // The entire owner chunk fits inside a radius of ceil(hypot(15, 15)).
        // Try those distant berths only after all neighbours have finished features.
        for (int radius : last ? new int[]{0, 2, 5, 22} : new int[]{0, 2, 5}) {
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
                    if (overlaps(occupied, body(false, tx + .5, y + dy, tz + .5))) continue;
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
