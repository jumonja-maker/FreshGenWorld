package dev.freshgenerator.core;

/** The halls of the cave biomes (user request 01.12: "in the biome caves, the azalea ones above all, the caves are just
 * flat ground; give the cave biomes a character; make open spaces filled with an azalea forest; fill the whole space, not
 * only the floor and the roof - it is nature, nature that has won"). The caves of the world are levels of galleries of a
 * nearly constant section (KarstCaveCompiler, SpeleoCaveCompiler); a cave biome only labelled a piece of them. Here a
 * biome gets a space of its own, by what lies over it:
 * <ul><li><b>garden halls</b> under warm and wet land - the great chambers of the tropical karst under the rain forest
 * (Son Doong and Hang En in Vietnam, the Garden of Eden of Deer Cave in Mulu), where water and roots come through a thin
 * roof and life fills the hall: a landscape of breakdown hills, slopes and pools under a ragged dome; some of them with a
 * skylight where a part of the thin roof fell (the lush caves, CaveGardenDecor);</li>
 * <li><b>ice halls</b> under frozen land - the halls of the ice caves of the limestone Alps (Eisriesenwelt, Dachstein),
 * where the cold air sinks and the water freezes: a floor of frozen pools, columns and curtains of ice (the ice caves,
 * CaveHallDecor);</li>
 * <li><b>dripstone halls</b> in the karst regions - the tall naves of the decorated caves (Carlsbad, Postojna, Skocjan):
 * narrow, high, with rock columns and forests of speleothems over terraced floors (the dripstone caves, CaveHallDecor).</li></ul>
 * A hall is a cluster of overlapping domes (lobes) over a floor with hills, a cone of fallen roof, a slope toward one side
 * (the water gathers there: CaveWater fills the hollows) and a rim that rises to meet the walls; the roof is ragged, with
 * pendants of rock, and rock pillars stand from the floor to the roof. Garden and ice halls stand a little over the upper
 * karst level, dripstone halls over the main level, so the galleries of the level run into them, and a few passages
 * leave their walls.
 * <p>A hall is a function of the seed and of cheap pure inputs only (the ground before the rivers, the climate of the
 * land, the karst levels): the biome search and the fallback resolver read the halls on the server thread, and the
 * drainage model must not be built there (review 01.12). Never under the sea, the coast or volcanic ground; the roof keeps
 * ROOF blocks of rock under the ground before the rivers (a river carves a few blocks into it). The skylight of a garden
 * hall needs dry land round its mouth, read from the drainage model: decided lazily (skyOpen), only by the consumers that
 * run where the model is built anyway (the aquifer of the noise fill cuts it, as the collapse dolines are; the dressing of
 * the hall's floor); the structures keep off every skylight candidate. One candidate per CELL cell. */
public final class CaveHalls {
    public static final int CELL = 288;
    /** Farthest a hall reaches from its centre (lobes and their passages). */
    public static final double REACH = 120;
    /** Rock between the highest point of a dome and the ground before the rivers above it (a river or lake carves a few
     * blocks of it). */
    public static final double ROOF = 24;
    /** Lowest dome a hall keeps (lower: no hall). */
    public static final double MIN_HEIGHT = 14;
    /** The thickest roof a skylight breaks through, and the largest rise of the land round its mouth (no skylight on a
     * slope or a ridge). */
    public static final double SKY_ROOF_MAX = 46, SKY_RELIEF = 9;
    /** Widest reach of a skylight from its axis at the ground (the slumped funnel). */
    public static final double SKY_REACH = 22;

    /** The kinds of hall and their forms. */
    public enum Kind {
        //      chance  radius    aspect     height    lobes  hill hollow period  cone     tilt pillars        passages  sky   lift  main
        GARDEN(0.62,   28, 30,   0.65, 0.35, 18, 24,   3, 3,  12, 4,  30,     6, 8,   6,   3.4, 2.6, 2.2,  3, 4,     0.32, 1.5, false),
        ICE   (0.55,   24, 26,   0.50, 0.40, 16, 20,   2, 3,  5,  3,  36,     0, 6,   3,   2.4, 2.4, 1.6,  3, 3,     0,    1.5, false),
        DRIP  (0.50,   20, 24,   0.40, 0.30, 26, 30,   3, 4,  8,  3,  22,     4, 6,   8,   5.4, 2.2, 2.6,  4, 4,     0,    2.0, true);

