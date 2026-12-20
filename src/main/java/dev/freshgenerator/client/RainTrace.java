package dev.freshgenerator.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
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

    // One reusable grid walk per rain engine. Both the upwind visibility test and physical
    // motion must visit thin slivers of cells crossed between two sample points.
    static final class Cells {
        int x, y, z;
        double entry;
        private int endX, endY, endZ, stepX, stepY, stepZ;
        private double nextX, nextY, nextZ, dtX, dtY, dtZ;

        void start(double x0, double y0, double z0, double x1, double y1, double z1) {
            x = Mth.floor(x0); y = Mth.floor(y0); z = Mth.floor(z0);
            endX = Mth.floor(x1); endY = Mth.floor(y1); endZ = Mth.floor(z1);
            stepX = Integer.compare(endX, x);
            stepY = Integer.compare(endY, y);
            stepZ = Integer.compare(endZ, z);
            dtX = stepX == 0 ? 0 : stepX / (x1 - x0);
            dtY = stepY == 0 ? 0 : stepY / (y1 - y0);
            dtZ = stepZ == 0 ? 0 : stepZ / (z1 - z0);
            nextX = first(x0, x, stepX, dtX);
            nextY = first(y0, y, stepY, dtY);
            nextZ = first(z0, z, stepZ, dtZ);
            entry = 0;
        }

        private static double first(double p, int cell, int step, double dt) {
            if (step == 0) return Double.POSITIVE_INFINITY;
            return (step > 0 ? cell + 1 - p : p - cell) * dt;
        }

        double exit() {
            return Math.min(1.0, Math.min(nextX, Math.min(nextY, nextZ)));
        }

        boolean advance() {
            if (x == endX && y == endY && z == endZ) return false;
            double t = Math.min(nextX, Math.min(nextY, nextZ));
            entry = Math.min(1.0, t);
            // Advance all tied axes at an exact corner. Stop each axis at its endpoint
            // even if roundoff puts its next crossing just short of the end.
            if (nextX == t) { x += stepX; nextX = x == endX ? Double.POSITIVE_INFINITY : nextX + dtX; }
            if (nextY == t) { y += stepY; nextY = y == endY ? Double.POSITIVE_INFINITY : nextY + dtY; }
            if (nextZ == t) { z += stepZ; nextZ = z == endZ ? Double.POSITIVE_INFINITY : nextZ + dtZ; }
            return true;
        }
    }

    /** First intersection with the two triangles of the local fluid surface, including side entry.
     * Heights at NW, NE, SW and SE use the same neighbouring levels as the vanilla fluid mesh.
     * The relative height is linear on either side of the NW-SE diagonal. */
    static double surfaceEntry(double begin, double end,
                               double x, double y, double z, double dx, double dy, double dz,
                               double nw, double ne, double sw, double se) {
        double a = clearance(begin, x, y, z, dx, dy, dz, nw, ne, sw, se);
        if (a <= 0.0) return begin;
        if (dx != dz) {
            double split = (z - x) / (dx - dz);
            if (split > begin && split < end) {
                double b = clearance(split, x, y, z, dx, dy, dz, nw, ne, sw, se);
                if (b <= 0.0) return begin + (split - begin) * a / (a - b);
                begin = split;
                a = b;
            }
        }
        double b = clearance(end, x, y, z, dx, dy, dz, nw, ne, sw, se);
        return b <= 0.0 ? begin + (end - begin) * a / (a - b) : Double.POSITIVE_INFINITY;
    }

    private static double clearance(double t, double x, double y, double z, double dx, double dy, double dz,
                                    double nw, double ne, double sw, double se) {
        double u = x + dx * t, v = z + dz * t;
        double h = nw + (u > v ? u * (ne - nw) + v * (se - ne) : v * (sw - nw) + u * (se - sw));
        return y + dy * t - h;
    }

    static double fluidEntry(BlockGetter level, BlockPos pos, FluidState fluid, Cells cell,
                             double x, double y, double z, double dx, double dy, double dz) {
        double h = fluid.getHeight(level, pos);
        if (h >= 1.0) return cell.entry;
        Fluid type = fluid.getType();
        double n = height(level, pos.north(), type), s = height(level, pos.south(), type);
        double w = height(level, pos.west(), type), e = height(level, pos.east(), type);
        return surfaceEntry(cell.entry, cell.exit(), x - pos.getX(), y - pos.getY(), z - pos.getZ(), dx, dy, dz,
                corner(level, pos, type, h, n, w, -1, -1), corner(level, pos, type, h, n, e, 1, -1),
                corner(level, pos, type, h, s, w, -1, 1), corner(level, pos, type, h, s, e, 1, 1));
    }

    private static double height(BlockGetter level, BlockPos pos, Fluid type) {
        var block = level.getBlockState(pos);
        var fluid = block.getFluidState();
        return fluid.is(type) ? fluid.getHeight(level, pos) : block.isSolid() ? -1 : 0;
    }

    private static int weight(double h) {
        return h < 0 ? 0 : h >= 0.8 ? 10 : 1;
    }

    private static double corner(BlockGetter level, BlockPos pos, Fluid type, double center, double a, double b,
                                 int dx, int dz) {
        if (a >= 1 || b >= 1) return 1;
        double c = a > 0 || b > 0 ? height(level, pos.offset(dx, 0, dz), type) : -1;
        if (c >= 1) return 1;
        return (weight(center) * center + weight(a) * a + weight(b) * b + weight(c) * c)
                / (weight(center) + weight(a) + weight(b) + weight(c));
    }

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
