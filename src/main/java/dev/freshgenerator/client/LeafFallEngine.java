package dev.freshgenerator.client;

import dev.freshgenerator.core.climate.LeafAerodynamics;
import dev.freshgenerator.core.climate.LeafAerodynamics.WetCrown;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.SplittableRandom;

/**
 * Client-thread owner for wind-driven falling leaves and needles.
 *
 * <p>Never wipes flying leaves when moving or flying rapidly. Combines a smooth toroidal near-canopy
 * census (33x33) with a lazy per-chunk canopy index ({@link ChunkCanopyIndex}) across mid and far
 * horizon rings up to 256+ blocks so distant forests visibly shed leaves in the same world wind.
 */
public final class LeafFallEngine {
    private static final boolean EXACT = Boolean.getBoolean("freshgenerator.exactLeafColors");
    static final int RADIUS = 16, WIDTH = RADIUS * 2 + 1, AREA = WIDTH * WIDTH;
    private static final int BELOW = 6, ABOVE = 34, PROBES_PER_TICK = 72;
    private static final int MAX_CANOPY_RADIUS = 256;

    private static LeafFallEngine current;
    private final ClientLevel level;
    private final Entity camera;
    private final Column[] columns = new Column[AREA];
    private final ChunkCanopyIndex canopyIndex = new ChunkCanopyIndex();
    private final ChunkCanopyIndex.Pick canopyPick = new ChunkCanopyIndex.Pick();
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private final double[] windBuf = new double[5];
    private final ArrayList<Ticket> leaves = new ArrayList<>(700);
    private final ArrayList<Ticket> distant = new ArrayList<>(1300);
    private final Column candidate = new Column();
    private final SplittableRandom horizon = new SplittableRandom();
    private final SplittableRandom search = new SplittableRandom();
    private final SplittableRandom events = new SplittableRandom();
    private boolean surveyLeaves;
    private int probe, ticks, lastX, lastY, lastZ;

    private LeafFallEngine(ClientLevel level, Entity camera) {
        this.level = level;
        this.camera = camera;
        for (int i = 0; i < AREA; i++) columns[i] = new Column();
    }

    public static void clear() {
        if (current == null) return;
        current.leaves.forEach(Ticket::remove);
        current.distant.forEach(Ticket::remove);
        current.canopyIndex.clear();
        current = null;
    }

    static void onChunkUnload(ChunkPos pos) {
        if (current != null) current.canopyIndex.unload(pos);
    }

    static int limit(ParticleStatus status) {
        return switch (status) {
            case ALL -> 2000;
            case DECREASED -> 700;
            case MINIMAL -> 0;
        };
    }

    /** Only FallingParticlesLeavesBlock delegates here. LeavesBlock.animateTick and ambient leaf sounds still run. */
    public static boolean replaces(Level level, Block block) {
        return level instanceof ClientLevel client
                && ClientWindState.active(client)
                && FreshParticleSettings.get().leavesEnabled()
                && LeafVisualProfile.of(block) != null;
    }

