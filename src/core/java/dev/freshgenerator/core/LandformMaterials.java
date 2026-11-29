package dev.freshgenerator.core;

import java.util.List;

/** Ground cover of the rare landforms ({@link Landforms}): volcanic rock on the upper cones, lava flows radiating down
 * the flanks (fresh, dark and glowing on active volcanoes, with a burnt strip of ash beside them), scoria cones, ash,
 * basalt and glowing vents on seamounts, the breccia, melt and ejecta of fresh impact craters, and talus on the floor of
 * rifts. Lower volcano slopes and old crater floors keep the biome's own soil (forests climb the lower flanks; old crater
 * floors are sediment). */
public final class LandformMaterials {
    private LandformMaterials() { }
    public enum Cover { NATIVE, BASALT, SMOOTH_BASALT, BLACKSTONE, TUFF, ANDESITE, GRAVEL, COARSE_DIRT, MAGMA, OBSIDIAN, STONE, OXIDIZED }

    /** Cover at (x, y, z); top = the floor block (else the few blocks under it); wet = under water (only seamounts and
     * the drowned flanks of volcanic islands take a cover there). */
    public static Cover pick(List<Object> sites, int x, int y, int z, boolean top, boolean wet, long seed, GradientNoise patch) {
        Cover best = Cover.NATIVE;
        for (Object o : sites) {
            Cover c;
            if (o instanceof Landforms.Volcano v) c = wet && !v.ocean ? Cover.NATIVE : wet ? submarine(v, x, z, top, seed, patch) : volcano(v, x, y, z, top, seed, patch);
            else if (wet) c = Cover.NATIVE;
            else if (o instanceof Landforms.Crater k) c = crater(k, x, z, top, seed, patch);
            else if (o instanceof Landforms.Rift r) c = rift(r, x, y, z, top, seed, patch);
            else c = Cover.NATIVE;
            if (c != Cover.NATIVE) best = c;
        }
        return best;
    }

    /** Width of the burnt strip beside a fresh flow: this multiple of its half-width, at most BURN_MAX blocks. */
    static final double BURN = 1.8, BURN_MAX = 20;
    /** Whether (x, z) lies in the burnt strip beside a fresh flow (q and the flow's {share, half-width, distance}). */
    static boolean burnt(double q, double[] f) {
        return q >= 1 && f[2] - f[1] < Math.min(BURN * f[1], BURN_MAX);
    }

    /** Coherent fields of the cover (user request 29.11: a die rolled for every block read as static, the cone as pasted
     * in): zones tens of blocks across, patches, clumps of a few blocks, and streaks running down the slope from the
     * summit (ash and scoria washed down, the deposits of rills), all in -0.7..0.7. */
    private record Fields(double big, double mid, double fine, double streak) {
        static Fields at(GradientNoise patch, int x, int z, double theta, double r) {
            return new Fields(patch.value(x / 46.0 + 13.1, z / 46.0 - 7.7), patch.value(x / 13.0 - 3.3, z / 13.0 + 21.9),
                    patch.value(x / 3.6 + 41.0, z / 3.6 - 17.0), patch.value(Math.cos(theta) * 24 + r / 95.0, Math.sin(theta) * 24 - r / 95.0));
        }
    }
    /** Vegetation share at radial share u of a cone (0 bare .. 1 the biome's own ground): it climbs from the foot, highest
     * on an extinct cone, up the valleys first and in tongues and islands (the soil and water gather in the valleys). */
    private static double vegetation(Landforms.Volcano v, double u, double valley, Fields f, double activeFoot, double dormantFoot, double extinctFoot) {
        double e0 = v.stage == Landforms.Stage.ACTIVE ? activeFoot : v.stage == Landforms.Stage.DORMANT ? dormantFoot : extinctFoot;
        return Landforms.smooth(e0, e0 + 0.26, u + 0.12 * valley + 0.13 * f.big + 0.06 * f.mid);
    }

