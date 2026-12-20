package dev.freshgenerator.core;

/** Rock strata seen in cliffs and steep faces (user request 08.12: "huge mountains look uniformly grey"). Only vanilla
 * blocks. The rock of a place follows its geological province, read from continuous fields of the world, never from the
 * biome cells:
 * <ul>
 * <li><b>Background</b> (hills, escarpments, lowland plateaus): grey stone with thin beds of andesite, tuff, diorite and a
 * little calcite, nearly flat (a regional tilt of tens of blocks over kilometres).</li>
 * <li><b>Folded belt</b> (the mountains, from the ground height): beds of stone, andesite, tuff, dark deepslate (slate) and
 * white calcite (marble) bent into long folds - elongated anticlines and synclines of 150-300 blocks with amplitudes
 * up to 16, their axes along a strike that turns slowly over the world.</li>
 * <li><b>Granite massif</b> (the ancient basement, Craton): unlayered granite with diorite patches and vertical dykes of
 * diorite and andesite, under an unconformity: above a wavy surface at Y80-130 the beds of the background lie on it (the
 * Great Unconformity of the Grand Canyon).</li>
 * <li><b>Limestone plateau</b> (the karst of the landform model): thick white calcite beds with grey stone and brown
 * dripstone partings, almost flat (the chalk and limestone cliffs of Dover, the Causses).</li>
 * <li><b>Volcanic district</b> (volcanoes and their roots): lava flows of basalt and andesite between beds of tuff, smooth
 * basalt, a little blackstone and red-brown oxidized tops.</li>
 * <li><b>Arid red beds</b> (the hot zone): sandstone, red sandstone and bands of orange, red, brown, yellow and white
 * terracotta - the colours of the Colorado Plateau.</li></ul>
 * A bed of a coloured rock thins out (a lens of 100-300 blocks): where its lens noise is low the bed is the base rock of the
 * province, so the bands never run on as wallpaper. The beds of a place: a table of layers of 1-9 blocks per province
 * (from the seed), read at the phase y + folds + tilt + ripple. Pure functions of the seed and the inputs. */
public final class Strata {
    public enum Rock { STONE, GRANITE, DIORITE, ANDESITE, TUFF, CALCITE, DEEPSLATE, DRIPSTONE, BASALT, SMOOTH_BASALT, BLACKSTONE,
        SANDSTONE, SMOOTH_SANDSTONE, RED_SANDSTONE, TERRACOTTA, ORANGE, RED, BROWN, YELLOW, WHITE, LIGHT_GRAY }

    public static final int BACKGROUND = 0, FOLDED = 1, MASSIF = 2, LIMESTONE = 3, VOLCANIC = 4, ARID = 5, PROVINCES = 6;
    /** Base rock of each province: a thinned-out bed is this rock. */
    static final Rock[] BASE = {Rock.STONE, Rock.STONE, Rock.GRANITE, Rock.STONE, Rock.BASALT, Rock.SANDSTONE};
    /** Beds of each province: {rock, weight, thinnest, thickest}. */
    private static final Object[][][] PALETTES = {
            {{Rock.STONE, 4.0, 2, 7}, {Rock.ANDESITE, 2.0, 1, 4}, {Rock.TUFF, 1.4, 1, 3}, {Rock.DIORITE, 1.2, 1, 3},
                    {Rock.GRANITE, 0.6, 1, 2}, {Rock.CALCITE, 0.9, 1, 3}, {Rock.DEEPSLATE, 0.5, 1, 2}},
            {{Rock.STONE, 3.0, 2, 6}, {Rock.ANDESITE, 1.6, 1, 4}, {Rock.TUFF, 1.6, 1, 4}, {Rock.DEEPSLATE, 1.4, 1, 3},
                    {Rock.CALCITE, 1.6, 1, 4}, {Rock.DIORITE, 1.0, 1, 3}, {Rock.GRANITE, 0.6, 1, 2}},
            // The cover over a massif's unconformity (the body itself is not bedded).
            {{Rock.STONE, 4.0, 2, 6}, {Rock.ANDESITE, 1.5, 1, 3}, {Rock.TUFF, 1.0, 1, 3}, {Rock.CALCITE, 1.0, 1, 3},
                    {Rock.DIORITE, 0.6, 1, 2}},
            {{Rock.CALCITE, 3.0, 2, 6}, {Rock.STONE, 2.5, 1, 4}, {Rock.DIORITE, 0.8, 1, 2}, {Rock.ANDESITE, 0.6, 1, 2},
                    {Rock.DRIPSTONE, 0.7, 1, 2}, {Rock.TUFF, 0.4, 1, 2}},
            {{Rock.BASALT, 3.0, 2, 6}, {Rock.TUFF, 2.5, 1, 4}, {Rock.ANDESITE, 2.0, 2, 5}, {Rock.SMOOTH_BASALT, 1.0, 1, 3},
                    {Rock.BLACKSTONE, 0.5, 1, 2}, {Rock.BROWN, 0.6, 1, 2}, {Rock.STONE, 0.8, 2, 4}},
            {{Rock.SANDSTONE, 3.0, 2, 6}, {Rock.SMOOTH_SANDSTONE, 1.5, 1, 3}, {Rock.RED_SANDSTONE, 2.0, 1, 4}, {Rock.ORANGE, 1.2, 1, 3},
                    {Rock.RED, 0.8, 1, 2}, {Rock.BROWN, 0.7, 1, 2}, {Rock.YELLOW, 0.6, 1, 2}, {Rock.WHITE, 0.5, 1, 2},
                    {Rock.TERRACOTTA, 1.0, 1, 3}, {Rock.STONE, 0.5, 2, 4}}};
    /** Fold amplitude (blocks) and regional tilt (blocks) of each province. */
    static final double[] FOLD = {3, 14, 2, 2.6, 4, 1.5}, TILT = {14, 22, 10, 10, 10, 6};
    /** Fold wavelengths along and across the strike, the period of the regional tilt, of the ripple of a bed, its height. */
    static final double FOLD_LONG = 900, FOLD_SHORT = 220, TILT_PERIOD = 1600, RIPPLE_PERIOD = 37, RIPPLE = 1.3;
    /** Period of the lens of a bed and the share of it the bed covers (the lens noise over LENS_CUT). */
    static final double LENS_PERIOD = 170, LENS_CUT = -0.4;
    /** The unconformity over a massif: mean height, swing, period. */
    static final double UNCONFORMITY = 105, UNCONFORMITY_SWING = 28, UNCONFORMITY_PERIOD = 700;
    /** Dykes of a massif: half width in noise units, period; diorite patches: threshold, period. */
    static final double DYKE = 0.03, DYKE_PERIOD = 150, PATCH = 0.5, PATCH_PERIOD = 41;
    /** Dither of the province weights (contacts wind, never ruled): amplitude and period. */
    static final double DITHER = 0.18, DITHER_PERIOD = 90;
    private static final int LAYERS = 300;

