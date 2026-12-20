package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroModel;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;

import java.util.Set;

/** Level small, sealed depressions on sandy beaches before aquatic plants are placed. */
public final class BeachHollows {
    private static final int SEA = HydroModel.SEA_WATER, DEPTH = 3, AREA = 64;
    private final long[] queue = new long[AREA];
    private final LongOpenHashSet seen = new LongOpenHashSet(AREA * 2);
    private final boolean[] checked = new boolean[256];
    private final HydroField.Column column = new HydroField.Column();
    private int count;

    public static void apply(ChunkAccess chunk, RandomState state, NoiseGeneratorSettings settings,
                             Set<Holder<Biome>> biomes) {
        if (settings.seaLevel() != SEA + 1) return;
        for (var biome : biomes) if (biome.is(Biomes.BEACH)) {
            var field = HydrologyDensity.field(state, settings);
            if (field != null) scan(chunk, field);
            return;
        }
    }

    private static void scan(ChunkAccess chunk, HydroField field) {
        int x0 = chunk.getPos().getMinBlockX(), z0 = chunk.getPos().getMinBlockZ();
        var pos = new BlockPos.MutableBlockPos();
        BeachHollows search = null;
        for (int i = 0; i < 256; i++) {
            if (search != null && search.checked[i]) continue;
            int x = x0 + (i & 15), z = z0 + (i >> 4);
            if (floor(chunk, pos, x, z) == SEA) continue;
            if (search == null) search = new BeachHollows();
            boolean closed = search.closed(field, x, z);
            for (int j = 0; j < search.count; j++) {
                int px = BlockPos.getX(search.queue[j]), pz = BlockPos.getZ(search.queue[j]);
                if ((px >> 4) != (x0 >> 4) || (pz >> 4) != (z0 >> 4)) continue;
                search.checked[(pz - z0) * 16 + px - x0] = true;
                if (!closed) continue;
                int bottom = floor(chunk, pos, px, pz);
                for (int y = bottom + 1; y <= SEA; y++)
                    chunk.setBlockState(pos.set(px, y, pz), Blocks.SAND.defaultBlockState());
            }
        }
    }

    private static int floor(ChunkAccess chunk, BlockPos.MutableBlockPos pos, int x, int z) {
        for (int y = SEA; y >= SEA - DEPTH; y--) {
            var block = chunk.getBlockState(pos.set(x, y, z));
            if (block.is(Blocks.SAND) || block.is(Blocks.GRAVEL))
                return y < SEA && chunk.getBlockState(pos.set(x, SEA + 1, z)).isAir() ? y : SEA;
            if (!block.is(Blocks.WATER) || !block.getFluidState().isSource()) break;
        }
        return SEA;
    }

    // Trace the immutable sea-level contour across chunk borders. Never read a neighbour's
    // partially decorated blocks. An open channel, deep water or a larger basin vetoes the fill.
    boolean closed(HydroField field, int x, int z) {
        seen.clear();
        count = 0;
        if (!visit(field, x, z) || count == 0) return false;
        for (int i = 0; i < count; i++) {
            int px = BlockPos.getX(queue[i]), pz = BlockPos.getZ(queue[i]);
            if (!visit(field, px + 1, pz) || !visit(field, px - 1, pz)
                    || !visit(field, px, pz + 1) || !visit(field, px, pz - 1)) return false;
        }
        return true;
    }

    private boolean visit(HydroField field, int x, int z) {
        long key = BlockPos.asLong(x, SEA, z);
        if (!seen.add(key)) return true;
        field.column(x, z, column);
        if (column.kind != HydroField.NONE || column.seaFree || column.wetDistance <= 2) return false;
        if (column.terrain > SEA) return column.terrain <= SEA + 2;
        if (column.terrain <= SEA - DEPTH || count == AREA) return false;
        queue[count++] = key;
        return true;
    }
}
