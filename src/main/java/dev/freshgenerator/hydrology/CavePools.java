package dev.freshgenerator.hydrology;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.material.FluidState;

/** Underground pools of the native aquifer stay in their basins (user 30.11, seed 5184607679915013117 X1727..1741
 * Y-27..-24 Z-937..-930: a sheet of 157 water sources on a ledge, its edge standing open against the cave air). The
 * aquifer gives each of its cells its own fluid level; where a cave crosses the border of two cells the water or lava
 * of the higher cell ends in a vertical face against the air of the lower one, and the native generator schedules a
 * fluid update there - in the game the sheet pours over the ledge and floods the passage below. Before any feature of a
 * chunk, an aquifer source below the ground that has air beside or under it becomes the rock it lies on: the pool keeps
 * a rim at its own level (a rimstone dam), the rest of it stays. Only fluid turns to rock, no air is made. Whether a
 * source has air beside or under it is read from the voids the noise left (CaveVoids), in this chunk and in its
 * neighbours: their decorations, made before or after this chunk's, do not change the answer - the air of a working or a
 * geode a neighbour had cut sealed a source, a lake or a lichen it had placed kept one open (code review 01.12). The rock
 * of the rim is taken from this chunk. Springs (single sources in a wall) are features of a later step and keep their
 * native rule. */
public final class CavePools {
    /** Blocks below the top of the solid ground (the ground of the drainage model) from which on fluid counts as
     * underground: rivers, lakes and the sea lie above it. */
    static final int BELOW_GROUND = 2;
    private static final int[] DX = {1, -1, 0, 0, 0}, DY = {0, 0, 0, 0, -1}, DZ = {0, 0, 1, -1, 0};
    private CavePools() { }

