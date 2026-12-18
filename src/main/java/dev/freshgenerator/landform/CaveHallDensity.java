package dev.freshgenerator.landform;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.freshgenerator.core.CaveHalls;
import dev.freshgenerator.core.Landforms;
import dev.freshgenerator.mixin.CompileSeedAccessor;
import dev.freshgenerator.underground.UnderLayers;
import dev.freshgenerator.underground.CaveBiomes;
import java.lang.ref.WeakReference;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.densityfunction.generator.ConstantFunction;
import dev.freshgenerator.core.hydro.BaseTerrain;
import dev.freshgenerator.core.hydro.HydroClimate;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroModel;
import dev.freshgenerator.hydrology.HydrologyDensity;
import dev.freshgenerator.hydrology.VanillaDensityCompiler;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Interval;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.*;
import net.minecraft.world.level.levelgen.densityfunction.op.SliceFunction;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** The halls of the cave biomes ({@link CaveHalls}): their density (negative in their air, 2 far from any). Inputs: the
 * terrain of the drainage model (its ground before the rivers; its rivers and lakes for the skylights only), the floors of
 * the upper and the main karst level (the galleries a hall opens into), the dry floor of the landforms (the karst field,
 * the volcanic ground) and the climate of the land (zone temperature, moisture and erosion: the setting of the land is
 * classified as the drainage model does, from the inputs themselves - the halls are read on the server thread by the
 * biome search and the fallback resolver, and the drainage model must not be built there, review 01.12). One model per
 * compile context (world). */
