package dev.freshgenerator.forest;

import dev.freshgenerator.core.ForestComposition;
import dev.freshgenerator.core.ForestEcotone;
import dev.freshgenerator.core.ForestHabitat;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/** Per-world memo of two pure functions of the position read by the forest adapter: the noise biome of a quart cell
 * and the ground height of a column. It only memoizes: a value is what the world's own source returns for that key,
 * the same whichever placer or chunk asks first, so generation order cannot change a tree (the adapter itself keeps
 * no global state). Every candidate's site reads biomes and heights 16-32 blocks around it; neighbouring candidates
 * and chunks asked for the same cells again - the forest was ~22% of the serial decoration queue (Chunk Atlas
 * profile, 23.11). One memo per RandomState (world and data load), bounded: cleared past LIMIT entries. */
public final class ForestWorldMemo {
    private static final Map<RandomState, java.lang.ref.WeakReference<ForestWorldMemo>> WORLDS = new WeakHashMap<>();
    private static volatile Object[] lastMemo;
    public static void clearLast() { synchronized(WORLDS){lastMemo=null; WORLDS.clear();} }
    /** Entries per table before it is cleared: the working set is the few chunks being decorated, a million per table
     * held 100+ MB (code audit 24.11 K-9). */
    static final int LIMIT = 1 << 18;
    private final ConcurrentHashMap<Long, Holder<Biome>> biomes = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Float> heights = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Float> forestCoverGrid = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Float> interiorityGrid = new ConcurrentHashMap<>();

    /** Immutable per-world forest catalog and metadata (registry lookups, density samplers, tree count profiles,
     * biome pools, and adapted tree variants): built once per RandomState instead of once per decorated chunk. */
    volatile boolean catalogReady, metadataReady;
    DensitySampler heightSampler, temperatureSampler, moistureSampler;
    final ConcurrentHashMap<Long,CrownCompetition.Guide> guides = new ConcurrentHashMap<>();
    final ConcurrentHashMap<Long,List<CrownCompetition.Anchor>> competition = new ConcurrentHashMap<>();
    private volatile Map<PlacedFeature,Integer> canopyOrder;
    Map<PlacedFeature,Integer> canopyOrder(net.minecraft.world.level.chunk.ChunkGenerator generator) {
        var existing=canopyOrder;if(existing!=null)return existing;
        synchronized(this) {
            if(canopyOrder!=null)return canopyOrder;
            var stages=net.minecraft.world.level.biome.FeatureSorter.buildFeaturesPerStep(
                    List.copyOf(generator.getBiomeSource().possibleBiomes()),
                    biome->generator.getBiomeGenerationSettings(biome).features(),true);
            int i=net.minecraft.world.level.levelgen.GenerationStep.Decoration.VEGETAL_DECORATION.ordinal();
            Map<PlacedFeature,Integer> m=new IdentityHashMap<>();
            if(i<stages.size()){
                var placed=stages.get(i).features();
                for(int index=0;index<placed.size();index++){
                    var feature=placed.get(index);
                    if(nativeCounts.containsKey(feature))m.put(feature,index);
                }
            }
            return canopyOrder=Collections.unmodifiableMap(m);
        }
    }


    Set<PlacedFeature> features;
    Map<PlacedFeature, String> understory;
    Map<String, PlacedFeature> variants;
    NativeTreeGrowth growth;
    Map<PlacedFeature, NativeForestCount> nativeCounts;
    Map<String, PlacedFeature> biomeFeatures;
    Map<String, ForestEcotone.Pool> biomePools;
    Map<PlacedFeature, List<String>> featureOwners;
    final ConcurrentHashMap<Holder<Biome>, String> biomeIds = new ConcurrentHashMap<>();

    String biomeId(Holder<Biome> b) {
        String id = biomeIds.get(b);
        if (id != null) return id;
        id = b.unwrapKey().map(k -> k.identifier().toString()).orElse("");
        biomeIds.putIfAbsent(b, id);
        return id;
    }