        final double chance, radius, radiusVar, aspect, aspectVar, height, heightVar, hill, hollow, period, cone, coneVar, tilt,
                pillars, pillarR, pillarVar, sky, lift;
        final int lobes, lobesVar, passages, passagesVar;
        /** Whether the hall stands over the main karst level (else over the upper one). */
        public final boolean main;
        Kind(double chance, double radius, double radiusVar, double aspect, double aspectVar, double height, double heightVar,
             int lobes, int lobesVar, double hill, double hollow, double period, double cone, double coneVar, double tilt,
             double pillars, double pillarR, double pillarVar, int passages, int passagesVar, double sky, double lift, boolean main) {
            this.chance = chance; this.radius = radius; this.radiusVar = radiusVar; this.aspect = aspect; this.aspectVar = aspectVar;
            this.height = height; this.heightVar = heightVar; this.lobes = lobes; this.lobesVar = lobesVar; this.hill = hill; this.hollow = hollow;
            this.period = period; this.cone = cone; this.coneVar = coneVar; this.tilt = tilt; this.pillars = pillars; this.pillarR = pillarR;
            this.pillarVar = pillarVar; this.passages = passages; this.passagesVar = passagesVar; this.sky = sky; this.lift = lift; this.main = main;
        }
    }

    /** What the land over a hall says. Everything but wet is a cheap pure function (no drainage model). */
    public interface Land {
        /** Ground at (x, z) before the rivers. */
        double ground(int x, int z);
        /** 0..1: how strongly the land over (x, z) favours a hall of a kind; 0 = none (and never under the sea, the coast
         * or volcanic ground). */
        double favour(Kind kind, int x, int z);
        /** Floor of the upper (main: false) or the main karst level (true) at (x, z). */
        double level(boolean main, int x, int z);
        /** Whether a river or lake lies at (x, z) - the drainage model: read only to open a skylight. */
        boolean wet(int x, int z);
        /** Density of the galleries of the upper (main: false) or the main karst level at a point (negative in their air). */
        double gallery(boolean main, int x, int y, int z);
    }
    /** Farthest a hall looks for a gallery of its level beyond its outline (none: no hall - a hall without a way in, ten
     * of 48 dripstone halls of the first build, audit 01.12). */
    public static final double LINK_REACH = 80;

    /** A hall. Lobe arrays hold per lobe: centre x, z, radii a, b, cos, sin, dome height, outline phases. */
    public static final class Hall {
        public final Kind kind;
        public final double x, z, floor0, top;
        public final long seed;
        final int lobes;
        final double[] lobe;
        /** Pillars: x, z, radius. */
        final double[] pillars;
        final int pillarCount;
        /** Breakdown cone on the floor: x, z, radius, height; the slope of the floor. */
        final double coneX, coneZ, coneR, coneH, tiltX, tiltZ;
        final double hill, hollow, period;
        /** Passages leaving the walls: start, bend and end (x, y, z each) and radius; their boxes (with the radius). */
        final double[] passages, passageBox;
        final int passageCount;
        final double minX, maxX, minZ, maxZ;
        /** The box of every column where the density of the hall can differ from rock far away (outerMinX...): its lobes
         * (column) and the boxes of its passages. The way to a gallery may end up to LINK_REACH past the outline - beyond
         * a fixed margin round the lobes it was not carved (code review 01.12). */
        final double outerMinX, outerMaxX, outerMinZ, outerMaxZ;
        final GradientNoise relief, roofNoise;
        /** The skylight candidate: axis x, z at its bottom, radius at the dome, the height it opens from (NaN x: none). */
        public final double skyX, skyZ, skyR, skyY;
        final double skyPhase, skyLeanX, skyLeanZ;
        /** Whether the skylight opened (dry land round its mouth): decided once, by the drainage model (skyOpen). */
        private volatile Boolean open;

