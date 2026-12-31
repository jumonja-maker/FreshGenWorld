package dev.freshgenerator.core;

import java.util.ArrayList;
import java.util.List;

/** Rare large landforms of the current world (user requests 26.11): volcanoes of several kinds, impact craters and
 * rifts, part of the terrain itself (the drainage network, climate and materials see them), a pure function of the seed.
 * <p><b>Volcanoes</b> gather in rare volcanic provinces (a slow noise, ~15% of the world); a few stand alone outside.
 * One candidate site per {@link #VOLCANO_CELL} cell, and a candidate gives way to a stronger neighbour closer than
 * {@link #SPACING} of their summed radii (arc volcanoes stand several base diameters apart, de Bremond d'Ars et al.
 * 1995). Kinds:
 * <ul>
 * <li>STRATO - a steep concave cone 100-200 blocks high, radius ~5.4 heights, summit crater, radial gullies (barrancos)
 * cut by rain into the loose flanks; the rare giant rises a little above the usual mountain summits;</li>
 * <li>SHIELD - a broad convex dome 35-80 blocks high and ~20 heights wide (basalt lava shields) with a pit crater;</li>
 * <li>CALDERA - a ring mountain round a collapsed summit 300-700 blocks across, its floor far below the rim (a lake
 * where the climate holds water);</li>
 * <li>CINDER - a field of 5-9 small scoria cones with craters.</li>
 * </ul>
 * On the sea floor (Y{@link #OCEAN_MIN}..58) the same cones rise as volcanic islands or stay below the waves as
 * seamounts. About {@link #P_ACTIVE} of the cones are active: a lava lake in the summit crater, fresh flows down the
 * flanks and a burnt forest round them ({@link LandformMaterials}).
 * <p>A cone rises from the ground of its site: the relief of the ground under it fades toward the summit (radial
 * drainage, no closed hollows on the flanks; audits 26.11 Opus N-2/KO-02: a lake 1.2 km long stood on a flank 150
 * blocks above the foot), and craters and calderas cut down from that same level (no seam at the rim; OpenAI 26.11:
 * 18 blocks between two columns of a caldera rim).
 * <p><b>Impact craters</b> (one candidate per {@link #CRATER_CELL} cell): simple bowls (depth ~0.2 of the diameter,
 * Melosh 1989), the largest with a flat floor (no central peak: that appears only above 2-6 km across), a raised rim
 * and an ejecta blanket thinning with the cube of the distance (McGetchin et al. 1973). The excavation is a bowl at a
 * fixed height below the pre-impact ground at the centre: on a slope it cuts the uphill side into a steep crescent scarp
 * that fades out by two radii, and opens downhill. Three ages: fresh (sharp), old (softened, partly filled) and ancient
 * (a low ring). Rare: about one per 140 km2 of land, one in twelve fresh; never within reach of a volcano.
 * <p><b>Rifts</b> (one candidate per {@link #RIFT_CELL} cell, likelier in mountains), of three kinds ({@link RiftKind}).
 * A gorge is a chasm along a bent line in en echelon segments, from a few hundred blocks long and some twenty deep to
 * three kilometres long and up to {@link #RIFT_DEPTH_MAX} deep. Its floor follows the low ground along its line, so a
 * gorge crossing a mountain splits it with walls far higher than its depth on the plain; it never goes below
 * Y{@link #RIFT_FLOOR_MIN} (far above the bedrock). Gorges are sinks for the drainage network: rivers and lake outlets
 * pour into them and end on their floor. A graben is a fault valley 200-600 blocks wide with stepped scarps, relief the
 * network crosses like any other; a fissure a crack a few blocks wide on a dry plateau or a lava field, cut after the
 * network where its field is dry. */
public final class Landforms {
    public static final int VOLCANO_CELL = 2048, CRATER_CELL = 2560, RIFT_CELL = 3072;
    /** Volcano probability per cell inside a province and outside one (audit 26.11: one per 45 km2 was far too common). */
    public static final double P_PROVINCE = 0.18, P_LONE = 0.02;
    // Audit 29.11 (6 random seeds, 268 km2 each): 0, 2, 4, 5, 8 and 13 volcanoes; inside a province (seed 314159265:
    // 11 on land, one cone every 4.5 km) the land read as pockmarked. 0.30 -> 0.18 per cell; lone volcanoes unchanged.
    /** A candidate gives way to a stronger neighbour closer than this share of their summed radii. */
    public static final double SPACING = 0.9;
    /** Share of the cones (not calderas) that are active. */
    public static final double P_ACTIVE = 0.3;
    /** Crater probability per cell; ages fresh / old / ancient. Young impact craters are few on Earth (Meteor Crater 50 000
     * years, Lonar, Kaali) and the old ones are worn nearly flat: a fifth fresh read as a bombarded world (audit 01.12: 26%
     * fresh) - now one in twelve fresh, half ancient, and the chance lowered (only down: user decision 29.11). */
    public static final double P_CRATER = 0.07, FRESH_SHARE = 0.08, OLD_SHARE = 0.40;
    /** Lowest ground at a land volcano, and at a crater (inland: 39% of the craters near the sea were flooded). */
    public static final double MIN_BASE = 62, CRATER_MIN_BASE = 70;
    /** Sea floor depth band of ocean volcanoes (no landform in the coastal shallows Y58-62). The deep ocean (29.11)
     * lowered the abyss to about Y-25 and the trenches below Y-55: every ocean floor stays inside the band (the same
     * candidates as on the old floor of Y26-58); summits are absolute (SEA + 15..105), so a cone on the deeper floor is
     * taller and wider, not lower. */
    public static final double OCEAN_MIN = -90, OCEAN_MAX = 58, SEA = 63;
    /** Largest radius of an ocean cone: a shield of 14-20 heights on the abyss would reach 4.5 km, beyond the neighbour
     * cells every query reads (VOLCANO_CELL + its 0.2 margin = 2457 blocks) - a seam at the cell edge. Taller cones
     * keep their summit and get steeper flanks instead. */
    public static final double OCEAN_R_MAX = 1900;
    /** Soft ceiling of a summit: above SOFT_TOP heights approach SOFT_TOP + SOFT_ROOM. */
    public static final double SOFT_TOP = 268, SOFT_ROOM = 32;
    /** Rift probability per cell on low ground and on mountains (centre ground Y90 -> Y160). */
    public static final double P_RIFT_LOW = 0.09, P_RIFT_HIGH = 0.26;
    public static final double RIFT_FLOOR_MIN = 8, RIFT_DEPTH_MAX = 170, RIFT_STEP = 16;
    /** Lowest original ground on the line of a rift (its centre and every sample it keeps): just above the sea. At Y67
     * the low coastal plains (Y64-66) cut every rift there into pieces of 300-800 blocks (seed 424242: three short
     * rifts in 24.6 km, now five up to 1701 blocks); the sea stays out by the land beside the line and the trim before it. */
    public static final double RIFT_LAND = SEA + 1;

    public enum Kind { STRATO, SHIELD, CALDERA, CINDER }
    public enum Age { FRESH, OLD, ANCIENT }
    /** Life stage of a volcano (user request 29.11: an extinct volcano stands lower than an active one). Active and
     * dormant cones are young and unvegetated or barely so; an extinct one has been worn down: lower (height and the
     * height/width ratio fall with age - Wood 1980, Hooper and Sheridan 1998; Etna cones 0.109 -> 0.090 -> 0.061 from
     * young to Pliocene, Favalli et al. 2009), more dissected (age goes with irregularity, valleys widen and merge -
     * arc volcanoes of Japan and Indonesia; Grosse et al. 2009), its crater filled or breached, forest up its flanks. */
    public enum Stage { ACTIVE, DORMANT, EXTINCT }
    /** Share of the volcanoes that are not active which are extinct (the rest are dormant). */
    public static final double P_EXTINCT = 0.5;

    /** Base terrain (before the landforms) at a point. */
    public interface Ground { double at(int x, int z); }

    /**
     * A small depression crossing a dry escarpment's lip can turn into a deep, square
     * funnel when the four-block grid is interpolated. Look for an escape over one
     * or two grid edges. A through valley, an open notch or a continuous cliff must
     * keep its original heights. Only read the unmodified ground, before intentional
     * craters, fissures, karst and drainage. This makes the result independent of
     * sample order, including across chunk boundaries.
     */
    public static double supportedSlope(Ground raw, int x, int z, double h) {
        if (h <= 78) return h;
        int step = dev.freshgenerator.core.hydro.BaseTerrain.CELL;
        double west = raw.at(x - step, z), east = raw.at(x + step, z);
        if (Math.max(west, east) <= h + 2) return h;
        double north = raw.at(x, z - step);
        double low = Math.min(west, east);
        if (Math.max(low, north) <= h + 2) return h;
        double south = raw.at(x, z + step);
        double other = Math.min(north, south);
        // The second lowest exit bounds the repair. Only the lowest neighbour
        // could be the other half of a two-node pit.
        double second = Math.min(Math.max(low, other), Math.min(Math.max(west, east), Math.max(north, south)));
        if (second <= h + 2) return h;
        double rim = Math.min(low, other);
        if (rim < second) {
            int dx = low < other ? (west < east ? -step : step) : 0;
            int dz = low < other ? 0 : (north < south ? -step : step);
            int nx = x + dx, nz = z + dz;
            double exit = raw.at(nx + dx, nz + dz);
            if (Math.max(exit, rim) <= h + 2) return h;
            exit = Math.min(exit, Math.min(raw.at(nx - dz, nz + dx), raw.at(nx + dz, nz - dx)));
            rim = Math.min(second, Math.max(rim, exit));
        }
        double depth = rim - h;
        if (depth <= 2) return h;
        // Fade in above the lowlands and over the first few blocks of relief.
        // Stay just below the spill point, never raising a summit or damming an outlet.
        return h + (depth - 0.5) * smooth(78, 84, h) * smooth(2, 5, depth);
    }

    public static final class Volcano {
        public final int x, z; public final Kind kind; public final double height, radius, craterR, craterD; final long seed;
        /** Lowest point of a caldera's rim crest (NaN until measured; a pure value). */
        volatile double rimLow = Double.NaN;
        /** On the sea floor (an island or a seamount) and active (lava lake, fresh flows, burnt forest). */
        public final boolean ocean, activeFlag;
        final double[] coneX, coneZ, coneH, coneR;
        final GradientNoise flows;
        /** Ground at the site before the volcano (the sea floor under an ocean volcano; NaN for a spacing candidate). */
        public final double base;
        /** Life stage (ACTIVE exactly when active). */
        public final Stage stage;
        /** A crater wall broken open toward breachAngle (sector collapse or a gully cut back into the crater: Mount St
         * Helens, the horseshoe craters of many cinder cones): an amphitheatre valley opens there from the crater down
         * the flank. */
        public final boolean breached;
        public final double breachAngle;
        Volcano(int x, int z, Kind kind, double height, double radius, double craterR, double craterD, long seed, double[][] cones,
                boolean ocean, boolean active, GradientNoise flows, double base) {
            this(x, z, kind, height, radius, craterR, craterD, seed, cones, ocean, active ? Stage.ACTIVE : Stage.DORMANT, flows, base);
        }
        Volcano(int x, int z, Kind kind, double height, double radius, double craterR, double craterD, long seed, double[][] cones,
                boolean ocean, Stage stage, GradientNoise flows, double base) {
            this.base = base;
            this.x = x; this.z = z; this.kind = kind; this.height = height; this.radius = radius; this.craterR = craterR; this.craterD = craterD; this.seed = seed;
            coneX = cones[0]; coneZ = cones[1]; coneH = cones[2]; coneR = cones[3];
            this.ocean = ocean; this.stage = stage; this.activeFlag = stage == Stage.ACTIVE; this.flows = flows;
            pitR = craterR * (0.36 + 0.16 * GradientNoise.unit(seed, 92, 0));
            pitD = 7 + 0.22 * craterD;
            // Extinct cones are breached more often than dormant ones; an active crater keeps its lava lake closed.
            double b = GradientNoise.unit(seed, 97, 3);
            breached = !activeFlag && kind != Kind.CALDERA && b < (stage == Stage.EXTINCT ? 0.55 : 0.2);
            breachAngle = GradientNoise.unit(seed, 98, 3) * 2 * Math.PI;
            // Dissection by stage: depth of the radial valleys (share of the cone), their count round the turn (angular
            // frequency of the noise) and their width (lower sharpness = wider valleys between the ridges).
            gullyDepth = stage == Stage.ACTIVE ? 0.14 : stage == Stage.DORMANT ? 0.22 : 0.34;
            gullyTurns = stage == Stage.ACTIVE ? 3.0 : stage == Stage.DORMANT ? 2.6 : 2.0;
            gullySharp = stage == Stage.ACTIVE ? 2.2 : stage == Stage.DORMANT ? 1.8 : 1.35;
            salt = (seed & 63) + 0.37 * ((seed >> 6) & 31);
            // A live lava lake spills over the lowest point of its rim, toward the first flow (the same angle as
            // traceFlows draws for it).
            spillAngle = activeFlag && (kind == Kind.STRATO || kind == Kind.SHIELD) ? GradientNoise.unit(seed, 94, 0) * 2 * Math.PI : Double.NaN;
            windAngle = activeFlag && kind != Kind.CINDER ? GradientNoise.unit(seed, 63, 2) * 2 * Math.PI : Double.NaN;
        }
        final double gullyDepth, gullyTurns, gullySharp, salt, spillAngle, windAngle;

        /** Reach of the fresh ash downwind of an active summit crater toward theta at distance r (share of craterR beyond
         * its rim; 0 off the fan): the tephra of the eruption column falls in a fan downwind, a dark sector on a snowy cone
         * (the east flank of Etna, the ash-darkened snow of Klyuchevskaya) that breaks the white cap. Its edge is ragged
         * and streaky along the wind. */
        public double ashReach(double theta, double r) {
            if (Double.isNaN(windAngle)) return 0;
            double c = Math.cos(theta - windAngle);
            if (c <= 0) return 0;
            // Lobes of the fan, and streaks of ash drawn out along the wind (long down the wind, a few blocks across):
            // a fan with a clean round edge read as a painted blot.
            double along = r * c, across = r * Math.sin(theta - windAngle);
            double edge = 0.55 * flows.value(Math.cos(theta) * 4.0 + r / 40.0 + 19.0 + salt, Math.sin(theta) * 4.0 - r / 40.0 - 3.0)
                    + 0.6 * flows.value(along / 34.0 + 7.0 * salt, across / 5.0 - 61.0);
            return 2.6 * c * c * c * (0.8 + 0.6 * edge);
        }

        /** The spillway of a live lava lake: a notch in the crater rim toward the first flow (lava leaves its crater over
         * the lowest point of the rim - Villarrica, the summit craters of Etna), fading out a crater radius down the flank.
         * uc is the crater's radial share. */
        double spill(double theta, double u, double uc) {
            if (Double.isNaN(spillAngle) || u > 2.2 * uc) return 0;
            double da = Math.abs(Math.IEEEremainder(theta - spillAngle, 2 * Math.PI)), half = 0.16;
            if (da >= half) return 0;
            double across = da / half;
            return 0.4 * craterD * (1 - across * across) * (1 - smooth(1.2 * uc, 2.2 * uc, u));
        }
        /** Outline of a caldera's rim toward theta (share of craterR, 0.86..1.12): collapse is piecemeal, so the margin
         * is scalloped by the slumps that widened it (the embayments of Crater Lake), the whole a little lobed. The
         * scallops meet in cusps pointing inward. */
        public double calderaOutline(double theta) {
            double lobes = flows.value(Math.cos(theta) * 1.1 + 47.0 + salt, Math.sin(theta) * 1.1 - 23.0);
            double scallops = Math.abs(flows.value(Math.cos(theta) * 3.4 + 5.0 - salt, Math.sin(theta) * 3.4 + 71.0));
            return clamp(1 + 0.10 * lobes + 0.07 * scallops - 0.035, 0.86, 1.12);
        }
        /** Height of a caldera's rim crest toward theta (share of its mean height): high points and low saddles round the
         * ring (the rim of Crater Lake stands 250 to 600 m over the lake). */
        double rimShape(double theta) {
            return clamp(1 + 0.22 * flows.value(Math.cos(theta) * 1.6 - 31.0 + salt, Math.sin(theta) * 1.6 + 2.0), 0.82, 1.14);
        }
        /** Width of a caldera's inner wall toward theta (share of the rim radius): steep and narrow where a slump fell
         * recently, wide where talus built out. */
        public double calderaWall(double theta) {
            return 0.18 * (1 + 0.35 * flows.value(Math.cos(theta) * 2.2 + 13.0 + salt, Math.sin(theta) * 2.2 - 40.0));
        }
        /** The parasitic cone of a flank flow at (px, pz): {radial share of the cone, 1 if its flow is fresh}, or null. */
        public double[] vent(int px, int pz) {
            double[] best = null;
            for (Flow f : lavaFlows) {
                double u = f.ventU(px, pz);
                if (u < 1 && (best == null || u < best[0])) best = new double[]{u, f.fresh ? 1 : 0};
            }
            return best;
        }

        /** Radial valleys of the cone at angle theta and distance r: the zero lines of a noise read on a circle round the
         * summit (continuous over the full turn), drifting slowly down the slope - about 10 to 35 valleys by stage.
         * Returns the valley weight 0 (ridge) .. 1 (valley axis). The cover reads the same valleys (debris in them, forest
         * climbing up them). */
        public double valley(double theta, double r) {
            double drift = r / 420.0, k = gullyTurns;
            double g = flows.value(Math.cos(theta) * k + drift + salt, Math.sin(theta) * k + drift - 0.5 * salt);
            return Math.max(0, 1 - gullySharp * Math.abs(g));
        }
        /** Fine rills between the valleys (three times as many, shallow): texture on the flanks. */
        double rill(double theta, double r) {
            double drift = r / 160.0;
            double g = flows.value(Math.cos(theta) * 9.0 + drift + 23.1 + salt, Math.sin(theta) * 9.0 - drift - 7.7);
            return Math.max(0, 1 - 2.6 * Math.abs(g));
        }
        /** Exponent of the cone's concave profile toward theta: steeper and gentler sides (a cone is never a perfect
         * figure of revolution - its vent wanders, winds pile ash on one side). */
        double profile(double theta) {
            return 2.4 * (1 + 0.13 * flows.value(Math.cos(theta) * 0.85 + 3.3 + salt, Math.sin(theta) * 0.85 + 41.0));
        }
        /** Outline of the cone toward theta: its reach shrinks by up to 9% in three to five lobes (never beyond radius:
         * the site lookup reads the cone within its radius). */
        public double outline(double theta) {
            double n = 0.5 + 0.5 * flows.value(Math.cos(theta) * 1.3 + 17.0 + salt, Math.sin(theta) * 1.3 - 9.0);
            return 1 - 0.09 * clamp(n, 0, 1);
        }
        /** Outline of the summit crater toward theta (share of craterR, 0.88..1.08): no crater is a perfect circle. */
        public double craterOutline(double theta) {
            double n = flows.value(Math.cos(theta) * 1.8 + 61.0 + salt, Math.sin(theta) * 1.8 + 7.0);
            // A lava crater wanders less (its flat floor round the lake pit stays flat): +-6%.
            return activeFlag ? clamp(1 + 0.06 * n, 0.94, 1.04) : clamp(1 + 0.12 * n, 0.88, 1.08);
        }
        /** Depth of the breach valley at angle theta and radial share u (0 away from the breach). */
        double breach(double theta, double u) {
            if (!breached || u > 0.62) return 0;
            double da = Math.abs(Math.IEEEremainder(theta - breachAngle, 2 * Math.PI));
            double half = (0.42 + 0.18 * GradientNoise.unit(seed, 99, 3)) * (1 - 0.55 * Math.min(1, u / 0.62));
            if (da >= half) return 0;
            double across = da / half, cut = (craterD + 0.07 * height) * (1 - smooth(0.06, 0.62, u));
            return cut * (1 - across * across);
        }
        /** Mean radius and depth of the pit in the floor of a lava crater: the lake fills the pit, not the whole crater
         * (Nyiragongo, Erta Ale, Villarrica: the lake lies on the crater floor, far inside its rim). */
        final double pitR, pitD;
        /** Radius of the lava pit toward the angle theta: its outline wanders by about a sixth round the turn. */
        public double pitRadius(double theta) {
            return pitR * (1 + 0.32 * flows.value(Math.cos(theta) * 1.4 + 40 + (seed & 15), Math.sin(theta) * 1.4 - 17));
        }
        /** Whether the lava lake at (px, pz) is crusted over: dark plates parted by glowing cracks, few in the middle
         * where the lava wells up, most toward the cooler margin. */
        public boolean crust(int px, int pz) {
            double dx = px - x, dz = pz - z, s = Math.hypot(dx, dz) / Math.max(1, pitRadius(Math.atan2(dz, dx)));
            double n = Math.abs(flows.value(px / 6.5 + 97.3 + (seed & 7), pz / 6.5 - 31.7));
            double middle = Math.max(0, 1 - s);
            return n > 0.07 + 0.30 * middle * middle;
        }
        /** Lava flows traced down the real ground from the crater rim (set once, before the volcano is shared). */
        Flow[] lavaFlows = NO_FLOWS;
        /** Farthest reach of the flows from the centre. */
        double flowReach;
        /** Whether the volcano's own relief covers (px, pz): the cone of a strato, shield or caldera, or one of the cones
         * of a cinder field (whose radius is 0: its cones stand apart, and their islets in the sea counted as no island -
         * ocean biome and marine structures on dry scoria, audit 01.12 B-5). */
        public boolean covers(double px, double pz) {
            if (kind != Kind.CINDER) return Math.hypot(px - x, pz - z) < radius;
            for (int c = 0; c < coneX.length; c++) if (Math.hypot(px - coneX[c], pz - coneZ[c]) < coneR[c]) return true;
            return false;
        }
        /** Largest distance from the centre the volcano changes the ground (includes thermal cascade runout +42 m). */
        public double reach() {
            double r = Math.max(radius, flowReach);
            if (!ocean && stage != Stage.ACTIVE && kind != Kind.CINDER && radius > 0) r = Math.max(r, radius + 42.0);
            for (int i = 0; i < coneX.length; i++) r = Math.max(r, Math.hypot(coneX[i] - x, coneZ[i] - z) + coneR[i]);
            return r;
        }
        /** The ground at (px, pz) with the lava flows over it: the flows fill the low ground across them up to their
         * surface (the centreline ground plus their thickness) and stand at most their thickness over a lower side. */
        public double flowSurface(int px, int pz, double h) {
            for (Flow f : lavaFlows) h = f.surface(px, pz, h);
            return h;
        }
        /** Distance to the nearest flow over its half-width there (below 1 on the flow; +infinity when none is near), with
         * {share of the flow's length, half-width, distance, 1 if that flow is fresh, its age} into out when out is not
         * null (the last values only when out has room for them). */
        public double flowQ(int px, int pz, double[] out) { return flowQ(px, pz, out, false); }
        /** As {@link #flowQ(int, int, double[])}, over the fresh flows only when freshOnly. */
        public double flowQ(int px, int pz, double[] out, boolean freshOnly) {
            double best = Double.POSITIVE_INFINITY;
            double[] tmp = new double[3];
            for (Flow f : lavaFlows) {
                if (freshOnly && !f.fresh) continue;
                double q = f.q(px, pz, tmp);
                if (q < best) {
                    best = q;
                    if (out != null) {
                        System.arraycopy(tmp, 0, out, 0, 3);
                        if (out.length > 3) out[3] = f.fresh ? 1 : 0;
                        if (out.length > 4) out[4] = f.age;
                    }
                }
            }
            return best;
        }
        /** The lava flows of the volcano (empty for calderas, cinder fields and seamounts). */
        public Flow[] flows() { return lavaFlows.clone(); }
        /** Whether the volcano has lava flows (without copying them). */
        public boolean hasFlows() { return lavaFlows.length > 0; }
        public boolean active() { return activeFlag; }
        /** Radial share of the shore of a volcanic island (where its cone rises above the sea floor of the site to the
         * sea level), 1 for land volcanoes: the subaerial cover of an island - flows, burnt strips - stays on the
         * island (its flows crossed 200 blocks of sea onto the mainland, seed 31337 X7452 Z-7416). */
        public double shore() {
            if (!ocean || Double.isNaN(base) || height <= 0) return 1;
            double d = Math.max(0, SEA - base) / height;
            if (d >= 1) return 0;
            return kind == Kind.SHIELD ? Math.sqrt(1 - Math.pow(d, 2 / 3.0)) : 1 - Math.pow(d, 1 / 2.4);
        }
        /** A summit crater that can hold a lava lake (active strato and shield cones above the sea). */
        public boolean lavaCrater() { return activeFlag && (kind == Kind.STRATO || kind == Kind.SHIELD); }
    }

