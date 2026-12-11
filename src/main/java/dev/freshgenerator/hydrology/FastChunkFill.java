package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroModel;
import dev.freshgenerator.landform.CaveHallDensity;
import dev.freshgenerator.landform.CaveRoomDensity;
import dev.freshgenerator.landform.LandformDensity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensityBufferPool;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunctions;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.generator.ConstantFunction;
import net.minecraft.world.level.levelgen.densityfunction.generator.GradientFunction;
import net.minecraft.world.level.levelgen.densityfunction.generator.SimpleDensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.BinaryFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.CacheFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.UnaryFunction;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.OptionalInt;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Predicate;

/** Bit-exact fast paths for FreshGenerator's chunk noise fill ({@code doFill}) and single-column height queries
 * ({@code getBaseHeight} / {@code iterateNoiseColumn}).
 * <p>When {@code final_density} is proven structurally to be {@code min(squeeze((fissure - y) * c), caves) + beardifier}
 * with {@code c > 0}, every block above the chunk's strict {@link HydroAquifer#maxNonAirY} bound has strictly negative
 * density and produces {@code Blocks.AIR} with no fluid update. Clipping the sampled volume to that 4-aligned ceiling
 * skips evaluating all 3D cave networks across empty sky air (~55% of world height on plains/lowlands, ~32% on massifs),
 * and lazy/banded {@code iterateNoiseColumn} avoids constructing a 49-point {@code NoiseBasedAquifer} on clean land
 * columns and skips deep caves below the first opaque hit. */
public final class FastChunkFill {
    private record SkyClipInfo(boolean skyClip, boolean prelimIsTerrainMinus8) { }
    private static final Map<NoiseGeneratorSettings, SkyClipInfo> SKY_CLIP = new java.util.IdentityHashMap<>();
    private record LastSkyClip(WeakReference<NoiseGeneratorSettings> settings, SkyClipInfo info) { }
    private static volatile LastSkyClip lastSkyClip;

    private static final Map<RandomState, HeightCache> HEIGHT_CACHES = new WeakHashMap<>();
    private record LastHeightCache(WeakReference<RandomState> state, WeakReference<HeightCache> cache) { }
    private static volatile LastHeightCache lastHeightCache;

    private static final ContextMap EMPTY_BEARD = ContextMap.builder().set(Beardifier.CONTEXT_KEY, null).build();
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    private static final BlockState WATER = Blocks.WATER.defaultBlockState();
    private static final BlockState FLOWING = WATER.setValue(LiquidBlock.LEVEL, 1);
    private static final BlockState FALLING = WATER.setValue(LiquidBlock.LEVEL, 8);
    private static final BlockState LAVA = Blocks.LAVA.defaultBlockState();
    private static final BlockState CRUST = Blocks.MAGMA_BLOCK.defaultBlockState();
    private static final int[] DX = {1, -1, 0, 0}, DZ = {0, 0, 1, -1};

    private FastChunkFill() { }

    public static void clearCaches() {
        lastSkyClip = null;
        lastHeightCache = null;
        synchronized (SKY_CLIP) { SKY_CLIP.clear(); }
    }

    private static SkyClipInfo skyClipInfo(NoiseGeneratorSettings settings) {
        LastSkyClip l = lastSkyClip;
        if (l != null && l.settings.get() == settings) return l.info;
        synchronized (SKY_CLIP) {
            SkyClipInfo cached = SKY_CLIP.get(settings);
            if (cached != null) {
                lastSkyClip = new LastSkyClip(new WeakReference<>(settings), cached);
                return cached;
            }
        }
        SkyClipInfo info = new SkyClipInfo(
                matchesFinalDensity(settings.noiseRouter().finalDensity()),
                matchesPreliminarySurface(settings));
        synchronized (SKY_CLIP) {
            if (SKY_CLIP.size() > 64) SKY_CLIP.clear();
            SKY_CLIP.put(settings, info);
        }
        lastSkyClip = new LastSkyClip(new WeakReference<>(settings), info);
        return info;
    }

    /** Whether {@code settings}'s final density is structurally upper-bounded by {@code squeeze((fissure - y) * c)}
     * when beardifier is empty, making sky-air clipping 100% bit-exact. Identity-keyed to avoid NoiseRouter.hashCode(). */
    public static boolean canSkyClip(NoiseGeneratorSettings settings) {
        return skyClipInfo(settings).skyClip;
    }

