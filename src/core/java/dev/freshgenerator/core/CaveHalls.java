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
    /** Includes both the upper bound on a winding ice passage's reach and its widest swell. */
    public static final double STRUCTURE_REACH = 162;
    /** Rock between the highest point of a dome and the ground before the rivers above it (a river or lake carves a few
     * blocks of it). */
    public static final double ROOF = 24;
    /** Lowest dome a hall keeps (lower: no hall). */
    public static final double MIN_HEIGHT = 14;
    /** The thickest roof a skylight breaks through, and the largest rise of the land round its mouth (no skylight on a
     * slope or a ridge). */
    public static final double SKY_ROOF_MAX = 46, SKY_RELIEF = 9;
    private static final double ICE_SKY_ROOF_MAX = 56;
    /** Widest reach of a skylight from its axis at the ground (the slumped funnel). */
    public static final double SKY_REACH = 22;

    /** The kinds of hall and their forms. */
    public enum Kind {
        //      chance  radius    aspect     height    lobes  hill hollow period  cone     tilt pillars        passages  sky   lift  main
        GARDEN(0.62,   28, 30,   0.65, 0.35, 18, 24,   3, 3,  12, 4,  30,     6, 8,   6,   3.4, 2.6, 2.2,  3, 4,     0.32, 1.5, false),
        ICE   (0.55,   24, 26,   0.42, 0.52, 20, 26,   2, 3,  5,  3,  36,     0, 6,   3,   2.4, 2.4, 1.6,  3, 3,     0.38, 1.5, false),
        DEEP_ICE(0.24, 34, 22,   0.51, 0.30, 24, 18,   2, 3,  5,  3,  34,     1, 5,   4,   5.0, 3.0, 2.6,  2, 3,     0,    2.0, true),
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

    public enum Level { UPPER, MAIN, DEEP, LOWER }
    public static Level levelOf(Kind kind) { return kind == Kind.DEEP_ICE ? Level.DEEP : kind.main ? Level.MAIN : Level.UPPER; }
    private static boolean ice(Kind kind) { return kind == Kind.ICE || kind == Kind.DEEP_ICE; }

    /** What the land over a hall says. Everything but wet is a cheap pure function (no drainage model). */
    public interface Land {
        /** Ground at (x, z) before the rivers. */
        double ground(int x, int z);
        /** 0..1: how strongly the land over (x, z) favours a hall of a kind; 0 = none (and never under the sea, the coast
         * or volcanic ground). */
        double favour(Kind kind, int x, int z);
        /** Floor of the upper (main: false) or the main karst level (true) at (x, z). */
        double level(Level level, int x, int z);
        /** Lowest safe floor in the cold rock at this column. */
        double iceFloorLimit(int x, int z);
        /** Actual upper/deep tier boundary. Positive infinity denotes an unfrozen column. */
        double iceSplit(int x, int z);
        /** Whether a river or lake lies at (x, z) - the drainage model: read only to open a skylight. */
        boolean wet(int x, int z);
        /** Density of the galleries of the upper (main: false) or the main karst level at a point (negative in their air). */
        double gallery(Level level, int x, int y, int z);
    }
    /** Farthest a hall looks for a gallery of its level beyond its outline (none: no hall - a hall without a way in, ten
     * of 48 dripstone halls of the first build, audit 01.12). */
    public static final double LINK_REACH = 80;

    /** A hall. Lobe arrays hold per lobe: centre x, z, radii a, b, cos, sin, dome height, outline phases. */
    public static final class Hall {
        public final Kind kind;
        /** Architectural style (0..3, seeded per hall) controlling cave silhouette, floor relief, ceiling vault and interior decor. */
        public final int style;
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
        final IcePassage[] icePassages;
        final double minX, maxX, minZ, maxZ;
        /** The box of every column where the density of the hall can differ from rock far away (outerMinX...): its lobes
         * (column) and the boxes of its passages. */
        final double outerMinX, outerMaxX, outerMinZ, outerMaxZ, outerMinY, outerMaxY;
        final GradientNoise relief, roofNoise;
        /** The skylight candidate: axis x, z at its bottom, radius at the dome, the height it opens from (NaN x: none). */
        public final double skyX, skyZ, skyR, skyY;
        final double skyPhase, skyLeanX, skyLeanZ;
        /** Whether the skylight opened (dry land round its mouth): decided once, by the drainage model (skyOpen). */
        private volatile Boolean open;

        Hall(Kind kind, int style, double x, double z, double floor0, double[] lobe, int lobes, double[] pillars, int pillarCount,
             double coneX, double coneZ, double coneR, double coneH, double tiltX, double tiltZ, double[] passages, int passageCount, long seed,
             double[] sky, IcePassage[] icePassages) {
            this.icePassages = icePassages;
            this.kind = kind; this.style = style; this.x = x; this.z = z; this.floor0 = floor0; this.lobe = lobe; this.lobes = lobes; this.pillars = pillars; this.pillarCount = pillarCount;
            this.coneX = coneX; this.coneZ = coneZ; this.coneR = coneR; this.coneH = coneH; this.tiltX = tiltX; this.tiltZ = tiltZ;
            this.hill = kind.hill; this.hollow = kind.hollow; this.period = kind.period;
            this.passages = passages; this.passageCount = passageCount; this.seed = seed;
            this.skyX = sky == null ? Double.NaN : sky[0]; this.skyZ = sky == null ? Double.NaN : sky[1];
            this.skyR = sky == null ? 0 : sky[2]; this.skyY = sky == null ? Double.NaN : sky[3]; this.skyPhase = sky == null ? 0 : sky[4];
            this.skyLeanX = sky == null ? 0 : sky[5]; this.skyLeanZ = sky == null ? 0 : sky[6];
            double x0 = x, x1 = x, z0 = z, z1 = z, t = floor0;
            for (int i = 0; i < lobes; i++) {
                int o = i * LOBE;
                double r = Math.max(lobe[o + 2], lobe[o + 3]) * 1.24;
                x0 = Math.min(x0, lobe[o] - r); x1 = Math.max(x1, lobe[o] + r);
                z0 = Math.min(z0, lobe[o + 1] - r); z1 = Math.max(z1, lobe[o + 1] + r);
                t = Math.max(t, floor0 + lobe[o + 6] + 4);
            }
            minX = x0; maxX = x1; minZ = z0; maxZ = z1; top = t;
            passageBox = new double[passageCount * 6];
            // The lobes count within 2 blocks of their box (column), the passages within their own boxes (density).
            double ox0 = x0 - 2, ox1 = x1 + 2, oz0 = z0 - 2, oz1 = z1 + 2;
            double oy0 = floor0 - 15, oy1 = t + 5;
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
                oy0 = Math.min(oy0, passageBox[b + 1]); oy1 = Math.max(oy1, passageBox[b + 4]);
                oz0 = Math.min(oz0, passageBox[b + 2]); oz1 = Math.max(oz1, passageBox[b + 5]);
            }
            for (IcePassage pass : icePassages) {
                ox0 = Math.min(ox0, pass.minX); ox1 = Math.max(ox1, pass.maxX);
                oy0 = Math.min(oy0, pass.minY); oy1 = Math.max(oy1, pass.maxY);
                oz0 = Math.min(oz0, pass.minZ); oz1 = Math.max(oz1, pass.maxZ);
            }
            outerMinX = ox0; outerMaxX = ox1; outerMinZ = oz0; outerMaxZ = oz1;
            outerMinY = oy0; outerMaxY = oy1;
            relief = new GradientNoise(seed ^ 0x6A1D3E5BC0FFEE11L);
            roofNoise = new GradientNoise(seed ^ 0x3C6EF372FE94F82BL);
        }

        /** Normalised distance from the outline of the nearest lobe (below 1 inside a lobe), with its dome height. */
        private double rho(double px, double pz, double[] height) {
            double best = Double.MAX_VALUE, h = 0;
            boolean icy = ice(kind);
            for (int i = 0; i < lobes; i++) {
                int o = i * LOBE;
                double dx = px - lobe[o], dz = pz - lobe[o + 1];
                double u = dx * lobe[o + 4] + dz * lobe[o + 5], v = -dx * lobe[o + 5] + dz * lobe[o + 4];
                double r = Math.sqrt((u / lobe[o + 2]) * (u / lobe[o + 2]) + (v / lobe[o + 3]) * (v / lobe[o + 3]));
                // A ragged outline: bays and spurs of the wall (ice halls vary their wall rhythm by style).
                double th = Math.atan2(v, u);
                if (!icy) {
                    r *= 1 + 0.10 * Math.sin(3 * th + lobe[o + 7]) + 0.05 * Math.sin(7 * th + lobe[o + 8]);
                } else {
                    r *= switch (style) {
                        case 0 -> 1 + 0.12 * Math.sin(3 * th + lobe[o + 7]) + 0.07 * Math.sin(5 * th + lobe[o + 8]) + 0.04 * Math.sin(9 * th - lobe[o + 7]);
                        case 1 -> 1 + 0.11 * Math.sin(2 * th + lobe[o + 7]) + 0.06 * Math.sin(5 * th + lobe[o + 8]);
                        case 3 -> 1 + 0.09 * Math.sin(4 * th + lobe[o + 7]) + 0.06 * Math.sin(7 * th + lobe[o + 8]);
                        default -> 1 + 0.11 * Math.sin(3 * th + lobe[o + 7]) + 0.05 * Math.sin(7 * th + lobe[o + 8]);
                    };
                }
                if (r < best) { best = r; h = lobe[o + 6]; }
            }
            if (height != null) height[0] = h;
            return best;
        }

        /** The floor of the hall at (x, z): the base, its slope toward one side, hills, the cone of the fallen roof and the
         * rim that rises to meet the walls. Ice styles add stepped terraces, sunken rotunda basins or canyon rims. */
        public double floor(double px, double pz) { return floor(px, pz, rho(px, pz, null)); }
        private double floor(double px, double pz, double rho) {
            double f = floor0 + tiltX * (px - x) + tiltZ * (pz - z);
            // Hills of breakdown (and soil, ice, flowstone) and the hollows that hold the pools.
            double n = relief.fractal(px, pz, period, 2);
            f += n > 0 ? hill * n : hollow * n;
            double dc = Math.hypot(px - coneX, pz - coneZ) / coneR;
            if (dc < 1) f += coneH * (1 - dc) * (1 - dc) * (1 + 0.5 * dc);
            if (ice(kind)) {
                if (style == 1 || style == 3) {
                    // Stepped glacial benches / terraces along the floor relief.
                    double rel = f - floor0;
                    f = floor0 + rel - 0.52 * Math.sin(rel * (Math.PI / 2.2));
                }
                if (kind == Kind.DEEP_ICE && style == 1 && rho < 0.58) {
                    // Rotunda sunken central icy amphitheatre.
                    double d = 1.0 - rho / 0.58;
                    f -= 3.2 * d * d;
                }
                double rimStart = style == 0 ? 0.66 : 0.72;
                double rimRise = style == 0 ? 10.5 : 8.5;
                double rim = (rho - rimStart) / (1.0 - rimStart);
                if (rim > 0) f += rimRise * Math.min(1, rim) * Math.min(1, rim);
            } else {
                // The rim: talus slopes rise toward the wall over the outer quarter of the lobe.
                double rim = (rho - 0.72) / 0.28;
                if (rim > 0) f += 9 * Math.min(1, rim) * Math.min(1, rim);
            }
            return f;
        }

        /** The roof of the hall at (x, z) (the dome of the nearest lobe, ragged, with pendants), or -infinity off it. */
        public double roof(double px, double pz) {
            double[] h = new double[1];
            double rho = rho(px, pz, h);
            return rho >= 1 ? Double.NEGATIVE_INFINITY : roof(px, pz, rho, h[0]);
        }
        private double roof(double px, double pz, double rho, double height) {
            double exp = !ice(kind) ? 0.42 : style == 0 ? 0.54 : style == 1 ? 0.34 : 0.42;
            double c = floor0 + height * Math.pow(Math.max(0, 1 - rho * rho), exp);
            c += 2.5 * roofNoise.fractal(px, pz, 15, 2);
            if (ice(kind) && style == 3) {
                // Subtle arched transverse ribs along the vaulted basilica / chamber axis.
                double axis = (px - x) * lobe[4] + (pz - z) * lobe[5];
                c -= 1.2 * (0.5 + 0.5 * Math.sin(axis / 4.2 + lobe[7]));
            }
            // Pendants: knobs and tongues of rock hanging from the roof - none under a skylight candidate.
            double p = roofNoise.fractal(pz + 911, px - 377, 11, 1) - (ice(kind) && style == 3 ? 0.16 : 0.22);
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
            for (IcePassage pass : icePassages) best = pass.density(px, py, pz, best);
            // Preserve the supporting cores when a side passage runs through the nave.
            if (kind == Kind.DEEP_ICE && column[0] < 1 && column[3] < 0 && py >= column[1] - 2 && py <= column[2] + 2)
                best = Math.min(bound, Math.max(best, -0.1 * column[3]));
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
        /** Maximum offset of the shaft and its flared mouth over every allowed roof and slope. */
        public double skyHorizontalReach() {
            if (!hasSky()) return 0;
            if (kind != Kind.ICE) return SKY_REACH;
            // Inclined mountain fracture (27..40 deg off vertical) over max roof 56 + 10 blocks, plus crevasse flare.
            return Math.hypot(skyLeanX, skyLeanZ) * (ICE_SKY_ROOF_MAX + 12) + skyR * 2.6 + 14;
        }
        /** Whether any regular side passage intersects a structure's box. */
        public boolean passagesIntersect(double x0, double y0, double z0, double x1, double y1, double z1) {
            for (int c = 0; c < passageCount; c++) {
                int b = c * 6;
                if (passageBox[b + 3] >= x0 && passageBox[b] <= x1
                        && passageBox[b + 4] >= y0 && passageBox[b + 1] <= y1
                        && passageBox[b + 5] >= z0 && passageBox[b + 2] <= z1) return true;
            }
            return false;
        }
        /** Whether a sloping ice passage can enter a structure's volume. */
        public boolean icePassagesIntersect(double x0, double y0, double z0, double x1, double y1, double z1) {
            for (IcePassage pass : icePassages) if (pass.intersects(x0, y0, z0, x1, y1, z1)) return true;
            return false;
        }
        /** Whether (px, py, pz) lies inside or directly beneath the walking floor of one of this hall's ice passages. */
        public boolean inIcePassage(double px, double py, double pz) {
            for (IcePassage pass : icePassages) if (pass.nearFloor(px, py, pz)) return true;
            return false;
        }
        /** Whether the skylight opened: a candidate with no river or lake near its mouth (the drainage model, read once). */
        public boolean skyOpen(Land land) {
            if (!hasSky()) return false;
            Boolean o = open;
            if (o != null) return o;
            // For an inclined mountain fracture, iterate twice to land on the actual sloped flank mouth.
            double mouthX = skyX, mouthZ = skyZ;
            if (kind == Kind.ICE) {
                double rise = Math.max(0, land.ground((int) Math.floor(skyX), (int) Math.floor(skyZ)) - skyY);
                mouthX = skyX + rise * skyLeanX; mouthZ = skyZ + rise * skyLeanZ;
                rise = Math.max(0, land.ground((int) Math.floor(mouthX), (int) Math.floor(mouthZ)) - skyY);
                mouthX = skyX + rise * skyLeanX; mouthZ = skyZ + rise * skyLeanZ;
            }
            boolean ok = !land.wet((int) Math.floor(mouthX), (int) Math.floor(mouthZ));
            double[] rings = kind == Kind.ICE ? new double[]{skyR + 3, skyR + 8, skyR + 13} : new double[]{skyR + 3, skyR + 9, SKY_REACH};
            for (double qr : rings) {
                int n = (int) Math.ceil(2 * Math.PI * qr / 1.5);
                for (int q = 0; q < n && ok; q++) {
                    double qa = q * 2 * Math.PI / n;
                    ok = !land.wet((int) Math.floor(mouthX + Math.cos(qa) * qr), (int) Math.floor(mouthZ + Math.sin(qa) * qr));
                }
                if (!ok) break;
            }
            open = ok;
            return ok;
        }
        /** Whether (x, y, z) lies in the open shaft of the skylight candidate, given the ground at the column (before the
         * rivers). For GARDEN halls, a ragged near-vertical light well; for ICE halls, a sloping glacial mountain
         * fracture (27-40 deg off vertical) with an elongated crevasse cross-section, overhanging rock/ice lip and
         * flared talus mouth admitting oblique indirect daylight instead of a vertical laser chimney. */
        public boolean skyShaft(double px, double py, double pz, double ground) {
            if (!hasSky() || py > ground + 2 || py < skyY - 12) return false;
            double t = py - skyY;
            double dx = px - (skyX + skyLeanX * t), dz = pz - (skyZ + skyLeanZ * t);
            double funnel = py - (ground - (kind == Kind.ICE ? 8 : 7));
            if (kind == Kind.ICE) {
                double lean = Math.max(1e-6, Math.hypot(skyLeanX, skyLeanZ));
                double lx = skyLeanX / lean, lz = skyLeanZ / lean;
                double height = Math.max(12, ground - skyY), u = Math.clamp(t / height, 0, 1);
                // Sinuous lateral bow + mid-height overhanging cornice so light bounces obliquely off frozen walls.
                double bow = Math.sin(Math.PI * u) * (0.65 * Math.cos(skyPhase) + 0.35 * Math.sin(2 * Math.PI * u + skyPhase));
                dx -= (-lz) * skyR * bow;
                dz -= lx * skyR * bow;
                // Elongated crevasse aligned across the slope strike: wider along the mountain contour, narrower front-to-back.
                double along = dx * lx + dz * lz;
                double across = -dx * lz + dz * lx;
                double th = Math.atan2(across, along);
                double wallWarp = (1 + 0.20 * Math.sin(3 * th + skyPhase) + 0.11 * Math.sin(5 * th - 2 * skyPhase + 0.14 * t))
                        * (1 + 0.15 * Math.sin(t / 5.0 + skyPhase));
                double pinch = 1.0 - 0.18 * Math.sin(Math.PI * u);
                double rAlong = skyR * 0.78 * wallWarp * pinch + (funnel > 0 ? 0.80 * funnel : 0);
                double rAcross = skyR * 1.48 * wallWarp * pinch + (funnel > 0 ? 1.05 * funnel : 0);
                if ((along / rAlong) * (along / rAlong) + (across / rAcross) * (across / rAcross) >= 1.0) return false;
            } else {
                double th = Math.atan2(dz, dx);
                double r = skyR * (1 + 0.22 * Math.sin(3 * th + skyPhase) + 0.12 * Math.sin(5 * th - 2 * skyPhase + 0.15 * t)
                        + 0.07 * Math.sin(9 * th + skyPhase)) * (1 + 0.18 * Math.sin(t / 5.5 + skyPhase));
                if (funnel > 0) r += 0.9 * funnel;
                if (dx * dx + dz * dz >= r * r) return false;
            }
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
        public double outerMinY() { return outerMinY; }
        public double outerMaxY() { return outerMaxY; }
        /** Whether the density of the hall may differ from the bound at column (x, z): within its lobes' box (2 blocks
         * round it) or a passage's box. Elsewhere density(...) returns its bound whatever the height. */
        public boolean reaches(double px, double pz) { return px >= outerMinX && px <= outerMaxX && pz >= outerMinZ && pz <= outerMaxZ; }
    }

    /** Values per lobe in Hall.lobe. */
    static final int LOBE = 9;

    /** The way from a hall to the galleries of its level: an empty array where a gallery opens into the hall itself (its
     * air at the gallery's height, every three blocks over the main dome), {gallery x, z, y, start x, z} of the nearest
     * gallery round it, or null where none comes within LINK_REACH of its outline. */
    private static double[] link(Hall hall, Land land, Level main) {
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

    private static final IcePassage[] NO_ICE_PASSAGES = new IcePassage[0];

    /** A winding 3-segment inter-tier ice gallery (4 waypoints: P0 -> P1 -> P2 -> P3) with an always-walkable floor
     * profile (zero downward sink-bowls at bends) and upward-only vaulting across 4 varied archetypes:
     * 0 = winding ramp tunnel, 1 = soaring narrow glacial fissure, 2 = pinch-and-swell pocket chain, 3 = stepped cascade. */
    static final class IcePassage {
        /** 4 waypoints (12 doubles): {x0, yFloor0, z0, x1, yFloor1, z1, x2, yFloor2, z2, x3, yFloor3, z3}. */
        final double[] path;
        final int archetype;
        final double baseW, baseVault, phase;
        final double minX, minY, minZ, maxX, maxY, maxZ;
        final double[] segDx = new double[3], segDy = new double[3], segDz = new double[3], segInvHLen2 = new double[3];
        final double[] segU0 = new double[3], segU1 = new double[3];
        final double[] segMinX = new double[3], segMaxX = new double[3], segMinY = new double[3], segMaxY = new double[3], segMinZ = new double[3], segMaxZ = new double[3];

        IcePassage(double[] path, int archetype, double baseW, double baseVault, double phase) {
            this.path = path;
            this.archetype = archetype; this.baseW = baseW; this.baseVault = baseVault; this.phase = phase;
            double maxW = archetype == 2 ? 5.6 : baseW * 1.42;
            double maxV = archetype == 1 ? baseVault * 1.62 : archetype == 2 ? 12.2 : baseVault * 1.45;
            double[] lens = new double[3];
            double total = 0;
            for (int s = 0; s < 3; s++) {
                int a = s * 3;
                segDx[s] = path[a + 3] - path[a];
                segDy[s] = path[a + 4] - path[a + 1];
                segDz[s] = path[a + 5] - path[a + 2];
                double hl2 = Math.max(1e-6, segDx[s] * segDx[s] + segDz[s] * segDz[s]);
                segInvHLen2[s] = 1.0 / hl2;
                lens[s] = Math.sqrt(hl2);
                total += lens[s];
            }
            double acc = 0;
            double ox0 = Double.POSITIVE_INFINITY, oy0 = Double.POSITIVE_INFINITY, oz0 = Double.POSITIVE_INFINITY;
            double ox1 = Double.NEGATIVE_INFINITY, oy1 = Double.NEGATIVE_INFINITY, oz1 = Double.NEGATIVE_INFINITY;
            for (int s = 0; s < 3; s++) {
                int a = s * 3;
                segU0[s] = acc / Math.max(1e-6, total);
                acc += lens[s];
                segU1[s] = acc / Math.max(1e-6, total);
                segMinX[s] = Math.min(path[a], path[a + 3]) - maxW - 1.5;
                segMaxX[s] = Math.max(path[a], path[a + 3]) + maxW + 1.5;
                segMinY[s] = Math.min(path[a + 1], path[a + 4]) - 2.0;
                segMaxY[s] = Math.max(path[a + 1], path[a + 4]) + maxV + 1.5;
                segMinZ[s] = Math.min(path[a + 2], path[a + 5]) - maxW - 1.5;
                segMaxZ[s] = Math.max(path[a + 2], path[a + 5]) + maxW + 1.5;
                ox0 = Math.min(ox0, segMinX[s]); ox1 = Math.max(ox1, segMaxX[s]);
                oy0 = Math.min(oy0, segMinY[s]); oy1 = Math.max(oy1, segMaxY[s]);
                oz0 = Math.min(oz0, segMinZ[s]); oz1 = Math.max(oz1, segMaxZ[s]);
            }
            minX = ox0; maxX = ox1; minY = oy0; maxY = oy1; minZ = oz0; maxZ = oz1;
        }

        double widthAt(double u) {
            double mid = Math.sin(Math.PI * u);
            return switch (archetype) {
                case 1 -> baseW * (0.96 + 0.22 * mid); // soaring narrow fissure
                case 2 -> 3.65 + 2.20 * (0.5 - 0.5 * Math.cos(4.0 * Math.PI * u)); // pinch-and-swell pocket chain
                case 3 -> baseW * (1.00 + 0.36 * mid * mid); // stepped cascade with wide landing
                default -> baseW * (1.00 + 0.26 * mid); // winding ramp tunnel
            };
        }

        double vaultAt(double u) {
            double mid = Math.sin(Math.PI * u);
            return switch (archetype) {
                case 1 -> baseVault * (0.96 + 0.55 * mid); // soaring cathedral-tall ice canyon
                case 2 -> 6.8 + 5.6 * (0.5 - 0.5 * Math.cos(4.0 * Math.PI * u));
                case 3 -> baseVault * (0.96 + 0.38 * mid);
                default -> baseVault * (0.96 + 0.32 * mid);
            };
        }

        private boolean nearPoint(int offset, double x, double y, double z, double radius) {
            double dx = x - path[offset], dy = (y - path[offset + 1]) / 1.6, dz = z - path[offset + 2];
            return dx * dx + dy * dy + dz * dz <= radius * radius;
        }

        boolean overlapsRoute(double sx, double sy, double sz, double m1x, double m1y, double m1z, double ex, double ey, double ez) {
            return nearPoint(9, ex, ey, ez, 2 * baseW + 3)
                    || (nearPoint(0, sx, sy, sz, 2 * baseW + 2) && nearPoint(3, m1x, m1y, m1z, 2 * baseW + 4));
        }

        /** True if (x, y, z) lies inside or just below the walkable floor of this passage (keeps floorCut trenches out). */
        boolean nearFloor(double x, double y, double z) {
            if (x < minX || x > maxX || y < minY - 3 || y > maxY || z < minZ || z > maxZ) return false;
            for (int s = 0; s < 3; s++) {
                if (x < segMinX[s] || x > segMaxX[s] || y < segMinY[s] - 3 || y > segMaxY[s] || z < segMinZ[s] || z > segMaxZ[s]) continue;
                int a = s * 3;
                double t = Math.clamp(((x - path[a]) * segDx[s] + (z - path[a + 2]) * segDz[s]) * segInvHLen2[s], 0.0, 1.0);
                double cx = path[a] + segDx[s] * t, fy = path[a + 1] + segDy[s] * t, cz = path[a + 2] + segDz[s] * t;
                double u = segU0[s] + (segU1[s] - segU0[s]) * t;
                double w = widthAt(u) + 1.5;
                if (Math.hypot(x - cx, z - cz) <= w && y >= fy - 4 && y <= fy + vaultAt(u) + 1) return true;
            }
            return false;
        }

        double density(double x, double y, double z, double best) {
            if (x < minX || x > maxX || y < minY || y > maxY || z < minZ || z > maxZ) return best;
            for (int s = 0; s < 3; s++) {
                if (x < segMinX[s] || x > segMaxX[s] || y < segMinY[s] || y > segMaxY[s] || z < segMinZ[s] || z > segMaxZ[s]) continue;
                int a = s * 3;
                double t = Math.clamp(((x - path[a]) * segDx[s] + (z - path[a + 2]) * segDz[s]) * segInvHLen2[s], 0.0, 1.0);
                double cx = path[a] + segDx[s] * t;
                double fy = path[a + 1] + segDy[s] * t;
                double cz = path[a + 2] + segDz[s] * t;
                double u = segU0[s] + (segU1[s] - segU0[s]) * t;
                // Gentle wall ripple + walkable stepped bench modulation (archetype 3) without pinching the centerline.
                double wallRipple = 1.0 + 0.08 * Math.sin(u * 19.0 + phase + 0.25 * (y - fy));
                double w = widthAt(u) * wallRipple;
                double vault = vaultAt(u);
                if (archetype == 3) fy += 0.30 * Math.sin(u * 8.0 * Math.PI);
                double hx = Math.hypot(x - cx, z - cz) / w;
                if (hx >= 2.2) continue;
                // Flat-bottomed, upward-vaulted linear SDF cross-section: floor stays cleanly at fy (waist at fy + 2.8),
                // ceiling arches smoothly up to fy + vault — zero downward bowl at bends and clean 4x4x4 interpolation!
                double waist = fy + 2.8;
                double vy = y < waist ? (waist - y) / 2.8 : (y - waist) / Math.max(3.2, vault - 2.8);
                best = Math.min(best, Math.sqrt(hx * hx + vy * vy) - 1.0);
            }
            return best;
        }

        boolean intersects(double x0, double y0, double z0, double x1, double y1, double z1) {
            if (maxX < x0 || minX > x1 || maxY < y0 || minY > y1 || maxZ < z0 || minZ > z1) return false;
            double padW = archetype == 2 ? 5.6 : baseW * 1.42;
            double padTop = archetype == 1 ? baseVault * 1.62 : archetype == 2 ? 12.2 : baseVault * 1.45;
            double[] min = {x0 - padW, y0 - padTop, z0 - padW}, max = {x1 + padW, y1 + 2.0, z1 + padW};
            for (int s = 0; s < 3; s++) {
                int a = s * 3;
                double enter = 0, leave = 1;
                for (int j = 0; j < 3; j++) {
                    double start = path[a + j], v = path[a + 3 + j] - start;
                    if (Math.abs(v) < 1e-9) {
                        if (start < min[j] || start > max[j]) { leave = -1; break; }
                    } else {
                        double t0 = (min[j] - start) / v, t1 = (max[j] - start) / v;
                        enter = Math.max(enter, Math.min(t0, t1)); leave = Math.min(leave, Math.max(t0, t1));
                    }
                }
                if (enter <= leave) return true;
            }
            return false;
        }
    }

    private static IcePassage[] icePassages(Hall h, Land land) {
        int count = 2 + (int) (3 * GradientNoise.unit(h.seed, 100, 1));
        var found = new java.util.ArrayList<IcePassage>(count);
        double phase = 2 * Math.PI * GradientNoise.unit(h.seed, 100, 2);
        boolean needUpper = h.kind == Kind.ICE && h.floor0 - land.level(Level.UPPER, (int) Math.floor(h.x), (int) Math.floor(h.z)) > 45;
        for (int k = 0; k < count; k++) {
            double angle = phase + 2 * Math.PI * k / count;
            Level level = h.kind == Kind.DEEP_ICE ? (k % 2 == 0 ? Level.MAIN : Level.LOWER) : (k % 2 == 0 ? Level.MAIN : Level.DEEP);
            IcePassage pass = null;
            if (needUpper) {
                pass = icePassage(h, land, Level.UPPER, angle, k, found);
                if (pass != null) needUpper = false;
            }
            if (pass == null) pass = icePassage(h, land, level, angle, k, found);
            if (pass == null && level != Level.MAIN) pass = icePassage(h, land, Level.MAIN, angle, k, found);
            if (pass == null && !needUpper) pass = icePassage(h, land, Level.UPPER, angle, k, found);
            if (pass != null) found.add(pass);
        }
        return needUpper ? NO_ICE_PASSAGES : found.toArray(NO_ICE_PASSAGES);
    }

    private static IcePassage icePassage(Hall h, Land land, Level level, double angle, int k, java.util.List<IcePassage> found) {
        // Seeded variety per branch: archetype (ramp / soaring fissure / pinch-swell / stepped cascade), curve shape, grade.
        int archetype = (int) (4 * GradientNoise.unit(h.seed, 152 + k, 0));
        double targetGrade = 0.28 + 0.19 * GradientNoise.unit(h.seed, 154 + k, 1); // 15..25 deg natural walkable grade
        double shift1 = 0.14 * (GradientNoise.unit(h.seed, 154 + k, 2) - 0.5);
        double shift2 = 0.14 * (GradientNoise.unit(h.seed, 154 + k, 3) - 0.5);
        double side = GradientNoise.unit(h.seed, 102 + k, 2) < 0.5 ? -1 : 1;
        boolean sCurvePref = GradientNoise.unit(h.seed, 102 + k, 3) < 0.52;
        double shoulder1 = 0.29 + 0.09 * GradientNoise.unit(h.seed, 154 + k, 0);
        double shoulder2 = 0.64 + 0.09 * GradientNoise.unit(h.seed, 154 + k, 4);
        // Probe regional karst tubes efficiently (11 rings x 9 rays = 99 max probes instead of 195).
        for (int r = 56; r <= 136; r += 8) for (int turn = 0; turn < 9; turn++) {
            double a = angle + ((turn + 1) / 2) * (turn % 2 == 0 ? 0.16 : -0.16);
            double ca = Math.cos(a), sa = Math.sin(a);
            int ex = (int) Math.floor(h.x + r * ca), ez = (int) Math.floor(h.z + r * sa);
            int gy = (int) Math.floor(land.level(level, ex, ez));
            if (land.gallery(level, ex, gy, ez) >= -0.25) continue;
            double ey = gy - 1.5; // flush with karst gallery floor
            if (land.favour(h.kind, ex, ez) <= 0 || ey < land.iceFloorLimit(ex, ez) - 2) continue;
            // Start flush on the hall floor outside the pillar ring on the rotated dome.
            double u = ca * h.lobe[4] + sa * h.lobe[5], v = -ca * h.lobe[5] + sa * h.lobe[4];
            double radial = 1.0 / Math.sqrt(u * u / (h.lobe[2] * h.lobe[2]) + v * v / (h.lobe[3] * h.lobe[3]));
            double startR = radial * (h.kind == Kind.DEEP_ICE ? 0.78 : 0.70);
            double sx = h.x + startR * ca, sz = h.z + startR * sa;
            double sy = h.floor(sx, sz) + 0.5;
            if (h.fromPillar(sx, sz) < 3.0 || h.density(sx, sy + 2.2, sz, 2) >= 0) continue;
            double delta = ey - sy;
            double absDelta = Math.abs(delta);
            if (absDelta < (h.kind == Kind.DEEP_ICE && level == Level.MAIN ? 10 : 14)) continue;
            double direct = Math.hypot(ex - sx, ez - sz);
            if (direct < 18) continue;
            double ux = (ex - sx) / direct, uz = (ez - sz) / direct;
            // Walkable grade cap: <= 0.54 (28 deg) for all normal inter-tier drops; up to 0.88 only for extreme >95-block summit drops.
            double maxGrade = absDelta > 95 && h.kind == Kind.ICE ? 0.88 : 0.54;
            double needRun = Math.max(direct * 1.14, absDelta / Math.min(targetGrade, maxGrade * 0.92));
            boolean useSCurve = sCurvePref && needRun <= direct * 1.32;
            double bow1, bow2;
            if (useSCurve) {
                double bow = Math.clamp(0.24 * direct + 0.45 * Math.sqrt(Math.max(0, needRun * needRun - direct * direct)), 10, 34);
                bow1 = side * bow * (0.85 + 0.30 * GradientNoise.unit(h.seed, 101 + k, 1));
                bow2 = -side * bow * (0.85 + 0.30 * GradientNoise.unit(h.seed, 101 + k, 2));
            } else {
                // Smooth sweeping 3-segment C-arc (turns ~45-65 deg, NEVER a 170-deg hairpin).
                double midSpan = (shoulder2 - shoulder1) * direct;
                double legNeed = 0.5 * (needRun - midSpan);
                double legProj = 0.5 * (direct - midSpan);
                double bow = legNeed > legProj ? Math.sqrt(legNeed * legNeed - legProj * legProj) : 12.0;
                bow = Math.clamp(bow, 11.0, absDelta > 95 ? 92.0 : 68.0);
                bow1 = side * bow * (0.90 + 0.20 * GradientNoise.unit(h.seed, 101 + k, 1));
                bow2 = side * bow * (0.86 + 0.24 * GradientNoise.unit(h.seed, 101 + k, 2));
            }
            double m1x = sx + ux * (direct * shoulder1) - uz * bow1;
            double m1z = sz + uz * (direct * shoulder1) + ux * bow1;
            double m2x = sx + ux * (direct * shoulder2) - uz * bow2;
            double m2z = sz + uz * (direct * shoulder2) + ux * bow2;
            if (Math.hypot(m1x - h.x, m1z - h.z) + 12 > STRUCTURE_REACH || Math.hypot(m2x - h.x, m2z - h.z) + 12 > STRUCTURE_REACH) continue;
            double l1 = Math.hypot(m1x - sx, m1z - sz);
            double l2 = Math.hypot(m2x - m1x, m2z - m1z);
            double l3 = Math.hypot(ex - m2x, ez - m2z);
            double totalRun = l1 + l2 + l3;
            if (absDelta > totalRun * maxGrade) continue;
            // Distribute vertical drop with natural leg-to-leg slope variation while keeping EVERY segment <= maxGrade.
            double f1Min = Math.max(0.12, 1.0 - (l2 + l3) * maxGrade / absDelta);
            double f1Max = Math.min(0.62, l1 * maxGrade / absDelta);
            if (f1Min > f1Max) continue;
            double f1 = Math.clamp(l1 / totalRun + shift1, f1Min, f1Max);
            double f2Min = Math.max(f1 + 0.12, Math.max(f1, 1.0 - l3 * maxGrade / absDelta));
            double f2Max = Math.min(0.90, f1 + l2 * maxGrade / absDelta);
            if (f2Min > f2Max) continue;
            double f2 = Math.clamp((l1 + l2) / totalRun + shift2, f2Min, f2Max);
            double m1y = sy + delta * f1, m2y = sy + delta * f2;
            if (land.ground((int) m1x, (int) m1z) < m1y + 14 || land.ground((int) m2x, (int) m2z) < m2y + 14) continue;
            if (land.favour(h.kind, (int) m1x, (int) m1z) <= 0 || land.favour(h.kind, (int) m2x, (int) m2z) <= 0) continue;
            if (m1y < land.iceFloorLimit((int) m1x, (int) m1z) || m2y < land.iceFloorLimit((int) m2x, (int) m2z)) continue;
            boolean overlaps = false;
            for (IcePassage previous : found) {
                if (previous.overlapsRoute(sx, sy, sz, m1x, m1y, m1z, ex, ey, ez)) { overlaps = true; break; }
            }
            if (overlaps) continue;
            // Clear deep cathedral pillars along the entry segment.
            if (h.kind == Kind.DEEP_ICE) {
                boolean blocked = false;
                for (int n = 0; n <= 12 && !blocked; n++) {
                    double t = n / 12.0, px = sx + (m1x - sx) * t, pz = sz + (m1z - sz) * t;
                    blocked = h.fromPillar(px, pz) < 4.0 && sy + (m1y - sy) * t > h.floor(px, pz) - 3;
                }
                if (blocked) continue;
            }
            double baseW = archetype == 1 ? 3.80 + 0.55 * GradientNoise.unit(h.seed, 101 + k, 3)
                    : 4.05 + 0.85 * GradientNoise.unit(h.seed, 101 + k, 3);
            double baseVault = archetype == 1 ? 11.0 + 4.5 * GradientNoise.unit(h.seed, 101 + k, 4)
                    : 6.8 + 3.2 * GradientNoise.unit(h.seed, 101 + k, 4);
            double pPhase = 2 * Math.PI * GradientNoise.unit(h.seed, 101 + k, 5);
            return new IcePassage(new double[]{sx, sy, sz, m1x, m1y, m1z, m2x, m2y, m2z, ex, ey, ez}, archetype, baseW, baseVault, pPhase);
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
        Hall first = hallAt(cs, roll, x, z, land, false);
        if (first != null) return first;
        if (roll >= Kind.ICE.chance && GradientNoise.unit(cs, 92, 0) >= Kind.DEEP_ICE.chance) return null;
        // A frozen ridge can occupy only one quadrant of a cell. Try 4 jittered quadrants (half the old 8-sector
        // cost on warm/non-cold Overworld cells!) skipping each warm quadrant on a single favour(ICE) check.
        int start = (int) (4 * GradientNoise.unit(cs, 146, 0));
        for (int n = 0; n < 4; n++) {
            int k = (start + n) & 3;
            double px = (i + 0.24 + 0.52 * (k & 1) + 0.12 * (GradientNoise.unit(cs, 147, k) - 0.5)) * CELL;
            double pz = (j + 0.24 + 0.52 * (k >> 1) + 0.12 * (GradientNoise.unit(cs, 148, k) - 0.5)) * CELL;
            Hall alternate = hallAt(cs, roll, px, pz, land, true);
            if (alternate != null) return alternate;
        }
        return null;
    }
    private Hall hallAt(long cs, double roll, double x, double z, Land land, boolean iceOnly) {
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
        Kind kind = null; double best = 0;
        double iceWeight = land.favour(Kind.ICE, ix, iz);
        // Only evaluate DEEP_ICE when ICE is favoured (or in tests where DEEP_ICE alone is favoured).
        double deepWeight = iceWeight > 0 ? land.favour(Kind.DEEP_ICE, ix, iz) : (iceOnly ? 0 : land.favour(Kind.DEEP_ICE, ix, iz));
        double split = iceWeight > 0 || deepWeight > 0 ? land.iceSplit(ix, iz) : Double.POSITIVE_INFINITY;
        if (!Double.isFinite(split)) { iceWeight = 0; deepWeight = 0; }
        if (iceOnly && iceWeight == 0 && deepWeight == 0) return null;
        for (Kind k : Kind.values()) {
            if (k == Kind.DEEP_ICE || iceOnly && k != Kind.ICE) continue;
            double f = k.chance * (k == Kind.ICE ? iceWeight : land.favour(k, ix, iz));
            if (f > best) { best = f; kind = k; }
        }
        // An independent draw lets the rare lower cathedral appear in the same climate as the upper hall.
        if ((kind == null || kind == Kind.ICE) && GradientNoise.unit(cs, 92, 0) < Kind.DEEP_ICE.chance * deepWeight) {
            kind = Kind.DEEP_ICE;
        } else if (kind == null || roll >= best) return null;
        int style = ice(kind) ? (int) (4 * GradientNoise.unit(cs, 97, 0)) : 0;
        double s = GradientNoise.unit(cs, 4, 0);
        double radius = kind.radius + kind.radiusVar * s;
        double aspect = kind.aspect + kind.aspectVar * GradientNoise.unit(cs, 5, 0);
        double height = kind.height + kind.heightVar * GradientNoise.unit(cs, 7, 0) * (0.55 + 0.45 * s);
        if (kind == Kind.ICE) {
            // Distinct silhouette proportions per upper ice style: rift / terraced grotto / alpine cavern / split chamber.
            switch (style) {
                case 0 -> { aspect = 0.28 + 0.16 * GradientNoise.unit(cs, 5, 1); height *= 1.16; }
                case 1 -> { aspect = 0.66 + 0.24 * GradientNoise.unit(cs, 5, 1); height *= 0.80; }
                case 2 -> { radius *= 1.06; height *= 1.05; }
                case 3 -> { radius *= 0.90 + 0.18 * GradientNoise.unit(cs, 5, 2); aspect = 0.50 + 0.28 * GradientNoise.unit(cs, 5, 1); }
            }
        } else if (kind == Kind.DEEP_ICE) {
            // Distinct cathedral proportions: colonnade nave / circular rotunda / twin-vault / stepped basilica.
            switch (style) {
                case 0 -> { aspect = 0.44 + 0.14 * GradientNoise.unit(cs, 5, 1); height *= 1.08; }
                case 1 -> { aspect = 0.72 + 0.20 * GradientNoise.unit(cs, 5, 1); }
                case 2 -> { aspect = 0.52 + 0.20 * GradientNoise.unit(cs, 5, 1); }
                case 3 -> { aspect = 0.48 + 0.18 * GradientNoise.unit(cs, 5, 1); height *= 1.05; }
            }
        }
        double angle = Math.PI * GradientNoise.unit(cs, 6, 0);
        double gCenter = land.ground(ix, iz);
        double floor0 = land.level(levelOf(kind), ix, iz) + kind.lift;
        if (kind == Kind.ICE) {
            if (style == 3 && gCenter < 120) {
                // Lowland/hill split-straddling ice chamber: opens right across the upper/deep tier transition!
                floor0 = Math.max(floor0, split - 5 + 9 * GradientNoise.unit(cs, 151, 0));
            } else {
                floor0 = Math.max(floor0, Math.max(split + 2, Math.min(split + 24, gCenter - 78)));
            }
        }
        if (kind == Kind.DEEP_ICE) floor0 = Math.max(floor0, land.iceFloorLimit(ix, iz) + 2);
        boolean skylight = GradientNoise.unit(cs, 17, 0) < (kind == Kind.ICE && style == 2 ? kind.sky * 1.45 : kind.sky);
        double[] sky = null;
        if (kind == Kind.ICE && skylight && gCenter >= 88) {
            // Only lift an upper ice hall into the mountain flank if a genuine sloping fracture skylight actually succeeds!
            // Never strand a non-skylight hall at Y=170..195.
            double rock = 16 + 14 * GradientNoise.unit(cs, 149, 0);
            double candFloor = Math.max(floor0, Math.min(228 - height, gCenter - height - rock));
            double[] candSky = tryIceSkylight(cs, x, z, candFloor, height, radius, aspect, angle, land);
            if (candSky != null) {
                floor0 = candFloor;
                sky = candSky;
            }
        }
        // The lobes: a main dome and side domes overlapping it (varied by ice style).
        int lobes = kind.lobes + (int) (GradientNoise.unit(cs, 8, 0) * kind.lobesVar);
        if (kind == Kind.ICE && style == 1) lobes = Math.max(4, lobes);
        if (kind == Kind.DEEP_ICE && style == 2) lobes = Math.max(3, lobes);
        double[] lobe = new double[lobes * LOBE];
        for (int k = 0; k < lobes; k++) {
            int o = k * LOBE;
            double a, b, h, cx, cz, rot;
            if (k == 0) { cx = x; cz = z; a = radius; b = radius * aspect; h = height; rot = angle; }
            else if (kind == Kind.DEEP_ICE && style == 2 && k == 1) {
                // Twin-vaulted cathedral: a second grand vault offset along the nave with a pinched arch between them.
                double dir = angle + (GradientNoise.unit(cs, 20 + k, 1) < 0.5 ? 0 : Math.PI);
                double off = radius * (0.72 + 0.18 * GradientNoise.unit(cs, 20 + k, 2));
                cx = x + Math.cos(dir) * off; cz = z + Math.sin(dir) * off;
                a = radius * (0.72 + 0.16 * GradientNoise.unit(cs, 20 + k, 3)); b = a * (0.62 + 0.26 * GradientNoise.unit(cs, 20 + k, 4));
                h = height * (0.82 + 0.16 * GradientNoise.unit(cs, 20 + k, 5));
                rot = angle + 0.35 * (GradientNoise.unit(cs, 20 + k, 6) - 0.5);
            } else {
                // A dripstone hall or elongated ice rift/nave grows along its axis; grottos & rotundas spread organically.
                boolean axial = kind == Kind.DRIP || (kind == Kind.DEEP_ICE && style != 1) || (kind == Kind.ICE && style == 0);
                double dir = axial ? angle + (GradientNoise.unit(cs, 20 + k, 1) < 0.5 ? 0 : Math.PI) + 0.5 * (GradientNoise.unit(cs, 20 + k, 9) - 0.5)
                        : 2 * Math.PI * GradientNoise.unit(cs, 20 + k, 1);
                double off = radius * (0.45 + 0.35 * GradientNoise.unit(cs, 20 + k, 2));
                cx = x + Math.cos(dir) * off; cz = z + Math.sin(dir) * off;
                a = radius * (0.42 + 0.33 * GradientNoise.unit(cs, 20 + k, 3)); b = a * (0.6 + 0.4 * GradientNoise.unit(cs, 20 + k, 4));
                h = height * (0.55 + 0.35 * GradientNoise.unit(cs, 20 + k, 5));
                rot = axial ? angle + 0.4 * (GradientNoise.unit(cs, 20 + k, 6) - 0.5) : Math.PI * GradientNoise.unit(cs, 20 + k, 6);
            }
            lobe[o] = cx; lobe[o + 1] = cz; lobe[o + 2] = a; lobe[o + 3] = b; lobe[o + 4] = Math.cos(rot); lobe[o + 5] = Math.sin(rot);
            lobe[o + 6] = h; lobe[o + 7] = 2 * Math.PI * GradientNoise.unit(cs, 20 + k, 7); lobe[o + 8] = 2 * Math.PI * GradientNoise.unit(cs, 20 + k, 8);
        }
        // The land over the hall and round it: every lobe must stay under favoured land and keep ROOF rock under ground.
        double ceiling = Double.MAX_VALUE;
        for (int k = 0; k < lobes; k++) {
            int o = k * LOBE;
            for (int q = 0; q < 17; q++) {
                double qa = q == 0 ? 0 : (q - 1) * Math.PI / 4 + (q > 8 ? Math.PI / 8 : 0), qr = q == 0 ? 0 : q <= 8 ? 0.7 : 1.15;
                int px = (int) Math.floor(lobe[o] + Math.cos(qa) * lobe[o + 2] * qr), pz = (int) Math.floor(lobe[o + 1] + Math.sin(qa) * lobe[o + 3] * qr);
                if (ice(kind) && q == 0 && !Double.isFinite(land.iceSplit(px, pz))) return null;
                if (kind == Kind.DEEP_ICE) {
                    // Rotate the footprint sample with the nave.
                    double u = Math.cos(qa) * lobe[o + 2] * qr, v = Math.sin(qa) * lobe[o + 3] * qr;
                    px = (int) Math.floor(lobe[o] + u * lobe[o + 4] - v * lobe[o + 5]);
                    pz = (int) Math.floor(lobe[o + 1] + u * lobe[o + 5] + v * lobe[o + 4]);
                    floor0 = Math.max(floor0, land.iceFloorLimit(px, pz) + 2);
                }
                if (land.favour(kind, px, pz) <= 0) return null;
                if (q <= 8) ceiling = Math.min(ceiling, land.ground(px, pz) - ROOF);
            }
        }
        double room = ceiling - floor0 - 3; // the roof noise lifts a dome by up to 2.5 blocks
        if (room < MIN_HEIGHT) return null;
        for (int k = 0; k < lobes; k++) lobe[k * LOBE + 6] = Math.min(lobe[k * LOBE + 6], room);
        // Re-verify ice skylight domeY if lobe[6] was clamped downward by local relief; never strand a lifted flank hall!
        if (sky != null && lobe[6] < height - 0.5) {
            sky = tryIceSkylight(cs, x, z, floor0, lobe[6], radius, aspect, angle, land);
            if (sky == null && floor0 > split + 32) return null;
        }
        // Pillars: rock columns standing from the floor to the roof inside the main dome (varied arrangement per style).
        int pillarCount = (int) (GradientNoise.unit(cs, 9, 0) * kind.pillars);
        if (kind == Kind.DEEP_ICE) pillarCount += 5;
        else if (kind == Kind.ICE && style == 3) pillarCount = Math.max(2, pillarCount + 1);
        double[] pillars = new double[pillarCount * 3];
        for (int k = 0; k < pillarCount; k++) {
            double dir = 2 * Math.PI * GradientNoise.unit(cs, 40 + k, 1), off = radius * 0.6 * Math.sqrt(GradientNoise.unit(cs, 40 + k, 2));
            pillars[k * 3] = x + Math.cos(dir) * off; pillars[k * 3 + 1] = z + Math.sin(dir) * off * (kind == Kind.DRIP ? aspect : 1);
            if (kind == Kind.DEEP_ICE) {
                double pAngle = k * 2 * Math.PI / pillarCount + 0.25 * (GradientNoise.unit(cs, 40 + k, 4) - 0.5);
                double u, v;
                if (style == 1) {
                    // Rotunda: irregular organic ring framing the open sunken central basin.
                    double rr = 0.52 + 0.16 * GradientNoise.unit(cs, 40 + k, 2);
                    u = radius * rr * Math.cos(pAngle);
                    v = radius * aspect * rr * Math.sin(pAngle);
                } else if (style == 2) {
                    // Twin-vault buttress pillars hugging the pinched waist and flanks.
                    double rr = 0.30 + 0.38 * GradientNoise.unit(cs, 40 + k, 2);
                    u = radius * rr * Math.cos(pAngle);
                    v = radius * aspect * (0.48 + 0.16 * GradientNoise.unit(cs, 40 + k, 5)) * Math.sin(pAngle);
                } else {
                    // Colonnade nave / stepped basilica: spaced along both sides of the nave.
                    u = radius * (0.35 + 0.35 * GradientNoise.unit(cs, 40 + k, 2)) * Math.cos(k * 2 * Math.PI / pillarCount);
                    v = radius * aspect * 0.56 * Math.sin(k * 2 * Math.PI / pillarCount);
                }
                pillars[k * 3] = x + u * Math.cos(angle) - v * Math.sin(angle);
                pillars[k * 3 + 1] = z + u * Math.sin(angle) + v * Math.cos(angle);
            }
            pillars[k * 3 + 2] = kind.pillarR + kind.pillarVar * GradientNoise.unit(cs, 40 + k, 3);
        }
        // The cone of fallen roof (in an ice hall a mound of ice, in a dripstone hall a flowstone mound): off the centre.
        double cd = 2 * Math.PI * GradientNoise.unit(cs, 10, 0), co = radius * 0.35 * GradientNoise.unit(cs, 11, 0);
        double coneX = x + Math.cos(cd) * co, coneZ = z + Math.sin(cd) * co;
        double coneR = radius * (0.32 + 0.22 * GradientNoise.unit(cs, 12, 0)), coneH = Math.min(kind.cone + kind.coneVar * GradientNoise.unit(cs, 13, 0), lobe[6] * 0.4);
        // The slope toward a side of its own.
        double td = 2 * Math.PI * GradientNoise.unit(cs, 14, 0), tk = kind.tilt * (kind == Kind.ICE && style == 0 ? 1.45 : 1.0) * GradientNoise.unit(cs, 15, 0) / radius;
        double tiltX = Math.cos(td) * tk, tiltZ = Math.sin(td) * tk;
        // Passages leave the walls at the floor and run 24-60 blocks into the rock (into the karst round the hall).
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
            if (kind == Kind.ICE && Math.min(land.ground((int) ex, (int) ez), land.ground((int) mx, (int) mz)) < Math.max(my, wy) + ROOF) continue;
            passages[o] = wx; passages[o + 1] = wy; passages[o + 2] = wz;
            passages[o + 3] = mx; passages[o + 4] = my; passages[o + 5] = mz;
            passages[o + 6] = ex; passages[o + 7] = my + elev * 0.6 * len * 0.5; passages[o + 8] = ez;
            passages[o + 9] = 2.8 + 1.2 * GradientNoise.unit(cs, 60 + k, 7);
            passageCount++;
        }
        // The skylight candidate of a garden hall (ice hall skylights were already validated above).
        if (skylight && kind == Kind.GARDEN) {
            double sd = 2 * Math.PI * GradientNoise.unit(cs, 18, 0), so = radius * aspect * (0.1 + 0.3 * GradientNoise.unit(cs, 19, 0));
            double sx = x + Math.cos(sd) * so, sz = z + Math.sin(sd) * so, sr = 3.5 + 2.5 * GradientNoise.unit(cs, 20, 0);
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
                double lean = Math.min(Math.tan(Math.toRadians(4 + 10 * GradientNoise.unit(cs, 22, 0))), 0.8 * sr / Math.max(1, g0 - domeY + 6));
                double dir = 2 * Math.PI * GradientNoise.unit(cs, 23, 0);
                sky = new double[]{sx, sz, sr, domeY - 6, 2 * Math.PI * GradientNoise.unit(cs, 21, 0), lean * Math.cos(dir), lean * Math.sin(dir)};
            }
        }
        Hall hall = new Hall(kind, style, x, z, floor0, lobe, lobes, pillars, pillarCount, coneX, coneZ, coneR, coneH, tiltX, tiltZ,
                java.util.Arrays.copyOf(passages, passageCount * 10), passageCount, cs, sky, NO_ICE_PASSAGES);
        // A way in: a gallery of the level opens into the hall, or a passage leads to the nearest gallery.
        boolean perched = kind == Kind.ICE && floor0 - land.level(Level.UPPER, ix, iz) > 45;
        double[] link = perched ? new double[0] : link(hall, land, levelOf(kind));
        if (kind == Kind.DEEP_ICE && link == null) link = link(hall, land, Level.LOWER);
        if (kind == Kind.DEEP_ICE && link == null) link = link(hall, land, Level.MAIN);
        if (link == null) return null;
        IcePassage[] icePassages = ice(kind) ? icePassages(hall, land) : NO_ICE_PASSAGES;
        if (ice(kind) && icePassages.length < 2) return null;
        if (link.length == 0) {
            if (icePassages.length == 0) return hall;
            return new Hall(kind, style, x, z, floor0, lobe, lobes, pillars, pillarCount, coneX, coneZ, coneR, coneH, tiltX, tiltZ,
                    hall.passages, passageCount, cs, sky, icePassages);
        }
        double[] more = java.util.Arrays.copyOf(passages, passageCount * 10 + 10);
        int o = passageCount * 10;
        double wy = hall.floor(link[3], link[4]) + 2.5, gy = link[2], mx = (link[3] + link[0]) / 2, mz = (link[4] + link[1]) / 2;
        more[o] = link[3]; more[o + 1] = wy; more[o + 2] = link[4];
        more[o + 3] = mx; more[o + 4] = (wy + gy) / 2; more[o + 5] = mz;
        more[o + 6] = link[0]; more[o + 7] = gy; more[o + 8] = link[1];
        more[o + 9] = ice(kind) ? 4.0 : 3.2;
        return new Hall(kind, style, x, z, floor0, lobe, lobes, pillars, pillarCount, coneX, coneZ, coneR, coneH, tiltX, tiltZ,
                more, passageCount + 1, cs, sky, icePassages);
    }

    /** Validates and builds a sloping glacial fracture skylight (27-40 deg off vertical, aiming downhill onto the
     * mountain flank). Returns null if the roof is too thick, too thin, or too steep/jagged around the mouth. */
    private static double[] tryIceSkylight(long cs, double x, double z, double floor0, double height,
                                           double radius, double aspect, double angle, Land land) {
        double sd = 2 * Math.PI * GradientNoise.unit(cs, 18, 0), so = radius * aspect * (0.1 + 0.3 * GradientNoise.unit(cs, 19, 0));
        double sx = x + Math.cos(sd) * so, sz = z + Math.sin(sd) * so, sr = 3.2 + 2.3 * GradientNoise.unit(cs, 20, 0);
        double u = so / radius, vv = so / (radius * aspect), rho = Math.min(0.95, Math.max(u * Math.abs(Math.cos(sd - angle)), vv * Math.abs(Math.sin(sd - angle))));
        double domeY = floor0 + height * Math.pow(Math.max(0, 1 - rho * rho), 0.42);
        double g0 = land.ground((int) Math.floor(sx), (int) Math.floor(sz));
        if (g0 < 88 || g0 - domeY > ICE_SKY_ROOF_MAX || g0 - domeY < ROOF || land.favour(Kind.ICE, (int) Math.floor(sx), (int) Math.floor(sz)) <= 0)
            return null;
        // Aim downhill along the mountain flank (falls back to seeded azimuth on flat plateaus).
        double mouthDir = 2 * Math.PI * GradientNoise.unit(cs, 23, 0), lowest = g0;
        double lo = g0, hi = g0;
        for (int q = 0; q < 16; q++) {
            double qa = q * Math.PI / 8, qr = q % 2 == 0 ? 16 : 28;
            double gq = land.ground((int) Math.floor(sx + Math.cos(qa) * qr), (int) Math.floor(sz + Math.sin(qa) * qr));
            lo = Math.min(lo, gq); hi = Math.max(hi, gq);
            if (gq < lowest - 0.5) { lowest = gq; mouthDir = qa; }
        }
        // Real sloping glacial fracture: 27..39 deg off vertical (tan = 0.52..0.82), NOT a vertical chimney!
        double tanLean = 0.52 + 0.30 * GradientNoise.unit(cs, 22, 0);
        double lx = tanLean * Math.cos(mouthDir), lz = tanLean * Math.sin(mouthDir);
        double skyY = domeY - 6;
        double rise = Math.max(12, g0 - skyY);
        double mx = sx + rise * lx, mz = sz + rise * lz;
        double gMouth = land.ground((int) Math.floor(mx), (int) Math.floor(mz));
        // Second iteration for sloped mountain flanks.
        rise = Math.max(12, gMouth - skyY);
        mx = sx + rise * lx; mz = sz + rise * lz;
        gMouth = land.ground((int) Math.floor(mx), (int) Math.floor(mz));
        if (gMouth < 72 || gMouth - domeY > ICE_SKY_ROOF_MAX || gMouth < skyY + 8) return null;
        if (land.favour(Kind.ICE, (int) Math.floor(mx), (int) Math.floor(mz)) <= 0) return null;
        if (hi - lo > 48) return null;
        return new double[]{sx, sz, sr, skyY, 2 * Math.PI * GradientNoise.unit(cs, 21, 0), lx, lz};
    }
}
