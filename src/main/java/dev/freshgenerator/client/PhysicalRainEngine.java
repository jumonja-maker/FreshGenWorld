package dev.freshgenerator.client;

import dev.freshgenerator.core.climate.RainSpectrum;
import dev.freshgenerator.core.climate.RainSpectrum.Regime;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;

import java.util.SplittableRandom;

import it.unimi.dsi.fastutil.doubles.DoubleArrayList;

import static dev.freshgenerator.core.climate.LeafAerodynamics.TICK;

/**
 * Struct-of-Arrays (SoA) physical rain and storm-spray simulator.
 *
 * <p>Simulates up to 9,216 discrete multi-spectrum droplets ({@code LARGE_DROP}, {@code MEDIUM_DROP},
 * {@code DRIZZLE_DROP}, and wind-whipped {@code STORM_SPRAY}) driven by the exact same 3D
 * {@link ClientWindState} vector as falling leaves and needles. Respects {@code SnowCover} snow lines,
 * computes slanted upwind roof/wall/canopy shelter, and generates physical impact splashes + wind-sheared
 * surface spray without touching vanilla rain audio.
 */
public final class PhysicalRainEngine {
    static final int MAX_DROPS = 9216;
    private static final int MAX_SPAWNS_PER_TICK = 640;
    private static final int MAX_SPLASHES_PER_TICK = 48;

    private static PhysicalRainEngine current;

    private final ClientLevel level;
    private final SplittableRandom rng = new SplittableRandom();
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private final RainTrace.Cells cells = new RainTrace.Cells();
    private static final int IMPACT_RADIUS = 18;
    private static final int SIDE = 2 * IMPACT_RADIUS + 1;
    private final double[] highestDrop = new double[SIDE * SIDE];
    private final DoubleArrayList pendingSplashes = new DoubleArrayList(6 * 100);
    private final double[] windBuf = new double[5];

    // Zero-alloc SoA droplet state (double positions for bit-clean precision at +-30,000,000)
    final double[] x = new double[MAX_DROPS];
    final double[] y = new double[MAX_DROPS];
    final double[] z = new double[MAX_DROPS];
    final double[] xo = new double[MAX_DROPS];
    final double[] yo = new double[MAX_DROPS];
    final double[] zo = new double[MAX_DROPS];
    final float[] vx = new float[MAX_DROPS];
    final float[] vy = new float[MAX_DROPS];
    final float[] vz = new float[MAX_DROPS];
    final float[] fallSpeed = new float[MAX_DROPS];
    final float[] halfWidth = new float[MAX_DROPS];
    final float[] baseAlpha = new float[MAX_DROPS];
    final float[] sizeJitter = new float[MAX_DROPS];
    final byte[] kind = new byte[MAX_DROPS];
    final short[] age = new short[MAX_DROPS];
    final short[] maxAge = new short[MAX_DROPS];
    final int[] lightCoords = new int[MAX_DROPS];

    int activeCount;
    private double lastCamX, lastCamY, lastCamZ;
    private boolean hasCamPos;
    private int ticks;

    private PhysicalRainEngine(ClientLevel level) {
        this.level = level;
    }

    static PhysicalRainEngine instance(ClientLevel level) {
        return current != null && current.level == level ? current : null;
    }

    public static boolean isActive(ClientLevel level) {
        var cfg = FreshParticleSettings.get();
        if (level == null || !ClientWindState.active(level)
                || !cfg.physicalRainEnabled() || cfg.rainDensityPercent() <= 0) {
            return false;
        }
        return level.getRainLevel(1f) > 0.005f || (current != null && current.level == level && current.activeCount > 0);
    }