    /** Whether {@code settings}'s aquifer {@code surfaceLevel} is {@code hydrology(terrain) - c} with {@code c >= 8}. */
    public static boolean preliminaryMatches(NoiseGeneratorSettings settings) {
        return skyClipInfo(settings).prelimIsTerrainMinus8;
    }

    private static boolean matchesPreliminarySurface(NoiseGeneratorSettings settings) {
        if (settings.aquifers().isEmpty()) return false;
        DensityFunction f = unwrap(settings.aquifers().get().surfaceLevel());
        if (!(f instanceof BinaryFunction sub) || sub.type() != BinaryFunction.Type.SUB) return false;
        DensityFunction l = unwrap(sub.left()), r = unwrap(sub.right());
        return l instanceof HydrologyDensity hd && HydrologyDensity.TERRAIN.equals(hd.output())
                && r instanceof ConstantFunction c && c.value() >= 8.0f;
    }

    private static DensityFunction unwrap(DensityFunction fn) {
        for (int guard = 0; guard < 16; guard++) {
            if (fn instanceof DensityFunctions.HolderHolder hh) fn = hh.function().value();
            else if (fn instanceof CacheFunction cf) fn = cf.input();
            else return fn;
        }
        return fn;
    }

    private static boolean matchesFinalDensity(DensityFunction root) {
        DensityFunction f = unwrap(root);
        if (!(f instanceof BinaryFunction add) || add.type() != BinaryFunction.Type.ADD) return false;
        DensityFunction l = unwrap(add.left()), r = unwrap(add.right());
        DensityFunction body;
        if (l == SimpleDensityFunction.BEARDIFIER) body = r;
        else if (r == SimpleDensityFunction.BEARDIFIER) body = l;
        else return false;
        if (!(body instanceof BinaryFunction min) || min.type() != BinaryFunction.Type.MIN) return false;
        return matchesSurfaceDensity(min.left()) || matchesSurfaceDensity(min.right());
    }

    private static boolean matchesSurfaceDensity(DensityFunction fn) {
        DensityFunction f = unwrap(fn);
        if (!(f instanceof UnaryFunction u) || u.type() != UnaryFunction.Type.SQUEEZE) return false;
        DensityFunction m = unwrap(u.input());
        if (!(m instanceof BinaryFunction mul) || mul.type() != BinaryFunction.Type.MUL) return false;
        DensityFunction ml = unwrap(mul.left()), mr = unwrap(mul.right());
        DensityFunction diff;
        if (ml instanceof ConstantFunction c && c.value() > 0f) diff = mr;
        else if (mr instanceof ConstantFunction c && c.value() > 0f) diff = ml;
        else return false;
        if (!(diff instanceof BinaryFunction sub) || sub.type() != BinaryFunction.Type.SUB) return false;
        DensityFunction sl = unwrap(sub.left()), sr = unwrap(sub.right());
        if (!(sl instanceof LandformDensity ld) || !LandformDensity.FISSURE.equals(ld.output())) return false;
        return sr instanceof GradientFunction g
                && g.axis() == Direction.Axis.Y
                && g.fromCoordinate() instanceof GradientFunction.Coordinate.Absolute fromAbs
                && g.toCoordinate() instanceof GradientFunction.Coordinate.Absolute toAbs
                && fromAbs.coordinate() <= -1000 && toAbs.coordinate() >= 1000
                && g.fromValue() == (float) fromAbs.coordinate()
                && g.toValue() == (float) toAbs.coordinate();
    }