    static final Flow[] NO_FLOWS = new Flow[0];

    /** A lava flow traced down the real ground from the crater rim (user request 26.11: a process, not a shape): its
     * centreline every FLOW_STEP blocks with the ground there, its half-width (wandering along it) and thickness -
     * narrow and thin on the steep cone, spreading wide and thick where the ground flattens along its way - an irregular
     * lobe at its snout, and a dam where it came down into a valley and filled it from side to side. On the ground it
     * fills the low ground across it up to its surface (deposits come before the water: the drainage model fills the
     * hollow behind a dam with a lake). */
    public static final class Flow {
        final double[] x, z, s, zc, w, t;
        final int n;
        public final double length;
        /** The snout lobe and the dam (null when the flow made none). */
        final Lobe snout, dam;
        public final boolean fresh;
        /** Age of an old flow, 0 (live) .. 1: lichen, grass and soil take it in patches, the more the older it is. */
        final double age;
        /** The parasitic cone over the vent of a flank flow (ventH 0 for a flow over the rim of the summit crater): its
         * centre, height, radius and the heading of the flow out of it. */
        final double ventX, ventZ, ventH, ventR, ventUx, ventUz;
        final double minX, minZ, maxX, maxZ;
        final double[] bMinX, bMinZ, bMaxX, bMaxZ;
        Flow(double[] x, double[] z, double[] s, double[] zc, double[] w, double[] t, boolean fresh, Lobe snout, Lobe dam) {
            this(x, z, s, zc, w, t, fresh, snout, dam, 0, 0, fresh ? 0 : 1);
        }
        Flow(double[] x, double[] z, double[] s, double[] zc, double[] w, double[] t, boolean fresh, Lobe snout, Lobe dam,
             double ventH, double ventR, double age) {
            this.x = x; this.z = z; this.s = s; this.zc = zc; this.w = w; this.t = t; this.fresh = fresh;
            this.snout = snout; this.dam = dam; this.age = fresh ? 0 : age;
            n = x.length;
            length = s[n - 1];
            this.ventH = ventH; this.ventR = ventR; ventX = x[0]; ventZ = z[0];
            double hx = x[1] - x[0], hz = z[1] - z[0], hl = Math.max(1e-9, Math.hypot(hx, hz));
            ventUx = hx / hl; ventUz = hz / hl;
            int buckets = Math.max(1, (n - 2) / BUCKET + 1);
            bMinX = new double[buckets]; bMinZ = new double[buckets]; bMaxX = new double[buckets]; bMaxZ = new double[buckets];
            double ax = snout.cx - snout.extent, az = snout.cz - snout.extent, bx = snout.cx + snout.extent, bz = snout.cz + snout.extent;
            if (dam != null) {
                ax = Math.min(ax, dam.cx - dam.extent); az = Math.min(az, dam.cz - dam.extent);
                bx = Math.max(bx, dam.cx + dam.extent); bz = Math.max(bz, dam.cz + dam.extent);
            }
            if (ventH > 0) {
                ax = Math.min(ax, ventX - ventR); az = Math.min(az, ventZ - ventR);
                bx = Math.max(bx, ventX + ventR); bz = Math.max(bz, ventZ + ventR);
            }
            for (int b = 0; b < buckets; b++) {
                double x0 = Double.MAX_VALUE, z0 = Double.MAX_VALUE, x1 = -Double.MAX_VALUE, z1 = -Double.MAX_VALUE;
                for (int i = b * BUCKET; i <= Math.min(n - 1, (b + 1) * BUCKET); i++) {
                    x0 = Math.min(x0, x[i] - w[i] - 1); x1 = Math.max(x1, x[i] + w[i] + 1);
                    z0 = Math.min(z0, z[i] - w[i] - 1); z1 = Math.max(z1, z[i] + w[i] + 1);
                }
                bMinX[b] = x0; bMinZ[b] = z0; bMaxX[b] = x1; bMaxZ[b] = z1;
                ax = Math.min(ax, x0); az = Math.min(az, z0); bx = Math.max(bx, x1); bz = Math.max(bz, z1);
            }
            minX = ax; minZ = az; maxX = bx; maxZ = bz;
        }
        /** Whether the flow dammed a valley. */
        public boolean dammed() { return dam != null; }
        /** The centre of the dam ({x, z}) or null. */
        public double[] damPoint() { return dam == null ? null : new double[]{dam.cx, dam.cz}; }
        /** Farthest point of the flow from (px, pz) plus its margin. */
        double reachFrom(double px, double pz) {
            double r = Math.hypot(snout.cx - px, snout.cz - pz) + snout.extent;
            if (dam != null) r = Math.max(r, Math.hypot(dam.cx - px, dam.cz - pz) + dam.extent);
            if (ventH > 0) r = Math.max(r, Math.hypot(ventX - px, ventZ - pz) + ventR);
            for (int i = 0; i < n; i++) r = Math.max(r, Math.hypot(x[i] - px, z[i] - pz) + w[i]);
            return r + 2;
        }
        /** Radial share of (px, pz) on the vent cone (below 1 on it, up to 1.3 just round it - the karst mask fades out
         * there; +infinity without one or farther away). */
        double ventU(double px, double pz) {
            if (ventH <= 0) return Double.POSITIVE_INFINITY;
            double dx = px - ventX, dz = pz - ventZ, box = 1.3 * ventR;
            if (Math.abs(dx) >= box || Math.abs(dz) >= box) return Double.POSITIVE_INFINITY;
            return Math.hypot(dx, dz) / ventR;
        }
        /** The vent cone over the ground h: a scoria cone (concave flanks, a crater a quarter of its radius) laid over
         * the slope, breached toward the flow - the lava rafted that wall away (most flank cones of Etna and of the
         * cinder fields are horseshoes open downslope). */
        double vent(double px, double pz, double h) {
            double u = ventU(px, pz);
            if (u >= 1) return h;
            double dx = px - ventX, dz = pz - ventZ, d = Math.max(1e-6, u * ventR);
            double cone = ventH * Math.pow(1 - Math.max(u, VENT_CRATER * 0.7), 1.3);
            double along = (dx * ventUx + dz * ventUz) / d;
            cone -= ventH * 0.55 * smooth(0.3, 0.85, along) * (1 - smooth(0.15, 0.8, u));
            if (u < VENT_CRATER) {
                double rim = ventH * Math.pow(1 - VENT_CRATER, 1.3), k = u / VENT_CRATER;
                cone = Math.min(cone, rim - 0.3 * ventH * (1 - k * k));
            }
            return h + Math.max(0, cone);
        }
        /** Cross profile of the surface: flat over the middle, steep margins (levees and the fronts of blocky flows). */
        static double prof(double q) { return 1 - smooth(0.55, 1.0, q); }
        double surface(double px, double pz, double h) {
            if (px < minX || px > maxX || pz < minZ || pz > maxZ) return h;
            double best = h;
            for (int b = 0; b < bMinX.length; b++) {
                if (px < bMinX[b] || px > bMaxX[b] || pz < bMinZ[b] || pz > bMaxZ[b]) continue;
                for (int i = b * BUCKET; i < Math.min(n - 1, (b + 1) * BUCKET); i++) {
                    double vx = x[i + 1] - x[i], vz = z[i + 1] - z[i], l2 = vx * vx + vz * vz;
                    double f = l2 < 1e-9 ? 0 : ((px - x[i]) * vx + (pz - z[i]) * vz) / l2;
                    f = f < 0 ? 0 : f > 1 ? 1 : f;
                    double ww = w[i] + (w[i + 1] - w[i]) * f, d = Math.hypot(px - x[i] - f * vx, pz - z[i] - f * vz);
                    if (d >= ww) continue;
                    double tp = (t[i] + (t[i + 1] - t[i]) * f) * prof(d / ww), zz = zc[i] + (zc[i + 1] - zc[i]) * f;
                    best = Math.max(best, Math.min(zz + tp, h + tp + 2));
                }
            }
            best = snout.surface(px, pz, h, best);
            if (dam != null) best = dam.surface(px, pz, h, best);
            if (ventH > 0) best = Math.max(best, vent(px, pz, h));
            return best;
        }
        /** Distance over the half-width to the nearest point of the flow, {share of length, half-width, distance} into out. */
        double q(double px, double pz, double[] out) {
            double best = Double.POSITIVE_INFINITY, pad = 24;
            if (px < minX - pad || px > maxX + pad || pz < minZ - pad || pz > maxZ + pad) return best;
            for (int b = 0; b < bMinX.length; b++) {
                if (px < bMinX[b] - pad || px > bMaxX[b] + pad || pz < bMinZ[b] - pad || pz > bMaxZ[b] + pad) continue;
                for (int i = b * BUCKET; i < Math.min(n - 1, (b + 1) * BUCKET); i++) {
                    double vx = x[i + 1] - x[i], vz = z[i + 1] - z[i], l2 = vx * vx + vz * vz;
                    double f = l2 < 1e-9 ? 0 : ((px - x[i]) * vx + (pz - z[i]) * vz) / l2;
                    f = f < 0 ? 0 : f > 1 ? 1 : f;
                    double ww = w[i] + (w[i + 1] - w[i]) * f, d = Math.hypot(px - x[i] - f * vx, pz - z[i] - f * vz), q = d / ww;
                    if (q < best) { best = q; out[0] = (s[i] + (s[i + 1] - s[i]) * f) / Math.max(1, length); out[1] = ww; out[2] = d; }
                }
            }
            for (Lobe l : dam == null ? new Lobe[]{snout} : new Lobe[]{snout, dam}) {
                double r = l.rho(px, pz);
                if (r < best) { best = r; out[0] = l.share; out[1] = l.scale; out[2] = r * l.scale; }
            }
            return best;
        }
    }

    /** A lobe of lava spread round a point: a superellipse in its own frame (u along the flow or the valley, v across),
     * with its own extent forward, back and to either side and, for a snout, an outline wandering round the turn. */
    static final class Lobe {
        final double cx, cz, ux, uz, ahead, back, left, right, t, zc, power, wander, share, scale, extent;
        final long phase;
        final GradientNoise noise;
        Lobe(double cx, double cz, double ux, double uz, double ahead, double back, double left, double right, double t,
             double zc, double power, double wander, double share, long phase, GradientNoise noise) {
            this.cx = cx; this.cz = cz; this.ux = ux; this.uz = uz; this.ahead = ahead; this.back = back; this.left = left;
            this.right = right; this.t = t; this.zc = zc; this.power = power; this.wander = wander; this.share = share;
            this.phase = phase; this.noise = noise;
            scale = Math.max(Math.max(ahead, back), Math.max(left, right));
            extent = scale * (1 + wander) + 2;
        }
        /** Normalized radius of (px, pz): below 1 inside the lobe. */
        double rho(double px, double pz) {
            double dx = px - cx, dz = pz - cz;
            if (Math.abs(dx) > extent || Math.abs(dz) > extent) return Double.POSITIVE_INFINITY;
            double a = dx * ux + dz * uz, b = -dx * uz + dz * ux;
            double qa = Math.abs(a) / (a >= 0 ? ahead : back), qb = Math.abs(b) / (b >= 0 ? left : right);
            double r = Math.pow(Math.pow(qa, power) + Math.pow(qb, power), 1 / power);
            if (wander > 0) {
                double ang = Math.atan2(b, a);
                r /= 1 + wander * noise.value(Math.cos(ang) * 1.3 + (phase & 63), Math.sin(ang) * 1.3 + 9.5);
            }
            return r;
        }
        double surface(double px, double pz, double h, double best) {
            double r = rho(px, pz);
            if (r >= 1) return best;
            double tp = t * Flow.prof(r);
            return Math.max(best, Math.min(zc + tp, h + tp + 2));
        }
    }
    /** Segments per bounding box of a flow, the step of its trace and its greatest length. */
    static final int BUCKET = 8;
    static final double FLOW_STEP = 8, FLOW_MAX = 1800, FLOW_PROBE = 6;
    /** Crater radius of a vent cone (share of its radius). */
    static final double VENT_CRATER = 0.25;
    /** A dam closes a valley only if both its sides rise above its crest within DAM_REACH blocks. */
    static final double DAM_REACH = 160;
    /** Dams only beyond this share of the cone radius from the summit. */
    static final double DAM_OFF_CONE = 0.85;
    /** Directions tried when a flow's next step would climb (radians off its heading). The 15-degree turns keep a
     * wandering flow on the floor of a narrow V-shaped valley (with 30 degrees the nearest heading down the valley could
     * lie between two tries, and the flow stopped on the floor). */
    private static final double[] TURNS = {0.26, -0.26, 0.52, -0.52, 1.05, -1.05, 1.57, -1.57};

    public static final class Crater {
        public final int x, z; public final double radius, depth, rim; public final Age age; public final boolean complex;
        /** Lowest point of the rim crest on the ground with the volcanoes and craters (NaN until measured; a pure value,
         * a race only measures it twice). */
        volatile double rimLow = Double.NaN;
        private final double rimReference, apronX, apronZ;
        Crater(int x, int z, double radius, double depth, double rim, Age age, boolean complex) {
            this(x, z, radius, depth, rim, age, complex, null);
        }
        private Crater(int x, int z, double radius, double depth, double rim, Age age, boolean complex, Ground ground) {
            this.x = x; this.z = z; this.radius = radius; this.depth = depth; this.rim = rim; this.age = age; this.complex = complex;
            long s = GradientNoise.mix(((long) x << 32) ^ (z & 0xffffffffL) ^ Double.doubleToLongBits(radius));
            for (int k = 0; k < phase.length; k++) phase[k] = GradientNoise.unit(s, 200 + k, 9) * 2 * Math.PI;
            // A squarer outline on some (joint sets of the target rock: Meteor Crater), rounder on others.
            square = 0.025 + 0.045 * GradientNoise.unit(s, 210, 9);
            impact = phase[0];
            notches = age == Age.FRESH ? 0 : age == Age.OLD ? 1 + (int) (GradientNoise.unit(s, 211, 9) * 3) : 3 + (int) (GradientNoise.unit(s, 211, 9) * 4);
            notchW = 0.12 + 0.16 * GradientNoise.unit(s, 212, 9);
            // Measure the outline before impact. One surviving shoulder or
            // an incised outlet cannot dictate the entire sediment floor.
            double sx = 0, sz = 0;
            if (ground == null || complex) rimReference = Double.POSITIVE_INFINITY;
            else {
                double[] ring = new double[32];
                for (int i = 0; i < ring.length; i++) {
                    double angle = 2 * Math.PI * i / ring.length, r = radius * outline(angle);
                    ring[i] = ground.at(x + (int)Math.round(r * Math.cos(angle)),
                            z + (int)Math.round(r * Math.sin(angle)));
                    sx += ring[i] * Math.cos(angle);
                    sz += ring[i] * Math.sin(angle);
                }
                java.util.Arrays.sort(ring);
                rimReference = ring[ring.length / 4];
            }
            // The higher side feeds longer fans of sediment. Retain the broad
            // direction of the rim, but bound its effect even on a mountainside.
            double amplitude = Math.hypot(sx, sz);
            double scale = Math.min(1.0 / 16, 5 / Math.max(1, amplitude));
            apronX = sx * scale;
            apronZ = sz * scale;
        }
        private final double[] phase = new double[10];
        private final double square, impact, notchW;
        private final int notches;
        public double reach() { return radius * 3; }
        /** Outline of the bowl toward theta (share of the radius, 0.91..1.09): a rounded polygon with irregular sides. */
        double outline(double theta) {
            return 1 + square * Math.cos(4 * (theta - phase[1])) + 0.022 * Math.cos(3 * (theta - phase[2])) + 0.014 * Math.cos(7 * theta + phase[3]);
        }
        /** Rim height toward theta (share of rim, 0.45..1.25): the rim is highest downrange of the impact, uneven round the
         * turn, and cut by gullies on old craters. */
        double rimShare(double theta) {
            double s = 0.82 + 0.16 * Math.cos(theta - impact) + 0.12 * Math.cos(2 * (theta - phase[4])) + 0.06 * Math.cos(5 * theta + phase[5]);
            for (int k = 0; k < notches; k++) {
                double da = Math.abs(Math.IEEEremainder(theta - phase[(6 + k) % phase.length] - 0.7 * k, 2 * Math.PI));
                if (da < notchW) { double q = 1 - da / notchW; s *= 1 - (age == Age.ANCIENT ? 0.95 : 0.75) * q * q; }
            }
            return Math.max(0, s);
        }
        /** Ejecta reach and thickness toward theta: farther and thicker downrange (an oblique impact), in lobes. */
        double ejecta(double theta) {
            return 1 + 0.32 * Math.cos(theta - impact) + 0.14 * Math.cos(6 * theta + phase[2]) + 0.08 * Math.cos(9 * theta + phase[7]);
        }
    }

    /** A ponor (user request 30.11, docs/underworld-ocean-1.0.md section 7): a closed solution doline on the floor of a
     * karst valley, its bottom a swallow hole into the caves. The drainage model ends the water that reaches it there (a
     * dry basin whatever the climate, HydroInputs.ponor): a stream runs down into the doline and sinks, the valley below
     * runs dry until springs bring the water back. Bowl of radius 13-22 and depth 4-11 (a fifth of the diameter, like the
     * solution dolines of the Dinaric karst), elongated along a joint. The swallow hole itself is cut by the noise fill
     * (HydroAquifer) at the centre. */
    public static final class Ponor {
        public final int x, z; public final double radius, depth; final long seed;
        private final double p0, p1, p2;
        Ponor(int x, int z, double radius, double depth, long seed) {
            this.x = x; this.z = z; this.radius = radius; this.depth = depth; this.seed = seed;
            p0 = GradientNoise.unit(seed, 30, 5) * Math.PI; p1 = GradientNoise.unit(seed, 31, 5) * 2 * Math.PI; p2 = GradientNoise.unit(seed, 32, 5) * 2 * Math.PI;
        }
        /** Reach of the site: its doline (1.2 radii) and the no-build margin round it (LandformMaterials.noBuild). */
        public double reach() { return radius * 2.1; }
        /** Outline toward theta (share of the radius, 0.82..1.18): elongated along a joint, irregular. */
        double outline(double theta) { return 1 + 0.12 * Math.cos(2 * (theta - p0)) + 0.04 * Math.cos(3 * theta + p1) + 0.02 * Math.cos(5 * theta + p2); }
        /** How much the doline lowers the ground at (px, pz): a bowl with a smooth rim, deepest at the swallow hole. */
        public double drop(double px, double pz) {
            double dx = px - x, dz = pz - z, r = Math.hypot(dx, dz);
            if (r >= radius * 1.2) return 0;
            double u = r / (radius * outline(Math.atan2(dz, dx)));
            if (u >= 1) return 0;
            double b = 1 - u * u;
            return depth * b * b;
        }
    }
    public static final int PONOR_CELL = 448;
    /** Chance of a candidate cell, the karst margin over KARST, the lowest valley floor and its least depth under the
     * ground round it. */
    public static final double P_PONOR = 0.8, PONOR_KARST = 0.03, PONOR_VALLEY = 2;
    /** The bottom of a doline stays at least this high (below the sea level the native fill would flood it with sea water
     * the drainage model does not know), so its depth is held to the ground over it; a doline shallower than
     * PONOR_DEPTH_MIN is not made. */
    public static final double PONOR_BOTTOM = 64, PONOR_DEPTH_MIN = 4;

    /** The ponor candidate of cell (i, j), or null: in the karst, on the floor of a valley (the lowest ground round the
     * candidate point), away from volcanoes, craters and rifts. */
    public Ponor ponor(int i, int j, Ground ground, SiteCache cache) {
        long cs = cellSeed(i, j, 0x5A1D0E2BL);
        if (GradientNoise.unit(cs, 1, 4) >= P_PONOR) return null;
        double cx = (i + 0.2 + 0.6 * GradientNoise.unit(cs, 2, 4)) * PONOR_CELL, cz = (j + 0.2 + 0.6 * GradientNoise.unit(cs, 3, 4)) * PONOR_CELL;
        if (karst(cx, cz) < KARST + PONOR_KARST - 0.04) return null;
        // The floor of the valley: the lowest ground of a 9 x 9 grid of 25 blocks round the point, refined on 5 blocks.
        int bx = (int) Math.floor(cx), bz = (int) Math.floor(cz);
        double bh = ground.at(bx, bz);
        for (int dj = -4; dj <= 4; dj++) for (int di = -4; di <= 4; di++) {
            int x = (int) Math.floor(cx) + di * 25, z = (int) Math.floor(cz) + dj * 25;
            double h = ground.at(x, z);
            if (h < bh) { bh = h; bx = x; bz = z; }
        }
        int rx = bx, rz = bz;
        for (int dj = -2; dj <= 2; dj++) for (int di = -2; di <= 2; di++) {
            int x = rx + di * 5, z = rz + dj * 5;
            double h = ground.at(x, z);
            if (h < bh) { bh = h; bx = x; bz = z; }
        }
        double d = Math.min(6 + 5 * GradientNoise.unit(cs, 6, 4), bh - PONOR_BOTTOM);
        if (!(d >= PONOR_DEPTH_MIN) || karst(bx, bz) < KARST + PONOR_KARST) return null;
        double ring = 0;
        for (int k = 0; k < 8; k++) ring += ground.at(bx + (int) Math.round(40 * Math.cos(k * Math.PI / 4)), bz + (int) Math.round(40 * Math.sin(k * Math.PI / 4)));
        if (ring / 8 < bh + PONOR_VALLEY) return null;
        if (cache != null && !near(bx, bz, ground, cache).isEmpty()) return null;
        double r = 13 + 9 * GradientNoise.unit(cs, 5, 4);
        Ponor p = new Ponor(bx, bz, r, d, cs);
        // A closed hollow on the block scale: its bottom the lowest point, its rim and the ground round it at least
        // PONOR_CLOSE[k] higher. The lowest ground of the searched window can lie on a valley side (the valley goes on
        // lower beyond it): there the bowl opened downhill - its lowest point 23 blocks off the hole, the swallow hole a
        // shaft at the foot of a slope (audit 30.11, seed 86420 X-663 Z1996).
        double bottom = bh - d;
        for (int ri = 0; ri < PONOR_RINGS.length; ri++) for (int k = 0; k < 16; k++) {
            double a = k * Math.PI / 8, s = PONOR_RINGS[ri] * r, px = bx + 0.5 + s * Math.cos(a), pz = bz + 0.5 + s * Math.sin(a);
            if (ground.at((int) Math.floor(px), (int) Math.floor(pz)) - p.drop(px, pz) < bottom + PONOR_CLOSE[ri]) return null;
        }
        return p;
    }
    /** Rings (shares of the radius) round a doline and how far above its bottom each must stand: the inner rings keep the
     * bottom the lowest point, the outer ones close the rim. */
    private static final double[] PONOR_RINGS = {0.45, 0.75, 1.0, 1.3, 1.7}, PONOR_CLOSE = {0.5, 1.0, 1.5, 1.5, 1.5};