    private final Rock[][] rocks;
    private final int[][] beds;
    private final int[] offset;
    private final GradientNoise foldA, foldB, foldMix, tilt, ripple, lens, unconformity, dyke, dykeKind, patch;
    private final GradientNoise[] dither = new GradientNoise[PROVINCES];
    private final double cA, sA, cB, sB;

    public Strata(long seed) {
        long s = seed ^ 0x5374_7261_7461L;
        rocks = new Rock[PROVINCES][];
        beds = new int[PROVINCES][];
        offset = new int[PROVINCES];
        for (int p = 0; p < PROVINCES; p++) build(p, GradientNoise.mix(s + p * 0x9E3779B97F4A7C15L));
        foldA = new GradientNoise(s ^ 1); foldB = new GradientNoise(s ^ 2); foldMix = new GradientNoise(s ^ 3);
        tilt = new GradientNoise(s ^ 4); ripple = new GradientNoise(s ^ 5); lens = new GradientNoise(s ^ 6);
        unconformity = new GradientNoise(s ^ 7); dyke = new GradientNoise(s ^ 8); dykeKind = new GradientNoise(s ^ 9);
        patch = new GradientNoise(s ^ 10);
        for (int p = 0; p < PROVINCES; p++) dither[p] = new GradientNoise(s ^ (20 + p));
        double a = GradientNoise.unit(s, 1, 1) * Math.PI, b = a + Math.PI / 3 + GradientNoise.unit(s, 2, 1) * Math.PI / 3;
        cA = Math.cos(a); sA = Math.sin(a); cB = Math.cos(b); sB = Math.sin(b);
    }

    /** The bed table of a province: LAYERS beds drawn from its palette (never the same rock twice in a row). */
    private void build(int p, long key) {
        Object[][] pal = PALETTES[p];
        double total = 0;
        for (Object[] e : pal) total += (double) e[1];
        java.util.List<Rock> rs = new java.util.ArrayList<>();
        java.util.List<Integer> ix = new java.util.ArrayList<>();
        Rock last = null;
        for (int i = 0; i < LAYERS; i++) {
            Object[] pick = pal[0];
            for (int tries = 0; tries < 8; tries++) {
                double u = GradientNoise.unit(key, i, tries) * total;
                for (Object[] e : pal) { u -= (double) e[1]; if (u <= 0) { pick = e; break; } }
                if (pick[0] != last) break;
            }
            int lo = (int) pick[2], hi = (int) pick[3];
            int thick = lo + (int) (GradientNoise.unit(key, i, 99) * (hi - lo + 1));
            for (int k = 0; k < thick; k++) { rs.add((Rock) pick[0]); ix.add(i); }
            last = (Rock) pick[0];
        }
        rocks[p] = rs.toArray(new Rock[0]);
        beds[p] = ix.stream().mapToInt(Integer::intValue).toArray();
        offset[p] = (int) (GradientNoise.unit(key, 7, 7) * rocks[p].length);
    }

