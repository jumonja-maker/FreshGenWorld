package dev.freshgenerator.underground;

import dev.freshgenerator.core.CaveHalls;
import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.landform.CaveHallDensity;
import dev.freshgenerator.landform.LandformDensity;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReferenceArray;

/** A rare geothermal collapse at the deepest ice floor, cave-connected to real deep ice galleries/cathedrals and
 * cached lock-free per RandomState so starts, decoration, and springs agree with zero repeated resolver allocation. */
public final class IceLavaCraters {
    static final int CELL = 352;
    private static final int MAX_RADIUS = 20;
    private static final int CACHE_SIZE = 1024, CACHE_MASK = CACHE_SIZE - 1;
    private IceLavaCraters() { }

    public record Crater(int x, int y, int z, double rPool) {
        public double rDeform() { return rPool + 6.5; }
        public double rThermal() { return rPool + 13.5; }

        /** Smooth 3D distance from the lava pool envelope [r <= rPool, y in [y-5, y]]. */
        public double lavaDistance(int bx, int by, int bz) {
            double hDist = Math.max(0.0, Math.hypot(bx - x, bz - z) - rPool);
            double vDist = by > y ? (by - y) : by < y - 5 ? (y - 5 - by) : 0.0;
            return Math.hypot(hDist, vDist);
        }

        /** Rounded 3D thermal dome (>= 13.5 blocks from every lava block in every direction, no flat box top!). */
        public boolean containsThermal(int bx, int by, int bz) {
            return lavaDistance(bx, by, bz) <= 13.5;
        }

        private boolean touches(int x0, int z0, int x1, int z1, double radius) {
            double dx = Math.max(0, Math.max(x0 - x, x - x1));
            double dz = Math.max(0, Math.max(z0 - z, z - z1));
            return dx * dx + dz * dz <= radius * radius;
        }
    }

    private record Entry(int i, int j, Crater crater) { }
    private static final class WorldCache {
        final WeakReference<RandomState> state;
        final AtomicReferenceArray<Entry> cells = new AtomicReferenceArray<>(CACHE_SIZE);
        WorldCache(RandomState state) { this.state = new WeakReference<>(state); }
    }
    private static volatile WorldCache last;
    public static void clearLast() { last = null; }

    private static WorldCache cacheFor(RandomState state) {
        WorldCache c = last;
        if (c != null && c.state.get() == state) return c;
        c = new WorldCache(state);
        last = c;
        return c;
    }

    // SplitMix finalizer with independent streams for chance, centre, radius and depth.
    private static long hash(long seed, int i, int j) {
        return GradientNoise.mix(seed ^ 0x6667656f74686572L ^ (i * 0x9e3779b97f4a7c15L) ^ (j * 0xc2b2ae3d27d4eb4fL));
    }

    private static double draw(long hash, int stream) {
        return (GradientNoise.mix(hash + stream * 0x9e3779b97f4a7c15L) >>> 11) * 0x1.0p-53;
    }

    /** Candidate on a quart centre, before the terrain test. Y is the offset above the ice bottom. */
    static Crater candidate(long seed, int i, int j) {
        long h = hash(seed, i, j);
        if (draw(h, 0) >= 0.16) return null;
        int x = i * CELL + 4 * (int) (draw(h, 1) * (CELL / 4)) + 2;
        int z = j * CELL + 4 * (int) (draw(h, 2) * (CELL / 4)) + 2;
        return new Crater(x, 3 + (int) (draw(h, 3) * 7), z, 3.5 + draw(h, 4) * 3);
    }

    public static List<Crater> nearChunk(RandomState state, NoiseBasedChunkGenerator noise, HydroField field,
                                          LandformDensity.World landforms, int x0, int z0) {
        return inBounds(state, noise, field, landforms, x0, z0, x0 + 15, z0 + 15);
    }

    public static boolean intersects(RandomState state, NoiseBasedChunkGenerator noise, HydroField field,
                                     LandformDensity.World landforms, BoundingBox box) {
        for (Crater c : inBounds(state, noise, field, landforms, box.minX(), box.minZ(), box.maxX(), box.maxZ())) {
            if (box.maxY() >= c.y - 17 && box.minY() <= c.y + 15) return true;
        }
        return false;
    }

    /** Conservative early rejection for the biome search, which does not own a generator or read future chunks. */
    public static boolean possibleThermal(long seed, int x, int y, int z) {
        return possibleThermal(seed, x, y, z, x, y, z);
    }

    /** Cheap candidate check for a feature which can reach a crater from outside its own chunk. */
    static boolean possibleThermal(long seed, int x0, int y0, int z0, int x1, int y1, int z1) {
        if (y1 < -104 || y0 > 4) return false;
        for (int i = Math.floorDiv(x0 - MAX_RADIUS, CELL); i <= Math.floorDiv(x1 + MAX_RADIUS, CELL); i++) {
            for (int j = Math.floorDiv(z0 - MAX_RADIUS, CELL); j <= Math.floorDiv(z1 + MAX_RADIUS, CELL); j++) {
                Crater c = candidate(seed, i, j);
                if (c != null && c.touches(x0, z0, x1, z1, c.rThermal())) return true;
            }
        }
        return false;
    }