    /** Vanilla asks before droplet motion and wind deflection have been resolved. Forward the
     * request immediately if no physical rain is active. Otherwise keep its original arguments
     * until this tick's actual coverage is known, including at a roof edge. */
    public static boolean handleSplash(ClientLevel level, double x, double y, double z,
                                       double dx, double dy, double dz) {
        if (!isActive(level)) return false;
        if (!FreshParticleSettings.get().rainSplashesEnabled()) return true;
        var engine = instance(level);
        if (engine == null || engine.activeCount == 0 || !level.tickRateManager().runsNormally()
                || Minecraft.getInstance().isPaused()) return false;
        DoubleArrayList queue = engine.pendingSplashes;
        queue.add(x); queue.add(y); queue.add(z);
        queue.add(dx); queue.add(dy); queue.add(dz);
        return true;
    }

    // Only the area in which stepCollide can make splashes may be claimed. In particular,
    // a drop below the roof cannot claim vanilla rain on top, nor can a neighbouring column.
    static int splashIndex(int x, int z, double cameraX, double cameraZ) {
        int dx = x - Mth.floor(cameraX) + IMPACT_RADIUS;
        int dz = z - Mth.floor(cameraZ) + IMPACT_RADIUS;
        return dx < 0 || dx >= SIDE || dz < 0 || dz >= SIDE ? -1 : dx + dz * SIDE;
    }

    private void cover(int x, double height, int z) {
        int index = splashIndex(x, z, lastCamX, lastCamZ);
        if (index >= 0 && height > highestDrop[index]) highestDrop[index] = height;
    }

    private boolean covers(double x, double y, double z) {
        double dx = lastCamX - x, dy = lastCamY - y, dz = lastCamZ - z;
        if (dx * dx + dy * dy + dz * dz >= IMPACT_RADIUS * IMPACT_RADIUS) return false;
        int index = splashIndex(Mth.floor(x), Mth.floor(z), lastCamX, lastCamZ);
        return index >= 0 && highestDrop[index] >= y;
    }

    private void releaseUncoveredSplashes() {
        if (pendingSplashes.isEmpty()) return;
        // Count actual rain in each column, even when its random impact emission is silent.
        // Fine spray below a roof and mist without a splash model do not replace vanilla.
        for (int i = 0; i < activeCount; i++) {
            if (kind[i] == RainSpectrum.LARGE_DROP || kind[i] == RainSpectrum.MEDIUM_DROP) {
                cover(Mth.floor(x[i]), y[i], Mth.floor(z[i]));
            }
        }
        for (int i = 0; i < pendingSplashes.size(); i += 6) {
            double px = pendingSplashes.getDouble(i);
            double py = pendingSplashes.getDouble(i + 1);
            double pz = pendingSplashes.getDouble(i + 2);
            if (!covers(px, py, pz)) {
                level.addParticle(ParticleTypes.RAIN, px, py, pz, pendingSplashes.getDouble(i + 3),
                        pendingSplashes.getDouble(i + 4), pendingSplashes.getDouble(i + 5));
            }
        }
        pendingSplashes.clear();
    }

    public static int renderableCount(ClientLevel level) {
        var c = instance(level);
        return c == null ? 0 : c.activeCount;
    }

    public static void clear() {
        if (current != null) {
            current.activeCount = 0;
            current = null;
        }
    }

    static void tick(Minecraft mc) {
        ClientLevel level = mc.level;
        var cfg = FreshParticleSettings.get();
        ParticleStatus status = mc.options.particles().get();
        int baseCap = switch (status) {
            case ALL -> 7680;
            case DECREASED -> 3200;
            case MINIMAL -> 0;
        };
        int cap = cfg.physicalRainEnabled() && cfg.rainDensityPercent() > 0 && baseCap > 0
                ? Math.min(MAX_DROPS, Math.round(baseCap * (cfg.rainDensityPercent() / 100.0f)))
                : 0;
        if (cap <= 0 || level == null || !ClientWindState.active(level)) {
            clear();
            return;
        }
        if (mc.isPaused() || !level.tickRateManager().runsNormally()) return;
        Regime regime = ClientWindState.cameraRegime(level);
        boolean raining = regime.intensity() > 0.005;
        if (!raining && (current == null || current.activeCount == 0)) {
            return;
        }
        if (current == null || current.level != level) {
            current = new PhysicalRainEngine(level);
        }
        PhysicalRainEngine engine = current;
        if (!engine.pendingSplashes.isEmpty()) java.util.Arrays.fill(engine.highestDrop, Double.NEGATIVE_INFINITY);
        engine.update(mc, regime, cap, raining, cfg);
        engine.releaseUncoveredSplashes();
    }

