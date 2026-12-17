package dev.freshgenerator.client;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.climate.ObstacleDeflection;
import dev.freshgenerator.core.climate.RainSpectrum;
import dev.freshgenerator.core.climate.RainSpectrum.Regime;
import dev.freshgenerator.core.climate.WindField;
import dev.freshgenerator.core.climate.WindField.Phase;
import dev.freshgenerator.core.climate.WindField.Wind;
import dev.freshgenerator.tree.DynamicBranchBlock;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.Arrays;

/**
 * Client-side world-coupled 3D wind driver and synchronized rain-regime controller.
 *
 * <p>Seeded deterministically from vanilla's {@code BiomeManager.biomeZoomSeed} (zero extra server packets).
 * Maintains zero-allocation flat primitive caches for mesoscale terrain/canopy/water gradients
 * ({@code TerrainWindGrid}) and 3D microscale obstacle deflection ({@code LocalObstacleFlow}), feeding
 * both falling leaves/needles and physical multi-spectrum rain from one single 3D wind vector.
 */
public final class ClientWindState {
    private static final int GRID_SIZE = 4096; // 64x64 open-addressed slots (8-block step)
    private static final int GRID_MASK = GRID_SIZE - 1;
    private static final int GRID_TTL = 100;

    private static final int FLOW_SIZE = 8192; // flat 1-block 3D obstacle/shelter cache
    private static final int FLOW_MASK = FLOW_SIZE - 1;
    private static final int FLOW_TTL = 20;

    private static final int[][] MEAN_RING = {
            {32, 0}, {-32, 0}, {0, 32}, {0, -32},
            {48, 48}, {-48, 48}, {48, -48}, {-48, -48}
    };

    private static ClientWindState current;

    private final ClientLevel level;
    private final WindField wind;
    private final RainSpectrum rainSpectrum;
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private final double[] deflectScratch = new double[3];

    // Zero-alloc TerrainWindGrid (8-block cells)
    private final long[] gridKeys = new long[GRID_SIZE];
    private final float[] gridGround = new float[GRID_SIZE];
    private final float[] gridCanopy = new float[GRID_SIZE];
    private final float[] gridWater = new float[GRID_SIZE];
    private final int[] gridStamp = new int[GRID_SIZE];

    // Zero-alloc LocalObstacleFlow (1-block 3D cells)
    private final long[] flowKeys = new long[FLOW_SIZE];
    private final float[] flowUx = new float[FLOW_SIZE];
    private final float[] flowUy = new float[FLOW_SIZE];
    private final float[] flowUz = new float[FLOW_SIZE];
    private final float[] flowGust = new float[FLOW_SIZE];
    private final float[] flowShelter = new float[FLOW_SIZE];
    private final int[] flowStamp = new int[FLOW_SIZE];

    private Phase phase = Phase.ZERO;
    private Regime cameraRegime = Regime.DRY;
    private double synopticAngle;
    private int frames;

    private ClientWindState(ClientLevel level) {
        this.level = level;
        long worldSeed = resolveWorldSeed(level);
        this.wind = WindField.fromWorldSeed(worldSeed);
        this.rainSpectrum = new RainSpectrum(this.wind.seed());
        long startClock = Math.max(0L, level.getOverworldClockTime());
        this.phase = wind.phaseAt(startClock);
        this.synopticAngle = wind.angle(phase.tick());
        Arrays.fill(gridStamp, -1000);
        Arrays.fill(flowStamp, -1000);
    }

    private static long resolveWorldSeed(ClientLevel level) {
        var server = Minecraft.getInstance().getSingleplayerServer();
        if (server != null) {
            return server.overworld().getSeed();
        }
        long spawn = level.getLevelData().getRespawnData().pos().asLong();
        return GradientNoise.mix(spawn ^ level.dimension().identifier().hashCode());
    }