        Hall(Kind kind, double x, double z, double floor0, double[] lobe, int lobes, double[] pillars, int pillarCount,
             double coneX, double coneZ, double coneR, double coneH, double tiltX, double tiltZ, double[] passages, int passageCount, long seed,
             double[] sky) {
            this.kind = kind; this.x = x; this.z = z; this.floor0 = floor0; this.lobe = lobe; this.lobes = lobes; this.pillars = pillars; this.pillarCount = pillarCount;
            this.coneX = coneX; this.coneZ = coneZ; this.coneR = coneR; this.coneH = coneH; this.tiltX = tiltX; this.tiltZ = tiltZ;
            this.hill = kind.hill; this.hollow = kind.hollow; this.period = kind.period;
            this.passages = passages; this.passageCount = passageCount; this.seed = seed;
            this.skyX = sky == null ? Double.NaN : sky[0]; this.skyZ = sky == null ? Double.NaN : sky[1];
            this.skyR = sky == null ? 0 : sky[2]; this.skyY = sky == null ? Double.NaN : sky[3]; this.skyPhase = sky == null ? 0 : sky[4];
            this.skyLeanX = sky == null ? 0 : sky[5]; this.skyLeanZ = sky == null ? 0 : sky[6];
            double x0 = x, x1 = x, z0 = z, z1 = z, t = floor0;
            for (int i = 0; i < lobes; i++) {
                int o = i * LOBE;
                double r = Math.max(lobe[o + 2], lobe[o + 3]) * 1.2;
                x0 = Math.min(x0, lobe[o] - r); x1 = Math.max(x1, lobe[o] + r);
                z0 = Math.min(z0, lobe[o + 1] - r); z1 = Math.max(z1, lobe[o + 1] + r);
                t = Math.max(t, floor0 + lobe[o + 6] + 4);
            }
            minX = x0; maxX = x1; minZ = z0; maxZ = z1; top = t;
            passageBox = new double[passageCount * 6];
            // The lobes count within 2 blocks of their box (column), the passages within their own boxes (density).
            double ox0 = x0 - 2, ox1 = x1 + 2, oz0 = z0 - 2, oz1 = z1 + 2;
            for (int c = 0; c < passageCount; c++) {
                int o = c * 10, b = c * 6;
                double r = passages[o + 9] + 1;
                passageBox[b] = Math.min(passages[o], Math.min(passages[o + 3], passages[o + 6])) - r;
                passageBox[b + 1] = Math.min(passages[o + 1], Math.min(passages[o + 4], passages[o + 7])) - r;
                passageBox[b + 2] = Math.min(passages[o + 2], Math.min(passages[o + 5], passages[o + 8])) - r;
                passageBox[b + 3] = Math.max(passages[o], Math.max(passages[o + 3], passages[o + 6])) + r;
                passageBox[b + 4] = Math.max(passages[o + 1], Math.max(passages[o + 4], passages[o + 7])) + r;
                passageBox[b + 5] = Math.max(passages[o + 2], Math.max(passages[o + 5], passages[o + 8])) + r;
                ox0 = Math.min(ox0, passageBox[b]); ox1 = Math.max(ox1, passageBox[b + 3]);
                oz0 = Math.min(oz0, passageBox[b + 2]); oz1 = Math.max(oz1, passageBox[b + 5]);
            }
            outerMinX = ox0; outerMaxX = ox1; outerMinZ = oz0; outerMaxZ = oz1;
            relief = new GradientNoise(seed ^ 0x6A1D3E5BC0FFEE11L);
            roofNoise = new GradientNoise(seed ^ 0x3C6EF372FE94F82BL);
        }

        /** Normalised distance from the outline of the nearest lobe (below 1 inside a lobe), with its dome height. */
        private double rho(double px, double pz, double[] height) {
            double best = Double.MAX_VALUE, h = 0;
            for (int i = 0; i < lobes; i++) {
                int o = i * LOBE;
                double dx = px - lobe[o], dz = pz - lobe[o + 1];
                double u = dx * lobe[o + 4] + dz * lobe[o + 5], v = -dx * lobe[o + 5] + dz * lobe[o + 4];
                double r = Math.sqrt((u / lobe[o + 2]) * (u / lobe[o + 2]) + (v / lobe[o + 3]) * (v / lobe[o + 3]));
                // A ragged outline: bays and spurs of the wall (not a smooth ellipse).
                double th = Math.atan2(v, u);
                r *= 1 + 0.10 * Math.sin(3 * th + lobe[o + 7]) + 0.05 * Math.sin(7 * th + lobe[o + 8]);
                if (r < best) { best = r; h = lobe[o + 6]; }
            }
            if (height != null) height[0] = h;
            return best;
        }

        /** The floor of the hall at (x, z): the base, its slope toward one side, hills, the cone of the fallen roof and the
         * rim that rises to meet the walls. */
        public double floor(double px, double pz) { return floor(px, pz, rho(px, pz, null)); }
        private double floor(double px, double pz, double rho) {
            double f = floor0 + tiltX * (px - x) + tiltZ * (pz - z);
            // Hills of breakdown (and soil, ice, flowstone) and the hollows that hold the pools.
            double n = relief.fractal(px, pz, period, 2);
            f += n > 0 ? hill * n : hollow * n;
            double dc = Math.hypot(px - coneX, pz - coneZ) / coneR;
            if (dc < 1) f += coneH * (1 - dc) * (1 - dc) * (1 + 0.5 * dc);
            // The rim: talus slopes rise toward the wall over the outer quarter of the lobe.
            double rim = (rho - 0.72) / 0.28;
            if (rim > 0) f += 9 * Math.min(1, rim) * Math.min(1, rim);
            return f;
        }

        /** The roof of the hall at (x, z) (the dome of the nearest lobe, ragged, with pendants), or -infinity off it. */
        public double roof(double px, double pz) {
            double[] h = new double[1];
            double rho = rho(px, pz, h);
            return rho >= 1 ? Double.NEGATIVE_INFINITY : roof(px, pz, rho, h[0]);
        }
        private double roof(double px, double pz, double rho, double height) {
            double c = floor0 + height * Math.pow(Math.max(0, 1 - rho * rho), 0.42);
            c += 2.5 * roofNoise.fractal(px, pz, 15, 2);
            // Pendants: knobs and tongues of rock hanging from the roof (the rock between the domes of the solution) - none
            // under a skylight candidate (they hung in the shaft, cut off from the roof round it: review 01.12).
            double p = roofNoise.fractal(pz + 911, px - 377, 11, 1) - 0.22;
            if (p > 0 && !(hasSky() && Math.hypot(px - skyX, pz - skyZ) < skyR * 1.6 + 6)) c -= Math.min(9, 26 * p);
            return c;
        }