    static Cover volcano(Landforms.Volcano v, int x, int y, int z, boolean top, long seed, GradientNoise patch) {
        double dx = x - v.x, dz = z - v.z, r = Math.hypot(dx, dz), theta = Math.atan2(dz, dx);
        Fields f = Fields.at(patch, x, z, theta, r);
        // Texture values 0..1 for the flows and the craters (clumps, not single blocks).
        double h = Landforms.clamp(0.5 + 0.75 * f.fine + 0.25 * f.mid, 0, 1), p = f.mid;
        switch (v.kind) {
            case STRATO: {
                double u = r / v.radius;
                // The dark ground of the summit reaches a lobed, ragged line past the crater rim (a circle read as drawn).
                if (r < v.craterR * v.craterOutline(theta) * (1.07 + 0.16 * (f.big + 0.5) + 0.05 * f.fine)) return summitCrater(v, r, top, f, h);
                Cover flow = flow(v, x, z, u, top, h, p, 0.82);
                if (flow != Cover.NATIVE) return flow;
                if (r < v.craterR * (1.1 + v.ashReach(theta, r))) return ash(top, f);
                double valley = v.valley(theta, r) * Landforms.smooth(0.05, 0.3, u);
                if (vegetation(v, u, valley, f, 0.42, 0.30, 0.13) > 0.5 + 0.2 * f.fine) return Cover.NATIVE;
                if (!top) return u < 0.3 ? Cover.TUFF : Cover.ANDESITE;
                // The upper cone: dark scoria and lava rock round the summit (oxidized and altered near the crater of a
                // quiet one), then ash with lava ribs, debris in the valleys.
                if (u < 0.17 + 0.05 * f.big) {
                    if (v.active()) return f.fine > 0.18 ? Cover.BLACKSTONE : f.mid > 0 ? Cover.BASALT : f.fine < -0.3 ? Cover.SMOOTH_BASALT : Cover.TUFF;
                    return f.mid > 0.22 && f.fine > -0.1 ? Cover.OXIDIZED : f.fine > 0.1 ? Cover.TUFF : f.big > 0 ? Cover.ANDESITE : Cover.BLACKSTONE;
                }
                if (valley > 0.55) return f.fine > 0.05 ? Cover.GRAVEL : Cover.COARSE_DIRT;
                double rock = 0.55 * f.mid + 0.4 * f.streak + 0.3 * (0.45 - u);
                if (rock > 0.28) return f.fine > -0.12 ? Cover.ANDESITE : Cover.STONE;
                if (f.streak > 0.12) return f.fine > -0.2 ? Cover.GRAVEL : Cover.TUFF;
                return f.fine > 0.15 ? Cover.TUFF : f.big > 0.1 ? Cover.GRAVEL : f.fine < -0.35 ? Cover.COARSE_DIRT : Cover.TUFF;
            }
            case SHIELD: {
                double u = r / v.radius;
                if (r < v.craterR * v.craterOutline(theta) * (1.04 + 0.12 * (f.big + 0.5) + 0.05 * f.fine)) return summitCrater(v, r, top, f, h);
                Cover flow = flow(v, x, z, u, top, h, p, 0.9);
                if (flow != Cover.NATIVE) return flow;
                if (r < v.craterR * (1.1 + v.ashReach(theta, r))) return ash(top, f);
                double valley = v.valley(theta, r) * Landforms.smooth(0.1, 0.4, u);
                if (vegetation(v, u, valley, f, 0.55, 0.42, 0.22) > 0.5 + 0.2 * f.fine) return Cover.NATIVE;
                if (!top) return Cover.BASALT;
                // Sheets of pahoehoe (smooth basalt), younger flows streaking down (basalt, blackstone), ash in patches.
                if (f.streak > 0.18) return f.fine > 0 ? Cover.BASALT : Cover.BLACKSTONE;
                return f.mid > 0.25 ? Cover.TUFF : f.fine > -0.3 ? Cover.SMOOTH_BASALT : Cover.BASALT;
            }
            case CALDERA: {
                double uc = v.craterR * v.calderaOutline(theta);
                if (r < uc) {
                    // The inner wall (0 at its foot, 1 at the crest): cliffs of layered ignimbrite and lava (beds a few
                    // blocks thick, wavy) on its steep middle, scree below them, soil and scrub on the gentle foot and on
                    // the crest - more of both on an extinct ring (an even band of bare rock read as a drawn ring). The
                    // floor keeps its sediment (or lake bed).
                    double ww = v.calderaWall(theta), wall = (r / uc - (1 - ww)) / ww;
                    if (wall < 0) return Cover.NATIVE;
                    double cliff = 0.30 + 0.12 * f.mid + 0.05 * f.fine + (v.stage == Landforms.Stage.EXTINCT ? -0.07 : 0.03);
                    if (Math.abs(wall - 0.55) > cliff) {
                        // Below the cliffs: talus fans of the rockfalls in patches; above them: the crest's soil.
                        if (wall < 0.55 && top && f.mid + 0.5 * f.big > (v.stage == Landforms.Stage.EXTINCT ? 0.25 : 0.05))
                            return f.fine > 0.1 ? Cover.GRAVEL : Cover.ANDESITE;
                        return Cover.NATIVE;
                    }
                    int bed = Math.floorMod((int) Math.floor((y + 4 * f.mid + 2 * f.big) / 4.0), 5);
                    if (top && f.fine > 0.35 && bed != 2) return Cover.GRAVEL;
                    return bed == 0 || bed == 3 ? Cover.ANDESITE : bed == 2 ? Cover.STONE : Cover.TUFF;
                }
                double u = (r - uc) / (v.radius - uc);
                double valley = v.valley(theta, r) * Landforms.smooth(0.05, 0.25, u);
                // A quiet caldera is forested up to its rim in places (Crater Lake): the bare rock keeps to outcrops at
                // the crest and to the valleys.
                if (vegetation(v, u, valley, f, 0.30, -0.02, -0.10) > 0.5 + 0.2 * f.fine) return Cover.NATIVE;
                if (!top) return Cover.ANDESITE;
                if (valley > 0.55) return f.fine > 0 ? Cover.GRAVEL : Cover.COARSE_DIRT;
                return f.mid > 0.2 ? Cover.ANDESITE : f.fine > 0.2 ? Cover.GRAVEL : Cover.TUFF;
            }
            default: {
                for (int c = 0; c < v.coneX.length; c++) {
                    double ex = x - v.coneX[c], ez = z - v.coneZ[c], rc = Math.hypot(ex, ez);
                    if (rc >= v.coneR[c] * 0.95) continue;
                    double u = rc / v.coneR[c];
                    // Bare scoria to the foot of a fresh cone; grass and scrub climb an old one from below.
                    double e0 = v.stage == Landforms.Stage.ACTIVE ? 0.9 : v.stage == Landforms.Stage.DORMANT ? 0.62 : 0.32;
                    if (Landforms.smooth(e0, e0 + 0.3, u + 0.15 * f.big + 0.08 * f.mid) > 0.5 + 0.2 * f.fine) continue;
                    if (u < 0.22) {
                        if (top && v.active() && f.fine > 0.35) return Cover.MAGMA;
                        return f.mid > 0.1 ? Cover.OXIDIZED : Cover.BLACKSTONE;
                    }
                    if (!top) return Cover.BLACKSTONE;
                    // Black scoria with spatter of basalt and ash; red-brown where it oxidized round the vent, fading in
                    // patches and a few washes down the flank of this cone. (Streaks read round the centre of the field
                    // ran as parallel brown bands across all its cones.)
                    double wash = patch.value(Math.cos(Math.atan2(ez, ex)) * 9.0 + rc / 30.0 + 7.7 * c, Math.sin(Math.atan2(ez, ex)) * 9.0 - rc / 30.0 - 3.1 * c);
                    double ox = 0.7 * (0.4 - u) + 0.35 * f.mid + 0.12 * wash + 0.1 * f.big;
                    if (ox > 0.18) return Cover.OXIDIZED;
                    return f.fine > 0.32 ? Cover.BASALT : f.big > 0.3 && f.fine > -0.1 ? Cover.TUFF : Cover.BLACKSTONE;
                }
                return Cover.NATIVE;
            }
        }
    }