    private void update(Minecraft mc, Regime regime, int cap, boolean raining, FreshParticleSettings cfg) {
        ticks++;
        Vec3 cam = mc.gameRenderer.mainCamera().position();
        double camVx = hasCamPos ? Math.clamp((cam.x - lastCamX) / TICK, -24.0, 24.0) : 0.0;
        double camVz = hasCamPos ? Math.clamp((cam.z - lastCamZ) / TICK, -24.0, 24.0) : 0.0;
        lastCamX = cam.x;
        lastCamY = cam.y;
        lastCamZ = cam.z;
        hasCamPos = true;

        int weatherRadius = mc.options.weatherRadius().get();
        double spawnRadius = Math.clamp(Math.min(cfg.rainRenderDistance(), weatherRadius + 16), 12.0, 40.0);
        double maxDistSq = (spawnRadius + 10.0) * (spawnRadius + 10.0);

        // Ambient 3D wind at camera height for upwind spawn lead compensation
        double camWx = 0, camWy = 0, camWz = 0;
        if (ClientWindState.sampleAmbientInto(level, cam.x, cam.y + 6.0, cam.z, windBuf)) {
            camWx = windBuf[0];
            camWy = windBuf[1];
            camWz = windBuf[2];
        }

        // 1. Advance existing drops & collide against terrain/buildings/trees/water
        int splashesLeft = cfg.rainSplashesEnabled() ? MAX_SPLASHES_PER_TICK : 0;
        int i = 0;
        while (i < activeCount) {
            short nextAge = (short) (age[i] + 1);
            age[i] = nextAge;
            if (nextAge >= maxAge[i]) {
                removeSwap(i);
                continue;
            }
            double cx = x[i], cy = y[i], cz = z[i];
            double dxCam = cx - cam.x, dyCam = cy - cam.y, dzCam = cz - cam.z;
            if (dxCam * dxCam + dzCam * dzCam > maxDistSq || dyCam < -18.0 || dyCam > 30.0) {
                removeSwap(i);
                continue;
            }
            int bx = Mth.floor(cx), by = Mth.floor(cy), bz = Mth.floor(cz);
            LevelChunk chunk = level.getChunkSource().getChunk(bx >> 4, bz >> 4, ChunkStatus.FULL, false);
            if (chunk == null) {
                removeSwap(i);
                continue;
            }

            xo[i] = cx;
            yo[i] = cy;
            zo[i] = cz;

            byte k = kind[i];
            boolean fine = (k == RainSpectrum.DRIZZLE_DROP || k == RainSpectrum.STORM_SPRAY);
            // Refresh wind vector: fine drizzle & storm spray query full 3D obstacle deflection so they curve around trees & walls!
            int windStride = fine ? 2 : 3;
            if (((nextAge + i) % windStride) == 0) {
                boolean ok = fine
                        ? ClientWindState.sampleInto(level, cx, cy, cz, windBuf)
                        : ClientWindState.sampleAmbientInto(level, cx, cy, cz, windBuf);
                if (ok) {
                    double relax = RainSpectrum.relaxationFactor(k, TICK * windStride);
                    double targetVx = windBuf[0];
                    double targetVy = windBuf[1] - fallSpeed[i];
                    double targetVz = windBuf[2];
                    if (fine) {
                        // Subtle micro-turbulence shimmer in gusts for airborne spray/drizzle
                        double jitter = (k == RainSpectrum.STORM_SPRAY ? 0.55 : 0.25) * (0.4 + Math.max(0.0, windBuf[4]));
                        targetVx += (rng.nextDouble() - 0.5) * jitter;
                        targetVy += (rng.nextDouble() - 0.5) * jitter * 0.7;
                        targetVz += (rng.nextDouble() - 0.5) * jitter;
                    }
                    vx[i] = (float) (vx[i] + relax * (targetVx - vx[i]));
                    vy[i] = (float) (vy[i] + relax * (targetVy - vy[i]));
                    vz[i] = (float) (vz[i] + relax * (targetVz - vz[i]));
                }
            }

            double nx = cx + vx[i] * TICK;
            double ny = cy + vy[i] * TICK;
            double nz = cz + vz[i] * TICK;

            // Fast open-sky bypass above MOTION_BLOCKING heightmap
            int topY = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz);
            if (cy > topY + 2.0 && ny > topY + 2.0 && Mth.floor(nx) == bx && Mth.floor(nz) == bz) {
                x[i] = nx;
                y[i] = ny;
                z[i] = nz;
                if ((nextAge & 7) == 0) {
                    lightCoords[i] = LightCoordsUtil.getLightCoords(level, cursor.set(bx, Math.max(by, topY + 1), bz));
                }
                i++;
                continue;
            }

            // Check the whole segment, including any column entered from the side.
            int hitResult = stepCollide(cx, cy, cz, nx, ny, nz, k, regime, cam, splashesLeft > 0);
            if (hitResult < 0) {
                if (hitResult == -2) splashesLeft--;
                removeSwap(i);
                continue;
            }
            if (hitResult == 1) {
                // Percolated through porous foliage with damping
                vx[i] *= 0.55f;
                vy[i] *= 0.65f;
                vz[i] *= 0.55f;
            }
            x[i] = nx;
            y[i] = ny;
            z[i] = nz;
            if ((nextAge & 3) == 0) {
                lightCoords[i] = LightCoordsUtil.getLightCoords(level, cursor.set(Mth.floor(nx), Mth.floor(ny), Mth.floor(nz)));
            }
            i++;
        }