    /** Province weights of a place (each 0..1): the volcanic weight (Geology), the ancient massif (Craton), the karst margin,
     * the hot dry zone (zoneT and regional moisture), the ground height (mountains). */
    public static double[] weights(double volcanic, double massif, double karst, double zoneT, double ground) {
        return weights(volcanic, massif, karst, zoneT, -0.3, ground);
    }
    /** Province weights with regional moisture gating the arid red beds so humid warm coasts keep grey rock (iter51,
     * seed -38291746501827 X2125 Z-536: orange terracotta and sandstone under green plains/sparse_jungle). */
    public static double[] weights(double volcanic, double massif, double karst, double zoneT, double moisture, double ground) {
        double[] w = new double[PROVINCES];
        w[BACKGROUND] = 0.35;
        w[FOLDED] = smooth(112, 172, ground);
        w[MASSIF] = smooth(0.35, 0.75, massif) * 0.95;
        w[LIMESTONE] = smooth(Landforms.KARST - 0.02, Landforms.KARST + 0.12, karst) * (1 - smooth(150, 200, ground)) * 0.9;
        w[VOLCANIC] = smooth(0.15, 0.55, volcanic) * 1.1;
        // Arid red beds appear in deserts/badlands (zoneT >= 0.55, where regional moisture is not the dryness signal)
        // and warm dry climates (moisture < 0): never on humid tropical green coasts (iter51, S2 X2125 Z-536).
        double aridDry = Math.max(smooth(0.55, 0.65, zoneT), 1 - smooth(-0.15, 0.02, moisture));
        w[ARID] = smooth(0.42, 0.56, zoneT) * aridDry * 1.05;
        return w;
    }
    /** The province of a column from its weights, dithered by a smooth noise per province (winding contacts). */
    public int province(double[] w, int x, int z) {
        int best = BACKGROUND;
        double top = -1e9;
        for (int p = 0; p < PROVINCES; p++) {
            if (w[p] <= 0.02) continue;
            double v = w[p] + DITHER * dither[p].fractal(x, z, DITHER_PERIOD, 2);
            if (v > top) { top = v; best = p; }
        }
        return best;
    }
    /** The rock of the block (x, y, z) in a province. */
    public Rock rock(int province, int x, int y, int z) {
        if (province == MASSIF && y < UNCONFORMITY + UNCONFORMITY_SWING * unconformity.fractal(x, z, UNCONFORMITY_PERIOD, 2)) {
            // The body of the massif: granite, dykes of diorite and andesite, patches of diorite.
            if (Math.abs(dyke.value(x / DYKE_PERIOD, z / DYKE_PERIOD)) < DYKE)
                return dykeKind.value(x / 400.0, z / 400.0) > 0 ? Rock.DIORITE : Rock.ANDESITE;
            if (patch.value((x + 0.7 * y) / PATCH_PERIOD, (z - 0.4 * y) / PATCH_PERIOD) > PATCH) return Rock.DIORITE;
            return Rock.GRANITE;
        }
        double blend = Math.clamp(.5 + 4 * foldMix.value(x / 4000., z / 4000.), 0., 1.);
        blend *= blend * (3 - 2 * blend);
        double a = blend == 0 ? 0 : foldA.value((x * cA + z * sA) / FOLD_LONG, (-x * sA + z * cA) / FOLD_SHORT);
        double b = blend == 1 ? 0 : foldB.value((x * cB + z * sB) / FOLD_LONG, (-x * sB + z * cB) / FOLD_SHORT);
        double fold = FOLD[province] * (b + (a - b) * blend);
        // Long, continuous bedding with gradual variation between layers.
        double phase = y + fold + TILT[province] * tilt.value(x / TILT_PERIOD, z / TILT_PERIOD)
                + 2.3 * RIPPLE * ripple.value((x + .42 * y) / RIPPLE_PERIOD, (z - .27 * y) / RIPPLE_PERIOD)
                + .82 * lens.value((z + .19 * y) / 11., (x - .16 * y) / 11.);
        Rock[] table = rocks[province];
        int i = Math.floorMod((int) Math.floor(phase) + offset[province], table.length);
        Rock r = table[i];
        Rock base = province == MASSIF ? Rock.STONE : BASE[province];
        if (r == base) return r;
        int bed = beds[province][i];
        // The bed thins out away from its lens; high-contrast dripstone partings pinch out more tightly so they
        // read as natural geological lenses rather than continuous eye-level pinstripes across canyon walls.
        double period = r == Rock.DRIPSTONE ? 72.0 : LENS_PERIOD;
        double cut = r == Rock.DRIPSTONE ? -0.05 : LENS_CUT;
        return lens.value((x + bed * 173.3) / period, (z - bed * 91.7) / period) < cut ? base : r;
    }

    static double smooth(double a, double b, double v) {
        double t = Math.clamp((v - a) / (b - a), 0, 1);
        return t * t * (3 - 2 * t);
    }
}
