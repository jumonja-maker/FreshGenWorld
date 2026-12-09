package dev.freshgenerator.core;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;

/** Skerries (user request 04.12): archipelagos of small rocky islets off the cold coasts - the skerry guard of Norway, the
 * archipelagos of Stockholm and Turku. The ice sheet scoured the bedrock of the coast into low rounded whalebacks (roches
 * moutonnees: a gentle side against the ice, a steep plucked side downstream) and the sea drowned the hollows between them.
 * Here: at most one archipelago per CELL x CELL cell, on the coast (the signed shore distance near zero) of a cool or cold
 * zone (zone temperature under COLD) over a shallow shelf. Its islets stand on a grid along the coast and out to sea, denser
 * near the shore, in clusters; most are small (3-7 blocks), a few large; a fifth stay awash just under the surface. Each
 * islet is validated where it stands: in the real sea (the ground under the sea, not too deep), off the shore contour.
 * <p>Pure functions of the seed and of the inputs; the sites are memoized per cell. An islet only raises the ground. */
public final class Skerries {
    public static final int CELL = 640, TRIES = 20, GRID = 22;
    /** Chance of an archipelago in a cell with a cold coast (0.8 gave one per 3 km2 on a cold seed: audit of aed8b0a2). */
    public static final double COLD = -0.10, COAST_BAND = 22, CHANCE = 0.45, SEA = 63;
    /** Half length along the coast and depth out to sea of an archipelago. */
    public static final double ALONG_MIN = 180, ALONG_SPREAD = 240, OUT_MIN = 90, OUT_SPREAD = 130;
    /** The shelf an islet may stand on: ground at its centre between SEA - DEEPEST and SEA - 1. */
    public static final double DEEPEST = 24;
    /** Drop of the underwater flank per block beyond the waterline. */
    public static final double FLANK = 1.5;
    /** Index grid of an archipelago (blocks). */
    static final int INDEX = 32;

    /** One islet: centre, radius across the ice flow, length factor along it (stoss side, lee side), flow direction, top. */
    public record Islet(double x, double z, double r, double stoss, double lee, double fx, double fz, double top, long key) {
        /** Reach of the islet's shape (its flank down to the shelf) from the centre. */
        double reach() { return Math.max(stoss, lee) * (r + (top - (SEA - DEEPEST)) / FLANK) + 2; }
    }
    /** An archipelago: its islets in an index grid over its box. */
    public static final class Site {
        public final double minX, minZ, maxX, maxZ;
        final int gw, gh;
        final Islet[][] grid;
        public final List<Islet> islets;
        Site(List<Islet> islets) {
            this.islets = islets;
            double ax = Double.MAX_VALUE, az = Double.MAX_VALUE, bx = -Double.MAX_VALUE, bz = -Double.MAX_VALUE;
            for (Islet i : islets) {
                double e = i.reach();
                ax = Math.min(ax, i.x - e); az = Math.min(az, i.z - e); bx = Math.max(bx, i.x + e); bz = Math.max(bz, i.z + e);
            }
            minX = ax; minZ = az; maxX = bx; maxZ = bz;
            gw = Math.max(1, (int) Math.ceil((bx - ax) / INDEX)); gh = Math.max(1, (int) Math.ceil((bz - az) / INDEX));
            List<List<Islet>> cells = new ArrayList<>(gw * gh);
            for (int k = 0; k < gw * gh; k++) cells.add(new ArrayList<>());
            for (Islet i : islets) {
                double e = i.reach();
                int c0 = cx(i.x - e), c1 = cx(i.x + e), r0 = cz(i.z - e), r1 = cz(i.z + e);
                for (int a = c0; a <= c1; a++) for (int b = r0; b <= r1; b++) cells.get(b * gw + a).add(i);
            }
            grid = new Islet[gw * gh][];
            for (int k = 0; k < gw * gh; k++) grid[k] = cells.get(k).toArray(new Islet[0]);
        }
        int cx(double x) { return Math.clamp((int) Math.floor((x - minX) / INDEX), 0, gw - 1); }
        int cz(double z) { return Math.clamp((int) Math.floor((z - minZ) / INDEX), 0, gh - 1); }
        Islet[] at(double x, double z) {
            if (x < minX || x > maxX || z < minZ || z > maxZ) return NO_ISLETS;
            return grid[cz(z) * gw + cx(x)];
        }
    }
    private static final Islet[] NO_ISLETS = new Islet[0];

