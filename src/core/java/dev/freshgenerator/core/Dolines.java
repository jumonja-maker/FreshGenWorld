package dev.freshgenerator.core;

/** Collapse dolines over the great chambers (user request 30.11: "a hole in the roof that lights part of the cave - not a
 * plain horizontal or vertical hole but a chaotic slanting one, a real lit entrance, very rare, fitting the land and
 * deforming it a little"; docs/underworld-ocean-1.0.md, section 4). The roof of a big chamber near the surface fails and
 * falls into it (the dolines of Son Doong in Vietnam, the tiankeng of China, the cenotes of Yucatan): a shaft leans from
 * the dome up to the ground, ragged, wider at the top where its rim slumped, with a cone of the fallen roof on the chamber
 * floor below. Its floor lies in the light, the rest of the chamber in twilight. Pure functions of the chamber and the
 * seed; whether a chamber may have one (roof thickness, land and water) is the caller's. */
public final class Dolines {
    /** Share of the eligible chambers that broke open. */
    public static final double CHANCE = 0.24;
    /** Roof thickness (ground over the dome top) a doline needs: thick enough to be a shaft, thin enough to fall. The
     * chambers lie deep (dome tops Y-90 to Y+5 under ground mostly above Y70): with 72 blocks no doline opened on three
     * seeds over 2300 km2 (audit 30.11, seeds 99999, 271828, 424242), with 100 blocks two on 256 km2 (half of the
     * candidate roofs lie at 75-115): 9 open on 1024 km2 now (seed 99999), one in about 110 km2 - the deep ones are tiankeng, pits a hundred blocks
     * deep (Xiaozhai, Dashiwei). */
    public static final double ROOF_MIN = 18, ROOF_MAX = 115;
    /** Largest offset of the mouth from the dome opening, in shaft radii: the light of the game falls vertically, so the
     * lean of a deep shaft is limited until some columns still open straight from the sky to the chamber floor. */
    public static final double LIGHT_OFFSET = 0.9;
    private Dolines() { }

    /** The doline of a chamber. */
    public record Doline(double topX, double topY, double topZ, double leanX, double leanZ, double radius, double phase, double lobes,
                         double coneX, double coneZ, double coneY, double coneR, double coneH, long id) {
        /** Axis position at height y (the shaft leans as it rises). */
        public double axisX(double y) { return topX + leanX * (y - topY); }
        public double axisZ(double y) { return topZ + leanZ * (y - topY); }
        /** Radius of the shaft at height y and angle theta, given the ground at the column: ragged, wider toward the rim
         * (the slumped funnel of the last 14 blocks under the ground). */
        public double radius(double y, double theta, double ground) {
            double r = radius * (1 + 0.22 * Math.sin(3 * theta + phase) + lobes * Math.sin(5 * theta - phase) + 0.08 * Math.sin(9 * theta + 2 * phase));
            double funnel = y - (ground - 14);
            if (funnel > 0) r += 0.75 * funnel;
            return r;
        }
        /** Whether (x, y, z) is in the open shaft (between the dome top and the sky). */
        public boolean shaft(double x, double y, double z, double ground) {
            if (y < topY - 2) return false;
            double dx = x - axisX(y), dz = z - axisZ(y);
            return Math.hypot(dx, dz) < radius(y, Math.atan2(dz, dx), ground);
        }
        /** Height of the cone of fallen rock at (x, z) on the chamber floor, or -infinity off it. */
        public double cone(double x, double z) {
            double d = Math.hypot(x - coneX, z - coneZ) / coneR;
            if (d >= 1) return Double.NEGATIVE_INFINITY;
            return coneY + coneH * (1 - d) * (1 - 0.35 * d);
        }
        /** Horizontal distance (blocks) from the light under the opening, for the photic zones of the chamber. */
        public double fromLight(double x, double z) { return Math.hypot(x - coneX, z - coneZ); }
    }

    /** The doline of a chamber over the given ground (the height before the rivers), or null when its roof held: the
     * lean is limited by LIGHT_OFFSET for the roof there. */
    public static Doline of(CaveRooms.Room r, java.util.function.DoubleBinaryOperator ground) {
        Doline d = of(r);
        if (d == null || ground == null) return d;
        double roof = ground.applyAsDouble(d.topX, d.topZ) - d.topY, lean = Math.hypot(d.leanX, d.leanZ);
        if (roof <= 0 || lean * roof <= LIGHT_OFFSET * d.radius) return d;
        double k = LIGHT_OFFSET * d.radius / (lean * roof);
        return new Doline(d.topX, d.topY, d.topZ, d.leanX * k, d.leanZ * k, d.radius, d.phase, d.lobes, d.coneX, d.coneZ, d.coneY, d.coneR, d.coneH, d.id);
    }

    /** The doline of a chamber before its lean is fitted to the ground, or null when its roof held. */
    public static Doline of(CaveRooms.Room r) {
        long id = GradientNoise.mix(r.seed ^ 0x51D0C7E3A9B42F17L);
        if (GradientNoise.unit(id, 1, 0) >= CHANCE) return null;
        // The opening breaks out of the dome off its centre, where the roof is thinnest on one side.
        double a = 2 * Math.PI * GradientNoise.unit(id, 2, 0), off = 0.25 + 0.3 * GradientNoise.unit(id, 3, 0);
        double tx = r.x + Math.cos(a) * r.rx * off, tz = r.z + Math.sin(a) * r.rz * off;
        double ty = r.y + r.up * (1 - off * off) * 0.92;
        // A lean of 12-26 degrees from the vertical, toward a side of its own: slanting, yet some of its columns still
        // open straight from the sky to the chamber floor (the light of the game falls vertically).
        double lean = Math.tan(Math.toRadians(12 + 14 * GradientNoise.unit(id, 4, 0))), dir = 2 * Math.PI * GradientNoise.unit(id, 5, 0);
        double radius = 6.5 + 5 * GradientNoise.unit(id, 6, 0);
        double coneR = radius * (1.9 + 0.5 * GradientNoise.unit(id, 7, 0)), coneH = 5 + radius * (0.7 + 0.4 * GradientNoise.unit(id, 8, 0));
        // The rock fell on the floor under the opening.
        double floor = r.y - r.down * 0.8;
        return new Doline(tx, ty, tz, lean * Math.cos(dir), lean * Math.sin(dir), radius, 2 * Math.PI * GradientNoise.unit(id, 9, 0),
                0.08 + 0.08 * GradientNoise.unit(id, 10, 0), tx, tz, floor, coneR, coneH, id);
    }
}
