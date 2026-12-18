package dev.freshgenerator.client;

import dev.freshgenerator.client.ChunkCanopyIndex.OwnerCluster;
import dev.freshgenerator.core.climate.LeafAerodynamics;
import dev.freshgenerator.core.climate.LeafAerodynamics.SpeciesPhysics;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.SplittableRandom;

/**
 * Layer 3 visual consumer for wind-driven falling leaves, needles, and petals (Plan 2.1).
 *
 * <p>Strictly read-only with respect to {@link CrownWearTracker}: changing particle amount
 * ({@code 0–300%}), {@code MINIMAL}, camera entity, or {@code F3+T} never alters tree wear,
 * loose pools, or local crown wetness (all owned at {@code ClientLevel} scope by
 * {@link ClientWindState}).
 */
public final class LeafFallEngine {
    private static final boolean EXACT = Boolean.getBoolean("freshgenerator.exactLeafColors");
    static final int RADIUS = 16, WIDTH = RADIUS * 2 + 1, AREA = WIDTH * WIDTH;
    private static final int BELOW = 8, ABOVE = 40, PROBES_PER_TICK = 96;
    static final int HIGH_CANOPY_DEPTH = 16;
    static final int MAX_UNDERSTORY_DEPTH = 26;
    static final int UNDERSTORY_EXTRA_DEPTH = 6;
    static final int MAX_PRIORITY_PROBES = 96;
    static final int MIN_REGULAR_PROBES = 32;
    private static final int MAX_CANOPY_RADIUS = 1024;
    private static final int MIN_KEEP_RADIUS = 1080;
    private static final int UPWIND_TRACES_PER_TICK = 14;

    /** Pure classification of upwind probe source preventing loaded quiet/parked/pending crowns from falling back to memory. */
    enum UpwindSourceDecision {
        LIVE_EMIT,
        SUPPRESS_LOADED,
        FALLBACK_UNLOADED
    }

    static UpwindSourceDecision classifyUpwindSource(boolean chunkLoaded, boolean entryIndexed,
                                                     boolean entryHasLeaves, boolean naturalLeafPresent,
                                                     CrownWearTracker.OwnerStatus ownerStatus) {
        if (!chunkLoaded) return UpwindSourceDecision.FALLBACK_UNLOADED;
        if (!entryIndexed || !entryHasLeaves || !naturalLeafPresent) return UpwindSourceDecision.SUPPRESS_LOADED;
        return ownerStatus == CrownWearTracker.OwnerStatus.ACTIVE_EMITTING
                ? UpwindSourceDecision.LIVE_EMIT
                : UpwindSourceDecision.SUPPRESS_LOADED;
    }

    static boolean isColumnStale(Column c, int centerX, int centerY, int centerZ) {
        return c.lastSurveyY == Integer.MIN_VALUE
                || Math.abs((long) c.x - centerX) > RADIUS
                || Math.abs((long) c.z - centerZ) > RADIUS
                || Math.abs((long) c.lastSurveyY - centerY) >= 4L;
    }

    static int regularSweepBudget(int priorityUsed) {
        return Math.max(MIN_REGULAR_PROBES, PROBES_PER_TICK - priorityUsed);
    }

    /**
     * Computes exact local vertical scan bounds {@code [low, high]} for one column:
     * <ul>
     *   <li>When {@code camY <= canopyTop}: strictly preserves {@code [camY - BELOW, min(canopyTop, camY + ABOVE)]}
     *       so ground-level and under-canopy behavior is unchanged.</li>
     *   <li>When {@code camY > canopyTop}: smoothly expands crown depth by 1 block per block of altitude
     *       from {@code BELOW} (8) up to {@code HIGH_CANOPY_DEPTH} (16), or up to {@code MAX_UNDERSTORY_DEPTH} (26)
     *       when an understory tier is present, with zero dead zones at any altitude.</li>
     * </ul>
     */
    static boolean computeLocalVerticalBounds(int minY, int camY, int surfaceTop,
                                              int canopyTopY, int underTopY, int[] outLowHigh) {
        if (canopyTopY == Integer.MIN_VALUE) {
            int low = Math.max(minY, camY - BELOW);
            int high = Math.min(surfaceTop, camY + ABOVE);
            outLowHigh[0] = low;
            outLowHigh[1] = high;
            return high >= low;
        }
        int high = Math.min(canopyTopY, camY + ABOVE);
        int low;
        if (camY <= canopyTopY) {
            low = camY - BELOW;
        } else {
            int targetDepth = HIGH_CANOPY_DEPTH;
            if (underTopY != Integer.MIN_VALUE && underTopY < canopyTopY) {
                int underDepth = Math.min(MAX_UNDERSTORY_DEPTH, (canopyTopY - underTopY) + UNDERSTORY_EXTRA_DEPTH);
                if (underDepth > targetDepth) targetDepth = underDepth;
            }
            long depth = Math.min((long) targetDepth, (long) BELOW + ((long) camY - canopyTopY));
            low = (int) ((long) canopyTopY - depth);
        }
        low = Math.max(minY, low);
        outLowHigh[0] = low;
        outLowHigh[1] = high;
        return high >= low;
    }

