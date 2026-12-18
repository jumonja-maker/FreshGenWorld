package dev.freshgenerator.landform;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.freshgenerator.core.CoastForms;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Interval;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** The ground with the forms of {@link CoastForms} applied (user request 04.12): fjords cut in, karst towers, skerries,
 * coral reefs and atolls raised. Inputs: the ground after the landforms, the signed distance to the shore contour in blocks
 * (the range model's {@code shore}), the zone temperature and the regional moisture; the karst field comes from the
 * landform model behind the ground. One model per compile context (world). A column far from every site returns the input
 * unchanged. */
public record CoastFormDensity(DensityFunction height, DensityFunction shore, DensityFunction zone, DensityFunction moisture) implements DensityFunction {
    public static final Identifier ID = Identifier.parse("freshgenerator:coast_forms");
    public static final MapCodec<CoastFormDensity> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
            DensityFunction.CODEC.fieldOf("height").forGetter(CoastFormDensity::height),
            DensityFunction.CODEC.fieldOf("shore").forGetter(CoastFormDensity::shore),
            DensityFunction.CODEC.fieldOf("zone").forGetter(CoastFormDensity::zone),
            DensityFunction.CODEC.fieldOf("moisture").forGetter(CoastFormDensity::moisture)
    ).apply(i, CoastFormDensity::new));

    private static final Map<CompileContext, Map<List<DensityFunction>, CoastForms>> MODELS = new WeakHashMap<>();

    @Override public DensitySampler compileSampler(CompileContext context) {
        List<DensityFunction> key = List.of(height, shore, zone, moisture);
        DensitySampler h = height.compileSampler(context);
        LandformDensity.World world = LandformDensity.worldOf(h);
        CoastForms model;
        synchronized (MODELS) {
            Map<List<DensityFunction>, CoastForms> byInputs = MODELS.computeIfAbsent(context, c -> new HashMap<>());
            model = byInputs.get(key);
            if (model == null) {
                var s = dev.freshgenerator.hydrology.Flat2DSamplerCompiler.compileEmptyContext(shore.compileSampler(context));
                var t = dev.freshgenerator.hydrology.Flat2DSamplerCompiler.compileEmptyContext(zone.compileSampler(context));
                var m = dev.freshgenerator.hydrology.Flat2DSamplerCompiler.compileEmptyContext(moisture.compileSampler(context));
                var hf = dev.freshgenerator.hydrology.Flat2DSamplerCompiler.compileEmptyContext(h);
                var sea = new CoastForms.OpenSea(hf::sample);
                model = new CoastForms(context.createRandom(ID).nextLong(), new CoastForms.Inputs() {
                    @Override public double shore(int x, int z) { return s.sample(x, z); }
                    @Override public double zone(int x, int z) { return t.sample(x, z); }
                    @Override public double ground(int x, int z) { return hf.sample(x, z); }
                    @Override public boolean openSea(int x, int z) { return sea.open(x, z); }
                    @Override public double moisture(int x, int z) { return m.sample(x, z); }
                    @Override public double karst(int x, int z) { return world == null ? -1 : world.model.karst(x, z); }
                });
                byInputs.put(key, model);
            }
        }
        // The island biomes read the islands of the forms through the landform model (oceanIsland).
        if (world != null) world.coastForms(model);
        return new Sampler(h, model);
    }
    /** The sampler; its input is the landform ground (LandformDensity.worldOf looks through it for the landform model). */
    public static final class Sampler implements DensitySampler {
        private final DensitySampler input;
        final CoastForms model;
        Sampler(DensitySampler input, CoastForms model) { this.input = input; this.model = model; }
        public DensitySampler input() { return input; }
        public CoastForms model() { return model; }
        @Override public float sampleValue(SamplerContext context, int x, int y, int z) {
            float v = input.sampleValue(context, x, y, z);
            return (float) model.apply(x, z, v);
        }
        @Override public void sampleVolume(SamplerContext context, DensityBuffer output, DensityVolume volume) {
            for (int a = 0; a < volume.sizeX(); a++) for (int b = 0; b < volume.sizeZ(); b++) {
                float v = sampleValue(context, volume.blockX(a), volume.blockY(0), volume.blockZ(b));
                for (int y = 0; y < volume.sizeY(); y++) output.set(volume.indexUnchecked(a, y, b), v);
            }
        }
    }

    /** The coast forms behind a compiled sampler (through the cache and slice wrappers), or null. */
    public static CoastForms formsOf(DensitySampler sampler) {
        for (int guard = 0; guard < 16 && sampler != null; guard++) {
            switch (sampler) {
                case Sampler s -> { return s.model; }
                case dev.freshgenerator.climate.FreshDensityRewriter.UnwrappableSampler u -> sampler = u.input();
                case CachingDensitySampler cache -> sampler = cache.input();
                case net.minecraft.world.level.levelgen.densityfunction.op.SliceFunction.YSampler y -> sampler = y.input();
                default -> { return null; }
            }
        }
        return null;
    }
    /** The coast forms of a world (its landform ground, debug label LandformDensity.LABEL), or null. */
    public static CoastForms forms(RandomState state, NoiseGeneratorSettings settings) {
        LandformDensity.World w = LandformDensity.world(state, settings);
        return w == null ? null : w.coastForms();
    }

    @Override public DensityFunction rewriteChildren(DfRewriteRule rule) {
        DensityFunction frozen = dev.freshgenerator.hydrology.VanillaDensityCompiler.freezeForExternal(this, rule);
        if (frozen != null) return frozen;
        return new CoastFormDensity(rule.rewrite(height), rule.rewrite(shore), rule.rewrite(zone), rule.rewrite(moisture));
    }
    @Override public Interval range() {
        Interval r = height.range();
        return Interval.encapsulating((float) Math.min(r.min(), CoastForms.MAX_CUT), (float) (r.max() + CoastForms.MAX_RISE));
    }
    @Override public int domainAxes() { return AXIS_X | AXIS_Z; }
    @Override public MapCodec<CoastFormDensity> codec() { return CODEC; }
}