        /** The parts of the density at a column that do not change with the height: {normalised distance from the outline,
         * floor, roof, least distance from a pillar's wall} (out must hold 4). */
        public void column(double px, double pz, double[] out) {
            if (px < minX - 2 || px > maxX + 2 || pz < minZ - 2 || pz > maxZ + 2) { out[0] = Double.MAX_VALUE; return; }
            double[] h = new double[1];
            double rho = rho(px, pz, h);
            out[0] = rho;
            if (rho >= 1.05) return;
            out[1] = floor(px, pz, rho);
            out[2] = roof(px, pz, rho, h[0]);
            double pillar = Double.POSITIVE_INFINITY;
            for (int i = 0; i < pillarCount; i++) {
                int o = i * 3;
                pillar = Math.min(pillar, Math.hypot(px - pillars[o], pz - pillars[o + 1]) - pillars[o + 2]);
            }
            out[3] = pillar;
        }
        /** Density of the hall at a point from its column (column): negative in its air (about -0.1 per block of air round
         * the point), positive in the rock, at most bound. */
        public double density(double px, double py, double pz, double bound, double[] column) {
            double best = bound;
            if (column[0] < 1.05 && py >= floor0 - 14 && py <= top + 4) {
                // Inside: the least of the air under the roof, over the floor, the way to the outline and to a pillar.
                double in = Math.min(Math.min(py - column[1], column[2] - py), Math.min((1 - column[0]) * 30, column[3]));
                best = Math.min(best, -0.1 * in);
            }
            // The passages leaving the walls (into the karst round the hall): only those whose box can be nearer than the
            // bound (each sample near a hall tested up to fourteen segments).
            for (int i = 0; i < passageCount; i++) {
                int o = i * 10, b = i * 6;
                if (px < passageBox[b] || py < passageBox[b + 1] || pz < passageBox[b + 2]
                        || px > passageBox[b + 3] || py > passageBox[b + 4] || pz > passageBox[b + 5]) continue;
                double r = passages[o + 9];
                double d = Math.min(segment(px, py, pz, o, o + 3), segment(px, py, pz, o + 3, o + 6)) / r;
                best = Math.min(best, d * d - 1);
            }
            return best;
        }
        /** The same, the column computed here. */
        public double density(double px, double py, double pz, double bound) {
            double[] c = new double[4];
            column(px, pz, c);
            return density(px, py, pz, bound, c);
        }
        private double segment(double px, double py, double pz, int a, int b) {
            double ax = passages[a], ay = passages[a + 1], az = passages[a + 2];
            double vx = passages[b] - ax, vy = passages[b + 1] - ay, vz = passages[b + 2] - az;
            double wx = px - ax, wy = py - ay, wz = pz - az;
            double t = (wx * vx + wy * vy + wz * vz) / Math.max(1e-9, vx * vx + vy * vy + vz * vz);
            t = t < 0 ? 0 : t > 1 ? 1 : t;
            double dx = wx - t * vx, dy = wy - t * vy, dz = wz - t * vz;
            return Math.sqrt(dx * dx + dy * dy + dz * dz);
        }

        /** Whether (x, y, z) lies in the hall or within margin blocks of it (its lobes, between its floor base and its top;
         * the passages aside): the reach of the hall's biome. */
        public boolean near(double px, double py, double pz, double margin) {
            if (px < minX - margin || px > maxX + margin || pz < minZ - margin || pz > maxZ + margin) return false;
            if (py < floor0 - 4 - margin || py > top + margin) return false;
            for (int i = 0; i < lobes; i++) {
                int o = i * LOBE;
                double dx = px - lobe[o], dz = pz - lobe[o + 1];
                double u = dx * lobe[o + 4] + dz * lobe[o + 5], v = -dx * lobe[o + 5] + dz * lobe[o + 4];
                double a = lobe[o + 2] * 1.15 + margin, b = lobe[o + 3] * 1.15 + margin;
                if ((u / a) * (u / a) + (v / b) * (v / b) < 1) return true;
            }
            return false;
        }