    private static LeafFallEngine current;
    private final ClientLevel level;
    private final Entity camera;
    private final Column[] columns = new Column[AREA];
    private final ChunkCanopyIndex.Pick canopyPick = new ChunkCanopyIndex.Pick();
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private final int[] verticalBounds = new int[2];
    private final double[] windBuf = new double[6];
    private final double[] traceBuf = new double[4];
    private final ArrayList<Ticket> leaves = new ArrayList<>(2000);
    private final ArrayList<Ticket> distant = new ArrayList<>(3200);
    private final ArrayList<Ticket> longRange = new ArrayList<>(1400);
    private final Column candidate = new Column();
    private final SplittableRandom horizon = new SplittableRandom();
    private final SplittableRandom search = new SplittableRandom();
    private final SplittableRandom events = new SplittableRandom();
    private boolean surveyLeaves;
    private int probe, priorityProbe, ticks, lastX, lastY, lastZ;

    private LeafFallEngine(ClientLevel level, Entity camera) {
        this.level = level;
        this.camera = camera;
        for (int i = 0; i < AREA; i++) columns[i] = new Column();
    }

    /** Clears visual particle tickets without resetting physical crown wear or long-range memory (F3+T / camera swap). */
    static void clearVisualsOnly() {
        if (current == null) return;
        current.leaves.forEach(Ticket::remove);
        current.distant.forEach(Ticket::remove);
        current.longRange.forEach(Ticket::remove);
        current = null;
    }

    public static void clear() {
        clearVisualsOnly();
    }

    static String ticketSummary() {
        var c = current;
        return c == null ? "0/0/0" : (c.leaves.size() + "/" + c.distant.size() + "/" + c.longRange.size());
    }

    static boolean hasEngineInstance() {
        return current != null;
    }

    static void onChunkUnload(ChunkPos pos) {
        // Layer 2 unloading is handled directly in ClientWindState; airborne tickets survive across chunk unloads.
    }

    static int limit(ParticleStatus status) {
        return switch (status) {
            case ALL -> 6000;
            case DECREASED -> 2000;
            case MINIMAL -> 0;
        };
    }

    /**
     * Only FallingParticlesLeavesBlock delegates here. LeavesBlock.animateTick and ambient leaf sounds still run.
     * Independent of {@link ClientWindState#active(ClientLevel)} so setting leaves to {@code 0%} suppresses
     * vanilla falling leaves even if all sibling atmosphere effects are off and wind caches are sleeping.
     */
    public static boolean replaces(Level level, Block block) {
        if (!FreshParticleSettings.get().leavesEnabled()) return false;
        return level instanceof ClientLevel client
                && client.dimension() == Level.OVERWORLD
                && LeafVisualProfile.of(block) != null;
    }

    public static void tick(Minecraft mc) {
        ClientLevel level = mc.level;
        Entity camera = mc.getCameraEntity();
        var cfg = FreshParticleSettings.get();
        int baseCap = limit(mc.options.particles().get());
        int cap = FreshParticleSettings.effectiveParticleCap(baseCap, cfg.leavesEnabled(), cfg.leafAmountPercent());
        if (cap <= 0 || level == null || camera == null || !ClientWindState.active(level)) {
            clearVisualsOnly();
            return;
        }
        if (mc.isPaused() || !level.tickRateManager().runsNormally()) return;
        BlockPos center = mc.gameRenderer.mainCamera().blockPosition();
        // Switching camera entity clears only visual engine tickets, NEVER touching ClientWindState crown wear!
        if (current == null || current.level != level || current.camera != camera) {
            clearVisualsOnly();
            current = new LeafFallEngine(level, camera);
        }
        current.update(mc, center, cap, cfg);
    }

    // Coprime stride (gcd(373, 1089) = 1) visits every slot once per sweep while keeping unchanged columns stable.
    static int nextSlot(int slot) { return (slot + 373) % AREA; }

    static int coordinate(int center, int residue) {
        int low = center - RADIUS;
        return low + Math.floorMod(residue - low, WIDTH);
    }