    public static void seal(WorldGenLevel level, ChunkAccess chunk, ChunkGenerator generator) {
        if (!(generator instanceof NoiseBasedChunkGenerator noise)) return;
        RandomState state = level.getLevel().getChunkSource().randomState();
        var field = HydrologyDensity.field(state, noise.generatorSettings().value());
        if (field == null) return;
        ChunkPos pos = chunk.getPos();
        int ox = pos.getMinBlockX(), oz = pos.getMinBlockZ(), minY = level.getMinY();
        // The ground of the drainage model, not the OCEAN_FLOOR_WG heightmap: that holds the crowns of the trees the
        // neighbours decorated before this chunk, and under a crown over a riffle the source of a step counted as
        // underground and turned to rock - the result depended on the order of generation (code review 30.11).
        int[] top = new int[256];
        for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++)
            top[z << 4 | x] = (int) Math.ceil(field.terrainAt(ox + x, oz + z)) - BELOW_GROUND;
        LevelChunkSection[] sections = chunk.getSections();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos(), q = new BlockPos.MutableBlockPos();
        Voids voids = new Voids(level, pos.x(), pos.z());
        for (int s = 0; s < sections.length; s++) {
            LevelChunkSection section = sections[s];
            if (section.hasOnlyAir()) continue;
            boolean hasFluid = section.maybeHas(b -> !b.getFluidState().isEmpty());
            boolean hasAir = section.maybeHas(BlockState::isAir);
            if (!hasFluid && !hasAir) continue;
            int sy = chunk.getSectionYFromSectionIndex(s) << 4;
            for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                int wy = sy + y;
                int topY = top[z << 4 | x];
                if (wy >= topY || wy <= minY) continue;
                BlockState b = section.getBlockState(x, y, z);
                if (hasFluid) {
                    FluidState f = b.getFluidState();
                    if (!f.isEmpty() && f.isSource() && b.getBlock() instanceof LiquidBlock) {
                        p.set(ox + x, wy, oz + z);
                        // Lava that the water of a neighbouring cell touches crusts over (obsidian, as in the game when they
                        // meet): the deep lava under the water of the aquifer cells at the bottom of the world.
                        if (f.is(net.minecraft.tags.FluidTags.LAVA) && touchesWater(level, p, q)) { level.setBlock(p, Blocks.OBSIDIAN.defaultBlockState(), 2); continue; }
                        // Water sitting in post-noise cave air (e.g. a CaveWater lake placed by an already-decorated
                        // neighbour chunk) is not a native aquifer source and must never be solidified.
                        if (voids.ownOpen(p)) continue;
                        if (!voids.open(p, q)) continue;
                        level.setBlock(p, rock(chunk, p, q, wy), 2);
                        continue;
                    }
                }
                // Remove strictly isolated 1x1x1 base-stone noise-interpolation speckles hanging in deep caves (all 26
                // neighbours air). Runs before features on immutable 3x3 post-noise terrain, so order-independent.
                // Reject supported cells before looking up the datapack tag. At y == 0
                // the supporting cell belongs to the preceding section.
                if (hasAir && wy < topY - 4 && wy > minY + 4
                        && airAt(level, chunk, section, voids, ox, oz, sy, x, y - 1, z, ox + x, wy - 1, oz + z, q)
                        && b.is(BlockTags.BASE_STONE_OVERWORLD)) {
                    int wx = ox + x, wz = oz + z;
                    if (isolatedAboveAir(level, chunk, section, voids, ox, oz, sy, x, y, z, wx, wy, wz, q)) {
                        level.setBlock(p.set(wx, wy, wz), Blocks.CAVE_AIR.defaultBlockState(), 2);
                    }
                }
            }
        }
    }

    /** Check the remaining 25 neighbours after the caller has verified air below. */
    private static boolean isolatedAboveAir(WorldGenLevel level, ChunkAccess chunk, LevelChunkSection section, Voids voids,
                                        int ox, int oz, int sy, int lx, int ly, int lz, int wx, int wy, int wz,
                                        BlockPos.MutableBlockPos q) {
        // Fast fail on vertical neighbours (almost all rock blocks sit on solid rock).
        if (!airAt(level, chunk, section, voids, ox, oz, sy, lx, ly + 1, lz, wx, wy + 1, wz, q)) return false;
        if (!airAt(level, chunk, section, voids, ox, oz, sy, lx + 1, ly, lz, wx + 1, wy, wz, q)) return false;
        if (!airAt(level, chunk, section, voids, ox, oz, sy, lx - 1, ly, lz, wx - 1, wy, wz, q)) return false;
        if (!airAt(level, chunk, section, voids, ox, oz, sy, lx, ly, lz + 1, wx, wy, wz + 1, q)) return false;
        if (!airAt(level, chunk, section, voids, ox, oz, sy, lx, ly, lz - 1, wx, wy, wz - 1, q)) return false;
        for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) <= 1) continue;
            if (!airAt(level, chunk, section, voids, ox, oz, sy, lx + dx, ly + dy, lz + dz, wx + dx, wy + dy, wz + dz, q)) return false;
        }
        return true;
    }

    private static boolean airAt(WorldGenLevel level, ChunkAccess chunk, LevelChunkSection section, Voids voids,
                                 int ox, int oz, int sy, int lx, int ly, int lz, int wx, int wy, int wz,
                                 BlockPos.MutableBlockPos q) {
        if ((lx | ly | lz) >= 0 && lx < 16 && ly < 16 && lz < 16) return section.getBlockState(lx, ly, lz).isAir();
        if (lx >= 0 && lx < 16 && lz >= 0 && lz < 16 && wy >= chunk.getMinY() && wy < chunk.getMinY() + chunk.getHeight()) {
            return chunk.getSection(chunk.getSectionIndex(wy)).getBlockState(lx, wy & 15, lz).isAir();
        }
        return voids.airAt(wx, wy, wz, q);
    }

    /** Whether a face neighbour of p (beside, above or below) holds water. */
    static boolean touchesWater(WorldGenLevel level, BlockPos p, BlockPos.MutableBlockPos q) {
        for (int d = 0; d < 6; d++) {
            q.setWithOffset(p, d == 0 ? 1 : d == 1 ? -1 : 0, d == 2 ? 1 : d == 3 ? -1 : 0, d == 4 ? 1 : d == 5 ? -1 : 0);
            if (level.getBlockState(q).getFluidState().is(net.minecraft.tags.FluidTags.WATER)) return true;
        }
        return false;
    }

    /** The air the noise left round a chunk being decorated (CaveVoids), or its blocks where the voids of a chunk are not
     * known (a chunk of an earlier build). */
    private static final class Voids {
        final WorldGenLevel level; final int cx, cz;
        final dev.freshgenerator.underground.CaveVoids.Snap[] snaps = new dev.freshgenerator.underground.CaveVoids.Snap[9];
        final boolean[] read = new boolean[9];
        Voids(WorldGenLevel level, int cx, int cz) { this.level = level; this.cx = cx; this.cz = cz; }
        /** Whether block p in this chunk was post-noise air (e.g. filled later by a neighbour's CaveWater lake). */
        boolean ownOpen(BlockPos p) {
            if (!read[4]) { read[4] = true; snaps[4] = dev.freshgenerator.underground.CaveVoids.get(level, cx, cz); }
            return snaps[4] != null && snaps[4].open(p.getX(), p.getY(), p.getZ());
        }
        boolean airAt(int x, int y, int z, BlockPos.MutableBlockPos q) {
            int i = (x >> 4) - cx + 1, j = (z >> 4) - cz + 1;
            if (i >= 0 && i < 3 && j >= 0 && j < 3) {
                int k = j * 3 + i;
                if (!read[k]) { read[k] = true; snaps[k] = dev.freshgenerator.underground.CaveVoids.get(level, cx - 1 + i, cz - 1 + j); }
                if (snaps[k] != null) return snaps[k].open(x, y, z);
            }
            return level.getBlockState(q.set(x, y, z)).isAir();
        }
        /** Whether the source at p has air beside or under it: there it would run out of its pool. */
        boolean open(BlockPos p, BlockPos.MutableBlockPos q) {
            for (int d = 0; d < DX.length; d++) {
                q.setWithOffset(p, DX[d], DY[d], DZ[d]);
                if (airAt(q.getX(), q.getY(), q.getZ(), q)) return true;
            }
            return false;
        }
    }

    /** The rock of the pool's bed: the stone under the source or beside it in this chunk, else the native rock of that
     * depth. Only base rock (stone, deepslate, tuff, granite, diorite, andesite) is copied - never an ore of the noise
     * veins; never a block of a neighbour, which its decoration may have changed. */
    static BlockState rock(ChunkAccess chunk, BlockPos p, BlockPos.MutableBlockPos q, int y) {
        int x0 = chunk.getPos().getMinBlockX(), z0 = chunk.getPos().getMinBlockZ();
        for (int d = DX.length - 1; d >= 0; d--) {
            q.setWithOffset(p, DX[d], DY[d], DZ[d]);
            if (q.getX() < x0 || q.getX() > x0 + 15 || q.getZ() < z0 || q.getZ() > z0 + 15 || q.getY() < chunk.getMinY()) continue;
            BlockState b = chunk.getBlockState(q);
            if (b.is(BlockTags.BASE_STONE_OVERWORLD)) return b;
        }
        return y < 0 ? Blocks.DEEPSLATE.defaultBlockState() : Blocks.STONE.defaultBlockState();
    }
}