    /** Fresh tephra downwind of an active crater: dark ash and lapilli, scoria in clumps (Landforms.Volcano.ashReach). */
    private static Cover ash(boolean top, Fields f) {
        if (!top) return Cover.TUFF;
        return f.fine > 0.28 ? Cover.TUFF : f.mid > 0.22 ? Cover.GRAVEL : f.fine < -0.3 ? Cover.SMOOTH_BASALT : Cover.BLACKSTONE;
    }

    /** The summit crater of a cone: lava rock and glowing ground in an active one, ash and altered rock in a dormant one,
     * a floor of sediment (the biome's ground) under walls of tuff in an extinct one. */
    private static Cover summitCrater(Landforms.Volcano v, double r, boolean top, Fields f, double h) {
        if (v.active()) {
            if (!top) return Cover.BLACKSTONE;
            return f.fine > 0.32 ? Cover.MAGMA : f.mid > 0.05 ? Cover.BLACKSTONE : f.fine < -0.25 ? Cover.SMOOTH_BASALT : Cover.BASALT;
        }
        if (v.stage == Landforms.Stage.EXTINCT && r < v.craterR * 0.7) return Cover.NATIVE;
        if (!top) return Cover.TUFF;
        return f.mid > 0.25 ? Cover.OXIDIZED : f.fine > 0.1 ? Cover.TUFF : f.big > 0 ? Cover.GRAVEL : Cover.BLACKSTONE;
    }

