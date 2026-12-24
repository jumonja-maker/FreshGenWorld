package dev.freshgenerator.tree;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.feature.AbstractHugeMushroomFeature;
import net.minecraft.world.level.levelgen.feature.HugeRedMushroomFeature;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ChunkAccess;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.function.Function;

/** Resolve late cuts through foliage and changed vertical supports after all feature writers.
 * Never fill a mine, change an ore or synthesize a log to prop up an orphan. */
public final class VegetationSupport {
    private static final Direction[] FACES = Direction.values();

    private VegetationSupport() {}

    private static boolean floorPlant(BlockState s) {
        return s.is(Blocks.SHORT_GRASS) || s.is(Blocks.TALL_GRASS) || s.is(Blocks.FERN) || s.is(Blocks.LARGE_FERN)
                || s.is(Blocks.AZALEA) || s.is(Blocks.FLOWERING_AZALEA) || s.is(Blocks.MOSS_CARPET)
                || s.is(Blocks.DEAD_BUSH) || s.is(Blocks.BUSH) || s.is(Blocks.FIREFLY_BUSH)
                || s.is(Blocks.LEAF_LITTER) || s.is(Blocks.SMALL_DRIPLEAF)
                || s.is(Blocks.BIG_DRIPLEAF) || s.is(Blocks.BIG_DRIPLEAF_STEM)
                || s.is(Blocks.SNOW) || s.is(BlockTags.WOOL_CARPETS);
    }

    private static boolean candidate(BlockState s) {
        return !s.isAir() && (s.getBlock() instanceof LeavesBlock && !s.getValue(LeavesBlock.PERSISTENT)
                || s.hasProperty(BlockStateProperties.SNOWY) || clinging(s) || floorPlant(s));
    }

    private static boolean clinging(BlockState s) {
        return s.is(Blocks.VINE) || s.is(Blocks.PALE_MOSS_CARPET);
    }

    // Both vanilla blocks recompute every face on an UP notification. This keeps
    // supported hanging strands and any surviving faces of a partially cut vine.
    static BlockState clingingShape(WorldGenLevel area, BlockPos p, BlockState s, RandomSource random) {
        BlockPos above = p.above();
        return s.updateShape(area, area, p, Direction.UP, above, area.getBlockState(above), random);
    }

    private static boolean wood(BlockState s) {
        return s.getBlock() instanceof DynamicBranchBlock || s.is(BlockTags.PREVENTS_NEARBY_LEAF_DECAY);
    }

    /** The vanilla clearance test permits leaves. Check the actual footprint before the first
     * cap write so a mushroom can't cut a live crown or strand its outer leaf clusters. */
    public static boolean placeMushroom(AbstractHugeMushroomFeature mushroom, WorldGenLevel level,
                                        RandomSource random, BlockPos at) {
        int h = mushroom.getTreeHeight(random);
        var probe = new BlockPos.MutableBlockPos();
        if (!mushroom.isValidPosition(level, at, h, probe)
                || !mushroomClear(level, at, h, mushroom.foliageRadius(), mushroom instanceof HugeRedMushroomFeature))
            return false;
        mushroom.makeCap(level, random, at, h, probe);
        mushroom.placeTrunk(level, random, at, h, probe);
        return true;
    }

