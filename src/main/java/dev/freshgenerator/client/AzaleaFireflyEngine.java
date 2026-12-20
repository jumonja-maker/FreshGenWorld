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
 * <p>Combines a lazy per-chunk surface scan (configured range rounded up to chunks, at most 2 chunks/tick)
 * with low-cost local 3D probes to also find azalea crowns tucked beneath jungle canopies,
 * overhangs, and underground lush caves. Maintains 4-10 living fireflies per crown all night long
 * until dawn, with zero server load and strict particle-status budgets.
 */
public final class AzaleaFireflyEngine {
    private static final Identifier SPRITE_ID = Identifier.fromNamespaceAndPath("freshgenerator", "azalea_firefly");
    static int scanRadius(int distance) {
        // Camera and anchor can be at opposite local edges of adjacent chunks.
        return (distance + 15) >> 4;
    }
    private static final int MAX_CHUNKS_SCAN_PER_TICK = 2;
    private static final int CHUNK_REFRESH_TICKS = 320;
    private static final double CROWN_MERGE_DIST_SQ = 7.0 * 7.0;
    private static final int CAVE_ANCHOR_TTL = 20 * 25;
    private static final int CAVE_RECLASSIFY_TICKS = 40;
    private static final int MAX_CAVE_ANCHORS = 32;

    private static AzaleaFireflyEngine current;

    private final ClientLevel level;
    private final Entity camera;
    private final Long2ObjectOpenHashMap<ChunkAnchors> chunkCache = new Long2ObjectOpenHashMap<>(256);
    private final ArrayList<CrownAnchor> caveAnchors = new ArrayList<>(32);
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
        final int classifiedTick;
        int lastSeenTick;
        int activeCount;