    /** The traced lava flows (Landforms.Flow): old flows of basalt and blackstone on the cone, overgrown beyond its
     * foot (their relief stays); fresh black flows with glowing magma - most near the vent, cooled toward the snout -
     * and a burnt strip of ash and cinders beside them. Nothing beyond the shore of a volcanic island. h is a texture
     * value 0..1 (clumped), p a patch value. The last argument is unused (the flows have their own extent). */
    static Cover flow(Landforms.Volcano v, int x, int z, double u, boolean top, double h, double p, double reach) {
        if (u > v.shore() + 0.04) return Cover.NATIVE;
        // The parasitic cone over a flank vent: black scoria, red-brown where it oxidized round its crater, glowing in the
        // crater of a live one; an extinct volcano's old cones are grassed over but for their oxidized tops.
        double[] vent = v.vent(x, z);
        if (vent != null) {
            boolean live = vent[1] > 0;
            if (v.stage == Landforms.Stage.EXTINCT && vent[0] + 0.3 * p > 0.35) return Cover.NATIVE;
            if (v.stage == Landforms.Stage.DORMANT && vent[0] + 0.3 * p > 0.62) return Cover.NATIVE;
            if (!top) return Cover.BLACKSTONE;
            if (live && vent[0] < 0.22 && h > 0.62) return Cover.MAGMA;
            double ox = 0.8 * (0.45 - vent[0]) + 0.5 * p + 0.2 * (h - 0.5);
            return ox > 0.12 ? Cover.OXIDIZED : h > 0.62 ? Cover.BASALT : Cover.BLACKSTONE;
        }
        double[] f = new double[5];
        double q = v.flowQ(x, z, f);
        // A ragged margin: lobes and clinker a block or two past the edge, bites just inside (a crisp ribbon read as a road).
        if (q < 1 + 0.22 * (h - 0.5)) {
            // An old flow: lichen-dark rock; the cone's own ground (ash up high, soil and grass lower down) takes it in
            // patches, the more the older it is and the lower it lies; on an extinct cone and below the foot the soil has
            // covered it.
            if (f[3] <= 0) {
                if (f[4] * (0.55 + 0.5 * u) + 0.45 * p > 0.62) return Cover.NATIVE;
                return u > (v.stage == Landforms.Stage.EXTINCT ? 0.45 : 1.0) ? Cover.NATIVE : h < 0.6 ? Cover.BASALT : Cover.BLACKSTONE;
            }
            if (!top) return h < 0.7 ? Cover.BLACKSTONE : Cover.BASALT;
            // The glow of a live flow: in its channel near the vent, where the lava still runs under a broken crust, and
            // here and there at its advancing front; the rest is black clinker (a dotted ribbon of magma down its whole
            // length read as painted).
            double across = f[2] / Math.max(1, f[1]);
            double magma = f[0] < 0.5 ? 0.26 * (1 - f[0] / 0.5) * (1 - Landforms.smooth(0.2, 0.45, across)) : f[0] > 0.9 ? 0.07 : 0;
            return h < magma ? Cover.MAGMA : h < magma + 0.46 ? Cover.BLACKSTONE : h < magma + 0.69 ? Cover.BASALT : Cover.SMOOTH_BASALT;
        }
        double[] g = new double[4];
        double fq = v.active() && top ? v.flowQ(x, z, g, true) : Double.POSITIVE_INFINITY;
        if (burnt(fq, g)) {
            // Burnt strip beside a live flow: ash and cinders thinning out away from it.
            double keep = (g[2] - g[1]) / Math.min(BURN * g[1], BURN_MAX);
            if (h > keep * 0.9) return p > 0.2 ? Cover.GRAVEL : h < 0.5 ? Cover.COARSE_DIRT : Cover.TUFF;
        }
        return Cover.NATIVE;
    }