    private final long seed;
    private final GradientNoise cluster, rough;
    private final ConcurrentHashMap<Long, Object> cells = new ConcurrentHashMap<>();
    private static final Object NONE = new Object();
    private record Slot(int ci, int cj, Site site) { }
    private static final int SLOT_BITS = 6, SLOT_MASK = (1 << SLOT_BITS) - 1;
    private final AtomicReferenceArray<Slot> table = new AtomicReferenceArray<>(1 << (2 * SLOT_BITS));

    public Skerries(long seed) {
        this.seed = seed ^ 0x736b65727279L;
        cluster = new GradientNoise(this.seed ^ 0x1L);
        rough = new GradientNoise(this.seed ^ 0x2L);
    }
    private double unit(long a, long b) { return GradientNoise.unit(seed, a, b); }

    public Site site(int ci, int cj, Fjords.Inputs in) {
        int idx = (ci & SLOT_MASK) << SLOT_BITS | (cj & SLOT_MASK);
        Slot s = table.getAcquire(idx);
        if (s != null && s.ci == ci && s.cj == cj) return s.site;
        long key = (long) ci << 32 ^ (cj & 0xffffffffL);
        Object o = cells.get(key);
        if (o == null) {
            Site f = build(ci, cj, in);
            o = f == null ? NONE : f;
            cells.putIfAbsent(key, o);
            if (cells.size() > 4096) cells.clear();
        }
        Site site = o == NONE ? null : (Site) o;
        table.setRelease(idx, new Slot(ci, cj, site));
        return site;
    }

    private Site build(int ci, int cj, Fjords.Inputs in) {
        long k0 = GradientNoise.mix(seed ^ (ci * 0x9E3779B97F4A7C15L + cj * 0xC2B2AE3D27D4EB4FL));
        if (unit(k0, 1) >= CHANCE) return null;
        for (int t = 0; t < TRIES; t++) {
            int px = ci * CELL + 80 + (int) (unit(k0, 10 + t) * (CELL - 160));
            int pz = cj * CELL + 80 + (int) (unit(k0, 50 + t) * (CELL - 160));
            if (Math.abs(in.shore(px, pz)) > COAST_BAND || in.zone(px, pz) >= COLD) continue;
            double gx = in.shore(px + 24, pz) - in.shore(px - 24, pz), gz = in.shore(px, pz + 24) - in.shore(px, pz - 24);
            double g = Math.hypot(gx, gz);
            if (g < 8) continue;
            double nx = gx / g, nz = gz / g;                     // inland
            // A shallow shelf off the coast, under the real sea.
            double off = in.ground((int) Math.round(px - nx * 60), (int) Math.round(pz - nz * 60));
            if (off > SEA - 2 || off < SEA - DEEPEST - 6) continue;
            double along = ALONG_MIN + ALONG_SPREAD * unit(k0, 100 + t), out = OUT_MIN + OUT_SPREAD * unit(k0, 200 + t);
            double tx = -nz, tz = nx;
            List<Islet> islets = new ArrayList<>();
            long k1 = GradientNoise.mix(k0 + t * 7919L);
            for (int iu = (int) Math.floor(-along / GRID); iu <= (int) Math.ceil(along / GRID); iu++)
                for (int iv = 0; iv * GRID <= out; iv++) {
                    long h = GradientNoise.mix(k1 ^ (iu * 0x9E3779B97F4A7C15L + iv * 0xD6E8FEB86659FD93L));
                    double u = (iu + 0.15 + 0.7 * GradientNoise.unit(h, 1, 0)) * GRID, v = 8 + (iv + 0.15 + 0.7 * GradientNoise.unit(h, 2, 0)) * GRID;
                    if (v > out) continue;
                    // Denser near the shore and toward the middle, in clusters (sounds between them).
                    double near = Math.pow(1 - v / out, 0.7), ends = 1 - Math.pow(Math.abs(u) / along, 3);
                    double clus = 0.5 + 0.5 * cluster.value(u / 110.0 + ci * 7.1, v / 90.0 + cj * 5.3);
                    if (GradientNoise.unit(h, 3, 0) >= 0.85 * near * ends * (0.25 + 0.95 * clus)) continue;
                    double x = px + tx * u - nx * v, z = pz + tz * u - nz * v;
                    int ix = (int) Math.round(x), iz = (int) Math.round(z);
                    if (in.shore(ix, iz) > -4) continue;
                    double ground = in.ground(ix, iz);
                    if (ground > SEA - 1 || ground < SEA - DEEPEST) continue;
                    double sz = GradientNoise.unit(h, 4, 0);
                    // At least 4 blocks: smaller ones became diamonds or vanished on the 4-block grid of the terrain.
                    double r = sz < 0.05 ? 13 + 8 * GradientNoise.unit(h, 5, 0) : 4 + 7 * Math.pow(GradientNoise.unit(h, 5, 0), 1.8);
                    // The ice flowed off the land: the flow direction is offshore, turned a little.
                    double a = Math.atan2(-nz, -nx) + (GradientNoise.unit(h, 6, 0) - 0.5) * 0.9;
                    double stoss = 1.3 + 0.6 * GradientNoise.unit(h, 7, 0), lee = 0.8 + 0.3 * GradientNoise.unit(h, 8, 0);
                    // Height: larger islets stand higher; a fifth are awash rocks under the surface.
                    double top = GradientNoise.unit(h, 9, 0) < 0.2 ? SEA - 0.6 - 1.8 * GradientNoise.unit(h, 10, 0)
                            : SEA + 0.6 + Math.min(8, r * (0.25 + 0.25 * GradientNoise.unit(h, 10, 0)));
                    islets.add(new Islet(x, z, r, stoss, lee, Math.cos(a), Math.sin(a), top, h));
                }
            if (islets.size() < 12) continue;
            return new Site(islets);
        }
        return null;
    }

