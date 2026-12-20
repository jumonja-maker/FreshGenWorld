package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.QuartPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.material.Fluids;

/** Lake ice as a property of the water body (audit 23.11 B-2). The native top-layer pass freezes each water column
 * by the temperature of its own biome, so a lake crossing a biome border froze on one side of a straight line. Here a
 * lake freezes or stays open as a whole: the native temperature rule (not warm enough to rain at the water surface)
 * is applied to up to SAMPLES columns spread over the lake, and the majority decides once for every chunk. Rivers
 * and the sea keep the native rule. */
public final class HydroIce {
    static final int SAMPLES = 256;
    // Both falling and horizontal flow use the vanilla water block. Do not
    // freeze a source in the plunge pool, a waterlogged block, or a gap.
    static boolean flowingWater(BlockState state) {
        return state.is(Blocks.WATER) && state.getValue(LiquidBlock.LEVEL) != 0;
    }
    private static final ThreadLocal<HydroField.Column> COLUMN = ThreadLocal.withInitial(HydroField.Column::new);
    private HydroIce() { }

    /** The freeze decision for a water surface block, given the native one. */
    public static boolean shouldFreeze(WorldGenLevel level, ChunkGenerator generator, BlockPos pos, boolean vanilla) {
        if (!(generator instanceof NoiseBasedChunkGenerator noise)) return vanilla;
        RandomState state = level.getLevel().getChunkSource().randomState();
        HydroField field = HydrologyDensity.field(state, noise.generatorSettings().value());
        if (field == null) return vanilla;
        HydroField.Column c = COLUMN.get();
        field.column(pos.getX(), pos.getZ(), c);
        if (c.kind != HydroField.LAKE || c.water != pos.getY()) return vanilla;
        HydroModel.Group lake = field.lakeAt(pos.getX(), pos.getZ());
        if (lake == null || lake.lakeLevel() != pos.getY()) return vanilla;
        int ice = lake.ice;
        if (ice == 0) lake.ice = ice = decide(lake, generator, state, level.getSeaLevel());
        if (ice == HydroModel.Group.ICE_OPEN) return false;
        if (vanilla) return true;
        // Frozen lake, warm biome here: the native conditions other than temperature (still water source, dark).
        return level.isInsideBuildHeight(pos.getY()) && level.getBrightness(LightLayer.BLOCK, pos) < 10
                && level.getBlockState(pos).getBlock() instanceof LiquidBlock && level.getFluidState(pos).is(Fluids.WATER)
                && level.getFluidState(pos).isSource();
    }

