package dev.freshgenerator.hydrology;

import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroModel;
import dev.freshgenerator.landform.CaveHallDensity;
import dev.freshgenerator.landform.CaveRoomDensity;
import dev.freshgenerator.landform.LandformDensity;
import net.minecraft.core.Direction;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.NoiseColumn;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.SurfaceExtensions;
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

/** Bit-exact sky clipping for chunk terrain generation and lazy single-column height queries.
 * <p>When {@code final_density} is proven structurally to be {@code min(squeeze((fissure - y) * c), caves) + beardifier}
 * with {@code c > 0}, every block above the chunk's strict {@link #maxNonAirY} bound has strictly negative
 * density and produces {@code Blocks.AIR} with no fluid update. Clipping the sampled volume to that 4-aligned ceiling
 * skips evaluating all 3D cave networks across empty sky air (~55% of world height on plains/lowlands, ~32% on massifs),
 * and lazy {@code getFirstFreeHeight} avoids constructing a 49-point {@code NoiseBasedAquifer} on clean land
 * columns and skips deep caves below the first opaque hit. */
public final class FastChunkFill {
    public interface FluidPickerAccess {
        Aquifer.FluidPicker freshgenerator$fluidPicker();
    }

    private record SkyClipInfo(boolean skyClip, boolean prelimIsTerrainMinus8) { }
    private record LastSkyClip(WeakReference<NoiseGeneratorSettings> settings, SkyClipInfo info) { }
    private static final int SKY_CLIP_SLOTS = 16;
    private static final AtomicReferenceArray<LastSkyClip> SKY_CLIP = new AtomicReferenceArray<>(SKY_CLIP_SLOTS);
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
        for (int i = 0; i < SKY_CLIP_SLOTS; i++) SKY_CLIP.setRelease(i, null);
    }

    private static SkyClipInfo skyClipInfo(NoiseGeneratorSettings settings) {
        LastSkyClip l = lastSkyClip;
        if (l != null && l.settings.get() == settings) return l.info;
        int slot = System.identityHashCode(settings) & (SKY_CLIP_SLOTS - 1);
        LastSkyClip c = SKY_CLIP.getAcquire(slot);
        if (c != null && c.settings.get() == settings) {
            lastSkyClip = c;
            return c.info;
        }
        SkyClipInfo info = new SkyClipInfo(
                matchesFinalDensity(settings.noiseRouter().finalDensity()),
                matchesPreliminarySurface(settings));
        LastSkyClip entry = new LastSkyClip(new WeakReference<>(settings), info);
        SKY_CLIP.setRelease(slot, entry);
        lastSkyClip = entry;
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

    /** Strict upper bound (exclusive, aligned to 4 blocks) before surface extensions in {@code volume} for MC 26.4
     * {@code NoiseChunk} sky-clipping when beardifier, blender and village grading are absent. Returns
     * {@code volume.maxBlockY() + 1} whenever clipping is not proven 100% bit-exact. */
    public static int maxNonAirY(RandomState state, NoiseGeneratorSettings settings, HydroField field,
                                 Aquifer.FluidPicker globalFluidPicker, DensityVolume volume) {
        int fullTop = volume.maxBlockY() + 1;
        if (globalFluidPicker == null || !canSkyClip(settings) || !preliminaryMatches(settings)) return fullTop;
        int minX = volume.minBlockX(), maxX = volume.maxBlockX();
        int minZ = volume.minBlockZ(), maxZ = volume.maxBlockZ();
        int seaLevel = settings.seaLevel();
        if (globalFluidPicker.computeFluid(minX, seaLevel, minZ).at(seaLevel) != AIR) return fullTop;
        int maxY = Math.max(seaLevel, (int) Math.floor(field.maxTerrainBoundBox(minX - 8, minZ - 8, maxX + 8, maxZ + 8) - 8.0)) + 4;
        if (globalFluidPicker.computeFluid(minX, maxY + 1, minZ).at(maxY + 1) != AIR) return fullTop;
        for (double[] sp : field.springsNearChunk(minX & ~15, minZ & ~15)) {
            int sy = (int) Math.ceil(sp[3]);
            if (sy > maxY) maxY = sy;
        }
        LandformDensity.World landforms = LandformDensity.world(state, settings);
        boolean checkLava = landforms != null && (landforms.hasLavaNear(minX, minZ) || landforms.hasLavaNear(maxX, minZ)
                || landforms.hasLavaNear(minX, maxZ) || landforms.hasLavaNear(maxX, maxZ));
        HydroField.Column column = new HydroField.Column();
        HydroField.Column nb = new HydroField.Column();
        for (int z = minZ; z <= maxZ; z++) {
            boolean edgeZ = z == minZ || z == maxZ;
            for (int x = minX; x <= maxX; x++) {
                field.column(x, z, column);
                if (column.seaFree) return fullTop;
                int g = (int) Math.ceil(Math.max(column.terrain, column.base));
                if (g > maxY) maxY = g;
                if (column.wet() && column.water > maxY) maxY = column.water;
                if (checkLava) {
                    double lava = landforms.lavaAt(x, z);
                    if (!Double.isNaN(lava)) {
                        int lt = (int) Math.floor(lava);
                        if (lt > maxY) maxY = lt;
                    }
                }
                if ((edgeZ || x == minX || x == maxX) && column.effectiveWater() != HydroModel.NO_WATER) {
                    if (x == minX) { field.column(x - 1, z, nb); if (nb.wetIncludingSea()) maxY = Math.max(maxY, nb.effectiveWater()); }
                    if (x == maxX) { field.column(x + 1, z, nb); if (nb.wetIncludingSea()) maxY = Math.max(maxY, nb.effectiveWater()); }
                    if (z == minZ) { field.column(x, z - 1, nb); if (nb.wetIncludingSea()) maxY = Math.max(maxY, nb.effectiveWater()); }
                    if (z == maxZ) { field.column(x, z + 1, nb); if (nb.wetIncludingSea()) maxY = Math.max(maxY, nb.effectiveWater()); }
                }
            }
        }
        int topExcl = (maxY + 4) & ~3;
        int minAllowed = Math.min(fullTop, volume.minBlockY() + 4);
        return Math.min(fullTop, Math.max(minAllowed, topExcl));
    }

    /** Native pillars are added after density sampling and stop at NoiseColumn.maxBlockY().
     * Compute their upper envelope on one dry scratch column. Each call can only raise
     * its solid top, and water or a suppressed pillar can only lower the real result.
     * This preserves the game's seed-specific roofs without sampling caves up to build height. */
    public static int includeBadlandsPillars(SurfaceExtensions extensions, DensityVolume volume, int topExclusive) {
        int fullTop = volume.maxBlockY() + 1;
        if (topExclusive >= fullTop) return fullTop;
        int floor = topExclusive - 1;
        NoiseColumn envelope = new NoiseColumn(floor, fullTop - floor);
        envelope.setSolid(floor);
        for (int z = volume.minBlockZ(); z <= volume.maxBlockZ(); z++) {
            for (int x = volume.minBlockX(); x <= volume.maxBlockX(); x++) {
                extensions.extendErodedBadlands(envelope, x, z);
            }
        }
        return Math.min(fullTop, (envelope.topBlockY() + 4) & ~3);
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
        int water = col.wet() ? col.spillLip() : HydroModel.NO_WATER;
        int self = col.effectiveLip();
        int surfaceLevel = Math.max(water, self);
        int curtain = HydroModel.NO_WATER;
        if (self != HydroModel.NO_WATER || water != HydroModel.NO_WATER) {
            HydroField.Column nb = new HydroField.Column();
            for (int d = 0; d < 4; d++) {
                field.column(x + DX[d], z + DZ[d], nb);
                int w = nb.effectiveLip();
                if (w != HydroModel.NO_WATER && nb.wetIncludingSea() && self != HydroModel.NO_WATER && w > self && w > curtain
                        && (w >= self + 2 || col.seaFree && nb.seaFree && nb.terrain > self)) {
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
                                BlockState st = col.fallingRun() ? (curtain > water || y < water ? FALLING : FLOWING) : WATER;
                if (predicate.test(st)) return OptionalInt.of(y + 1);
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

    /** Per-world lock-free direct-mapped cache for {@code NoiseBasedChunkGenerator.getFirstFreeHeight} queries. */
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
