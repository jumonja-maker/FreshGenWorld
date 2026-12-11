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
    private static final Map<RandomState, ForestWorldMemo> WORLDS = new WeakHashMap<>();
    private static volatile Object[] lastMemo;
    public static void clearLast() { lastMemo = null; }
    /** Entries per table before it is cleared: the working set is the few chunks being decorated, a million per table
     * held 100+ MB (code audit 24.11 K-9). */
    static final int LIMIT = 1 << 18;
    private final ConcurrentHashMap<Long, Holder<Biome>> biomes = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Float> heights = new ConcurrentHashMap<>();

    /** Immutable per-world forest catalog and metadata (registry lookups, density samplers, tree count profiles,
     * biome pools, and adapted tree variants): built once per RandomState instead of once per decorated chunk. */
    volatile boolean catalogReady, metadataReady;
    DensitySampler heightSampler, temperatureSampler, moistureSampler;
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

    static ForestWorldMemo of(RandomState state) {
        Object[] l = lastMemo;
        if (l != null && ((java.lang.ref.WeakReference<?>) l[0]).get() == state) {
            ForestWorldMemo m = (ForestWorldMemo) ((java.lang.ref.WeakReference<?>) l[1]).get();
            if (m != null) return m;
        }
        ForestWorldMemo m;
        synchronized (WORLDS) { m = WORLDS.computeIfAbsent(state, s -> new ForestWorldMemo()); }
        lastMemo = new Object[]{new java.lang.ref.WeakReference<>(state), new java.lang.ref.WeakReference<>(m)};
        return m;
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
    /** Bijective mix: Long.hashCode of a packed pair collides along diagonals. */
    private static long mix(long k) { k *= 0x9E3779B97F4A7C15L; return k ^ (k >>> 29); }
}