    private void update(Minecraft mc, BlockPos center, int cap, FreshParticleSettings cfg) {
        lastX = center.getX();
        lastY = center.getY();
        lastZ = center.getZ();
        ticks++;

        ChunkCanopyIndex canopyIndex = ClientWindState.canopyIndex(level);
        CrownWearTracker tracker = ClientWindState.crownWear(level);
        LongRangeCanopyMemory longRangeMemory = ClientWindState.longRangeMemory(level);
        if (canopyIndex == null || tracker == null || longRangeMemory == null) return;
        long simTick = ClientWindState.simTicks(level);

        int configuredRadius = Math.min(MAX_CANOPY_RADIUS, cfg.leafRenderDistance());
        int loadedRadius = LeafHorizon.radius(mc.options.getEffectiveRenderDistance());
        int effectiveRadius = Math.min(configuredRadius, loadedRadius);
        int keepRadius = Math.max(MIN_KEEP_RADIUS, effectiveRadius + 96);

        double keepRadiusSq = (double) keepRadius * keepRadius;
        compactTickets(leaves, ticks, lastX, lastZ, keepRadiusSq);
        compactTickets(distant, ticks, lastX, lastZ, keepRadiusSq);
        compactTickets(longRange, ticks, lastX, lastZ, keepRadiusSq);

        int longRangeCap = (cap * 22) / 100;
        int distantCap = (cap * 50) / 100;
        while (longRange.size() > longRangeCap) longRange.removeLast().remove();
        while (distant.size() > distantCap) distant.removeLast().remove();
        while (leaves.size() + distant.size() + longRange.size() > cap) {
            if (!longRange.isEmpty()) longRange.removeLast().remove();
            else if (!distant.isEmpty()) distant.removeLast().remove();
            else if (!leaves.isEmpty()) leaves.removeLast().remove();
            else break;
        }

        surveyLeaves = cap > 0;
        if (!surveyLeaves) {
            leaves.forEach(Ticket::remove);
            distant.forEach(Ticket::remove);
            longRange.forEach(Ticket::remove);
            leaves.clear();
            distant.clear();
            longRange.clear();
            return;
        }

        BlockColors colors = mc.getBlockColors();
        int priorityUsed = 0;
        for (int scanned = 0; scanned < AREA && priorityUsed < MAX_PRIORITY_PROBES; scanned++) {
            int slot = priorityProbe;
            if (++priorityProbe >= AREA) priorityProbe = 0;
            Column col = columns[slot];
            if (isColumnStale(col, lastX, lastY, lastZ)) {
                survey(col, coordinate(lastX, slot % WIDTH), coordinate(lastZ, slot / WIDTH),
                        false, Integer.MIN_VALUE, simTick, colors, canopyIndex, tracker, longRangeMemory);
                col.lastSurveyTick = ticks;
                priorityUsed++;
            }
        }
        // Return all unused priority budget to the regular sweep, guaranteeing >= 32 regular probes even during fast flight
        // and exact PROBES_PER_TICK (96) when stationary.
        int regularBudget = regularSweepBudget(priorityUsed);
        for (int i = 0; i < regularBudget; i++) {
            probe = nextSlot(probe);
            Column col = columns[probe];
            if (col.lastSurveyTick == ticks) continue;
            survey(col, coordinate(lastX, probe % WIDTH), coordinate(lastZ, probe / WIDTH),
                    false, Integer.MIN_VALUE, simTick, colors, canopyIndex, tracker, longRangeMemory);
            col.lastSurveyTick = ticks;
        }

        double total = 0;
        for (Column column : columns) {
            if (Math.abs(column.x - lastX) > RADIUS || Math.abs(column.z - lastZ) > RADIUS) {
                column.rate = 0;
                continue;
            }
            total += column.rate;
        }

        double amountScale = cfg.leafAmountPercent() / 100.0;
        double dt = (cap >= 4000 ? 1.0 : (cap >= 1500 ? 0.65 : 0.45)) * LeafAerodynamics.TICK * amountScale;
        int localBudget = Math.max(0, cap - distant.size() - longRange.size());
        if (leaves.size() < localBudget && total > 0) {
            int count = LeafAerodynamics.arrivals(total * dt, events);
            for (int i = 0; i < count && leaves.size() < localBudget; i++) {
                Column c = select(total);
                if (c != null && (leaves.size() < localBudget * 0.92 || Math.abs(c.x - lastX) + Math.abs(c.z - lastZ) <= 14)) {
                    detach(mc, c, leaves, false);
                }
            }
        }
        int farBudget = Math.min(cap - leaves.size() - longRange.size(), distantCap);
        if (distant.size() < farBudget && effectiveRadius > RADIUS + 4) {
            sampleHorizon(mc, effectiveRadius, farBudget, dt, simTick, colors, canopyIndex, tracker, longRangeMemory);
        }
        int lrBudget = Math.min(cap - leaves.size() - distant.size(), longRangeCap);
        if (longRange.size() < lrBudget) {
            sampleLongRangeUpwind(mc, Math.max(effectiveRadius, 96), lrBudget, amountScale,
                    simTick, colors, canopyIndex, tracker, longRangeMemory);
        }
    }

    private Column select(double total) {
        double pick = events.nextDouble() * total;
        for (Column c : columns) {
            pick -= c.rate;
            if (pick < 0) return c;
        }
        return null;
    }

    private void sampleHorizon(Minecraft mc, int radius, int budget, double dt, long simTick,
                               BlockColors colors, ChunkCanopyIndex canopyIndex,
                               CrownWearTracker tracker, LongRangeCanopyMemory longRangeMemory) {
        double yaw = Math.toRadians(mc.gameRenderer.mainCamera().yRot());
        double windAngle = ClientWindState.synopticAngle(level);
        long radiusSq = (long) radius * radius;
        for (int i = 0; i < LeafHorizon.PROBES && distant.size() < budget; i++) {
            var target = LeafHorizon.pick(i, radius, yaw, windAngle, horizon);
            if (target == null) continue;
            int tx = lastX + target.dx(), tz = lastZ + target.dz();
            int cx = tx >> 4, cz = tz >> 4;
            // Strictly read-only pick from Layer-2 indexed chunks (never triggers synchronous chunk builds or trims!)
            if (!canopyIndex.pickCachedColumn(cx, cz, horizon, canopyPick)) {
                continue;
            }
            // Strict outer-ring check on ACTUAL picked coordinates (prevents double-counting near 33x33 window!)
            int adx = canopyPick.x - lastX, adz = canopyPick.z - lastZ;
            if (Math.max(Math.abs(adx), Math.abs(adz)) <= RADIUS || (long) adx * adx + (long) adz * adz > radiusSq) {
                continue;
            }
            double chunkCanopyFrac = canopyPick.entry.count / 256.0;
            boolean leafStillPresent = survey(candidate, canopyPick.x, canopyPick.z, true, canopyPick.topY,
                    simTick, colors, canopyIndex, tracker, longRangeMemory);
            if (!leafStillPresent) {
                // Only remove from ChunkCanopyIndex when natural leaf is CONFIRMED gone — NEVER on quiet/exhausted crown!
                canopyPick.entry.removeAt(canopyPick.entryIndex);
                continue;
            }
            if (candidate.rate <= 0) continue;
            if (LeafHorizon.emit(candidate.rate, target.weight() * chunkCanopyFrac, dt, horizon)) {
                detach(mc, candidate, distant, true);
            }
        }
    }

