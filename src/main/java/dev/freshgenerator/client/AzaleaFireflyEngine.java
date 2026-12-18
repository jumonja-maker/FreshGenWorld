package dev.freshgenerator.client;

import dev.freshgenerator.core.tree.AzaleaNocturnalCycle;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.SplittableRandom;

/**
 * Client-only manager for persistent nocturnal firefly swarms around natural azalea crowns.
 *
 * <p>Combines a lazy per-chunk surface scan (radius 5 chunks = 80 blocks, at most 2 chunks/tick)
 * with low-cost local 3D probes to also find azalea crowns tucked beneath jungle canopies,
 * overhangs, and underground lush caves. Maintains 4-10 living fireflies per crown all night long
 * until dawn, with zero server load and strict particle-status budgets.
 */
public final class AzaleaFireflyEngine {
    private static final Identifier SPRITE_ID = Identifier.fromNamespaceAndPath("freshgenerator", "azalea_firefly");
    private static final int CHUNK_RADIUS = 5; // 80 blocks
    private static final int MAX_CHUNKS_SCAN_PER_TICK = 2;
    private static final int CHUNK_REFRESH_TICKS = 320;
    private static final double CROWN_MERGE_DIST_SQ = 14.0 * 14.0;
    private static final double MAX_ANCHOR_DIST_SQ = 84.0 * 84.0;
    private static final int CAVE_ANCHOR_TTL = 20 * 25;

    private static AzaleaFireflyEngine current;

    private final ClientLevel level;
    private final Entity camera;
    private final Long2ObjectOpenHashMap<ChunkAnchors> chunkCache = new Long2ObjectOpenHashMap<>(256);
    private final ArrayList<CrownAnchor> caveAnchors = new ArrayList<>(16);
    private final ArrayList<CrownAnchor> activeCrowns = new ArrayList<>(32);
    private final ArrayList<FireflyEntry> entries = new ArrayList<>(280);
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private final SplittableRandom rng = new SplittableRandom();

    private int ticks;
    private int scanIndex;

    private static final class CrownAnchor {
        final long key;
        final int anchorX, anchorY, anchorZ;
        final double homeX, homeY, homeZ;
        final boolean surface;
        final boolean flowering;
        final int targetCount;
        final double orbitRadius;
        int lastSeenTick;
        int activeCount;

        CrownAnchor(int anchorX, int anchorY, int anchorZ,
                    double homeX, double homeY, double homeZ,
                    boolean surface, boolean flowering, int targetCount, double orbitRadius, int tick) {
            this.key = BlockPos.asLong(anchorX, anchorY, anchorZ);
            this.anchorX = anchorX;
            this.anchorY = anchorY;
            this.anchorZ = anchorZ;
            this.homeX = homeX;
            this.homeY = homeY;
            this.homeZ = homeZ;
            this.surface = surface;
            this.flowering = flowering;
            this.targetCount = targetCount;
            this.orbitRadius = orbitRadius;
            this.lastSeenTick = tick;
        }
    }

    private static final class ChunkAnchors {
        final CrownAnchor[] anchors;
        final int builtTick;

        ChunkAnchors(CrownAnchor[] anchors, int builtTick) {
            this.anchors = anchors;
            this.builtTick = builtTick;
        }
    }

    private static final ChunkAnchors EMPTY_CHUNK = new ChunkAnchors(new CrownAnchor[0], 0);

    private static final class FireflyEntry {
        final long crownKey;
        final double homeX, homeY, homeZ;
        final AzaleaFireflyParticle particle;

        FireflyEntry(long crownKey, double homeX, double homeY, double homeZ, AzaleaFireflyParticle particle) {
            this.crownKey = crownKey;
            this.homeX = homeX;
            this.homeY = homeY;
            this.homeZ = homeZ;
            this.particle = particle;
        }
    }

    private AzaleaFireflyEngine(ClientLevel level, Entity camera) {
        this.level = level;
        this.camera = camera;
    }

    static int limit(ParticleStatus status) {
        return switch (status) {
            case ALL -> 96;
            case DECREASED -> 40;
            case MINIMAL -> 0;
        };
    }

    public static void clear() {
        if (current == null) return;
        for (FireflyEntry e : current.entries) {
            e.particle.remove();
        }
        current.entries.clear();
        current.chunkCache.clear();
        current.caveAnchors.clear();
        current.activeCrowns.clear();
        current = null;
    }

    static void onChunkUnload(ChunkPos pos) {
        if (current != null) {
            current.chunkCache.remove(pos.pack());
        }
    }

    static boolean hasEngineInstance() {
        return current != null;
    }