    /** The ponor whose doline holds (x, z) among the sites, or null. */
    public static Ponor ponorAt(List<Object> sites, int x, int z) {
        for (Object o : sites) if (o instanceof Ponor p && p.drop(x + 0.5, z + 0.5) > 0) return p;
        return null;
    }

    /** Kinds of rift (user request 02.12; audit 01.12 section 12: every rift was the same straight canal 12-38 blocks
     * wide, while natural rifts run from fault valleys a kilometre wide to cracks a few metres wide). The kinds share the
     * candidates and the chance of 26.11 (user decision 29.11: the chances only fall):
     * <ul>
     * <li>GORGE - the chasm of 26.11 along a bent line, now in en echelon segments that step sideways and overlap (each
     * narrows and shallows toward its tips), narrowing into a crack at both ends, shallower over high ground;</li>
     * <li>GRABEN - a fault-bounded valley 200-600 blocks wide: stepped fault scarps down both sides (the master side
     * deeper), a floor of the dropped block buried in its own sediment. Relief like any other for the drainage network
     * (rivers run along it, a closed part holds a lake) - not a sink; its floor stays above the sea level;</li>
     * <li>FISSURE - a narrow deep crack (gja, 2-6 blocks) in en echelon strands on a dry plateau or a lava field. Too
     * narrow for the drainage lattice: cut after the drainage model, only where its field is dry ({@link #crackGround}).</li>
     * </ul> */
    public enum RiftKind { GORGE, GRABEN, FISSURE }

    /** En echelon segments of the cut of a gorge in the height field: arc range on the base line, lateral offset (+ to
     * side +1) at the segment's middle and its drift per block along the line (a segment oblique to the line), width
     * share, and the length of the tip zone over which a segment narrows and shallows. */
    record Strands(double[] a, double[] b, double[] off, double[] tilt, double[] wide, double tip) {
        static Strands single(double length) {
            return new Strands(new double[]{0}, new double[]{length}, new double[]{0}, new double[]{0}, new double[]{1}, Math.max(40, Math.min(200, 0.28 * length)));
        }
        /** Lateral offset of segment k at arc s. */
        double offAt(int k, double s) { return off[k] + tilt[k] * (s - 0.5 * (a[k] + b[k])); }
        /** Largest lateral offset of segment k. */
        double reach(int k) { return Math.abs(off[k]) + Math.abs(tilt[k]) * 0.5 * (b[k] - a[k]); }
    }
    /** Cracks cut after the drainage model (a fissure; the two ends of a gorge): arc range, lateral offset, half-width and
     * depth (share of the rift's crack depth) of each strand, whether a strand tapers at its start and at its end, the length
     * of a tip zone, and along the base line every RIFT_STEP blocks the ground and the deepest floor of the cracks. */
    record Cracks(double[] a, double[] b, double[] off, double[] half, double[] depth, boolean[] taperA, boolean[] taperB,
                  double tip, double[] ground, double[] floor) {
        static final Cracks NONE = new Cracks(new double[0], new double[0], new double[0], new double[0], new double[0],
                new boolean[0], new boolean[0], 1, new double[]{0, 0}, new double[]{0, 0});
        int count() { return a.length; }
    }
    /** Faults of a graben: half-width to the shoulder lines, sediment fill (share of the floor drop), inner edges of both
     * fault belts (shares of the half-width from the shoulders), and per fault: side (-1 / +1), position (share of the
     * half-width inward from its shoulder), throw (blocks), extent along the line and width of its scarp (blocks). shiftL,
     * shiftR: how much of FAULT_SHIFT the fault belt of the left and the right side may stand in from its shoulder. */
    record Faults(double half, double fill, double innerL, double innerR, double shiftL, double shiftR, double[] side, double[] pos, double[] thr,
                  double[] a, double[] b, double[] w) {
        static final Faults NONE = new Faults(0, 0, 0, 0, 0, 0, new double[0], new double[0], new double[0], new double[0], new double[0], new double[0]);
    }

    /** A rift: a bent base line of vertices, its width and depth along the line and its floor level sampled every
     * {@link #RIFT_STEP} blocks, and the geometry of its kind. */
    public static final class Rift {
        public final int x, z; public final double length, depth, width;
        public final RiftKind kind;
        /** A fissure of a lava field (basalt walls, a lava plain round it) - else of a dry plateau. */
        public final boolean volcanic;
        final double[] px, pz, ps, floor;
        final double minX, minZ, maxX, maxZ;
        final long seed;
        final GradientNoise wobble;
        /** Floor relief (user request 29.11: a flat floor is not natural; every rift its own): fault blocks along the
         * rift - segments with their own level and tilt, parted by steps (a rift floor is a chain of tilted blocks,
         * half-grabens linked by relay ramps: Leeder and Gawthorpe 1987, Gawthorpe and Leeder 2000) - each tilted across
         * toward its master fault, and collapse pits. Empty: no relief (a probe). */
        final double[] segS, segOff, segTilt, segLat, pitS, pitL, pitD;
        /** Character of the rift: debris at the foot of the walls (share of the wall height), benches on the walls
         * (0 none .. 1 many), roughness of the floor (blocks of rubble). All final: rifts reach other threads through a
         * memo without a barrier (final fields are safely published). */
        final double talus, ledges, rough;
        final double salt;
        /** The geometry of the kind (immutable records behind final fields). */
        final Strands strands;
        final Cracks cracks;
        final Faults faults;
        Rift(int x, int z, double[] px, double[] pz, double depth, double width, double[] floor, long seed, GradientNoise wobble) {
            this(x, z, px, pz, depth, width, floor, seed, wobble, new double[0][], 0.2, 0, 2.2, RiftKind.GORGE, false, null, Cracks.NONE, Faults.NONE);
        }
        /** relief: {segS, segOff, segTilt, segLat, pitS, pitL, pitD} (empty: none); strands null: one segment over the line. */
        Rift(int x, int z, double[] px, double[] pz, double depth, double width, double[] floor, long seed, GradientNoise wobble,
             double[][] relief, double talus, double ledges, double rough, RiftKind kind, boolean volcanic, Strands strands, Cracks cracks, Faults faults) {
            this.x = x; this.z = z; this.px = px; this.pz = pz; this.depth = depth; this.width = width; this.floor = floor; this.seed = seed; this.wobble = wobble;
            this.kind = kind; this.volcanic = volcanic;
            salt = (seed & 31) + 0.41 * ((seed >> 5) & 15);
            double[] none = {};
            segS = relief.length > 0 ? relief[0] : none; segOff = relief.length > 0 ? relief[1] : none;
            segTilt = relief.length > 0 ? relief[2] : none; segLat = relief.length > 0 ? relief[3] : none;
            pitS = relief.length > 0 ? relief[4] : none; pitL = relief.length > 0 ? relief[5] : none; pitD = relief.length > 0 ? relief[6] : none;
            this.talus = talus; this.ledges = ledges; this.rough = rough;
            ps = new double[px.length];
            for (int i = 1; i < px.length; i++) ps[i] = ps[i - 1] + Math.hypot(px[i] - px[i - 1], pz[i] - pz[i - 1]);
            length = ps[px.length - 1];
            this.strands = kind != RiftKind.GORGE ? new Strands(none, none, none, none, none, 1) : strands == null ? Strands.single(length) : strands;
            this.cracks = cracks;
            this.faults = faults;
            double ax = Double.MAX_VALUE, az = Double.MAX_VALUE, bx = -Double.MAX_VALUE, bz = -Double.MAX_VALUE;
            for (int i = 0; i < px.length; i++) { ax = Math.min(ax, px[i]); bx = Math.max(bx, px[i]); az = Math.min(az, pz[i]); bz = Math.max(bz, pz[i]); }
            // The box holds the rift and the widest band asked for beside its walls (RIFT_QUERY_PAD): with width + 8 the
            // shore band of 40 blocks (HydrologyDensity.RIFT_SHORE) ended at the box beyond the tips and on the outside of
            // the bends, 7-24 blocks from the walls (audit 01.12 B-4). Sideways it reaches the farthest segment or crack
            // and, for a graben, its shoulders.
            double side = width;
            for (int k = 0; k < this.strands.a().length; k++) side = Math.max(side, this.strands.reach(k) + GORGE_MEANDER + width * this.strands.wide()[k] + 4);
            for (int k = 0; k < cracks.count(); k++) side = Math.max(side, Math.abs(cracks.off()[k]) + CRACK_MEANDER + cracks.half()[k] + 4);
            side = Math.max(side, faults.half());
            double pad = side + 8 + RIFT_QUERY_PAD;
            minX = ax - pad; minZ = az - pad; maxX = bx + pad; maxZ = bz + pad;
        }
        public double reach() { return Math.max(maxX - minX, maxZ - minZ); }
        boolean inBox(double x, double z) { return x >= minX && x <= maxX && z >= minZ && z <= maxZ; }
        /** {distance to the line, arc of the nearest point, side (+1 / -1)} into out; false outside the bounding box. */
        boolean nearest(double qx, double qz, double[] out) {
            if (!inBox(qx, qz)) return false;
            double best = Double.MAX_VALUE, arc = 0, side = 1;
            double second = Double.MAX_VALUE, alternative = 0, otherSide = 0;
            for (int i = 0; i + 1 < px.length; i++) {
                double vx = px[i + 1] - px[i], vz = pz[i + 1] - pz[i], l2 = vx * vx + vz * vz;
                double t = l2 < 1e-9 ? 0 : ((qx - px[i]) * vx + (qz - pz[i]) * vz) / l2;
                t = t < 0 ? 0 : t > 1 ? 1 : t;
                double cx = px[i] + t * vx, cz = pz[i] + t * vz, d = Math.hypot(qx - cx, qz - cz);
                if (d >= second) continue;
                double along = ps[i] + t * Math.sqrt(l2);
                double sign = vx * (qz - pz[i]) - vz * (qx - px[i]) >= 0 ? 1 : -1;
                if (d < best) {
                    second = best; alternative = arc; otherSide = side;
                    best = d; arc = along; side = sign;
                } else {
                    second = d; alternative = along; otherSide = sign;
                }
            }
            // Interpolate station at a segment bisector without merging
            // opposite walls or shortcuts between separate meanders.
            if (second - best < 4 && otherSide == side) {
                double w = .5 * (1 - smooth(0, 4, second - best))
                        * (1 - smooth(24, 64, Math.abs(alternative - arc)));
                arc += w * (alternative - arc);
            }
            out[0] = best; out[1] = arc; out[2] = side;
            return true;
        }
        /** The point of the line at arc s. */
        double[] pointAt(double s) {
            int i = 0;
            while (i + 2 < px.length && ps[i + 1] < s) i++;
            double l = ps[i + 1] - ps[i], t = l < 1e-9 ? 0 : Math.max(0, Math.min(1, (s - ps[i]) / l));
            return new double[]{px[i] + (px[i + 1] - px[i]) * t, pz[i] + (pz[i + 1] - pz[i]) * t};
        }
        /** The unit normal of the line at arc s pointing to side +1. */
        double[] normalAt(double s) {
            int i = 0;
            while (i + 2 < px.length && ps[i + 1] < s) i++;
            double vx = px[i + 1] - px[i], vz = pz[i + 1] - pz[i], l = Math.max(1e-9, Math.hypot(vx, vz));
            return new double[]{-vz / l, vx / l};
        }
        /** 0 at both ends of the rift, 1 in its middle. */
        double taper(double s) { double t = Math.sin(Math.PI * Math.max(0, Math.min(1, s / length))); return t; }
        /** Half-width of the gorge on one side at arc s before the tips of its segments: jagged walls, spurs, narrows and
         * widenings over hundreds of blocks. */
        double half0(double s, double side) {
            double n = wobble.value(s / 40.0 + (seed & 15), 0.5), m = wobble.value(s / 23.0, 7.5 + side);
            // Multi-scale spurs and recesses large enough to survive 4-block horizontal noise-grid interpolation.
            double spur = 2.6 * wobble.value(s / 19.0 + 3.7 * salt, 11.3 + 2.9 * side)
                    + 1.2 * wobble.value(s / 8.5 - 1.9 * salt, -5.7 + 4.1 * side);
            // Narrows and widens over hundreds of blocks: one width from end to end read as a canal (audit 01.12).
            double broad = Math.max(0.8, Math.min(1.25, 1 + 0.3 * wobble.value(s / 300.0 + 5.3 * salt, -9.1)));
            return Math.max(0, 0.5 * width * broad * (0.8 + 0.35 * n) * (1 + 0.22 * side * m) + spur);
        }
        /** Lateral offset of gorge segment k at arc s: base en-echelon offset plus multi-scale natural meander that
         * tapers smoothly to 0 at segment tips (so tip cracks remain aligned and gorge walls never run ruler-straight). */
        double strandOff(int k, double s) {
            double q = strandQ(k, s);
            return strands.offAt(k, s) + GORGE_MEANDER * q * (
                    0.68 * wobble.value(s / 92.0 + 4.1 * k + 1.7 * salt, 13.3 * k - 29.0)
                    + 0.32 * wobble.value(s / 37.0 - 2.3 * k + 0.9 * salt, -7.1 * k + 41.0));
        }
        /** Share of a segment's full section at arc s: 0 at its ends, 1 beyond its tip zones. */
        double strandQ(int k, double s) {
            double a = strands.a()[k], b = strands.b()[k];
            if (s <= a || s >= b) return 0;
            double tip = Math.min(strands.tip(), 0.5 * (b - a));
            return smooth(0, tip, Math.min(s - a, b - s));
        }
        /** Half-width of segment k on one side at arc s: toward its tips it narrows to a fifth of the gorge (a crack the
         * terrain grid still holds) while its depth fades out more slowly. */
        double strandHalf(int k, double s, double side) {
            double q = strandQ(k, s);
            return q <= 0 ? 0 : half0(s, side) * strands.wide()[k] * (0.22 + 0.78 * Math.pow(q, 0.85));
        }
        /** Half-width of the rift on one side at arc s: the widest segment of a gorge there (0 for the other kinds). */
        double half(double s, double side) {
            double w = 0;
            for (int k = 0; k < strands.a().length; k++) w = Math.max(w, strandHalf(k, s, side));
            return w;
        }
        /** Distance beyond the edge of the cut of a gorge at (qx, qz) (negative inside a segment; its walls run on
         * WALL_BAND blocks beyond), +infinity away from the gorge and for the other kinds. */
        public double edge(double qx, double qz) {
            if (kind != RiftKind.GORGE) return Double.POSITIVE_INFINITY;
            double[] n = new double[3];
            return nearest(qx, qz, n) ? edgeAt(n[0] * n[2], n[1]) : Double.POSITIVE_INFINITY;
        }
        /** As {@link #edge(double, double)} from the signed distance delta to the base line and the arc s. */
        double edgeAt(double delta, double s) {
            double best = Double.POSITIVE_INFINITY;
            for (int k = 0; k < strands.a().length; k++) {
                if (s <= strands.a()[k] || s >= strands.b()[k]) continue;
                double o = delta - strandOff(k, s), w = strandHalf(k, s, o >= 0 ? 1 : -1);
                if (w > 0) best = Math.min(best, Math.abs(o) - w);
            }
            return best;
        }
        /** Share of crack k's full section at arc s: 0 at a tapered end (a fissure strand, the outer end of a gorge's
         * crack), 1 beyond its tip zone; an end that is not tapered lies inside the cut of the gorge. */
        double crackQ(int k, double s) {
            double a = cracks.a()[k], b = cracks.b()[k];
            if (s <= a || s >= b) return 0;
            double tip = Math.min(cracks.tip(), 0.5 * (b - a)), q = 1;
            if (cracks.taperA()[k]) q = Math.min(q, smooth(0, tip, s - a));
            if (cracks.taperB()[k]) q = Math.min(q, smooth(0, tip, b - s));
            return q;
        }
        /** Lateral offset of crack k at arc s: its place in the array and a wander of a block or two over a few dozen
         * blocks (a crack along a straight line of the block grid stood as two ruled walls). */
        double crackOff(int k, double s) {
            return cracks.off()[k] + CRACK_MEANDER * (0.65 * wobble.value(s / 27.0 + 5.3 * k - 2.0 * salt, 9.7 * k + 61.0)
                    + 0.35 * wobble.value(s / 9.0 + 2.1 * k + salt, -3.3 * k - 17.0));
        }
        /** Half-width of crack k on one side at arc s (blocks): its own width, jagged by a block, narrowing at its tips. */
        double crackHalf(int k, double s, double side) {
            double q = crackQ(k, s);
            if (q <= 0) return 0;
            double jag = 0.45 * wobble.value(s / 6.0 + 11.0 * salt + 3.1 * k, 4.4 * side - 17.0)
                    + 0.35 * wobble.value(s / 37.0 - 2.0 * salt, 1.7 * k + 33.0);
            return Math.max(0, cracks.half()[k] * (0.75 + 0.25 * Math.pow(q, 0.7)) * (1 + 0.25 * Math.pow(q, 0.5) * jag) - (1 - Math.pow(q, 0.4)));
        }
        /** Distance beyond the edge of the cracks at (qx, qz) (negative inside one), +infinity away from them. */
        public double crackEdge(double qx, double qz) {
            if (cracks.count() == 0) return Double.POSITIVE_INFINITY;
            double[] n = new double[3];
            return nearest(qx, qz, n) ? crackEdgeAt(n[0] * n[2], n[1]) : Double.POSITIVE_INFINITY;
        }
        double crackEdgeAt(double delta, double s) {
            double best = Double.POSITIVE_INFINITY;
            for (int k = 0; k < cracks.count(); k++) {
                if (s <= cracks.a()[k] || s >= cracks.b()[k]) continue;
                double o = delta - crackOff(k, s), w = crackHalf(k, s, o >= 0 ? 1 : -1);
                if (w > 0) best = Math.min(best, Math.abs(o) - w);
            }
            return best;
        }
        /** Ground and deepest crack floor along the line at arc s (interpolated between the samples). */
        double crackGroundAt(double s) { return sample(cracks.ground(), s); }
        double crackFloorAt(double s) { return sample(cracks.floor(), s); }
        static double sample(double[] a, double s) {
            double f = Math.max(0, Math.min(a.length - 1.0001, s / RIFT_STEP));
            int i = (int) f;
            return a[i] + (a[i + 1] - a[i]) * (f - i);
        }
        /** The ground the cracks leave at (x, z) - delta and s its place on the line, terrain the ground there - or NaN
         * where no crack reaches: the floor of the deepest crack (its depth fades at its tips, rubble on it), and on the rim
         * just outside a crack a block or two crumbled off. Never above terrain. */
        double crackCut(double delta, double s, int x, int z, double terrain) {
            double out = Double.NaN;
            for (int k = 0; k < cracks.count(); k++) {
                if (s <= cracks.a()[k] || s >= cracks.b()[k]) continue;
                double o = delta - crackOff(k, s), side = o >= 0 ? 1 : -1, d = Math.abs(o), w = crackHalf(k, s, side);
                if (w <= 0 || d >= w + RIM) continue;
                double q = crackQ(k, s), g = crackGroundAt(s), f = crackFloorAt(s);
                double floor = g - (g - f) * cracks.depth()[k] * Math.pow(q, 0.5);
                double cut;
                if (d < w) {
                    // Rubble on the floor: fallen blocks of the walls, a block or two.
                    cut = Math.max(FISSURE_FLOOR, floor) + 1.4 * Math.max(0, wobble.value(x / 3.3 + 7.0 * salt, z / 3.3 - 5.0) + 0.1);
                } else {
                    // The rim: a block or two broken off the lip in places (a cut edge read as drawn).
                    double crumble = wobble.value(x / 2.7 - 3.0 * salt, z / 2.7 + 19.0);
                    if (crumble < 0.15 || floor > terrain - 3) continue;
                    cut = terrain - (crumble > 0.45 ? 2 : 1) * (1 - (d - w) / RIM);
                }
                if (cut < terrain - 0.5 && !(cut >= out)) out = cut;
            }
            return Double.isNaN(out) ? Double.NaN : Math.min(out, terrain);
        }
        /** Floor of the crack whose wall the column at (delta, s) is (within WALL_LINE blocks outside a crack), NaN
         * elsewhere: the lining of the walls reaches down to it. */
        double crackWall(double delta, double s) {
            double out = Double.NaN;
            for (int k = 0; k < cracks.count(); k++) {
                if (s <= cracks.a()[k] || s >= cracks.b()[k]) continue;
                double o = delta - crackOff(k, s), d = Math.abs(o), w = crackHalf(k, s, o >= 0 ? 1 : -1);
                if (w <= 0 || d < w || d >= w + WALL_LINE) continue;
                double q = crackQ(k, s), g = crackGroundAt(s), f = crackFloorAt(s);
                double floor = Math.max(FISSURE_FLOOR, g - (g - f) * cracks.depth()[k] * Math.pow(q, 0.5));
                if (!(floor >= out)) out = floor;
            }
            return out;
        }
        /** Floor level at arc s (interpolated between the samples). */
        double floorAt(double s) { return sample(floor, s); }
        /** Index of the fault block holding arc s. */
        int segment(double s) {
            int lo = 0, hi = segS.length - 2;
            while (lo < hi) { int mid = (lo + hi + 1) >>> 1; if (segS[mid] <= s) lo = mid; else hi = mid - 1; }
            return lo;
        }
        /** Relief of the floor at arc s over its base level: the level and tilt of its fault block (steps between the
         * blocks of up to about the rift's depth, usually a third of it, as ramps over 3 blocks), its collapse pits; faded
         * out toward the ends of the rift. */
        double relief(double s) {
            if (segS.length < 2) return 0;
            int k = segment(s);
            double a = segS[k], b = segS[k + 1], t = (s - a) / Math.max(1, b - a);
            double v = segOff[k] + segTilt[k] * (t - 0.5);
            // The step between two blocks is a short scarp (a ramp over 3 blocks), not a single column.
            if (k + 1 < segOff.length && b - s < 1.5) v += (segOff[k + 1] - segTilt[k + 1] * 0.5 - v) * (1.5 - (b - s)) / 3;
            if (k > 0 && s - a < 1.5) {
                double prev = segOff[k - 1] + segTilt[k - 1] * 0.5;
                v += (prev - v) * (1.5 - (s - a)) / 3;
            }
            return v * Math.pow(taper(s), 0.6);
        }
        /** Depth of the collapse pits at arc s, d blocks off the axis of a floor half w wide. */
        double pits(double s, double d, double w) {
            double out = 0;
            for (int i = 0; i < pitS.length; i++) {
                double q = (s - pitS[i]) / pitL[i];
                if (q <= -1 || q >= 1) continue;
                double across = d / Math.max(1, 0.75 * w);
                if (across >= 1) continue;
                double bowl = (1 - q * q) * (1 - across * across);
                out = Math.max(out, pitD[i] * bowl * bowl);
            }
            return out * Math.pow(taper(s), 0.6);
        }
        /** Tilt of the floor across at arc s: blocks the floor drops toward the master fault side at the wall. */
        double lateral(double s) { return segLat.length == 0 ? 0 : segLat[segment(s)] * Math.pow(taper(s), 0.6); }

