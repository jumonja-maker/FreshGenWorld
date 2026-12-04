package dev.freshgenerator.core;

/** Kimberlite pipes: the only diamonds of the current world (user request 30.11, docs/underworld-ocean-1.0.md).
 * Diamonds form in the mantle and reach the crust only in the narrow volcanic pipes of kimberlite - a carrot-shaped
 * body: a root a few blocks across from the bottom of the world, flaring upward into a diatreme of volcanic breccia
 * (tuff with fragments of the deep rock), as the pipes of Yakutia and South Africa. A pipe stands in some cells of a
 * lattice; its axis leans a little, its outline is lobed. Pure functions of the seed. */
public final class Kimberlite {
    /** Lattice cell of the pipes (blocks) and the chance that a cell holds one: about one pipe per 125 blocks (one per
     * 173 gave 1.1 diamonds a chunk, a twentieth of the old world, and no pipe opened by a cave on four seeds: audit
     * 30.11). */
    public static final int CELL = 100;
    public static final double CHANCE = 0.62;
    /** Bottom of every pipe (one block above the world floor of the current world). */
    public static final int BOTTOM = -111;
    /** Height of the root-to-diatreme transition and the range of the pipe tops (absolute Y). */
    public static final double ROOT_TOP = -88, TOP_LOW = -46, TOP_HIGH = -22;
    /** Share of diamond in the root and at the top of the diatreme (before the cluster factor, mean 1). About 150
     * diamonds per pipe, one pipe per ~125 blocks: a rich find, but a rare one (the native world strews ~25 diamond
     * blocks over every chunk below Y16); the crown, where the caves of the middle levels cut a pipe, shows a few. */
    public static final double GRADE_ROOT = 0.07, GRADE_TOP = 0.03;
    /** Largest radius any pipe reaches (bounds the search). */
    public static final double MAX_RADIUS = 8.5;
    private final long seed;
    private final Craton craton;

    /** Pipes of a world; craton (nullable) makes them likelier in the ancient massifs, where real kimberlites stand. */
    public Kimberlite(long seed, Craton craton) { this.seed = seed ^ 0x6B1A7E5C0D3F2A91L; this.craton = craton; }

    /** One pipe. */
    public record Pipe(double x, double z, double top, double root, double rootR, double topR, double tiltX, double tiltZ,
                       double phase, double lobes, long id) {
        /** Axis position at height y. */
        public double axisX(double y) { return x + tiltX * (y - BOTTOM); }
        public double axisZ(double y) { return z + tiltZ * (y - BOTTOM); }
        /** Radius of the pipe body at height y and direction theta, 0 outside its height span. */
        public double radius(double y, double theta) {
            if (y < BOTTOM || y > top) return 0;
            double r;
            if (y <= root) r = rootR;
            else {
                double t = (y - root) / Math.max(1, top - root);
                r = rootR + (topR - rootR) * Math.pow(t, 1.35);
            }
            // The last blocks under the top close the pipe (a rounded crown, not a flat cut).
            double crown = Math.min(1, (top - y + 0.5) / 3.0);
            r *= 0.55 + 0.45 * Math.sqrt(Math.max(0, crown));
            return r * (1 + 0.14 * Math.sin(3 * theta + phase) + lobes * Math.sin(5 * theta - 2 * phase));
        }
        /** Whether (x, y, z) lies inside the pipe body. */
        public boolean inside(double px, double py, double pz) {
            double dx = px - axisX(py), dz = pz - axisZ(py);
            double d = Math.hypot(dx, dz);
            if (d > MAX_RADIUS + 1) return false;
            return d <= radius(py, Math.atan2(dz, dx));
        }
    }

