package dev.freshgenerator.tree;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.LoggerFactory;

/** Ordered growth and collapse writes. The existing tree's soil is the commit point. */
final class TreeWrites {
    private TreeWrites() {}

    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;

    // A setBlock callback can throw after changing the block. During the two writes to this
    // exact root only, defer both removal hooks until we know whether it survived rollback.
    private static final ScopedValue<SoilWrite> ACTIVE = ScopedValue.newInstance();
    private static final class SoilWrite {
        final WorldGenLevel level;
        final BlockPos pos;
        Consumer<BlockPos> cleanup;

        SoilWrite(WorldGenLevel level, BlockPos pos) {
            this.level = level;
            this.pos = pos.immutable();
        }
        boolean set(BlockState state) {
            return ScopedValue.where(ACTIVE, this).call(() -> level.setBlock(pos, state, FLAGS));
        }
    }

    static void afterRemoval(WorldGenLevel level, BlockPos pos, Consumer<BlockPos> cleanup) {
        var current = ACTIVE.isBound() ? ACTIVE.get() : null;
        if (current != null && current.level == level && current.pos.equals(pos)) current.cleanup = cleanup;
        else cleanup.accept(pos);
    }

    interface Origins {
        WoodFamily read(BlockPos p);
        boolean write(BlockPos p, WoodFamily timber);
    }

    private static boolean dark(BlockState s) {
        return s.getBlock() instanceof DynamicBranchBlock b && b.family() == WoodFamily.DARK_OAK;
    }

    /** Origins exist only on the live server. A non-null fallenFamily identifies a collapse,
     * including a dark oak with no stored override. */
    static boolean commit(WorldGenLevel level, LinkedHashMap<BlockPos,BlockState> writes,
                          Function<BlockPos,BlockState> before, Origins origins, WoodFamily fallenFamily) {
        HashMap<BlockPos,WoodFamily> saved = null;
        ArrayList<BlockPos> shedPos = null;
        ArrayList<Block> shedOld = null;
        int done = 0;
        boolean complete = false;
        SoilWrite soil = null;
        try {
            for (var e : writes.entrySet()) {
                var p = e.getKey();
                var old = before.apply(p);
                var next = e.getValue();
                if (level.getBlockState(p) != old) return false;
                WoodFamily original = null;
                if (origins != null && dark(old)) {
                    if (saved == null) saved = new HashMap<>();
                    original = origins.read(p);
                    saved.put(p, original);
                }
                done++;
                if (old != next) {
                    if (origins != null && fallenFamily == null && next.isAir()) {
                        if (shedPos == null) { shedPos = new ArrayList<>(); shedOld = new ArrayList<>(); }
                        shedPos.add(p);
                        shedOld.add(old.getBlock());
                    }
                    if (old.getBlock() instanceof DynamicRootySoilBlock) {
                        soil = new SoilWrite(level, p);
                        if (!soil.set(next) || level.getBlockState(p) != next) return false;
                    } else if (!level.setBlock(p, next, FLAGS)) return false;
                }
                if (origins != null && dark(next)) {
                    WoodFamily timber = fallenFamily != null ? fallenFamily : original;
                    if (timber != null && (level.getBlockState(p) != next || !origins.write(p, timber))) return false;
                }
            }
            complete = true;
            if (shedPos != null) {
                BlockState air = Blocks.AIR.defaultBlockState();
                ServerLevel sl = level instanceof ServerLevel s ? s : null;
                for (int i = 0; i < shedPos.size(); i++) {
                    BlockPos p = shedPos.get(i);
                    air.updateNeighbourShapes(level, p, Block.UPDATE_CLIENTS);
                    if (sl != null) sl.updateNeighborsAt(p, shedOld.get(i));
                }
            }
            return true;
        } finally {
            try {
                if (!complete) restore(level,writes,before,origins,saved,done,soil);
            } finally {
                if (soil != null && soil.cleanup != null && level.getBlockState(soil.pos) != before.apply(soil.pos))
                    soil.cleanup.accept(soil.pos);
            }
        }
    }

    private static void restore(WorldGenLevel level, LinkedHashMap<BlockPos,BlockState> writes,
                                Function<BlockPos,BlockState> before, Origins origins,
                                HashMap<BlockPos,WoodFamily> saved, int done, SoilWrite soil) {
        for (var e : writes.entrySet()) {
            if (done-- <= 0) break;
            var p = e.getKey();
            var old = before.apply(p);
            var now = level.getBlockState(p);
            if (now != old && now == e.getValue()) {
                if (soil != null && soil.pos.equals(p)) soil.set(old);
                else level.setBlock(p, old, FLAGS);
            }
            if (level.getBlockState(p) != old
                    || (saved != null && saved.containsKey(p) && !origins.write(p, saved.get(p))))
                LoggerFactory.getLogger("FreshGenerator").warn("Could not restore tree block or timber at {}", p);
        }
    }
}