    static void register() {
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> reset());
        ClientChunkEvents.CHUNK_UNLOAD.register((lvl, chunk) -> {
            LeafFallEngine.onChunkUnload(chunk.getPos());
            AzaleaFireflyEngine.onChunkUnload(chunk.getPos());
        });
        ResourceLoader.get(PackType.CLIENT_RESOURCES).registerReloadListener(
                Identifier.parse("freshgenerator:leaves"),
                (ResourceManagerReloadListener) resources -> {
                    LeafFallEngine.clear();
                    PhysicalRainEngine.clear();
                    AzaleaFireflyEngine.clear();
                });
        ClientTickEvents.END_CLIENT_TICK.register(ClientWindState::tickClient);
    }

    private static void reset() {
        LeafFallEngine.clear();
        PhysicalRainEngine.clear();
        AzaleaFireflyEngine.clear();
        current = null;
    }

    private static void tickClient(Minecraft mc) {
        ClientLevel level = mc.level;
        if (level == null || level.dimension() != Level.OVERWORLD) {
            if (current != null) reset();
            return;
        }
        if (current == null || current.level != level) {
            LeafFallEngine.clear();
            PhysicalRainEngine.clear();
            AzaleaFireflyEngine.clear();
            current = new ClientWindState(level);
        }
        if (mc.isPaused()) return;
        var c = current;
        c.frames++;
        if (level.tickRateManager().runsNormally()) {
            long clock = Math.max(0L, level.getOverworldClockTime());
            c.phase = c.wind.phaseAt(clock);
            c.synopticAngle = c.wind.angle(c.phase.tick());
        }
        var cam = mc.gameRenderer.mainCamera().position();
        c.cameraRegime = c.evaluateRegimeAt(cam.x, cam.y, cam.z);
        LeafFallEngine.tick(mc);
        PhysicalRainEngine.tick(mc);
        AzaleaFireflyEngine.tick(mc);
    }

    public static boolean active(ClientLevel level) {
        return current != null && current.level == level && level.dimension() == Level.OVERWORLD;
    }

    static Phase currentPhase(ClientLevel level) {
        return active(level) ? current.phase : Phase.ZERO;
    }

    static Regime cameraRegime(ClientLevel level) {
        return active(level) ? current.cameraRegime : Regime.DRY;
    }

    static Regime regimeAt(ClientLevel level, double x, double y, double z) {
        if (!active(level)) return Regime.DRY;
        return current.evaluateRegimeAt(x, y, z);
    }

    static double synopticAngle(ClientLevel level) {
        return active(level) ? current.synopticAngle : 0.0;
    }

    static boolean rainingAt(ClientLevel level, int x, int y, int z, BlockPos.MutableBlockPos scratch) {
        if (!level.isRaining()) return false;
        return level.getPrecipitationAt(scratch.set(x, y, z)) == Biome.Precipitation.RAIN;
    }

    /** Convenience allocation-tolerant accessor returning a {@link Wind} record. */
    public static Wind wind(ClientLevel level, int x, int y, int z) {
        Wind w = windIfKnown(level, x, y, z);
        return w == null ? Wind.CALM : w;
    }

    static Wind windIfKnown(ClientLevel level, int x, int y, int z) {
        if (!active(level) || !RainTrace.loaded(level, x, z)) return null;
        double[] buf = new double[5];
        if (!sampleInto(level, x + 0.5, y + 0.5, z + 0.5, buf)) return null;
        return new Wind(buf[0], buf[1], buf[2], buf[3], buf[4]);
    }

    /**
     * Zero-allocation 3D local wind query including topography, canopy, sea breeze, thermals,
     * squall boost, upwind shelter, and microscale obstacle deflection around trunks/branches/walls.
     *
     * @param out5 length >= 5 receiving {@code [ux, uy, uz, speed, gust]}
     * @return {@code false} if chunk is unloaded or wind state is inactive
     */
    static boolean sampleInto(ClientLevel level, double px, double py, double pz, double[] out5) {
        if (!active(level)) return false;
        int x = Mth.floor(px), y = Mth.floor(py), z = Mth.floor(pz);
        if (!RainTrace.loaded(level, x, z)) return false;
        var c = current;
        c.sampleLocalFlow(px, py, pz, x, y, z, out5);
        return true;
    }

    /** Fast ambient 3D wind (skips per-block obstacle deflection; used for high-altitude drops and far LOD). */
    static boolean sampleAmbientInto(ClientLevel level, double px, double py, double pz, double[] out5) {
        if (!active(level)) return false;
        int x = Mth.floor(px), y = Mth.floor(py), z = Mth.floor(pz);
        if (!RainTrace.loaded(level, x, z)) return false;
        var c = current;
        Wind w = c.evaluateAmbient(px, py, pz, x, z, 1.0);
        out5[0] = w.x();
        out5[1] = w.y();
        out5[2] = w.z();
        out5[3] = w.speed();
        out5[4] = w.gust();
        return true;
    }

    private Regime evaluateRegimeAt(double x, double y, double z) {
        double rain = level.getRainLevel(1f);
        if (rain <= 0.005) return Regime.DRY;
        double thunder = level.getThunderLevel(1f);
        double humidity = 0.55;
        int bx = Mth.floor(x), by = Mth.floor(y), bz = Mth.floor(z);
        if (RainTrace.loaded(level, bx, bz)) {
            Biome biome = level.getBiome(cursor.set(bx, by, bz)).value();
            if (!biome.hasPrecipitation()) humidity = 0.25;
            else humidity = Math.clamp(0.45 + 0.25 * biome.getBaseTemperature(), 0.2, 0.95);
        }
        double gust = wind.gustAt(phase, x, z);
        return rainSpectrum.evaluate(phase, x, z, rain, thunder, humidity, gust);
    }

    private void sampleLocalFlow(double px, double py, double pz, int x, int y, int z, double[] out5) {
        long key = BlockPos.asLong(x, y, z);
        int slot = (int) GradientNoise.mix(key) & FLOW_MASK;
        double ux, uy, uz, gust, shelter;
        if (flowKeys[slot] == key && frames - flowStamp[slot] < FLOW_TTL) {
            ux = flowUx[slot];
            uy = flowUy[slot];
            uz = flowUz[slot];
            gust = flowGust[slot];
            shelter = flowShelter[slot];
        } else {
            shelter = computeUpwindShelter(x, y, z);
            if (shelter <= 0.0) {
                ux = uy = uz = gust = 0.0;
            } else {
                Wind amb = evaluateAmbient(x + 0.5, y + 0.5, z + 0.5, x, z, shelter);
                ux = amb.x();
                uy = amb.y();
                uz = amb.z();
                gust = amb.gust();
            }
            flowKeys[slot] = key;
            flowUx[slot] = (float) ux;
            flowUy[slot] = (float) uy;
            flowUz[slot] = (float) uz;
            flowGust[slot] = (float) gust;
            flowShelter[slot] = (float) shelter;
            flowStamp[slot] = frames;
        }

        if (shelter <= 0.0) {
            out5[0] = out5[1] = out5[2] = out5[3] = out5[4] = 0.0;
            return;
        }

        // Apply continuous sub-block potential-flow deflection around any obstacle immediately ahead
        double horiz = Math.hypot(ux, uz);
        if (horiz > 0.25) {
            applyObstacleDeflection(px, py, pz, ux, uy, uz, horiz, deflectScratch);
            ux = deflectScratch[0];
            uy = deflectScratch[1];
            uz = deflectScratch[2];
        }

        out5[0] = ux;
        out5[1] = uy;
        out5[2] = uz;
        out5[3] = Math.sqrt(ux * ux + uy * uy + uz * uz);
        out5[4] = gust;
    }

    private Wind evaluateAmbient(double px, double py, double pz, int bx, int bz, double shelter) {
        int centerSlot = terrainSlot(bx, bz);
        double groundY = gridGround[centerSlot];
        double canopyTopY = gridCanopy[centerSlot];
        double openWater = gridWater[centerSlot];

        int px16 = terrainSlot(bx + 16, bz);
        int nx16 = terrainSlot(bx - 16, bz);
        int pz16 = terrainSlot(bx, bz + 16);
        int nz16 = terrainSlot(bx, bz - 16);
        double gradX = (gridGround[px16] - gridGround[nx16]) / 32.0;
        double gradZ = (gridGround[pz16] - gridGround[nz16]) / 32.0;

        double sumH = groundY;
        for (int[] off : MEAN_RING) {
            sumH += gridGround[terrainSlot(bx + off[0], bz + off[1])];
        }
        double meanGroundY = sumH / (MEAN_RING.length + 1);

        int pw32 = terrainSlot(bx + 32, bz);
        int nw32 = terrainSlot(bx - 32, bz);
        int pz32 = terrainSlot(bx, bz + 32);
        int nz32 = terrainSlot(bx, bz - 32);
        double waterGradX = (gridWater[pw32] - gridWater[nw32]) * 0.5;
        double waterGradZ = (gridWater[pz32] - gridWater[nz32]) * 0.5;

        double temp = 0.55;
        ClientSnow snow = ClientSnow.of(level);
        if (snow != null) {
            double t = snow.temperature(bx, bz);
            if (!Double.isNaN(t)) temp = t;
        }

        double rain = level.getRainLevel(1f);
        double thunder = level.getThunderLevel(1f);
        double squallBoost = cameraRegime.windBoost();
        return wind.local3D(phase, px, py, pz, groundY, meanGroundY, gradX, gradZ,
                canopyTopY, waterGradX, waterGradZ, openWater, temp,
                level.getOverworldClockTime(), rain, thunder, squallBoost, shelter);
    }

    private int terrainSlot(int x, int z) {
        int gx = x >> 3, gz = z >> 3;
        long key = ((long) gx << 32) ^ (gz & 0xFFFFFFFFL);
        int slot = (int) GradientNoise.mix(key) & GRID_MASK;
        if (gridKeys[slot] == key && frames - gridStamp[slot] < GRID_TTL) {
            return slot;
        }
        int sx = (gx << 3) + 4, sz = (gz << 3) + 4;
        LevelChunk ch = level.getChunkSource().getChunk(sx >> 4, sz >> 4, ChunkStatus.FULL, false);
        float ground, canopy, water;
        if (ch != null) {
            int mbnl = ch.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, sx, sz);
            int mb = ch.getHeight(Heightmap.Types.MOTION_BLOCKING, sx, sz);
            int ws = ch.getHeight(Heightmap.Types.WORLD_SURFACE, sx, sz);
            int of = ch.getHeight(Heightmap.Types.OCEAN_FLOOR, sx, sz);
            ground = mbnl;
            canopy = Math.max(mbnl, mb);
            water = ws > of ? 1.0f : 0.0f;
        } else {
            ground = 64.0f;
            canopy = 64.0f;
            water = 0.0f;
        }
        gridKeys[slot] = key;
        gridGround[slot] = ground;
        gridCanopy[slot] = canopy;
        gridWater[slot] = water;
        gridStamp[slot] = frames;
        return slot;
    }

    private double computeUpwindShelter(int x, int y, int z) {
        double dx = -Math.cos(synopticAngle), dz = -Math.sin(synopticAngle);
        int selfCx = x >> 4, selfCz = z >> 4;
        LevelChunk selfChunk = level.getChunkSource().getChunk(selfCx, selfCz, ChunkStatus.FULL, false);
        if (selfChunk == null) return 0.0;
        boolean roofAbove = y < selfChunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
        boolean solidRoof = false;
        int leaves = 0;
        if (roofAbove) {
            for (int i = 1; i <= 10; i++) {
                BlockState st = selfChunk.getBlockState(cursor.set(x, y + i, z));
                if (st.isAir()) continue;
                if (st.is(BlockTags.LEAVES)) leaves++;
                else if (st.isCollisionShapeFullBlock(level, cursor)) {
                    solidRoof = true;
                    break;
                }
            }
        }

        // Upwind horizontal ray (1..9 blocks)
        int hCx = selfCx, hCz = selfCz;
        LevelChunk hChunk = selfChunk;
        boolean solidWall = false;
        int wallDist = 10;
        for (int i = 1; i <= 9; i++) {
            int ax = x + (int) Math.round(i * dx), az = z + (int) Math.round(i * dz);
            int cx = ax >> 4, cz = az >> 4;
            if (cx != hCx || cz != hCz) {
                hChunk = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
                hCx = cx;
                hCz = cz;
            }
            if (hChunk == null) break;
            BlockState st = hChunk.getBlockState(cursor.set(ax, y, az));
            if (st.isAir()) continue;
            if (st.is(BlockTags.LEAVES)) {
                leaves++;
            } else if (st.getBlock() instanceof DynamicBranchBlock) {
                int r = DynamicBranchBlock.radius(st);
                if (r >= 6) {
                    solidWall = true;
                    wallDist = i;
                    break;
                } else if (r >= 3) {
                    leaves++;
                }
            } else if (st.isCollisionShapeFullBlock(level, cursor)) {
                solidWall = true;
                wallDist = i;
                break;
            }
        }

        // Sealed indoor room check (solid roof + upwind wall)
        if (solidRoof && solidWall) return 0.0;
        // Open porch / deep cave check: if solid roof and walls on downwind side too -> sealed
        if (solidRoof) {
            int bx = x - (int) Math.round(2 * dx), bz = z - (int) Math.round(2 * dz);
            LevelChunk bch = level.getChunkSource().getChunk(bx >> 4, bz >> 4, ChunkStatus.FULL, false);
            if (bch != null && bch.getBlockState(cursor.set(bx, y, bz)).isCollisionShapeFullBlock(level, cursor)) {
                return 0.0;
            }
            return 0.25;
        }
        double factor = 1.0;
        if (solidWall) {
            // Leeward wake shelter behind a wall/trunk: stronger right behind the wall, recovers by 9 blocks
            factor *= 0.14 + 0.56 * WindField.smooth(1.0, 9.0, wallDist);
        }
        if (leaves > 0) {
            factor *= Math.clamp(Math.pow(0.80, leaves), 0.24, 0.90);
        }
        return factor;
    }

    private void applyObstacleDeflection(double px, double py, double pz,
                                         double ux, double uy, double uz, double horiz, double[] out3) {
        double dirX = ux / horiz, dirZ = uz / horiz;
        int by = Mth.floor(py);

        // Probe 1 and 2 blocks downwind along horizontal wind direction
        for (int step = 1; step <= 2; step++) {
            double probeX = px + dirX * (step * 0.95);
            double probeZ = pz + dirZ * (step * 0.95);
            int ox = Mth.floor(probeX), oz = Mth.floor(probeZ);
            LevelChunk ch = level.getChunkSource().getChunk(ox >> 4, oz >> 4, ChunkStatus.FULL, false);
            if (ch == null) break;
            BlockState st = ch.getBlockState(cursor.set(ox, by, oz));
            double perm = blockPermeability(st, ox, by, oz);
            double blockage = 1.0 - perm;
            if (blockage <= 0.15) continue;

            double halfSize = blockHalfSize(st);
            double cx = ox + 0.5, cz = oz + 0.5;
            double toX = cx - px, toZ = cz - pz;
            double dist = Math.hypot(toX, toZ);
            if (dist < 1e-4) {
                toX = dirX;
                toZ = dirZ;
                dist = halfSize;
            }
            double obsNx = toX / dist, obsNz = toZ / dist;

            // Left = (-obsNz, obsNx), Right = (obsNz, -obsNx)
            double leftX = -obsNz, leftZ = obsNx;
            double leftOpen = probePermeability(ox + (int) Math.round(leftX), by, oz + (int) Math.round(leftZ));
            double rightOpen = probePermeability(ox - (int) Math.round(leftX), by, oz - (int) Math.round(leftZ));
            double upOpen = probePermeability(ox, by + 1, oz);

            // Sub-block lateral position relative to obstacle center breaks symmetry cleanly around trunks
            double lateralOffset = (px - cx) * leftX + (pz - cz) * leftZ;
            ObstacleDeflection.deflect(ux, uy, uz, obsNx, obsNz, blockage, dist, halfSize,
                    leftOpen, rightOpen, upOpen, lateralOffset, out3);
            return;
        }
        out3[0] = ux;
        out3[1] = uy;
        out3[2] = uz;
    }

    private double probePermeability(int x, int y, int z) {
        LevelChunk ch = level.getChunkSource().getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false);
        if (ch == null) return 0.5;
        return blockPermeability(ch.getBlockState(cursor.set(x, y, z)), x, y, z);
    }

    private double blockPermeability(BlockState st, int x, int y, int z) {
        if (st.isAir() || st.canBeReplaced()) return ObstacleDeflection.AIR_PERMEABILITY;
        if (st.getBlock() instanceof DynamicBranchBlock) {
            return ObstacleDeflection.permeabilityForBranchRadius(DynamicBranchBlock.radius(st));
        }
        if (st.is(BlockTags.LEAVES)) return ObstacleDeflection.LEAVES_PERMEABILITY;
        if (st.is(BlockTags.FENCES) || st.is(BlockTags.WALLS) || st.is(BlockTags.FENCE_GATES)) {
            return ObstacleDeflection.FENCE_PERMEABILITY;
        }
        if (st.isCollisionShapeFullBlock(level, cursor.set(x, y, z))) {
            return ObstacleDeflection.SOLID_PERMEABILITY;
        }
        return 0.28;
    }

    private static double blockHalfSize(BlockState st) {
        if (st.getBlock() instanceof DynamicBranchBlock) {
            return ObstacleDeflection.halfSizeForBranchRadius(DynamicBranchBlock.radius(st));
        }
        if (st.is(BlockTags.FENCES) || st.is(BlockTags.WALLS)) return 0.25;
        return 0.5;
    }

    static void clearCaches() {
        if (current != null) {
            Arrays.fill(current.gridStamp, -1000);
            Arrays.fill(current.flowStamp, -1000);
        }
    }
}
