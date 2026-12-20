package dev.freshgenerator.underground;

import dev.freshgenerator.core.hydro.HydroModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.AmethystClusterBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.material.Fluids;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;

/** Water can enter a geode through a crack in the seabed. A normal fluid tick
 * would leave a falling sheet over a pocket of dry air. Only fill the cavity
 * opened by this placement, after checking every face against the live world. */
public final class FloodedGeode {
    private static final int SEA = HydroModel.SEA_WATER;
    // Keep at most one extra position so oversized modded features fail closed.
    private static final int LIMIT = 4096;
    private static final Direction[] DIRECTIONS = Direction.values();
    private final Set<BlockPos> carved = new HashSet<>();

    public void note(BlockPos p) {
        if (carved.size() <= LIMIT) carved.add(p.immutable());
    }

    // The FEATURES step grants a one-chunk write radius. Never read beyond it.
    private static boolean inside(WorldGenLevel level, ChunkPos center, BlockPos p) {
        return Math.abs((p.getX() >> 4) - center.x()) <= 1 && Math.abs((p.getZ() >> 4) - center.z()) <= 1
                && level.hasChunk(p.getX() >> 4, p.getZ() >> 4);
    }

    private static boolean interior(BlockState state) {
        return state.is(Blocks.AIR) || state.getBlock() instanceof AmethystClusterBlock
                && state.hasProperty(BlockStateProperties.WATERLOGGED);
    }

    private static boolean openSea(WorldGenLevel level, BlockPos p) {
        if (!level.getBiome(p.getX(), SEA, p.getZ()).is(BiomeTags.IS_OCEAN)) return false;
        var q = new BlockPos.MutableBlockPos();
        for (int y = p.getY(); y <= SEA; y++) {
            var f = level.getBlockState(q.set(p.getX(), y, p.getZ())).getFluidState();
            if (!f.is(Fluids.WATER) || !f.isSource()) return false;
        }
        return true;
    }

    public void finish(WorldGenLevel level, ChunkPos center) {
        if (carved.isEmpty() || carved.size() > LIMIT) return;
        for (BlockPos p : carved) if (!inside(level, center, p) || !level.isInsideBuildHeight(p)) return;
        var seen = new HashSet<BlockPos>();
        var queue = new ArrayDeque<BlockPos>();
        var volume = new HashSet<BlockPos>();
        for (BlockPos seed : carved) {
            if (!seen.add(seed) || !interior(level.getBlockState(seed))) continue;
            volume.clear();
            queue.add(seed);
            boolean closed = true, ocean = false, lining = false;
            while (!queue.isEmpty()) {
                BlockPos p = queue.removeFirst();
                volume.add(p);
                if (p.getY() >= SEA || !level.ensureCanWrite(p)) closed = false;
                for (Direction side : DIRECTIONS) {
                    BlockPos q = p.relative(side);
                    if (!inside(level, center, q) || !level.isInsideBuildHeight(q)) {
                        closed = false;
                        continue;
                    }
                    var other = level.getBlockState(q);
                    if (carved.contains(q) && interior(other)) {
                        if (seen.add(q)) queue.add(q);
                    } else if (other.is(Blocks.WATER) && other.getFluidState().isSource()) {
                        if (!ocean && q.getY() <= SEA && openSea(level, q)) ocean = true;
                    } else if (other.is(Blocks.AMETHYST_BLOCK) || other.is(Blocks.BUDDING_AMETHYST)) {
                        lining = true;
                    } else if (!other.getFluidState().isEmpty() || other.hasBlockEntity() || !other.isCollisionShapeFullBlock(level, q)) {
                        closed = false;
                    }
                }
            }
            if (!closed || !ocean || !lining) continue;
            // A real cave mouth, foreign air or a truncated shell disqualifies
            // the entire component. Ignore saved neighbours even if visible.
            for (BlockPos p : volume) {
                var chunk = level.getChunk(p.getX() >> 4, p.getZ() >> 4);
                if (!(chunk instanceof ProtoChunk) || chunk instanceof ImposterProtoChunk) {
                    closed = false;
                    break;
                }
            }
            if (!closed) continue;
            for (BlockPos p : volume) {
                var state = level.getBlockState(p);
                level.setBlock(p, state.isAir() ? Blocks.WATER.defaultBlockState()
                        : state.setValue(BlockStateProperties.WATERLOGGED, true), 2);
            }
        }
    }
}