public record CaveHallDensity(DensityFunction terrain, DensityFunction upper, DensityFunction main, DensityFunction landforms,
                              DensityFunction temperature, DensityFunction moisture, DensityFunction erosion,
                              DensityFunction upperTube, DensityFunction mainTube, DensityFunction deep, DensityFunction lower,
                              DensityFunction deepTube, DensityFunction lowerTube) implements DensityFunction {
    private static final DensityFunction DEEP_DEFAULT = new ConstantFunction(-48f), LOWER_DEFAULT = new ConstantFunction(-70f);
    private static final DensityFunction SOLID = new ConstantFunction(4f);

    public CaveHallDensity(DensityFunction terrain, DensityFunction upper, DensityFunction main, DensityFunction landforms,
                           DensityFunction temperature, DensityFunction moisture, DensityFunction erosion, DensityFunction upperTube,
                           DensityFunction mainTube) {
        this(terrain, upper, main, landforms, temperature, moisture, erosion, upperTube, mainTube, DEEP_DEFAULT, LOWER_DEFAULT, SOLID, SOLID);
    }
    public static final Identifier ID = Identifier.parse("freshgenerator:cave_halls");
    public static final MapCodec<CaveHallDensity> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
            DensityFunction.CODEC.fieldOf("terrain").forGetter(CaveHallDensity::terrain),
            DensityFunction.CODEC.fieldOf("upper_level").forGetter(CaveHallDensity::upper),
            DensityFunction.CODEC.fieldOf("main_level").forGetter(CaveHallDensity::main),
            DensityFunction.CODEC.fieldOf("landforms").forGetter(CaveHallDensity::landforms),
            DensityFunction.CODEC.fieldOf("temperature").forGetter(CaveHallDensity::temperature),
            DensityFunction.CODEC.fieldOf("moisture").forGetter(CaveHallDensity::moisture),
            DensityFunction.CODEC.fieldOf("erosion").forGetter(CaveHallDensity::erosion),
            DensityFunction.CODEC.fieldOf("upper_tube").forGetter(CaveHallDensity::upperTube),
            DensityFunction.CODEC.fieldOf("main_tube").forGetter(CaveHallDensity::mainTube),
            DensityFunction.CODEC.optionalFieldOf("deep_level", DEEP_DEFAULT).forGetter(CaveHallDensity::deep),
            DensityFunction.CODEC.optionalFieldOf("lower_level", LOWER_DEFAULT).forGetter(CaveHallDensity::lower),
            DensityFunction.CODEC.optionalFieldOf("deep_tube", SOLID).forGetter(CaveHallDensity::deepTube),
            DensityFunction.CODEC.optionalFieldOf("lower_tube", SOLID).forGetter(CaveHallDensity::lowerTube)
    ).apply(i, CaveHallDensity::new));
    /** Debug label of the hall density in the noise settings (SpeleoCaveCompiler.HALL_LABEL). */
    public static final String LABEL = "FG cave halls";

    public interface FrostSource {
        NoiseBasedChunkGenerator freshgenerator$frostGenerator();
    }

    /** Implemented by {@code RandomStateFrostMixin} so {@code RandomState} directly owns its hall model without static GC roots. */
    public interface StateHolder {
        boolean freshgenerator$hasHallModel();
        Model freshgenerator$hallModel();
        void freshgenerator$setHallModel(Model model);
    }

    private static final WeakReference<Model> NONE_SENTINEL = new WeakReference<>(null);
    private static final Map<CompileContext, Map<List<DensityFunction>, WeakReference<Model>>> MODELS = new WeakHashMap<>();

    @Override public DensitySampler compileSampler(CompileContext context) {
        List<DensityFunction> key = List.of(terrain, upper, main, landforms, temperature, moisture, erosion, upperTube, mainTube, deep, lower, deepTube, lowerTube);
        Model model;
        synchronized (MODELS) {
            Map<List<DensityFunction>, WeakReference<Model>> byInputs = MODELS.computeIfAbsent(context, c -> new HashMap<>());
            WeakReference<Model> ref = byInputs.get(key);
            if (ref == NONE_SENTINEL) {
                model = null;
            } else {
                model = ref == null ? null : ref.get();
                if (model == null) {
                    HydroField field = fieldOf(terrain.compileSampler(context));
                    LandformDensity.World world = LandformDensity.worldOf(landforms.compileSampler(context));
                    long layoutSeed = context.createRandom(ID).nextLong();
                    long worldSeed = context instanceof CompileSeedAccessor seeded ? seeded.freshgenerator$worldSeed() : layoutSeed;
                    model = field == null ? null : new Model(new CaveHalls(layoutSeed), field,
                            upper.compileSampler(context), main.compileSampler(context), world,
                            temperature.compileSampler(context), moisture.compileSampler(context), erosion.compileSampler(context),
                            upperTube.compileSampler(context), mainTube.compileSampler(context), deep.compileSampler(context),
                            lower.compileSampler(context), deepTube.compileSampler(context), lowerTube.compileSampler(context),
                            UnderLayers.of(worldSeed, world), !deepTube.equals(SOLID),
                            context instanceof CompileSeedAccessor seeded ? seeded.freshgenerator$state() : null);
                    byInputs.put(key, model == null ? NONE_SENTINEL : new WeakReference<>(model));
                }
            }
        }
        return new Sampler(model);
    }
    private static HydroField fieldOf(DensitySampler sampler) {
        for (int guard = 0; guard < 16 && sampler != null; guard++) {
            switch (sampler) {
                case HydrologyDensity.Sampler s -> { return s.field(); }
                case dev.freshgenerator.climate.FreshDensityRewriter.UnwrappableSampler u -> sampler = u.input();
                case CachingDensitySampler cache -> sampler = cache.input();
                case SliceFunction.YSampler horizontal -> sampler = horizontal.input();
                default -> { return null; }
            }
        }
        return null;
    }
    record Sampler(Model model) implements DensitySampler {
        @Override public float sampleValue(SamplerContext ctx, int x, int y, int z) { return model == null ? 2f : model.value(x, y, z); }
        @Override public void sampleVolume(SamplerContext ctx, DensityBuffer out, DensityVolume v) { DensitySampler.sampleVolumeNaive(ctx, out, v, this); }
    }

    /** Releases any cached worker slots and clears weak compile-context bindings on server stop. */
    public static void clearOnStop() {
        synchronized (MODELS) {
            for (Map<List<DensityFunction>, WeakReference<Model>> byInputs : MODELS.values()) {
                if (byInputs == null) continue;
                for (WeakReference<Model> ref : byInputs.values()) {
                    if (ref == null || ref == NONE_SENTINEL) continue;
                    Model m = ref.get();
                    if (m != null) m.releaseWorkers();
                }
            }
            MODELS.clear();
        }
    }

    public static void clearLast() { clearOnStop(); }

    /** The hall model of a world of the current mod, owned directly by {@code RandomState} via {@link StateHolder}. */
    public static Model model(RandomState state, NoiseGeneratorSettings settings) {
        if (state == null) return null;
        if ((Object) state instanceof StateHolder h && h.freshgenerator$hasHallModel()) {
            return h.freshgenerator$hallModel();
        }
        Model found = null;
        for (var debug : settings.debugFunctions().functions()) {
            if (!debug.label().equals(LABEL)) continue;
            DensitySampler sampler = state.getSampler(debug.function());
            for (int guard = 0; guard < 16 && found == null; guard++) {
                switch (sampler) {
                    case Sampler s -> { found = s.model(); guard = 16; }
                    case dev.freshgenerator.climate.FreshDensityRewriter.UnwrappableSampler u -> sampler = u.input();
                    case CachingDensitySampler cache -> sampler = cache.input();
                    case SliceFunction.YSampler horizontal -> sampler = horizontal.input();
                    default -> guard = 16;
                }
            }
            if (found != null) break;
        }
        if ((Object) state instanceof StateHolder h) {
            synchronized (state) {
                if (h.freshgenerator$hasHallModel()) {
                    return h.freshgenerator$hallModel();
                }
                h.freshgenerator$setHallModel(found);
            }
        }
        return found;
    }

    /** The hall model already bound to a world state (null when none was looked up yet or there is none). */
    public static Model boundModel(RandomState state) {
        if ((Object) state instanceof StateHolder h && h.freshgenerator$hasHallModel()) {
            return h.freshgenerator$hallModel();
        }
        return null;
    }

    @Override public DensityFunction rewriteChildren(DfRewriteRule rule) {
        DensityFunction frozen = VanillaDensityCompiler.freezeForExternal(this, rule);
        if (frozen != null) return frozen;
        return new CaveHallDensity(rule.rewrite(terrain), rule.rewrite(upper), rule.rewrite(main), rule.rewrite(landforms),
                rule.rewrite(temperature), rule.rewrite(moisture), rule.rewrite(erosion), rule.rewrite(upperTube), rule.rewrite(mainTube),
                rule.rewrite(deep), rule.rewrite(lower), rule.rewrite(deepTube), rule.rewrite(lowerTube));
    }
    @Override public Interval range() { return Interval.encapsulating(-1, 2); }
    @Override public int domainAxes() { return ALL_AXES; }
    @Override public MapCodec<CaveHallDensity> codec() { return CODEC; }

    /** The halls of one world. */
    public static final class Model implements CaveHalls.Land {
        final CaveHalls halls;
        final HydroField field;
        final BaseTerrain ground;
        final DensitySampler temperature, moisture, erosion;
        private final DensitySampler[] levels, galleries;
        private final UnderLayers layers;
        private final WeakReference<RandomState> state;
        private final boolean deepAvailable;
        final LandformDensity.World landforms;
        /** The parts of the density of the halls round the last column a thread sampled (the noise fill samples a column
         * of cell corners in a row): the halls that reach it and their columns. */
        private static final class Columns {
            int x = Integer.MIN_VALUE, z = Integer.MIN_VALUE, n;
            double minY, maxY;
            final CaveHalls.Hall[] halls = new CaveHalls.Hall[9];
            final double[][] values = new double[9][4];
        }
        /** Instance-owned lock-free per-thread worker slot (replaces 4 instance ThreadLocals so closed worlds
         * are never retained in long-lived worker ThreadLocalMaps across singleplayer reloads). */
        private static final class WorkerSlot {
            final long tid;
            final WeakReference<Thread> thread;
            final SamplerContext context = SamplerContext.builder().enableCaches().build();
            final HydroField.Column column = new HydroField.Column();
            final Columns columns = new Columns();
            NoiseBiomeResolver frostSurface;
            WorkerSlot(long tid, Thread t) { this.tid = tid; this.thread = new WeakReference<>(t); }
        }
        private static final int WORKER_SLOTS = 64, WORKER_MASK = WORKER_SLOTS - 1;
        private final java.util.concurrent.atomic.AtomicReferenceArray<WorkerSlot> workers =
                new java.util.concurrent.atomic.AtomicReferenceArray<>(WORKER_SLOTS);

        private WorkerSlot worker() {
            Thread cur = Thread.currentThread();
            long tid = cur.threadId();
            int idx = (int) tid & WORKER_MASK;
            WorkerSlot s = workers.getAcquire(idx);
            if (s != null && s.tid == tid) return s;
            return slowWorker(cur, tid, idx, s);
        }

        private WorkerSlot slowWorker(Thread cur, long tid, int idx, WorkerSlot s) {
            if (reclaimable(s)) {
                WorkerSlot next = new WorkerSlot(tid, cur);
                if (workers.compareAndSet(idx, s, next)) return next;
                WorkerSlot now = workers.getAcquire(idx);
                if (now != null && now.tid == tid) return now;
            }
            int idx2 = ((int) (tid >>> 6) * 17 + 1) & WORKER_MASK;
            if (idx2 == idx) idx2 = (idx + 17) & WORKER_MASK;
            WorkerSlot s2 = workers.getAcquire(idx2);
            if (s2 != null && s2.tid == tid) return s2;
            if (reclaimable(s2)) {
                WorkerSlot next = new WorkerSlot(tid, cur);
                if (workers.compareAndSet(idx2, s2, next)) return next;
                WorkerSlot now = workers.getAcquire(idx2);
                if (now != null && now.tid == tid) return now;
            }
            return new WorkerSlot(tid, cur);
        }

        private static boolean reclaimable(WorkerSlot s) {
            if (s == null) return true;
            Thread t = s.thread.get();
            return t == null || !t.isAlive();
        }

        void releaseWorkers() {
            for (int i = 0; i < WORKER_SLOTS; i++) {
                workers.setRelease(i, null);
            }
        }
        /** Halls by cell, direct-mapped on the low CELL_BITS of both cell indices (as CaveRoomDensity.Model): a pure memo,
         * a replaced entry is the same hall computed again. */
        private static final int CELL_BITS = 6, CELL_MASK = (1 << CELL_BITS) - 1;
        private record Cell(int i, int j, CaveHalls.Hall hall) { }
        private final java.util.concurrent.atomic.AtomicReferenceArray<Cell> cells = new java.util.concurrent.atomic.AtomicReferenceArray<>(1 << (2 * CELL_BITS));

        Model(CaveHalls halls, HydroField field, DensitySampler upper, DensitySampler main, LandformDensity.World landforms,
              DensitySampler temperature, DensitySampler moisture, DensitySampler erosion, DensitySampler upperTube, DensitySampler mainTube,
              DensitySampler deep, DensitySampler lower, DensitySampler deepTube, DensitySampler lowerTube,
              UnderLayers layers, boolean deepAvailable, RandomState state) {
            this.state = new WeakReference<>(state);
            this.halls = halls; this.field = field; this.ground = field.model().terrain();
            this.landforms = landforms; this.temperature = temperature; this.moisture = moisture; this.erosion = erosion;
            levels = new DensitySampler[]{upper, main, deep, lower};
            galleries = new DensitySampler[]{upperTube, mainTube, deepTube, lowerTube};
            this.layers = layers; this.deepAvailable = deepAvailable;
        }
        public CaveHalls.Hall hall(int i, int j) {
            int slot = (i & CELL_MASK) | (j & CELL_MASK) << CELL_BITS;
            Cell c = cells.getAcquire(slot);
            if (c != null && c.i == i && c.j == j) return c.hall;
            CaveHalls.Hall h = halls.hall(i, j, this);
            if (frostGenerator() != null) cells.setRelease(slot, new Cell(i, j, h));
            return h;
        }
        /** The hall whose box, widened by margin blocks, holds column (x, z) - the nearest by its centre - or null. */
        public CaveHalls.Hall near(int x, int z, double margin) {
            int i = Math.floorDiv(x, CaveHalls.CELL), j = Math.floorDiv(z, CaveHalls.CELL);
            CaveHalls.Hall best = null; double bestD = Double.MAX_VALUE;
            for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                CaveHalls.Hall h = hall(i + di, j + dj);
                if (h == null || x < h.minX() - margin || x > h.maxX() + margin || z < h.minZ() - margin || z > h.maxZ() + margin) continue;
                double d = Math.hypot(x - h.x, z - h.z);
                if (d < bestD) { best = h; bestD = d; }
            }
            return best;
        }
        /** Every hall whose box, widened by margin blocks, holds column (x, z) (at most a few: a cell holds one). */
        public java.util.List<CaveHalls.Hall> all(int x, int z, double margin) {
            int i = Math.floorDiv(x, CaveHalls.CELL), j = Math.floorDiv(z, CaveHalls.CELL);
            java.util.List<CaveHalls.Hall> out = new java.util.ArrayList<>(2);
            for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                CaveHalls.Hall h = hall(i + di, j + dj);
                if (h != null && x >= h.minX() - margin && x <= h.maxX() + margin && z >= h.minZ() - margin && z <= h.maxZ() + margin) out.add(h);
            }
            return out;
        }
        /** Whether the skylight of a hall opened (dry land round its mouth, the drainage model): only for the consumers that
         * run where the model is built (the aquifer of the noise fill, the dressing of the floor). */
        public boolean skyOpen(CaveHalls.Hall h) { return h.skyOpen(this); }
        /** The hall whose opened skylight may reach column (x, z) (within the widest funnel of its shaft), or null. */
        public CaveHalls.Hall skyNear(int x, int z) {
            int i = Math.floorDiv(x, CaveHalls.CELL), j = Math.floorDiv(z, CaveHalls.CELL);
            for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                CaveHalls.Hall h = hall(i + di, j + dj);
                if (h != null && h.hasSky() && h.fromSky(x + 0.5, z + 0.5) < h.skyHorizontalReach() && h.skyOpen(this)) return h;
            }
            return null;
        }
        /** Whether a skylight candidate (opened or not: no drainage model is read) lies within reach blocks of column (x, z):
         * the structures keep off all of them. */
        public boolean skyCandidateNear(int x, int z, double margin) {
            int i = Math.floorDiv(x, CaveHalls.CELL), j = Math.floorDiv(z, CaveHalls.CELL);
            for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                CaveHalls.Hall h = hall(i + di, j + dj);
                if (h != null && h.hasSky() && h.fromSky(x + 0.5, z + 0.5) < h.skyHorizontalReach() + margin) return true;
            }
            return false;
        }
        /** Whether a hall reaches into a block box by its domes (its outline with a margin of a tenth, from the bottom of its
         * floor to its top), sampled every six blocks over the box: the body of a deep structure round its start (the boxes
         * of the halls round a start lost a third of the ancient cities of a region that no hall reached, audit 01.12). */
        public boolean intersects(double x0, double y0, double z0, double x1, double y1, double z1) {
            int i0 = Math.floorDiv((int) Math.floor(x0 - CaveHalls.STRUCTURE_REACH), CaveHalls.CELL), i1 = Math.floorDiv((int) Math.ceil(x1 + CaveHalls.STRUCTURE_REACH), CaveHalls.CELL);
            int j0 = Math.floorDiv((int) Math.floor(z0 - CaveHalls.STRUCTURE_REACH), CaveHalls.CELL), j1 = Math.floorDiv((int) Math.ceil(z1 + CaveHalls.STRUCTURE_REACH), CaveHalls.CELL);
            for (int j = j0; j <= j1; j++) for (int i = i0; i <= i1; i++) {
                CaveHalls.Hall h = hall(i, j);
                if (h == null) continue;
                if (h.passagesIntersect(x0, y0, z0, x1, y1, z1) || h.icePassagesIntersect(x0, y0, z0, x1, y1, z1)) return true;
                if (h.maxX() < x0 || h.minX() > x1 || h.maxZ() < z0 || h.minZ() > z1 || h.top < y0 || h.bottom() > y1) continue;
                for (double px = Math.max(x0, h.minX()); px <= Math.min(x1, h.maxX()) + 1e-9; px += 6)
                    for (double pz = Math.max(z0, h.minZ()); pz <= Math.min(z1, h.maxZ()) + 1e-9; pz += 6)
                        if (h.outline(px, pz) < 1.1) return true;
            }
            return false;
        }
        /** The density of the halls whose box with its passages can reach the point (the nearest cells: a hall reaches at
         * most REACH blocks from its centre, under half a cell). The parts that do not change with the height are kept for
         * the column. A hall counts where its lobes or a passage can reach (Hall.reaches): a fixed margin of 70 blocks round
         * the lobes cut off the end of the way to a gallery found on the last rings of the search (up to LINK_REACH past the
         * outline) - a hall without its way in (code review 01.12). The values are the same where the margin held. */
        float value(int x, int y, int z) {
            Columns c = worker().columns;
            if (c.x != x || c.z != z) {
                c.x = frostGenerator() == null ? Integer.MIN_VALUE : x; c.z = z; c.n = 0;
                double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
                int i = Math.floorDiv(x, CaveHalls.CELL), j = Math.floorDiv(z, CaveHalls.CELL);
                for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                    CaveHalls.Hall h = hall(i + di, j + dj);
                    if (h == null || !h.reaches(x, z)) continue;
                    h.column(x, z, c.values[c.n]);
                    c.halls[c.n++] = h;
                    lo = Math.min(lo, h.outerMinY());
                    hi = Math.max(hi, h.outerMaxY());
                }
                c.minY = lo; c.maxY = hi;
            }
            if (c.n == 0 || y < c.minY || y > c.maxY) return 2f;
            double best = 2;
            for (int k = 0; k < c.n; k++) best = Math.min(best, c.halls[k].density(x, y, z, best, c.values[k]));
            return (float) Math.max(-1, best);
        }

        // ---- the land over a hall -------------------------------------------------------------------------------------
        @Override public double ground(int x, int z) { return ground.at(x, z); }
        @Override public boolean wet(int x, int z) {
            HydroField.Column c = worker().column;
            field.column(x, z, c);
            return c.wet();
        }
        /** The landscape setting of the land at column (x, z), classified as the drainage model classifies its nodes, but
         * from the inputs at the column itself (zone temperature, moisture, erosion, the ground before the rivers): a pure
         * function of the seed and the column, the same on every thread whatever part of the drainage model is built. The
         * cave layer reads its arctic here (CaveBiomes): from the model it was read only where a tile happened to be built,
         * and the biome the structure checks saw depended on the order of generation (code review 01.12). */
        public HydroClimate.Setting setting(int x, int z) {
            SamplerContext ctx = worker().context;
            return HydroClimate.setting(temperature.sampleValue(ctx, x, 0, z), moisture.sampleValue(ctx, x, 0, z),
                    erosion.sampleValue(ctx, x, 0, z), ground.at(x, z));
        }
        @Override public double favour(CaveHalls.Kind kind, int x, int z) {
            SamplerContext ctx = worker().context;
            double h = ground.at(x, z), t = temperature.sampleValue(ctx, x, 0, z), m = moisture.sampleValue(ctx, x, 0, z);
            HydroClimate.Setting s = HydroClimate.setting(t, m, erosion.sampleValue(ctx, x, 0, z), h);
            double f = favour(kind, s, HydroClimate.cooled(t, h), m, h, x, z);
            if (f <= 0) return 0;
            // Not under the sea or the coast (the caves there keep the native water), nor under volcanic ground.
            double sea = HydroModel.SEA_LEVEL + 1;
            if (h < sea || ground.at(x + 16, z) < sea || ground.at(x - 16, z) < sea || ground.at(x, z + 16) < sea || ground.at(x, z - 16) < sea) return 0;
            if (landforms != null && landforms.volcanicGround(x, z) > 0) return 0;
            return f;
        }
        private double favour(CaveHalls.Kind kind, HydroClimate.Setting s, double cold, double moist, double h, int x, int z) {
            return switch (kind) {
                // Life keeps to warmth and water: the rain forests and the wetlands, the wet temperate forests less.
                case GARDEN -> switch (s) {
                    case TROPICAL -> 1.0;
                    case WETLAND -> 0.8;
                    case TEMPERATE -> 0.6 * smooth(0.0, 0.45, moist);
                    default -> 0;
                };
                // Cheap regional screen; every ice hall and the centre of every lobe also require
                // the actual frost lens. A passage may reach a neighbouring unfrozen slope.
                case DEEP_ICE -> deepAvailable ? favour(CaveHalls.Kind.ICE, s, cold, moist, h, x, z) : 0;
                case ICE -> s == HydroClimate.Setting.ARCTIC || s == HydroClimate.Setting.ALPINE ? 1.0
                        : s == HydroClimate.Setting.BOREAL && (h >= 88 || h >= 66 && cold <= -0.15) ? 0.8 : 0;
                // The decorated halls keep to the karst, wet enough for dripping water, not frozen (the ice halls take it).
                case DRIP -> s.arid || landforms == null || s == HydroClimate.Setting.ARCTIC
                        || s == HydroClimate.Setting.ALPINE && cold < 0.15 || s == HydroClimate.Setting.BOREAL && cold < -0.3 && h >= 92 ? 0
                        : smooth(Landforms.KARST + 0.03, Landforms.KARST + 0.2, landforms.karst(x, z));
            };
        }
        @Override public double level(CaveHalls.Level level, int x, int z) {
            return levels[level.ordinal()].sampleValue(worker().context, x, 0, z);
        }
        @Override public double gallery(CaveHalls.Level level, int x, int y, int z) {
            return galleries[level.ordinal()].sampleValue(worker().context, x, y, z);
        }
        private NoiseBasedChunkGenerator frostGenerator() {
            return (Object)state.get() instanceof FrostSource s ? s.freshgenerator$frostGenerator() : null;
        }

        private record FrostColumn(int x, int z, UnderLayers.IceBand band) { }
        private final java.util.concurrent.atomic.AtomicReferenceArray<FrostColumn> frostColumns = new java.util.concurrent.atomic.AtomicReferenceArray<>(1024);

        /** Consult the same pre-incision surface and quart coordinates as the cave biome resolver.
         * The native surface resolver only reads climate and landforms, so no cave or river-tile lookup recurses here. */
        public UnderLayers.IceBand frostBand(int x, int z) {
            var worldState = state.get();
            if (!((Object)worldState instanceof FrostSource s) || s.freshgenerator$frostGenerator() == null) return UnderLayers.IceBand.NONE;
            x = (x & ~3) + 2; z = (z & ~3) + 2;
            int slot = ((x >> 2) * 73 + (z >> 2) * 151) & 1023;
            var known = frostColumns.getAcquire(slot);
            if (known != null && known.x == x && known.z == z) return known.band;
            double base = ground.at(x, z);
            if (base < 58) {
                frostColumns.setRelease(slot, new FrostColumn(x, z, UnderLayers.IceBand.NONE));
                return UnderLayers.IceBand.NONE;
            }
            WorkerSlot ws = worker();
            NoiseBiomeResolver surface = ws.frostSurface;
            if (surface == null) {
                var generator = s.freshgenerator$frostGenerator();
                surface = CaveBiomes.iceSurface(generator.getBiomeSource(), worldState, generator.generatorSettings().value(), field, landforms);
                ws.frostSurface = surface;
            }
            var biome = surface.getNoiseBiome(x >> 2, Math.min((int)Math.floor(base) + 2, 312) >> 2, z >> 2);
            var band = layers.iceBand(x, z, base, biome, this, landforms);
            frostColumns.setRelease(slot, new FrostColumn(x, z, band));
            return band;
        }

        @Override public double iceSplit(int x, int z) { return frostBand(x, z).split(); }

        @Override public double iceFloorLimit(int x, int z) {
            var band = frostBand(x, z);
            double geo = layers.geothermal(landforms, x, z), hot = layers.hotTop(x, z, geo);
            return band.present() ? Math.max(band.bottom() + 3, hot + 18) : Math.max(-52, hot + 18);
        }
        private static double smooth(double a, double b, double v) {
            double t = Math.clamp((v - a) / (b - a), 0, 1);
            return t * t * (3 - 2 * t);
        }
    }
}