        // 2. Spawn fresh multi-spectrum drops & storm spray up to target density
        if (!raining) return;
        int targetCount = Math.min(cap, (int) Math.round(cap * regime.densityFactor()));
        int deficit = targetCount - activeCount;
        if (deficit <= 0) return;

        int toSpawn = Math.min(MAX_SPAWNS_PER_TICK, Math.max(24, deficit / 4 + 12));
        for (int s = 0; s < toSpawn && activeCount < targetCount; s++) {
            spawnDrop(cam, camVx, camVz, camWx, camWy, camWz, spawnRadius, regime);
        }
    }

    /**
     * Steps along the slanted segment. Air and full blocks use the allocation-free grid walk.
     * Returns: 0 = clear, 1 = percolated through leaves, -1 = stopped silently, -2 = stopped + spawned splash.
     */
    private int stepCollide(double x0, double y0, double z0, double x1, double y1, double z1,
                            byte k, Regime regime, Vec3 cam, boolean allowSplash) {
        double dx = x1 - x0, dy = y1 - y0, dz = z1 - z0;
        cells.start(x0, y0, z0, x1, y1, z1);
        boolean percolated = false;
        do {
            int bx = cells.x, by = cells.y, bz = cells.z;
            LevelChunk ch = level.getChunkSource().getChunk(bx >> 4, bz >> 4, ChunkStatus.FULL, false);
            if (ch == null) return -1;
            BlockState st = ch.getBlockState(cursor.set(bx, by, bz));
            FluidState fl = st.getFluidState();
            if (st.isAir() && fl.isEmpty()) continue;

            double px = x0 + dx * cells.entry, py = y0 + dy * cells.entry, pz = z0 + dz * cells.entry;
            if (st.is(BlockTags.LEAVES)) {
                // Porous canopy: large/medium mostly caught on foliage; drizzle/spray percolate through
                if (k == RainSpectrum.DRIZZLE_DROP || k == RainSpectrum.STORM_SPRAY) {
                    if (rng.nextDouble() < 0.22) return -1;
                } else if (rng.nextDouble() < 0.72) {
                    // During storm squalls, gusts strip fine spindrift spray off wet crowns!
                    if (regime.squall() > 0.35 && activeCount < MAX_DROPS - 1 && rng.nextDouble() < 0.20 * regime.squall()) {
                        spawnSprayAt(px, py + 0.15, pz, regime);
                    }
                    return -1;
                }
                // A leaf and the solid roof immediately below it can both be crossed this tick.
                percolated = true;
                continue;
            }

            double solid = solidEntry(st, x0, y0, z0, x1, y1, z1);
            double liquid = fl.isEmpty() ? Double.POSITIVE_INFINITY
                    : RainTrace.fluidEntry(level, cursor, fl, cells, x0, y0, z0, dx, dy, dz);
            double contact = Math.min(solid, liquid);
            if (contact <= cells.exit() + 1e-8) {
                px = x0 + dx * contact;
                py = y0 + dy * contact;
                pz = z0 + dz * contact;
                boolean spawnedSplash = false;
                if (allowSplash && (k == RainSpectrum.LARGE_DROP || k == RainSpectrum.MEDIUM_DROP)) {
                    double dSq = (px - cam.x) * (px - cam.x) + (py - cam.y) * (py - cam.y) + (pz - cam.z) * (pz - cam.z);
                    if (dSq < IMPACT_RADIUS * IMPACT_RADIUS) {
                        if (!pendingSplashes.isEmpty()) cover(bx, by + 1.0, bz);
                        boolean hot = liquid < solid ? fl.is(FluidTags.LAVA)
                                : st.is(Blocks.MAGMA_BLOCK) || CampfireBlock.isLitCampfire(st);
                        double hitY = py + 0.01;
                        if (hot || rng.nextDouble() < (k == RainSpectrum.LARGE_DROP ? 0.55 : 0.28)) {
                            level.addParticle(hot ? ParticleTypes.SMOKE : ParticleTypes.RAIN, px, hitY, pz, 0, 0, 0);
                            spawnedSplash = true;
                        }
                        // High-energy storm impacts shear off fine wind-blown spray droplets!
                        if (!hot && k == RainSpectrum.LARGE_DROP && regime.squall() > 0.32
                                && activeCount < MAX_DROPS - 1 && rng.nextDouble() < 0.32 * regime.squall()) {
                            spawnSprayAt(px, hitY + 0.12, pz, regime);
                        }
                    }
                }
                return spawnedSplash ? -2 : -1;
            }
        } while (cells.advance());
        return percolated ? 1 : 0;
    }

    private double solidEntry(BlockState state, double x0, double y0, double z0,
                              double x1, double y1, double z1) {
        var shape = state.getCollisionShape(level, cursor);
        if (shape.isEmpty()) return Double.POSITIVE_INFINITY;
        if (state.isCollisionShapeFullBlock(level, cursor)) return cells.entry;
        // Only partial shapes such as slabs, trapdoors and stairs need a precise intersection.
        var from = new Vec3(x0, y0, z0);
        var to = new Vec3(x1, y1, z1);
        var hit = shape.clip(from, to, cursor);
        if (hit == null) return Double.POSITIVE_INFINITY;
        if (hit.isInside()) return cells.entry;
        return Math.max(cells.entry, Math.sqrt(from.distanceToSqr(hit.getLocation()) / from.distanceToSqr(to)));
    }

    private void spawnDrop(Vec3 cam, double camVx, double camVz,
                           double camWx, double camWy, double camWz,
                           double radius, Regime regime) {
        int k = RainSpectrum.pickKind(regime, rng.nextDouble());
        double r01 = rng.nextDouble();
        double wt = RainSpectrum.fallSpeed(k, r01);

        // Stratified polar distribution with near-camera weighting so foreground feels crisp and volumetric
        double ang = rng.nextDouble() * Math.TAU;
        double radFrac = Math.pow(rng.nextDouble(), 0.62);
        double dist = 0.8 + radFrac * (radius - 0.8);

        double deltaY;
        if (k == RainSpectrum.STORM_SPRAY) {
            // Storm spray fills lower air column near ground, roofs, and crowns (-4 .. +12 blocks)
            deltaY = -4.0 + rng.nextDouble() * 16.0;
        } else if (k == RainSpectrum.DRIZZLE_DROP) {
            deltaY = -2.0 + rng.nextDouble() * 18.0;
        } else {
            // Spawn both overhead and throughout the visible volume so rain fills space immediately
            deltaY = rng.nextDouble() < 0.55 ? (8.0 + rng.nextDouble() * 14.0) : (-2.0 + rng.nextDouble() * 12.0);
        }

        // Upwind + camera-velocity lead compensation so strong winds never blow the rain cylinder past the player
        double leadTime = Math.clamp(Math.max(0.0, deltaY) / Math.max(3.5, wt), 0.0, 2.2) * 0.68;
        double sx = cam.x + Math.cos(ang) * dist - camWx * leadTime + camVx * 0.45;
        double sz = cam.z + Math.sin(ang) * dist - camWz * leadTime + camVz * 0.45;
        double sy = cam.y + deltaY;

        int bx = Mth.floor(sx), by = Mth.floor(sy), bz = Mth.floor(sz);
        LevelChunk chunk = level.getChunkSource().getChunk(bx >> 4, bz >> 4, ChunkStatus.FULL, false);
        if (chunk == null) return;

        int topY = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz);
        // ChunkAccess.getHeight returns the occupied block Y, not the top face.
        // A drop at Y + 0.99 is still inside a full roof at Y.
        if (by <= topY && (by < topY - 12 || !chunk.getBlockState(cursor.set(bx, by, bz)).isAir())) return;

        // Respect SnowCover snow line & dry biomes (no rain in deserts or above mountain snow line!)
        if (level.getPrecipitationAt(cursor.set(bx, Math.max(by, topY + 1), bz)) != Biome.Precipitation.RAIN) {
            return;
        }

        // Sample exact local 3D wind at spawn point for unified initial velocity
        double ux = camWx, uy = camWy, uz = camWz;
        if (k == RainSpectrum.DRIZZLE_DROP || k == RainSpectrum.STORM_SPRAY) {
            if (!ClientWindState.sampleInto(level, sx, sy, sz, windBuf)) return;
            if (windBuf[3] < 0.05 && k == RainSpectrum.STORM_SPRAY) return; // no spray inside sheltered rooms
            ux = windBuf[0];
            uy = windBuf[1];
            uz = windBuf[2];
        } else if (ClientWindState.sampleAmbientInto(level, sx, sy, sz, windBuf)) {
            ux = windBuf[0];
            uy = windBuf[1];
            uz = windBuf[2];
        }

        if (by <= topY && !slantedSkyOpen(sx, sy, sz, ux, uy - wt, uz)) return;

        int idx = activeCount++;
        x[idx] = xo[idx] = sx;
        y[idx] = yo[idx] = sy;
        z[idx] = zo[idx] = sz;
        vx[idx] = (float) ux;
        vy[idx] = (float) (uy - wt);
        vz[idx] = (float) uz;
        fallSpeed[idx] = (float) wt;
        double jit = rng.nextDouble();
        sizeJitter[idx] = (float) jit;
        halfWidth[idx] = (float) RainSpectrum.halfWidth(k, jit);
        baseAlpha[idx] = (float) RainSpectrum.baseAlpha(k, regime.intensity(), regime.squall());
        kind[idx] = (byte) k;
        age[idx] = 0;
        maxAge[idx] = (short) switch (k) {
            case RainSpectrum.LARGE_DROP -> 34 + rng.nextInt(18);
            case RainSpectrum.MEDIUM_DROP -> 44 + rng.nextInt(22);
            case RainSpectrum.DRIZZLE_DROP -> 65 + rng.nextInt(35);
            case RainSpectrum.STORM_SPRAY -> 26 + rng.nextInt(26);
            default -> 40;
        };
        lightCoords[idx] = LightCoordsUtil.getLightCoords(level, cursor.set(bx, Math.max(by, topY + 1), bz));
    }

    /** Spawns a wind-whipped storm spray wisp from a wet roof, crown, or ground impact. */
    private void spawnSprayAt(double sx, double sy, double sz, Regime regime) {
        if (activeCount >= MAX_DROPS) return;
        // A grazing impact can put the proposed spray origin inside a wall.
        cursor.set(Mth.floor(sx), Mth.floor(sy), Mth.floor(sz));
        LevelChunk ch = level.getChunkSource().getChunk(cursor.getX() >> 4, cursor.getZ() >> 4, ChunkStatus.FULL, false);
        if (ch == null || !ch.getBlockState(cursor).isAir()) return;
        if (!ClientWindState.sampleInto(level, sx, sy, sz, windBuf)) return;
        if (windBuf[3] < 2.0) return;

        int idx = activeCount++;
        x[idx] = xo[idx] = sx;
        y[idx] = yo[idx] = sy;
        z[idx] = zo[idx] = sz;
        double wt = RainSpectrum.fallSpeed(RainSpectrum.STORM_SPRAY, rng.nextDouble());
        vx[idx] = (float) (windBuf[0] * (0.75 + 0.35 * rng.nextDouble()));
        vy[idx] = (float) (windBuf[1] + 0.45 + 0.85 * rng.nextDouble() - wt * 0.4);
        vz[idx] = (float) (windBuf[2] * (0.75 + 0.35 * rng.nextDouble()));
        fallSpeed[idx] = (float) wt;
        double jit = rng.nextDouble();
        sizeJitter[idx] = (float) jit;
        halfWidth[idx] = (float) (RainSpectrum.halfWidth(RainSpectrum.STORM_SPRAY, jit) * 0.90);
        baseAlpha[idx] = (float) (RainSpectrum.baseAlpha(RainSpectrum.STORM_SPRAY, regime.intensity(), regime.squall()) * 0.92);
        kind[idx] = (byte) RainSpectrum.STORM_SPRAY;
        age[idx] = 0;
        maxAge[idx] = (short) (18 + rng.nextInt(18));
        lightCoords[idx] = LightCoordsUtil.getLightCoords(level, cursor.set(Mth.floor(sx), Mth.floor(sy), Mth.floor(sz)));
    }

    /**
     * Traces backwards along the slanted rain arrival vector (up to 14 blocks upwind & upward) to check
     * whether wind-blown rain can physically reach {@code (sx, sy, sz)} under an overhang or porch.
     */
    private boolean slantedSkyOpen(double sx, double sy, double sz, double vx, double vy, double vz) {
        double mag = Math.sqrt(vx * vx + vy * vy + vz * vz);
        if (mag < 1e-4) return false;
        if (vy >= 0.0) return false;
        double scale = 14.0 / mag;
        double ex = sx - vx * scale, ey = sy - vy * scale, ez = sz - vz * scale;
        cells.start(sx, sy, sz, ex, ey, ez);
        while (cells.advance()) {
            int bx = cells.x, by = cells.y, bz = cells.z;
            LevelChunk ch = level.getChunkSource().getChunk(bx >> 4, bz >> 4, ChunkStatus.FULL, false);
            if (ch == null) return false;
            if (by > ch.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz)) return true;
            BlockState st = ch.getBlockState(cursor.set(bx, by, bz));
            if (!st.isAir() && !st.is(BlockTags.LEAVES) && solidEntry(st, sx, sy, sz, ex, ey, ez) <= cells.exit() + 1e-8) return false;
        }
        return false;
    }

    private void removeSwap(int idx) {
        int last = --activeCount;
        if (idx != last) {
            x[idx] = x[last];
            y[idx] = y[last];
            z[idx] = z[last];
            xo[idx] = xo[last];
            yo[idx] = yo[last];
            zo[idx] = zo[last];
            vx[idx] = vx[last];
            vy[idx] = vy[last];
            vz[idx] = vz[last];
            fallSpeed[idx] = fallSpeed[last];
            halfWidth[idx] = halfWidth[last];
            baseAlpha[idx] = baseAlpha[last];
            sizeJitter[idx] = sizeJitter[last];
            kind[idx] = kind[last];
            age[idx] = age[last];
            maxAge[idx] = maxAge[last];
            lightCoords[idx] = lightCoords[last];
        }
    }
}