        /** Whether the hall has a skylight candidate (the structures keep off it whether it opened or not). */
        public boolean hasSky() { return !Double.isNaN(skyX); }
        /** Whether the skylight opened: a candidate with no river or lake near its mouth (the drainage model, read once).
         * The centre and three rings round it, their points at most 1.5 blocks apart (a stream two blocks wide cannot pass
         * between them, review 01.12): the funnel reaches skyR + 7 blocks from the axis. */
        public boolean skyOpen(Land land) {
            if (!hasSky()) return false;
            Boolean o = open;
            if (o != null) return o;
            boolean ok = !land.wet((int) Math.floor(skyX), (int) Math.floor(skyZ));
            for (double qr : new double[]{skyR + 3, skyR + 9, SKY_REACH}) {
                int n = (int) Math.ceil(2 * Math.PI * qr / 1.5);
                for (int q = 0; q < n && ok; q++) {
                    double qa = q * 2 * Math.PI / n;
                    ok = !land.wet((int) Math.floor(skyX + Math.cos(qa) * qr), (int) Math.floor(skyZ + Math.sin(qa) * qr));
                }
                if (!ok) break;
            }
            open = ok;
            return ok;
        }
        /** Whether (x, y, z) lies in the open shaft of the skylight candidate, given the ground at the column (before the
         * rivers): a ragged shaft from the dome up, leaning a little, with bulges and necks, wider in the slumped funnel of
         * the last 7 blocks under the ground. It reaches down into the air of the hall under every column of it (the roof
         * there, two blocks into the interpolated crust): a shaft that stopped over a low part of the roof left rock hanging
         * between them (review 01.12). Its lean leaves a straight way down for the light (it falls vertically). */
        public boolean skyShaft(double px, double py, double pz, double ground) {
            if (!hasSky() || py > ground + 2 || py < skyY - 12) return false;
            double t = py - skyY;
            double dx = px - (skyX + skyLeanX * t), dz = pz - (skyZ + skyLeanZ * t), th = Math.atan2(dz, dx);
            double r = skyR * (1 + 0.22 * Math.sin(3 * th + skyPhase) + 0.12 * Math.sin(5 * th - 2 * skyPhase + 0.15 * t)
                    + 0.07 * Math.sin(9 * th + skyPhase)) * (1 + 0.18 * Math.sin(t / 5.5 + skyPhase));
            double funnel = py - (ground - 7);
            if (funnel > 0) r += 0.9 * funnel;
            if (dx * dx + dz * dz >= r * r) return false;
            if (py >= skyY - 3) return true;
            double roof = roof(px, pz);
            return roof != Double.NEGATIVE_INFINITY && py >= roof - 2;
        }
        /** Horizontal distance from the axis of the skylight at its bottom (infinity without a candidate). */
        public double fromSky(double px, double pz) { return hasSky() ? Math.hypot(px - skyX, pz - skyZ) : Double.POSITIVE_INFINITY; }

        /** Whether the column (x, z) lies inside the outline of the hall (a lobe). */
        public boolean inside(double px, double pz) {
            if (px < minX || px > maxX || pz < minZ || pz > maxZ) return false;
            return rho(px, pz, null) < 1;
        }
        /** Normalised distance from the outline (below 1 inside). */
        public double outline(double px, double pz) { return rho(px, pz, null); }
        /** Horizontal distance from the cone of fallen roof, in its radii. */
        public double fromCone(double px, double pz) { return Math.hypot(px - coneX, pz - coneZ) / coneR; }
        /** Horizontal distance from the axis of the nearest pillar, minus its radius (negative inside one; infinity without). */
        public double fromPillar(double px, double pz) {
            double best = Double.POSITIVE_INFINITY;
            for (int i = 0; i < pillarCount; i++) best = Math.min(best, Math.hypot(px - pillars[i * 3], pz - pillars[i * 3 + 1]) - pillars[i * 3 + 2]);
            return best;
        }
        /** The lowest the floor of the hall goes (its hollows): the bottom of its biome and of what may stand in it. */
        public double bottom() { return floor0 - 12; }
        public double minX() { return minX; }
        public double maxX() { return maxX; }
        public double minZ() { return minZ; }
        public double maxZ() { return maxZ; }
        /** Whether the density of the hall may differ from the bound at column (x, z): within its lobes' box (2 blocks
         * round it) or a passage's box. Elsewhere density(...) returns its bound whatever the height. */
        public boolean reaches(double px, double pz) { return px >= outerMinX && px <= outerMaxX && pz >= outerMinZ && pz <= outerMaxZ; }
    }

    /** Values per lobe in Hall.lobe. */
    static final int LOBE = 9;

