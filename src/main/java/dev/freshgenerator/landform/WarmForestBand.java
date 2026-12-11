package dev.freshgenerator.landform;

import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;

/** The warm edge of the temperate forests (biome-neighbourhood audit of 379a0822, K1/K6: jungle against birch, oak and dark
 * forest along 155 km of three seeds, the border exactly on the native temperature threshold 0.20; user decision 04.12: no
 * new biome, the middle of the table). In the humid columns the native table jumps from birch forest (humidity 3) and dark
 * forest (4) straight to jungle; its middle column holds the broadleaf forest on both sides of the threshold. Around the
 * threshold the humidity of a forest cell is drawn toward the middle (weight w, full within CORE of 0.20, none past FADE),
 * and the cell is read again: birch and dark forest give way to oak forest on the warm side of the temperate zone, the
 * jungle begins with its open edge (sparse jungle: fancy oaks, jungle bushes, single jungle trees) and closes further on.
 * The order is the zonal one: small-leaved forest, broadleaf forest, warm forest with lianas, rain forest. A pure function
 * of the climate point of the cell, so the chunk, the biome search and the forest model agree. */
public final class WarmForestBand {
    /** Band round the threshold. The first width (core 0.045, fade to 0.095/0.10) took 8.6% of birch forest down to 0.04% and
     * 18% of dense jungle down to 1% in a window of seed 8675309 (subagent audit of 2a4fb38a): the temperature changes slowly
     * there, and the band covered the whole warm edge. */
    public static final double THRESHOLD = .20, CORE_COLD = .02, CORE_WARM = .02, FADE_COLD = .05, FADE_WARM = .055;
    /** Weight above which a jungle cell of the band is its open edge (sparse jungle). */
    public static final double EDGE = .15;
    private static final java.util.Set<String> FORESTS = java.util.Set.of("minecraft:birch_forest", "minecraft:old_growth_birch_forest",
            "minecraft:dark_forest", "minecraft:jungle", "minecraft:sparse_jungle", "minecraft:bamboo_jungle");
    private static final java.util.Map<MultiNoiseBiomeSource, WarmForestBand> BANDS = new java.util.WeakHashMap<>();
    private record Last(java.lang.ref.WeakReference<MultiNoiseBiomeSource> source, java.lang.ref.WeakReference<WarmForestBand> band) { }
    private static volatile Last last;

    private final Holder<Biome> sparse, forest;
    private WarmForestBand(MultiNoiseBiomeSource source) {
        Holder<Biome> s = null, f = null;
        for (Holder<Biome> h : source.possibleBiomes()) {
            if (id(h).equals("minecraft:sparse_jungle")) s = h;
            if (id(h).equals("minecraft:forest")) f = h;
        }
        sparse = s; forest = f;
    }
    public static WarmForestBand of(MultiNoiseBiomeSource source) {
        Last l = last;
        if (l != null && l.source.get() == source) {
            WarmForestBand b = l.band.get();
            if (b != null) return b;
        }
        WarmForestBand b;
        synchronized (BANDS) { b = BANDS.computeIfAbsent(source, WarmForestBand::new); }
        last = new Last(new java.lang.ref.WeakReference<>(source), new java.lang.ref.WeakReference<>(b));
        return b;
    }
    public static void clearLast() { last = null; }
    static String id(Holder<Biome> h) { return h.unwrapKey().map(k -> k.identifier().toString()).orElse(""); }
    public static boolean concerns(String id) { return FORESTS.contains(id); }

    /** Weight of the band at native temperature t. */
    public static double weight(double t) {
        double d = t - THRESHOLD;
        if (d >= 0) return d <= CORE_WARM ? 1 : d >= FADE_WARM ? 0 : smooth((FADE_WARM - d) / (FADE_WARM - CORE_WARM));
        d = -d;
        return d <= CORE_COLD ? 1 : d >= FADE_COLD ? 0 : smooth((FADE_COLD - d) / (FADE_COLD - CORE_COLD));
    }
    private static double smooth(double v) { return v * v * (3 - 2 * v); }

    /** The biome of a forest cell of the source at block (x, z) with climate point p (b: the source's biome there), or b. The
     * band's temperature is dithered as the land rules are (LandBiomeRules.ditherT): its edges follow no isotherm. */
    public Holder<Biome> apply(MultiNoiseBiomeSource source, Holder<Biome> b, Climate.TargetPoint p, int x, int z) {
        if (!FORESTS.contains(id(b))) return b;
        double t = Climate.unquantizeCoord(p.temperature()) + dev.freshgenerator.core.LandBiomeRules.ditherT(x, z);
        double h = Climate.unquantizeCoord(p.humidity());
        double w = weight(t);
        if (w <= 0 || h <= 0) return b;
        long drawn = Climate.quantizeCoord((float) (h * (1 - w)));
        Holder<Biome> r = source.getNoiseBiome(new Climate.TargetPoint(p.temperature(), drawn, p.continentalness(), p.erosion(), p.depth(), p.weirdness()));
        String rid = id(r);
        if (!FORESTS.contains(rid) && !rid.equals("minecraft:forest")) {
            // The middle column gives plains where the weirdness is positive (the variants of the table): a bamboo jungle
            // stayed against the oak forest of its neighbours (subagent audit of 2a4fb38a, seed 42 X-1500 Z5895: 2704 blocks
            // of border). The forest cell follows the chain anyway: oak forest in the core, the open jungle edge round it.
            boolean jungle = id(b).contains("jungle");
            if (w >= .6 && forest != null) return forest;
            if (jungle && w > EDGE && sparse != null) return sparse;
            return b;
        }
        if ((rid.equals("minecraft:jungle") || rid.equals("minecraft:bamboo_jungle")) && w > EDGE && sparse != null) return sparse;
        return r;
    }
}