        CrownAnchor(int anchorX, int anchorY, int anchorZ,
                    double homeX, double homeY, double homeZ,
                    boolean surface, boolean flowering, int targetCount, double orbitRadius,
                    int classifiedTick, int seenTick) {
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
            this.classifiedTick = classifiedTick;
            this.lastSeenTick = seenTick;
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

        var cameraPosition = mc.gameRenderer.mainCamera().position();
        var camBlock = mc.gameRenderer.mainCamera().blockPosition();
        int camX = camBlock.getX(), camY = camBlock.getY(), camZ = camBlock.getZ();
        int camCx = camX >> 4, camCz = camZ >> 4;
        boolean night = AzaleaNocturnalCycle.isFireflyNight(
                level.getOverworldClockTime(), level.dimensionType().hasFixedTime());

        // 1. Lazy per-chunk surface azalea crown scan (same coverage as the cached crown pass below)
        int radius = scanRadius(cfg.fireflyRenderDistance());
        int side = radius * 2 + 1;
        int totalChunks = side * side;
        scanIndex %= totalChunks;
        int scanned = 0;
        for (int tries = 0; tries < 10 && scanned < MAX_CHUNKS_SCAN_PER_TICK; tries++) {
            int idx = scanIndex;
            scanIndex = (scanIndex + 1) % totalChunks;
            int cx = camCx + (idx % side) - radius;
            int cz = camCz + (idx / side) - radius;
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
        int nearProbes = underground ? 12 : 0;
        int hRad = underground ? 38 : 26;
        int vDown = underground ? 16 : 8;
        int vUp = underground ? 22 : 14;
        for (int i = 0; i < probes; i++) {
            int px, py, pz;
            if (i < nearProbes) {
                px = camX + rng.nextInt(-16, 17);
                py = camY + rng.nextInt(-8, 11);
                pz = camZ + rng.nextInt(-16, 17);
            } else {
                px = camX + rng.nextInt(-hRad, hRad + 1);
                py = camY + rng.nextInt(-vDown, vUp + 1);
                pz = camZ + rng.nextInt(-hRad, hRad + 1);
            }
            if (py < level.getMinY() || py > level.getMaxY()) continue;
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
            double dx = a.homeX - cameraPosition.x, dy = a.homeY - cameraPosition.y, dz = a.homeZ - cameraPosition.z;
            if (ticks - a.lastSeenTick > CAVE_ANCHOR_TTL || dx * dx + dy * dy + dz * dz > maxAnchorDistSq) {
                it.remove();
            }
        }

        // Every 6 ticks, refresh stale cave classifications and top up under-populated swarms
        if ((ticks % 6) != 0) return;

        for (int i = caveAnchors.size() - 1; i >= 0; i--) {
            CrownAnchor a = caveAnchors.get(i);
            if (!shouldReclassifyCaveAnchor(ticks, a.classifiedTick)) continue;
            if (!RainTrace.loaded(level, a.anchorX, a.anchorZ)) continue;
            reclassifyCaveAnchor(i, a, night);
        }

        if (entries.size() >= cap) return;

        activeCrowns.clear();
        for (int dcz = -radius; dcz <= radius; dcz++) {
            for (int dcx = -radius; dcx <= radius; dcx++) {
                ChunkAnchors ca = chunkCache.get(ChunkPos.pack(camCx + dcx, camCz + dcz));
                if (ca == null || ca.anchors.length == 0) continue;
                for (CrownAnchor a : ca.anchors) {
                    if (a.surface && !night) continue;
                    double dx = a.homeX - cameraPosition.x, dy = a.homeY - cameraPosition.y, dz = a.homeZ - cameraPosition.z;
                    if (dx * dx + dy * dy + dz * dz <= maxAnchorDistSq
                            && !nearAny(activeCrowns, a.homeX, a.homeY, a.homeZ)) {
                        a.activeCount = 0;
                        activeCrowns.add(a);
                    }
                }
            }
        }
        for (CrownAnchor a : caveAnchors) {
            if ((a.surface || nearCachedSurfaceCrown(a.homeX, a.homeY, a.homeZ)) && !night) continue;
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
                CrownShape shape = measureCrownCentered(x, leafY, z, false);
                if (shape.leafCount <= 0) continue;
                if (nearAny(found, shape.centerX, shape.centerY, shape.centerZ)) continue;
                int target = AzaleaNocturnalCycle.firefliesForCrownSize(shape.leafCount, shape.flowering);
                if (target <= 0) continue;
                // Anchor swarm around the measured crown center so fireflies stay close to the tree
                found.add(new CrownAnchor(
                        shape.anchorX, shape.anchorY, shape.anchorZ,
                        shape.centerX, shape.centerY, shape.centerZ,
                        true, shape.flowering, target, shape.orbitRadius, ticks, ticks));
            }
        }
        if (found == null || found.isEmpty()) return new ChunkAnchors(EMPTY_CHUNK.anchors, ticks);
        return new ChunkAnchors(found.toArray(new CrownAnchor[0]), ticks);
    }

    static boolean classifySurfaceCrown(boolean anyLeafOpenToSky, int maxSkyBrightness, boolean nearCachedSurfaceCrown) {
        return anyLeafOpenToSky || nearCachedSurfaceCrown || maxSkyBrightness >= 4;
    }

    static boolean shouldReclassifyCaveAnchor(int currentTicks, int classifiedTick) {
        return currentTicks - classifiedTick >= CAVE_RECLASSIFY_TICKS;
    }

    static double crownMergeRadius() {
        return Math.sqrt(CROWN_MERGE_DIST_SQ);
    }