    /**
     * Traces 120–1,050 blocks upwind along curved {@link dev.freshgenerator.core.climate.WindField} streamlines.
     * Respects confirmed negative (deforested) records in {@link LongRangeCanopyMemory} and decays
     * remembered density between 18,000 and 36,000 ticks.
     */
    private void sampleLongRangeUpwind(Minecraft mc, int visibleRadius, int budget, double amountScale,
                                       long simTick, BlockColors colors, ChunkCanopyIndex canopyIndex,
                                       CrownWearTracker tracker, LongRangeCanopyMemory longRangeMemory) {
        if (!ClientWindState.sampleAmbientUnloadedInto(level, lastX + 0.5, lastY + 12.0, lastZ + 0.5, lastY, windBuf)) {
            return;
        }
        double camSpeed = windBuf[3];
        if (camSpeed < 2.0) return;

        double daySine = ClientWindState.cachedDaySine(level);
        double thermalBonus = (daySine > 0.12 && ClientWindState.cachedRainLevel(level) < 0.2)
                ? Math.clamp(daySine, 0.0, 1.0)
                : 0.0;

        for (int i = 0; i < UPWIND_TRACES_PER_TICK && longRange.size() < budget; i++) {
            double u = horizon.nextDouble();
            double dist = 120.0 + u * u * 930.0;
            if (!ClientWindState.traceUpwind(level, lastX + 0.5, lastZ + 0.5, dist, traceBuf)) continue;
            int srcX = (int) Math.round(traceBuf[0]);
            int srcZ = (int) Math.round(traceBuf[1]);
            double meanWind = traceBuf[2];
            double peakGust = traceBuf[3];
            if (meanWind < 2.2) continue;

            double perpAngle = ClientWindState.synopticAngle(level) + Math.PI * 0.5;
            double spread = horizon.nextDouble(-0.18, 0.18) * dist;
            int probeX = srcX + (int) Math.round(Math.cos(perpAngle) * spread);
            int probeZ = srcZ + (int) Math.round(Math.sin(perpAngle) * spread);

            LeafVisualProfile profile = null;
            boolean petalChannel = false;
            int tint = 0;
            double sourceDensity = 0.0;
            int sourceTopY = lastY + 16;

            // 1. Real loaded chunk at upwind source (LIVE_CROWN — strictly read-only on Layer 2 index!)
            //    Quiet, parked, pending, or empty loaded chunks NEVER fall back to LongRangeCanopyMemory or EDGE_APPROX.
            boolean chunkLoaded = RainTrace.loaded(level, probeX, probeZ);
            boolean suppressFallback = false;
            if (chunkLoaded) {
                ChunkCanopyIndex.Entry loadedEntry = canopyIndex.peekEntry(probeX >> 4, probeZ >> 4);
                boolean entryIndexed = loadedEntry != null;
                boolean entryHasLeaves = entryIndexed && loadedEntry.count > 0;
                if (entryHasLeaves && canopyIndex.pickCachedColumn(probeX >> 4, probeZ >> 4, horizon, canopyPick)) {
                    cursor.set(canopyPick.x, canopyPick.topY, canopyPick.z);
                    BlockState st = level.getBlockState(cursor);
                    LeafVisualProfile candProfile = LeafVisualProfile.natural(st);
                    OwnerCluster cluster = canopyPick.cluster;
                    CrownWearTracker.OwnerStatus status = (candProfile != null && cluster != null)
                            ? tracker.statusOf(cluster.key)
                            : CrownWearTracker.OwnerStatus.UNKNOWN;
                    UpwindSourceDecision decision = classifyUpwindSource(true, true, true, candProfile != null, status);
                    if (decision == UpwindSourceDecision.LIVE_EMIT) {
                        double lr = tracker.peekVisibleRate(cluster.key, false);
                        double pr = candProfile == LeafVisualProfile.FLOWERING_AZALEA
                                ? tracker.peekVisibleRate(cluster.key, true) : 0.0;
                        if (lr + pr > 1e-6) {
                            profile = candProfile;
                            petalChannel = pr > 0.0 && events.nextDouble() * (lr + pr) < pr;
                            double activeFactor = Math.clamp((lr + pr) / Math.max(1.0, cluster.area * 0.025), 0.15, 2.0);
                            sourceDensity = (canopyPick.entry.count / 256.0) * activeFactor;
                            sourceTopY = canopyPick.topY;
                            var shp = profile.shapeForChannel(petalChannel);
                            tint = profile.tint(colors, level, st, cursor, shp, !level.isRaining(), events, EXACT);
                        } else {
                            suppressFallback = true;
                        }
                    } else {
                        suppressFallback = true;
                    }
                } else {
                    suppressFallback = true;
                }
            }

            // 2. Persistent regional canopy memory (MEMORY) — strictly for unloaded areas & obeys confirmed negative records!
            boolean confirmedDeforested = suppressFallback || longRangeMemory.isConfirmedEmpty(probeX, probeZ, simTick);
            if (profile == null && !confirmedDeforested) {
                var mem = longRangeMemory.lookupNear(probeX, probeZ, simTick);
                if (mem != null) {
                    double effDens = mem.effectiveDensity(simTick);
                    if (effDens > 0.01) {
                        profile = mem.pickSpecies(events);
                        petalChannel = profile == LeafVisualProfile.FLOWERING_AZALEA && events.nextDouble() < 0.30;
                        tint = mem.tintFor(profile, events);
                        sourceDensity = effDens;
                        sourceTopY = mem.meanTopY();
                    }
                }
            }

            // 3. Unexplored distant upwind horizon (EDGE_APPROX) — never overrides a confirmed deforested chunk!
            if (profile == null && !confirmedDeforested && dist > visibleRadius * 0.85) {
                double edgeDist = Math.max(48.0, Math.min(visibleRadius - 20.0, 240.0));
                if (ClientWindState.traceUpwind(level, lastX + 0.5, lastZ + 0.5, edgeDist, traceBuf)) {
                    int ex = (int) Math.round(traceBuf[0]);
                    int ez = (int) Math.round(traceBuf[1]);
                    if (RainTrace.loaded(level, ex, ez) && !longRangeMemory.isConfirmedEmpty(ex, ez, simTick)) {
                        profile = profileFromForestBiome(level.getBiome(cursor.set(ex, lastY, ez)), events);
                        if (profile != null) {
                            tint = profile.defaultTint(events);
                            sourceDensity = 0.35;
                            sourceTopY = level.getHeight(Heightmap.Types.MOTION_BLOCKING, ex, ez);
                        }
                    }
                }
            }

            if (profile == null || sourceDensity <= 0.01) continue;

            var shape = profile.shapeForChannel(petalChannel);
            SpeciesPhysics sp = profile.speciesPhysics(shape);
            double reach = sp.longRangeReachFactor(dist, meanWind, peakGust, thermalBonus);
            if (reach <= 0.02) continue;

            double gustSurge = ClientWindState.gustSurgeAt(level, probeX, probeZ);
            double emitChance = 0.065 * reach * sourceDensity * (0.65 + 0.85 * Math.max(0.0, peakGust) + 0.75 * gustSurge) * amountScale;
            if (events.nextDouble() >= Math.min(0.85, emitChance)) continue;

            double arriveDist = Math.min(Math.max(42.0, visibleRadius * 0.72), dist);
            double spawnFrac = 0.45 + events.nextDouble() * 0.55;
            double spawnBack = arriveDist * spawnFrac;
            if (!ClientWindState.traceUpwind(level, lastX + 0.5, lastZ + 0.5, spawnBack, traceBuf)) continue;
            double lateralJitter = events.nextDouble(-0.42, 0.42) * spawnBack;
            double sx = traceBuf[0] + Math.cos(perpAngle) * lateralJitter;
            double sz = traceBuf[1] + Math.sin(perpAngle) * lateralJitter;

            int groundY = RainTrace.loaded(level, (int) Math.floor(sx), (int) Math.floor(sz))
                    ? level.getHeight(Heightmap.Types.MOTION_BLOCKING, (int) Math.floor(sx), (int) Math.floor(sz))
                    : lastY;
            double loftHeight = 8.0 + (14.0 + 38.0 * sp.longRangeAbility()) * Math.min(1.0, dist / 650.0)
                    * (0.45 + 0.75 * events.nextDouble());
            double sy = Math.max(groundY + 5.0, Math.min(Math.max(groundY, sourceTopY) + loftHeight, level.getMaxY() - 8.0));

            if (!ClientWindState.sampleAmbientUnloadedInto(level, sx, sy, sz, groundY, windBuf)) continue;
            var precip = ClientWindState.precipitation(level);
            double initWet = (precip != null && precip.isRainingNow())
                    ? Math.min(0.85, precip.wetness() * (1.0 - 0.5 * sp.waxyCoat())) : 0.0;
            if (tint == 0) tint = profile.defaultTint(events);

            var leaf = new AerodynamicLeafParticle(level, sx, sy, sz, shape.sprite(mc), tint,
                    sp, shape.radius, initWet,
                    windBuf[0], windBuf[1], windBuf[2], windBuf[3], windBuf[4], true);
            mc.particleEngine.add(leaf);
            longRange.add(new Ticket(leaf, ticks));
        }
    }