    static void tick(Minecraft mc) {
        ClientLevel level = mc.level;
        Entity camera = mc.getCameraEntity();
        var cfg = FreshParticleSettings.get();
        int baseCap = limit(mc.options.particles().get());
        int cap = FreshParticleSettings.effectiveParticleCap(baseCap, cfg.firefliesEnabled(), cfg.fireflyAmountPercent());
        if (cap <= 0 || level == null || camera == null || !ClientWindState.active(level)) {
            clear();
            return;
        }
        if (mc.isPaused() || !level.tickRateManager().runsNormally()) return;
        if (current == null || current.level != level || current.camera != camera) {
            clear();
            current = new AzaleaFireflyEngine(level, camera);
        }
        current.update(mc, cap, cfg);
    }

    private void update(Minecraft mc, int cap, FreshParticleSettings cfg) {
        ticks++;
        // Prune dead particles and enforce particle-status cap
        entries.removeIf(e -> !e.particle.isAlive());
        if (cap == 0) {
            for (FireflyEntry e : entries) e.particle.remove();
            entries.clear();
            return;
        }
        while (entries.size() > cap) {
            entries.removeLast().particle.remove();
        }

        var camBlock = mc.gameRenderer.mainCamera().blockPosition();
        int camX = camBlock.getX(), camY = camBlock.getY(), camZ = camBlock.getZ();
        int camCx = camX >> 4, camCz = camZ >> 4;
        boolean night = AzaleaNocturnalCycle.isFireflyNight(
                level.getOverworldClockTime(), level.dimensionType().hasFixedTime());

        // 1. Lazy per-chunk surface azalea crown scan (2 chunks/tick across 11x11 chunk neighborhood)
        int side = CHUNK_RADIUS * 2 + 1;
        int totalChunks = side * side;
        int scanned = 0;
        for (int tries = 0; tries < 10 && scanned < MAX_CHUNKS_SCAN_PER_TICK; tries++) {
            int idx = scanIndex;
            scanIndex = (scanIndex + 1) % totalChunks;
            int cx = camCx + (idx % side) - CHUNK_RADIUS;
            int cz = camCz + (idx / side) - CHUNK_RADIUS;
            long ckey = ChunkPos.pack(cx, cz);
            ChunkAnchors cached = chunkCache.get(ckey);
            if (cached != null && ticks - cached.builtTick < CHUNK_REFRESH_TICKS) continue;
            LevelChunk chunk = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
            if (chunk == null) {
                if (cached != null) chunkCache.remove(ckey);
                continue;
            }
            chunkCache.put(ckey, scanChunkSurface(chunk, cx, cz));
            scanned++;
        }

        // 2. Local 3D probes to discover underground lush-cave azaleas and under-canopy azaleas
        boolean underground = level.getBrightness(LightLayer.SKY, camBlock) < 12;
        int probes = underground ? 44 : 10;
        int hRad = underground ? 38 : 26;
        int vDown = underground ? 16 : 8;
        int vUp = underground ? 22 : 14;
        for (int i = 0; i < probes; i++) {
            int px = camX + rng.nextInt(-hRad, hRad + 1);
            int py = camY + rng.nextInt(-vDown, vUp + 1);
            int pz = camZ + rng.nextInt(-hRad, hRad + 1);
            if (py < level.getMinY() || py >= level.getMaxY()) continue;
            LevelChunk ch = level.getChunkSource().getChunk(px >> 4, pz >> 4, ChunkStatus.FULL, false);
            if (ch == null) continue;
            BlockState st = ch.getBlockState(cursor.set(px, py, pz));
            if (AzaleaFireflyParticle.isNaturalAzaleaLeaves(st)) {
                registerCaveOrUnderCanopyAnchor(ch, px, py, pz, st.is(Blocks.FLOWERING_AZALEA_LEAVES));
            }
        }

        double maxAnchorDist = cfg.fireflyRenderDistance();
        double maxAnchorDistSq = maxAnchorDist * maxAnchorDist;
        // Prune expired or distant cave anchors
        Iterator<CrownAnchor> it = caveAnchors.iterator();
        while (it.hasNext()) {
            CrownAnchor a = it.next();
            double dx = a.homeX - camX, dy = a.homeY - camY, dz = a.homeZ - camZ;
            if (ticks - a.lastSeenTick > CAVE_ANCHOR_TTL || dx * dx + dy * dy + dz * dz > maxAnchorDistSq) {
                it.remove();
            }
        }

        // Every 6 ticks, gather nearby eligible crowns and gently top up any under-populated swarms
        if ((ticks % 6) != 0 || entries.size() >= cap) return;

        activeCrowns.clear();
        for (int dcz = -CHUNK_RADIUS; dcz <= CHUNK_RADIUS; dcz++) {
            for (int dcx = -CHUNK_RADIUS; dcx <= CHUNK_RADIUS; dcx++) {
                ChunkAnchors ca = chunkCache.get(ChunkPos.pack(camCx + dcx, camCz + dcz));
                if (ca == null || ca.anchors.length == 0) continue;
                for (CrownAnchor a : ca.anchors) {
                    if (a.surface && !night) continue;
                    double dx = a.homeX - camX, dy = a.homeY - camY, dz = a.homeZ - camZ;
                    if (dx * dx + dy * dy + dz * dz <= maxAnchorDistSq
                            && !nearAny(activeCrowns, a.homeX, a.homeY, a.homeZ)) {
                        a.activeCount = 0;
                        activeCrowns.add(a);
                    }
                }
            }
        }
        for (CrownAnchor a : caveAnchors) {
            if (a.surface && !night) continue;
            if (!nearAny(activeCrowns, a.homeX, a.homeY, a.homeZ)) {
                a.activeCount = 0;
                activeCrowns.add(a);
            }
        }
        if (activeCrowns.isEmpty()) return;

        // Count living non-fading fireflies per crown (matching by key or 7-block crown proximity)
        for (FireflyEntry e : entries) {
            if (e.particle.isFading()) continue;
            for (CrownAnchor a : activeCrowns) {
                if (a.key == e.crownKey || withinCrownMerge(a, e.homeX, e.homeY, e.homeZ)) {
                    a.activeCount++;
                    break;
                }
            }
        }

        // Spawn gradually (up to 4 total across nearby crowns per 6-tick pulse) so swarms awaken organically
        double amountScale = cfg.fireflyAmountPercent() / 100.0;
        TextureAtlasSprite sprite = null;
        int spawnedThisPulse = 0;
        for (CrownAnchor a : activeCrowns) {
            if (entries.size() >= cap || spawnedThisPulse >= 4) break;
            int scaledTarget = (int) Math.round(a.targetCount * amountScale);
            if (a.targetCount > 0 && cfg.fireflyAmountPercent() > 0 && scaledTarget == 0 && cfg.fireflyAmountPercent() >= 50) {
                scaledTarget = 1;
            }
            if (a.activeCount >= scaledTarget) continue;
            if (!RainTrace.loaded(level, a.anchorX, a.anchorZ)) continue;
            if (!AzaleaFireflyParticle.isNaturalAzaleaLeaves(
                    level.getBlockState(cursor.set(a.anchorX, a.anchorY, a.anchorZ)))) {
                continue;
            }
            if (sprite == null) {
                sprite = mc.getAtlasManager().getAtlasOrThrow(AtlasIds.PARTICLES).getSprite(SPRITE_ID);
            }
            var firefly = new AzaleaFireflyParticle(
                    level,
                    a.homeX, a.homeY, a.homeZ,
                    a.anchorX, a.anchorY, a.anchorZ,
                    a.surface, a.flowering, a.orbitRadius, sprite);
            mc.particleEngine.add(firefly);
            entries.add(new FireflyEntry(a.key, a.homeX, a.homeY, a.homeZ, firefly));
            a.activeCount++;
            spawnedThisPulse++;
        }
    }

