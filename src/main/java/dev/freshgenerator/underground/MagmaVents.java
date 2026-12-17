package dev.freshgenerator.underground;

import java.util.Arrays;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SpeleothemBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import static dev.freshgenerator.underground.CaveDecor.noise;
import static dev.freshgenerator.underground.CaveDecor.unit;

/** Late deposits on the exposed hot rock. Retain the faces found by dress, then read the
 * actual heat sources after every channel and vein in this chunk has been placed. */
final class MagmaVents {
    private final WorldGenLevel level;
    private final ChunkAccess chunk;
    private final long seed;
    private final int x0, z0;
    private final List<BoundingBox> boxes;
    private final BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
    private int[] faces = new int[128];
    private int size;

    MagmaVents(WorldGenLevel level, long seed, int x0, int z0, List<BoundingBox> boxes) {
        this(level, null, seed, x0, z0, boxes);
    }

    MagmaVents(WorldGenLevel level, ChunkAccess chunk, long seed, int x0, int z0, List<BoundingBox> boxes) {
        this.level = level;
        this.chunk = chunk;
        this.seed = seed;
        this.x0 = x0;
        this.z0 = z0;
        this.boxes = boxes;
    }

    void exposed(int lx, int y, int lz, boolean floor, boolean roof) {
        if (size == faces.length) faces = Arrays.copyOf(faces, size * 2);
        faces[size++] = (y << 10) | (roof ? 512 : 0) | (floor ? 256 : 0) | (lz << 4) | lx;
    }

    void finish(int[] dry, List<IceLavaCraters.Crater> craters) {
        boolean[] hotSec = null;
        if (chunk != null) {
            int count = chunk.getSectionsCount();
            hotSec = new boolean[count];
            for (int si = 0; si < count; si++) {
                var sec = chunk.getSection(si);
                hotSec[si] = !sec.hasOnlyAir() && sec.maybeHas(MagmaVents::hot);
            }
        }
        for (int i = 0; i < size; i++) {
            int c = faces[i], x = x0 + (c & 15), z = z0 + ((c >> 4) & 15), y = c >> 10;
            if ((!boxes.isEmpty() && CaveWater.nearPiece(boxes, x, y - 6, y + 4, z))
                    || (!craters.isEmpty() && IceCraterDecor.thermal(craters, x, y, z))) continue;
            BlockState rock = get(x, y, z);
            if (!host(rock) && !rock.is(Blocks.MAGMA_BLOCK)) continue;
            boolean floor = (c & 256) != 0 && get(x, y + 1, z).isAir();
            boolean roof = (c & 512) != 0 && get(x, y - 1, z).isAir();
            double u = unit(seed ^ 0x1C380L, x, y, z);
            if (floor && u < 0.22 && noise(seed, 24, x, z, 19) > 0.30 && lavaBeside(x, y, z)) {
                // Replace the crust, never the fluid. Both kinds of glass retain full faces.
                put(x, y, z, y < -95 && u < 0.006 ? Blocks.CRYING_OBSIDIAN.defaultBlockState()
                        : Blocks.OBSIDIAN.defaultBlockState());
                continue;
            }
            if (rock.is(Blocks.MAGMA_BLOCK)) continue;
            if (roof && rock.is(Blocks.BASALT) && u < 0.02 && organ(x, y, z, craters)) continue;
            if (u < 0.78 && sectionHasHeat(hotSec, y)) {
                double heat = ventField(seed, x, y, z);
                if (heat > 0.42 && heated(x, y, z)) {
                    BlockState sulfur = heat > 0.65 && u < 0.25 ? Blocks.POTENT_SULFUR.defaultBlockState()
                            : Blocks.SULFUR.defaultBlockState();
                    if (put(x, y, z, sulfur) && (floor || roof) && unit(seed ^ 0xFA721L, x, y, z) < 0.44) {
                        // In 26.4 a spike is a vertical speleothem. A wall alone cannot support one.
                        int step = floor ? 1 : -1;
                        if (clearRun(x, y, z, step, 4))
                            put(x, y + step, z, Blocks.SULFUR_SPIKE.defaultBlockState()
                                    .setValue(SpeleothemBlock.TIP_DIRECTION, floor ? Direction.UP : Direction.DOWN));
                    }
                    continue;
                }
            }
            int depth = dry[c & 255] - CaveDressing.HEAT - y;
            if (!floor && depth >= 0 && depth < 10 && u < 0.38
                    && noise(seed, 27, x + 0.8 * y, z - 0.4 * y, 12) > 0.35)
                put(x, y, z, u < 0.13 ? Blocks.CALCITE.defaultBlockState() : Blocks.TUFF.defaultBlockState());
        }
    }

    private boolean sectionHasHeat(boolean[] hotSec, int y) {
        if (hotSec == null) return true;
        int minY = chunk.getMinY(), maxY = minY + chunk.getHeight() - 1;
        int lo = chunk.getSectionIndex(Math.max(minY, y - 5));
        int hi = chunk.getSectionIndex(Math.min(maxY, y + 5));
        for (int s = lo; s <= hi; s++) if (hotSec[s]) return true;
        return false;
    }