    /** The way from a hall to the galleries of its level: an empty array where a gallery opens into the hall itself (its
     * air at the gallery's height, every three blocks over the main dome), {gallery x, z, y, start x, z} of the nearest
     * gallery round it, or null where none comes within LINK_REACH of its outline. */
    private static double[] link(Hall hall, Land land) {
        boolean main = hall.kind.main;
        double x = hall.x, z = hall.z, radius = hall.lobe[2];
        double[] lobe = hall.lobe;
        for (double px = hall.minX(); px <= hall.maxX(); px += 3) for (double pz = hall.minZ(); pz <= hall.maxZ(); pz += 3) {
            if (hall.outline(px, pz) >= 0.95) continue;
            int bx = (int) Math.floor(px), bz = (int) Math.floor(pz);
            double gy = land.level(main, bx, bz);
            // The gallery's air at its middle height where the hall's air is too (over the floor, under the roof).
            if (land.gallery(main, bx, (int) Math.floor(gy), bz) < -0.2 && hall.density(px, Math.floor(gy) + 0.5, pz, 2) < 0) return new double[0];
        }
        // Round it: the nearest gallery, ring by ring.
        for (double r = radius + 6; r <= radius * 1.2 + LINK_REACH; r += 6) {
            int n = (int) Math.ceil(2 * Math.PI * r / 6);
            for (int q = 0; q < n; q++) {
                double a = q * 2 * Math.PI / n;
                int px = (int) Math.floor(x + Math.cos(a) * r), pz = (int) Math.floor(z + Math.sin(a) * r);
                int py = (int) Math.floor(land.level(main, px, pz));
                if (land.gallery(main, px, py, pz) >= -0.2) continue;
                // From inside the main dome toward it (0.7 of the dome's radius that way: a passage starting in the rock
                // beyond the wall would not reach the hall's air).
                double ca = Math.cos(a), sa = Math.sin(a), u = ca * lobe[4] + sa * lobe[5], v = -ca * lobe[5] + sa * lobe[4];
                double wr = 0.7 / Math.sqrt((u / lobe[2]) * (u / lobe[2]) + (v / lobe[3]) * (v / lobe[3]));
                return new double[]{px + 0.5, pz + 0.5, py, x + ca * wr, z + sa * wr};
            }
        }
        return null;
    }

    private final long seed;
    public CaveHalls(long seed) { this.seed = seed; }