    private ChunkAnchors scanChunkSurface(LevelChunk chunk, int cx, int cz) {
        int baseX = cx << 4, baseZ = cz << 4;
        int minY = chunk.getMinY();
        ArrayList<CrownAnchor> found = null;
        for (int dz = 0; dz < 16; dz++) {
            int z = baseZ + dz;
            for (int dx = 0; dx < 16; dx++) {
                int x = baseX + dx;
                int top = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
                if (top < minY) continue;
                BlockState st = chunk.getBlockState(cursor.set(x, top, z));
                int leafY = top;
                if (!AzaleaFireflyParticle.isNaturalAzaleaLeaves(st)) {
                    if (st.is(Blocks.SNOW) && top - 1 >= minY) {
                        BlockState below = chunk.getBlockState(cursor.set(x, top - 1, z));
                        if (!AzaleaFireflyParticle.isNaturalAzaleaLeaves(below)) continue;
                        st = below;
                        leafY = top - 1;
                    } else {
                        continue;
                    }
                }
                if (found == null) found = new ArrayList<>(2);
                if (nearAny(found, x + 0.5, leafY - 1.0, z + 0.5)) continue;
                CrownShape shape = measureCrown(x, leafY, z);
                int target = AzaleaNocturnalCycle.firefliesForCrownSize(shape.leafCount, shape.flowering);
                if (target <= 0) continue;
                // Anchor swarm around the measured crown center so fireflies stay close to the tree
                found.add(new CrownAnchor(
                        x, leafY, z,
                        shape.centerX, shape.centerY, shape.centerZ,
                        true, shape.flowering, target, shape.orbitRadius, ticks));
            }
        }
        if (found == null || found.isEmpty()) return new ChunkAnchors(EMPTY_CHUNK.anchors, ticks);
        return new ChunkAnchors(found.toArray(new CrownAnchor[0]), ticks);
    }