    public static void tick(Minecraft mc) {
        ClientLevel level = mc.level;
        Entity camera = mc.getCameraEntity();
        var cfg = FreshParticleSettings.get();
        int baseCap = limit(mc.options.particles().get());
        int cap = !cfg.leavesEnabled() || cfg.leafAmountPercent() <= 0
                ? 0
                : Math.max(1, Math.round(baseCap * (cfg.leafAmountPercent() / 100.0f)));
        if (level == null || camera == null || !ClientWindState.active(level)) {
            clear();
            return;
        }
        if (mc.isPaused()) return;
        BlockPos center = mc.gameRenderer.mainCamera().blockPosition();
        // Never wipe airborne leaves on fast flight or movement — only reset on world/camera entity change.
        if (current == null || current.level != level || current.camera != camera) {
            clear();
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
        int configuredRadius = Math.min(MAX_CANOPY_RADIUS, cfg.leafRenderDistance());
        int effectiveRadius = Math.min(configuredRadius, LeafHorizon.radius(mc.options.getEffectiveRenderDistance()));
        int keepRadius = effectiveRadius + 48;

        leaves.removeIf(t -> t.expired(ticks) || t.beyond(lastX, lastZ, keepRadius));
        distant.removeIf(t -> t.expired(ticks) || t.beyond(lastX, lastZ, keepRadius));
        int distantCap = (cap * 65) / 100;
        while (distant.size() > distantCap) distant.removeLast().remove();
        while (leaves.size() + distant.size() > cap) {
            if (!leaves.isEmpty()) leaves.removeLast().remove();
            else if (!distant.isEmpty()) distant.removeLast().remove();
            else break;
        }

        surveyLeaves = cap > 0;
        if (!surveyLeaves) {
            leaves.forEach(Ticket::remove);
            distant.forEach(Ticket::remove);
            leaves.clear();
            distant.clear();
            return;
        }

        for (int i = 0; i < PROBES_PER_TICK; i++) {
            probe = nextSlot(probe);
            survey(columns[probe], coordinate(lastX, probe % WIDTH), coordinate(lastZ, probe / WIDTH), false, Integer.MIN_VALUE);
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
        double dt = (cap >= 2000 ? 1.0 : 0.45) * LeafAerodynamics.TICK * amountScale;
        int localBudget = Math.max(0, cap - distant.size());
        if (leaves.size() < localBudget && total > 0) {
            int count = LeafAerodynamics.arrivals(total * dt, events);
            for (int i = 0; i < count && leaves.size() < localBudget; i++) {
                Column c = select(total);
                if (c != null && (leaves.size() < localBudget * 0.92 || Math.abs(c.x - lastX) + Math.abs(c.z - lastZ) <= 14)) {
                    detach(mc, c, leaves, false);
                }
            }
        }
        int farBudget = Math.min(cap - leaves.size(), distantCap);
        if (distant.size() < farBudget && effectiveRadius > RADIUS + 4) {
            sampleHorizon(mc, effectiveRadius, farBudget, dt);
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

    private void sampleHorizon(Minecraft mc, int radius, int budget, double dt) {
        double yaw = Math.toRadians(mc.gameRenderer.mainCamera().yRot());
        double windAngle = ClientWindState.synopticAngle(level);
        for (int i = 0; i < LeafHorizon.PROBES && distant.size() < budget; i++) {
            var target = LeafHorizon.pick(i, radius, yaw, windAngle, horizon);
            if (target == null) continue;
            int tx = lastX + target.dx(), tz = lastZ + target.dz();
            int cx = tx >> 4, cz = tz >> 4;
            boolean allowRefresh = (i & 7) == 0 && Math.abs(target.dx()) + Math.abs(target.dz()) < 96;
            if (!canopyIndex.pickColumn(level, cx, cz, ticks, allowRefresh, horizon, canopyPick)) {
                continue;
            }
            // Scale probe weight by the chunk's real canopy density so lone trees stay natural while forests thrive
            double chunkCanopyFrac = canopyPick.entry.count / 256.0;
            survey(candidate, canopyPick.x, canopyPick.z, true, canopyPick.topY);
            if (candidate.rate <= 0) {
                // Lazy eviction when a player cuts down a tree
                canopyPick.entry.removeAt(canopyPick.entryIndex);
                continue;
            }
            if (LeafHorizon.emit(candidate.rate, target.weight() * chunkCanopyFrac, dt, horizon)) {
                detach(mc, candidate, distant, true);
            }
        }
    }

    private void survey(Column c, int x, int z, boolean far, int hintTopY) {
        c.x = x;
        c.z = z;
        c.rate = 0;
        LevelChunk chunk = level.getChunkSource().getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false);
        if (chunk == null) {
            c.wet.clear();
            return;
        }
        int top = far && hintTopY != Integer.MIN_VALUE
                ? hintTopY
                : chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
        int low = Math.max(level.getMinY(), far ? top - 14 : lastY - BELOW);
        int high = far ? top : Math.min(top, lastY + ABOVE);
        if (high < low) {
            c.wet.clear();
            return;
        }
        if (far) {
            BlockState topState = chunk.getBlockState(cursor.set(x, top, z));
            if (LeafVisualProfile.natural(topState) == null) {
                if (!topState.is(Blocks.SNOW) || top - 1 < low
                        || LeafVisualProfile.natural(chunk.getBlockState(cursor.set(x, top - 1, z))) == null) {
                    c.wet.clear();
                    return;
                }
                high = top - 1;
            }
        }
        boolean exposed = high == top;
        int base = top;
        if (!far && exposed && LeafVisualProfile.natural(chunk.getBlockState(cursor.set(x, top, z))) != null) {
            while (base > low && LeafVisualProfile.natural(chunk.getBlockState(cursor.set(x, base - 1, z))) != null) base--;
            boolean rain = ClientWindState.rainingAt(level, x, top, z, cursor);
            c.wet.observe(BlockPos.asLong(x, top, z), ticks, rain, 500);
        } else {
            c.wet.clear();
        }
        if (!surveyLeaves) return;
        boolean hasWind = false;
        int windY = Integer.MAX_VALUE;
        BlockState state = chunk.getBlockState(cursor.set(x, high, z));
        for (int y = high; y >= low; y--) {
            BlockState below = y > level.getMinY()
                    ? chunk.getBlockState(cursor.set(x, y - 1, z))
                    : Blocks.AIR.defaultBlockState();
            var profile = LeafVisualProfile.natural(state);
            if (profile != null) {
                if (!hasWind || (!far && windY - y >= 4)) {
                    hasWind = far
                            ? ClientWindState.sampleAmbientInto(level, x + 0.5, y + 0.5, z + 0.5, windBuf)
                            : ClientWindState.sampleInto(level, x + 0.5, y + 0.5, z + 0.5, windBuf);
                    if (!hasWind) {
                        windBuf[0] = windBuf[1] = windBuf[2] = windBuf[3] = windBuf[4] = 0;
                        hasWind = true;
                    }
                    windY = y;
                }
                if (below.isAir() || openSide(x, y, z, windBuf[0], windBuf[2], windBuf[3])) {
                    boolean crown = y >= base;
                    double weight = profile.physics.rate(windBuf[3], windBuf[4], crown ? c.wet.onset(ticks) : 0, 1.0);
                    c.rate += weight;
                    if (search.nextDouble() * c.rate < weight) {
                        c.y = y;
                        c.profile = profile;
                        c.inCrown = crown;
                    }
                }
            }
            state = below;
        }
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
        boolean ok = far
                ? ClientWindState.sampleAmbientInto(level, c.x + 0.5, c.y + 0.5, c.z + 0.5, windBuf)
                : ClientWindState.sampleInto(level, c.x + 0.5, c.y + 0.5, c.z + 0.5, windBuf);
        if (!ok) return;
        double wx = windBuf[0], wy = windBuf[1], wz = windBuf[2], speed = windBuf[3], gust = windBuf[4];

        Direction face;
        if (level.getBlockState(pos.below()).isAir()) face = Direction.DOWN;
        else if (openSide(c.x, c.y, c.z, wx, wz, speed)) face = downwind(wx, wz);
        else if (speed > 2.0 && level.getBlockState(pos.above()).isAir()) face = Direction.UP;
        else return;

        double x = c.x + 0.5 + face.getStepX() * 0.57 + (face.getStepX() == 0 ? events.nextDouble(-0.34, 0.34) : 0);
        double y = c.y + 0.5 + face.getStepY() * 0.57;
        double z = c.z + 0.5 + face.getStepZ() * 0.57 + (face.getStepZ() == 0 ? events.nextDouble(-0.34, 0.34) : 0);
        var shape = c.profile.shape(events.nextDouble());
        boolean dryWind = !level.isRaining() && speed >= 2.0 && c.wet.drip(ticks) == 0;
        int tint = c.profile.tint(mc.getBlockColors(), level, state, pos, shape, dryWind, events, EXACT);
        var leaf = new AerodynamicLeafParticle(level, x, y, z, shape.sprite(mc), tint,
                c.profile.physics, shape.radius, c.inCrown ? c.wet.saturation(ticks) : 0.0,
                wx, wy, wz, speed, gust);
        mc.particleEngine.add(leaf);
        owner.add(new Ticket(leaf, ticks));
    }

    private record Ticket(Particle particle, int birth, int lifetime) {
        Ticket(Particle p, int tick) { this(p, tick, p.getLifetime()); }
        void remove() { particle.remove(); }
        boolean beyond(int x, int z, int radius) {
            var box = particle.getBoundingBox();
            double dx = box.minX - x, dz = box.minZ - z;
            if (dx * dx + dz * dz <= (double) radius * radius) return false;
            remove();
            return true;
        }
        boolean expired(int tick) {
            if (!particle.isAlive()) return true;
            if (tick - birth <= lifetime + 6) return false;
            remove();
            return true;
        }
    }

    private static final class Column {
        final WetCrown wet = new WetCrown();
        int x, y, z;
        double rate;
        boolean inCrown;
        LeafVisualProfile profile;
    }
}