        /** Throw of graben fault i at arc s: full along most of the fault, fading smoothly to nothing at its tips (the
         * displacement of a normal fault dies out toward its ends; Walsh and Watterson 1988). */
        double faultThrow(int i, double s) {
            double a = faults.a()[i], b = faults.b()[i];
            if (s <= a || s >= b) return 0;
            return faults.thr()[i] * smooth(0, 0.35 * (b - a), Math.min(s - a, b - s));
        }
        /** Embayments of the fault belt of one side of a graben along strike: how far the whole belt stands in from the shoulder
         * line (a share of the half-width, 0..FAULT_SHIFT, at most SHIFT_MAX blocks), the same for all its faults, so their order and spacing stay.
         * Ruled faults made the lake of a graben a rectangular basin with straight sides (audit 02.12, seed 8675309
         * X-13420 Z4950: the middle 60% of the long shores within 0.9-1.8 blocks of a line, whatever the inner faults did -
         * the water stands against the outer ones). */
        double faultShift(double side, double s) {
            double n = 0.65 * wobble.value(s / 170.0 + 5.7 * side + salt, 17.0 - 2.0 * side)
                    + 0.35 * wobble.value(s / 70.0 - 3.1 * side + salt, 51.0 + side);
            return Math.min(FAULT_SHIFT, SHIFT_MAX / faults.half()) * (side < 0 ? faults.shiftL() : faults.shiftR()) * (0.5 + 0.5 * clamp(2.2 * n, -1, 1));
        }
        /** Distance of graben fault i from its shoulder line at arc s (blocks): faults are not ruled lines. */
        double faultPos(int i, double s) {
            return faults.half() * (faults.pos()[i] + faultShift(faults.side()[i], s)
                    + 0.035 * wobble.value(s / 260.0 + 7.1 * i + salt, 3.3 * faults.side()[i] - 41.0));
        }
        /** How far the graben lowers the ground at (delta, s): down each fault belt in scarps from its shoulder, and across
         * the floor between the inner faults from the drop of one side to that of the other (a tilted block). */
        double grabenDrop(double delta, double s) {
            Faults f = faults;
            double uL = f.half() + delta, uR = f.half() - delta, dL = 0, dR = 0, DL = 0, DR = 0;
            for (int i = 0; i < f.side().length; i++) {
                double t = faultThrow(i, s);
                if (t <= 0) continue;
                double p = faultPos(i, s), hw = 0.5 * f.w()[i];
                if (f.side()[i] < 0) { DL += t; dL += t * smooth(p - hw, p + hw, uL); }
                else { DR += t; dR += t * smooth(p - hw, p + hw, uR); }
            }
            double a = -f.half() + (f.innerL() + faultShift(-1, s)) * f.half(), b = f.half() - (f.innerR() + faultShift(1, s)) * f.half();
            double tt = b > a ? clamp((delta - a) / (b - a), 0, 1) : 0.5;
            return (dL - DL * tt) + (dR - DR * (1 - tt));
        }
        /** The scarp of a graben at (delta, s): {position across it (-0.5 top .. 0.5 foot, beyond: on its bench or its
         * apron), its throw there, its width} of the nearest fault, or null away from the fault belts. */
        double[] scarp(double delta, double s) {
            Faults f = faults;
            double[] best = null;
            double bd = Double.POSITIVE_INFINITY;
            for (int i = 0; i < f.side().length; i++) {
                double t = faultThrow(i, s);
                if (t < 2) continue;
                double u = f.side()[i] < 0 ? f.half() + delta : f.half() - delta, p = faultPos(i, s), w = f.w()[i];
                double rel = (u - p) / w;
                if (Math.abs(rel) < Math.abs(bd)) { bd = rel; best = new double[]{rel, t, w}; }
            }
            return best;
        }
    }
    /** Blocks beyond a crack's edge whose rim may crumble, and whose rock lines its walls; the largest wander of a crack. */
    public static final double RIM = 1.3, WALL_LINE = 1.5, CRACK_MEANDER = 1.8;

    private final long seed;
    private final GradientNoise province, flows, rubble, wobble, abundance, karst;

    public Landforms(long seed) {
        this.seed = seed;
        province = new GradientNoise(seed ^ 0x2545F4914F6CDD1DL);
        flows = new GradientNoise(seed ^ 0x4F1BBCDCBFA53E0BL);
        rubble = new GradientNoise(seed ^ 0x1B03738712FAD5C9L);
        wobble = new GradientNoise(seed ^ 0x68E31DA4B4F13C59L);
        abundance = new GradientNoise(seed ^ 0x3C6EF372FE94F82BL);
        karst = new GradientNoise(seed ^ 0x6A09E667F3BCC909L);
    }

    /** Regions of soluble rock (docs/underworld-ocean-1.0.md sections 3, 7): a slow field of about 1 km; above KARST the
     * rock is karst. The cave layer (UnderLayers: dripstone caves, karst water, the dry karst) and the ponors read this
     * one field, so a ponor never opens outside the karst its caves belong to. */
    public double karst(double x, double z) { return karst.fractal(x, z, 1000, 2); }
    public static final double KARST = 0.15;

    /** Kinds of {@link #abundance}. */
    static final int VOLCANOES = 1, CRATERS = 2, RIFTS = 3;
    /** Lowest abundance: the chance of a landform falls to this share of its base chance in the poorest regions. */
    public static final double MIN_ABUNDANCE = 0.3;
    /** Regional abundance of a kind of landform, MIN_ABUNDANCE..1 (user request 29.11: spread the chances at random, only
     * down from the present level): regions 15-30 km across where the kind is as common as its base chance, and others
     * where it is rarer - each kind its own map, so a volcanic region need not be a region of rifts. Median about 0.75. */
    public double abundance(double x, double z, int kind) {
        double n = abundance.fractal(x + kind * 91_337.0, z - kind * 57_731.0, 18000, 2);
        return MIN_ABUNDANCE + (1 - MIN_ABUNDANCE) * smooth(-0.30, 0.20, n);
    }

    /** Province weight 0..1 at (x, z): regions ~10-20 km across. */
    public double province(double x, double z) {
        double n = province.fractal(x, z, 14000, 2);
        return smooth(0.18, 0.34, n);
    }

    /** Position, chance and size of the candidate of a cell without the ground (the spacing rule compares these). */
    /** A volcano candidate before its ground is known; land says whether it also passes the land chance. */
    private record Raw(long cs, int x, int z, double w, double radius, double priority, boolean land) { }
    private Raw raw(int i, int j) {
        long cs = cellSeed(i, j, 0x7F4A7C15L);
        int x = (int) Math.floor((i + 0.2 + 0.6 * GradientNoise.unit(cs, 1, 0)) * VOLCANO_CELL);
        int z = (int) Math.floor((j + 0.2 + 0.6 * GradientNoise.unit(cs, 2, 0)) * VOLCANO_CELL);
        double w = province(x, z), p = (P_LONE + (P_PROVINCE - P_LONE) * w) * abundance(x, z, VOLCANOES), roll = GradientNoise.unit(cs, 3, 0);
        if (roll >= p * OCEAN_BOOST) return null;
        Volcano shape = shape(cs, x, z, w, Double.NaN);
        return new Raw(cs, x, z, w, shape == null ? 0 : shape.reach(), GradientNoise.unit(cs, 50, 0), roll < p);
    }

    /** Ocean volcanoes are this many times likelier per cell than land ones: hot spots build island chains and the sea
     * floor carries most of the volcanoes of a planet (the census of seed 31337 found 2 of 15 in the sea). */
    public static final double OCEAN_BOOST = 2.0;

    /** Whether a candidate stands at all: on land when it passed the land chance, or on the sea floor of the ocean band. */
    private static boolean placed(Raw r, Ground ground) {
        double base = ground.at(r.x, r.z);
        if (base >= MIN_BASE) return r.land;
        return base >= OCEAN_MIN && base <= OCEAN_MAX;
    }