    /** Seamounts and the drowned flanks of volcanic islands: basalt pillows, tuff and cinders; glowing vents (magma,
     * bubble columns) in the crater of an active one. */
    static Cover submarine(Landforms.Volcano v, int x, int z, boolean top, long seed, GradientNoise patch) {
        double r = Math.hypot(x - v.x, z - v.z), theta = Math.atan2(z - v.z, x - v.x);
        Fields f = Fields.at(patch, x, z, theta, r);
        if (v.kind == Landforms.Kind.CINDER) {
            for (int c = 0; c < v.coneX.length; c++) {
                double rc = Math.hypot(x - v.coneX[c], z - v.coneZ[c]);
                if (rc >= v.coneR[c] * 0.85) continue;
                if (rc < v.coneR[c] * 0.2) return top && f.fine > 0.38 && v.active() ? Cover.MAGMA : Cover.BLACKSTONE;
                return f.mid > 0 ? Cover.BLACKSTONE : Cover.BASALT;
            }
            return Cover.NATIVE;
        }
        double u = r / Math.max(1, v.radius);
        if (r < v.craterR * 1.1) return top ? (v.active() && f.fine > 0.3 ? Cover.MAGMA : f.mid > 0 ? Cover.BLACKSTONE : Cover.BASALT) : Cover.BASALT;
        if (u > 0.75 + 0.1 * f.big) return Cover.NATIVE;
        if (!top) return Cover.BASALT;
        return f.streak > 0.2 ? Cover.GRAVEL : f.mid > 0.15 ? Cover.BASALT : f.fine > 0.2 ? Cover.TUFF : f.fine < -0.35 ? Cover.BLACKSTONE : Cover.SMOOTH_BASALT;
    }

