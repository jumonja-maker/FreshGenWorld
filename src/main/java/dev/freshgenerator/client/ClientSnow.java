package dev.freshgenerator.client;

import dev.freshgenerator.climate.SnowCover;
import dev.freshgenerator.climate.SnowLinePayload;
import dev.freshgenerator.core.SnowLine;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

import java.util.Map;
import java.util.WeakHashMap;

/** The snow line corners the server sent for the loaded chunks of a client level (SnowLinePayload): the zone temperature
 * of a column, bilinear between the corners of its chunk - the same values the server decides with. NaN for a chunk
 * without data (a server without the mod, another dimension): the native weather there. */
final class ClientSnow implements SnowCover.Field {
    private static final Map<Level, ClientSnow> LEVELS = new WeakHashMap<>();
    private static volatile Level lastLevel;
    private static volatile ClientSnow lastSnow;
    private final Long2ObjectOpenHashMap<float[]> chunks = new Long2ObjectOpenHashMap<>(256);
    private long lastChunkKey = Long.MIN_VALUE;
    private float[] lastCorners;
    private volatile int coolingPercent = 100;
    private volatile int snowOffsetBlocks = 0;

    static ClientSnow of(Level level) {
        if (!(level instanceof ClientLevel)) return null;
        if (level == lastLevel) {
            ClientSnow cached = lastSnow;
            if (cached != null) return cached;
        }
        synchronized (LEVELS) {
            ClientSnow s = LEVELS.computeIfAbsent(level, l -> new ClientSnow());
            lastLevel = level;
            lastSnow = s;
            return s;
        }
    }

    synchronized void put(SnowLinePayload p) {
        long key = ChunkPos.pack(p.cx(), p.cz());
        float[] corners = new float[]{p.t00(), p.t10(), p.t01(), p.t11()};
        chunks.put(key, corners);
        if (key == lastChunkKey) lastCorners = corners;
        this.coolingPercent = p.coolingPercent();
        this.snowOffsetBlocks = p.snowOffsetBlocks();
    }

    @Override public double coolingFactor() { return coolingPercent / 100.0; }
    @Override public int snowOffsetBlocks() { return snowOffsetBlocks; }

    synchronized void remove(ChunkPos pos) {
        long key = pos.pack();
        chunks.remove(key);
        if (key == lastChunkKey) {
            lastChunkKey = Long.MIN_VALUE;
            lastCorners = null;
        }
    }

    static void clearAll() {
        lastLevel = null;
        lastSnow = null;
        synchronized (LEVELS) {
            for (ClientSnow s : LEVELS.values()) {
                synchronized (s) {
                    s.chunks.clear();
                    s.lastChunkKey = Long.MIN_VALUE;
                    s.lastCorners = null;
                }
            }
            LEVELS.clear();
        }
    }

    @Override public double temperature(int x, int z) {
        long key = ChunkPos.pack(x >> 4, z >> 4);
        float[] c;
        synchronized (this) {
            if (key == lastChunkKey) {
                c = lastCorners;
            } else {
                c = chunks.get(key);
                lastChunkKey = key;
                lastCorners = c;
            }
        }
        return c == null ? Double.NaN : SnowLine.bilinear(c[0], c[1], c[2], c[3], x, z);
    }
}