    synchronized void ensureCatalog(HolderLookup.Provider registry, RandomState state) {
        if (catalogReady) return;
        var densities = registry.lookupOrThrow(Registries.DENSITY_FUNCTION);
        heightSampler = state.getSampler(densities.get(dfKey("coherent/terrain")).orElseGet(() -> densities.getOrThrow(dfKey("coherent/height"))).value());
        temperatureSampler = state.getSampler(densities.get(dfKey("landscape/climate/forest_temperature")).orElseGet(() -> densities.getOrThrow(dfKey("temperature"))).value());
        moistureSampler = state.getSampler(densities.getOrThrow(dfKey("landscape/climate/forest_moisture")).value());
        var placed = registry.lookupOrThrow(Registries.PLACED_FEATURE);
        Set<PlacedFeature> f = Collections.newSetFromMap(new IdentityHashMap<>());
        for (String name : ForestEnvironment.FEATURES) f.add(placed.getOrThrow(ResourceKey.create(Registries.PLACED_FEATURE, Identifier.parse("minecraft:" + name))).value());
        Map<PlacedFeature, String> u = new IdentityHashMap<>();
        for (String name : ForestEnvironment.UNDERSTORY) u.put(placed.getOrThrow(ResourceKey.create(Registries.PLACED_FEATURE, Identifier.parse("minecraft:" + name))).value(), name);
        Map<String, PlacedFeature> v = new HashMap<>();
        for (String name : ForestComposition.VARIANTS) v.put(name, placed.getOrThrow(ResourceKey.create(Registries.PLACED_FEATURE, Identifier.parse("minecraft:" + name))).value());
        features = f; understory = u; variants = v;
        growth = new NativeTreeGrowth(registry);
        catalogReady = true;
    }

    synchronized void ensureMetadata(HolderLookup.Provider registry) {
        if (metadataReady) return;
        Map<PlacedFeature, NativeForestCount> counts = new IdentityHashMap<>();
        for (var feature : features) {
            var count = NativeForestCount.inspect(feature.placement());
            if (count != null) counts.put(feature, count);
        }
        Map<String, PlacedFeature> bf = new HashMap<>();
        Map<String, ForestEcotone.Pool> bp = new HashMap<>();
        Map<PlacedFeature, List<String>> fo = new IdentityHashMap<>();
        for (var biome : registry.lookupOrThrow(Registries.BIOME).listElements().toList()) {
            String id = biome.key().identifier().toString();
            if (ForestHabitat.forBiome(id) == null) continue;
            var candidates = new ArrayList<PlacedFeature>();
            for (var stage : biome.value().getGenerationSettings().features())
                for (var feature : stage) if (counts.containsKey(feature.value())) candidates.add(feature.value());
            if (candidates.size() != 1) continue;
            var feature = candidates.getFirst();
            bf.put(id, feature);
            bp.put(id, new ForestEcotone.Pool(id, counts.get(feature).mean()));
            fo.computeIfAbsent(feature, k -> new ArrayList<>()).add(id);
        }
        nativeCounts = counts; biomeFeatures = bf; biomePools = bp; featureOwners = fo;
        metadataReady = true;
    }

    private final ConcurrentHashMap<Feature, ConcurrentHashMap<Integer, Feature>> adaptedFeatures = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<PlacedFeature, ConcurrentHashMap<Integer, PlacedFeature>> adaptedPlaced = new ConcurrentHashMap<>();