    static Cover crater(Landforms.Crater k, int x, int z, boolean top, long seed, GradientNoise patch) {
        double r = Math.hypot(x - k.x, z - k.z), theta = Math.atan2(z - k.z, x - k.x), u = r / (k.radius * k.outline(theta));
        Fields f = Fields.at(patch, x, z, theta, r);
        if (k.age == Landforms.Age.ANCIENT) return Cover.NATIVE;
        if (k.age == Landforms.Age.OLD) {
            // Exposed rock on the walls in outcrops; the infilled floor and the worn rim keep their soil.
            if (u > 0.62 && u < 1.08 && f.mid + 0.3 * f.big > -0.05) return top ? (f.fine > 0 ? Cover.STONE : Cover.GRAVEL) : Cover.STONE;
            return Cover.NATIVE;
        }
        if (u < 1.0) {
            if (!top) return f.mid > 0 ? Cover.TUFF : Cover.STONE;
            // Impact melt glass in clusters near the centre, breccia (tuff, gravel, smooth basalt) over the floor and walls.
            if (u < 0.35 && f.fine > 0.42 && f.mid > -0.1) return Cover.OBSIDIAN;
            return f.mid > 0.2 ? Cover.GRAVEL : f.fine > 0.2 ? Cover.TUFF : f.big > 0.15 ? Cover.SMOOTH_BASALT : f.fine < -0.3 ? Cover.STONE : Cover.ANDESITE;
        }
        // The rim and the ejecta: broken rock and churned soil, in rays reaching out downrange.
        double ray = patch.value(Math.cos(theta) * 30 + 5.5, Math.sin(theta) * 30 - 2.5) + 0.25 * (k.ejecta(theta) - 1);
        if (u < 1.3 && top) return f.mid > 0.05 ? (f.fine > 0 ? Cover.COARSE_DIRT : Cover.GRAVEL) : f.fine > 0.25 ? Cover.STONE : Cover.COARSE_DIRT;
        if (u < 2.6 && top && ray > 0.15 + 0.3 * Landforms.smooth(1.3, 2.6, u)) return f.fine > 0 ? Cover.GRAVEL : Cover.COARSE_DIRT;
        // Scorched ground of the blast zone: bare coarse soil thinning out to three radii, in patches.
        if (u < 3.0 && top && f.mid + 0.4 * f.big > 0.45 * Landforms.smooth(1.1, 3.0, u) + 0.05) return Cover.COARSE_DIRT;
        return Cover.NATIVE;
    }

    /** The floor of a rift: talus of fallen blocks (gravel, stone, andesite, coarse soil) in patches and fans; the benches
     * and the upper scree keep bare rock and the soil of their ground. Its walls take the cliff rock of the native rules. */
    static Cover rift(Landforms.Rift rf, int x, int y, int z, boolean top, long seed, GradientNoise patch) {
        double[] n = new double[3];
        if (!rf.nearest(x, z, n) || n[0] > rf.half(n[1], n[2])) return Cover.NATIVE;
        double mid = patch.value(x / 9.0 + 3.1, z / 9.0 - 8.2), fine = patch.value(x / 3.2 - 6.6, z / 3.2 + 2.9);
        double floor = Math.max(Landforms.RIFT_FLOOR_MIN, rf.floorAt(n[1]) + rf.relief(n[1]));
        // High on the wall (a bench, the top of a slide): rock and the native ground of the bench.
        if (y > floor + 14) return !top ? Cover.STONE : mid > 0.15 ? Cover.NATIVE : fine > 0 ? Cover.STONE : Cover.ANDESITE;
        if (!top) return mid > -0.2 ? Cover.STONE : Cover.ANDESITE;
        return mid > 0.22 ? Cover.GRAVEL : fine > 0.25 ? Cover.STONE : fine < -0.25 ? Cover.ANDESITE : mid < -0.3 ? Cover.COARSE_DIRT : fine > 0 ? Cover.TUFF : Cover.GRAVEL;
    }