    private void registerCaveOrUnderCanopyAnchor(LevelChunk chunk, int x, int y, int z, boolean flowering) {
        for (CrownAnchor a : caveAnchors) {
            if (withinCrownMerge(a, x + 0.5, y - 0.8, z + 0.5)) {
                a.lastSeenTick = ticks;
                return;
            }
        }
        // Check if this crown is under open/filtered sky (under-canopy surface tree) vs a sealed dark cave
        int skyAbove = level.getBrightness(LightLayer.SKY, cursor.set(x, Math.min(level.getMaxY() - 1, y + 1), z));
        int skyBelow = level.getBrightness(LightLayer.SKY, cursor.set(x, Math.max(level.getMinY(), y - 2), z));
        boolean surface = Math.max(skyAbove, skyBelow) >= 4;
        CrownShape shape = measureCrown(x, y, z);
        int target = AzaleaNocturnalCycle.firefliesForCrownSize(shape.leafCount, shape.flowering || flowering);
        if (target <= 0) return;
        double homeY = shape.centerY;
        if (y - 1 >= chunk.getMinY() && chunk.getBlockState(cursor.set(x, y - 1, z)).isCollisionShapeFullBlock(level, cursor)) {
            homeY = y + 1.0;
        }
        if (caveAnchors.size() >= 24) {
            caveAnchors.removeFirst();
        }
        caveAnchors.add(new CrownAnchor(
                x, y, z, shape.centerX, homeY, shape.centerZ,
                surface, shape.flowering || flowering, target, shape.orbitRadius, ticks));
    }

    private record CrownShape(int leafCount, boolean flowering, double centerX, double centerY, double centerZ, double orbitRadius) {}

    private CrownShape measureCrown(int ax, int ay, int az) {
        int count = 0;
        boolean anyFlowering = false;
        double sumX = 0, sumY = 0, sumZ = 0;
        int minY = level.getMinY(), maxY = level.getMaxY() - 1;
        int yLow = Math.max(minY, ay - 4), yHigh = Math.min(maxY, ay + 4);
        int lastCx = Integer.MIN_VALUE, lastCz = Integer.MIN_VALUE;
        LevelChunk cachedChunk = null;
        for (int dz = -4; dz <= 4; dz++) {
            int wz = az + dz;
            int cz = wz >> 4;
            for (int dx = -4; dx <= 4; dx++) {
                int wx = ax + dx;
                int cx = wx >> 4;
                if (cx != lastCx || cz != lastCz) {
                    lastCx = cx;
                    lastCz = cz;
                    cachedChunk = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
                }
                if (cachedChunk == null) continue;
                for (int wy = yLow; wy <= yHigh; wy++) {
                    BlockState st = cachedChunk.getBlockState(cursor.set(wx, wy, wz));
                    if (!AzaleaFireflyParticle.isNaturalAzaleaLeaves(st)) continue;
                    count++;
                    sumX += wx + 0.5;
                    sumY += wy + 0.2;
                    sumZ += wz + 0.5;
                    if (st.is(Blocks.FLOWERING_AZALEA_LEAVES)) anyFlowering = true;
                }
            }
        }
        if (count == 0) {
            return new CrownShape(0, false, ax + 0.5, ay - 0.5, az + 0.5, 1.5);
        }
        double cx = sumX / count, cy = sumY / count - 0.35, cz = sumZ / count;
        double orbit = Math.clamp(1.25 + Math.sqrt(count) * 0.14, 1.35, 3.3);
        return new CrownShape(count, anyFlowering, cx, cy, cz, orbit);
    }

    private static boolean withinCrownMerge(CrownAnchor a, double x, double y, double z) {
        double dx = a.homeX - x, dy = a.homeY - y, dz = a.homeZ - z;
        return dx * dx + dy * dy + dz * dz < CROWN_MERGE_DIST_SQ;
    }

    private static boolean nearAny(ArrayList<CrownAnchor> list, double x, double y, double z) {
        for (CrownAnchor a : list) {
            if (withinCrownMerge(a, x, y, z)) return true;
        }
        return false;
    }
}
