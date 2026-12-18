package dev.freshgenerator.client;

import net.minecraft.world.level.ChunkPos;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.random.RandomGenerator;

/**
 * Persistent client-side regional canopy memory across up to ~1,600 blocks around the camera (Plan 2.1 § 7.2).
 *
 * <p>Features:
 * <ul>
 *   <li>True bounded LRU (max 6,144 chunks) surviving chunk unloads without unbounded growth.</li>
 *   <li>Fixed wall-clock {@code recordedSimTick} never extended by reads: decays linearly from 18,000 ticks
 *       (15 min) and expires strictly at 36,000 ticks (30 min).</li>
 *   <li>Explicit negative records for confirmed empty/deforested chunks: override 3×3 neighbor fallbacks
 *       and biome-edge approximations until expiration so cleared forests stop producing phantom leaves.</li>
 * </ul>
 */
final class LongRangeCanopyMemory {
    static final int MAX_CHUNKS = 6144;
    static final int PRUNE_RADIUS_CHUNKS = 104; // 1,664 blocks
    static final long DECAY_START_TICKS = 18_000L; // 15 minutes
    static final long EXPIRE_TICKS = 36_000L;      // 30 minutes

    /** Telemetry distinction between source origin and observed trajectory continuity (Plan 2.1 § 7.2). */
    enum SourceKind { LIVE_CROWN, MEMORY, EDGE_APPROX }
    enum TrajectoryKind { CONTINUOUS, RECONSTRUCTED }

    record ChunkSummary(
            LeafVisualProfile primary,
            int primaryTint,
            LeafVisualProfile secondary,
            int secondaryTint,
            float primaryShare,
            float density,
            short meanTopY,
            long recordedSimTick,
            boolean negative
    ) {
        boolean expired(long nowSimTick) {
            return nowSimTick - recordedSimTick >= EXPIRE_TICKS;
        }

        /** Decays linearly from 1.0 at 18,000 ticks to 0.0 at 36,000 ticks; reading never extends TTL. */
        double freshness(long nowSimTick) {
            long age = nowSimTick - recordedSimTick;
            if (age <= DECAY_START_TICKS) return 1.0;
            if (age >= EXPIRE_TICKS) return 0.0;
            return 1.0 - (age - DECAY_START_TICKS) / (double) (EXPIRE_TICKS - DECAY_START_TICKS);
        }

        double effectiveDensity(long nowSimTick) {
            if (negative || primary == null) return 0.0;
            return density * freshness(nowSimTick);
        }

        LeafVisualProfile pickSpecies(RandomGenerator rng) {
            if (secondary != null && rng.nextFloat() >= primaryShare) return secondary;
            return primary;
        }

        int tintFor(LeafVisualProfile profile, RandomGenerator rng) {
            if (profile == secondary && secondaryTint != 0) return secondaryTint;
            if (profile == primary && primaryTint != 0) return primaryTint;
            return profile.defaultTint(rng);
        }
    }

    private final LinkedHashMap<Long, ChunkSummary> regions = new LinkedHashMap<>(1024, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, ChunkSummary> eldest) {
            return size() > MAX_CHUNKS;
        }
    };

    void clear() {
        regions.clear();
    }

    int size() {
        return regions.size();
    }

    /** Legacy overload preserving compatibility with existing unit tests (uses {@code recordedSimTick = 0}). */
    void record(int cx, int cz, LeafVisualProfile primary, int primaryTint,
                LeafVisualProfile secondary, int secondaryTint,
                float primaryShare, float density, int meanTopY) {
        record(cx, cz, primary, primaryTint, secondary, secondaryTint, primaryShare, density, meanTopY, 0L);
    }

    /** Records either a forested chunk summary or an explicit negative record for a confirmed empty/cleared chunk. */
    void record(int cx, int cz, LeafVisualProfile primary, int primaryTint,
                LeafVisualProfile secondary, int secondaryTint,
                float primaryShare, float density, int meanTopY, long nowSimTick) {
        long key = ChunkPos.pack(cx, cz);
        if (primary == null || density <= 0.003f) {
            regions.put(key, new ChunkSummary(null, 0, null, 0, 0f, 0f, (short) meanTopY, nowSimTick, true));
            return;
        }
        regions.put(key, new ChunkSummary(
                primary, primaryTint, secondary, secondaryTint,
                Math.clamp(primaryShare, 0.0f, 1.0f),
                Math.clamp(density, 0.0f, 1.0f),
                (short) meanTopY, nowSimTick, false));
    }

    /** Legacy lookup overload (evaluates at {@code nowSimTick = 0}). */
    ChunkSummary lookupNear(int x, int z) {
        return lookupNear(x, z, 0L);
    }

    /**
     * Returns {@code true} if the exact chunk at {@code (x, z)} has a non-expired negative record
     * confirming that the forest there was cleared (stronger than neighbor lookup and biome-edge fallback).
     */
    boolean isConfirmedEmpty(int x, int z, long nowSimTick) {
        long key = ChunkPos.pack(x >> 4, z >> 4);
        ChunkSummary direct = regions.get(key);
        if (direct == null) return false;
        if (direct.expired(nowSimTick)) {
            regions.remove(key);
            return false;
        }
        return direct.negative();
    }

    /**
     * Looks up a remembered real forest summary at world block {@code (x, z)}.
     * A valid negative record on the exact chunk strictly blocks 3×3 neighbor fallback.
     * Reading never extends {@code recordedSimTick}.
     */
    ChunkSummary lookupNear(int x, int z, long nowSimTick) {
        int cx = x >> 4, cz = z >> 4;
        long directKey = ChunkPos.pack(cx, cz);
        ChunkSummary direct = regions.get(directKey);
        if (direct != null) {
            if (direct.expired(nowSimTick)) {
                regions.remove(directKey);
            } else if (direct.negative()) {
                return null; // Confirmed empty/deforested chunk beats 3x3 neighbors!
            } else {
                return direct;
            }
        }
        // Check immediate neighboring chunks (48x48 block upwind corridor width)
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dz == 0) continue;
                long nk = ChunkPos.pack(cx + dx, cz + dz);
                ChunkSummary neighbor = regions.get(nk);
                if (neighbor != null) {
                    if (neighbor.expired(nowSimTick)) {
                        regions.remove(nk);
                    } else if (!neighbor.negative()) {
                        return neighbor;
                    }
                }
            }
        }
        return null;
    }

    void pruneFar(int centerX, int centerZ) {
        pruneFar(centerX, centerZ, Long.MIN_VALUE);
    }

    /** Periodic bounded eviction dropping expired records and chunks beyond 1,664 blocks. */
    void pruneFar(int centerX, int centerZ, long nowSimTick) {
        boolean checkExpiry = nowSimTick != Long.MIN_VALUE;
        if (!checkExpiry && regions.size() <= MAX_CHUNKS * 3 / 4) return;
        int ccx = centerX >> 4, ccz = centerZ >> 4;
        long maxDistSq = (long) PRUNE_RADIUS_CHUNKS * PRUNE_RADIUS_CHUNKS;
        Iterator<Map.Entry<Long, ChunkSummary>> it = regions.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Long, ChunkSummary> e = it.next();
            if (checkExpiry && e.getValue().expired(nowSimTick)) {
                it.remove();
                continue;
            }
            if (regions.size() > MAX_CHUNKS * 3 / 4) {
                long key = e.getKey();
                long dcx = ChunkPos.getX(key) - ccx;
                long dcz = ChunkPos.getZ(key) - ccz;
                if (dcx * dcx + dcz * dcz > maxDistSq) {
                    it.remove();
                }
            }
        }
    }
}