    Feature adaptFeature(Feature feature, int sizeBand, int crownBand) {
        int band = (sizeBand << 16) | (crownBand & 0xFFFF);
        ConcurrentHashMap<Integer, Feature> byBand = adaptedFeatures.get(feature);
        if (byBand != null) {
            Feature hit = byBand.get(band);
            if (hit != null) return hit;
        }
        Feature made;
        synchronized (growth) { made = growth.adapt(feature, sizeBand, crownBand); }
        if (byBand == null) {
            ConcurrentHashMap<Integer, Feature> next = new ConcurrentHashMap<>();
            ConcurrentHashMap<Integer, Feature> priorMap = adaptedFeatures.putIfAbsent(feature, next);
            byBand = priorMap != null ? priorMap : next;
        }
        Feature prior = byBand.putIfAbsent(band, made);
        return prior != null ? prior : made;
    }
    PlacedFeature adaptPlaced(PlacedFeature feature, int sizeBand, int crownBand) {
        int band = (sizeBand << 16) | (crownBand & 0xFFFF);
        ConcurrentHashMap<Integer, PlacedFeature> byBand = adaptedPlaced.get(feature);
        if (byBand != null) {
            PlacedFeature hit = byBand.get(band);
            if (hit != null) return hit;
        }
        PlacedFeature made;
        synchronized (growth) { made = growth.adapt(feature, sizeBand, crownBand); }
        if (byBand == null) {
            ConcurrentHashMap<Integer, PlacedFeature> next = new ConcurrentHashMap<>();
            ConcurrentHashMap<Integer, PlacedFeature> priorMap = adaptedPlaced.putIfAbsent(feature, next);
            byBand = priorMap != null ? priorMap : next;
        }
        PlacedFeature prior = byBand.putIfAbsent(band, made);
        return prior != null ? prior : made;
    }
    private static ResourceKey<DensityFunction> dfKey(String name) {
        return ResourceKey.create(Registries.DENSITY_FUNCTION, Identifier.parse(ForestEnvironment.SETTINGS + "/" + name));
    }

    public static ForestWorldMemo of(RandomState state) {
        Object[] l = lastMemo;
        if (l != null && ((java.lang.ref.WeakReference<?>) l[0]).get() == state) {
            ForestWorldMemo m = (ForestWorldMemo)l[1];
            if (m != null) return m;
        }
        ForestWorldMemo m;
        synchronized (WORLDS) {
            var ref=WORLDS.get(state);m=ref==null?null:ref.get();
            if(m==null){m=new ForestWorldMemo();WORLDS.put(state,new java.lang.ref.WeakReference<>(m));}
            lastMemo=new Object[]{new java.lang.ref.WeakReference<>(state),m};
        }
        return m;
    }

    // The native caching resolver owns mutable sampling state. Disjoint workers never share one.
    private final Map<Thread,NoiseBiomeResolver> resolvers=new WeakHashMap<>();
    private final Map<Thread,NoiseBiomeResolver> macroResolvers=new WeakHashMap<>();
    synchronized NoiseBiomeResolver resolver(RandomState state,
            net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator generator,
            dev.freshgenerator.core.hydro.HydroField hydrology) {
        Thread worker=Thread.currentThread();
        NoiseBiomeResolver cached=resolvers.get(worker); if(cached!=null)return cached;
        var raw=generator.getBiomeSource().createCachingResolver(state);
        // The warm edge of the temperate forests as the chunks store it (landform.WarmForestBand): the forest model reads the
        // same broadleaf forest and open jungle edge, not the source's jungle against birch.
        net.minecraft.world.level.biome.NoiseBiomeResolver source=raw;
        if(generator.getBiomeSource() instanceof net.minecraft.world.level.biome.MultiNoiseBiomeSource multi){
            // Mod land biomes (LandBiomeRules, WarmForestBand, SnowLine): the forest model reads the actual stored
            // land biome (alpine_heath, dry_woodland, fen, monsoon_forest, cloud_forest, mire, tundra, cold_steppe...)
            // so ecotones blend across them and bogs/steppes/tundra are not overgrown with source forest density.
            // Only decoration obtains this resolver from ForestEnvironment. Unlike a
            // server-thread biome preview, its answer is cached for all later trees.
            // Resolve the land and shore even when the neighbour hasn't decorated
            // yet. Both steps use the terrain model, never a neighbouring chunk.
            var islands=dev.freshgenerator.landform.IslandBiomes.of(state,generator.generatorSettings().value(),multi);
            var ground=hydrology==null?null:hydrology.model().terrain();
            if(islands!=null&&ground!=null){
                var coast=dev.freshgenerator.hydrology.CoastBiomes.of(state,generator.generatorSettings().value(),multi,hydrology);
                var forms=dev.freshgenerator.landform.LandformDensity.boundWorld(state);
                source=(qx,qy,qz)->{
                    int bx=(qx<<2)+2,bz=(qz<<2)+2;
                    double base=ground.at(bx,bz);
                    var b=dev.freshgenerator.hydrology.HydroBiomes.landAbove(raw,qx,qy,qz,base,
                            forms!=null&&forms.seaFree(bx,bz),islands,coast);
                    if (dev.freshgenerator.core.LandBiomeRules.saltFlatHost(biomeId(b))
                            && dev.freshgenerator.hydrology.HydroBiomes.readable(hydrology,bx,bz))
                        return islands.saltFlat(b,qy,base,hydrology.playaAt(bx,bz));
                    return b;
                };
            }else{
                var band=dev.freshgenerator.landform.WarmForestBand.of(multi);
                var climate=state.createClimateSampler(net.minecraft.world.level.levelgen.densityfunction.SamplerContext.builder().enableCaches().build());
                source=(qx,qy,qz)->{var b=raw.getNoiseBiome(qx,qy,qz);
                    return dev.freshgenerator.landform.WarmForestBand.concerns(biomeId(b))
                        ?band.apply(multi,b,climate.sample(qx,qy,qz),(qx<<2)+2,(qz<<2)+2):b;};
            }
        }
        resolvers.put(worker,source);
        return source;
    }