    private static LeafVisualProfile profileFromForestBiome(Holder<Biome> holder, SplittableRandom rng) {
        if (holder == null) return null;
        Identifier id = holder.unwrapKey().map(k -> k.identifier()).orElse(null);
        if (id == null) return null;
        String p = id.getPath();
        if (p.contains("cherry")) return LeafVisualProfile.CHERRY;
        if (p.contains("pale_garden")) return LeafVisualProfile.PALE_OAK;
        if (p.contains("birch")) return LeafVisualProfile.BIRCH;
        if (p.contains("dark_forest")) return rng.nextDouble() < 0.8 ? LeafVisualProfile.DARK_OAK : LeafVisualProfile.OAK;
        if (p.contains("mangrove")) return LeafVisualProfile.MANGROVE;
        if (p.contains("jungle") || p.contains("monsoon")) {
            return rng.nextDouble() < 0.75 ? LeafVisualProfile.JUNGLE : LeafVisualProfile.OAK;
        }
        if (p.contains("taiga") || p.contains("grove")) return LeafVisualProfile.SPRUCE;
        if (p.contains("savanna") || p.contains("dry_woodland")) {
            return rng.nextDouble() < 0.7 ? LeafVisualProfile.ACACIA : LeafVisualProfile.OAK;
        }
        if (p.contains("cloud_forest")) {
            double r = rng.nextDouble();
            return r < 0.45 ? LeafVisualProfile.OAK : (r < 0.80 ? LeafVisualProfile.JUNGLE : LeafVisualProfile.SPRUCE);
        }
        if (p.contains("forest") || p.contains("wooded")) {
            double r = rng.nextDouble();
            if (r < 0.45) return LeafVisualProfile.OAK;
            if (r < 0.72) return LeafVisualProfile.BIRCH;
            if (r < 0.82) return LeafVisualProfile.YELLOW_POPLAR;
            if (r < 0.91) return LeafVisualProfile.ORANGE_POPLAR;
            return LeafVisualProfile.RED_POPLAR;
        }
        if (p.contains("swamp") || p.contains("fen") || p.contains("mire")) return LeafVisualProfile.OAK;
        return null;
    }