    private boolean nearCachedSurfaceCrown(double x, double y, double z) {
        int cx = ((int) Math.floor(x)) >> 4;
        int cz = ((int) Math.floor(z)) >> 4;
        for (int dcz = -1; dcz <= 1; dcz++) {
            for (int dcx = -1; dcx <= 1; dcx++) {
                long ckey = ChunkPos.pack(cx + dcx, cz + dcz);
                ChunkAnchors ca = chunkCache.get(ckey);
                if (ca == null || ca.anchors.length == 0) continue;
                for (CrownAnchor a : ca.anchors) {
                    if (a.surface && withinCrownMerge(a, x, y, z)) {
                        LevelChunk ch = level.getChunkSource().getChunk(a.anchorX >> 4, a.anchorZ >> 4, ChunkStatus.FULL, false);
                        if (ch != null && ch.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, a.anchorX & 15, a.anchorZ & 15) > a.anchorY) {
                            // Solid roof now covers this previously-surface crown; drop stale cache entry immediately.
                            chunkCache.remove(ckey);
                            break;
                        }
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private int skyIfNonOpaque(int x, int y, int z) {
        if (y < level.getMinY() || y > level.getMaxY()) return 0;
        cursor.set(x, y, z);
        if (level.getBlockState(cursor).isCollisionShapeFullBlock(level, cursor)) return 0;
        return level.getBrightness(LightLayer.SKY, cursor);
    }

    private void fadeCrownFireflies(CrownAnchor anchor) {
        for (FireflyEntry e : entries) {
            if (!e.particle.isFading() && (anchor.key == e.crownKey || withinCrownMerge(anchor, e.homeX, e.homeY, e.homeZ))) {
                e.particle.beginFadeOut();
            }
        }
    }

    private void reclassifyCaveAnchor(int index, CrownAnchor existing, boolean night) {
        CrownShape shape = measureCrownCentered(existing.anchorX, existing.anchorY, existing.anchorZ, true);
        int target = AzaleaNocturnalCycle.firefliesForCrownSize(shape.leafCount, shape.flowering);
        if (shape.leafCount <= 0 || target <= 0) {
            caveAnchors.remove(index);
            return;
        }
        double homeY = resolvedHomeY(shape);
        boolean nearSurface = nearCachedSurfaceCrown(shape.centerX, homeY, shape.centerZ);
        boolean surface = classifySurfaceCrown(shape.anyOpenSky, shape.maxSky, nearSurface);
        if (!existing.surface && surface && !night) {
            fadeCrownFireflies(existing);
        }
        if (nearSurface) {
            caveAnchors.remove(index);
            return;
        }
        caveAnchors.set(index, new CrownAnchor(
                shape.anchorX, shape.anchorY, shape.anchorZ,
                shape.centerX, homeY, shape.centerZ,
                surface, shape.flowering, target, shape.orbitRadius, ticks, existing.lastSeenTick));
    }

    private double resolvedHomeY(CrownShape shape) {
        double homeY = shape.centerY;
        int ay = shape.anchorY;
        if (ay - 1 >= level.getMinY()) {
            LevelChunk ch = level.getChunkSource().getChunk(shape.anchorX >> 4, shape.anchorZ >> 4, ChunkStatus.FULL, false);
            if (ch != null && ch.getBlockState(cursor.set(shape.anchorX, ay - 1, shape.anchorZ)).isCollisionShapeFullBlock(level, cursor)) {
                homeY = ay + 1.0;
            }
        }
        return homeY;
    }

    private void registerCaveOrUnderCanopyAnchor(LevelChunk chunk, int x, int y, int z, boolean flowering) {
        for (int i = 0; i < caveAnchors.size(); i++) {
            CrownAnchor a = caveAnchors.get(i);
            if (withinCrownMerge(a, x + 0.5, y - 0.8, z + 0.5)) {
                a.lastSeenTick = ticks;
                return;
            }
        }
        CrownShape shape = measureCrownCentered(x, y, z, true);
        int target = AzaleaNocturnalCycle.firefliesForCrownSize(shape.leafCount, shape.flowering || flowering);
        if (shape.leafCount <= 0 || target <= 0) return;
        double homeY = resolvedHomeY(shape);
        for (int i = 0; i < caveAnchors.size(); i++) {
            CrownAnchor a = caveAnchors.get(i);
            if (withinCrownMerge(a, shape.centerX, homeY, shape.centerZ)) {
                a.lastSeenTick = ticks;
                return;
            }
        }
        boolean nearSurface = nearCachedSurfaceCrown(shape.centerX, homeY, shape.centerZ);
        if (nearSurface) return;
        // Classify surface vs dark cave deterministically over the re-centered crown's full
        // non-opaque air envelope so classification never depends on which leaf the random probe hit.
        boolean surface = classifySurfaceCrown(shape.anyOpenSky, shape.maxSky, false);
        if (caveAnchors.size() >= MAX_CAVE_ANCHORS) {
            caveAnchors.removeFirst();
        }
        caveAnchors.add(new CrownAnchor(
                shape.anchorX, shape.anchorY, shape.anchorZ, shape.centerX, homeY, shape.centerZ,
                surface, shape.flowering || flowering, target, shape.orbitRadius, ticks, ticks));
    }

    private record CrownShape(int leafCount, boolean flowering, double centerX, double centerY, double centerZ,
                              double meanY, double orbitRadius, boolean anyOpenSky, int maxLeafY, int maxSky,
                              int anchorX, int anchorY, int anchorZ) {}

    private CrownShape measureCrownCentered(int ax, int ay, int az, boolean sampleSky) {
        CrownShape first = measureCrown(ax, ay, az, false);
        if (first.leafCount <= 0) return first;
        int rcx = (int) Math.floor(first.centerX);
        int rcy = (int) Math.floor(first.meanY);
        int rcz = (int) Math.floor(first.centerZ);
        if (rcx != ax || rcy != ay || rcz != az) {
            CrownShape recentered = measureCrown(rcx, rcy, rcz, sampleSky);
            if (recentered.leafCount >= first.leafCount) return recentered;
        }
        return sampleSky ? measureCrown(ax, ay, az, true) : first;
    }

    private CrownShape measureCrown(int ax, int ay, int az, boolean sampleSky) {
        int count = 0;
        boolean anyFlowering = false;
        boolean anyOpenSky = false;
        int maxLeafY = ay;
        int maxSky = 0;
        double sumX = 0, sumY = 0, sumZ = 0;
        int bestAnchorX = ax, bestAnchorY = ay, bestAnchorZ = az;
        int bestDistSq = Integer.MAX_VALUE;
        int minY = level.getMinY(), maxY = level.getMaxY();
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
                int solidTop = cachedChunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, wx & 15, wz & 15);
                int colMinY = Integer.MAX_VALUE, colMaxY = Integer.MIN_VALUE;
                for (int wy = yLow; wy <= yHigh; wy++) {
                    BlockState st = cachedChunk.getBlockState(cursor.set(wx, wy, wz));
                    if (!AzaleaFireflyParticle.isNaturalAzaleaLeaves(st)) continue;
                    count++;
                    sumX += wx + 0.5;
                    sumY += wy + 0.5;
                    sumZ += wz + 0.5;
                    if (wy < colMinY) colMinY = wy;
                    if (wy > colMaxY) colMaxY = wy;
                    if (wy > maxLeafY) maxLeafY = wy;
                    if (solidTop <= wy) anyOpenSky = true;
                    if (st.is(Blocks.FLOWERING_AZALEA_LEAVES)) anyFlowering = true;
                    int dsq = (wx - ax) * (wx - ax) + (wy - ay) * (wy - ay) + (wz - az) * (wz - az);
                    if (dsq < bestDistSq) {
                        bestDistSq = dsq;
                        bestAnchorX = wx;
                        bestAnchorY = wy;
                        bestAnchorZ = wz;
                    }
                    if (sampleSky && !anyOpenSky && maxSky < 15) {
                        maxSky = Math.max(maxSky, skyIfNonOpaque(wx + 1, wy, wz));
                        maxSky = Math.max(maxSky, skyIfNonOpaque(wx - 1, wy, wz));
                        maxSky = Math.max(maxSky, skyIfNonOpaque(wx, wy, wz + 1));
                        maxSky = Math.max(maxSky, skyIfNonOpaque(wx, wy, wz - 1));
                    }
                }
                if (sampleSky && !anyOpenSky && colMaxY != Integer.MIN_VALUE && maxSky < 15) {
                    maxSky = Math.max(maxSky, skyIfNonOpaque(wx, colMaxY + 1, wz));
                    maxSky = Math.max(maxSky, skyIfNonOpaque(wx, colMinY - 1, wz));
                }
            }
        }
        if (count == 0) {
            return new CrownShape(0, false, ax + 0.5, ay - 0.5, az + 0.5, ay + 0.5, 1.5, false, ay, 0, ax, ay, az);
        }
        double cx = sumX / count, meanY = sumY / count, cy = meanY - 0.65, cz = sumZ / count;
        double orbit = Math.clamp(1.25 + Math.sqrt(count) * 0.14, 1.35, 3.3);
        int finalSky = anyOpenSky ? 15 : maxSky;
        return new CrownShape(count, anyFlowering, cx, cy, cz, meanY, orbit, anyOpenSky, maxLeafY, finalSky,
                bestAnchorX, bestAnchorY, bestAnchorZ);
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
