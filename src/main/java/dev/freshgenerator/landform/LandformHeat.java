package dev.freshgenerator.landform;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;

/** Hot ground of the current world's active volcanoes, where no snow lies (their summit crater and fresh lava flows):
 * asked by the snow feature at generation and by snowfall in the game. */
public final class LandformHeat {
    private LandformHeat() {}

    public static boolean hot(ServerLevel level, ChunkGenerator generator, BlockPos pos) {
        if (!(generator instanceof NoiseBasedChunkGenerator noise)) return false;
        LandformDensity.World world = LandformDensity.world(level.getChunkSource().randomState(), noise.generatorSettings().value());
        return world != null && world.hot(pos.getX(), pos.getZ());
    }

    /** hot() for snowfall in the game (the server thread): it answers from the influence cells already built and has a
     * missing one built in the background, answering "not hot" meanwhile. After a restart the chunks come from the disk and
     * no cell is built; the first snowfall built the volcanoes, rifts and ponors of the cell on the server thread, 61-222
     * ms each (audit 01.12 B-6). A few snow layers on a fresh flow before the cell is ready: lava melts its own (light). */
    public static boolean hotInGame(ServerLevel level, ChunkGenerator generator, BlockPos pos) {
        if (!(generator instanceof NoiseBasedChunkGenerator noise)) return false;
        LandformDensity.World world = LandformDensity.world(level.getChunkSource().randomState(), noise.generatorSettings().value());
        if (world == null) return false;
        Boolean known = world.hotIfBuilt(pos.getX(), pos.getZ());
        if (known != null) return known;
        int ci = Math.floorDiv(pos.getX(), dev.freshgenerator.core.Landforms.INFLUENCE_CELL), cj = Math.floorDiv(pos.getZ(), dev.freshgenerator.core.Landforms.INFLUENCE_CELL);
        long key = ((long) ci << 32) ^ (cj & 0xffffffffL);
        if (QUEUED.size() < 64 && QUEUED.add(key)) {
            int x = pos.getX(), z = pos.getZ();
            BUILDER.execute(() -> {
                try { world.hot(x, z); }
                catch (RuntimeException e) { dev.freshgenerator.core.Diagnostics.broken("landform-heat", "FreshGenerator: landform cell for snowfall failed: " + e); }
                finally { QUEUED.remove(key); }
            });
        }
        return false;
    }
    private static final java.util.Set<Long> QUEUED = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Nothing waits for it: a low priority cannot hold the server up. */
    private static final java.util.concurrent.Executor BUILDER = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "FreshGenerator landform cells");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
}