    /** Noise biome of a quart cell from the world's source, memoized. */
    Holder<Biome> biome(int qx, int qy, int qz, NoiseBiomeResolver source) {
        long key = quartKey(qx, qy, qz);
        Holder<Biome> b = biomes.get(key);
        if (b != null) return b;
        b = source.getNoiseBiome(qx, qy, qz);
        if (biomes.size() > LIMIT) biomes.clear();
        biomes.put(key, b);
        return b;
    }
    /** Memoized ground height of a packed column (x << 32 | z), NaN when unknown. */
    float height(long packed) { Float h = heights.get(mix(packed)); return h == null ? Float.NaN : h; }
    void height(long packed, float value) {
        if (heights.size() > LIMIT) heights.clear();
        heights.put(mix(packed), value);
    }

    /** Distinct for every quart of the world (24-bit x and z: +-33 million blocks; 10-bit y), mixed for the map. */
    static long quartKey(int qx, int qy, int qz) {
        return mix(((long) (qx & 0xFFFFFF) << 34) | ((long) (qz & 0xFFFFFF) << 10) | (qy & 0x3FF));
    }
    /** Distant 64/128-block interiority rings reuse resolved chunk cells when present and skip 17-neighbour BFS on
     * ungenerated distant vertices; chunk-local biome() calls still use resolver() with full coherence. */
    private synchronized NoiseBiomeResolver macroResolver(RandomState state,
            net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator generator,
            dev.freshgenerator.core.hydro.HydroField hydrology) {
        Thread worker=Thread.currentThread();
        NoiseBiomeResolver cached=macroResolvers.get(worker); if(cached!=null)return cached;
        if(hydrology==null||!(generator.getBiomeSource() instanceof net.minecraft.world.level.biome.MultiNoiseBiomeSource multi)){
            var fallback=resolver(state,generator,hydrology);
            macroResolvers.put(worker,fallback);
            return fallback;
        }
        var islands=dev.freshgenerator.landform.IslandBiomes.forFallback(state,generator.generatorSettings().value(),multi);
        if(islands==null){
            var fallback=resolver(state,generator,hydrology);
            macroResolvers.put(worker,fallback);
            return fallback;
        }
        var raw=multi.createCachingResolver(state);
        var ground=hydrology.model().terrain();
        var coast=dev.freshgenerator.hydrology.CoastBiomes.of(state,generator.generatorSettings().value(),multi,hydrology,true);
        var forms=dev.freshgenerator.landform.LandformDensity.boundWorld(state);
        NoiseBiomeResolver source=(qx,ignored,qz)->{
            int bx=(qx<<2)+2,bz=(qz<<2)+2;
            double base=ground.at(bx,bz);
            int qy=((int)Math.floor(base))>>2;
            var b=islands.resolveMacro(raw.getNoiseBiome(qx,qy,qz),qx,qy,qz,base,
                    forms!=null&&forms.seaFree(bx,bz),coast);
            if(dev.freshgenerator.core.LandBiomeRules.saltFlatHost(biomeId(b))
                    && dev.freshgenerator.hydrology.HydroBiomes.readable(hydrology,bx,bz))
                return islands.saltFlat(b,qy,base,hydrology.playaAt(bx,bz));
            return b;
        };
        macroResolvers.put(worker,source);
        return source;
    }

