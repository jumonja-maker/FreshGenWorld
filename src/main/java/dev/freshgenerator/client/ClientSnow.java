package dev.freshgenerator.client;

import dev.freshgenerator.climate.SnowCover;
import dev.freshgenerator.climate.SnowLinePayload;
import dev.freshgenerator.core.SnowLine;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/** The snow line corners the server sent for the loaded chunks of a client level (SnowLinePayload): the zone temperature
 * of a column, bilinear between the corners of its chunk - the same values the server decides with. NaN for a chunk
 * without data (a server without the mod, another dimension): the native weather there. */
final class ClientSnow implements SnowCover.Field {
    private static final Map<Level, ClientSnow> LEVELS = new WeakHashMap<>();
    private final Map<Long, float[]> chunks = new ConcurrentHashMap<>();

    static ClientSnow of(Level level) {
        if (!(level instanceof ClientLevel)) return null;
        synchronized (LEVELS) { return LEVELS.computeIfAbsent(level, l -> new ClientSnow()); }
    }

    void put(SnowLinePayload p) { chunks.put(ChunkPos.pack(p.cx(), p.cz()), new float[]{p.t00(), p.t10(), p.t01(), p.t11()}); }
    void remove(ChunkPos pos) { chunks.remove(pos.pack()); }

    static void clearAll() {
        synchronized (LEVELS) {
            for (ClientSnow s : LEVELS.values()) s.chunks.clear();
            LEVELS.clear();
        }
    }

    @Override public double temperature(int x, int z) {
        float[] c = chunks.get(ChunkPos.pack(x >> 4, z >> 4));
        return c == null ? Double.NaN : SnowLine.bilinear(c[0], c[1], c[2], c[3], x, z);
    }
}