    /** Share of trees left standing at (x, z): fresh impact craters burn and fell the forest (0 inside the crater and
     * on the rim, rising through the blast zone to 1 at three radii); active volcanoes burn the upper cone and a strip
     * along each fresh flow. */
    public static double blastSurvival(List<Object> sites, int x, int z) {
        double s = 1;
        for (Object o : sites) {
            if (o instanceof Landforms.Crater k && k.age == Landforms.Age.FRESH) {
                double u = Math.hypot(x - k.x, z - k.z) / k.radius;
                s = Math.min(s, Landforms.smooth(1.15, 3.0, u));
            } else if (o instanceof Landforms.Volcano v && v.active() && !v.ocean) s = Math.min(s, volcanicSurvival(v, x, z));
        }
        return s;
    }
    /** Share of trees left standing round an active volcano (1 = untouched). */
    public static double volcanicSurvival(Landforms.Volcano v, int x, int z) {
        double r = Math.hypot(x - v.x, z - v.z);
        if (v.kind == Landforms.Kind.CINDER) {
            double s = 1;
            for (int c = 0; c < v.coneX.length; c++) {
                double u = Math.hypot(x - v.coneX[c], z - v.coneZ[c]) / v.coneR[c];
                s = Math.min(s, Landforms.smooth(0.7, 1.4, u));
            }
            return s;
        }
        double u = r / Math.max(1, v.radius);
        double cone = Landforms.smooth(0.30, 0.42, u);
        // No trees on any of its lava or on the scoria of its vent cones; a burnt strip beside the live flows only.
        if (v.flowQ(x, z, null) < 1 || v.vent(x, z) != null) return 0;
        double[] f = new double[4];
        double q = v.flowQ(x, z, f, true);
        if (!burnt(q, f)) return cone;
        double edge = Math.min(BURN * f[1], BURN_MAX);
        return Math.min(cone, Landforms.smooth(0.15 * edge, edge, f[2] - f[1]));
    }
    /** Hot ground where no snow lies: the summit crater of an active volcano, its live lava flows (dark streaks down a
     * snowy cone, as on Klyuchevskaya or Villarrica) and the crater of a live vent cone. Its older flows take the snow. */
    public static boolean hot(List<Object> sites, int x, int z) {
        for (Object o : sites) {
            if (!(o instanceof Landforms.Volcano v) || !v.active()) continue;
            if (v.kind == Landforms.Kind.CINDER) {
                for (int c = 0; c < v.coneX.length; c++) if (Math.hypot(x - v.coneX[c], z - v.coneZ[c]) < v.coneR[c] * 0.25) return true;
                continue;
            }
            double r = Math.hypot(x - v.x, z - v.z);
            if (r < v.craterR * (1.15 + v.ashReach(Math.atan2(z - v.z, x - v.x), r))) return true;
            double u = r / Math.max(1, v.radius);
            if (u > v.shore() + 0.04) continue;
            if (v.flowQ(x, z, null, true) < 1) return true;
            double[] vent = v.vent(x, z);
            if (vent != null && vent[1] > 0 && vent[0] < 0.3) return true;
        }
        return false;
    }

