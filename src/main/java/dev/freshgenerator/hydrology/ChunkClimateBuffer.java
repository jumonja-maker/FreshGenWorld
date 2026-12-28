package dev.freshgenerator.hydrology;

import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.NoiseBiomeResolver;

/** Only the original multi-noise query inside a FreshGenerator chunk may borrow these seven longs.
 * Keep every native search, including its last-leaf tie breaking. No biome or world is cached. */
public final class ChunkClimateBuffer {
    private static final ThreadLocal<ChunkClimateBuffer> ACTIVE = new ThreadLocal<>();
    private final long[] values = new long[7];
    private static final int IDLE = 0, READY = 1, BUSY = 2;
    private int state;

    private ChunkClimateBuffer() { }

    static NoiseBiomeResolver wrap(NoiseBiomeResolver original) {
        return (x, y, z) -> {
            ChunkClimateBuffer buffer = ACTIVE.get();
            if (buffer == null) {
                buffer = new ChunkClimateBuffer();
                ACTIVE.set(buffer);
            }
            // A nested query must never overwrite an array still in use by an outer search.
            int previous = buffer.state;
            buffer.state = previous == IDLE ? READY : BUSY;
            try {
                return original.getNoiseBiome(x, y, z);
            } finally {
                buffer.state = previous;
            }
        };
    }

    /** At most one loan per synchronous query. Extra and unrelated searches use Minecraft's own array. */
    public static long[] borrow(Climate.TargetPoint point) {
        ChunkClimateBuffer buffer = ACTIVE.get();
        if (buffer == null || buffer.state != READY) return null;
        buffer.state = BUSY;
        long[] a = buffer.values;
        a[0] = point.temperature();
        a[1] = point.humidity();
        a[2] = point.continentalness();
        a[3] = point.erosion();
        a[4] = point.depth();
        a[5] = point.weirdness();
        a[6] = 0L;
        return a;
    }
}