    /** Sky-clipped, section-cached, direct-dispatch chunk fill for non-village FreshGenerator chunks. */
    public static void doFill(NoiseChunk noiseChunk, HydroAquifer ha, ChunkAccess chunk, NoiseGeneratorSettings settings) {
        Heightmap oceanFloor = chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.OCEAN_FLOOR_WG);
        Heightmap worldSurface = chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.WORLD_SURFACE_WG);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        DensityVolume fullVol = noiseChunk.volume();
        int clippedTop = ha.maxNonAirY(fullVol);
        DensityVolume vol = clippedTop < fullVol.maxBlockY() + 1
                ? new DensityVolume(fullVol.sizeX(), clippedTop - fullVol.minBlockY(), fullVol.sizeZ(),
                        fullVol.minBlockX(), fullVol.minBlockY(), fullVol.minBlockZ())
                : fullVol;
        BlockState defaultBlock = Blocks.STONE.defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();
        DensitySampler.Bound finalDensity = noiseChunk.cachingSamplers().get(settings.noiseRouter().finalDensity());
        try (ScopedDensityBuffer buf = finalDensity.sampleVolume(vol)) {
            int sizeZ = vol.sizeZ(), sizeX = vol.sizeX(), sizeY = vol.sizeY();
            for (int iz = 0; iz < sizeZ; iz++) {
                int bz = vol.blockZ(iz);
                for (int ix = 0; ix < sizeX; ix++) {
                    int bx = vol.blockX(ix);
                    boolean fastSolidCol = ha.isFastSolidColumn(bx, bz);
                    boolean needFloor = true, needSurface = true;
                    int lastSecIdx = Integer.MIN_VALUE;
                    LevelChunkSection section = null;
                    for (int iy = sizeY - 1; iy >= 0; iy--) {
                        int by = vol.blockY(iy);
                        float d = buf.get(vol.indexUnchecked(ix, iy, iz));
                        if (d > 0.0f && fastSolidCol) {
                            int secIdx = chunk.getSectionIndex(by);
                            if (secIdx != lastSecIdx) {
                                lastSecIdx = secIdx;
                                section = chunk.getSection(secIdx);
                            }
                            section.setBlockState(ix, SectionPos.sectionRelative(by), iz, defaultBlock, false);
                            if (needFloor && oceanFloor.update(ix, by, iz, defaultBlock)) needFloor = false;
                            if (needSurface && worldSurface.update(ix, by, iz, defaultBlock)) needSurface = false;
                            continue;
                        }
                        BlockState state = ha.computeSubstance(bx, by, bz, d);
                        if (state == null) state = defaultBlock;
                        if (state == air) continue;
                        int secIdx = chunk.getSectionIndex(by);
                        if (secIdx != lastSecIdx) {
                            lastSecIdx = secIdx;
                            section = chunk.getSection(secIdx);
                        }
                        section.setBlockState(ix, SectionPos.sectionRelative(by), iz, state, false);
                        if (needFloor && oceanFloor.update(ix, by, iz, state)) needFloor = false;
                        if (needSurface && worldSurface.update(ix, by, iz, state)) needSurface = false;
                        if (ha.shouldScheduleFluidUpdate() && !state.getFluidState().isEmpty()) {
                            pos.set(bx, by, bz);
                            chunk.markPosForPostProcessing(pos);
                        }
                    }
                }
            }
        }
    }

    /** Aquifer-free lazy banded height evaluation for clean land columns.
     * <p>Avoids constructing {@code NoiseChunk} and its 49-point {@code NoiseBasedAquifer.maxSurfaceLevel} grid when the
     * column is proven free of underground carves/chambers/rifts and every block above the hit lies at or above
     * {@code aquiferSafeY = max(seaLevel, floor(maxTerrainBound8 - 8)) + 5} (where {@code NoiseBasedAquifer.computeSubstance}
     * is mathematically guaranteed to return {@code AIR}). Falls back to {@code null} (full {@code NoiseChunk}) on any
     * ocean, cliff, cave-mouth, chamber, rift, or carve column so the result is 100% bit-exact. */
    public static OptionalInt tryLazyBandedHeight(RandomState state, NoiseGeneratorSettings settings, HydroField field,
                                                  Aquifer.FluidPicker globalFluidPicker, int x, int z, int minY, int maxYExcl,
                                                  Predicate<BlockState> predicate) {
        if (!preliminaryMatches(settings)) return null;
        int seaLevel = settings.seaLevel();
        if (globalFluidPicker.computeFluid(x, seaLevel, z).at(seaLevel) != AIR) return null;
        HydroField.Column col = new HydroField.Column();
        field.column(x, z, col);
        if (col.seaFree) return null;
        LandformDensity.World landforms = LandformDensity.world(state, settings);
        if (landforms != null && (landforms.tubesPossible(x, z) || landforms.ponorNear(x, z, HydroAquifer.PONOR_NEAR) != null)) return null;
        CaveRoomDensity.Model rooms = CaveRoomDensity.model(state, settings);
        if (rooms != null && rooms.near(x, z) != null) return null;
        CaveHallDensity.Model halls = CaveHallDensity.model(state, settings);
        if (halls != null && halls.skyNear(x, z) != null) return null;
        int cx0 = x & ~15, cz0 = z & ~15;
        if (!field.springsNearChunk(cx0, cz0).isEmpty() || !field.grottoes().nearChunk(cx0, cz0).isEmpty()) return null;

        int ground = (int) Math.ceil(col.terrain);
        double lava = landforms == null ? Double.NaN : landforms.lavaAt(x, z);
        int lavaTop = Double.isNaN(lava) ? Integer.MIN_VALUE : (int) Math.floor(lava);
        boolean crust = lavaTop != Integer.MIN_VALUE && landforms.crustAt(x, z);
        int water = col.wet() ? col.water : HydroModel.NO_WATER;
        int self = col.effectiveWater();
        int surfaceLevel = Math.max(water, self);
        int curtain = HydroModel.NO_WATER;
        if (self != HydroModel.NO_WATER || water != HydroModel.NO_WATER) {
            HydroField.Column nb = new HydroField.Column();
            for (int d = 0; d < 4; d++) {
                field.column(x + DX[d], z + DZ[d], nb);
                int w = nb.effectiveWater();
                if (w != HydroModel.NO_WATER && nb.wetIncludingSea() && self != HydroModel.NO_WATER && w >= self + 2 && w > curtain) {
                    curtain = w;
                }
            }
        }
        double maxTerr8 = field.maxTerrainBound8(x, z);
        int aquiferSafeY = Math.max(seaLevel, (int) Math.floor(maxTerr8 - 8.0)) + 5;
        int maxPossible = Math.max(Math.max((int) Math.ceil(Math.max(col.terrain, col.base)), lavaTop), Math.max(water, curtain));
        // If a surrounding cliff could raise a native aquifer cell strictly above maxPossible, fall back to NoiseChunk.
        if (aquiferSafeY - 1 > maxPossible) return null;
        int topExcl = Math.min(maxYExcl, Math.max(Math.min(maxYExcl, minY + 4), (maxPossible + 4) & ~3));
        if (topExcl < maxYExcl && globalFluidPicker.computeFluid(x, topExcl, z).at(topExcl) != AIR) return null;

        BlockState defaultBlock = Blocks.STONE.defaultBlockState();
        HeightCache hc = heightCache(state, settings);
        DensitySampler finalSampler = hc != null ? hc.finalDensitySampler : state.getSampler(settings.noiseRouter().finalDensity());
        DensityBufferPool pool = state.acquireDensityBufferPool();
        try {
            SamplerContext ctx = SamplerContext.builder()
                    .setUserFields(EMPTY_BEARD)
                    .useBufferArena(pool)
                    .enableCaches()
                    .build();
            int bandSize = 16;
            for (int hi = topExcl; hi > minY; ) {
                int lo = Math.max(minY, (hi - bandSize) & ~3);
                if (lo >= hi) lo = Math.max(minY, hi - 4);
                if (lo < minY) lo = minY;
                DensityVolume sub = new DensityVolume(1, hi - lo, 1, x, lo, z);
                try (ScopedDensityBuffer buf = ctx.acquireBuffer(sub)) {
                    finalSampler.sampleVolume(ctx, buf, sub);
                    for (int yi = sub.sizeY() - 1; yi >= 0; yi--) {
                        int y = sub.blockY(yi);
                        float d = buf.get(sub.indexUnchecked(0, yi, 0));
                        if (d > 0.0f) {
                            if (predicate.test(defaultBlock)) return OptionalInt.of(y + 1);
                            continue;
                        }
                        if (y >= ground - 1) {
                            if (y <= lavaTop) {
                                BlockState st = (y == lavaTop && crust) ? CRUST : LAVA;
                                if (predicate.test(st)) return OptionalInt.of(y + 1);
                                continue;
                            }
                            if (water != HydroModel.NO_WATER && y <= water) {
                                if (predicate.test(WATER)) return OptionalInt.of(y + 1);
                                continue;
                            }
                            if (curtain != HydroModel.NO_WATER && surfaceLevel != HydroModel.NO_WATER && y > surfaceLevel && y <= curtain) {
                                BlockState st = y == curtain ? FLOWING : FALLING;
                                if (predicate.test(st)) return OptionalInt.of(y + 1);
                                continue;
                            }
                        }
                        // Unhandled d <= 0 block delegates to nativeAquifer: safe only if proven AIR above aquiferSafeY.
                        if (y < aquiferSafeY || globalFluidPicker.computeFluid(x, y, z).at(y) != AIR) return null;
                    }
                }
                hi = lo;
                if (bandSize < 64) bandSize <<= 1;
            }
            return OptionalInt.empty();
        } finally {
            state.releaseDensityBufferPool(pool);
        }
    }

    /** Banded top-down evaluation of {@code iterateNoiseColumn} for height queries (column == null, predicate != null).
     * Starts at {@link HydroAquifer#maxNonAirYForColumn} and steps down in 4-aligned bands (16 -> 32 -> 64 blocks),
     * avoiding 3D cave evaluation above the surface and below the first opaque hit. */
    public static OptionalInt bandedHeight(NoiseChunk noiseChunk, HydroAquifer ha, NoiseGeneratorSettings settings,
                                           int x, int z, int minY, int maxYExcl, Predicate<BlockState> predicate) {
        int topExcl = ha.maxNonAirYForColumn(x, z, minY, maxYExcl);
        BlockState defaultBlock = Blocks.STONE.defaultBlockState();
        DensitySampler.Bound finalDensity = noiseChunk.cachingSamplers().get(settings.noiseRouter().finalDensity());
        int bandSize = 16;
        for (int hi = topExcl; hi > minY; ) {
            int lo = Math.max(minY, (hi - bandSize) & ~3);
            if (lo >= hi) lo = Math.max(minY, hi - 4);
            if (lo < minY) lo = minY;
            DensityVolume sub = new DensityVolume(1, hi - lo, 1, x, lo, z);
            try (ScopedDensityBuffer buf = finalDensity.sampleVolume(sub)) {
                for (int yi = sub.sizeY() - 1; yi >= 0; yi--) {
                    int y = sub.blockY(yi);
                    float d = buf.get(sub.indexUnchecked(0, yi, 0));
                    BlockState state = ha.computeSubstance(x, y, z, d);
                    if (state == null) state = defaultBlock;
                    if (predicate.test(state)) return OptionalInt.of(y + 1);
                }
            }
            hi = lo;
            if (bandSize < 64) bandSize <<= 1;
        }
        return OptionalInt.empty();
    }

    /** Per-world lock-free direct-mapped cache for {@code NoiseBasedChunkGenerator.getBaseHeight} queries. */
    public static HeightCache heightCache(RandomState state, NoiseGeneratorSettings settings) {
        LastHeightCache last = lastHeightCache;
        if (last != null && last.state.get() == state) {
            HeightCache c = last.cache.get();
            if (c != null) return c.settings == settings ? c : null;
        }
        synchronized (HEIGHT_CACHES) {
            HeightCache c = HEIGHT_CACHES.get(state);
            if (c != null) {
                lastHeightCache = new LastHeightCache(new WeakReference<>(state), new WeakReference<>(c));
                return c.settings == settings ? c : null;
            }
        }
        DensitySampler finalSampler = state.getSampler(settings.noiseRouter().finalDensity());
        HeightCache c;
        synchronized (HEIGHT_CACHES) {
            c = HEIGHT_CACHES.get(state);
            if (c == null) {
                c = new HeightCache(settings, finalSampler);
                HEIGHT_CACHES.put(state, c);
            }
        }
        lastHeightCache = new LastHeightCache(new WeakReference<>(state), new WeakReference<>(c));
        return c.settings == settings ? c : null;
    }

    public static final class HeightCache {
        private static final int SIZE = 1 << 14, MASK = SIZE - 1;
        final NoiseGeneratorSettings settings;
        final DensitySampler finalDensitySampler;
        private record Entry(int x, int z, int typeOrd, int minY, int height, int value) { }
        private final AtomicReferenceArray<Entry> slots = new AtomicReferenceArray<>(SIZE);
        HeightCache(NoiseGeneratorSettings settings, DensitySampler finalDensitySampler) {
            this.settings = settings;
            this.finalDensitySampler = finalDensitySampler;
        }

        private static int slot(int x, int z, int typeOrd) {
            int h = x * 0x9E3779B1 ^ Integer.rotateLeft(z * 0x85EBCA6B, 13) ^ (typeOrd * 0x27D4EB2D);
            return (h ^ (h >>> 15)) & MASK;
        }

        public int get(int x, int z, int typeOrd, int minY, int height) {
            Entry e = slots.getAcquire(slot(x, z, typeOrd));
            return e != null && e.x == x && e.z == z && e.typeOrd == typeOrd && e.minY == minY && e.height == height
                    ? e.value : Integer.MIN_VALUE;
        }

        public void put(int x, int z, int typeOrd, int minY, int height, int value) {
            slots.setRelease(slot(x, z, typeOrd), new Entry(x, z, typeOrd, minY, height, value));
        }
    }
}
