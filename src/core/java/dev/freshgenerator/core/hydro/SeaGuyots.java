package dev.freshgenerator.core.hydro;

import dev.freshgenerator.core.GradientNoise;
import java.util.concurrent.ConcurrentHashMap;

/** Guyots (user request 30.11, docs/underworld-ocean-1.0.md section 8): flat-topped seamounts of the abyssal plain. A
 * guyot was a volcanic island; the waves planed its summit flat at the sea level and the old crust under it cooled and
 * sank, taking the flat top down to a depth of its own (Hess 1946; the Mid-Pacific Mountains, the Emperor chain). Each is
 * a site: a flat summit plateau at its level (Y24-40, 23-39 blocks under the surface: older guyots lie deeper) with a
 * sharp break at its edge, flanks steepest under the break and easing into the plain, an irregular outline and gullies
 * down the flanks. They come in provinces (a slow field: chains and clusters) on the deep floor only (continentalness
 * below DEEP), never near land. The floor is only raised: where it already stands higher the guyot is not seen.
 * <p>A first build shaped them from noise in the density graph: where the noise fell steeply the edifice ended in a wall of
 * 60 blocks over 16 and the province mask raised half plateaus (seed 42 X1150 Z1300) - sites give the shape in blocks.
 * A pure function of the seed and the inputs; the caches only memoize. */
public final class SeaGuyots {
    static final int CELL = 640;
    /** Chance of a cell inside a full guyot province, the province field threshold and its fade. */
    static final double CHANCE = 0.75, PROVINCE_LOW = 0.0, PROVINCE_HIGH = 0.25;
    /** Deep floor only: continentalness at the centre, and the highest floor under the edifice (16 blocks under the
     * lowest summit level at least). */
    static final double DEEP = -0.45, FLOOR_MAX = 8;
    /** Summit level and its spread, base radius, plateau share of it, flank exponent (steep under the break). */
    static final double LEVEL = 24, LEVEL_SPAN = 16, BASE_MIN = 90, BASE_SPAN = 60, PLATEAU_MIN = 0.30, PLATEAU_SPAN = 0.12, FLANK = 1.4;
    private static final double SEA = HydroModel.SEA_LEVEL;

    private final HydroInputs inputs;
    private final BaseTerrain terrain;
    private final long seed;
    private final GradientNoise province, texture;
    private final ConcurrentHashMap<Long, Object> cells = new ConcurrentHashMap<>();
    private static final Object NONE = new Object();

    public SeaGuyots(HydroInputs inputs, BaseTerrain terrain, long seed) {
        this.inputs = inputs; this.terrain = terrain; this.seed = seed ^ 0x6A7_0757L;
        province = new GradientNoise(this.seed ^ 0x1D872B41L);
        texture = new GradientNoise(this.seed ^ 0x5F356495L);
    }

    /** One guyot: centre, summit level, base and plateau radius, the floor round it, outline phases. */
    public static final class Guyot {
        public final double x, z, level, base, plateau, floor;
        final double p1, p2, p3, gullies;
        Guyot(double x, double z, double level, double base, double plateau, double floor, long h) {
            this.x = x; this.z = z; this.level = level; this.base = base; this.plateau = plateau; this.floor = floor;
            p1 = unit(h, 21) * 2 * Math.PI; p2 = unit(h, 22) * 2 * Math.PI; p3 = unit(h, 23) * 2 * Math.PI;
            gullies = 7 + Math.floor(5 * unit(h, 24));
        }
        /** Outline toward theta: a share of the radii, 0.8..1.2. */
        double outline(double theta) { return 1 + 0.11 * Math.cos(2 * theta + p1) + 0.06 * Math.cos(3 * theta + p2) + 0.03 * Math.cos(5 * theta + p3); }
    }

    /** The sea floor with the guyots on it (h0: the floor before them). */
    public double floor(int x, int z, double h0) {
        if (h0 >= LEVEL + LEVEL_SPAN) return h0;
        // Only the guyot of the column's own cell: a centre lies 1.3 base radii from the edges of its cell and the edifice
        // ends at 1.25 of them, so no guyot reaches into the next cell.
        Guyot g = guyot(Math.floorDiv(x, CELL), Math.floorDiv(z, CELL));
        if (g == null) return h0;
        return Math.max(h0, surface(g, x + 0.5, z + 0.5));
    }