    static boolean mushroomClear(WorldGenLevel level, BlockPos at, int height, int radius, boolean red) {
        var probe = new BlockPos.MutableBlockPos();
        for (int dy = 0; dy <= height; dy++) {
            boolean top = dy == height;
            int r = top ? (red ? radius - 1 : radius) : red && dy >= height - 3 ? radius : 0;
            for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
                if (dx != 0 || dz != 0) {
                    boolean edgeX = Math.abs(dx) == r, edgeZ = Math.abs(dz) == r;
                    if (top ? (!red && edgeX && edgeZ) : edgeX == edgeZ) continue;
                }
                BlockState s = level.getBlockState(probe.setWithOffset(at, dx, dy, dz));
                if (wood(s) || s.getBlock() instanceof LeavesBlock) return false;
            }
        }
        return true;
    }

    /** A decreasing chain ending in actual wood proves support, even across a chunk boundary.
     * Failure to find one proves nothing: another crown, including persistent leaves, can support
     * this cell despite obsolete stored distances. Only then perform the exact bounded search. */
    static int distance(Function<BlockPos, BlockState> read, BlockPos p, int recorded, BlockPos.MutableBlockPos probe) {
        int x = p.getX(), y = p.getY(), z = p.getZ();
        if (recorded < LeavesBlock.DECAY_DISTANCE) {
            for (int d = recorded; d > 0; d--) {
                boolean next = false;
                for (Direction face : FACES) {
                    BlockState neighbor = read.apply(probe.set(x, y, z).move(face));
                    if (wood(neighbor)) return recorded - d + 1;
                    if (d > 1 && neighbor.hasProperty(LeavesBlock.DISTANCE)
                            && neighbor.getValue(LeavesBlock.DISTANCE) == d - 1) {
                        x = probe.getX();
                        y = probe.getY();
                        z = probe.getZ();
                        next = true;
                        break;
                    }
                }
                if (!next) break;
            }
        }
        var seen = new HashSet<BlockPos>();
        var frontier = new ArrayDeque<BlockPos>();
        seen.add(p.immutable());
        frontier.add(p);
        for (int d = 1; d < LeavesBlock.DECAY_DISTANCE && !frontier.isEmpty(); d++) {
            for (int count = frontier.size(); count > 0; count--) {
                BlockPos leaf = frontier.removeFirst();
                for (Direction face : FACES) {
                    probe.setWithOffset(leaf, face);
                    if (seen.contains(probe)) continue;
                    BlockState neighbor = read.apply(probe);
                    if (wood(neighbor)) return d;
                    if (d + 1 < LeavesBlock.DECAY_DISTANCE && neighbor.hasProperty(LeavesBlock.DISTANCE)) {
                        BlockPos next = probe.immutable();
                        seen.add(next);
                        frontier.addLast(next);
                    }
                }
            }
        }
        return LeavesBlock.DECAY_DISTANCE;
    }

    public static void finish(ChunkAccess center, WorldGenLevel area) {
        int cx = center.getPos().x(), cz = center.getPos().z();
        Function<BlockPos, BlockState> read = p -> (p.getX() >> 4) == cx && (p.getZ() >> 4) == cz
                ? center.getBlockState(p) : area.getBlockState(p);
        var probe = new BlockPos.MutableBlockPos();
        var changed = new ArrayDeque<BlockPos>();
        // Don't modify a palette during traversal. Queue mismatches only, not the whole canopy.
        center.findBlocks(VegetationSupport::candidate, (p, s) -> {
            if (s.getBlock() instanceof LeavesBlock) {
                int recorded = s.getValue(LeavesBlock.DISTANCE);
                if (recorded == LeavesBlock.DECAY_DISTANCE || distance(read, p, recorded, probe) != recorded)
                    changed.add(p.immutable());
            } else if (clinging(s)) {
                if (clingingShape(area, p, s, area.getRandom()) != s) changed.add(p.immutable());
            } else if (s.hasProperty(BlockStateProperties.SNOWY)
                    ? s.getValue(BlockStateProperties.SNOWY) != read.apply(probe.setWithOffset(p, Direction.UP)).is(BlockTags.SNOW)
                    : !s.canSurvive(area, p)) changed.add(p.immutable());
        });
        while (!changed.isEmpty()) {
            BlockPos p = changed.removeFirst();
            BlockState s = center.getBlockState(p);
            if (!candidate(s)) continue;
            BlockState next;
            if (s.getBlock() instanceof LeavesBlock) {
                int d = distance(read, p, s.getValue(LeavesBlock.DISTANCE), probe);
                next = d < LeavesBlock.DECAY_DISTANCE ? s.setValue(LeavesBlock.DISTANCE, d)
                        : s.getFluidState().createLegacyBlock();
            } else if (clinging(s)) {
                next = clingingShape(area, p, s, area.getRandom());
            } else if (s.hasProperty(BlockStateProperties.SNOWY)) {
                next = s.setValue(BlockStateProperties.SNOWY, center.getBlockState(p.above()).is(BlockTags.SNOW));
            } else {
                if (s.canSurvive(area, p)) continue;
                next = s.getFluidState().createLegacyBlock();
            }
            if (s == next) continue;
            center.setBlockState(p, next, 2);
            if (s.getBlock() != next.getBlock()) {
                // Both halves of a plant, and every dependent segment of a dripleaf.
                changed.add(p.above());
                changed.add(p.below());
                if (s.getBlock() instanceof LeavesBlock) {
                    for (Direction side : Direction.Plane.HORIZONTAL) {
                        probe.setWithOffset(p, side);
                        if ((probe.getX() >> 4) == cx && (probe.getZ() >> 4) == cz
                                && clinging(center.getBlockState(probe))) changed.add(probe.immutable());
                    }
                }
            } else if (s.is(Blocks.VINE)) {
                // Losing just one face can remove the only support of the vine below.
                changed.add(p.below());
            }
        }
    }
}