    /** The volcano candidate of cell (i, j), or null. Placement uses the ground at the site. */
    public Volcano volcano(int i, int j, Ground ground) {
        Raw me = raw(i, j);
        if (me == null || !placed(me, ground)) return null;
        for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
            if (di == 0 && dj == 0) continue;
            Raw n = raw(i + di, j + dj);
            // Only a neighbour that really stands takes the place (a candidate in the coastal shallows or one that failed
            // the land chance does not).
            if (n != null && n.priority > me.priority && Math.hypot(n.x - me.x, n.z - me.z) < SPACING * (n.radius + me.radius)
                    && placed(n, ground)) return null;
        }
        Volcano v = shape(me.cs, me.x, me.z, me.w, ground.at(me.x, me.z));
        if (v != null) traceFlows(v, ground);
        return v;
    }

    /** Trace the lava flows of a volcano over the real ground (its cone over the base ground): 3-7 flows on an active
     * strato or shield cone, 2-5 old ones on a dormant one, 0-2 on an extinct one, none on calderas, cinder fields and
     * seamounts. On an active cone the first flow is the current one and one in four of the others is recent too; the
     * rest are older flows - dark rock without glow, snow lies on them high up (user's screenshot 29.11: five glowing
     * ribbons of one width radiating from the crater read as roads). The first flow spills over the crater rim; about
     * half of the others broke out of the flank (flank eruptions of Etna, hundreds of parasitic cones on its slopes) and
     * start at a small cone 12-50% of the radius down. Lengths follow the lava: andesite flows of a stratovolcano end on
     * its flanks or a little past its foot (0.35-1.1 radii), fluid basalt of a shield runs farther (0.5-1.5). */
    void traceFlows(Volcano v, Ground ground) {
        if (Double.isNaN(v.base) || v.kind == Kind.CALDERA || v.kind == Kind.CINDER) return;
        if (v.ocean && v.base + v.height <= SEA + 2) return;
        boolean active = v.active();
        long cs = v.seed;
        // An extinct cone keeps few of its old flows in the relief (0-2, buried and worn by its own debris).
        int count = active ? 3 + (int) (GradientNoise.unit(cs, 93, 0) * 5)
                : v.stage == Stage.EXTINCT ? (int) (GradientNoise.unit(cs, 93, 0) * 3) : 2 + (int) (GradientNoise.unit(cs, 93, 0) * 4);
        boolean shield = v.kind == Kind.SHIELD;
        List<Flow> flows = new ArrayList<>();
        double reach = 0;
        for (int k = 0; k < count; k++) {
            double a = GradientNoise.unit(cs, 94 + k, 0) * 2 * Math.PI;
            boolean fresh = active && (k == 0 || GradientNoise.unit(cs, 94 + k, 5) < 0.25);
            double vent = k > 0 && GradientNoise.unit(cs, 94 + k, 6) < (shield ? 0.6 : 0.5) ? 0.12 + 0.38 * GradientNoise.unit(cs, 94 + k, 7) : 0;
            // A live flow is still on its way: shorter than the old flows that ran their course (the flows of Etna in 2021
            // and of Klyuchevskaya in 2020-2021 ran 4-5 km on cones of 15-20 km: a fifth to a half of the radius).
            double reachShare = shield ? 0.5 + 1.0 * GradientNoise.unit(cs, 94 + k, 1) : 0.35 + 0.75 * GradientNoise.unit(cs, 94 + k, 1);
            double len = Math.min(FLOW_MAX, v.radius * reachShare * (fresh ? 0.55 : 1) * (1 - 0.5 * vent));
            // Old flows of an active cone are decades to centuries old, a dormant cone's centuries to millennia.
            double age = fresh ? 0 : active ? 0.35 + 0.6 * GradientNoise.unit(cs, 94 + k, 9)
                    : v.stage == Stage.DORMANT ? 0.7 + 0.3 * GradientNoise.unit(cs, 94 + k, 9) : 1;
            double w0 = (shield ? 7 : 5) + 6 * GradientNoise.unit(cs, 94 + k, 2);
            double t0 = ((shield ? 3 : 5) + 4 * GradientNoise.unit(cs, 94 + k, 3)) * (active ? 1 : v.stage == Stage.EXTINCT ? 0.5 : 0.7);
            // The vent cone: a scoria cone of 5-16 blocks (lower on an extinct volcano), about six heights across.
            double ventH = vent <= 0 ? 0 : clamp(0.07 * v.height, 5, 12) * (0.7 + 0.6 * GradientNoise.unit(cs, 94 + k, 8))
                    * (v.stage == Stage.EXTINCT ? 0.7 : 1);
            Flow f = traceFlow(v, ground, a, len, w0, t0, fresh, vent, ventH, age);
            if (f == null) continue;
            flows.add(f);
            reach = Math.max(reach, f.reachFrom(v.x, v.z));
        }
        v.lavaFlows = flows.toArray(NO_FLOWS);
        v.flowReach = reach;
    }

    /** One flow from the crater rim at angle a, down the steepest slope of the cone and the ground beyond (with some
     * inertia), until its length is used up, the ground is flat for three steps, it would have to climb (it ponds), or it
     * reaches the sea. Half-width w0 and thickness t0 on flat ground; on a steep slope 0.6 w0 and 0.6 t0. */
    Flow traceFlow(Volcano v, Ground ground, double a, double len, double w0, double t0, boolean fresh) {
        return traceFlow(v, ground, a, len, w0, t0, fresh, 0, 0, fresh ? 0 : 1);
    }
    /** A flow as above; from a flank vent at radial share vent (0: over the crater rim) with a vent cone ventH high. */
    Flow traceFlow(Volcano v, Ground ground, double a, double len, double w0, double t0, boolean fresh, double vent, double ventH, double age) {
        double r0 = vent > 0 ? vent * v.radius : Math.max(6, v.craterR * 1.1);
        double x = v.x + Math.cos(a) * r0, z = v.z + Math.sin(a) * r0, dx = Math.cos(a), dz = Math.sin(a), s = 0;
        ArrayList<double[]> pts = new ArrayList<>();
        int flat = 0;
        for (int step = 0; step <= (int) (FLOW_MAX / FLOW_STEP) + 2; step++) {
            double hc = flowGround(v, ground, x, z);
            if (hc < SEA + 1) break;
            double gx = (flowGround(v, ground, x + FLOW_PROBE, z) - flowGround(v, ground, x - FLOW_PROBE, z)) / (2 * FLOW_PROBE);
            double gz = (flowGround(v, ground, x, z + FLOW_PROBE) - flowGround(v, ground, x, z - FLOW_PROBE)) / (2 * FLOW_PROBE);
            double g = Math.hypot(gx, gz);
            pts.add(new double[]{x, z, s, hc, g, dx, dz});
            if (s >= len) break;
            if (g < 0.004) { if (++flat >= 3) break; } else flat = 0;
            double nx = g > 1e-6 ? -gx / g : dx, nz = g > 1e-6 ? -gz / g : dz;
            // A flow wanders off the fall line round small obstacles and its own levees on gentle ground (sinuosity of
            // real flows about 1.05-1.3): the heading turns across the slope by a slowly varying share. On the steep cone
            // gravity holds it to the fall line (a flow lying across a steep slope also dammed the rills above it).
            double wander = 0.4 * v.flows.value(s / 64.0 + a * 7.3 + 3.1, a * 2.9 - 4.4) * (1 - smooth(0.06, 0.25, g));
            double mx = 0.55 * dx + 0.45 * nx - wander * dz, mz = 0.55 * dz + 0.45 * nz + wander * dx, ml = Math.hypot(mx, mz);
            if (ml < 1e-6) break;
            dx = mx / ml; dz = mz / ml;
            double x2 = x + dx * FLOW_STEP, z2 = z + dz * FLOW_STEP, h2 = flowGround(v, ground, x2, z2);
            if (h2 > hc + 0.5) {
                // Carried across a valley floor and up its far side: turn down the valley - the lowest of the directions
                // up to 90 degrees either way - and stop only in a hollow (the flow ponds there). Stopping at the first
                // climb left every flow at the axis of the first valley it met.
                double bx = dx, bz = dz;
                for (double turn : TURNS) {
                    double cx = dx * Math.cos(turn) - dz * Math.sin(turn), cz = dx * Math.sin(turn) + dz * Math.cos(turn);
                    double hh = flowGround(v, ground, x + cx * FLOW_STEP, z + cz * FLOW_STEP);
                    if (hh < h2) { h2 = hh; bx = cx; bz = cz; }
                }
                if (h2 > hc + 0.5) break;
                dx = bx; dz = bz; x2 = x + dx * FLOW_STEP; z2 = z + dz * FLOW_STEP;
            }
            x = x2; z = z2; s += FLOW_STEP;
        }
        int n = pts.size();
        if (n < 4) return null;
        double[] px = new double[n], pz = new double[n], ps = new double[n], zc = new double[n], w = new double[n], t = new double[n];
        for (int i = 0; i < n; i++) {
            double[] p = pts.get(i), q = pts.get(Math.min(n - 1, i + 1)), o = pts.get(Math.max(0, i - 1));
            // The slope along the flow's own path: on the floor of a V-shaped valley it is the gentle fall of the floor,
            // not the steep sides (the walls hold the flow, max(ground, surface)).
            double along = i + 1 < n ? (p[3] - q[3]) / Math.max(1, q[2] - p[2]) : (o[3] - p[3]) / Math.max(1, p[2] - o[2]);
            double flatness = 1 - smooth(0.02, 0.12, Math.max(0, along)), start = smooth(0, 24, p[2]);
            px[i] = p[0]; pz[i] = p[1]; ps[i] = p[2]; zc[i] = p[3];
            // The edge wanders along the flow (a constant ribbon read as a road).
            double wobble = 1 + 0.4 * v.flows.value(p[2] / 37.0 + a * 13.7, a * 3.1 + 5.5);
            w[i] = Math.max(2.5, w0 * (0.9 + 3.1 * flatness * flatness) * (0.4 + 0.6 * start) * wobble);
            t[i] = t0 * (0.6 + 0.4 * flatness) * start;
        }
        // The snout: a lobe stretched ahead of the flow, its outline wandering.
        double[] last = pts.get(n - 1);
        double sr = 1.3 * w[n - 1] + 4;
        Lobe snout = new Lobe(px[n - 1], pz[n - 1], last[5], last[6], 1.4 * sr, 0.7 * sr, sr, sr, 1.15 * t[n - 1], zc[n - 1],
                2, 0.25, 1, Double.doubleToLongBits(a), v.flows);
        // The valley entry: the flow turns by 40 degrees or more within three steps onto ground that is clearly gentler
        // along its way. There it spread up and down the valley floor and filled it from side to side: a dam, if both sides
        // of the valley rise above its crest within DAM_REACH blocks (on an open slope there is none).
        Lobe dam = null;
        for (int i = 2; i + 2 < n && dam == null; i++) {
            double[] before = pts.get(i - 2), after = pts.get(i + 1);
            double turn = before[5] * after[5] + before[6] * after[6];
            double fa = 1 - smooth(0.02, 0.12, Math.max(0, (before[3] - pts.get(i - 1)[3]) / FLOW_STEP));
            double fb = 1 - smooth(0.02, 0.12, Math.max(0, (pts.get(i)[3] - after[3]) / FLOW_STEP));
            if (!(turn < Math.cos(Math.toRadians(40)) && fb - fa >= 0.3 && ps[i] > 40)) continue;
            // Only off the cone: its gullies drain nothing but the cone itself (12 dams in cone gullies on seed
            // -77777123, none with a lake behind); a river valley of the land round it does.
            if (Math.hypot(px[i] - v.x, pz[i] - v.z) < DAM_OFF_CONE * v.radius) continue;
            // A valley the water runs through, not the floor of a basin: the flow goes on down the valley for eight steps
            // and more and falls half a block or more on the way. On the floor of a closed basin the flow stops, and a
            // "dam" there only filled part of the old lake basin (seed -77777123: three dams, all at existing lakes).
            if (i + 8 >= n || zc[i] - zc[i + 8] < 0.5) continue;
            double[] down = pts.get(i + 2);
            double ux = down[5], uz = down[6], crestT = Math.max(4, 1.1 * t[i]), crest = zc[i] + crestT;
            double[] sides = new double[2];
            boolean closed = true;
            for (int side = 0; side < 2 && closed; side++) {
                double nx = side == 0 ? -uz : uz, nz = side == 0 ? ux : -ux, d = 4;
                while (d <= DAM_REACH && flowGround(v, ground, px[i] + nx * d, pz[i] + nz * d) < crest - 0.5) d += 4;
                if (d > DAM_REACH) closed = false;
                sides[side] = d + 6;
            }
            if (!closed) continue;
            double along = 0.6 * w[i] + 6;
            dam = new Lobe(px[i], pz[i], ux, uz, along, along, sides[0], sides[1], crestT, zc[i], 4, 0, ps[i] / Math.max(1, ps[n - 1]),
                    Double.doubleToLongBits(a) ^ 0x5DEECE66DL, v.flows);
        }
        double ventR = ventH <= 0 ? 0 : ventH * (2.8 + 0.8 * GradientNoise.unit(v.seed ^ Double.doubleToLongBits(a), 62, 1));
        return new Flow(px, pz, ps, zc, w, t, fresh, snout, dam, ventH, ventR, age);
    }
    private double flowGround(Volcano v, Ground ground, double x, double z) {
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
        return volcano(v, ix, iz, ground.at(ix, iz), v.base, false);
    }

    /** The volcano of a candidate: the land shapes, or (base on the sea floor) an island or a seamount. A NaN base gives
     * the land shape for the spacing rule. */
    private Volcano shape(long cs, int x, int z, double w, double base) {
        double k = GradientNoise.unit(cs, 4, 0), u1 = GradientNoise.unit(cs, 5, 0), u2 = GradientNoise.unit(cs, 6, 0);
        boolean ocean = base < MIN_BASE;
        // Lone volcanoes outside the provinces are smaller.
        double scale = 0.65 + 0.35 * w;
        Kind kind = ocean ? (k < 0.55 ? Kind.STRATO : k < 0.90 ? Kind.SHIELD : Kind.CINDER)
                : k < 0.50 ? Kind.STRATO : k < 0.70 ? Kind.SHIELD : k < 0.88 ? Kind.CALDERA : Kind.CINDER;
        boolean active = kind != Kind.CALDERA && GradientNoise.unit(cs, 91, 7) < P_ACTIVE;
        Stage stage = active ? Stage.ACTIVE : GradientNoise.unit(cs, 95, 7) < P_EXTINCT ? Stage.EXTINCT : Stage.DORMANT;
        // Height after erosion (the footprint stays: an eroded cone spreads its debris rather than shrinking): an active
        // cone keeps its full height, a dormant one a little less, an extinct one 0.55-0.80 of it (stratovolcanoes),
        // 0.78-0.88 (shields - their gentle slopes erode slowly), 0.6 (cinder cones, from H/W about 0.11 to 0.06).
        double worn = GradientNoise.unit(cs, 96, 7);
        double[][] none = {new double[0], new double[0], new double[0], new double[0]};
        if (ocean && kind != Kind.CINDER) {
            // An island (two in three) rises 15-105 blocks above the sea; a seamount stays 6+ blocks below it.
            boolean island = GradientNoise.unit(cs, 10, 0) < 0.65;
            double h = island ? SEA + 15 + 90 * u1 * scale - base : (SEA - 6 - base) * (0.55 + 0.4 * u1);
            if (h < 15) return null;
            if (kind == Kind.STRATO) {
                double r = Math.min(h * (4.2 + 1.2 * u2), OCEAN_R_MAX);
                double cr = clamp(0.055 * r, 18, 50), cd = clamp(0.3 * cr + 5, 10, 26);
                return new Volcano(x, z, kind, worn(h, stage, kind, worn), r, cr, craterFill(cd, stage), cs, none, true, stage, flows, base);
            }
            double r = Math.min(h * (14 + 6 * u2), OCEAN_R_MAX), cr = clamp(0.06 * r, 30, 90), cd = clamp(0.18 * cr, 8, 20);
            return new Volcano(x, z, kind, worn(h, stage, kind, worn), r, cr, craterFill(cd, stage), cs, none, true, stage, flows, base);
        }
        switch (kind) {
            case STRATO: {
                double h = (100 + 100 * u1) * scale;
                // The rare giant (about one stratovolcano in eight) stands a little above the usual summits.
                if (u2 > 0.88) h = Math.max(h, 190 + 25 * GradientNoise.unit(cs, 7, 0));
                double r = h * (4.8 + 1.2 * u2);
                double cr = clamp(0.055 * r, 22, 55), cd = clamp(0.3 * cr + 6, 12, 30);
                return new Volcano(x, z, kind, worn(h, stage, kind, worn), r, cr, craterFill(cd, stage), cs, none, false, stage, flows, base);
            }
            case SHIELD: {
                double h = (35 + 45 * u1) * scale, r = h * (18 + 6 * u2);
                double cr = clamp(0.06 * r, 40, 100), cd = clamp(0.18 * cr, 10, 22);
                return new Volcano(x, z, kind, worn(h, stage, kind, worn), r, cr, craterFill(cd, stage), cs, none, false, stage, flows, base);
            }
            case CALDERA: {
                double rim = (55 + 60 * u1) * scale, cr = 150 + 200 * u2, r = cr + rim * 7;
                double floorDepth = clamp(rim * (0.7 + 0.35 * GradientNoise.unit(cs, 8, 0)), 35, 110);
                // An extinct caldera: a lower, worn ring and a floor half filled with lake and slope sediment.
                if (stage == Stage.EXTINCT) { rim *= 0.8 + 0.1 * worn; floorDepth *= 0.65; }
                return new Volcano(x, z, kind, rim, r, cr, floorDepth, cs, none, false, stage, flows, base);
            }
            default: {
                int n = 5 + (int) (GradientNoise.unit(cs, 9, 0) * 5);
                double[][] cones = new double[4][n];
                double hs = ocean ? Math.max(0.5, Math.min(1.6, (SEA + 8 - base) / 30.0)) : 1;
                for (int c = 0; c < n; c++) {
                    double a = GradientNoise.unit(cs, 20 + c, 1) * 2 * Math.PI, d = 80 + 560 * Math.sqrt(GradientNoise.unit(cs, 20 + c, 2));
                    double h = (15 + 30 * GradientNoise.unit(cs, 20 + c, 3)) * (0.75 + 0.25 * scale) * hs;
                    cones[0][c] = x + Math.cos(a) * d; cones[1][c] = z + Math.sin(a) * d; cones[3][c] = h * (3.0 + 0.8 * GradientNoise.unit(cs, 20 + c, 4));
                    // The cones of a field differ in age too: each its own share of the field's wear.
                    cones[2][c] = worn(h, stage, kind, Math.min(1, worn + 0.4 * GradientNoise.unit(cs, 20 + c, 5)));
                }
                return new Volcano(x, z, kind, 0, 0, 0, 0, cs, cones, ocean, stage, flows, base);
            }
        }
    }

    /** Height of a cone after the wear of its stage (wear 0..1 picks within the extinct range). */
    static double worn(double h, Stage stage, Kind kind, double wear) {
        if (stage == Stage.ACTIVE) return h;
        if (stage == Stage.DORMANT) return h * (kind == Kind.SHIELD ? 0.96 : 0.92);
        return h * switch (kind) {
            case STRATO -> 0.80 - 0.25 * wear;
            case SHIELD -> 0.88 - 0.10 * wear;
            case CINDER -> 0.72 - 0.20 * wear;
            default -> 1.0;
        };
    }
    /** Depth of a summit crater after its stage: a dormant crater is partly filled by collapse and tephra, an extinct one
     * mostly (a shallow hollow, often breached). */
    static double craterFill(double depth, Stage stage) {
        return stage == Stage.ACTIVE ? depth : stage == Stage.DORMANT ? depth * 0.7 : depth * 0.35;
    }

    /** Blocks between the reach of a crater and the land form of a volcano. */
    static final double CRATER_VOLCANO_GAP = 64;
    /** The impact crater candidate of cell (i, j), or null. */
    public Crater crater(int i, int j, Ground ground) {
        long cs = cellSeed(i, j, 0x1F83D9ABL);
        int x = (int) Math.floor((i + 0.15 + 0.7 * GradientNoise.unit(cs, 2, 1)) * CRATER_CELL);
        int z = (int) Math.floor((j + 0.15 + 0.7 * GradientNoise.unit(cs, 3, 1)) * CRATER_CELL);
        if (GradientNoise.unit(cs, 1, 1) >= P_CRATER * abundance(x, z, CRATERS)) return null;
        double base = ground.at(x, z);
        if (!(base >= CRATER_MIN_BASE)) return null;
        double s = GradientNoise.unit(cs, 4, 1);
        double r = s < 0.70 ? 35 + 55 * GradientNoise.unit(cs, 5, 1) : s < 0.95 ? 90 + 90 * GradientNoise.unit(cs, 5, 1) : 180 + 200 * GradientNoise.unit(cs, 5, 1);
        // No crater on a volcano (audit 01.12 B-2, seed 656023301501852 X9116 Z-19209): the bowl is cut at a level under
        // the ground before the cone and scooped the flank of a caldera from Y150 down to Y75. Any volcano candidate that
        // stands within the crater's reach keeps it off (the chance only falls). A candidate's radius is that of its land
        // form without flows; the cells two away cover the widest shields.
        int vi = Math.floorDiv(x, VOLCANO_CELL), vj = Math.floorDiv(z, VOLCANO_CELL);
        for (int dj = -2; dj <= 2; dj++) for (int di = -2; di <= 2; di++) {
            Raw v = raw(vi + di, vj + dj);
            if (v != null && Math.hypot(v.x - x, v.z - z) < v.radius + 3.3 * r + CRATER_VOLCANO_GAP && placed(v, ground)) return null;
        }
        // Every crater is a simple bowl: on Earth a central peak and terraces appear only above 2-6 km across (the
        // simple-to-complex transition; Melosh 1989), far larger than the 70-760 blocks here.
        boolean complex = false;
        double a = GradientNoise.unit(cs, 6, 1);
        Age age = a < FRESH_SHARE ? Age.FRESH : a < FRESH_SHARE + OLD_SHARE ? Age.OLD : Age.ANCIENT;
        // Rim-to-floor depth a fifth of the diameter (Pike 1977), the rim 4% of it above the plain; the largest are held
        // to 60 blocks (their floor is the flat top of the breccia lens and fill).
        double depth = 0.2 * 2 * r, rim = 0.045 * 2 * r;
        depth = Math.min(depth, 60);
        rim = Math.min(rim, 16);
        if (age == Age.OLD) { depth *= 0.55; rim *= 0.55; }
        else if (age == Age.ANCIENT) { depth *= 0.22; rim *= 0.35; }
        return new Crater(x, z, r, depth, rim, age, complex, ground);
    }

    /** The rift candidate of cell (i, j) tested on the base ground alone (tests and tools). */
    public Rift rift(int i, int j, Ground ground) { return rift(i, j, ground, null); }

    /** The rift candidate of cell (i, j), or null. Its floor is measured on the ground along its line; the land test
     * reads the ground with the volcanoes and craters of the cache (null: the base ground alone). The candidate, its
     * chance and its land test are those of 26.11; the kind only reshapes a rift that passed them (user request 02.12:
     * the kinds share the old chance, none is added). */
    public Rift rift(int i, int j, Ground ground, SiteCache cache) {
        long cs = cellSeed(i, j, 0x3C79AC49L);
        int x = (int) Math.floor((i + 0.2 + 0.6 * GradientNoise.unit(cs, 1, 2)) * RIFT_CELL);
        int z = (int) Math.floor((j + 0.2 + 0.6 * GradientNoise.unit(cs, 2, 2)) * RIFT_CELL);
        double chanceRoll = GradientNoise.unit(cs, 3, 2), plenty = abundance(x, z, RIFTS);
        if (chanceRoll >= P_RIFT_HIGH * plenty) return null;
        double base = ground.at(x, z);
        if (!(base >= RIFT_LAND)) return null;
        if (chanceRoll >= (P_RIFT_LOW + (P_RIFT_HIGH - P_RIFT_LOW) * smooth(90, 160, base)) * plenty) return null;
        double u1 = GradientNoise.unit(cs, 4, 2), u2 = GradientNoise.unit(cs, 5, 2), u3 = GradientNoise.unit(cs, 6, 2);
        // Most rifts are short and shallow, a few are long and very deep.
        double planned = 300 + 2700 * Math.pow(u1, 1.7);
        double widthPlanned = clamp(10 + 0.009 * planned * (0.6 + 0.8 * u3), 10, 38);
        double angle = GradientNoise.unit(cs, 7, 2) * Math.PI;
        // A bent line: short segments (~200 blocks) wandering sideways and a bow over the whole length - a straight
        // 2 km fissure read as a canal (seed 31337 X-4098 Z-6901).
        int segments = 4 + (int) (planned / 220);
        double ca = Math.cos(angle), sa = Math.sin(angle), segment = planned / segments;
        double bow = (GradientNoise.unit(cs, 8, 2) - 0.5) * 0.22 * planned;
        double[] px = new double[segments + 1], pz = new double[segments + 1];
        double walk = 0;
        for (int k = 0; k <= segments; k++) {
            double along = -planned / 2 + k * segment, t = 2 * along / planned;
            if (k > 0 && k < segments) walk += (GradientNoise.unit(cs, 20 + k, 2) - 0.5) * 0.6 * segment;
            double lateral = walk + bow * (1 - t * t);
            px[k] = x + ca * along - sa * lateral;
            pz[k] = z + sa * along + ca * lateral;
        }
        // The rift stays on land: it ends two steps before the line or ground beside it comes down to the sea (a rift
        // floor below the sea level next to the sea was the sea - seed 31337: a straight water channel 2 km long).
        // The ground beside it is tested out to 60 blocks from its edge, with the volcanoes and craters on it: the open
        // air of a rift is dry, the native fill makes any other ground below the sea level sea water, and where the two
        // met a wall of water stood over the rift (audit 26.11 Opus N-1: a crater bowl at Y23 filled to Y62 on both
        // sides of a rift, seed 248163264 X-6870 Z5505; lowland and a saddle below the sea 8-24 blocks from its walls,
        // seeds 248163264 X2830 Z-8340, 902194 X-7672 Z-10610, -98765432 X11042 Z9938).
        Rift probe = new Rift(x, z, px, pz, 0, widthPlanned, new double[]{0, 0}, cs, wobble);
        double total = probe.length;
        int m = (int) Math.ceil(total / RIFT_STEP) + 1, mid = (int) Math.round(total / 2 / RIFT_STEP);
        boolean[] land = new boolean[m];
        for (int k = 0; k < m; k++) {
            double s = Math.min(total, k * RIFT_STEP);
            double[] p = probe.pointAt(s), q = probe.pointAt(Math.min(total, s + 1));
            double tx = q[0] - p[0], tz = q[1] - p[1], tl = Math.max(1e-6, Math.hypot(tx, tz));
            boolean ok = siteGround((int) Math.floor(p[0]), (int) Math.floor(p[1]), ground, cache) >= RIFT_LAND;
            for (int o = 0; o < RIFT_SIDES.length && ok; o++) {
                double side = widthPlanned / 2 + RIFT_SIDES[o], nx = -tz / tl * side, nz = tx / tl * side;
                ok = siteGround((int) Math.floor(p[0] + nx), (int) Math.floor(p[1] + nz), ground, cache) >= SEA + 1
                        && siteGround((int) Math.floor(p[0] - nx), (int) Math.floor(p[1] - nz), ground, cache) >= SEA + 1;
            }
            land[k] = ok;
        }
        if (!land[mid]) return null;
        int a = mid, b = mid;
        while (a > 0 && land[a - 1]) a--;
        while (b < m - 1 && land[b + 1]) b++;
        double s0 = a == 0 ? 0 : (a + 2) * RIFT_STEP, s1 = b == m - 1 ? total : (b - 2) * RIFT_STEP;
        // The ground beyond each end, too: low ground past the end of a rift stood as sea water at Y62 beside its dry
        // tip (seed 248163264 X2880 Z-8365). An end moves in a step at a time until the ground ahead of it is land.
        for (int guard = 0; guard < 96 && s1 - s0 >= 300; guard++) {
            boolean okA = tipLand(probe, s0, -1, widthPlanned, ground, cache), okB = tipLand(probe, s1, 1, widthPlanned, ground, cache);
            if (okA && okB) break;
            if (!okA) s0 += RIFT_STEP;
            if (!okB) s1 -= RIFT_STEP;
        }
        if (s1 - s0 < 300) return null;
        if (s0 > 0 || s1 < total) {
            // The part of the line between s0 and s1.
            List<double[]> kept = new ArrayList<>();
            kept.add(probe.pointAt(s0));
            for (int k = 1; k < px.length - 1; k++) if (probe.ps[k] > s0 && probe.ps[k] < s1) kept.add(new double[]{px[k], pz[k]});
            kept.add(probe.pointAt(s1));
            px = new double[kept.size()]; pz = new double[kept.size()];
            for (int k = 0; k < kept.size(); k++) { px[k] = kept.get(k)[0]; pz[k] = kept.get(k)[1]; }
            probe = new Rift(x, z, px, pz, 0, widthPlanned, new double[]{0, 0}, cs, wobble);
            total = probe.length;
        }
        double length = total;
        double depth = clamp(18 + 0.055 * length * (0.6 + 0.8 * u2), 18, RIFT_DEPTH_MAX);
        double width = clamp(10 + 0.009 * length * (0.6 + 0.8 * u3), 10, 38);
        int n = (int) Math.ceil(total / RIFT_STEP) + 1;
        double[] g = new double[n];
        for (int k = 0; k < n; k++) {
            double[] p = probe.pointAt(Math.min(total, k * RIFT_STEP));
            g[k] = ground.at((int) Math.floor(p[0]), (int) Math.floor(p[1]));
        }
        // The kind of this rift (user request 02.12). A fissure needs a dry plateau or a lava field: an arid climate (the
        // escarpment aridity of the site) or a volcanic province, and a stretch of its line over ground well above the
        // sea without a mountain on it. A graben needs a long stretch over upland ground without a mountain on it. A rift
        // line runs from the low ground over hills and ranges, so the kind takes the longest such stretch of it. Elsewhere,
        // and where a kind's own test fails, a gorge (the whole line).
        double kindRoll = GradientNoise.unit(cs, 60, 2), grabenRoll = GradientNoise.unit(cs, 61, 2);
        double[] low = new double[n];
        for (int k = 0; k < n; k++) {
            double l = Double.POSITIVE_INFINITY;
            for (int q = Math.max(0, k - 12); q <= Math.min(n - 1, k + 12); q++) l = Math.min(l, g[q]);
            low[k] = l;
        }
        boolean volcanicSite = province(x, z) >= FISSURE_PROVINCE;
        boolean drySite = cache != null && cache.aridity(x, z) >= FISSURE_ARID;
        Rift kind = null;
        if ((volcanicSite || drySite) && kindRoll < P_FISSURE) {
            // Not down a valley (where the rivers run and the crack would stay shut by the water) and not on the edifice of
            // a volcano (its rock has no fissure of this kind; the crack is shut there too, crackGround).
            boolean[] ok = new boolean[n];
            for (int k = 0; k < n; k++) {
                ok[k] = g[k] >= FISSURE_LAND && g[k] - low[k] <= FISSURE_RELIEF;
                if (!ok[k]) continue;
                double s = Math.min(total, k * RIFT_STEP);
                double[] p = probe.pointAt(s), nrm = probe.normalAt(s);
                double sides = Math.min(ground.at((int) Math.floor(p[0] + nrm[0] * FISSURE_VALLEY), (int) Math.floor(p[1] + nrm[1] * FISSURE_VALLEY)),
                        ground.at((int) Math.floor(p[0] - nrm[0] * FISSURE_VALLEY), (int) Math.floor(p[1] - nrm[1] * FISSURE_VALLEY)));
                ok[k] = sides - g[k] < FISSURE_VALLEY_DEPTH && (cache == null || volcanicGroundAt((int) Math.floor(p[0]), (int) Math.floor(p[1]), ground, cache) < 0.3);
            }
            int[] st = stretch(ok);
            if ((st[1] - st[0]) * RIFT_STEP >= FISSURE_MIN_LENGTH)
                kind = buildFissure(x, z, cs, smoothLine(subLine(probe, st[0] * RIFT_STEP, Math.min(total, st[1] * RIFT_STEP))), ground, volcanicSite);
        }
        if (kind == null && grabenRoll < P_GRABEN) {
            boolean[] ok = new boolean[n];
            for (int k = 0; k < n; k++) ok[k] = low[k] >= GRABEN_LAND && g[k] - low[k] <= GRABEN_RELIEF;
            int[] st = stretch(ok);
            if ((st[1] - st[0]) * RIFT_STEP >= GRABEN_MIN_LENGTH)
                kind = buildGraben(x, z, cs, smoothLine(subLine(probe, st[0] * RIFT_STEP, Math.min(total, st[1] * RIFT_STEP))), ground);
        }
        if (kind != null) return kind;
        return buildGorge(x, z, cs, px, pz, probe, total, depth, width, g, ground, cache);
    }
    /** Share of volcanic rock at (x, z) from the volcanoes alone (volcanicGround; the rifts of the cache are not asked: a
     * rift's own placement reads it). */
    double volcanicGroundAt(int x, int z, Ground ground, SiteCache cache) {
        List<Object> vs = new ArrayList<>(2);
        int vi = Math.floorDiv(x, VOLCANO_CELL), vj = Math.floorDiv(z, VOLCANO_CELL);
        for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
            Volcano v = cache.volcano(vi + di, vj + dj, this, ground);
            if (v != null && Math.hypot(x - v.x, z - v.z) < v.reach() * 1.2) vs.add(v);
        }
        return vs.isEmpty() ? 0 : volcanicGround(vs, x, z);
    }
    /** The longest run of true samples: {first, last}. */
    static int[] stretch(boolean[] ok) {
        int best = -1, bestEnd = -1, run = 0;
        for (int k = 0; k < ok.length; k++) {
            run = ok[k] ? run + 1 : 0;
            if (run > best) { best = run; bestEnd = k; }
        }
        return best <= 0 ? new int[]{0, 0} : new int[]{bestEnd - best + 1, bestEnd};
    }
    /** The vertices of a line between arcs a and b (its ends interpolated). */
    static double[][] subLine(Rift line, double a, double b) {
        List<double[]> kept = new ArrayList<>();
        kept.add(line.pointAt(a));
        for (int k = 1; k < line.px.length - 1; k++) if (line.ps[k] > a && line.ps[k] < b) kept.add(new double[]{line.px[k], line.pz[k]});
        kept.add(line.pointAt(b));
        double[] px = new double[kept.size()], pz = new double[kept.size()];
        for (int k = 0; k < kept.size(); k++) { px[k] = kept.get(k)[0]; pz[k] = kept.get(k)[1]; }
        return new double[][]{px, pz};
    }

    /** The gorge of a rift that passed its tests (the rift of 26.11): its floor, the en echelon segments of its cut and
     * the cracks at its ends. */
    private Rift buildGorge(int x, int z, long cs, double[] px, double[] pz, Rift probe, double total, double depth, double width,
                       double[] g, Ground ground, SiteCache cache) {
        int n = g.length;
        // Floor: the low ground along the line (a running minimum over ~200 blocks) minus the depth, which tapers to
        // nothing at the ends; never below RIFT_FLOOR_MIN. Through a mountain the floor stays well below the crest: the
        // rift splits the mountain. Over high ground the floor keeps a share of its height above the low ground (user
        // request 02.12: shallower on slopes - a cut 120 blocks deep through every hill read as a canal, audit 01.12).
        int window = 12;
        double keep = 0.3 + 0.25 * GradientNoise.unit(cs, 49, 2);
        // Floor relief of this rift (each rift its own: user request 29.11): the size of its fault blocks, the height of
        // the steps between them, their tilt along and across, its collapse pits.
        double blockLen = 40 + 130 * GradientNoise.unit(cs, 40, 2), stepAmp = depth * (0.10 + 0.26 * GradientNoise.unit(cs, 41, 2));
        double tiltAmp = depth * 0.28 * GradientNoise.unit(cs, 42, 2), latAmp = 1.5 + 6 * GradientNoise.unit(cs, 43, 2);
        double[] floor = new double[n];
        for (int k = 0; k < n; k++) {
            double low = Double.POSITIVE_INFINITY;
            for (int q = Math.max(0, k - window); q <= Math.min(n - 1, k + window); q++) low = Math.min(low, g[q]);
            double t = Math.sin(Math.PI * Math.min(1, k * RIFT_STEP / total));
            double d = depth * Math.pow(t, 0.7) * (0.85 + 0.3 * wobble.value(k * RIFT_STEP / 160.0, 3.5 + (cs & 7)));
            // Room for the relief below the base floor above the floor limit: a deep rift on low ground lay flat on the
            // limit for kilometres (seed 31337 X-4119 Z-6888: Y8 over 1.4 km).
            d = Math.min(d, Math.max(0, low - RIFT_FLOOR_MIN - 0.55 * (stepAmp + tiltAmp) * t));
            floor[k] = Math.max(RIFT_FLOOR_MIN, Math.min(g[k] - 2, low - d + keep * Math.max(0, g[k] - low)));
            if (t < 0.02) floor[k] = Math.max(floor[k], g[k] - 2);
        }
        double[] smooth = floor.clone();
        for (int k = 1; k + 1 < n; k++) smooth[k] = (floor[k - 1] + 2 * floor[k] + floor[k + 1]) / 4;
        // Fault blocks along the line: lengths 0.5-1.5 of the rift's block length, each its own level (a step up or down
        // from its neighbour), tilt along it and across it (the master fault on one side; the side flips between some
        // blocks, as the polarity of half-grabens alternates along a rift).
        List<double[]> blocks = new ArrayList<>();
        double sAt = 0, latSide = GradientNoise.unit(cs, 44, 2) < 0.5 ? -1 : 1;
        for (int k = 0; sAt < total && k < 400; k++) {
            double len = blockLen * (0.5 + GradientNoise.unit(cs, 300 + k, 2));
            if (GradientNoise.unit(cs, 1300 + k, 2) < 0.3) latSide = -latSide;
            blocks.add(new double[]{sAt, stepAmp * (2 * GradientNoise.unit(cs, 700 + k, 2) - 1), tiltAmp * (2 * GradientNoise.unit(cs, 1000 + k, 2) - 1),
                    latSide * latAmp * (0.4 + 0.6 * GradientNoise.unit(cs, 1600 + k, 2))});
            sAt += len;
        }
        double[] segS = new double[blocks.size() + 1], segOff = new double[blocks.size()], segTilt = new double[blocks.size()], segLat = new double[blocks.size()];
        for (int k = 0; k < blocks.size(); k++) { double[] blk = blocks.get(k); segS[k] = blk[0]; segOff[k] = blk[1]; segTilt[k] = blk[2]; segLat[k] = blk[3]; }
        segS[blocks.size()] = Math.max(total, sAt);
        // Collapse pits: up to about four per kilometre on some rifts, none on others.
        int pits = (int) (total / 1000.0 * 4.5 * Math.pow(GradientNoise.unit(cs, 45, 2), 1.5));
        double[] pitS = new double[pits], pitL = new double[pits], pitD = new double[pits];
        for (int k = 0; k < pits; k++) {
            pitS[k] = total * (0.12 + 0.76 * GradientNoise.unit(cs, 1900 + k, 2));
            pitL[k] = 8 + 20 * GradientNoise.unit(cs, 2000 + k, 2);
            pitD[k] = 4 + 12 * GradientNoise.unit(cs, 2100 + k, 2);
        }
        // En echelon (user request 02.12; audit 01.12: one straight cut from end to end read as a canal): a long gorge is a
        // chain of segments, each stepping sideways from the last and overlapping it, every segment narrowing and
        // shallowing toward its tips - the left- or right-stepping arrays of fault and fissure segments of natural rifts
        // (Afar, Iceland: Acocella et al. 2000). The cut of the height field ends a little before each end of the line and
        // a crack too narrow for the terrain grid runs on to the end (cut after the drainage model, crackGround).
        double tipCrack = total >= 420 ? 35 + 55 * GradientNoise.unit(cs, 50, 2) : 0;
        double c0 = tipCrack, c1 = total - tipCrack;
        int count = c1 - c0 < 520 ? 1 : Math.min(7, 1 + (int) ((c1 - c0 - 520) / (300 + 300 * GradientNoise.unit(cs, 51, 2))));
        double overlap = 30 + width * (1.0 + 0.8 * GradientNoise.unit(cs, 52, 2));
        // Each segment oblique to the line by 3-8 degrees, all to the same side: segment k ends to one side of the line
        // where segment k + 1 starts to the other, the two side by side across the overlap (a relay zone).
        double tilt = (GradientNoise.unit(cs, 53, 2) < 0.5 ? -1 : 1) * (0.05 + 0.08 * GradientNoise.unit(cs, 54, 2));
        double[] joint = new double[count + 1];
        double seg = (c1 - c0) / count;
        joint[0] = c0; joint[count] = c1;
        for (int k = 1; k < count; k++) joint[k] = c0 + k * seg + (GradientNoise.unit(cs, 2200 + k, 2) - 0.5) * 0.24 * seg;
        double[] stA = new double[count], stB = new double[count], stOff = new double[count], stTilt = new double[count], stWide = new double[count];
        for (int k = 0; k < count; k++) {
            stA[k] = k == 0 ? joint[0] : joint[k] - overlap / 2;
            stB[k] = k == count - 1 ? joint[count] : joint[k + 1] + overlap / 2;
            stOff[k] = count == 1 ? 0 : (GradientNoise.unit(cs, 2250 + k, 2) - 0.5) * 0.4 * width;
            stTilt[k] = count == 1 ? 0 : tilt * (0.75 + 0.5 * GradientNoise.unit(cs, 2270 + k, 2));
            // Each segment its own width: one width from end to end read as a canal (audit 01.12).
            stWide[k] = count == 1 ? 1 : 0.75 + 0.5 * GradientNoise.unit(cs, 2290 + k, 2);
        }
        double stTip = clamp(0.3 * seg, 40, 200);
        // The segments stepped aside keep to land like the line itself (the land test of the line covered 60 blocks
        // beyond its own edge): where one would come nearer to low ground, the gorge keeps its segments on the line.
        if (count > 1 && !strandsOnLand(probe, new Strands(stA, stB, stOff, stTilt, stWide, stTip), width, ground, cache)) {
            java.util.Arrays.fill(stOff, 0);
            java.util.Arrays.fill(stTilt, 0);
        }
        Strands strands = new Strands(stA, stB, stOff, stTilt, stWide, stTip);
        Cracks cracks = Cracks.NONE;
        if (tipCrack > 0) {
            // The cracks at the ends: a block or two wide, at most TIP_CRACK_DEPTH deep (shallower than the rock any wet
            // cave keeps over its springs), deepest where the gorge narrows out and fading toward the end of the line;
            // their inner end lies inside the cut of the gorge.
            double half = 0.9 + 0.7 * GradientNoise.unit(cs, 55, 2), dTip = TIP_CRACK_DEPTH * (0.7 + 0.3 * GradientNoise.unit(cs, 56, 2));
            double[] cf = new double[n];
            for (int k = 0; k < n; k++) cf[k] = Math.max(FISSURE_FLOOR, g[k] - dTip);
            cracks = new Cracks(new double[]{0, c1 - 24}, new double[]{c0 + 24, total}, new double[]{strands.offAt(0, c0), strands.offAt(count - 1, c1)},
                    new double[]{half, half}, new double[]{1, 1}, new boolean[]{true, false}, new boolean[]{false, true},
                    0.6 * (tipCrack + 24), g, cf);
        }
        return new Rift(x, z, px, pz, depth, width, smooth, cs, wobble, new double[][]{segS, segOff, segTilt, segLat, pitS, pitL, pitD},
                0.12 + 0.30 * GradientNoise.unit(cs, 46, 2), Math.max(0, 1.4 * GradientNoise.unit(cs, 47, 2) - 0.25), 1.2 + 2.8 * GradientNoise.unit(cs, 48, 2),
                RiftKind.GORGE, false, strands, cracks, Faults.NONE);
    }
    /** Deepest crack at the ends of a gorge (blocks under the ground): the wet caves set springs only in rock 12 blocks
     * and more under the ground (CaveWater), and the native springs keep off the walls of rifts (RoadLakeGuard). */
    static final double TIP_CRACK_DEPTH = 11;
    /** Maximum lateral meander amplitude of a gorge segment's centerline (blocks). */
    static final double GORGE_MEANDER = 9.0;

    /** Whether every segment of a gorge stepped aside from its line keeps the land test of the line (its axis on land,
     * the ground 4-60 blocks beyond its edge above the sea). */
    private boolean strandsOnLand(Rift probe, Strands st, double width, Ground ground, SiteCache cache) {
        for (int k = 0; k < st.a().length; k++) {
            if (st.reach(k) < 1) continue;
            for (double s = st.a()[k]; s <= st.b()[k]; s += RIFT_STEP) {
                double[] p = probe.pointAt(s), nrm = probe.normalAt(s);
                double off = st.offAt(k, s), cx = p[0] + nrm[0] * off, cz = p[1] + nrm[1] * off;
                if (siteGround((int) Math.floor(cx), (int) Math.floor(cz), ground, cache) < RIFT_LAND) return false;
                for (double o : RIFT_SIDES) {
                    double side = width * st.wide()[k] / 2 + GORGE_MEANDER + o;
                    if (siteGround((int) Math.floor(cx + nrm[0] * side), (int) Math.floor(cz + nrm[1] * side), ground, cache) < SEA + 1
                            || siteGround((int) Math.floor(cx - nrm[0] * side), (int) Math.floor(cz - nrm[1] * side), ground, cache) < SEA + 1) return false;
                }
            }
        }
        return true;
    }

    /** The line of a rift smoothed (three passes of a [1 2 1] filter, its ends fixed): a graben a few hundred blocks wide
     * or a fissure does not zigzag with the short wandering segments of a gorge. */
    static double[][] smoothLine(double[][] line) {
        double[] x = line[0].clone(), z = line[1].clone();
        for (int pass = 0; pass < 3; pass++) {
            double[] nx = x.clone(), nz = z.clone();
            for (int k = 1; k + 1 < x.length; k++) { nx[k] = 0.25 * x[k - 1] + 0.5 * x[k] + 0.25 * x[k + 1]; nz[k] = 0.25 * z[k - 1] + 0.5 * z[k] + 0.25 * z[k + 1]; }
            x = nx; z = nz;
        }
        return new double[][]{x, z};
    }

    /** The fissure of a rift that passed its tests, on a dry plateau or a lava field (user request 02.12): strands 2-6
     * blocks wide stepping sideways a few blocks from one to the next and overlapping (the en echelon gja of Iceland and
     * Afar - Thingvellir, Krafla), 14-44 blocks deep, never below FISSURE_FLOOR. Null where the ground leaves it too
     * shallow (the candidate is a gorge then). */
    private Rift buildFissure(int x, int z, long cs, double[][] line, Ground ground, boolean volcanic) {
        double[] px = line[0], pz = line[1];
        Rift probe = new Rift(x, z, px, pz, 0, 4, new double[]{0, 0}, cs, wobble);
        double total = probe.length;
        int n = (int) Math.ceil(total / RIFT_STEP) + 1;
        double[] g = new double[n];
        for (int k = 0; k < n; k++) {
            double[] p = probe.pointAt(Math.min(total, k * RIFT_STEP));
            g[k] = ground.at((int) Math.floor(p[0]), (int) Math.floor(p[1]));
        }
        double depth = 14 + 30 * GradientNoise.unit(cs, 90, 2), half = 1.0 + 1.6 * GradientNoise.unit(cs, 91, 2);
        // The deepest floor along the line: the low ground over a few dozen blocks less the depth, which fades at both ends
        // of the line; never below FISSURE_FLOOR (no dry air under the sea level, where the native fill would make sea
        // water: the drainage lattice does not see a crack).
        double[] f = new double[n];
        int deep = 0;
        for (int k = 0; k < n; k++) {
            double low = Double.POSITIVE_INFINITY;
            for (int q = Math.max(0, k - 2); q <= Math.min(n - 1, k + 2); q++) low = Math.min(low, g[q]);
            double t = Math.sin(Math.PI * Math.min(1, k * RIFT_STEP / total));
            f[k] = Math.max(FISSURE_FLOOR, Math.min(g[k], low) - depth * Math.pow(t, 0.3) * (0.85 + 0.3 * wobble.value(k * RIFT_STEP / 90.0, 9.5 + (cs & 7))));
            if (g[k] - f[k] >= 8) deep++;
        }
        if (deep < 0.6 * n) return null;
        // Strands of 110-260 blocks, each stepping 3-9 blocks to the same side as the last (now and then the other way),
        // overlapping by 14-38 blocks; their offsets centred on the line.
        double segLen = 110 + 150 * GradientNoise.unit(cs, 92, 2), overlap = 14 + 24 * GradientNoise.unit(cs, 93, 2);
        int count = (int) Math.max(2, Math.min(24, Math.round(total / segLen)));
        double seg = total / count, dir = GradientNoise.unit(cs, 94, 2) < 0.5 ? -1 : 1;
        double[] a = new double[count], b = new double[count], off = new double[count], hw = new double[count], dp = new double[count];
        boolean[] ta = new boolean[count], tb = new boolean[count];
        double shift = 0, mean = 0;
        for (int k = 0; k < count; k++) {
            double j0 = k == 0 ? 0 : k * seg + (GradientNoise.unit(cs, 2300 + k, 2) - 0.5) * 0.3 * seg;
            double j1 = k == count - 1 ? total : (k + 1) * seg + (GradientNoise.unit(cs, 2300 + k + 1, 2) - 0.5) * 0.3 * seg;
            a[k] = k == 0 ? 0 : j0 - overlap / 2;
            b[k] = k == count - 1 ? total : j1 + overlap / 2;
            if (k > 0) {
                if (GradientNoise.unit(cs, 2400 + k, 2) < 0.15) dir = -dir;
                shift += dir * (3 + 6 * GradientNoise.unit(cs, 2500 + k, 2));
            }
            off[k] = shift; mean += shift;
            hw[k] = half * (0.8 + 0.4 * GradientNoise.unit(cs, 2600 + k, 2));
            dp[k] = 0.75 + 0.4 * GradientNoise.unit(cs, 2700 + k, 2);
            ta[k] = true; tb[k] = true;
        }
        mean /= count;
        for (int k = 0; k < count; k++) off[k] -= mean;
        Cracks cracks = new Cracks(a, b, off, hw, dp, ta, tb, 40, g, f);
        return new Rift(x, z, px, pz, depth, 2 * half, f, cs, wobble, new double[0][], 0, 0, 0, RiftKind.FISSURE, volcanic, null, cracks, Faults.NONE);
    }

    /** The graben of a rift that passed its tests (user request 02.12): a valley 200-600 blocks wide between two belts of
     * normal faults, two to four scarps on each side (the master side throws 35-70 blocks, the other half to nine tenths
     * of that), the dropped floor between them tilted from one side's drop to the other's and buried by its own sediment
     * up to a level that follows the low ground along the line. The faults die out toward the ends, and the floor stays
     * at GRABEN_FLOOR and higher: no dry air under the sea level, no native sea fill. The low ground is that of the
     * axis and of both shoulders: across a slope the fill keeps under the lower shoulder too, and both sides keep their
     * scarps. Null where the ground leaves the graben too shallow (the candidate is a gorge then). */
    private Rift buildGraben(int x, int z, long cs, double[][] line, Ground ground) {
        double[] px = line[0], pz = line[1];
        Rift probe = new Rift(x, z, px, pz, 0, 4, new double[]{0, 0}, cs, wobble);
        double total = probe.length;
        double half = clamp(total * (0.07 + 0.06 * GradientNoise.unit(cs, 70, 2)), 100, 300);
        int n = (int) Math.ceil(total / RIFT_STEP) + 1;
        double[] g = new double[n], low = new double[n];
        double meanL = 0, meanR = 0;
        for (int k = 0; k < n; k++) {
            double s = Math.min(total, k * RIFT_STEP);
            double[] p = probe.pointAt(s), nrm = probe.normalAt(s);
            // The axis and the two shoulders at the master faults: a graben across a slope stood open to its low side, a
            // bench with scarps on the high side only (its fill followed the axis, above the lower shoulder; seed
            // 1691630830430811 X-23589 Z-13966, 3 of 5 stations).
            double a = ground.at((int) Math.floor(p[0]), (int) Math.floor(p[1]));
            double l = ground.at((int) Math.floor(p[0] - nrm[0] * half), (int) Math.floor(p[1] - nrm[1] * half));
            double r = ground.at((int) Math.floor(p[0] + nrm[0] * half), (int) Math.floor(p[1] + nrm[1] * half));
            g[k] = Math.min(a, Math.min(l, r));
            meanL += l / n; meanR += r / n;
        }
        // Across a slope the belt of the lower side keeps near its shoulder: a belt that stands in from it would leave the
        // floor over the lower shoulder (a graben open to its low side).
        double tilt = Math.abs(meanL - meanR) / (2 * half), lower = clamp(1 - SHIFT_TILT * tilt, 0, 1), upper = clamp(1 - 0.5 * SHIFT_TILT * tilt, 0.2, 1);
        double shiftL = meanL < meanR ? lower : upper, shiftR = meanR < meanL ? lower : upper;
        for (int k = 0; k < n; k++) {
            double l = Double.POSITIVE_INFINITY;
            for (int q = Math.max(0, k - 12); q <= Math.min(n - 1, k + 12); q++) l = Math.min(l, g[q]);
            low[k] = l;
        }
        double master = GradientNoise.unit(cs, 71, 2) < 0.5 ? -1 : 1;
        double dMaster = 35 + 35 * GradientNoise.unit(cs, 72, 2), dOther = dMaster * (0.5 + 0.4 * GradientNoise.unit(cs, 73, 2));
        double fill = 0.15 + 0.25 * GradientNoise.unit(cs, 74, 2);
        List<double[]> faults = new ArrayList<>();
        double innerL = 0, innerR = 0;
        for (int sideIdx = 0; sideIdx < 2; sideIdx++) {
            double side = sideIdx == 0 ? -1 : 1, total0 = side == master ? dMaster : dOther;
            int count = 2 + (int) (3 * GradientNoise.unit(cs, 75 + sideIdx, 2));
            // Positions from the shoulder inward: the outer scarp near the shoulder, the inner one at 30-48% of the half-width.
            double outer = 0.03 + 0.07 * GradientNoise.unit(cs, 77 + sideIdx, 2), inner = 0.30 + 0.18 * GradientNoise.unit(cs, 79 + sideIdx, 2);
            double[] share = new double[count];
            double sum = 0;
            for (int k = 0; k < count; k++) { share[k] = 0.35 + GradientNoise.unit(cs, 2800 + 10 * sideIdx + k, 2); sum += share[k]; }
            for (int k = 0; k < count; k++) {
                double pos = count == 1 ? inner : outer + (inner - outer) * k / (count - 1.0);
                pos += (GradientNoise.unit(cs, 2900 + 10 * sideIdx + k, 2) - 0.5) * 0.4 * (inner - outer) / Math.max(1, count - 1);
                double thr = total0 * share[k] / sum;
                // Most faults run the whole graben, dying out near its ends; some start or stop a few hundred blocks in.
                double fa = total * 0.12 * GradientNoise.unit(cs, 3000 + 10 * sideIdx + k, 2), fb = total * (1 - 0.12 * GradientNoise.unit(cs, 3100 + 10 * sideIdx + k, 2));
                // A scarp face of about 50-65 degrees: blocks across per block of throw, at least four.
                double w = Math.max(4, thr * (0.45 + 0.4 * GradientNoise.unit(cs, 3200 + 10 * sideIdx + k, 2)));
                faults.add(new double[]{side, pos, thr, fa, fb, w});
            }
            if (side < 0) innerL = inner; else innerR = inner;
        }
        int nf = faults.size();
        double[] fSide = new double[nf], fPos = new double[nf], fThr = new double[nf], fA = new double[nf], fB = new double[nf], fW = new double[nf];
        for (int k = 0; k < nf; k++) { double[] f = faults.get(k); fSide[k] = f[0]; fPos[k] = f[1]; fThr[k] = f[2]; fA[k] = f[3]; fB[k] = f[4]; fW[k] = f[5]; }
        Faults probeFaults = new Faults(half, fill, innerL, innerR, shiftL, shiftR, fSide, fPos, fThr, fA, fB, fW);
        Rift shape = new Rift(x, z, px, pz, dMaster, 2 * half, new double[]{0, 0}, cs, wobble, new double[0][], 0, 0, 0, RiftKind.GRABEN, false, null, Cracks.NONE, probeFaults);
        // The fill level along the line: the low ground less the smaller drop of the two sides, buried by the sediment
        // share; never below GRABEN_FLOOR (there the dropped block lies under a flat floor at that level).
        double[] floor = new double[n];
        double deepest = 0;
        for (int k = 0; k < n; k++) {
            double s = Math.min(total, k * RIFT_STEP), dl = 0, dr = 0;
            for (int i = 0; i < nf; i++) { double t = shape.faultThrow(i, s); if (fSide[i] < 0) dl += t; else dr += t; }
            double dmin = Math.min(dl, dr) * (1 - fill);
            floor[k] = Math.max(GRABEN_FLOOR, low[k] - dmin + 1.5 * wobble.value(k * RIFT_STEP / 240.0 + 3.0, 21.5 + (cs & 7)));
            deepest = Math.max(deepest, Math.min(dmin, low[k] - GRABEN_FLOOR));
        }
        if (deepest < GRABEN_SHALLOWEST) return null;
        Faults fs = new Faults(half, fill, innerL, innerR, shiftL, shiftR, fSide, fPos, fThr, fA, fB, fW);
        return new Rift(x, z, px, pz, dMaster, 2 * half, floor, cs, wobble, new double[0][], 0, 0, 0, RiftKind.GRABEN, false, null, Cracks.NONE, fs);
    }
    /** Kind shares of the rifts that pass the test of 26.11 (the chance itself is unchanged): on a dry plateau or a lava
     * field a fissure, on a long line over upland ground a graben, else a gorge. */
    public static final double P_FISSURE = 0.7, P_GRABEN = 0.6;
    /** A fissure: ground along its stretch of the line, the most it may stand over the low ground round it (no mountain
     * on it), its shortest stretch and its floor; aridity and volcanic-province weight from which its site is a dry plateau
     * or a lava field. */
    public static final double FISSURE_LAND = 72, FISSURE_RELIEF = 50, FISSURE_MIN_LENGTH = 260, FISSURE_FLOOR = SEA + 1;
    /** A fissure keeps out of valleys: the ground this far to both sides of its line may stand at most this much over it. */
    static final double FISSURE_VALLEY = 48, FISSURE_VALLEY_DEPTH = 8;
    static final double FISSURE_ARID = 0.5, FISSURE_PROVINCE = 0.45;
    /** A graben: the low ground along its stretch of the line, the most the ground may stand over it, its shortest
     * stretch, its floor, and the least depth of its floor under the low ground. */
    public static final double GRABEN_MIN_LENGTH = 700, GRABEN_LAND = 80, GRABEN_RELIEF = 60, GRABEN_FLOOR = SEA + 3, GRABEN_SHALLOWEST = 16;
    /** How far the fault belts of a graben may stand in from its shoulder line (share of the half-width, SHIFT_MAX blocks at
     * most). */
    public static final double FAULT_SHIFT = 0.28, SHIFT_MAX = 38;
    /** How fast the shift of the lower side's belt shrinks with the slope of the ground across the graben. */
    static final double SHIFT_TILT = 8;

    /** Whether the ground ahead of a rift's end at arc s (dir -1 before the start, +1 past the end) is land: on its axis
     * and half its width to either side, 8 to 72 blocks out. */
    private boolean tipLand(Rift probe, double s, int dir, double width, Ground ground, SiteCache cache) {
        double[] p = probe.pointAt(s), a = probe.pointAt(Math.max(0, s - 1)), b = probe.pointAt(Math.min(probe.length, s + 1));
        double tx = (b[0] - a[0]) * dir, tz = (b[1] - a[1]) * dir, tl = Math.hypot(tx, tz);
        if (tl < 1e-6) return true;
        tx /= tl; tz /= tl;
        for (double d : RIFT_TIP) {
            for (int side = -1; side <= 1; side++) {
                double lx = -tz * side * width / 2, lz = tx * side * width / 2;
                if (siteGround((int) Math.floor(p[0] + tx * d + lx), (int) Math.floor(p[1] + tz * d + lz), ground, cache) < SEA + 1) return false;
            }
        }
        return true;
    }
    /** Distances past a rift's end (blocks) at which its land test reads the ground. */
    static final double[] RIFT_TIP = {8, 24, 48, 72};
    /** Distances beside the edge of a rift (blocks) at which its land test reads the ground. */
    static final double[] RIFT_SIDES = {4, 16, 36, 60};
    /** Margin beyond the walls of a rift where its open air stays dry (HydroAquifer, HydroIce, seaFree). */
    public static final double RIFT_DRY_MARGIN = 8;

    /** The ground at (x, z) with the volcanoes and craters there, without the rifts: the ground a rift is laid on and a
     * crater rim is measured on (the base ground alone without a cache). */
    double siteGround(int x, int z, Ground ground, SiteCache cache) {
        double h = ground.at(x, z);
        if (cache == null) return h;
        List<Object> sites = new ArrayList<>(2);
        int vi = Math.floorDiv(x, VOLCANO_CELL), vj = Math.floorDiv(z, VOLCANO_CELL);
        for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
            Volcano v = cache.volcano(vi + di, vj + dj, this, ground);
            if (v != null && Math.hypot(x - v.x, z - v.z) < v.reach()) sites.add(v);
        }
        int ci = Math.floorDiv(x, CRATER_CELL), cj = Math.floorDiv(z, CRATER_CELL);
        for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
            Crater c = cache.crater(ci + di, cj + dj, this, ground);
            if (c != null && Math.hypot(x - c.x, z - c.z) < c.reach()) sites.add(c);
        }
        return sites.isEmpty() ? h : apply(x, z, h, sites, ground, cache);
    }

    /** Whether (x, z) lies in the bowl of a crater whose rim stands at or above the sea level all round. Its floor may
     * lie below the sea: there the native fill made sea water at Y62 in any climate, against the drainage model that
     * keeps a desert crater dry (audit 26.11 Opus N-9, code KO-08). Such a bowl is closed: the drainage model alone
     * decides its water (HydroField seaFree). A bowl open below the sea level stays sea. */
    public boolean closedBowl(List<Object> sites, int x, int z, Ground ground, SiteCache cache) {
        for (Object o : sites) {
            if (o instanceof Crater c && Math.hypot(x - c.x, z - c.z) < c.radius * c.outline(Math.atan2(z - c.z, x - c.x)) && rimLow(c, ground, cache) >= SEA) return true;
            // A caldera too: its floor lies up to 1.05 rim heights under the rim, below the sea on a low base, and the sea
            // filled a round "sea" at Y62 inside a ring of mountains to Y143 (audit 27.11 Opus N-2, code KO-02: seed
            // 486122604016 X-6646 Z10659).
            if (o instanceof Volcano v && v.kind == Kind.CALDERA && Math.hypot(x - v.x, z - v.z) < v.craterR * v.calderaOutline(Math.atan2(z - v.z, x - v.x))
                    && rimLow(v, ground, cache) >= SEA) return true;
        }
        return false;
    }
    /** Lowest point of a caldera's rim crest (96 points on its scalloped crest line), measured once. */
    double rimLow(Volcano v, Ground ground, SiteCache cache) {
        double r = v.rimLow;
        if (!Double.isNaN(r)) return r;
        double low = Double.POSITIVE_INFINITY;
        for (int k = 0; k < 96; k++) {
            double a = k * Math.PI / 48, rc = v.craterR * v.calderaOutline(a);
            low = Math.min(low, siteGround((int) Math.round(v.x + Math.cos(a) * rc), (int) Math.round(v.z + Math.sin(a) * rc), ground, cache));
        }
        v.rimLow = low;
        return low;
    }
    /** Lowest point of a crater's rim crest (48 points on its outline: on the plain radius the probes of a bulging side
     * fell inside the bowl and read the rim too low - audit 01.12 M-1), measured once. */
    double rimLow(Crater c, Ground ground, SiteCache cache) {
        double v = c.rimLow;
        if (!Double.isNaN(v)) return v;
        double low = Double.POSITIVE_INFINITY;
        for (int k = 0; k < 48; k++) {
            double a = k * Math.PI / 24, rc = c.radius * c.outline(a);
            low = Math.min(low, siteGround((int) Math.round(c.x + Math.cos(a) * rc), (int) Math.round(c.z + Math.sin(a) * rc), ground, cache));
        }
        c.rimLow = low;
        return low;
    }

    /** Side of the influence cells of {@link #candidates}. */
    public static final int INFLUENCE_CELL = 512;

    /** Sites whose reach touches the influence cell (ci, cj) of INFLUENCE_CELL blocks (a superset of {@link #near} for
     * every point of the cell). */
    public List<Object> candidates(int ci, int cj, Ground ground, SiteCache cache) {
        List<Object> out = new ArrayList<>(2);
        double x0 = (double) ci * INFLUENCE_CELL, z0 = (double) cj * INFLUENCE_CELL, x1 = x0 + INFLUENCE_CELL, z1 = z0 + INFLUENCE_CELL;
        int vi = Math.floorDiv((int) x0 + INFLUENCE_CELL / 2, VOLCANO_CELL), vj = Math.floorDiv((int) z0 + INFLUENCE_CELL / 2, VOLCANO_CELL);
        for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
            Volcano v = cache.volcano(vi + di, vj + dj, this, ground);
            if (v != null && boxDistance(v.x, v.z, x0, z0, x1, z1) < v.reach()) out.add(v);
        }
        int ki = Math.floorDiv((int) x0 + INFLUENCE_CELL / 2, CRATER_CELL), kj = Math.floorDiv((int) z0 + INFLUENCE_CELL / 2, CRATER_CELL);
        for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
            Crater c = cache.crater(ki + di, kj + dj, this, ground);
            if (c != null && boxDistance(c.x, c.z, x0, z0, x1, z1) < c.reach()) out.add(c);
        }
        int ri = Math.floorDiv((int) x0 + INFLUENCE_CELL / 2, RIFT_CELL), rj = Math.floorDiv((int) z0 + INFLUENCE_CELL / 2, RIFT_CELL);
        for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
            Rift r = cache.rift(ri + di, rj + dj, this, ground);
            if (r != null && r.maxX >= x0 && r.minX <= x1 && r.maxZ >= z0 && r.minZ <= z1) out.add(r);
        }
        // Ponors move up to 110 blocks from their candidate point and reach 2.1 radii (46 blocks): the cells round the
        // influence cell's own.
        int pi0 = Math.floorDiv((int) x0 - 200, PONOR_CELL), pi1 = Math.floorDiv((int) x1 + 200, PONOR_CELL);
        int pj0 = Math.floorDiv((int) z0 - 200, PONOR_CELL), pj1 = Math.floorDiv((int) z1 + 200, PONOR_CELL);
        for (int pj = pj0; pj <= pj1; pj++) for (int pi = pi0; pi <= pi1; pi++) {
            Ponor p = cache.ponor(pi, pj, this, ground);
            if (p != null && boxDistance(p.x, p.z, x0, z0, x1, z1) < p.reach()) out.add(p);
        }
        return out;
    }
    private static double boxDistance(double px, double pz, double x0, double z0, double x1, double z1) {
        double dx = px < x0 ? x0 - px : px > x1 ? px - x1 : 0, dz = pz < z0 ? z0 - pz : pz > z1 ? pz - z1 : 0;
        return Math.hypot(dx, dz);
    }
    /** The candidates of a point's influence cell that really touch it. */
    public static List<Object> touching(List<Object> candidates, int x, int z) {
        if (candidates.isEmpty()) return candidates;
        List<Object> out = new ArrayList<>(candidates.size());
        for (Object o : candidates) {
            boolean in = o instanceof Volcano v ? Math.hypot(x - v.x, z - v.z) < v.reach()
                    : o instanceof Crater c ? Math.hypot(x - c.x, z - c.z) < c.reach()
                    : o instanceof Ponor p ? Math.hypot(x - p.x, z - p.z) < p.reach()
                    : o instanceof Rift r && r.inBox(x, z);
            if (in) out.add(o);
        }
        return out;
    }

    /** All volcanoes, craters and rifts that can touch (x, z). */
    public List<Object> near(int x, int z, Ground ground, SiteCache cache) {
        List<Object> out = new ArrayList<>(2);
        int vi = Math.floorDiv(x, VOLCANO_CELL), vj = Math.floorDiv(z, VOLCANO_CELL);
        for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
            Volcano v = cache.volcano(vi + di, vj + dj, this, ground);
            if (v != null && Math.hypot(x - v.x, z - v.z) < v.reach()) out.add(v);
        }
        int ci = Math.floorDiv(x, CRATER_CELL), cj = Math.floorDiv(z, CRATER_CELL);
        for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
            Crater c = cache.crater(ci + di, cj + dj, this, ground);
            if (c != null && Math.hypot(x - c.x, z - c.z) < c.reach()) out.add(c);
        }
        int ri = Math.floorDiv(x, RIFT_CELL), rj = Math.floorDiv(z, RIFT_CELL);
        for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
            Rift r = cache.rift(ri + di, rj + dj, this, ground);
            if (r != null && r.inBox(x, z)) out.add(r);
        }
        return out;
    }

    /** Height at (x, z) after the landforms, from the base height h there. */
    public double apply(int x, int z, double h, Ground ground, SiteCache cache) {
        return apply(x, z, h, near(x, z, ground, cache), ground, cache);
    }

    /** Height at (x, z) after the given sites (those touching the point). */
    public double apply(int x, int z, double h, List<Object> sites, Ground ground, SiteCache cache) {
        double out = h;
        if (sites.isEmpty()) return h;
        for (Object o : sites) if (o instanceof Volcano v) out = volcano(v, x, z, out, cache.base(v.x, v.z, ground));
        for (Object o : sites) if (o instanceof Volcano v && v.lavaFlows.length > 0) out = v.flowSurface(x, z, out);
        for (Object o : sites) if (o instanceof Crater c) out = crater(c, x, z, out, cache.base(c.x, c.z, ground));
        // A doline never takes the ground below PONOR_BOTTOM: the native fill would put sea water in a dip under Y63.
        // At the block centre, as the drainage model and the noise fill read the doline (half a block apart before: audit
        // 01.12 M-4).
        for (Object o : sites) if (o instanceof Ponor p) { double d = p.drop(x + 0.5, z + 0.5); if (d > 0) out = Math.max(out - d, Math.min(out, PONOR_BOTTOM)); }
        if (out > SOFT_TOP && out > h) { double e = out - SOFT_TOP; out = Math.max(h, SOFT_TOP + SOFT_ROOM * e / (SOFT_ROOM + e)); }
        for (Object o : sites) if (o instanceof Rift r) out = rift(r, x, z, out);
        return out;
    }

    double volcano(Volcano v, int x, int z, double h, double base) { return volcano(v, x, z, h, base, true); }
    /** The volcano over the ground h; rough = false leaves out the small bumps of the surface (lava flows are traced over
     * the smooth cone: their thickness covers the bumps, and their paths and dams stay those of the cone's form). */
    double volcano(Volcano v, int x, int z, double h, double base, boolean rough) {
        double dx = x - v.x, dz = z - v.z, r = Math.hypot(dx, dz), bumps = rough ? 1 : 0;
        switch (v.kind) {
            case STRATO: {
                if (r >= v.radius) return h;
                double uc = v.craterR / v.radius, theta = Math.atan2(dz, dx);
                // A cone is no figure of revolution (user request 29.11: rings of blocks round a perfect cone read as a
                // machine shape): its outline has lobes and its sides differ in steepness. Both fade in from a few crater
                // radii out, so the rim and the floor of the crater keep their level.
                double near = smooth(0.5 * uc, 2 * uc, r / v.radius);
                double R = v.radius * (1 - (1 - v.outline(theta)) * near);
                if (r >= R) return h;
                double u = r / R;
                // The ground under the cone fades to the site level toward the summit: radial drainage, no hollows.
                double he = h + (base - h) * (1 - smooth(DAMP_IN, 1.0, u));
                // Concave profile: about 26 degrees near the summit, a few degrees at the foot; steeper or gentler by side.
                double p = 2.4 + (v.profile(theta) - 2.4) * near;
                double f = Math.pow(1 - Math.max(u, uc * 0.6), p);
                // Radial valleys, deeper and fewer and wider the older the cone (an extinct cone is dissected to near its
                // summit), and fine rills between them; shallow at the summit and the foot.
                double band = (v.stage == Stage.EXTINCT ? smooth(0.0, 0.3, u) : smooth(0.05, 0.45, u)) * (1 - smooth(0.8, 1.0, u));
                double valleys = v.gullyDepth * band * v.valley(theta, r)
                        + 0.05 * smooth(0.2, 0.5, u) * (1 - smooth(0.85, 1.0, u)) * v.rill(theta, r);
                // The crest of the rim is jagged: a few blocks up and down round the crater.
                double teeth = 2.2 * smooth(uc, 1.3 * uc, u) * (1 - smooth(1.7 * uc, 2.8 * uc, u))
                        * v.flows.value(Math.cos(theta) * 6.0 + 11.0 + v.salt, Math.sin(theta) * 6.0 - 5.0);
                // Never below the ground the cone stands on: a cone in a valley between plateaus damped the plateau
                // toward the valley floor and ringed itself with a moat, a lake of 0.63 km2 at Y121 round the cone
                // (audit 26.11 Opus N-3, code KO-03: seed 248163264 X-10676 Z10787). Lava and ash only add; a breach
                // valley only takes back what the cone added.
                double slope = v.height * p * Math.pow(1 - Math.max(u, uc * 0.6), p - 1) / R;
                // Shoulders round the summit: two or three broad spurs and saddles (old domes and lava piles), so the
                // contours of the upper cone are lobed, not circles.
                double shoulders = 0.05 * v.height * smooth(0.5 * uc, 1.5 * uc, u) * (1 - smooth(0.3, 0.6, u))
                        * v.flows.value(Math.cos(theta) * 1.6 + 29.0 + v.salt, Math.sin(theta) * 1.6 - 13.0);
                double cone = Math.max(h, he + v.height * f * (1 - valleys) + teeth + bumps * (shoulders + roughness(x, z, slope))
                        - v.breach(theta, u) - v.spill(theta, u, uc));
                double rc = v.craterR * v.craterOutline(theta);
                if (r < rc) {
                    double rimTop = base + v.height * Math.pow(1 - uc, 2.4);
                    // A lava crater has a flat floor under steep walls (the floor is a cooled lake) and the pit of the
                    // living lake in it; a quiet crater's floor is uneven fill (collapse blocks, tephra, a lake bed).
                    double e = v.lavaCrater() ? 4 : 2.4;
                    double floor = rimTop - v.craterD * (1 - Math.pow(r / rc, e));
                    if (v.lavaCrater()) floor = pit(v, dx, dz, r, rimTop - v.craterD, floor);
                    else floor += bumps * 1.6 * rubble.value(x / 11.0 + 3.7, z / 11.0 - 8.1);
                    cone = Math.min(cone, floor);
                }
                return cone;
            }
            case SHIELD: {
                if (r >= v.radius) return h;
                double uc = v.craterR / v.radius, theta = Math.atan2(dz, dx);
                double near = smooth(0.5 * uc, 2 * uc, r / v.radius);
                double R = v.radius * (1 - (1 - v.outline(theta)) * near);
                if (r >= R) return h;
                double u = r / R;
                double he = h + (base - h) * (1 - smooth(DAMP_IN, 1.0, u));
                double f = Math.pow(1 - u * u, 1.5);
                // Gentle flows of a shield erode slowly: an extinct shield is cut by wide valleys on its middle flanks
                // (Kohala), every shield carries shallow rills.
                double valleys = (v.stage == Stage.EXTINCT ? 0.24 * smooth(0.15, 0.5, u) * (1 - smooth(0.85, 1.0, u)) * v.valley(theta, r) : 0)
                        + 0.04 * smooth(0.25, 0.5, u) * (1 - smooth(0.85, 1.0, u)) * v.rill(theta, r);
                double slope = v.height * 3 * u * Math.sqrt(Math.max(0, 1 - u * u)) / R;
                double cone = Math.max(h, he + v.height * f * (1 - valleys) + bumps * roughness(x, z, slope) - v.spill(theta, u, uc));
                double rc = v.craterR * v.craterOutline(theta);
                if (r < rc) {
                    double top = base + v.height * Math.pow(1 - Math.pow(v.craterR / v.radius, 2), 1.5);
                    double floor = top - v.craterD * smooth(1.0, 0.75, r / rc);
                    if (v.lavaCrater()) floor = pit(v, dx, dz, r, top - v.craterD, floor);
                    // A low shield on a slope: the ground beside the crater stands above its rim, and the crater wall
                    // climbs to it instead of a step at the rim (audit 01.12 B-3).
                    double wallUp = 1 - smooth(1.0, 0.75, r / rc);
                    floor += Math.max(0, h - top) * wallUp * wallUp;
                    cone = Math.min(cone, floor);
                }
                return cone;
            }
            case CALDERA: {
                if (r >= v.radius) return h;
                // No caldera is a ring drawn with a compass (user's screenshot 29.11: a round lake in an even grey ring):
                // its rim is scalloped and lobed, its crest has high points and saddles, its inner wall is narrow and
                // steep in places and wide with talus in others, and chutes score it.
                double theta = Math.atan2(dz, dx);
                double uc = v.craterR * v.calderaOutline(theta), outer = v.radius - uc, rim = v.height * v.rimShape(theta);
                // The site level inside the caldera, fading to the local ground at the foot.
                double he = h + (base - h) * (1 - smooth(uc, v.radius, r));
                if (r >= uc) {
                    double u = (r - uc) / outer;
                    // The outer slopes of the ring are old ignimbrite and lava: valleys cut them, deeper on an extinct one.
                    double valleys = (v.stage == Stage.EXTINCT ? 0.26 : 0.16) * smooth(0.06, 0.4, u) * (1 - smooth(0.75, 1.0, u)) * v.valley(theta, r)
                            + 0.05 * smooth(0.1, 0.4, u) * (1 - smooth(0.8, 1.0, u)) * v.rill(theta, r);
                    double slope = rim * 1.4 * Math.pow(Math.max(0, 1 - u), 0.4) / outer;
                    return Math.max(h, he + rim * Math.pow(1 - u, 1.4) * (1 - valleys) + bumps * roughness(x, z, slope) * smooth(0.02, 0.1, u));
                }
                // Inner wall over the outer 12-24% of the rim radius, then a broad floor with a gentle bowl at one level.
                double rimTop = base + rim, floor = base + v.height - v.craterD, ww = v.calderaWall(theta);
                double wall = smooth(1 - ww, 1.0, r / uc), drop = rimTop - floor;
                // Chutes down the face (rockfall gullies), deepest at mid-wall and closed at the crest and the foot: the
                // face keeps falling along each one (no hollow), and the crest - the lake's spill height - keeps its level.
                double chute = 0.12 * drop * 4 * wall * (1 - wall)
                        * Math.max(0, 1 - 3.5 * Math.abs(v.flows.value(Math.cos(theta) * 11.0 + 3.3 - v.salt, Math.sin(theta) * 11.0 + 8.8)));
                double face = drop * 6 * wall * (1 - wall) / (ww * uc);
                double inner = floor - 4 * (1 - Math.pow(r / uc, 2)) + drop * wall - chute + bumps * roughness(x, z, face) * 4 * wall * (1 - wall);
                // On a slope the ground at the outline can stand above the crest: the inner wall then climbs to it, higher
                // on the uphill side (a caldera cut into a mountainside), instead of a step of the slope's height at the
                // outline (audit 01.12 B-3, seed 656023301501852 X1459 Z-10933: a wall of 75 blocks). The lowest crest -
                // the lake's spill height - lies downhill and keeps its level.
                double over = Math.max(0, h - (base + rim));
                return Math.min(he + rim + over * wall, inner + over * wall * wall);
            }
            default: {
                double best = h;
                // A crater a third of the cone deep on a fresh cone, filled toward a shallow dish on an extinct one.
                double craterShare = v.stage == Stage.ACTIVE ? 0.35 : v.stage == Stage.DORMANT ? 0.25 : 0.12;
                for (int c = 0; c < v.coneX.length; c++) {
                    double ex = x - v.coneX[c], ez = z - v.coneZ[c], rc = Math.hypot(ex, ez);
                    if (rc >= v.coneR[c]) continue;
                    double theta = Math.atan2(ez, ex);
                    // Each cone its own outline (lobes up to 12% inward) and rills down its flanks.
                    double lobe = 1 - 0.12 * clamp(0.5 + 0.5 * v.flows.value(Math.cos(theta) * 1.2 + 5.0 * c + v.salt, Math.sin(theta) * 1.2 - 3.0 * c), 0, 1);
                    double cr = 0.22, near = smooth(cr, 0.6, rc / v.coneR[c]), R = v.coneR[c] * (1 - (1 - lobe) * near);
                    if (rc >= R) continue;
                    double u = rc / R;
                    double rills = 0.08 * smooth(0.3, 0.6, u) * (1 - smooth(0.85, 1.0, u))
                            * Math.max(0, 1 - 2.4 * Math.abs(v.flows.value(Math.cos(theta) * 5.0 + 3.1 * c + 19.0, Math.sin(theta) * 5.0 + u * 1.5)));
                    double slope = v.coneH[c] * 1.3 * Math.pow(1 - Math.max(u, cr * 0.7), 0.3) / R;
                    double cone = h + v.coneH[c] * Math.pow(1 - Math.max(u, cr * 0.7), 1.3) * (1 - rills) + bumps * roughness(x, z, slope) * smooth(cr, 0.4, u);
                    // A breached (horseshoe) cone: lava or a gully broke one wall of its crater and opened it downslope.
                    long cseed = v.seed ^ (c * 0x9E3779B97F4A7C15L);
                    if (!v.active() && GradientNoise.unit(cseed, 61, 4) < (v.stage == Stage.EXTINCT ? 0.45 : 0.25)) {
                        double da = Math.abs(Math.IEEEremainder(theta - GradientNoise.unit(cseed, 62, 4) * 2 * Math.PI, 2 * Math.PI));
                        double half = 0.55 * (1 - 0.5 * Math.min(1, u / 0.7));
                        if (da < half && u < 0.7) {
                            double across = da / half;
                            cone -= v.coneH[c] * 0.45 * (1 - smooth(0.1, 0.7, u)) * (1 - across * across);
                        }
                    }
                    cone = Math.max(h, cone);
                    if (u < cr) {
                        double rimTop = h + v.coneH[c] * Math.pow(1 - cr, 1.3);
                        cone = Math.min(cone, rimTop - v.coneH[c] * craterShare * (1 - Math.pow(u / cr, 2)));
                    }
                    best = Math.max(best, cone);
                }
                return best;
            }
        }
    }
    /** Share of a cone's radius from the summit over which the ground under it is the site level. */
    static final double DAMP_IN = 0.30;

    /** Unevenness of a cone's surface (lava ribs, ash drifts, slumps): two octaves of noise, 60 and 22 blocks, scaled
     * by the local slope of the cone. Contour steps of blocks round a smooth cone read as rings drawn with a compass
     * (user's screenshot 29.11); these bumps move them by up to five blocks. Their gradient stays under a third of the
     * slope, so they make no closed hollow (no pond on a cone). */
    double roughness(int x, int z, double slope) {
        return slope * (6.0 * rubble.value(x / 60.0 + 7.1, z / 60.0 - 3.3) + 2.2 * rubble.value(x / 22.0 - 11.7, z / 22.0 + 5.9));
    }

    /** The crater floor with the lava pit of an active volcano cut into it: steep walls (a cubic bowl) falling pitD
     * blocks from the floor level at its wandering outline. */
    static double pit(Volcano v, double dx, double dz, double r, double floorLevel, double floor) {
        double pr = v.pitRadius(Math.atan2(dz, dx));
        if (r >= pr) return floor;
        double s = r / pr;
        return Math.min(floor, floorLevel - v.pitD * (1 - s * s * s));
    }

    /** Shares of a crater's radius where the cut beyond the rim has faded out (inside the reach 3R even where the outline
     * bulges to 1.09 R). */
    static final double CRATER_CUT_FADE = 2.0;
    double crater(Crater c, int x, int z, double h, double base) {
        double dx = x - c.x, dz = z - c.z, r = Math.hypot(dx, dz), R0 = c.radius;
        if (r >= 3 * R0) return h;
        base = Math.min(base, c.rimReference);
        // A round bowl with a smooth ring of ejecta read as a stamp (user request 29.11): the outline is a rounded,
        // uneven polygon, the rim rises and falls round the turn (highest downrange), old rims are cut by gullies, and the
        // ejecta reach farther in lobes downrange.
        double theta = Math.atan2(dz, dx), R = R0 * c.outline(theta), rimH = c.rim * c.rimShare(theta);
        double u = r / R, carve, rimTerm;
        if (u < 1) {
            // A parabolic bowl a fifth of the diameter deep; where that is held to the depth limit, the floor is flat
            // (the top of the breccia lens and the fill on it).
            double full = c.depth * Math.max(1, 0.4 * R0 / 60);
            carve = base - Math.min(c.depth, full * (1 - u * u));
            if (c.age != Age.FRESH) {
                // Infill: the floor of old craters is flattened by sediment.
                // Sediment grades toward the rim. A constant fill elevation
                // would replace an inverted centre with a perfectly level disc.
                double residual = c.age == Age.OLD ? .55 : .32;
                double relief = .08 * rubble.fractal(x + 33, z - 49, 37, 2);
                double fill = base - c.depth * residual * (1 - .78 * u * u + relief);
                if (c.age == Age.ANCIENT && !c.complex && R0 > 64) {
                    // Low swells in the infill, not an elevated central peak.
                    // Keep the outlets, rim and outer slopes on their original profile.
                    double fan = (c.apronX * dx + c.apronZ * dz) / R0;
                    double beds = rubble.fractal(x + 33, z - 49, 51, 2);
                    double envelope = smooth(64, 128, R0) * (1 - smooth(.46, .88, u));
                    fill += envelope * Math.clamp(.58 * fan + 2.65 * beds, -1.6, 1.6);
                }
                carve = Math.max(carve, Math.min(fill, base - 1));
            }
            rimTerm = rimH * Math.pow(u, 6);
        } else {
            // Beyond the rim the excavation level climbs as a steep wall: uphill ground is cut into a crescent scarp of
            // that slope (one column held the whole scarp before - 13 blocks between two columns, OpenAI 26.11). On a hill
            // steeper than that slope the level never met the ground, and the cut ended at the reach (3R) in a ring wall of
            // up to 96 blocks (audit 01.12 B-1, seed 2882621773566059 X-527 Z-22486): the cut fades out over the radius
            // beyond the rim - the uphill scarp is highest at the rim and the hill goes on above it.
            carve = base + (c.age == Age.FRESH ? 1.6 : c.age == Age.OLD ? 0.7 : 0.35) * (r - R);
            if (h > carve) carve = h - (h - carve) * (1 - smooth(1.0, CRATER_CUT_FADE, u));
            // Ejecta blanket: rim height times (R/r)^3 (Melosh 1989), thicker and longer downrange and in lobes, faded
            // out before 3R; a fresh blanket is hummocky with blocks.
            double ej = c.ejecta(theta), thick = 1 + (ej - 1) * smooth(1.0, 1.6, u);
            rimTerm = rimH * thick * Math.pow(R / r, 3) * (1 - smooth(1.5 + 0.7 * ej, Math.min(2.95 * R0 / R, 2.1 + 0.9 * ej), u));
            if (c.age == Age.FRESH) rimTerm += Math.min(1.6, rimTerm) * 0.9 * rubble.fractal(x + 101, z - 57, 9, 2);
        }
        return Math.min(h, carve) + Math.max(0, rimTerm);
    }

    /** The rift over the ground h at (x, z): the cut of a gorge, the scarps and floor of a graben (a fissure leaves the
     * height field alone: its cracks are cut after the drainage model, crackGround). */
    double rift(Rift rf, int x, int z, double h) {
        if (rf.kind == RiftKind.FISSURE) return h;
        double[] n = new double[3];
        if (!rf.nearest(x, z, n)) return h;
        double delta = n[0] * n[2], s = n[1];
        if (rf.kind == RiftKind.GRABEN) return grabenSection(rf, x, z, h, delta, s);
        double out = h;
        for (int k = 0; k < rf.strands.a().length; k++) {
            if (s <= rf.strands.a()[k] || s >= rf.strands.b()[k]) continue;
            double o = delta - rf.strandOff(k, s), side = o >= 0 ? 1 : -1, d = Math.abs(o);
            double w = rf.strandHalf(k, s, side);
            if (w <= 0 || d >= w + WALL_BAND) continue;
            // The depth of a segment fades toward its tips more slowly than its width: it narrows into a deep notch.
            double t = gorgeSection(rf, x, z, h, d, s, side, w);
            out = Math.min(out, h - (h - t) * Math.pow(rf.strandQ(k, s), 0.6));
        }
        return out;
    }
    /** The section of a gorge segment of half-width w at distance d from its axis on side side, arc s. */
    private double gorgeSection(Rift rf, int x, int z, double h, double d, double s, double side, double w) {
        // The floor: its fault block's level and tilt along, its tilt across toward the master fault, collapse pits,
        // fallen blocks (each rift its own roughness).
        double across = Math.min(1, d / Math.max(1, w)) * side;
        double fl = rf.floorAt(s) + rf.relief(s) + rf.lateral(s) * across - rf.pits(s, d, w)
                + rf.rough * Math.max(0, rubble.fractal(x, z, 14, 2) + 0.15);
        fl = Math.max(RIFT_FLOOR_MIN, fl);
        double wall = Math.max(0, h - fl);
        // At the foot of the walls: scree aprons (about 36 degrees) of varying size along the wall, and here and there a
        // landslide - a larger mass of the wall slumped onto the floor, hummocky, reaching far across (smooth walls on a
        // flat floor read as cut: user request 29.11).
        double inner = fl;
        double tn = 0.5 + 0.5 * rf.wobble.value(s / 31.0 + rf.salt, side * 4.1 + 13.7);
        double apron = wall * rf.talus * (0.25 + 0.75 * tn * tn), reach = Math.min(0.55 * w, apron / 0.72 + 1);
        if (reach > 0.5 && d > w - reach) inner = Math.max(inner, fl + apron * Math.pow(Math.min(1, (d - (w - reach)) / reach), 1.4));
        double slide = rf.wobble.value(s / 85.0 + 3.3 * rf.salt, side * 2.3 - 5.1);
        if (slide > 0.32) {
            double m = smooth(0.32, 0.55, slide), mass = wall * (0.22 + 0.22 * m) * m, out = Math.min(0.85 * w, mass / 0.45 + 2);
            if (out > 0.5 && d > w - out)
                inner = Math.max(inner, fl + mass * Math.pow(Math.min(1, (d - (w - out)) / out), 1.15) + 1.6 * m * rubble.fractal(x + 77, z - 31, 7, 2));
        }
        // Benches on the walls: a ledge at 35-70% of the wall height (a harder bed, a fault step) along parts of the wall,
        // a second one higher up in places.
        double ln = rf.wobble.value(s / 47.0 - 2.1 * rf.salt, side * 5.7 + 31.0);
        double shoulder = Math.min(.38 * w, wall * (.035 + .028 * tn));
        if (rf.ledges > 0 && w > 4 && ln > .1 && wall > 9) {
            double strength = smooth(.1, .45, ln) * smooth(4, 8, w) * smooth(9, 18, wall);
            double bench = 1.5 + 2.5 * strength * rf.ledges;
            double level = wall * (.35 + .35 * (.5 + .5 * rf.wobble.value(s / 120., side * 9.1 - 3.3)));
            double slope = smooth(w - bench - shoulder, w - .5 * bench, d);
            double upper = smooth(.28, .5, ln) * smooth(w - .65 * bench, w + .4, d);
            inner = Math.max(inner, fl + strength * (level * slope + (.8 * wall - level) * upper));
        }
        double target = inner + (h - inner) * smooth(w - shoulder, w + WALL_BAND, d);
        return Math.min(h, target);
    }
    /** The graben over the ground h: lowered by the drop of its fault belts at (delta, s), but never below the level of
     * its sediment fill there (a few blocks of rubble on it), and never raised. */
    private double grabenSection(Rift rf, int x, int z, double h, double delta, double s) {
        if (Math.abs(delta) >= rf.faults.half() + 1) return h;
        double drop = rf.grabenDrop(delta, s);
        if (drop <= 1e-6) return h;
        double fill = rf.floorAt(s) + 0.8 * rubble.fractal(x + 211, z - 97, 23, 2);
        return Math.min(h, Math.max(h - drop, fill));
    }
    /** Width of the wall of a rift beyond its floor (blocks; the terrain grid of 4 blocks makes it a steep slope). */
    static final double WALL_BAND = 2.5;
    /** Widest band beside the walls of a rift any caller asks about (nearRift): the shore of HydrologyDensity.RIFT_SHORE. */
    public static final double RIFT_QUERY_PAD = 40;

    /** Whether (x, z) lies inside a gorge: the drainage network ends there (a sink - no lake fills it, rivers pour in and
     * end on its floor). A graben is relief the network crosses like any other, a fissure too narrow for it. The lava
     * crater of an active volcano is a sink too, where its lake exists (the world checks its lava level). */
    public static boolean sink(List<Object> sites, int x, int z) {
        for (Object o : sites) if (o instanceof Rift rf && rf.edge(x, z) < WALL_BAND) return true;
        return false;
    }

    /** Share of the rain soaking into the ground at (x, z), 0..1. The cone of a young volcano is scoria, ash and broken
     * lava: rain sinks into it and comes out in springs at its foot, its gullies run only in storms (Etna and Fuji carry
     * almost no permanent streams). Surface drainage grows with age as weathering and soil seal the ground (Oregon
     * Cascades: no channels on lavas younger than about 10^5 years, dense networks on those of 10^6 - Jefferson et al.
     * 2010). Active 0.9, dormant 0.75, extinct 0.3 of the rain, over the cone and fading out at its foot. Calderas keep
     * their runoff (their lakes are fed by the ring). Without it the gullies of a young cone gathered the rain into
     * permanent cascading streams (seed 31337, SE flank of X-2701 Z-7563: two new streams; none with it). */
    public static double infiltration(List<Object> sites, int x, int z) {
        double best = 0;
        for (Object o : sites) {
            if (!(o instanceof Volcano v) || v.kind == Kind.CALDERA) continue;
            double k = v.stage == Stage.ACTIVE ? 0.9 : v.stage == Stage.DORMANT ? 0.75 : 0.3, u;
            if (v.kind == Kind.CINDER) {
                u = Double.POSITIVE_INFINITY;
                for (int c = 0; c < v.coneX.length; c++) u = Math.min(u, Math.hypot(x - v.coneX[c], z - v.coneZ[c]) / v.coneR[c]);
            } else u = Math.hypot(x - v.x, z - v.z) / Math.max(1, v.radius);
            best = Math.max(best, k * (1 - smooth(0.7, 1.0, u)));
        }
        return best;
    }

    /** Share of volcanic rock at the surface at (x, z), 0..1: the edifice of a volcano (cone, caldera ring and floor,
     * cinder cones, vent cones) and its lava flows, fading out just beyond their edge. Karst needs soluble rock: no
     * doline, pothole or inclined cave entrance opens in a volcano (a doline 95 blocks deep stood on the flank of a
     * stratovolcano, seed 31337 X-2930 Z-7581). Volcanic rock has its own caves (lava tubes), not the karst galleries. */
    public static double volcanicGround(List<Object> sites, int x, int z) {
        double best = 0;
        for (Object o : sites) {
            if (!(o instanceof Volcano v)) continue;
            double u;
            if (v.kind == Kind.CINDER) {
                u = Double.POSITIVE_INFINITY;
                for (int c = 0; c < v.coneX.length; c++) u = Math.min(u, Math.hypot(x - v.coneX[c], z - v.coneZ[c]) / v.coneR[c]);
            } else {
                double dx = x - v.x, dz = z - v.z;
                u = Math.hypot(dx, dz) / Math.max(1, v.radius * v.outline(Math.atan2(dz, dx)));
            }
            // Fade smoothly to 0 strictly inside v.reach() (following the cone's lobed outline) so touching() never clips
            // volcanicGround from 0.74 -> 0 along a compass circle and LandBiomeRules.ditherV shapes the border (iter53 R3-3).
            best = Math.max(best, 1 - smooth(0.80, 1.00, u));
            if (best >= 1) return 1;
            if (v.lavaFlows.length > 0) {
                best = Math.max(best, 1 - smooth(1.0, 1.6, v.flowQ(x, z, null)));
                // Round a parasitic cone the mask fades out as round the cone and the flows: a hard switch at its foot
                // made a ring step in the gates of the karst entrances (audit 01.12 M-5).
                for (Flow f : v.lavaFlows) best = Math.max(best, 1 - smooth(1.0, 1.3, f.ventU(x, z)));
                if (best >= 1) return 1;
            }
        }
        return best;
    }

    /** Blocks from the outer edge of the walls of the gorges containing (x, z) (the deepest of them), or NaN outside every
     * gorge. */
    public static double riftInside(List<Object> sites, int x, int z) {
        double in = Double.NaN;
        for (Object o : sites)
            if (o instanceof Rift rf) {
                double v = WALL_BAND - rf.edge(x, z);
                if (v > 0 && !(v <= in)) in = v;
            }
        return in;
    }

    /** Whether (x, z) lies within margin blocks beyond the walls of a gorge or of a crack (the cracks of a fissure, the
     * ends of a gorge): the open air of a rift, where no native spring or lava lake opens in its walls (RoadLakeGuard) and
     * the drainage field keeps its banks above the sea (HydroField riftShore). Not a graben: its scarps are relief. */
    public static boolean nearRift(List<Object> sites, int x, int z, double margin) {
        for (Object o : sites)
            if (o instanceof Rift rf && (rf.edge(x, z) < WALL_BAND + margin || rf.crackEdge(x + 0.5, z + 0.5) < WALL_BAND + margin)) return true;
        return false;
    }
    /** Whether (x, z) lies within margin blocks beyond the walls of a gorge (its open air reaches below the sea level: no
     * native sea fill there, seaFree). */
    public static boolean nearGorge(List<Object> sites, int x, int z, double margin) {
        for (Object o : sites) if (o instanceof Rift rf && rf.edge(x, z) < WALL_BAND + margin) return true;
        return false;
    }
    /** Whether a crack of a rift among the sites may reach (x, z) (its box holds the point). */
    public static boolean hasCracks(List<Object> sites) {
        for (Object o : sites) if (o instanceof Rift rf && rf.cracks.count() > 0) return true;
        return false;
    }

    /** The ground at (x, z) with the cracks of the rifts cut into it (user request 02.12): a fissure, the ends of a gorge.
     * They are cut after the drainage model, which never sees them (narrower than its lattice and its terrain grid), into
     * its ground terrain, and only where its field is dry: dry is its dry-bank mask there (HydrologyDensity dry_banks: 0
     * by rivers and lakes, 1 from 28 blocks away, times 1 - volcanicGround - the same reads every chunk makes). A crack
     * fades out toward the water (no crack holds or crosses water - like the karst entrances, which this mask gates too),
     * and stops on the edifices of volcanoes, where the mask is 0 whatever the water. Each column is cut from its own
     * ground down: nothing hangs over a crack. Returns terrain where no crack is cut. */
    public static double crackGround(List<Object> sites, int x, int z, double terrain, java.util.function.DoubleSupplier dry) {
        double cut = Double.NaN;
        double[] n = new double[3];
        for (Object o : sites) {
            if (!(o instanceof Rift rf) || rf.cracks.count() == 0 || !rf.nearest(x + 0.5, z + 0.5, n)) continue;
            double c = rf.crackCut(n[0] * n[2], n[1], x, z, terrain);
            if (!Double.isNaN(c) && !(c >= cut)) cut = c;
        }
        if (Double.isNaN(cut)) return terrain;
        double open = crackGate(sites, x, z, dry);
        return open <= 0 ? terrain : terrain - (terrain - cut) * open;
    }
    /** Share of the depth of a crack cut at (x, z): the dry-bank mask without the volcanic share folded in, 0 on volcanic
     * ground (over a half). */
    static double crackGate(List<Object> sites, int x, int z, java.util.function.DoubleSupplier dry) {
        double vg = volcanicGround(sites, x, z);
        if (vg > 0.5) return 0;
        double g = dry.getAsDouble();
        if (vg > 0) g /= 1 - vg;
        return g < 0.02 ? 0 : Math.min(1, g);
    }
    /** The floor of the crack whose wall the column at (x, z) is, after the gate (the lining of its walls reaches down to
     * it), or NaN where the column is no crack wall or the crack is not cut. terrain is the ground of the column. */
    public static double crackWall(List<Object> sites, int x, int z, double terrain, java.util.function.DoubleSupplier dry) {
        double floor = Double.NaN;
        double[] n = new double[3];
        for (Object o : sites) {
            if (!(o instanceof Rift rf) || rf.cracks.count() == 0 || !rf.nearest(x + 0.5, z + 0.5, n)) continue;
            double f = rf.crackWall(n[0] * n[2], n[1]);
            if (!Double.isNaN(f) && !(f >= floor)) floor = f;
        }
        if (Double.isNaN(floor) || floor >= terrain - 1) return Double.NaN;
        double open = crackGate(sites, x, z, dry);
        if (open <= 0) return Double.NaN;
        double f = terrain - (terrain - floor) * open;
        return f >= terrain - 1 ? Double.NaN : f;
    }
    /** The fissure or gorge whose crack holds or walls (x, z), or null. */
    public static Rift crackAt(List<Object> sites, int x, int z, double margin) {
        for (Object o : sites) if (o instanceof Rift rf && rf.crackEdge(x + 0.5, z + 0.5) < margin) return rf;
        return null;
    }

    /** The axis point of a gorge segment nearest to (cx, cz) when it lies in the cell [cx - half, cx + half) on both axes
     * (each point belongs to one cell: a rift along the line midway between two cell centres was snapped by neither) and
     * the segment is at least 8 blocks wide there (not at its tapering tips), or null. A graben (wider than the lattice
     * spacing) and a fissure (no sink) are never snapped to. */
    public static int[] riftSnap(Rift rf, int cx, int cz, int half) {
        if (rf.kind != RiftKind.GORGE) return null;
        double[] n = new double[3];
        if (!rf.nearest(cx, cz, n)) return null;
        double x0 = cx - half, x1 = cx + half - 1e-6, z0 = cz - half, z1 = cz + half - 1e-6;
        // The segment axes through the nearest point of the base line first (the common case: one segment, no offset).
        double s = n[1];
        double[] p = rf.pointAt(s), nrm = rf.normalAt(s);
        double best = Double.POSITIVE_INFINITY;
        int[] out = null;
        for (int k = 0; k < rf.strands.a().length; k++) {
            if (s <= rf.strands.a()[k] || s >= rf.strands.b()[k] || rf.strandHalf(k, s, 1) < 4 || rf.strandHalf(k, s, -1) < 4) continue;
            double qx = p[0] + nrm[0] * rf.strandOff(k, s), qz = p[1] + nrm[1] * rf.strandOff(k, s);
            if (qx < x0 || qx > x1 || qz < z0 || qz > z1) continue;
            double d = Math.hypot(qx - cx, qz - cz);
            if (d < best) { best = d; out = new int[]{(int) Math.floor(qx), (int) Math.floor(qz)}; }
        }
        if (out != null) return out;
        // The nearest point of the whole axis lies outside the cell, but an axis may still cross it (a corner): the point
        // of a segment axis inside the cell nearest to its centre. Before, 15% of the crossed cells kept their node
        // outside the rift (code audit 27.11 OpenAI K-03).
        for (int k = 0; k < rf.strands.a().length; k++) {
            for (int i = 0; i + 1 < rf.px.length; i++) {
                double sa = Math.max(rf.ps[i], rf.strands.a()[k]), sb = Math.min(rf.ps[i + 1], rf.strands.b()[k]);
                if (sb <= sa) continue;
                double vx = rf.px[i + 1] - rf.px[i], vz = rf.pz[i + 1] - rf.pz[i], l = Math.max(1e-9, Math.hypot(vx, vz));
                double offA = rf.strandOff(k, sa), offB = rf.strandOff(k, sb);
                double ta = (sa - rf.ps[i]) / l, tb = (sb - rf.ps[i]) / l;
                double ax = rf.px[i] + vx * ta - vz / l * offA, az = rf.pz[i] + vz * ta + vx / l * offA;
                double dx = vx * (tb - ta) - vz / l * (offB - offA), dz = vz * (tb - ta) + vx / l * (offB - offA);
                double t0 = 0, t1 = 1;
                double[] pp = {-dx, dx, -dz, dz}, qq = {ax - x0, x1 - ax, az - z0, z1 - az};
                boolean in = true;
                for (int c = 0; c < 4 && in; c++) {
                    if (pp[c] == 0) { if (qq[c] < 0) in = false; }
                    else { double t = qq[c] / pp[c]; if (pp[c] < 0) t0 = Math.max(t0, t); else t1 = Math.min(t1, t); }
                }
                if (!in || t0 > t1) continue;
                double len2 = dx * dx + dz * dz;
                double t = len2 < 1e-9 ? t0 : Math.max(t0, Math.min(t1, ((cx - ax) * dx + (cz - az) * dz) / len2));
                double qx = ax + dx * t, qz = az + dz * t, d = Math.hypot(qx - cx, qz - cz), arc = sa + t * (sb - sa);
                if (d < best && rf.strandHalf(k, arc, 1) >= 4 && rf.strandHalf(k, arc, -1) >= 4) { best = d; out = new int[]{(int) Math.floor(qx), (int) Math.floor(qz)}; }
            }
        }
        return out;
    }
    /** Lava level of an active summit crater: two blocks under the lowest point round its pit (the final ground at 32
     * points three blocks beyond the pit outline, on the crater floor), or NaN when the crater holds no lake (not
     * active, a seamount or a crater near the sea, or a lake under three blocks deep). */
    public double lavaLevel(Volcano v, Ground ground, SiteCache cache) {
        if (!v.lavaCrater()) return Double.NaN;
        double low = Double.POSITIVE_INFINITY;
        for (int k = 0; k < 32; k++) {
            double a = k * Math.PI / 16, d = Math.min(v.pitRadius(a) + 3, v.craterR - 1);
            int px = (int) Math.round(v.x + Math.cos(a) * d), pz = (int) Math.round(v.z + Math.sin(a) * d);
            low = Math.min(low, apply(px, pz, ground.at(px, pz), near(px, pz, ground, cache), ground, cache));
        }
        double centre = apply(v.x, v.z, ground.at(v.x, v.z), near(v.x, v.z, ground, cache), ground, cache);
        double level = Math.floor(low) - 2;
        if (level < centre + 3 || level <= SEA + 3) return Double.NaN;
        return level;
    }

    /** Memo of sites and site ground heights (pure: the same values whichever thread fills them). */
    public interface SiteCache {
        Volcano volcano(int i, int j, Landforms model, Ground ground);
        Crater crater(int i, int j, Landforms model, Ground ground);
        double base(int x, int z, Ground ground);
        default Rift rift(int i, int j, Landforms model, Ground ground) { return model.rift(i, j, ground, this); }
        default Ponor ponor(int i, int j, Landforms model, Ground ground) { return model.ponor(i, j, ground, this); }
        /** Aridity of the climate at (x, z), 0 (humid) .. 1 (hot and dry): a fissure's dry plateau (0 without a climate). */
        default double aridity(int x, int z) { return 0; }
    }

    /** A simple bounded memo for tests and tools. */
    public static final class MapCache implements SiteCache {
        private final java.util.Map<Long, Object> sites = new java.util.concurrent.ConcurrentHashMap<>();
        private final java.util.Map<Long, Double> bases = new java.util.concurrent.ConcurrentHashMap<>();
        private static final Object NONE = new Object();
        @Override public Volcano volcano(int i, int j, Landforms m, Ground g) {
            long key = key(i, j) ^ 0x5555555555555555L;
            Object o = sites.get(key);
            if (o == null) { Volcano v = m.volcano(i, j, g); o = v == null ? NONE : v; trim(); sites.put(key, o); }
            return o == NONE ? null : (Volcano) o;
        }
        @Override public Crater crater(int i, int j, Landforms m, Ground g) {
            long key = key(i, j) ^ 0x2AAAAAAAAAAAAAAAL;
            Object o = sites.get(key);
            if (o == null) { Crater c = m.crater(i, j, g); o = c == null ? NONE : c; trim(); sites.put(key, o); }
            return o == NONE ? null : (Crater) o;
        }
        @Override public Rift rift(int i, int j, Landforms m, Ground g) {
            long key = key(i, j) ^ 0x1234567876543210L;
            Object o = sites.get(key);
            if (o == null) { Rift r = m.rift(i, j, g, this); o = r == null ? NONE : r; trim(); sites.put(key, o); }
            return o == NONE ? null : (Rift) o;
        }
        @Override public Ponor ponor(int i, int j, Landforms m, Ground g) {
            long key = key(i, j) ^ 0x0F0F0F0F0F0F0F0FL;
            Object o = sites.get(key);
            if (o == null) { Ponor p = m.ponor(i, j, g, this); o = p == null ? NONE : p; trim(); sites.put(key, o); }
            return o == NONE ? null : (Ponor) o;
        }
        @Override public double base(int x, int z, Ground g) {
            long k = key(x, z);
            Double v = bases.get(k);
            if (v == null) { v = g.at(x, z); trim(); Double prior = bases.putIfAbsent(k, v); if (prior != null) v = prior; }
            return v;
        }
        private void trim() { if (sites.size() > 8192) sites.clear(); if (bases.size() > 8192) bases.clear(); }
        private static long key(int i, int j) { return GradientNoise.mix(((long) i << 32) ^ (j & 0xFFFFFFFFL)); }
    }

    /** A sum, not a xor: with a xor the cells with odd i and j repeated the volcano or crater of the cell mirrored
     * through the origin ((-i)A ^ (-j)B == iA ^ jB for odd A, B) - a quarter of them had a twin. */
    long cellSeed(int i, int j, long salt) { return GradientNoise.mix(seed ^ GradientNoise.mix(i * 0x9E3779B97F4A7C15L + j * 0xC2B2AE3D27D4EB4FL + salt)); }
    static double smooth(double a, double b, double v) {
        double t = (v - a) / (b - a);
        t = t < 0 ? 0 : t > 1 ? 1 : t;
        return t * t * (3 - 2 * t);
    }
    static double clamp(double v, double lo, double hi) { return v < lo ? lo : v > hi ? hi : v; }
}