    public static List<Crater> inBounds(RandomState state, NoiseBasedChunkGenerator noise, HydroField field,
                                         LandformDensity.World landforms, int x0, int z0, int x1, int z1) {
        if (field == null || landforms == null) return List.of();
        List<Crater> found = null;
        WorldCache cache = null;
        for (int i = Math.floorDiv(x0 - MAX_RADIUS, CELL); i <= Math.floorDiv(x1 + MAX_RADIUS, CELL); i++) {
            for (int j = Math.floorDiv(z0 - MAX_RADIUS, CELL); j <= Math.floorDiv(z1 + MAX_RADIUS, CELL); j++) {
                Crater site = candidate(state.seed(), i, j);
                if (site == null || !site.touches(x0, z0, x1, z1, site.rThermal())) continue;
                if (cache == null) cache = cacheFor(state);
                int slot = (i * 73 ^ j * 151) & CACHE_MASK;
                Entry e = cache.cells.getAcquire(slot);
                Crater resolved;
                if (e != null && e.i == i && e.j == j) {
                    resolved = e.crater;
                } else {
                    resolved = resolve(site, state, noise, field, landforms);
                    cache.cells.setRelease(slot, new Entry(i, j, resolved));
                }
                if (resolved != null) {
                    if (found == null) found = new ArrayList<>(1);
                    found.add(resolved);
                }
            }
        }
        return found == null ? List.of() : found;
    }

    private static Crater resolve(Crater site, RandomState state, NoiseBasedChunkGenerator noise,
                                  HydroField field, LandformDensity.World landforms) {
        var terrain = field.model().terrain();
        if (UnderLayers.coastal(terrain, site.x, site.z)) return null;
        var settings = noise.generatorSettings().value();
        var halls = CaveHallDensity.model(state, settings);
        UnderLayers.IceBand band;
        int qx = QuartPos.fromBlock(site.x), qz = QuartPos.fromBlock(site.z);
        if (halls != null) {
            band = halls.frostBand(site.x, site.z);
        } else {
            double base = terrain.at(site.x, site.z);
            var landBiome = CaveBiomes.iceSurface(noise.getBiomeSource(), state, settings, field, landforms);
            var surface = landBiome.getNoiseBiome(qx, QuartPos.fromBlock(Math.min(312, (int) Math.floor(base) + 2)), qz);
            band = UnderLayers.of(state.seed(), landforms).iceBand(site.x, site.z, base, surface, null, landforms);
        }
        if (!band.present() || band.bottom() > -34) return null;
        int minY = (int) Math.ceil(band.bottom()) + 3;
        int maxY = (int) Math.ceil(band.bottom()) + 12;
        int y = minY + (site.y - 3);
        // Require a real cave connection (karst gallery or DEEP_ICE hall) within reach so volcanic collapses
        // open organically into explorable deepest ice caves instead of forming unreachable buried lava bubbles.
        if (halls != null) {
            int connectedY = connectedCaveY(halls, site.x, site.z, minY, maxY, site.rDeform());
            if (connectedY == Integer.MIN_VALUE) return null;
            y = connectedY;
        }
        var source = noise.getBiomeSource();
        var caves = CaveBiomes.structureResolver(source.createUncachedResolver(state), noise, source, state);
        if (caves == null || !caves.getNoiseBiome(qx, QuartPos.fromBlock(y), qz).is(CaveBiomes.ICE_CAVES)) return null;
        return new Crater(site.x, y, site.z, site.rPool);
    }

    private static final CaveHalls.Level[] DEEP_LEVELS = {CaveHalls.Level.DEEP, CaveHalls.Level.MAIN, CaveHalls.Level.LOWER};

    /** Finds a deterministic deep karst gallery or DEEP_ICE hall within crater reach and returns the ideal lava surface
     * Y clamped to [minY, maxY], or Integer.MIN_VALUE if the site sits in solid uncarved rock. */
    private static int connectedCaveY(CaveHallDensity.Model halls, int cx, int cz, int minY, int maxY, double rDeform) {
        // First check if a DEEP_ICE hall reaches this collapse site.
        var nearHall = halls.near(cx, cz, rDeform + 8);
        if (nearHall != null && nearHall.kind == CaveHalls.Kind.DEEP_ICE) {
            double hf = nearHall.floor(cx, cz);
            if (hf >= minY - 4 && hf <= maxY + 14) return Math.clamp((int) Math.round(hf) - 3, minY, maxY);
        }
        // Probe concentric rings (0, 5, 10, 15 blocks) for an open deep karst gallery.
        for (int ring = 0; ring <= 3; ring++) {
            int n = ring == 0 ? 1 : 12;
            double r = ring * 5.0;
            for (int q = 0; q < n; q++) {
                double a = q * Math.PI / 6;
                int px = (int) Math.floor(cx + Math.cos(a) * r), pz = (int) Math.floor(cz + Math.sin(a) * r);
                for (var lvl : DEEP_LEVELS) {
                    int gy = (int) Math.floor(halls.level(lvl, px, pz));
                    if (gy < minY - 4 || gy > maxY + 14) continue;
                    if (halls.gallery(lvl, px, gy, pz) < -0.05 || halls.gallery(lvl, px, gy + 3, pz) < -0.05)
                        return Math.clamp(gy - 3, minY, maxY);
                }
            }
        }
        return Integer.MIN_VALUE;
    }
}
