package dev.freshgenerator.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Use the game's voxel DDA and both its collision and fluid shapes, including waterlogged slabs. */
final class RainTrace {
    private RainTrace() {}

    static BlockHitResult clip(BlockGetter blocks, Vec3 top, Vec3 bottom) {
        return blocks.clip(new ClipContext(top, bottom, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY,
                CollisionContext.empty()));
    }

    /** Clips against solid block colliders only (ignores water/lava so floating leaves never jam on water-level steps). */
    static BlockHitResult clipSolid(BlockGetter blocks, Vec3 from, Vec3 to) {
        return blocks.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
                CollisionContext.empty()));
    }

    /** ClientLevel.hasChunk in 26.4 always returns true. An empty fallback chunk is not a dry sky. */
    static boolean loaded(ClientLevel level, int x, int z) {
        return level.getChunkSource().getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false) != null;
    }

    static boolean loaded(ClientLevel level, Vec3 top, Vec3 bottom) {
        int minX = Mth.floor(Math.min(top.x, bottom.x)) >> 4;
        int maxX = Mth.floor(Math.max(top.x, bottom.x)) >> 4;
        int minZ = Mth.floor(Math.min(top.z, bottom.z)) >> 4;
        int maxZ = Mth.floor(Math.max(top.z, bottom.z)) >> 4;
        for (int z = minZ; z <= maxZ; z++) {
            for (int x = minX; x <= maxX; x++) {
                if (!loaded(level, x << 4, z << 4)) return false;
            }
        }
        return true;
    }
}