    /** Normalized distance of (x, z) from an islet's outline (1 at the waterline outline): an ellipse longer along the ice
     * flow, the stoss side (against the flow) longer and gentler, the lee side short and steep. */
    static double norm(Islet i, double x, double z) {
        double dx = x - i.x, dz = z - i.z;
        double a = dx * i.fx + dz * i.fz, b = -dx * i.fz + dz * i.fx;
        double la = (a < 0 ? i.stoss : i.lee) * i.r;
        return Math.sqrt((a / la) * (a / la) + (b / i.r) * (b / i.r));
    }
    /** The surface of one islet at (x, z) (NEGATIVE_INFINITY far off): a whaleback over the waterline, its flank under
     * water falling FLANK blocks per block. */
    double surface(Islet i, double x, double z) {
        double e = norm(i, x, z);
        double rim = SEA - 1.5;
        if (e <= 1) {
            double s = rim + (i.top - rim) * (1 - e * e) + 0.45 * rough.value(x / 5.0, z / 5.0) * (1 - e);
            return s;
        }
        return rim - (e - 1) * i.r * FLANK;
    }

    /** The ground h at (x, z) with the islets of the archipelagos around raised in (never lower than h). */
    public double apply(int x, int z, double h, Fjords.Inputs in) {
        if (h >= SEA + 9) return h;
        int ci = Math.floorDiv(x, CELL), cj = Math.floorDiv(z, CELL);
        double out = h;
        for (int a = ci - 1; a <= ci + 1; a++) for (int b = cj - 1; b <= cj + 1; b++) {
            Site s = site(a, b, in);
            if (s == null) continue;
            for (Islet i : s.at(x + 0.5, z + 0.5)) out = Math.max(out, surface(i, x + 0.5, z + 0.5));
        }
        return out;
    }
    /** Islets whose reach meets the block box (the dressing of a chunk). */
    public List<Islet> near(int x0, int z0, int x1, int z1, Fjords.Inputs in) {
        List<Islet> out = new ArrayList<>();
        for (int ci = Math.floorDiv(x0, CELL) - 1; ci <= Math.floorDiv(x1, CELL) + 1; ci++)
            for (int cj = Math.floorDiv(z0, CELL) - 1; cj <= Math.floorDiv(z1, CELL) + 1; cj++) {
                Site s = site(ci, cj, in);
                if (s == null || x1 < s.minX || x0 > s.maxX || z1 < s.minZ || z0 > s.maxZ) continue;
                for (Islet i : s.islets) {
                    double e = i.reach();
                    if (i.x + e >= x0 && i.x - e <= x1 && i.z + e >= z0 && i.z - e <= z1) out.add(i);
                }
            }
        return out;
    }
    /** The surface of an islet at a point (its flank below the waterline beyond the outline). */
    public double surfaceOf(Islet i, double x, double z) { return surface(i, x, z); }
    /** Normalized distance of a point from an islet's waterline outline (1 there). */
    public static double normOf(Islet i, double x, double z) { return norm(i, x, z); }
    /** The islet whose land (over the sea) holds (x, z), or null (biomes and materials). */
    public Islet islet(int x, int z, Fjords.Inputs in, double margin) {
        int ci = Math.floorDiv(x, CELL), cj = Math.floorDiv(z, CELL);
        for (int a = ci - 1; a <= ci + 1; a++) for (int b = cj - 1; b <= cj + 1; b++) {
            Site s = site(a, b, in);
            if (s == null) continue;
            for (Islet i : s.at(x + 0.5, z + 0.5)) if (i.top > SEA && norm(i, x + 0.5, z + 0.5) <= margin) return i;
        }
        return null;
    }
}