    /** Waterfalls of frozen streams (user 26.11, big waterfalls): the native top-layer pass freezes the still water at
     * the lip of a fall, but not the falling water of its curtain - nothing fed the curtain any more and it drained in
     * the first fluid ticks (seed 31337 X1790 Z-266: two 24-block curtains gone in 15 s; most big falls lie in cold
     * mountains). A curtain whose lip freezes freezes whole: an icefall from the lip down to the pool, by the same rule
     * as the lip (the lip may lie in the next chunk, decorated later). Runs after the native pass of a chunk. */
    public static void freezeCurtains(WorldGenLevel level, ChunkGenerator generator, BlockPos origin) {
        if (!(generator instanceof NoiseBasedChunkGenerator noise)) return;
        RandomState state = level.getLevel().getChunkSource().randomState();
        HydroField field = HydrologyDensity.field(state, noise.generatorSettings().value());
        if (field == null) return;
        snowOffIce(level, origin);
        HydroField.Column c = COLUMN.get(), n = NEIGHBOUR.get();
        var snow = dev.freshgenerator.climate.SnowCover.of(level.getLevel());
        var landforms = dev.freshgenerator.landform.LandformDensity.world(state, noise.generatorSettings().value());
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        int ox = origin.getX() & ~15, oz = origin.getZ() & ~15;
        // A decision for one curtain must not freeze another one's lip in this scan.
        java.util.ArrayList<BlockPos> curtains = null;
        for (int j = 0; j < 16; j++) for (int i = 0; i < 16; i++) {
            int x = ox + i, z = oz + j, top = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) - 1;
            freezeUnderCanopy(level, generator, field, snow, c, p, x, top, z);
            p.set(x, top, z);
            boolean cap = level.getBlockState(p).is(Blocks.ICE);
            int open = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
            if (!cap && open < top) {
                p.set(x, open, z);
                if (level.getBlockState(p).is(Blocks.ICE)) { top = open; cap = true; }
                else p.set(x, top, z);
            }
            // The surface pass can freeze the top of the curtain itself. Treating
            // this as an ordinary riffle left the entire fall below it to drain.
            if (!cap && !flowingWater(level.getBlockState(p))) continue;
            field.column(x, z, c);
            int self = c.effectiveWater();
            if (cap && c.wet() && c.water == top) {
                iceStep(level, field, n, p, x, top, z);
                continue;
            }
            if (self == HydroModel.NO_WATER) {
                // The waterfall a river pours down the wall of a rift (HydroAquifer): its column is dry in the model.
                if (landforms == null || !landforms.nearRift(x, z, 8)) continue;
                self = (int) Math.ceil(c.terrain) - 2;
            }
            int curtain = HydroModel.NO_WATER, lips = 0;
            for (int d = 0; d < 4; d++) {
                field.column(x + DX[d], z + DZ[d], n);
                int w = n.effectiveWater();
                if (w == HydroModel.NO_WATER || w < self + 2 || w < curtain) continue;
                if (w > curtain) { curtain = w; lips = 0; }
                lips |= 1 << d;
            }
            if (curtain != top) continue;
            boolean frozen = cap;
            for (int d = 0; !frozen && d < 4; d++) {
                if ((lips & (1 << d)) == 0) continue;
                BlockPos lip = new BlockPos(x + DX[d], curtain, z + DZ[d]);
                var stateAtLip = level.getBlockState(lip);
                var fluid = stateAtLip.getFluidState();
                frozen = stateAtLip.is(Blocks.ICE) || (fluid.is(Fluids.WATER) && fluid.isSource()
                        && shouldFreeze(level, generator, lip, dev.freshgenerator.climate.SnowCover.shouldFreeze(
                        snow, level, lip, false, level.getBiome(lip.above()).value().shouldFreeze(level, lip, false))));
            }
            if (!frozen) continue;
            for (int y = top - (cap ? 1 : 0); y > self; y--) {
                p.setY(y);
                if (!flowingWater(level.getBlockState(p))) break;
                // Packed ice: plain ice melts beside a light and left a column of water sources (code audit 26.11 KO-06).
                if (curtains == null) curtains = new java.util.ArrayList<>();
                curtains.add(p.immutable());
            }
        }
        if (curtains != null) for (BlockPos pos : curtains) {
            if (flowingWater(level.getBlockState(pos))) level.setBlock(pos, Blocks.PACKED_ICE.defaultBlockState(), 2);
        }
    }
    /** Snow layers left standing on ice (audit 29.11: 104-157 per 96-block window of ice spikes and snowy slopes, in rows
     * along the chunk borders - seed 31337 X-625 Z-710, seed 55555 X-640 Z-1088). A chunk's top layer gets its snow
     * first; a neighbour decorated later lays its ice patches and spikes into the border of that chunk, under the snow.
     * Snow cannot lie on ice (the native rule): it fell off at the first update beside it. After the native pass of a
     * chunk, the ring of SNOW_RING blocks round it (written by its own features) is cleared of such layers. */
    static void snowOffIce(WorldGenLevel level, BlockPos origin) {
        int ox = origin.getX() & ~15, oz = origin.getZ() & ~15;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int z = oz - SNOW_RING; z < oz + 16 + SNOW_RING; z++) for (int x = ox - SNOW_RING; x < ox + 16 + SNOW_RING; x++) {
            int top = level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z) - 1;
            p.set(x, top, z);
            if (!level.getBlockState(p).is(Blocks.SNOW)) continue;
            p.setY(top - 1);
            var below = level.getBlockState(p);
            if (!below.is(Blocks.ICE) && !below.is(Blocks.PACKED_ICE) && !below.is(Blocks.BLUE_ICE)) continue;
            p.setY(top);
            if (level.ensureCanWrite(p)) level.setBlock(p, Blocks.AIR.defaultBlockState(), 2);
        }
    }
    static final int SNOW_RING = 8;

    /** Frozen riffle steps (audit 28.11 water: frozen mountain creeks fell apart into pieces of ice of 7, 2, 2 and 542
     * blocks - seed -5441904519500523874 X304 Y177 Z-560 and X303 Y176 Z-560: two ice steps met by an edge only, earth
     * under the upper one, air over the lower one). A creek one block deep steps down one block
     * at a time; frozen, its steps are separate sheets of ice. Water running over a step that freezes coats the step
     * face (overflow ice, aufeis): the earth of the riser under the ice of a frozen step whose face neighbour's water
     * lies one block lower turns to ice, so the frozen creek stays one continuous body of ice. */
    private static void iceStep(WorldGenLevel level, HydroField field, HydroField.Column n,
                                BlockPos.MutableBlockPos p, int x, int top, int z) {
        for (int d = 0; d < 4; d++) {
            field.column(x + DX[d], z + DZ[d], n);
            if (!n.wet() || n.water != top - 1) continue;
            p.set(x, top - 1, z);
            var riser = level.getBlockState(p);
            if (riser.isAir() || !riser.getFluidState().isEmpty() || riser.is(Blocks.ICE) || !riser.isCollisionShapeFullBlock(level, p)) return;
            level.setBlock(p, Blocks.ICE.defaultBlockState(), 2);
            return;
        }
    }
    /** River and lake water under a canopy (user's world 28.11, seed -7619043456018333048 X3187 Y178 Z870): the native
     * top-layer pass freezes the top block of the column - the leaves of a spruce over the creek - and the water under
     * them stayed liquid in a frozen creek; it ran out over the ice downstream (45 blocks in 20 s; 95 and 48 blocks at
     * two such places on the earlier build). Water of the drainage network under leaves freezes by the same rule as
     * open water: the native temperature test of the biome over it (HydroIce.shouldFreeze for lakes decided whole). */
    private static void freezeUnderCanopy(WorldGenLevel level, ChunkGenerator generator, HydroField field,
                                          dev.freshgenerator.climate.SnowCover.ServerField snow, HydroField.Column c,
                                          BlockPos.MutableBlockPos p, int x, int top, int z) {
        int open = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
        if (open >= top) return;
        p.set(x, open, z);
        if (!(level.getBlockState(p).getBlock() instanceof LiquidBlock) || !level.getFluidState(p).is(Fluids.WATER) || !level.getFluidState(p).isSource()) return;
        field.column(x, z, c);
        if (!c.wet() || c.water != open) return;
        BlockPos water = p.immutable();
        boolean vanilla = dev.freshgenerator.climate.SnowCover.shouldFreeze(snow, level, water, false,
                level.getBiome(water.above()).value().shouldFreeze(level, water, false));
        if (shouldFreeze(level, generator, water, vanilla)) level.setBlock(water, Blocks.ICE.defaultBlockState(), 2);
    }
    private static final ThreadLocal<HydroField.Column> NEIGHBOUR = ThreadLocal.withInitial(HydroField.Column::new);
    private static final int[] DX = {1, -1, 0, 0}, DZ = {0, 0, 1, -1};

    /** In-game freezing (ServerLevel.tickPrecipitation). The native rule, given the vanilla answer: it may not freeze
     * the surface of a lake decided open at generation - the game freezes water block by block by its biome, so the
     * cold part of an open lake froze later in play, up to a straight edge along the biome border (audit 24.11 L-2:
     * 71 573 blocks of three open lakes on seed 31337). Ice of a lake decided frozen does not melt natively, and
     * rivers and the sea keep the native rule. */
    public static boolean keepsFreezing(ServerLevel level, BlockPos pos, boolean vanilla) {
        if (!vanilla || !(level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator noise)) return vanilla;
        RandomState state = level.getChunkSource().randomState();
        HydroField field = HydrologyDensity.field(state, noise.generatorSettings().value());
        if (field == null) return true;
        // The model lives in memory only: after a restart the first read of a 128-block area built it here, on the
        // server thread (0.56-0.70 s per area beside a cold shore - code audit 24.11 F-2). The area is built in the
        // background; until then this water does not freeze (freezing is a slow random process: a later precipitation
        // event decides).
        int x = pos.getX(), z = pos.getZ();
        if (!(field.ready(x, z) && field.ready(x + 1, z) && field.ready(x - 1, z) && field.ready(x, z + 1) && field.ready(x, z - 1))) {
            prepare(field, x, z);
            return false;
        }
        // The sea keeps the native rule: told before the column is evaluated - its sea floor builds the submarine canyons of
        // the area, here on the server thread after a restart (code review 30.11).
        if (field.seaColumn(x, z)) return true;
        HydroField.Column c = COLUMN.get();
        field.column(pos.getX(), pos.getZ(), c);
        if (c.kind != HydroField.LAKE || c.water != pos.getY()) return true;
        HydroModel.Group lake = field.lakeAt(pos.getX(), pos.getZ());
        if (lake == null || lake.lakeLevel() != pos.getY()) return true;
        int ice = lake.ice;
        if (ice == 0) lake.ice = ice = decide(lake, noise, state, level.getSeaLevel());
        return ice != HydroModel.Group.ICE_OPEN;
    }

    /** Builds the query tile of a column in the background (one job per tile at a time). */
    static void prepare(HydroField field, int x, int z) {
        long key = (long) System.identityHashCode(field) << 40 ^ ((Math.floorDiv(x, HydroField.QUERY) & 0xfffffL) << 20) ^ (Math.floorDiv(z, HydroField.QUERY) & 0xfffffL);
        // At most MAX_PENDING tiles wait (code audit 26.11 OpenAI FG094-07: no bound on the queue while new areas keep
        // coming - each job holds its field). A tile left out now is asked for again by the next freeze check there.
        if (PENDING.size() >= MAX_PENDING || !PENDING.add(key)) return;
        // A job refused (the executor stopping with the server, out of memory) never runs its finally: its key stayed for
        // good, and MAX_PENDING such keys switched the background preparation off (code audit DSH #2 of d1251369).
        try { PREPARE.execute(() -> prepareTile(field, x, z, key)); }
        catch (RuntimeException | OutOfMemoryError e) { PENDING.remove(key); }
    }
    private static void prepareTile(HydroField field, int x, int z, long key) {
        // The whole tile on a 16-block grid (every reach of it reaches a grid point: their influence is 96+ blocks)
        // and the four neighbours of the column, which can lie in the next tile.
        HydroField.Column c = new HydroField.Column();
        int x0 = Math.floorDiv(x, HydroField.QUERY) * HydroField.QUERY, z0 = Math.floorDiv(z, HydroField.QUERY) * HydroField.QUERY;
        try {
            for (int dz = 8; dz < HydroField.QUERY; dz += 16) for (int dx = 8; dx < HydroField.QUERY; dx += 16) field.column(x0 + dx, z0 + dz, c);
            // The column and its four neighbours, whose tiles keepsFreezing waits for (audit 25.11 K5: reading a water
            // column never reads its neighbours, and the next tile stayed unbuilt - no ice along a tile border).
            field.column(x, z, c);
            field.column(x + 1, z, c); field.column(x - 1, z, c); field.column(x, z + 1, c); field.column(x, z - 1, c);
        }
        catch (RuntimeException e) { LOG.warn("FreshGenerator: background drainage model failed at {},{}", x, z, e); }
        finally { PENDING.remove(key); }
    }
    private static final java.util.Set<Long> PENDING = java.util.concurrent.ConcurrentHashMap.newKeySet();
    static final int MAX_PENDING = 64;
    /** One thread at the normal priority: a generation thread that needs a tile it is building waits for it
     * (HydroField.buildOnce), and at the lowest priority it starved behind the generation threads of a busy machine while
     * they waited (an inversion of priorities, code review 01.12). */
    private static final java.util.concurrent.ThreadPoolExecutor PREPARE = new java.util.concurrent.ThreadPoolExecutor(
            1, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS, new java.util.concurrent.LinkedBlockingQueue<>(), runnable -> {
        Thread t = new Thread(runnable, "FreshGenerator drainage (in game)");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY);
        return t;
    });
    /** Drops queued background drainage tasks when a world stops so closed fields are not retained. */
    public static void clearOnStop() { PREPARE.getQueue().clear(); PENDING.clear(); }
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("FreshGenerator");

    /** Majority of the snow line over the lake surface (SnowCover, user request 05.12; deterministic: mask-ordered
     * samples at the lake level). Without the zone climate, the native temperature rule of each sample's biome. The biome of
     * a sample is the one the chunk stores without its rivers (HydroBiomes.landAbove): the land of volcanic islands and the
     * coasts that follow the real coast - a crater lake on an island in a cold ocean read the ocean of the source and stayed
     * open among the snowy land round it (code review 01.12). Pure: the same however much of the world is built. */
    static int decide(HydroModel.Group lake, ChunkGenerator generator, RandomState state, int seaLevel) {
        long[] samples = lake.lakeSamples(SAMPLES);
        if (samples.length == 0) return HydroModel.Group.ICE_OPEN;
        var snow = generator instanceof NoiseBasedChunkGenerator n ? dev.freshgenerator.climate.SnowCover.of(state, n.generatorSettings().value()) : null;
        if (snow != null) {
            int cold = 0, level = lake.lakeLevel();
            for (long s : samples) if (snow.cold((int) (s >> 32), level, (int) s)) cold++;
            return 2 * cold >= samples.length ? HydroModel.Group.ICE_FROZEN : HydroModel.Group.ICE_OPEN;
        }
        // A caching sampler context: the uncached one (createUncachedResolver = SamplerContext.EMPTY_UNCACHED) disables
        // every cache node of the climate graph, so each sample recomputed the landscape height once per reference -
        // 17-36 s per lake on the serial decoration queue (Chunk Atlas profile: 41% of it). Same biomes (2267 samples,
        // seed 42), 2-3 ms per lake.
        net.minecraft.world.level.biome.NoiseBiomeResolver biomes = generator.getBiomeSource().createCachingResolver(state);
        dev.freshgenerator.landform.IslandBiomes islands = null;
        CoastBiomes coast = null;
        dev.freshgenerator.landform.LandformDensity.World landforms = null;
        HydroField field = null;
        if (generator instanceof NoiseBasedChunkGenerator noise) {
            var settings = noise.generatorSettings().value();
            landforms = dev.freshgenerator.landform.LandformDensity.world(state, settings);
            field = HydrologyDensity.field(state, settings);
            islands = dev.freshgenerator.landform.IslandBiomes.of(state, landforms, generator.getBiomeSource(), settings);
            coast = field == null ? null : CoastBiomes.of(state, settings, generator.getBiomeSource(), field);
        }
        int y = lake.lakeLevel(), cold = 0;
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        for (long s : samples) {
            int x = (int) (s >> 32), z = (int) s;
            at.set(x, y, z);
            int qx = QuartPos.fromBlock(x), qy = QuartPos.fromBlock(y), qz = QuartPos.fromBlock(z);
            var biome = field == null ? biomes.getNoiseBiome(qx, qy, qz).value()
                    : HydroBiomes.landAbove(biomes, qx, qy, qz, field.model().terrain().at((qx << 2) + 2, (qz << 2) + 2),
                            landforms != null && landforms.seaFree((qx << 2) + 2, (qz << 2) + 2), islands, coast).value();
            if (!biome.warmEnoughToRain(at, seaLevel)) cold++;
        }
        return 2 * cold >= samples.length ? HydroModel.Group.ICE_FROZEN : HydroModel.Group.ICE_OPEN;
    }
}