    /**
     * Surveys one column read-only against {@link CrownWearTracker}.
     * Returns {@code true} if at least one natural leaf exists in the column (even when rate == 0 due to calm/wear).
     */
    private boolean survey(Column c, int x, int z, boolean far, int hintTopY, long simTick,
                           BlockColors colors, ChunkCanopyIndex canopyIndex,
                           CrownWearTracker tracker, LongRangeCanopyMemory longRangeMemory) {
        c.x = x;
        c.z = z;
        c.rate = 0;
        c.petalChannel = false;
        c.crownWet = 0.0;
        if (!far) c.lastSurveyY = lastY;
        LevelChunk chunk = level.getChunkSource().getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false);
        if (chunk == null) return false;

        // Strictly read-only lookup on Layer-2 canopy index (5x5 near chunks are pre-indexed by ClientWindState!)
        ChunkCanopyIndex.Entry entry = canopyIndex.peekEntry(x >> 4, z >> 4);
        int lx = x & 15, lz = z & 15;
        OwnerCluster upperCluster = entry != null ? entry.clusterAtLocal(lx, lz) : null;
        OwnerCluster underCluster = (!far && entry != null) ? entry.underClusterAtLocal(lx, lz) : null;
        int underTopY = (underCluster != null) ? entry.underTopYAtLocal(lx, lz) : Integer.MIN_VALUE;
        if (underTopY == Integer.MIN_VALUE) underCluster = null;

        int low, high;
        if (far) {
            int top = hintTopY != Integer.MIN_VALUE
                    ? hintTopY
                    : chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
            low = Math.max(level.getMinY(), top - 16);
            high = top;
            if (high < low) return false;
            BlockState topState = chunk.getBlockState(cursor.set(x, top, z));
            if (LeafVisualProfile.natural(topState) == null) {
                if (!topState.is(Blocks.SNOW) || top - 1 < low
                        || LeafVisualProfile.natural(chunk.getBlockState(cursor.set(x, top - 1, z))) == null) {
                    return false;
                }
                high = top - 1;
            }
        } else {
            int upperTopY = (upperCluster != null && entry != null)
                    ? entry.upperTopYAtLocal(lx, lz)
                    : Integer.MIN_VALUE;
            int canopyTopY = upperTopY != Integer.MIN_VALUE ? upperTopY : underTopY;
            int effectiveUnderY = upperTopY != Integer.MIN_VALUE ? underTopY : Integer.MIN_VALUE;
            int surfaceTop = canopyTopY != Integer.MIN_VALUE
                    ? canopyTopY
                    : chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
            if (!computeLocalVerticalBounds(level.getMinY(), lastY, surfaceTop,
                    canopyTopY, effectiveUnderY, verticalBounds)) {
                return false;
            }
            low = verticalBounds[0];
            high = verticalBounds[1];
        }

        if (!surveyLeaves) return true;

        if (upperCluster == null && underCluster == null) {
            // Confirm whether any natural leaf actually exists at all
            BlockState st = chunk.getBlockState(cursor.set(x, high, z));
            return LeafVisualProfile.natural(st) != null;
        }

