package dev.freshgenerator.hydrology;

import dev.freshgenerator.landform.LandformDensity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunctions;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.generator.ConstantFunction;
import net.minecraft.world.level.levelgen.densityfunction.generator.GradientFunction;
import net.minecraft.world.level.levelgen.densityfunction.generator.SimpleDensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.BinaryFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.CacheFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.UnaryFunction;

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
 * and banding {@code iterateNoiseColumn} top-down avoids evaluating deep underground caves below the surface hit. */
public final class FastChunkFill {
    private static final Map<NoiseGeneratorSettings, Boolean> SKY_CLIP = new WeakHashMap<>();
    private static final Map<RandomState, HeightCache> HEIGHT_CACHES = new WeakHashMap<>();
    private record LastHeightCache(java.lang.ref.WeakReference<RandomState> state, HeightCache cache) { }
    private static volatile LastHeightCache lastHeightCache;

    private FastChunkFill() { }

    /** Whether {@code settings}'s final density is structurally upper-bounded by {@code squeeze((fissure - y) * c)}
     * when beardifier is empty, making sky-air clipping 100% bit-exact. Cached per settings instance. */
    public static boolean canSkyClip(NoiseGeneratorSettings settings) {
        synchronized (SKY_CLIP) {
            Boolean cached = SKY_CLIP.get(settings);
            if (cached != null) return cached;
        }
        boolean ok = matchesFinalDensity(settings.noiseRouter().finalDensity());
        synchronized (SKY_CLIP) { SKY_CLIP.put(settings, ok); }
        return ok;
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
                && g.fromCoordinate() <= -1000 && g.toCoordinate() >= 1000
                && g.fromValue() == (float) g.fromCoordinate()
                && g.toValue() == (float) g.toCoordinate();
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
        BlockState defaultBlock = settings.defaultBlock();
        BlockState air = Blocks.AIR.defaultBlockState();
        DensitySampler.Bound finalDensity = noiseChunk.cachingSamplers().get(settings.noiseRouter().finalDensity());
        try (ScopedDensityBuffer buf = finalDensity.sampleVolume(vol)) {
            int sizeZ = vol.sizeZ(), sizeX = vol.sizeX(), sizeY = vol.sizeY();
            for (int iz = 0; iz < sizeZ; iz++) {
                int bz = vol.blockZ(iz);
                for (int ix = 0; ix < sizeX; ix++) {
                    int bx = vol.blockX(ix);
                    int lastSecIdx = Integer.MIN_VALUE;
                    LevelChunkSection section = null;
                    for (int iy = sizeY - 1; iy >= 0; iy--) {
                        int by = vol.blockY(iy);
                        float d = buf.get(vol.indexUnchecked(ix, iy, iz));
                        BlockState state = ha.computeSubstance(bx, by, bz, d);
                        if (state == null) state = defaultBlock;
                        if (state == air) continue;
                        int secIdx = chunk.getSectionIndex(by);
                        if (secIdx != lastSecIdx) {
                            lastSecIdx = secIdx;
                            section = chunk.getSection(secIdx);
                        }
                        section.setBlockState(ix, SectionPos.sectionRelative(by), iz, state, false);
                        oceanFloor.update(ix, by, iz, state);
                        worldSurface.update(ix, by, iz, state);
                        if (ha.shouldScheduleFluidUpdate() && !state.getFluidState().isEmpty()) {
                            pos.set(bx, by, bz);
                            chunk.markPosForPostProcessing(pos);
                        }
                    }
                }
            }
        }
    }

    /** Banded top-down evaluation of {@code iterateNoiseColumn} for height queries (column == null, predicate != null).
     * Starts at {@link HydroAquifer#maxNonAirYForColumn} and steps down in 4-aligned bands (16 -> 32 -> 64 blocks),
     * avoiding 3D cave evaluation above the surface and below the first opaque hit. */
    public static OptionalInt bandedHeight(NoiseChunk noiseChunk, HydroAquifer ha, NoiseGeneratorSettings settings,
                                           int x, int z, int minY, int maxYExcl, Predicate<BlockState> predicate) {
        int topExcl = ha.maxNonAirYForColumn(x, z, minY, maxYExcl);
        BlockState defaultBlock = settings.defaultBlock();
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
            return last.cache.settings == settings ? last.cache : null;
        }
        synchronized (HEIGHT_CACHES) {
            HeightCache c = HEIGHT_CACHES.get(state);
            if (c != null) {
                lastHeightCache = new LastHeightCache(new java.lang.ref.WeakReference<>(state), c);
                return c.settings == settings ? c : null;
            }
            c = new HeightCache(settings);
            HEIGHT_CACHES.put(state, c);
            lastHeightCache = new LastHeightCache(new java.lang.ref.WeakReference<>(state), c);
            return c;
        }
    }

    public static final class HeightCache {
        private static final int SIZE = 1 << 14, MASK = SIZE - 1;
        final NoiseGeneratorSettings settings;
        private record Entry(int x, int z, int typeOrd, int minY, int height, int value) { }
        private final AtomicReferenceArray<Entry> slots = new AtomicReferenceArray<>(SIZE);
        HeightCache(NoiseGeneratorSettings settings) { this.settings = settings; }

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