    /** The guyot's surface at a point, -infinity beyond its foot. */
    double surface(Guyot g, double x, double z) {
        double dx = x - g.x, dz = z - g.z, r = Math.hypot(dx, dz);
        if (r >= g.base * 1.25) return Double.NEGATIVE_INFINITY;
        double theta = Math.atan2(dz, dx), o = g.outline(theta), rp = g.plateau * o, rb = g.base * o;
        // A rounded break over BREAK blocks at the edge of the plateau; gullies notch the flanks below it.
        if (r <= rp - BREAK) return g.level + 0.8 * texture.fractal(x, z, 24, 2);
        double gully = 0.06 * Math.max(0, Math.cos(g.gullies * theta + 2 * texture.fractal(x, z, 60, 1)));
        double t = Math.max(0, (r - (rp - BREAK)) / (rb - rp + BREAK));
        if (t >= 1) return Double.NEGATIVE_INFINITY;
        double fall = 1 - Math.pow(1 - t, FLANK), drop = (g.level - g.floor) * Math.min(1, fall + gully * Math.sin(Math.PI * t));
        return g.level - drop + 0.8 * texture.fractal(x, z, 24, 2) * (1 - t);
    }
    static final double BREAK = 3;

    /** Direct-mapped memo over the cells (a 41 km window without conflicts): every deep sea column asks for its cell, and a
     * hash map with a boxed key allocated on each ask. NO_GUYOT marks a cell without one; a replaced entry is the same
     * value again (a pure memo). */
    private static final int TABLE_BITS = 6, TABLE_MASK = (1 << TABLE_BITS) - 1;
    private record Entry(int i, int j, Guyot guyot) { }
    private final java.util.concurrent.atomic.AtomicReferenceArray<Entry> table = new java.util.concurrent.atomic.AtomicReferenceArray<>(1 << (2 * TABLE_BITS));
    Guyot guyot(int i, int j) {
        int slot = (i & TABLE_MASK) | (j & TABLE_MASK) << TABLE_BITS;
        Entry e = table.getAcquire(slot);
        if (e != null && e.i == i && e.j == j) return e.guyot;
        Guyot g = guyotBuild(i, j);
        table.setRelease(slot, new Entry(i, j, g));
        return g;
    }
    private Guyot guyotBuild(int i, int j) {
        if (cells.size() > 8192) cells.clear();
        long v = ((long) i << 32) | (j & 0xffffffffL);
        v = (v ^ (v >>> 30)) * 0xBF58476D1CE4E5B9L; v = (v ^ (v >>> 27)) * 0x94D049BB133111EBL; v ^= v >>> 31;
        Long key = v;
        Object o = cells.get(key);
        if (o == null) {
            Guyot g = build(i, j);
            o = g == null ? NONE : g;
            Object prior = cells.putIfAbsent(key, o);
            if (prior != null) o = prior;
        }
        return o == NONE ? null : (Guyot) o;
    }

    private Guyot build(int i, int j) {
        long h = HydroModel.hash(seed, i, j);
        double base = BASE_MIN + BASE_SPAN * unit(h, 4);
        // Inside the cell with room for the foot: neighbours never overlap much.
        double x = (i + 0.5) * CELL + (unit(h, 1) - 0.5) * (CELL - 2.6 * base), z = (j + 0.5) * CELL + (unit(h, 2) - 0.5) * (CELL - 2.6 * base);
        double p = province.fractal(x, z, 6000, 2), w = smooth(PROVINCE_LOW, PROVINCE_HIGH, p);
        if (unit(h, 3) >= CHANCE * w) return null;
        if (inputs.continents((int) Math.floor(x), (int) Math.floor(z)) >= DEEP) return null;
        // The plain round its foot: deep, and no land or shoal anywhere under the edifice.
        double floor = Double.POSITIVE_INFINITY, high = Double.NEGATIVE_INFINITY;
        for (int k = 0; k < 12; k++) {
            double a = k * Math.PI / 6;
            for (double rr : new double[]{0.5, 1.0, 1.25}) {
                double hh = terrain.at(x + Math.cos(a) * base * rr, z + Math.sin(a) * base * rr);
                floor = Math.min(floor, hh); high = Math.max(high, hh);
            }
        }
        if (high > FLOOR_MAX || terrain.at(x, z) > FLOOR_MAX) return null;
        double level = LEVEL + LEVEL_SPAN * unit(h, 5), plateau = base * (PLATEAU_MIN + PLATEAU_SPAN * unit(h, 6));
        return new Guyot(x, z, level, base, plateau, floor, h);
    }

    private static double unit(long h, int k) { return (HydroModel.hash(h, k, 0x67) >>> 11) * 0x1.0p-53; }
    static double smooth(double a, double b, double v) {
        double t = (v - a) / (b - a);
        t = t < 0 ? 0 : t > 1 ? 1 : t;
        return t * t * (3 - 2 * t);
    }

    /** Guyots whose centre lies in a block box (diagnostics and tests). */
    public java.util.List<Guyot> in(int x0, int z0, int x1, int z1) {
        java.util.List<Guyot> out = new java.util.ArrayList<>();
        for (int j = Math.floorDiv(z0, CELL); j <= Math.floorDiv(z1, CELL); j++)
            for (int i = Math.floorDiv(x0, CELL); i <= Math.floorDiv(x1, CELL); i++) {
                Guyot g = guyot(i, j);
                if (g != null && g.x >= x0 && g.x <= x1 && g.z >= z0 && g.z <= z1) out.add(g);
            }
        return out;
    }
}