        // Read-only owner visible rates for upper and optional understory tier (strictly bounded by detached units!)
        double uLeafRate = 0.0, uPetalRate = 0.0, uWet = 0.0;
        if (upperCluster != null) {
            double ownerLeafRate = tracker.peekVisibleRate(upperCluster.key, false);
            double ownerPetalRate = tracker.peekVisibleRate(upperCluster.key, true);
            int leafArea = Math.max(1, tracker.peekOwnerArea(upperCluster.key, false));
            int petalArea = Math.max(1, tracker.peekOwnerArea(upperCluster.key, true));
            uLeafRate = ownerLeafRate / leafArea;
            uPetalRate = ownerPetalRate / petalArea;
            uWet = tracker.peekCrownWet(upperCluster.key);
        }

        double lLeafRate = 0.0, lPetalRate = 0.0, lWet = 0.0;
        if (underCluster != null) {
            double ownerLeafRate = tracker.peekVisibleRate(underCluster.key, false);
            double ownerPetalRate = tracker.peekVisibleRate(underCluster.key, true);
            int leafArea = Math.max(1, tracker.peekOwnerArea(underCluster.key, false));
            int petalArea = Math.max(1, tracker.peekOwnerArea(underCluster.key, true));
            lLeafRate = ownerLeafRate / leafArea;
            lPetalRate = ownerPetalRate / petalArea;
            lWet = tracker.peekCrownWet(underCluster.key);
        }

        boolean upperActive = uLeafRate > 1e-8 || uPetalRate > 1e-8;
        boolean underActive = lLeafRate > 1e-8 || lPetalRate > 1e-8;
        if (!upperActive && !underActive) {
            // Still check whether the top leaf is alive so far-horizon never drops a quiet/exhausted live tree!
            BlockState st = chunk.getBlockState(cursor.set(x, high, z));
            return LeafVisualProfile.natural(st) != null;
        }

        boolean foundAnyNaturalLeaf = false;
        boolean hasWind = false;
        int windY = Integer.MAX_VALUE;

        int uExposed = 0, uPickedY = high;
        LeafVisualProfile uPickedProfile = null;
        boolean uPickedPetal = false;
        double uAccumWeight = 0.0;

        int lExposed = 0, lPickedY = underTopY;
        LeafVisualProfile lPickedProfile = null;
        boolean lPickedPetal = false;
        double lAccumWeight = 0.0;

        BlockState state = chunk.getBlockState(cursor.set(x, high, z));
        for (int y = high; y >= low; y--) {
            BlockState below = y > level.getMinY()
                    ? chunk.getBlockState(cursor.set(x, y - 1, z))
                    : Blocks.AIR.defaultBlockState();
            var profile = LeafVisualProfile.natural(state);
            if (profile != null) {
                foundAnyNaturalLeaf = true;
                boolean inUnderstory = underCluster != null && y <= underTopY;
                double tierLeafRate = inUnderstory ? lLeafRate : uLeafRate;
                double tierPetalRate = inUnderstory ? lPetalRate : uPetalRate;
                if (tierLeafRate > 1e-8 || (tierPetalRate > 1e-8 && profile == LeafVisualProfile.FLOWERING_AZALEA)) {
                    if (!hasWind || (!far && windY - y >= 4)) {
                        double deflectW = far ? 0.0 : 1.0;
                        hasWind = ClientWindState.sampleWithShelterInto(level, x + 0.5, y + 0.5, z + 0.5, deflectW, windBuf);
                        if (!hasWind) {
                            windBuf[0] = windBuf[1] = windBuf[2] = windBuf[3] = windBuf[4] = windBuf[5] = 0;
                            hasWind = true;
                        }
                        windY = y;
                    }
                    // Respect sealed local shelter strictly (shelter == 0 -> no leaf release from inside a sealed room!)
                    if (windBuf[5] > 1e-4 && (below.isAir() || openSide(x, y, z, windBuf[0], windBuf[2], windBuf[3]))) {
                        double wLeaf = tierLeafRate;
                        double wPetal = (profile == LeafVisualProfile.FLOWERING_AZALEA) ? tierPetalRate : 0.0;
                        double wBlock = wLeaf + wPetal;
                        if (wBlock > 0.0) {
                            if (inUnderstory) {
                                lExposed++;
                                lAccumWeight += wBlock;
                                if (search.nextDouble() * lAccumWeight < wBlock) {
                                    lPickedY = y;
                                    lPickedProfile = profile;
                                    lPickedPetal = wPetal > 0.0 && (search.nextDouble() * wBlock < wPetal);
                                }
                            } else {
                                uExposed++;
                                uAccumWeight += wBlock;
                                if (search.nextDouble() * uAccumWeight < wBlock) {
                                    uPickedY = y;
                                    uPickedProfile = profile;
                                    uPickedPetal = wPetal > 0.0 && (search.nextDouble() * wBlock < wPetal);
                                }
                            }
                        }
                    }
                }
            }
            state = below;
        }