    /** The pipe of cell (i, j), or null. */
    public Pipe pipe(int i, int j) {
        long id = GradientNoise.mix(seed ^ GradientNoise.mix(i * 0x9E3779B97F4A7C15L + j * 0xC2B2AE3D27D4EB4FL));
        double x = (i + 0.18 + 0.64 * GradientNoise.unit(id, 2, 0)) * CELL;
        double z = (j + 0.18 + 0.64 * GradientNoise.unit(id, 3, 0)) * CELL;
        double chance = craton == null ? CHANCE : CHANCE * (0.45 + 0.9 * craton.weight(x, z)) / 0.72;
        if (GradientNoise.unit(id, 1, 0) >= chance) return null;
        double top = TOP_LOW + (TOP_HIGH - TOP_LOW) * GradientNoise.unit(id, 4, 0);
        double root = ROOT_TOP + 8 * (GradientNoise.unit(id, 5, 0) - 0.5);
        double rootR = 1.7 + 0.9 * GradientNoise.unit(id, 6, 0);
        double topR = 4.6 + 2.4 * GradientNoise.unit(id, 7, 0);
        double lean = 0.05 + 0.07 * GradientNoise.unit(id, 8, 0), dir = 2 * Math.PI * GradientNoise.unit(id, 9, 0);
        return new Pipe(x, z, top, root, rootR, topR, lean * Math.cos(dir), lean * Math.sin(dir),
                2 * Math.PI * GradientNoise.unit(id, 10, 0), 0.05 + 0.06 * GradientNoise.unit(id, 11, 0), id);
    }

    /** Pipes whose body can reach the block column box [x0, x1] x [z0, z1]. */
    public java.util.List<Pipe> near(int x0, int z0, int x1, int z1) {
        // The axis drifts at most 0.12 per block over the ~90 blocks of a pipe.
        double reach = MAX_RADIUS + 0.12 * (TOP_HIGH - BOTTOM) + 1;
        int i0 = Math.floorDiv((int) Math.floor(x0 - reach), CELL), i1 = Math.floorDiv((int) Math.ceil(x1 + reach), CELL);
        int j0 = Math.floorDiv((int) Math.floor(z0 - reach), CELL), j1 = Math.floorDiv((int) Math.ceil(z1 + reach), CELL);
        java.util.List<Pipe> out = new java.util.ArrayList<>(2);
        for (int j = j0; j <= j1; j++) for (int i = i0; i <= i1; i++) {
            Pipe p = pipe(i, j);
            if (p == null) continue;
            double lo = Math.min(p.axisX(BOTTOM), p.axisX(p.top())) - MAX_RADIUS, hi = Math.max(p.axisX(BOTTOM), p.axisX(p.top())) + MAX_RADIUS;
            double loz = Math.min(p.axisZ(BOTTOM), p.axisZ(p.top())) - MAX_RADIUS, hiz = Math.max(p.axisZ(BOTTOM), p.axisZ(p.top())) + MAX_RADIUS;
            if (hi < x0 || lo > x1 || hiz < z0 || loz > z1) continue;
            out.add(p);
        }
        return out;
    }

    /** Material of a pipe block: 0 tuff (kimberlite breccia), 1 deep rock fragment (left as it is), 2 diamond. Diamonds are
     * richest in the root and the lower diatreme and gather in small clusters. */
    public static int material(Pipe p, int x, int y, int z) {
        long h = GradientNoise.mix(p.id() ^ GradientNoise.mix(x * 0x632BE59BD9B4E019L + y * 0x8CB92BA72F3D8DD7L + z * 0x9E3779B97F4A7C15L));
        double u = (h >>> 11) * 0x1.0p-53;
        // Cluster field on 3-block cells: about a third of the cells are rich.
        long c = GradientNoise.mix(p.id() ^ GradientNoise.mix(Math.floorDiv(x, 3) * 0x5851F42D4C957F2DL + Math.floorDiv(y, 3) * 0x14057B7EF767814FL
                + Math.floorDiv(z, 3) * 0x2545F4914F6CDD1DL));
        double cluster = ((c >>> 11) * 0x1.0p-53) < 0.36 ? 2.4 : 0.25;
        double grade = y <= p.root() ? GRADE_ROOT : GRADE_ROOT - (GRADE_ROOT - GRADE_TOP) * Math.min(1, (y - p.root()) / Math.max(1, p.top() - p.root()));
        if (u < grade * cluster) return 2;
        double v = ((h * 0x9E3779B97F4A7C15L) >>> 11) * 0x1.0p-53;
        return v < 0.22 ? 1 : 0;
    }
}
