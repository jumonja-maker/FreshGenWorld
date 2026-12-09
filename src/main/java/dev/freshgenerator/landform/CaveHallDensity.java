package dev.freshgenerator.landform;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.freshgenerator.core.CaveHalls;
import dev.freshgenerator.core.Landforms;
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
                              DensityFunction upperTube, DensityFunction mainTube) implements DensityFunction {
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
            DensityFunction.CODEC.fieldOf("main_tube").forGetter(CaveHallDensity::mainTube)
    ).apply(i, CaveHallDensity::new));
    /** Debug label of the hall density in the noise settings (SpeleoCaveCompiler.HALL_LABEL). */
    public static final String LABEL = "FG cave halls";

    private static final Map<CompileContext, Map<List<DensityFunction>, Model>> MODELS = new WeakHashMap<>();

    @Override public DensitySampler compileSampler(CompileContext context) {
        List<DensityFunction> key = List.of(terrain, upper, main, landforms, temperature, moisture, erosion, upperTube, mainTube);
        Model model;
        synchronized (MODELS) {
            Map<List<DensityFunction>, Model> byInputs = MODELS.computeIfAbsent(context, c -> new HashMap<>());
            model = byInputs.get(key);
            if (model == null && !byInputs.containsKey(key)) {
                HydroField field = fieldOf(terrain.compileSampler(context));
                LandformDensity.World world = LandformDensity.worldOf(landforms.compileSampler(context));
                model = field == null ? null : new Model(new CaveHalls(context.createRandom(ID).nextLong()), field,
                        upper.compileSampler(context), main.compileSampler(context), world,
                        temperature.compileSampler(context), moisture.compileSampler(context), erosion.compileSampler(context),
                        upperTube.compileSampler(context), mainTube.compileSampler(context));
                byInputs.put(key, model);
            }
        }
        return new Sampler(model);
    }
    private static HydroField fieldOf(DensitySampler sampler) {
        for (int guard = 0; guard < 16 && sampler != null; guard++) {
            switch (sampler) {
                case HydrologyDensity.Sampler s -> { return s.field(); }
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

    private static final Map<RandomState, Model> BOUND = new WeakHashMap<>();
    /** The hall model of a world of the current mod, found through the debug label of its noise settings (null where there
     * is none). */
    public static Model model(RandomState state, NoiseGeneratorSettings settings) {
        synchronized (BOUND) { if (BOUND.containsKey(state)) return BOUND.get(state); }
        Model found = null;
        for (var debug : settings.debugFunctions().functions()) {
            if (!debug.label().equals(LABEL)) continue;
            DensitySampler sampler = state.getSampler(debug.function());
            for (int guard = 0; guard < 16 && found == null; guard++) {
                switch (sampler) {
                    case Sampler s -> { found = s.model(); guard = 16; }
                    case CachingDensitySampler cache -> sampler = cache.input();
                    case SliceFunction.YSampler horizontal -> sampler = horizontal.input();
                    default -> guard = 16;
                }
            }
            if (found != null) break;
        }
        synchronized (BOUND) { BOUND.put(state, found); }
        return found;
    }
    /** The hall model already bound to a world state (null when none was looked up yet or there is none). */
    public static Model boundModel(RandomState state) {
        synchronized (BOUND) { return BOUND.get(state); }
    }

    @Override public DensityFunction rewriteChildren(DfRewriteRule rule) {
        DensityFunction frozen = VanillaDensityCompiler.freezeForExternal(this, rule);
        if (frozen != null) return frozen;
        return new CaveHallDensity(rule.rewrite(terrain), rule.rewrite(upper), rule.rewrite(main), rule.rewrite(landforms),
                rule.rewrite(temperature), rule.rewrite(moisture), rule.rewrite(erosion), rule.rewrite(upperTube), rule.rewrite(mainTube));
    }
    @Override public Interval range() { return Interval.encapsulating(-1, 2); }
    @Override public int domainAxes() { return ALL_AXES; }
    @Override public MapCodec<CaveHallDensity> codec() { return CODEC; }

    /** The halls of one world. */
    public static final class Model implements CaveHalls.Land {
        final CaveHalls halls;
        final HydroField field;
        final BaseTerrain ground;
        final DensitySampler upper, main, temperature, moisture, erosion, upperTube, mainTube;
        final LandformDensity.World landforms;
        private final ThreadLocal<SamplerContext> context = ThreadLocal.withInitial(() -> SamplerContext.builder().enableCaches().build());
        private final ThreadLocal<HydroField.Column> column = ThreadLocal.withInitial(HydroField.Column::new);
        /** The parts of the density of the halls round the last column a thread sampled (the noise fill samples a column
         * of cell corners in a row): the halls that reach it and their columns. */
        private static final class Columns {
            int x = Integer.MIN_VALUE, z = Integer.MIN_VALUE, n;
            final CaveHalls.Hall[] halls = new CaveHalls.Hall[9];
            final double[][] values = new double[9][4];
        }
        private final ThreadLocal<Columns> columns = ThreadLocal.withInitial(Columns::new);
        /** Halls by cell, direct-mapped on the low CELL_BITS of both cell indices (as CaveRoomDensity.Model): a pure memo,
         * a replaced entry is the same hall computed again. */
        private static final int CELL_BITS = 6, CELL_MASK = (1 << CELL_BITS) - 1;
        private record Cell(int i, int j, CaveHalls.Hall hall) { }
        private final java.util.concurrent.atomic.AtomicReferenceArray<Cell> cells = new java.util.concurrent.atomic.AtomicReferenceArray<>(1 << (2 * CELL_BITS));

        Model(CaveHalls halls, HydroField field, DensitySampler upper, DensitySampler main, LandformDensity.World landforms,
              DensitySampler temperature, DensitySampler moisture, DensitySampler erosion, DensitySampler upperTube, DensitySampler mainTube) {
            this.halls = halls; this.field = field; this.ground = field.model().terrain(); this.upper = upper; this.main = main;
            this.landforms = landforms; this.temperature = temperature; this.moisture = moisture; this.erosion = erosion;
            this.upperTube = upperTube; this.mainTube = mainTube;
        }
        CaveHalls.Hall hall(int i, int j) {
            int slot = (i & CELL_MASK) | (j & CELL_MASK) << CELL_BITS;
            Cell c = cells.getAcquire(slot);
            if (c != null && c.i == i && c.j == j) return c.hall;
            CaveHalls.Hall h = halls.hall(i, j, this);
            cells.setRelease(slot, new Cell(i, j, h));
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
                if (h != null && h.hasSky() && h.fromSky(x + 0.5, z + 0.5) < CaveHalls.SKY_REACH && h.skyOpen(this)) return h;
            }
            return null;
        }
        /** Whether a skylight candidate (opened or not: no drainage model is read) lies within reach blocks of column (x, z):
         * the structures keep off all of them. */
        public boolean skyCandidateNear(int x, int z, double reach) {
            int i = Math.floorDiv(x, CaveHalls.CELL), j = Math.floorDiv(z, CaveHalls.CELL);
            for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                CaveHalls.Hall h = hall(i + di, j + dj);
                if (h != null && h.hasSky() && h.fromSky(x + 0.5, z + 0.5) < reach) return true;
            }
            return false;
        }
        /** Whether a hall reaches into a block box by its domes (its outline with a margin of a tenth, from the bottom of its
         * floor to its top), sampled every six blocks over the box: the body of a deep structure round its start (the boxes
         * of the halls round a start lost a third of the ancient cities of a region that no hall reached, audit 01.12). */
        public boolean intersects(double x0, double y0, double z0, double x1, double y1, double z1) {
            int i0 = Math.floorDiv((int) Math.floor(x0 - CaveHalls.REACH), CaveHalls.CELL), i1 = Math.floorDiv((int) Math.ceil(x1 + CaveHalls.REACH), CaveHalls.CELL);
            int j0 = Math.floorDiv((int) Math.floor(z0 - CaveHalls.REACH), CaveHalls.CELL), j1 = Math.floorDiv((int) Math.ceil(z1 + CaveHalls.REACH), CaveHalls.CELL);
            for (int j = j0; j <= j1; j++) for (int i = i0; i <= i1; i++) {
                CaveHalls.Hall h = hall(i, j);
                if (h == null || h.maxX() < x0 || h.minX() > x1 || h.maxZ() < z0 || h.minZ() > z1 || h.top < y0 || h.bottom() > y1) continue;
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
            Columns c = columns.get();
            if (c.x != x || c.z != z) {
                c.x = x; c.z = z; c.n = 0;
                int i = Math.floorDiv(x, CaveHalls.CELL), j = Math.floorDiv(z, CaveHalls.CELL);
                for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) {
                    CaveHalls.Hall h = hall(i + di, j + dj);
                    if (h == null || !h.reaches(x, z)) continue;
                    h.column(x, z, c.values[c.n]);
                    c.halls[c.n++] = h;
                }
            }
            double best = 2;
            for (int k = 0; k < c.n; k++) best = Math.min(best, c.halls[k].density(x, y, z, best, c.values[k]));
            return (float) Math.max(-1, best);
        }

        // ---- the land over a hall -------------------------------------------------------------------------------------
        @Override public double ground(int x, int z) { return ground.at(x, z); }
        @Override public boolean wet(int x, int z) {
            HydroField.Column c = column.get();
            field.column(x, z, c);
            return c.wet();
        }
        /** The landscape setting of the land at column (x, z), classified as the drainage model classifies its nodes, but
         * from the inputs at the column itself (zone temperature, moisture, erosion, the ground before the rivers): a pure
         * function of the seed and the column, the same on every thread whatever part of the drainage model is built. The
         * cave layer reads its arctic here (CaveBiomes): from the model it was read only where a tile happened to be built,
         * and the biome the structure checks saw depended on the order of generation (code review 01.12). */
        public HydroClimate.Setting setting(int x, int z) {
            SamplerContext ctx = context.get();
            return HydroClimate.setting(temperature.sampleValue(ctx, x, 0, z), moisture.sampleValue(ctx, x, 0, z),
                    erosion.sampleValue(ctx, x, 0, z), ground.at(x, z));
        }
        @Override public double favour(CaveHalls.Kind kind, int x, int z) {
            SamplerContext ctx = context.get();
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
                // The ice caves keep to the frozen lands and the frozen highlands (the cold air sinks into the halls): the
                // alpine setting holds warm high mountains too (stony peaks over a savanna), so the cold is read from the
                // temperature of the surface, cooled by its height - the peaks are frozen or jagged below 0.2 (the biome
                // table), 0.15 keeps the halls inside them.
                case ICE -> s == HydroClimate.Setting.ARCTIC ? 0.9
                        : s == HydroClimate.Setting.ALPINE && cold < 0.15 ? 0.75
                        : s == HydroClimate.Setting.BOREAL && cold < -0.3 && h >= 92 ? 0.5 : 0;
                // The decorated halls keep to the karst, wet enough for dripping water, not frozen (the ice halls take it).
                case DRIP -> s.arid || landforms == null || favour(CaveHalls.Kind.ICE, s, cold, moist, h, x, z) > 0 ? 0
                        : smooth(Landforms.KARST + 0.03, Landforms.KARST + 0.2, landforms.karst(x, z));
            };
        }
        @Override public double level(boolean mainLevel, int x, int z) { return (mainLevel ? main : upper).sampleValue(context.get(), x, 0, z); }
        @Override public double gallery(boolean mainLevel, int x, int y, int z) { return (mainLevel ? mainTube : upperTube).sampleValue(context.get(), x, y, z); }
        private static double smooth(double a, double b, double v) {
            double t = Math.clamp((v - a) / (b - a), 0, 1);
            return t * t * (3 - 2 * t);
        }
    }
}
