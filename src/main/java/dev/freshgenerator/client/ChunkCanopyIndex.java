package dev.freshgenerator.client;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.random.RandomGenerator;

/**
 * Lazy per-chunk index of actual exposed natural canopy columns across all loaded chunks.
 * Scans each loaded chunk once (~12 us via MOTION_BLOCKING heightmap) so long-range leaf fall
 * hits real trees immediately instead of wasting probes on ocean, plains, or rock.
 */
final class ChunkCanopyIndex {
    private static final int REFRESH_TICKS = 400;
    private static final Entry EMPTY = new Entry(new byte[0], new short[0], 0, 0L);

    private final Long2ObjectOpenHashMap<Entry> entries = new Long2ObjectOpenHashMap<>(512);
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private final byte[] scratchXZ = new byte[256];
    private final short[] scratchY = new short[256];
    private ClientLevel level;

    static final class Entry {
        final byte[] xz;   // packed (dx << 4) | dz
        final short[] topY;
        int count;
        final long builtTick;

        Entry(byte[] xz, short[] topY, int count, long builtTick) {
            this.xz = xz;
            this.topY = topY;
            this.count = count;
            this.builtTick = builtTick;
        }

        void removeAt(int index) {
            int last = count - 1;
            if (index < 0 || index > last) return;
            if (index != last) {
                xz[index] = xz[last];
                topY[index] = topY[last];
            }
            count = last;
        }
    }

    /** Result slot reused across probes to avoid per-probe allocations. */
    static final class Pick {
        int x, topY, z, entryIndex;
        Entry entry;
    }

    void bind(ClientLevel level) {
        if (this.level != level) {
            entries.clear();
            this.level = level;
        }
    }

    void clear() {
        entries.clear();
        level = null;
    }

    void unload(ChunkPos pos) {
        entries.remove(pos.pack());
    }

    /**
     * Picks a real canopy column inside chunk {@code (cx, cz)}, building the chunk's index lazily if needed.
     * Returns {@code false} if the chunk is unloaded or contains no natural foliage.
     */
    boolean pickColumn(ClientLevel lvl, int cx, int cz, long nowTick, boolean allowRefresh, RandomGenerator rng, Pick out) {
        bind(lvl);
        long key = ChunkPos.pack(cx, cz);
        Entry e = entries.get(key);
        if (e == null || (allowRefresh && nowTick - e.builtTick >= REFRESH_TICKS)) {
            LevelChunk chunk = lvl.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
            if (chunk == null) {
                if (e != null) entries.remove(key);
                return false;
            }
            e = build(chunk, cx, cz, nowTick);
            entries.put(key, e);
        }
        if (e.count <= 0) return false;
        int idx = rng.nextInt(e.count);
        int packed = e.xz[idx] & 0xFF;
        out.x = (cx << 4) + (packed >>> 4);
        out.z = (cz << 4) + (packed & 15);
        out.topY = e.topY[idx];
        out.entry = e;
        out.entryIndex = idx;
        return true;
    }

    /** Returns canopy density fraction [0..1] of chunk (cx, cz), building lazily if loaded. */
    int canopyCount(ClientLevel lvl, int cx, int cz, long nowTick) {
        bind(lvl);
        long key = ChunkPos.pack(cx, cz);
        Entry e = entries.get(key);
        if (e == null) {
            LevelChunk chunk = lvl.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
            if (chunk == null) return 0;
            e = build(chunk, cx, cz, nowTick);
            entries.put(key, e);
        }
        return e.count;
    }

    private Entry build(LevelChunk chunk, int cx, int cz, long nowTick) {
        int baseX = cx << 4, baseZ = cz << 4;
        int minY = chunk.getMinY();
        int n = 0;
        for (int dz = 0; dz < 16; dz++) {
            int z = baseZ + dz;
            for (int dx = 0; dx < 16; dx++) {
                int x = baseX + dx;
                int top = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
                if (top < minY) continue;
                BlockState st = chunk.getBlockState(cursor.set(x, top, z));
                int leafY = top;
                if (LeafVisualProfile.natural(st) == null) {
                    if (st.is(Blocks.SNOW) && top - 1 >= minY
                            && LeafVisualProfile.natural(chunk.getBlockState(cursor.set(x, top - 1, z))) != null) {
                        leafY = top - 1;
                    } else {
                        continue;
                    }
                }
                scratchXZ[n] = (byte) ((dx << 4) | dz);
                scratchY[n] = (short) leafY;
                n++;
            }
        }
        if (n == 0) return new Entry(EMPTY.xz, EMPTY.topY, 0, nowTick);
        byte[] xz = new byte[n];
        short[] ty = new short[n];
        System.arraycopy(scratchXZ, 0, xz, 0, n);
        System.arraycopy(scratchY, 0, ty, 0, n);
        return new Entry(xz, ty, n, nowTick);
    }
}