    // The inclined fracture field biases a chamber. Local outlets dominate so one trough
    // of the long wave cannot suppress all vents in a whole, otherwise hot chamber.
    static double ventField(long seed, int x, int y, int z) {
        return 1.10 * noise(seed, 25, x + 0.63 * y, z - 0.77 * y, 36)
                + 2.0 * noise(seed, 26, x - y, z + y, 7);
    }

    private boolean inside(int x, int z) { return ((x - x0) | (z - z0)) >>> 4 == 0; }
    private BlockState get(int x, int y, int z) {
        if (chunk != null && inside(x, z)) {
            int minY = chunk.getMinY();
            if (y < minY || y >= minY + chunk.getHeight()) return Blocks.AIR.defaultBlockState();
            return chunk.getSection(chunk.getSectionIndex(y)).getBlockState(x & 15, y & 15, z & 15);
        }
        return level.getBlockState(at.set(x, y, z));
    }
    private boolean put(int x, int y, int z, BlockState state) {
        at.set(x, y, z);
        return state.canSurvive(level, at) && level.setBlock(at, state, 2);
    }
    private static boolean host(BlockState s) {
        return s.is(Blocks.BASALT) || s.is(Blocks.SMOOTH_BASALT) || s.is(Blocks.BLACKSTONE)
                || s.is(BlockTags.BASE_STONE_OVERWORLD);
    }

    private boolean lavaBeside(int x, int y, int z) {
        return inside(x - 1, z) && get(x - 1, y, z).is(Blocks.LAVA)
                || inside(x + 1, z) && get(x + 1, y, z).is(Blocks.LAVA)
                || inside(x, z - 1) && get(x, y, z - 1).is(Blocks.LAVA)
                || inside(x, z + 1) && get(x, y, z + 1).is(Blocks.LAVA);
    }

    private static boolean hot(BlockState s) { return s.is(Blocks.MAGMA_BLOCK) || s.is(Blocks.LAVA); }

    private boolean heated(int x, int y, int z) {
        for (int d = 1; d <= 5; d++) {
            if (hot(get(x, y - d, z)) || hot(get(x, y + d, z))
                    || inside(x - d, z) && hot(get(x - d, y, z))
                    || inside(x + d, z) && hot(get(x + d, y, z))
                    || inside(x, z - d) && hot(get(x, y, z - d))
                    || inside(x, z + d) && hot(get(x, y, z + d))) return true;
        }
        // A vein one step down and to the side also heats the ledge. Limit diagonals
        // to two steps (four blocks by faces) and keep every read in the same chunk.
        for (int d = 1; d <= 2; d++) for (int s = -d; s <= d; s += 2 * d) {
            if (inside(x + s, z) && (hot(get(x + s, y - d, z)) || hot(get(x + s, y + d, z)))
                    || inside(x, z + s) && (hot(get(x, y - d, z + s)) || hot(get(x, y + d, z + s)))
                    || inside(x + s, z - d) && hot(get(x + s, y, z - d))
                    || inside(x + s, z + d) && hot(get(x + s, y, z + d))) return true;
        }
        return false;
    }

    private boolean clearRun(int x, int y, int z, int step, int count) {
        for (int i = 1; i <= count; i++) if (!get(x, y + step * i, z).isAir()) return false;
        return true;
    }

    /** Bundles at a high basalt vault, following one block of variation in the local ceiling.
     * Each pendant is rooted in its own piece of rock, never suspended from a neighbouring one. */
    private boolean organ(int x, int y, int z, List<IceLavaCraters.Crater> craters) {
        if (!clearRun(x, y, z, -1, 7)) return false;
        int start = (int) (unit(seed ^ 0xA401, x, y, z) * 4);
        int count = 1 + (int) (unit(seed ^ 0xA402, x, y, z) * 3);
        boolean paired = false;
        for (int i = 0; i < 4 && count > 0; i++) {
            int dir = (start + i) & 3;
            int bx = x + (dir == 0 ? 1 : dir == 2 ? -1 : 0);
            int bz = z + (dir == 1 ? 1 : dir == 3 ? -1 : 0);
            if (!inside(bx, bz) || (!boxes.isEmpty() && CaveWater.nearPiece(boxes, bx, y - 9, y + 1, bz))) continue;
            int by = get(bx, y, bz).isAir() ? y + 1 : get(bx, y - 1, bz).isAir() ? y : y - 1;
            if (!craters.isEmpty() && IceCraterDecor.thermal(craters, bx, by, bz)) continue;
            BlockState anchor = get(bx, by, bz);
            if (!anchor.is(Blocks.BASALT) && !anchor.is(Blocks.SMOOTH_BASALT) || !clearRun(bx, by, bz, -1, 7)) continue;
            pendant(bx, by, bz, 1 + (int) (unit(seed ^ 0xA403, bx, by, bz) * 3));
            if (host(get(bx, by - 8, bz)) && unit(seed ^ 0xA404, bx, by, bz) < 0.25)
                put(bx, by - 7, bz, Blocks.BLACKSTONE_SLAB.defaultBlockState());
            count--;
            paired = true;
        }
        if (paired) pendant(x, y, z, 4);
        return paired;
    }

    private void pendant(int x, int y, int z, int length) {
        for (int i = 1; i <= length; i++) if (!put(x, y - i, z, Blocks.BASALT.defaultBlockState())) break;
    }
}