    /** The hall of cell (i, j) over the given land, or null where the cell holds none. Its kind is the one the land at its
     * centre favours most (by its chance); every point its domes stand under and round them must favour that kind too. */
    public Hall hall(int i, int j, Land land) {
        long cs = GradientNoise.mix(seed ^ GradientNoise.mix(i * 0x9E3779B97F4A7C15L + j * 0xC2B2AE3D27D4EB4FL + 0x6A2D3EL));
        double roll = GradientNoise.unit(cs, 1, 0);
        if (roll >= 0.62) return null;
        double x = (i + 0.2 + 0.6 * GradientNoise.unit(cs, 2, 0)) * CELL, z = (j + 0.2 + 0.6 * GradientNoise.unit(cs, 3, 0)) * CELL;
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
        Kind kind = null; double best = 0;
        for (Kind k : Kind.values()) {
            double f = k.chance * land.favour(k, ix, iz);
            if (f > best) { best = f; kind = k; }
        }
        if (kind == null || roll >= best) return null;
        double s = GradientNoise.unit(cs, 4, 0);
        double radius = kind.radius + kind.radiusVar * s, aspect = kind.aspect + kind.aspectVar * GradientNoise.unit(cs, 5, 0);
        double angle = Math.PI * GradientNoise.unit(cs, 6, 0);
        // The floor stands a little over its karst level: the galleries open into the hall as channels in the floor (at
        // their own floor a gallery flattened the hills of the hall, 01.12).
        double floor0 = land.level(kind.main, ix, iz) + kind.lift;
        double height = kind.height + kind.heightVar * GradientNoise.unit(cs, 7, 0) * (0.55 + 0.45 * s);
        // The lobes: a main dome and side domes overlapping it.
        int lobes = kind.lobes + (int) (GradientNoise.unit(cs, 8, 0) * kind.lobesVar);
        double[] lobe = new double[lobes * LOBE];
        for (int k = 0; k < lobes; k++) {
            int o = k * LOBE;
            double a, b, h, cx, cz, rot;
            if (k == 0) { cx = x; cz = z; a = radius; b = radius * aspect; h = height; rot = angle; }
            else {
                // A dripstone hall grows along its nave (the joint it follows); the others round about.
                double dir = kind == Kind.DRIP ? angle + (GradientNoise.unit(cs, 20 + k, 1) < 0.5 ? 0 : Math.PI) + 0.5 * (GradientNoise.unit(cs, 20 + k, 9) - 0.5)
                        : 2 * Math.PI * GradientNoise.unit(cs, 20 + k, 1);
                double off = radius * (0.45 + 0.35 * GradientNoise.unit(cs, 20 + k, 2));
                cx = x + Math.cos(dir) * off; cz = z + Math.sin(dir) * off;
                a = radius * (0.42 + 0.33 * GradientNoise.unit(cs, 20 + k, 3)); b = a * (0.6 + 0.4 * GradientNoise.unit(cs, 20 + k, 4));
                h = height * (0.55 + 0.35 * GradientNoise.unit(cs, 20 + k, 5));
                rot = kind == Kind.DRIP ? angle + 0.4 * (GradientNoise.unit(cs, 20 + k, 6) - 0.5) : Math.PI * GradientNoise.unit(cs, 20 + k, 6);
            }
            lobe[o] = cx; lobe[o + 1] = cz; lobe[o + 2] = a; lobe[o + 3] = b; lobe[o + 4] = Math.cos(rot); lobe[o + 5] = Math.sin(rot);
            lobe[o + 6] = h; lobe[o + 7] = 2 * Math.PI * GradientNoise.unit(cs, 20 + k, 7); lobe[o + 8] = 2 * Math.PI * GradientNoise.unit(cs, 20 + k, 8);
        }
        // The land over the hall and round it: the centre and two rings round every lobe (0.7 and 1.15 of its radii - its
        // edge and the rock beyond it, where the aquifer of the coast would put its water into the hall, review 01.12) must
        // favour the kind; the roof keeps its rock under the ground (the domes lowered to fit; a hall whose main dome would
        // stay lower than MIN_HEIGHT is none).
        double ceiling = Double.MAX_VALUE;
        for (int k = 0; k < lobes; k++) {
            int o = k * LOBE;
            for (int q = 0; q < 17; q++) {
                double qa = q == 0 ? 0 : (q - 1) * Math.PI / 4 + (q > 8 ? Math.PI / 8 : 0), qr = q == 0 ? 0 : q <= 8 ? 0.7 : 1.15;
                int px = (int) Math.floor(lobe[o] + Math.cos(qa) * lobe[o + 2] * qr), pz = (int) Math.floor(lobe[o + 1] + Math.sin(qa) * lobe[o + 3] * qr);
                if (land.favour(kind, px, pz) <= 0) return null;
                if (q <= 8) ceiling = Math.min(ceiling, land.ground(px, pz) - ROOF);
            }
        }
        double room = ceiling - floor0 - 3; // the roof noise lifts a dome by up to 3 blocks
        if (room < MIN_HEIGHT) return null;
        for (int k = 0; k < lobes; k++) lobe[k * LOBE + 6] = Math.min(lobe[k * LOBE + 6], room);
        // Pillars: rock columns standing from the floor to the roof inside the main dome.
        int pillarCount = (int) (GradientNoise.unit(cs, 9, 0) * kind.pillars);
        double[] pillars = new double[pillarCount * 3];
        for (int k = 0; k < pillarCount; k++) {
            double dir = 2 * Math.PI * GradientNoise.unit(cs, 40 + k, 1), off = radius * 0.6 * Math.sqrt(GradientNoise.unit(cs, 40 + k, 2));
            pillars[k * 3] = x + Math.cos(dir) * off; pillars[k * 3 + 1] = z + Math.sin(dir) * off * (kind == Kind.DRIP ? aspect : 1);
            pillars[k * 3 + 2] = kind.pillarR + kind.pillarVar * GradientNoise.unit(cs, 40 + k, 3);
        }
        // The cone of fallen roof (in an ice hall a mound of ice, in a dripstone hall a flowstone mound): off the centre.
        double cd = 2 * Math.PI * GradientNoise.unit(cs, 10, 0), co = radius * 0.35 * GradientNoise.unit(cs, 11, 0);
        double coneX = x + Math.cos(cd) * co, coneZ = z + Math.sin(cd) * co;
        double coneR = radius * (0.32 + 0.22 * GradientNoise.unit(cs, 12, 0)), coneH = Math.min(kind.cone + kind.coneVar * GradientNoise.unit(cs, 13, 0), lobe[6] * 0.4);
        // The slope toward a side of its own.
        double td = 2 * Math.PI * GradientNoise.unit(cs, 14, 0), tk = kind.tilt * GradientNoise.unit(cs, 15, 0) / radius;
        double tiltX = Math.cos(td) * tk, tiltZ = Math.sin(td) * tk;
        // Passages leave the walls at the floor and run 24-60 blocks into the rock (into the karst round the hall), gently
        // inclined, bending once; a passage whose end would come under the coast or volcanic ground is left out.
        int planned = kind.passages + (int) (GradientNoise.unit(cs, 16, 0) * kind.passagesVar), passageCount = 0;
        double[] passages = new double[planned * 10];
        for (int k = 0; k < planned; k++) {
            int o = passageCount * 10, lo = (int) (GradientNoise.unit(cs, 60 + k, 1) * lobes) * LOBE;
            double dir = 2 * Math.PI * GradientNoise.unit(cs, 60 + k, 2), ca = Math.cos(dir), sa = Math.sin(dir);
            double wx = lobe[lo] + ca * lobe[lo + 2] * 0.85, wz = lobe[lo + 1] + sa * lobe[lo + 3] * 0.85;
            double wy = floor0 + 2.5 + 4 * GradientNoise.unit(cs, 60 + k, 3);
            double len = 24 + 36 * GradientNoise.unit(cs, 60 + k, 4), elev = (GradientNoise.unit(cs, 60 + k, 5) - 0.5) * 0.35;
            double bend = (GradientNoise.unit(cs, 60 + k, 6) - 0.5) * 1.2;
            double mx = wx + ca * len * 0.5, mz = wz + sa * len * 0.5, my = wy + elev * len * 0.5;
            double bx = ca * Math.cos(bend) - sa * Math.sin(bend), bz = ca * Math.sin(bend) + sa * Math.cos(bend);
            double ex = mx + bx * len * 0.5, ez = mz + bz * len * 0.5;
            if (land.favour(kind, (int) Math.floor(ex), (int) Math.floor(ez)) <= 0 || land.favour(kind, (int) Math.floor(mx), (int) Math.floor(mz)) <= 0) continue;
            passages[o] = wx; passages[o + 1] = wy; passages[o + 2] = wz;
            passages[o + 3] = mx; passages[o + 4] = my; passages[o + 5] = mz;
            passages[o + 6] = ex; passages[o + 7] = my + elev * 0.6 * len * 0.5; passages[o + 8] = ez;
            passages[o + 9] = 2.8 + 1.2 * GradientNoise.unit(cs, 60 + k, 7);
            passageCount++;
        }
        // The skylight candidate of a garden hall: a part of the thin roof of the main dome fell, where the land over it is
        // level (whether it is dry is read later, from the drainage model: Hall.skyOpen).
        double[] sky = null;
        if (GradientNoise.unit(cs, 17, 0) < kind.sky) {
            double sd = 2 * Math.PI * GradientNoise.unit(cs, 18, 0), so = radius * aspect * (0.1 + 0.3 * GradientNoise.unit(cs, 19, 0));
            double sx = x + Math.cos(sd) * so, sz = z + Math.sin(sd) * so, sr = 3.5 + 2.5 * GradientNoise.unit(cs, 20, 0);
            // The dome over the axis (its mean height there: the roof noise moves it by a few blocks; the shaft reaches down
            // to the roof under each of its columns).
            double u = so / radius, vv = so / (radius * aspect), rho = Math.min(0.95, Math.max(u * Math.abs(Math.cos(sd - angle)), vv * Math.abs(Math.sin(sd - angle))));
            double domeY = floor0 + lobe[6] * Math.pow(Math.max(0, 1 - rho * rho), 0.42);
            double g0 = land.ground((int) Math.floor(sx), (int) Math.floor(sz)), lo = g0, hi = g0;
            boolean ok = g0 - domeY <= SKY_ROOF_MAX && g0 - domeY >= ROOF && land.favour(kind, (int) Math.floor(sx), (int) Math.floor(sz)) > 0;
            for (int q = 0; q < 16 && ok; q++) {
                double qa = q * Math.PI / 8, qr = q % 2 == 0 ? sr + 8 : SKY_REACH;
                double gq = land.ground((int) Math.floor(sx + Math.cos(qa) * qr), (int) Math.floor(sz + Math.sin(qa) * qr));
                lo = Math.min(lo, gq); hi = Math.max(hi, gq);
            }
            if (ok && hi - lo <= SKY_RELIEF) {
                // A lean of up to 14 degrees, but never more than 0.8 radius over the whole shaft: some of its columns
                // stay open straight from the sky to the floor.
                double lean = Math.min(Math.tan(Math.toRadians(4 + 10 * GradientNoise.unit(cs, 22, 0))), 0.8 * sr / Math.max(1, g0 - domeY + 6));
                double dir = 2 * Math.PI * GradientNoise.unit(cs, 23, 0);
                sky = new double[]{sx, sz, sr, domeY - 6, 2 * Math.PI * GradientNoise.unit(cs, 21, 0), lean * Math.cos(dir), lean * Math.sin(dir)};
            }
        }
        Hall hall = new Hall(kind, x, z, floor0, lobe, lobes, pillars, pillarCount, coneX, coneZ, coneR, coneH, tiltX, tiltZ,
                java.util.Arrays.copyOf(passages, passageCount * 10), passageCount, cs, sky);
        // A way in: a gallery of the level opens into the hall where it crosses it under the roof and over the floor; else a
        // passage leads from inside the main dome (over its floor there) to the nearest gallery round it (looked for in
        // rings at the gallery's height, every six blocks out to LINK_REACH). A hall that no gallery comes near is none.
        double[] link = link(hall, land);
        if (link == null) return null;
        if (link.length == 0) return hall;
        double[] more = java.util.Arrays.copyOf(passages, passageCount * 10 + 10);
        int o = passageCount * 10;
        double wy = hall.floor(link[3], link[4]) + 2.5, gy = link[2], mx = (link[3] + link[0]) / 2, mz = (link[4] + link[1]) / 2;
        more[o] = link[3]; more[o + 1] = wy; more[o + 2] = link[4];
        more[o + 3] = mx; more[o + 4] = (wy + gy) / 2; more[o + 5] = mz;
        more[o + 6] = link[0]; more[o + 7] = gy; more[o + 8] = link[1];
        more[o + 9] = 3.2;
        return new Hall(kind, x, z, floor0, lobe, lobes, pillars, pillarCount, coneX, coneZ, coneR, coneH, tiltX, tiltZ,
                more, passageCount + 1, cs, sky);
    }
}