        double uTierRate = (uExposed > 0 && uPickedProfile != null)
                ? uLeafRate + (uPickedProfile == LeafVisualProfile.FLOWERING_AZALEA ? uPetalRate : 0.0)
                : 0.0;
        double lTierRate = (lExposed > 0 && lPickedProfile != null)
                ? lLeafRate + (lPickedProfile == LeafVisualProfile.FLOWERING_AZALEA ? lPetalRate : 0.0)
                : 0.0;
        double totalTierRate = uTierRate + lTierRate;
        if (totalTierRate > 0.0) {
            boolean pickUnder = lTierRate > 0.0 && (uTierRate <= 0.0 || search.nextDouble() * totalTierRate < lTierRate);
            c.rate = totalTierRate;
            if (pickUnder) {
                c.y = lPickedY;
                c.profile = lPickedProfile;
                c.petalChannel = lPickedPetal;
                c.crownWet = lWet;
            } else {
                c.y = uPickedY;
                c.profile = uPickedProfile;
                c.petalChannel = uPickedPetal;
                c.crownWet = uWet;
            }
        }
        return foundAnyNaturalLeaf;
    }

    private boolean openSide(int x, int y, int z, double wx, double wz, double speed) {
        if (speed < 0.1) return false;
        Direction d = downwind(wx, wz);
        int nx = x + d.getStepX(), nz = z + d.getStepZ();
        return RainTrace.loaded(level, nx, nz) && level.getBlockState(cursor.set(nx, y, nz)).isAir();
    }

    private static Direction downwind(double wx, double wz) {
        if (Math.abs(wx) > Math.abs(wz)) return wx > 0 ? Direction.EAST : Direction.WEST;
        return wz > 0 ? Direction.SOUTH : Direction.NORTH;
    }

    private void detach(Minecraft mc, Column c, ArrayList<Ticket> owner, boolean far) {
        if (!RainTrace.loaded(level, c.x, c.z)) return;
        BlockPos pos = new BlockPos(c.x, c.y, c.z);
        var state = level.getBlockState(pos);
        if (LeafVisualProfile.natural(state) != c.profile) return;
        boolean ok = ClientWindState.sampleWithShelterInto(level, c.x + 0.5, c.y + 0.5, c.z + 0.5,
                far ? 0.0 : 1.0, windBuf);
        if (!ok || windBuf[5] <= 1e-4) return;
        double wx = windBuf[0], wy = windBuf[1], wz = windBuf[2], speed = windBuf[3], gust = windBuf[4];

        Direction face;
        if (level.getBlockState(pos.below()).isAir()) face = Direction.DOWN;
        else if (openSide(c.x, c.y, c.z, wx, wz, speed)) face = downwind(wx, wz);
        else if (speed > 2.0 && level.getBlockState(pos.above()).isAir()) face = Direction.UP;
        else return;

        double x = c.x + 0.5 + face.getStepX() * 0.57 + (face.getStepX() == 0 ? events.nextDouble(-0.34, 0.34) : 0);
        double y = c.y + 0.5 + face.getStepY() * 0.57;
        double z = c.z + 0.5 + face.getStepZ() * 0.57 + (face.getStepZ() == 0 ? events.nextDouble(-0.34, 0.34) : 0);
        // Channel was already chosen physically before particle creation (no secondary 30% roll!)
        var shape = c.profile.shapeForChannel(c.petalChannel);
        SpeciesPhysics sp = c.profile.speciesPhysics(shape);
        boolean dryWind = c.crownWet < 0.08 && speed >= 2.0;
        int tint = c.profile.tint(mc.getBlockColors(), level, state, pos, shape, dryWind, events, EXACT);
        var leaf = new AerodynamicLeafParticle(level, x, y, z, shape.sprite(mc), tint,
                sp, shape.radius, c.crownWet,
                wx, wy, wz, speed, gust, false);
        mc.particleEngine.add(leaf);
        owner.add(new Ticket(leaf, ticks));
    }

    /** In-place order-preserving compaction (exact same surviving order as ArrayList.removeIf, zero BitSet/lambda). */
    private static void compactTickets(ArrayList<Ticket> list, int nowTick, int lx, int lz, double keepRadiusSq) {
        int n = list.size();
        int w = 0;
        for (int i = 0; i < n; i++) {
            Ticket t = list.get(i);
            if (t.expired(nowTick) || t.beyondSq(lx, lz, keepRadiusSq)) {
                continue;
            }
            if (w != i) list.set(w, t);
            w++;
        }
        while (list.size() > w) list.removeLast();
    }

    private record Ticket(Particle particle, int birth, int lifetime) {
        Ticket(Particle p, int tick) { this(p, tick, p.getLifetime()); }
        void remove() { particle.remove(); }
        boolean beyond(int x, int z, int radius) {
            return beyondSq(x, z, (double) radius * radius);
        }
        boolean beyondSq(int x, int z, double radiusSq) {
            double minX, minZ;
            if (particle instanceof AerodynamicLeafParticle leaf) {
                minX = leaf.boxMinX();
                minZ = leaf.boxMinZ();
            } else {
                var box = particle.getBoundingBox();
                minX = box.minX;
                minZ = box.minZ;
            }
            double dx = minX - x, dz = minZ - z;
            if (dx * dx + dz * dz <= radiusSq) return false;
            remove();
            return true;
        }
        boolean expired(int tick) {
            if (!particle.isAlive()) return true;
            if (tick - birth <= Math.max(lifetime, particle.getLifetime()) + 6) return false;
            remove();
            return true;
        }
    }

    static final class Column {
        int x, y, z;
        int lastSurveyY = Integer.MIN_VALUE;
        int lastSurveyTick = Integer.MIN_VALUE;
        double rate;
        double crownWet;
        boolean petalChannel;
        LeafVisualProfile profile;
    }
}