    /** Whether no surface structure (village, outpost, temple, camp) may stand at (x, z): the upper cone of a
     * stratovolcano, the summit of a shield, the steep rim of a caldera, cinder cones, the cone, flows and burnt
     * ground of an active volcano, a fresh impact crater with its rim and ejecta, the walls of an old one, a rift and its
     * brink. A village stood on the ash cone of an active volcano 250 blocks from its lava lake (seed 31337 X-2708
     * Z-7814). */
    public static boolean noBuild(List<Object> sites, int x, int z) {
        double[] n = new double[3];
        for (Object o : sites) {
            if (o instanceof Landforms.Volcano v) {
                double r = Math.hypot(x - v.x, z - v.z);
                switch (v.kind) {
                    case STRATO -> { if (r < v.radius * (v.active() ? 0.62 : 0.48)) return true; }
                    case SHIELD -> { if (r < Math.max(v.craterR * 1.4, v.radius * (v.active() ? 0.45 : 0.2))) return true; }
                    case CALDERA -> {
                        double theta = Math.atan2(z - v.z, x - v.x), uc = v.craterR * v.calderaOutline(theta);
                        if (r > uc * (0.96 - v.calderaWall(theta)) && r < uc + 0.3 * (v.radius - uc)) return true;
                    }
                    default -> { for (int c = 0; c < v.coneX.length; c++) if (Math.hypot(x - v.coneX[c], z - v.coneZ[c]) < v.coneR[c]) return true; }
                }
                if (v.active() && !v.ocean && volcanicSurvival(v, x, z) < 1) return true;
            } else if (o instanceof Landforms.Crater k) {
                double u = Math.hypot(x - k.x, z - k.z) / k.radius;
                if (k.age == Landforms.Age.FRESH ? u < 1.5 : k.age == Landforms.Age.OLD && u > 0.6 && u < 1.15) return true;
            } else if (o instanceof Landforms.Rift rf) {
                if (rf.nearest(x, z, n) && n[0] < rf.half(n[1], n[2]) + 14) return true;
            }
        }
        return false;
    }

    /** Share of the lost trees at (x, z) that remain as charred trunks: none on the cone of an active volcano (bare ash
     * and rock above its tree line - a dense stand of snags covered the whole upper cone, seed -582934 X9484 Z3253) and
     * none on its fresh lava, standing snags in the burnt belt below the cone and beside the flows, felled trunks in the
     * blast zone of a fresh crater. */
    public static double remains(List<Object> sites, int x, int z) {
        for (Object o : sites) {
            if (!(o instanceof Landforms.Volcano v) || !v.active() || v.ocean || volcanicSurvival(v, x, z) >= 1) continue;
            if (v.kind == Landforms.Kind.CINDER) {
                double u = Double.POSITIVE_INFINITY;
                for (int c = 0; c < v.coneX.length; c++) u = Math.min(u, Math.hypot(x - v.coneX[c], z - v.coneZ[c]) / v.coneR[c]);
                return 0.4 * Landforms.smooth(0.85, 1.0, u);
            }
            double u = Math.hypot(x - v.x, z - v.z) / Math.max(1, v.radius);
            if (v.flowQ(x, z, null) < 1.1) return 0;
            return 0.45 * Landforms.smooth(0.27, 0.36, u);
        }
        return 0.4;
    }

    /** Whether the native eroded-badlands pillar is left out at (x, z): in and beside a rift, in the bowl of an impact
     * crater (not an ancient one: it is only a low ring), in a summit crater and in a caldera. The pillars rise to an
     * absolute height and are filled down to the ground: in a deep bowl they stood as fins from its floor. */
    public static boolean noPillar(List<Object> sites, int x, int z) {
        if (Landforms.nearRift(sites, x, z, 3)) return true;
        for (Object o : sites) {
            if (o instanceof Landforms.Crater k) {
                if (k.age != Landforms.Age.ANCIENT && Math.hypot(x - k.x, z - k.z) < k.radius * 1.15) return true;
            } else if (o instanceof Landforms.Volcano v && v.kind != Landforms.Kind.CINDER) {
                double k = v.kind == Landforms.Kind.CALDERA ? v.calderaOutline(Math.atan2(z - v.z, x - v.x)) : 1;
                if (Math.hypot(x - v.x, z - v.z) < v.craterR * 1.1 * k) return true;
            }
        }
        return false;
    }

    /** Whether the trees at (x, z) were burnt by an active volcano (standing charred trunks rather than a felled blast). */
    public static boolean volcanicBurn(List<Object> sites, int x, int z) {
        for (Object o : sites) if (o instanceof Landforms.Volcano v && v.active() && !v.ocean && volcanicSurvival(v, x, z) < 1) return true;
        return false;
    }

    static double hash(long seed, int x, int z) { return GradientNoise.unit(seed, x, z); }
}
