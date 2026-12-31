package dev.freshgenerator.landform;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.freshgenerator.core.Landforms;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Interval;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.*;
import net.minecraft.world.level.levelgen.densityfunction.op.SliceFunction;

import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/** Terrain height with the rare large landforms of {@link Landforms} (volcanoes, impact craters, rifts) applied to the
 * input height. The site ground is the input height at the site centre. One model per input pair and compile context.
 * <p>Output {@code height} (default): the landform height over the input {@code height}; {@code arid} (optional) is the
 * aridity of the climate the model reads at a rift site (a fissure of a dry plateau). Output {@code fissure}: the carved
 * ground {@code terrain} of the drainage model with the cracks of the rifts cut in where its dry-bank mask
 * {@code dry_banks} is dry ({@link Landforms#crackGround}); {@code height} is then the landform height node whose model
 * holds the rifts (user request 02.12). */
public record LandformDensity(DensityFunction height, Optional<DensityFunction> arid, String output,
                              Optional<DensityFunction> terrain, Optional<DensityFunction> dryBanks) implements DensityFunction {
    public static final Identifier ID = Identifier.parse("freshgenerator:landforms");
    public static final String LABEL = "FG landforms";
    public static final String HEIGHT = "height", FISSURE = "fissure";
    public static final MapCodec<LandformDensity> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
            DensityFunction.CODEC.fieldOf("height").forGetter(LandformDensity::height),
            DensityFunction.CODEC.optionalFieldOf("arid").forGetter(LandformDensity::arid),
            // An unknown output is a load error, not the height read silently.
            com.mojang.serialization.Codec.STRING.validate(v -> HEIGHT.equals(v) || FISSURE.equals(v) ? com.mojang.serialization.DataResult.success(v)
                    : com.mojang.serialization.DataResult.error(() -> "freshgenerator:landforms output must be height or fissure, got " + v))
                    .optionalFieldOf("output", HEIGHT).forGetter(LandformDensity::output),
            DensityFunction.CODEC.optionalFieldOf("terrain").forGetter(LandformDensity::terrain),
            DensityFunction.CODEC.optionalFieldOf("dry_banks").forGetter(LandformDensity::dryBanks)
    ).apply(i, LandformDensity::new));

    public LandformDensity(DensityFunction height) { this(height, Optional.empty(), HEIGHT, Optional.empty(), Optional.empty()); }

    private record Inputs(DensityFunction height, Optional<DensityFunction> arid) { }
    private static final Map<CompileContext, Map<Inputs, World>> WORLDS = new WeakHashMap<>();

    @Override public DensitySampler compileSampler(CompileContext context) {
        if (FISSURE.equals(output)) {
            // The model of the landform height node this one reads (the world's own), never a second one.
            DensityFunction t = terrain.orElseThrow(() -> new IllegalStateException("freshgenerator:landforms fissure needs terrain"));
            DensityFunction d = dryBanks.orElseThrow(() -> new IllegalStateException("freshgenerator:landforms fissure needs dry_banks"));
            return new FissureSampler(worldOf(height.compileSampler(context)), t.compileSampler(context), d.compileSampler(context));
        }
        World world;
        synchronized (WORLDS) {
            Map<Inputs, World> byInput = WORLDS.computeIfAbsent(context, c -> new java.util.HashMap<>());
            Inputs key = new Inputs(height, arid);
            world = byInput.get(key);
            if (world == null) {
                world = new World(new Landforms(context.createRandom(ID).nextLong()), height.compileSampler(context),
                        arid.map(a -> a.compileSampler(context)).orElse(null));
                byInput.put(key, world);
            }
        }
        return new Sampler(world, height.compileSampler(context));
    }
    @Override public DensityFunction rewriteChildren(DfRewriteRule rule) {
        DensityFunction frozen = dev.freshgenerator.hydrology.VanillaDensityCompiler.freezeForExternal(this, rule);
        if (frozen != null) return frozen;
        return new LandformDensity(rule.rewrite(height), arid.map(rule::rewrite), output, terrain.map(rule::rewrite), dryBanks.map(rule::rewrite));
    }
    @Override public Interval range() {
        if (FISSURE.equals(output) && terrain.isPresent()) {
            // A crack floor stands at FISSURE_FLOOR or higher, never above the terrain.
            Interval t = terrain.get().range();
            return Interval.encapsulating(Math.min(t.min(), (float) (Landforms.FISSURE_FLOOR - 2)), t.max());
        }
        Interval r = height.range();
        // A rift floor stands at an absolute height (RIFT_FLOOR_MIN up), not relative to the input: on high ground the
        // bound input - 120 lay above it (code audit 27.11 OpenAI K-05: 59.6 under a declared floor of 80).
        return Interval.encapsulating(Math.min(r.min() - 120, (float) (Landforms.RIFT_FLOOR_MIN - 1)),
                Math.max(r.max(), (float) (Landforms.SOFT_TOP + Landforms.SOFT_ROOM)));
    }
    @Override public int domainAxes() { return AXIS_X | AXIS_Z; }
    @Override public MapCodec<LandformDensity> codec() { return CODEC; }

    /** The landform model of a world with its site memo and site ground sampler. */
    public static final class World implements Landforms.SiteCache, Landforms.Ground {
        public final Landforms model;
        private final dev.freshgenerator.hydrology.Flat2DSamplerCompiler.Float2D ground;
        // Keep the unmodified samples separate from the finished terrain cache.
        // The same corner can be visited from both sides of a chunk edge.
        private final dev.freshgenerator.core.NodeTable rawCorners = new dev.freshgenerator.core.NodeTable();
        private final Landforms.Ground raw = this::rawHeight;
        /** Aridity of the climate (escarpment aridity), or null: no dry plateaus. */
        private final dev.freshgenerator.hydrology.Flat2DSamplerCompiler.Float2D arid;
        private final Map<Long, Object> sites = new ConcurrentHashMap<>();
        private final Map<Long, Double> bases = new ConcurrentHashMap<>();
        private final Map<Landforms.Volcano, Double> lava = new ConcurrentHashMap<>();
        private static final Object NONE = new Object();
        World(Landforms model, DensitySampler ground) { this(model, ground, null); }
        World(Landforms model, DensitySampler ground, DensitySampler arid) {
            this.model = model;
            this.ground = dev.freshgenerator.hydrology.Flat2DSamplerCompiler.compileEmptyContext(ground);
            this.arid = arid == null ? null : dev.freshgenerator.hydrology.Flat2DSamplerCompiler.compileEmptyContext(arid);
        }
        /** The coast forms over this landform ground (CoastFormDensity binds them when it compiles), or null. */
        private volatile dev.freshgenerator.core.CoastForms coastForms;
        void coastForms(dev.freshgenerator.core.CoastForms f) { coastForms = f; }
        public dev.freshgenerator.core.CoastForms coastForms() { return coastForms; }
        /** Aridity at a rift site (compiled flat 2D evaluator). */
        @Override public double aridity(int x, int z) {
            return arid == null ? 0 : arid.sample(x, z);
        }

        private double rawHeight(int x, int z) {
            if (((x | z) & 3) != 0) return ground.sample(x, z);
            int i = x >> 2, j = z >> 2;
            float value = rawCorners.get(i, j);
            if (Float.isNaN(value)) {
                value = ground.sample(x, z);
                rawCorners.put(i, j, value);
            }
            return value;
        }
        /** Site selection and surface generation must see the same foundation. */
        @Override public double at(int x, int z) { return Landforms.supportedSlope(raw, x, z, rawHeight(x, z)); }
        /** Volcano cells memoized in front of the site map: a direct-mapped table over the low bits of both cell indices
         * (32 x 32 km without conflicts). The geothermal weight of every column reads nine cells (Geology.volcanic), and the
         * map boxed a key on each read (code review 30.11). A replaced entry is the same site again. */
        private record VolcanoCell(int i, int j, Object site) { }
        private final java.util.concurrent.atomic.AtomicReferenceArray<VolcanoCell> volcanoCells = new java.util.concurrent.atomic.AtomicReferenceArray<>(1 << 8);
        @Override public Landforms.Volcano volcano(int i, int j, Landforms m, Landforms.Ground g) {
            int slot = (i & 15) | (j & 15) << 4;
            VolcanoCell e = volcanoCells.getAcquire(slot);
            if (e == null || e.i != i || e.j != j) {
                long key = key(i, j, 1);
                Object o = sites.get(key);
                if (o == null) { var v = m.volcano(i, j, g); o = v == null ? NONE : v; trim(); sites.put(key, o); }
                e = new VolcanoCell(i, j, o);
                volcanoCells.setRelease(slot, e);
            }
            return e.site == NONE ? null : (Landforms.Volcano) e.site;
        }
        @Override public Landforms.Crater crater(int i, int j, Landforms m, Landforms.Ground g) {
            long key = key(i, j, 2);
            Object o = sites.get(key);
            if (o == null) { var c = m.crater(i, j, g); o = c == null ? NONE : c; trim(); sites.put(key, o); }
            return o == NONE ? null : (Landforms.Crater) o;
        }
        @Override public Landforms.Rift rift(int i, int j, Landforms m, Landforms.Ground g) {
            long key = key(i, j, 5);
            Object o = sites.get(key);
            if (o == null) { var r = m.rift(i, j, g, this); o = r == null ? NONE : r; trim(); sites.put(key, o); }
            return o == NONE ? null : (Landforms.Rift) o;
        }
        @Override public Landforms.Ponor ponor(int i, int j, Landforms m, Landforms.Ground g) {
            long key = key(i, j, 6);
            Object o = sites.get(key);
            if (o == null) { var p = m.ponor(i, j, g, this); o = p == null ? NONE : p; trim(); sites.put(key, o); }
            return o == NONE ? null : (Landforms.Ponor) o;
        }
        @Override public double base(int x, int z, Landforms.Ground g) {
            long key = key(x, z, 3);
            Double v = bases.get(key);
            if (v == null) { v = g.at(x, z); trim(); bases.put(key, v); }
            return v;
        }
        /** Sites that can touch each influence cell: one lookup per sample instead of eighteen site lookups (the
         * drainage model reads the ground at thousands of points per tile). Direct-mapped on the low INFLUENCE_BITS of
         * both cell indices (a 32 x 32 km window without conflicts): one array read per sample - a ConcurrentHashMap
         * with a boxed key cost 3.4 ms per desert chunk. A pure memo: a replaced entry is the same list again. */
        private static final int INFLUENCE_BITS = 6, INFLUENCE_MASK = (1 << INFLUENCE_BITS) - 1;
        private record Influence(int i, int j, java.util.List<Object> list) { }
        private final java.util.concurrent.atomic.AtomicReferenceArray<Influence> influence = new java.util.concurrent.atomic.AtomicReferenceArray<>(1 << (2 * INFLUENCE_BITS));
        java.util.List<Object> candidates(int x, int z) {
            int ci = Math.floorDiv(x, Landforms.INFLUENCE_CELL), cj = Math.floorDiv(z, Landforms.INFLUENCE_CELL);
            int slot = (ci & INFLUENCE_MASK) | (cj & INFLUENCE_MASK) << INFLUENCE_BITS;
            Influence e = influence.getAcquire(slot);
            if (e != null && e.i == ci && e.j == cj) return e.list;
            java.util.List<Object> list = model.candidates(ci, cj, this, this);
            influence.setRelease(slot, new Influence(ci, cj, list));
            return list;
        }
        /** Landform height at (x, z) from the base height h there. */
        public double apply(int x, int z, double h) {
            h = Landforms.supportedSlope(raw, x, z, h);
            java.util.List<Object> c = candidates(x, z);
            return c.isEmpty() ? h : model.apply(x, z, h, Landforms.touching(c, x, z), this, this);
        }
        /** Volcanoes, craters and rifts touching (x, z). */
        public java.util.List<Object> near(int x, int z) { return Landforms.touching(candidates(x, z), x, z); }
        public double baseAt(int x, int z) { return base(x, z, this); }
        /** Whether the drainage network ends at (x, z): a rift or the lava crater of an active volcano that holds a lake. */
        public boolean sink(int x, int z) {
            java.util.List<Object> c = candidates(x, z);
            return !c.isEmpty() && (Landforms.sink(Landforms.touching(c, x, z), x, z) || !Double.isNaN(lavaAt(x, z)));
        }
        /** The ponor whose doline holds (x, z), or null (HydroInputs.ponor: the water that reaches its bottom sinks). */
        public Landforms.Ponor ponor(int x, int z) {
            java.util.List<Object> c = candidates(x, z);
            return c.isEmpty() ? null : Landforms.ponorAt(c, x, z);
        }
        /** The ponor whose bottom lies within radius blocks of (x, z), or null (its swallow hole and throat reach beyond the
         * outline of the doline: the hole lies at the end of the stream, up to 8 blocks off the bottom). */
        public Landforms.Ponor ponorNear(int x, int z, double radius) {
            java.util.List<Object> c = candidates(x, z);
            for (Object o : c) if (o instanceof Landforms.Ponor p && Math.hypot(x - p.x, z - p.z) < radius) return p;
            return null;
        }
        /** Whether a lava tube can pass under (x, z): a shield or stratovolcano on land with lava flows among the sites of
         * its area (LavaTubes.span reads no other site). A cheap test before the sites touching the column. */
        public boolean tubesPossible(int x, int z) {
            for (Object o : candidates(x, z))
                if (o instanceof Landforms.Volcano v && !v.ocean && (v.kind == Landforms.Kind.SHIELD || v.kind == Landforms.Kind.STRATO)
                        && v.hasFlows()) return true;
            return false;
        }
        /** The karst field (Landforms.karst; above Landforms.KARST the rock is karst). */
        public double karst(int x, int z) { return model.karst(x, z); }
        /** Ecological stand-replacing disturbance intensity [0..1] from active/dormant volcanoes and
         * fresh/old impact craters, producing concentric pioneer-succession rings around vents and impacts. */
        public double ecologicalDisturbance(int x, int z) {
            java.util.List<Object> c = candidates(x, z);
            if (c.isEmpty()) return 0.0;
            double best = 0.0;
            for (Object o : c) {
                if (o instanceof Landforms.Volcano v && !v.ocean) {
                    if (v.stage == Landforms.Stage.EXTINCT) continue;
                    double r = Math.hypot(x - v.x, z - v.z) / Math.max(1.0, v.radius);
                    double inner = v.stage == Landforms.Stage.ACTIVE ? 1.25 : 1.05;
                    double outer = v.stage == Landforms.Stage.ACTIVE ? 2.40 : 1.80;
                    double peak = v.stage == Landforms.Stage.ACTIVE ? 1.0 : 0.72;
                    if (r < outer) {
                        double t = Math.clamp((outer - r) / (outer - inner), 0.0, 1.0);
                        best = Math.max(best, peak * t * t * (3.0 - 2.0 * t));
                    }
                } else if (o instanceof Landforms.Crater cr && cr.age != Landforms.Age.ANCIENT) {
                    double r = Math.hypot(x - cr.x, z - cr.z) / Math.max(1.0, cr.radius);
                    double inner = cr.age == Landforms.Age.FRESH ? 1.35 : 1.05;
                    double outer = cr.age == Landforms.Age.FRESH ? 3.80 : 2.10;
                    double peak = cr.age == Landforms.Age.FRESH ? 1.0 : 0.45;
                    if (r < outer) {
                        double t = Math.clamp((outer - r) / (outer - inner), 0.0, 1.0);
                        best = Math.max(best, peak * t * t * (3.0 - 2.0 * t));
                    }
                }
            }
            return best;
        }
        /** Blocks from the outer edge of the walls of the rift (x, z) lies in, +inf outside every rift (HydroInputs.sinkInside). */
        public double sinkInside(int x, int z) {
            java.util.List<Object> c = candidates(x, z);
            if (c.isEmpty()) return Double.POSITIVE_INFINITY;
            double in = Landforms.riftInside(Landforms.touching(c, x, z), x, z);
            return Double.isNaN(in) ? Double.POSITIVE_INFINITY : in;
        }
        /** Share of volcanic rock at the surface at (x, z) (Landforms.volcanicGround): no karst entrance opens there. */
        public double volcanicGround(int x, int z) {
            java.util.List<Object> c = candidates(x, z);
            return c.isEmpty() ? 0 : Landforms.volcanicGround(Landforms.touching(c, x, z), x, z);
        }
        /** Share of the rain soaking into the ground at (x, z): the young cones of volcanoes (Landforms.infiltration). */
        public double infiltration(int x, int z) {
            java.util.List<Object> c = candidates(x, z);
            return c.isEmpty() ? 0 : Landforms.infiltration(Landforms.touching(c, x, z), x, z);
        }
        /** Whether (x, z) lies inside a rift (its floor and walls). */
        public boolean inRift(int x, int z) {
            java.util.List<Object> c = candidates(x, z);
            return !c.isEmpty() && Landforms.sink(Landforms.touching(c, x, z), x, z);
        }
        /** Whether the ground below the sea level at (x, z) is no sea: the open air of a rift and of the band beside its
         * walls, and the bowl of a crater closed above the sea level (Landforms.closedBowl). The drainage model alone
         * decides the water there (HydroField.Column.seaFree). */
        public boolean seaFree(int x, int z) {
            java.util.List<Object> c = candidates(x, z);
            if (c.isEmpty()) return false;
            java.util.List<Object> t = Landforms.touching(c, x, z);
            return Landforms.nearGorge(t, x, z, Landforms.RIFT_DRY_MARGIN) || model.closedBowl(t, x, z, this, this);
        }
        /** Whether the cone of a volcano reaches (x, z): an ocean volcano (island or seamount) or the flank of a coastal
         * one running out over the sea (a shield on the shore raised the sea floor at Y52 to land at Y84 under a
         * cold_ocean biome and an ocean ruin, seed 7391827364 X-2555 Z-3920). */
        public boolean oceanIsland(int x, int z) {
            // The islands of the coast forms (skerries, karst towers in the sea, the motu of atolls: CoastForms.island).
            var f = coastForms;
            if (f != null && f.island(x, z) != dev.freshgenerator.core.CoastForms.NONE) return true;
            java.util.List<Object> c = candidates(x, z);
            if (c.isEmpty()) return false;
            for (Object o : Landforms.touching(c, x, z))
                if (o instanceof Landforms.Volcano v && v.covers(x, z)) return true;
            return false;
        }
        /** The ground the landforms make at (x, z) where the cone of a volcano, an island of the coast forms, or the
         * shallow coral ring of an atoll reaches it (before rivers), NaN elsewhere: marine structures keep to the water round it. */
        public double islandGround(int x, int z) {
            var f = coastForms;
            if (!oceanIsland(x, z) && (f == null || !f.atollRing(x, z))) return Double.NaN;
            java.util.List<Object> t = Landforms.touching(candidates(x, z), x, z);
            double g = model.apply(x, z, at(x, z), t, this, this);
            return f == null ? g : f.apply(x, z, g);
        }
        /** Whether (x, z) lies inside a gorge or a crack, or within margin blocks of its walls (not a graben). */
        public boolean nearRift(int x, int z, double margin) {
            java.util.List<Object> c = candidates(x, z);
            return !c.isEmpty() && Landforms.nearRift(Landforms.touching(c, x, z), x, z, margin);
        }
        /** Whether no native spring may open at (x, z): the bowl of a crater (to 1.3 radii) and a karst tower - fresh walls of
         * rock a spring pours down without end (audit of c3dd6c0b: 337 blocks of running water down the wall of a fresh
         * crater in 300 ticks, seed -4756493632494684 X-16025 Z-14910; a lava spring on the wall of a tower in a jungle,
         * seed 7530314643498206 X2760 Y118 Z6678). */
        public boolean springFree(int x, int z) {
            var f = coastForms;
            if (f != null && f.towerRise(x, z) > 1) return true;
            java.util.List<Object> c = candidates(x, z);
            if (c.isEmpty()) return false;
            for (Object o : Landforms.touching(c, x, z))
                if (o instanceof Landforms.Crater cr && Math.hypot(x - cr.x, z - cr.z) < cr.radius * 1.3) return true;
            return false;
        }
        /** Whether a crack of a rift may reach (x, z): a cheap test before the cracks themselves (one lookup). */
        public boolean cracksNear(int x, int z) { return Landforms.hasCracks(candidates(x, z)); }
        /** Whether (x, z) lies within margin blocks of a crack (a fissure, the end of a gorge) - also where the water keeps
         * it shut. For the planners of roads: a crack is a hole a path cannot cross (RoadHoles). */
        public boolean nearCrack(int x, int z, double margin) {
            java.util.List<Object> c = candidates(x, z);
            return !c.isEmpty() && Landforms.crackAt(Landforms.touching(c, x, z), x, z, margin) != null;
        }
        /** Whether no native badlands pillar may rise at (x, z) (LandformMaterials.noPillar). */
        public boolean noPillar(int x, int z) {
            java.util.List<Object> c = candidates(x, z);
            return !c.isEmpty() && dev.freshgenerator.core.LandformMaterials.noPillar(Landforms.touching(c, x, z), x, z);
        }
        /** Whether no surface structure may stand at (x, z) (LandformMaterials.noBuild). */
        public boolean noBuild(int x, int z) {
            java.util.List<Object> c = candidates(x, z);
            return !c.isEmpty() && dev.freshgenerator.core.LandformMaterials.noBuild(Landforms.touching(c, x, z), x, z);
        }
        /** Whether no snow lies at (x, z): the crater and fresh flows of an active volcano (LandformMaterials.hot). */
        public boolean hot(int x, int z) {
            java.util.List<Object> c = candidates(x, z);
            return !c.isEmpty() && dev.freshgenerator.core.LandformMaterials.hot(Landforms.touching(c, x, z), x, z);
        }
        /** The candidates of (x, z) when its influence cell is built already, else null: a read that builds nothing. */
        java.util.List<Object> builtCandidates(int x, int z) {
            int ci = Math.floorDiv(x, Landforms.INFLUENCE_CELL), cj = Math.floorDiv(z, Landforms.INFLUENCE_CELL);
            Influence e = influence.getAcquire((ci & INFLUENCE_MASK) | (cj & INFLUENCE_MASK) << INFLUENCE_BITS);
            return e != null && e.i == ci && e.j == cj ? e.list : null;
        }
        /** hot() from a built influence cell only, null when the cell is not built (the server thread: snowfall after a
         * restart built the volcanoes, rifts and ponors of a fresh influence cell there, 61-222 ms each - audit 01.12 B-6). */
        public Boolean hotIfBuilt(int x, int z) {
            java.util.List<Object> c = builtCandidates(x, z);
            if (c == null) return null;
            return !c.isEmpty() && dev.freshgenerator.core.LandformMaterials.hot(Landforms.touching(c, x, z), x, z);
        }
        /** The point on the axis of a rift that crosses the lattice cell centred on (cx, cz) (within half blocks of the
         * centre on both axes, where the rift is wide and deep enough), or null. The drainage model moves the cell's node
         * there, so that its lattice sees rifts narrower than the lattice spacing. */
        public int[] snapToRift(int cx, int cz, int half) {
            java.util.List<Object> c = candidates(cx, cz);
            if (c.isEmpty()) return null;
            for (Object o : c) {
                if (!(o instanceof Landforms.Rift rf)) continue;
                int[] p = Landforms.riftSnap(rf, cx, cz, half);
                if (p != null) return p;
            }
            // A ponor whose swallow hole lies in the cell: the node stands on it, so the lattice sees the doline (narrower
            // than the lattice spacing) as the pit the water of the valley runs into.
            // Half-open, like the cells of the lattice: a bottom on the edge between two cells belongs to one node only (with a
            // closed interval two or four nodes stood on it and the streams ended in two places - code review 30.11).
            for (Object o : c)
                if (o instanceof Landforms.Ponor pn && pn.x - cx >= -half && pn.x - cx < half && pn.z - cz >= -half && pn.z - cz < half)
                    return new int[]{pn.x, pn.z};
            return null;
        }
        /** Lava level of the active crater containing (x, z) (on land or a volcanic island), or NaN. */
        public double lavaAt(int x, int z) {
            java.util.List<Object> c = candidates(x, z);
            if (c.isEmpty()) return Double.NaN;
            for (Object o : c) {
                if (!(o instanceof Landforms.Volcano v) || !v.lavaCrater()) continue;
                // Only in the pit, whose rim the 32 probes of the level hold: a rift or a crater cutting the crater floor
                // between the pit and the rim would get lava to the lake level without a wall (audit 01.12 M-3).
                if (Math.hypot(x - v.x, z - v.z) >= Math.min(v.craterR, v.pitRadius(Math.atan2(z - v.z, x - v.x)) + 2)) continue;
                Double level = lava.get(v);
                if (level == null) { level = model.lavaLevel(v, this, this); if (lava.size() > 4096) lava.clear(); lava.put(v, level); }
                if (!Double.isNaN(level)) return level;
            }
            return Double.NaN;
        }
        /** Whether any landform candidate lies in the influence cell containing (x, z). */
        public boolean anyNearCell(int x, int z) { return !candidates(x, z).isEmpty(); }
        /** Whether any active lava-crater volcano candidate lies in the influence cell containing (x, z). */
        public boolean hasLavaNear(int x, int z) {
            for (Object o : candidates(x, z))
                if (o instanceof Landforms.Volcano v && v.lavaCrater()) return true;
            return false;
        }
        /** Whether the surface of the lava lake at (x, z) is a crust plate (only meaningful where lavaAt is a level). */
        public boolean crustAt(int x, int z) {
            for (Object o : candidates(x, z))
                if (o instanceof Landforms.Volcano v && v.lavaCrater() && Math.hypot(x - v.x, z - v.z) < Math.min(v.craterR, v.pitRadius(Math.atan2(z - v.z, x - v.x)) + 2)) return v.crust(x, z);
            return false;
        }
        private void trim() {
            // Pure memo: a cleared entry is recomputed to the same value.
            if (sites.size() > 16384) sites.clear();
            if (bases.size() > 16384) bases.clear();
        }
        private static long key(int i, int j, int kind) {
            return dev.freshgenerator.core.GradientNoise.mix((((long) i & 0x1FFF_FFFFL) << 32) ^ (j & 0xFFFFFFFFL) ^ ((long) kind << 61));
        }
    }

    /** The carved ground with the cracks of the rifts cut in (output fissure): the cracks are narrower than the terrain
     * grid of 4 blocks and the drainage lattice, so they are cut here, after the drainage model, into its carved ground and
     * only where its dry-bank mask is dry (Landforms.crackGround). Columns without a crack read the terrain unchanged. */
    public static final class FissureSampler implements DensitySampler {
        private final World world;
        private final DensitySampler terrain, dry;
        FissureSampler(World world, DensitySampler terrain, DensitySampler dry) { this.world = world; this.terrain = terrain; this.dry = dry; }
        @Override public float sampleValue(SamplerContext context, int x, int y, int z) {
            float t = terrain.sampleValue(context, x, y, z);
            if (world == null) return t;
            java.util.List<Object> c = world.candidates(x, z);
            if (c.isEmpty() || !Landforms.hasCracks(c)) return t;
            return (float) Landforms.crackGround(Landforms.touching(c, x, z), x, z, t, () -> dry.sampleValue(context, x, y, z));
        }
        @Override public void sampleVolume(SamplerContext context, DensityBuffer output, DensityVolume volume) {
            terrain.sampleVolume(context, output, volume);
            if (world == null) return;
            for (int a = 0; a < volume.sizeX(); a++) for (int b = 0; b < volume.sizeZ(); b++) {
                int x = volume.blockX(a), z = volume.blockZ(b);
                java.util.List<Object> c = world.candidates(x, z);
                if (c.isEmpty() || !Landforms.hasCracks(c)) continue;
                float t = output.get(volume.indexUnchecked(a, 0, b));
                int y0 = volume.blockY(0);
                float v = (float) Landforms.crackGround(Landforms.touching(c, x, z), x, z, t, () -> dry.sampleValue(context, x, y0, z));
                if (v == t) continue;
                for (int y = 0; y < volume.sizeY(); y++) output.set(volume.indexUnchecked(a, y, b), v);
            }
        }
    }

    public static final class Sampler implements DensitySampler {
        private final World world;
        private final DensitySampler height;
        Sampler(World world, DensitySampler height) { this.world = world; this.height = height; }
        public World world() { return world; }
        public DensitySampler height() { return height; }
        @Override public float sampleValue(SamplerContext context, int x, int y, int z) {
            // A grid node asked for again in the same surface pass and sampling context (LandformSurfaceScope.Corners).
            if (y == 0 && ((x | z) & 3) == 0) {
                LandformSurfaceScope.Corners memo = LandformSurfaceScope.corners(world, context);
                if (memo != null) {
                    float known = memo.get(x, z);
                    if (known == known) return known;
                    float value = (float) world.apply(x, z, height.sampleValue(context, x, y, z));
                    memo.put(x, z, value);
                    return value;
                }
            }
            return (float) world.apply(x, z, height.sampleValue(context, x, y, z));
        }
        @Override public void sampleVolume(SamplerContext context, DensityBuffer output, DensityVolume volume) {
            for (int a = 0; a < volume.sizeX(); a++) for (int b = 0; b < volume.sizeZ(); b++) {
                float v = sampleValue(context, volume.blockX(a), volume.blockY(0), volume.blockZ(b));
                for (int y = 0; y < volume.sizeY(); y++) output.set(volume.indexUnchecked(a, y, b), v);
            }
        }
    }

    private static final Map<RandomState, World> BOUND = new WeakHashMap<>();

    /** The last world looked up, without the lock: every column of the snow decoration on every generation thread and
     * every snowfall in the game asks (a global monitor per call - audit 01.12 B-6). Weak: a closed world is not held. */
    private record Last(java.lang.ref.WeakReference<RandomState> state, java.lang.ref.WeakReference<World> world, boolean none) { }
    private static volatile Last last;

    /** The landform model of a world (null for worlds without it). */
    public static World world(RandomState state, NoiseGeneratorSettings settings) {
        Last l = last;
        if (l != null && l.state.get() == state) {
            if (l.none) return null;
            World w = l.world.get();
            if (w != null) return w;
        }
        World known;
        synchronized (BOUND) {
            if (BOUND.containsKey(state)) {
                known = BOUND.get(state);
                last = new Last(new java.lang.ref.WeakReference<>(state), new java.lang.ref.WeakReference<>(known), known == null);
                return known;
            }
        }
        World found = null;
        for (var debug : settings.debugFunctions().functions()) {
            if (!debug.label().equals(LABEL)) continue;
            found = worldOf(state.getSampler(debug.function()));
            if (found != null) break;
        }
        synchronized (BOUND) { BOUND.put(state, found); }
        last = new Last(new java.lang.ref.WeakReference<>(state), new java.lang.ref.WeakReference<>(found), found == null);
        return found;
    }

    /** The landform model already bound to a world state (null when none was looked up yet or there is none). */
    public static World boundWorld(RandomState state) {
        Last l = last;
        if (l != null && l.state.get() == state) {
            if (l.none) return null;
            World w = l.world.get();
            if (w != null) return w;
        }
        synchronized (BOUND) { return BOUND.get(state); }
    }
    public static void clearLast() { last = null; }

    /** The landform model behind a compiled sampler, through the cache and slice wrappers the compiler puts round it
     * (the surface rule saw YSampler -> CachingDensitySampler -> YSampler -> Sampler and gave up at the first YSampler:
     * no volcanic rock, no crater breccia anywhere - OpenAI 26.11 code finding 1). Null when there is none. */
    public static World worldOf(DensitySampler sampler) {
        for (int guard = 0; guard < 16 && sampler != null; guard++) {
            switch (sampler) {
                case Sampler s -> { return s.world(); }
                case FissureSampler f -> { return f.world; }
                case CoastFormDensity.Sampler cf -> sampler = cf.input();
                case dev.freshgenerator.climate.FreshDensityRewriter.UnwrappableSampler u -> sampler = u.input();
                case CachingDensitySampler cache -> sampler = cache.input();
                case SliceFunction.YSampler horizontal -> sampler = horizontal.input();
                default -> { return null; }
            }
        }
        return null;
    }
}