    /** Generation uses the same resolved surface as the local stand. A preview used
     * during live growth must never start a coastline search or seed this grid.
     * Each vertex samples a terrain field, without loading or decorating any chunk. */
    private NoiseBiomeResolver surfaceResolver(RandomState state,
            net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator generator,
            dev.freshgenerator.core.hydro.HydroField hydrology, boolean worldgen) {
        if (!worldgen || hydrology == null) return macroResolver(state, generator, hydrology);
        var source = resolver(state, generator, hydrology);
        var terrain = hydrology.model().terrain();
        return (qx, ignored, qz) -> {
            double ground = terrain.at((qx << 2) + 2, (qz << 2) + 2);
            int qy = ((int) Math.floor(ground)) >> 2;
            return biome(qx, qy, qz, source);
        };
    }

    /** Vertex X is in 32-block cells. Its sign bits are redundant at both world
     * borders. Toggling the high bit separates previews and complete answers. */
    static long vertexKey(int gx, int gz, boolean worldgen) {
        return mix(((long) gx << 32) ^ (gz & 0xFFFFFFFFL) ^ (worldgen ? Long.MIN_VALUE : 0L));
    }

    /** Smooth macro-forest interiority [0..1] sampled across 64- and 128-block rings on a 32-block grid
     * with bilinear interpolation. Pure noise-biome lookup: zero chunk reads, ~0.25 biome queries/chunk. */
    public double macroInteriority(RandomState state,
            net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator generator,
            dev.freshgenerator.core.hydro.HydroField hydrology, int x, int z) {
        return macroInteriority(state, generator, hydrology, x, z, false);
    }

    public double macroInteriority(RandomState state,
            net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator generator,
            dev.freshgenerator.core.hydro.HydroField hydrology, int x, int z, boolean worldgen) {
        int gx = Math.floorDiv(x, 32), gz = Math.floorDiv(z, 32);
        double fx = (x - (gx << 5)) / 32.0, fz = (z - (gz << 5)) / 32.0;
        var source = surfaceResolver(state, generator, hydrology, worldgen);
        double i00 = interiorityAtVertex(gx, gz, source, worldgen);
        double i10 = interiorityAtVertex(gx + 1, gz, source, worldgen);
        double i01 = interiorityAtVertex(gx, gz + 1, source, worldgen);
        double i11 = interiorityAtVertex(gx + 1, gz + 1, source, worldgen);
        double a = i00 + (i10 - i00) * fx;
        double b = i01 + (i11 - i01) * fx;
        return Math.clamp(a + (b - a) * fz, 0.0, 1.0);
    }

    /** Cherry groves are open habitats. Their 0.28 cover score should stay low in the general
     * forest model, yet a cherry needs to distinguish a wide grove from a sliver at a meadow.
     * Use the same immutable biome cache, never the loaded status of neighbouring chunks. */
    public double cherryInteriority(RandomState state,
            net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator generator,
            dev.freshgenerator.core.hydro.HydroField hydrology, int x, int z) {
        return cherryInteriority(state, generator, hydrology, x, z, false);
    }

