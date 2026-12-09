package dev.freshgenerator.hydrology;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.hydro.HydroInputs;
import dev.freshgenerator.core.hydro.HydroModel;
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

/** Terrain height of the current world with the drainage network carved in (docs/hydrology-1.0.md). The input
 * ground is interpolated on the native 4-block grid by the model itself, so the model predicts the generated
 * ground exactly. One model per world seed is shared by every compiled sampler. */
public record HydrologyDensity(DensityFunction base, DensityFunction continents, DensityFunction temperature,
                               DensityFunction moisture, DensityFunction erosion, int seaLevel, String output) implements DensityFunction {
    /** Outputs: the carved terrain height, or the dry-banks mask (0 next to rivers and lakes, 1 away from them; also 0 on
     * the edifices of volcanoes). The mask gates the karst entrances (pack HydrologyCompiler: entrance_allow and
     * pothole_allow): no cave mouth opens by the water, and none in volcanic rock (Landforms.volcanicGround). */
    public static final String TERRAIN = "terrain", DRY_BANKS = "dry_banks";
    public static final Identifier ID = Identifier.parse("freshgenerator:hydrology");
    public static final String LABEL = "FreshGenerator hydrology";
    /** Margin beyond the walls of a rift within which no dry ground is carved below the sea level (HydroField). */
    static final double RIFT_SHORE = 40;
    public static final MapCodec<HydrologyDensity> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
            DensityFunction.CODEC.fieldOf("base").forGetter(HydrologyDensity::base),
            DensityFunction.CODEC.fieldOf("continents").forGetter(HydrologyDensity::continents),
            DensityFunction.CODEC.fieldOf("temperature").forGetter(HydrologyDensity::temperature),
            DensityFunction.CODEC.fieldOf("moisture").forGetter(HydrologyDensity::moisture),
            DensityFunction.CODEC.fieldOf("erosion").forGetter(HydrologyDensity::erosion),
            // The model is calibrated for the native sea (fluid level 63, top water block 62): any other value is
            // rejected when the data loads, instead of being accepted and ignored.
            Codec.INT.validate(v -> v == (int) HydroModel.SEA_LEVEL ? DataResult.success(v)
                    : DataResult.error(() -> "freshgenerator:hydrology supports sea_level " + (int) HydroModel.SEA_LEVEL + " only, got " + v))
                    .fieldOf("sea_level").forGetter(HydrologyDensity::seaLevel),
            // An unknown output is a load error: any other string used to select the terrain height silently (code
            // audit 24.11 HY-04: "dry_bank" fed heights -186..70 into the dry-banks rule).
            Codec.STRING.validate(v -> TERRAIN.equals(v) || DRY_BANKS.equals(v) ? DataResult.success(v)
                    : DataResult.error(() -> "freshgenerator:hydrology output must be terrain or dry_banks, got " + v))
                    .optionalFieldOf("output", TERRAIN).forGetter(HydrologyDensity::output)
    ).apply(i, HydrologyDensity::new));

    /** One model per compile context and input graph. The game creates one compile context per RandomState (one
     * per world and data load), so a new world, another seed or reloaded data never reuses a model built from other
     * inputs; the terrain and dry-banks outputs of one world have the same inputs and share it. */
    private static final Map<CompileContext, Map<List<DensityFunction>, HydroField>> FIELDS = new WeakHashMap<>();

    @Override public DensitySampler compileSampler(CompileContext context) {
        List<DensityFunction> key = List.of(base, continents, temperature, moisture, erosion);
        HydroField field;
        synchronized (FIELDS) {
            Map<List<DensityFunction>, HydroField> byInputs = FIELDS.computeIfAbsent(context, c -> new HashMap<>());
            field = byInputs.get(key);
            if (field == null) {
                long seed = context.createRandom(ID).nextLong();
                DensitySampler ground = base.compileSampler(context);
                // The landform model behind the ground (rifts and active lava craters are sinks of the network).
                Inputs inputs = new Inputs(ground, continents.compileSampler(context), temperature.compileSampler(context),
                        moisture.compileSampler(context), erosion.compileSampler(context), dev.freshgenerator.landform.LandformDensity.worldOf(ground));
                field = new HydroField(new HydroModel(inputs, seed));
                byInputs.put(key, field);
                if (byInputs.size() > 1) LOG.warn("FreshGenerator hydrology: {} drainage models in one world (different inputs)", byInputs.size());
            }
        }
        boolean dry = DRY_BANKS.equals(output);
        // The entrance mask reads the landform model of the same ground (the world shared by its compile context).
        return new Sampler(field, dry, dry ? dev.freshgenerator.landform.LandformDensity.worldOf(base.compileSampler(context)) : null);
    }
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("FreshGenerator");
    /** Whether a rewrite rule belongs to an external per-context cache wrapper (Distant Horizons'
     * RoughSurfaceDensitySampler$DhCacheGraph) whose compiled samplers require a caller-private SamplerContext field
     * and throw NullPointerException when called from our long-range models' own SamplerContext or worker threads.
     * Returning {@code this} from {@code rewriteChildren} keeps the already-bound native inputs intact so the caller
     * shares the world's single clean model (and still caches our output node externally). */
    public static boolean keepOwnInputs(DfRewriteRule rule) {
        return VanillaDensityCompiler.isExternalCacheRule(rule);
    }
    @Override public DensityFunction rewriteChildren(DfRewriteRule rule) {
        DensityFunction frozen = VanillaDensityCompiler.freezeForExternal(this, rule);
        if (frozen != null) return frozen;
        return new HydrologyDensity(rule.rewrite(base), rule.rewrite(continents), rule.rewrite(temperature), rule.rewrite(moisture), rule.rewrite(erosion), seaLevel, output);
    }
    @Override public Interval range() {
        if (DRY_BANKS.equals(output)) return Interval.of(0, 1);
        Interval b = base.range(); return Interval.of(b.min() - 256, b.max());
    }
    @Override public int domainAxes() { return AXIS_X | AXIS_Z; }
    @Override public MapCodec<HydrologyDensity> codec() { return CODEC; }

    /** Seed-bound native samplers as model inputs; one caching context per thread and per world. A static context
     * was shared by every world of the JVM, while 26.3 numbers cache slots anew for each RandomState and does not
     * check which node filled a slot: the second world could read the first one's height (audit 24.11 T-4). */
    private static final class Inputs implements HydroInputs {
        private final DensitySampler height, continents, temperature, moisture, erosion;
        private final dev.freshgenerator.landform.LandformDensity.World landforms;
        private final ThreadLocal<SamplerContext> context = ThreadLocal.withInitial(() -> SamplerContext.builder().enableCaches().build());
        Inputs(DensitySampler height, DensitySampler continents, DensitySampler temperature, DensitySampler moisture, DensitySampler erosion,
               dev.freshgenerator.landform.LandformDensity.World landforms) {
            this.height = height; this.continents = continents; this.temperature = temperature; this.moisture = moisture; this.erosion = erosion;
            this.landforms = landforms;
        }
        @Override public boolean sink(int x, int z) { return landforms != null && landforms.sink(x, z); }
        @Override public double sinkInside(int x, int z) { return landforms == null ? Double.POSITIVE_INFINITY : landforms.sinkInside(x, z); }
        @Override public boolean seaFree(int x, int z) { return landforms != null && landforms.seaFree(x, z); }
        @Override public boolean riftShore(int x, int z) { return landforms != null && landforms.nearRift(x, z, RIFT_SHORE); }
        @Override public int[] snap(int cx, int cz, int half) { return landforms == null ? null : landforms.snapToRift(cx, cz, half); }
        @Override public double infiltration(int x, int z) { return landforms == null ? 0 : landforms.infiltration(x, z); }
        @Override public boolean ponor(int x, int z) { return landforms != null && landforms.ponor(x, z) != null; }
        @Override public double ponorDepth(int x, int z) {
            var p = landforms == null ? null : landforms.ponor(x, z);
            return p == null ? 0 : p.drop(x + 0.5, z + 0.5);
        }
        @Override public double karst(int x, int z) { return landforms == null ? -1 : landforms.karst(x, z); }
        @Override public double formRise(int x, int z) {
            var f = landforms == null ? null : landforms.coastForms();
            return f == null ? 0 : f.towerRise(x, z);
        }
        public double height(int x, int z) { return height.sampleValue(context.get(), x, 0, z); }
        public double continents(int x, int z) { return continents.sampleValue(context.get(), x, 0, z); }
        public double temperature(int x, int z) { return temperature.sampleValue(context.get(), x, 0, z); }
        public double moisture(int x, int z) { return moisture.sampleValue(context.get(), x, 0, z); }
        public double erosion(int x, int z) { return erosion.sampleValue(context.get(), x, 0, z); }
    }

    /** The thread whose reads of the density of the world build no drainage model, or null: the search of a cave biome
     * on the server thread (CaveSpot) samples the density of the world, which reads the carved ground through this node -
     * every probe in unexplored land built tiles of the model there, at any distance (code review 01.12). On that thread a
     * column the model has not built (HydroBiomes.readable) reads the ground before the rivers, and its dry banks as away
     * from water (the place found is checked against the blocks of the world, CaveSpot.refine). One such thread at a time (the biome search runs on the server thread);
     * another thread never finds itself here and reads the model as before. */
    private static volatile Thread builtOnly;
    /** The column last asked on the builtOnly thread and whether it was readable (read and written by that thread only). */
    private static HydroField memoField;
    private static int memoX, memoZ;
    private static boolean memoReadable;

    /** Makes the reads of the calling thread build no drainage model (on) or ends that (off); returns whether it was on. */
    public static boolean readBuiltOnly(boolean on) {
        Thread self = Thread.currentThread();
        boolean was = builtOnly == self;
        if (on) { builtOnly = self; memoField = null; }
        else if (was) { builtOnly = null; memoField = null; }
        return was;
    }
    /** Whether the column may be read from the model on the builtOnly thread. */
    private static boolean readable(HydroField field, int x, int z) {
        if (field != memoField || x != memoX || z != memoZ) {
            memoField = field; memoX = x; memoZ = z;
            memoReadable = HydroBiomes.readable(field, x, z);
        }
        return memoReadable;
    }

    public static final class Sampler implements DensitySampler {
        private final HydroField field;
        private final boolean dry;
        /** The landform model for the entrance mask (dry output only; null without landforms). */
        private final dev.freshgenerator.landform.LandformDensity.World landforms;
        Sampler(HydroField field, boolean dry, dev.freshgenerator.landform.LandformDensity.World landforms) {
            this.field = field; this.dry = dry; this.landforms = landforms;
        }
        public HydroField field() { return field; }
        /** The value of the column read from the field's memo (one thread-local lookup, no copy of the column). */
        private float value(int x, int z) {
            if (builtOnly == Thread.currentThread() && !readable(field, x, z)) {
                if (!dry) return (float) field.model().terrain().at(x, z);
                // Away from water, as most land lies (the place found is checked against the blocks of the world): with the
                // mouths shut the search missed the places in the entrances of the karst (lush caves under high ground).
                return landforms == null ? 1f : (float) (1 - landforms.volcanicGround(x, z));
            }
            if (!dry) return (float) field.terrainAt(x, z);
            double v = field.dryBanksAt(x, z);
            if (v > 0 && landforms != null) v *= 1 - landforms.volcanicGround(x, z);
            return (float) v;
        }

        @Override public float sampleValue(SamplerContext context, int x, int y, int z) { return value(x, z); }
        @Override public void sampleVolume(SamplerContext context, DensityBuffer output, DensityVolume volume) {
            for (int a = 0; a < volume.sizeX(); a++) for (int b = 0; b < volume.sizeZ(); b++) {
                float t = value(volume.blockX(a), volume.blockZ(b));
                for (int y = 0; y < volume.sizeY(); y++) output.set(volume.indexUnchecked(a, y, b), t);
            }
        }
    }

    private static final Map<RandomState, HydroField> BOUND = new WeakHashMap<>();
    private static final HydroField NONE_FIELD = null;

    /** The field already bound to a RandomState by a chunk of its world (null if none yet or none at all). */
    public static HydroField boundField(RandomState state) {
        synchronized (BOUND) { return BOUND.get(state); }
    }

    /** The hydrology field of a world's RandomState (null for worlds without it). */
    public static HydroField field(RandomState state, NoiseGeneratorSettings settings) {
        synchronized (BOUND) {
            if (BOUND.containsKey(state)) return BOUND.get(state);
        }
        HydroField found = NONE_FIELD;
        for (var debug : settings.debugFunctions().functions()) {
            if (!debug.label().equals(LABEL)) continue;
            DensitySampler sampler = state.getSampler(debug.function());
            for (int guard = 0; guard < 16 && found == null; guard++) {
                switch (sampler) {
                    case Sampler s -> { if (!s.dry) found = s.field(); else guard = 16; }
                    case CachingDensitySampler cache -> sampler = cache.input();
                    case SliceFunction.YSampler horizontal -> sampler = horizontal.input();
                    default -> guard = 16;
                }
            }
        }
        // The current world without its drainage label (a data pack renamed it): rivers would stay carved but dry,
        // without biomes, ice or protection from structures - reported instead of passing silently (code audit 24.11 F-4).
        if (found == null && settings.debugFunctions().functions().stream().anyMatch(d -> d.label().startsWith("FG ")))
            dev.freshgenerator.core.Diagnostics.warnOnce("hydro-label", "FreshGenerator: the world settings lack the debug function '" + LABEL + "'; the drainage network is off");
        synchronized (BOUND) { BOUND.put(state, found); }
        return found;
    }
}