    public double cherryInteriority(RandomState state,
            net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator generator,
            dev.freshgenerator.core.hydro.HydroField hydrology, int x, int z, boolean worldgen) {
        int gx = Math.floorDiv(x, 32), gz = Math.floorDiv(z, 32);
        double fx = (x - (gx << 5)) / 32.0, fz = (z - (gz << 5)) / 32.0;
        var source = surfaceResolver(state, generator, hydrology, worldgen);
        double sum = 0;
        for (int i = 0; i <= 1; i++) for (int j = 0; j <= 1; j++) {
            double score = 0;
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                double near = cherryCover(gx + i + dx, gz + j + dz, source);
                double far = cherryCover(gx + i + 2 * dx, gz + j + 2 * dz, source);
                score += near * (0.55 + 0.45 * far);
            }
            sum += score * (i == 0 ? 1 - fx : fx) * (j == 0 ? 1 - fz : fz);
        }
        double t = Math.clamp((sum / 8 - 0.34) / 0.66, 0, 1);
        return t * t * (3 - 2 * t);
    }

    private double cherryCover(int gx, int gz, NoiseBiomeResolver source) {
        String id = biomeId(source.getNoiseBiome(gx << 3, 20, gz << 3));
        return id.equals("minecraft:cherry_grove") ? 1.0
                : 0.65 * dev.freshgenerator.core.ForestStandModel.forestCoverWeight(id);
    }

    private float interiorityAtVertex(int gx, int gz, NoiseBiomeResolver source, boolean worldgen) {
        long key = vertexKey(gx, gz, worldgen);
        Float hit = interiorityGrid.get(key);
        if (hit != null) return hit;
        double center = forestCoverAtVertex(gx, gz, source, worldgen);
        double r1 = (forestCoverAtVertex(gx + 2, gz, source, worldgen) + forestCoverAtVertex(gx - 2, gz, source, worldgen)
                + forestCoverAtVertex(gx, gz + 2, source, worldgen) + forestCoverAtVertex(gx, gz - 2, source, worldgen)
                + forestCoverAtVertex(gx + 1, gz + 1, source, worldgen) + forestCoverAtVertex(gx - 1, gz + 1, source, worldgen)
                + forestCoverAtVertex(gx + 1, gz - 1, source, worldgen) + forestCoverAtVertex(gx - 1, gz - 1, source, worldgen)) / 8.0;
        double r2 = (forestCoverAtVertex(gx + 4, gz, source, worldgen) + forestCoverAtVertex(gx - 4, gz, source, worldgen)
                + forestCoverAtVertex(gx, gz + 4, source, worldgen) + forestCoverAtVertex(gx, gz - 4, source, worldgen)
                + forestCoverAtVertex(gx + 3, gz + 3, source, worldgen) + forestCoverAtVertex(gx - 3, gz + 3, source, worldgen)
                + forestCoverAtVertex(gx + 3, gz - 3, source, worldgen) + forestCoverAtVertex(gx - 3, gz - 3, source, worldgen)) / 8.0;
        float value = (float) Math.clamp(0.15 * center + 0.40 * r1 + 0.45 * r2, 0.0, 1.0);
        if (interiorityGrid.size() > 32768) interiorityGrid.clear();
        interiorityGrid.put(key, value);
        return value;
    }

    private float forestCoverAtVertex(int gx, int gz, NoiseBiomeResolver source, boolean worldgen) {
        long key = vertexKey(gx, gz, worldgen);
        Float hit = forestCoverGrid.get(key);
        if (hit != null) return hit;
        // surfaceResolver chooses the height from terrain when available.
        Holder<Biome> b = source.getNoiseBiome(gx << 3, 20, gz << 3);
        float w = (float) dev.freshgenerator.core.ForestStandModel.forestCoverWeight(biomeId(b));
        if (forestCoverGrid.size() > 65536) forestCoverGrid.clear();
        forestCoverGrid.put(key, w);
        return w;
    }

    /** Bijective mix: Long.hashCode of a packed pair collides along diagonals. */
    private static long mix(long k) { k *= 0x9E3779B97F4A7C15L; return k ^ (k >>> 29); }
}
