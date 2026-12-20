package dev.freshgenerator.forest;

import dev.freshgenerator.underground.FreshWorld;
import dev.freshgenerator.core.ForestEcology;
import dev.freshgenerator.core.ForestComposition;
import dev.freshgenerator.core.ForestGrowth;
import dev.freshgenerator.core.ForestHabitat;
import dev.freshgenerator.core.ForestEcotone;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import dev.freshgenerator.core.GradientNoise;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.world.level.levelgen.feature.RandomSelectorFeature;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import net.minecraft.tags.BlockTags;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.*;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.placement.PlacementModifier;
import it.unimi.dsi.fastutil.longs.Long2FloatOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.*;

/** Read-only environment scoped to ONE native FeaturePlacer. No neighbouring chunk requests, no post-load edits,
 * no candidate retries. The only state shared between placers is a per-world memo of two pure functions of the
 * position (ForestWorldMemo: noise biome of a quart cell, ground height of a column): every candidate's site reads the
 * biomes and heights 16-32 blocks around it, and neighbouring candidates and chunks asked for the same cells again
 * - the forest was ~22% of the serial decoration queue (Chunk Atlas profile). Same values whatever placer asks first.
 */
public final class ForestEnvironment {
    public static final String SETTINGS="freshgenerator:highlands_v2";
    public static final List<String> FEATURES=List.of("trees_birch_and_oak_leaf_litter","trees_birch","birch_tall",
        "trees_taiga","trees_old_growth_pine_taiga","trees_old_growth_spruce_taiga","trees_jungle","trees_sparse_jungle",
        "trees_grove","trees_savanna","trees_windswept_savanna","dark_forest_vegetation","pale_garden_vegetation",
        "bamboo_vegetation","trees_dappled_forest","trees_flower_forest","trees_plains","trees_snowy","trees_meadow",
        "trees_swamp","trees_mangrove","trees_cherry","trees_badlands","trees_windswept_forest","trees_windswept_hills");
    public static final List<String> UNDERSTORY=List.of("patch_grass_forest","patch_grass_taiga_2",
        "patch_grass_jungle","patch_grass_savanna","patch_large_fern","patch_bush","bamboo","bamboo_light");
    private static final int[][] CARDINALS={{1,0},{-1,0},{0,1},{0,-1}};
    private final Set<PlacedFeature> features;
    private final Map<PlacedFeature,String> understory;
    private final Map<String,PlacedFeature> variants;
    private Map<PlacedFeature,NativeForestCount> nativeCounts;
    private Map<String,PlacedFeature> biomeFeatures;
    private Map<String,ForestEcotone.Pool> biomePools;
    private Map<PlacedFeature,List<String>> featureOwners;
    private final Map<PlacedFeature,Integer> proposalBudgets=new IdentityHashMap<>();
    private final Long2ObjectOpenHashMap<ForestEcotone.Pool> poolSamples=new Long2ObjectOpenHashMap<>();
    // Audit 0.9.2 XYZ-C01: the mix depends on the candidate's own biome, so it is part of the key
    // (one X/Z can hold two forest biomes at different Y; the X/Z-only key returned the other one's mix).
    private record MixKey(long xz,String biome){}
    private final Map<MixKey,List<ForestEcotone.Share>> ecotones=new HashMap<>();
    private final HolderLookup.Provider registries;
    private boolean metadataReady;
    private final DensitySampler height,temperature,moisture;
    private final dev.freshgenerator.core.hydro.HydroField hydrology;
    private final dev.freshgenerator.core.hydro.HydroField.Column water=new dev.freshgenerator.core.hydro.HydroField.Column();
    private final SamplerContext context=SamplerContext.builder().enableCaches().build();
    private final BiomeManager biomes;
    private final ForestWorldMemo memo;
    private final long seed;
    private final int sea;
    // Per-placer lookup only. Packed coordinates collide on x ^ z with boxed Long keys.
    // Non-finite heights are replaced with sea level before insertion, so NaN denotes a miss.
    private final Long2FloatOpenHashMap heights=new Long2FloatOpenHashMap();
    private final Long2ObjectOpenHashMap<ForestEcology.Site> sites=new Long2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<String[]> neighbours=new Long2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<double[]> proximity=new Long2ObjectOpenHashMap<>();
    // A quart is shared by candidates with different height, slope, convexity and even
    // different biome. Cache by the actual terrain column and biome used to build the sample.
    private final Map<MixKey,dev.freshgenerator.core.ForestStandModel.State> standStates=new HashMap<>();
    private final WorldGenRegion region;
    private final NoiseBasedChunkGenerator generator;
    private final RandomState randomState;

    private ForestEnvironment(WorldGenRegion region,NoiseBasedChunkGenerator generator) {
        heights.defaultReturnValue(Float.NaN);
        this.region=region;
        this.generator=generator;
        var level=region.getLevel();var registry=level.registryAccess();var state=level.getChunkSource().randomState();
        this.randomState=state;
        registries=registry;
        memo=ForestWorldMemo.of(state);
        if(!memo.catalogReady)memo.ensureCatalog(registry,state);
        height=memo.heightSampler;temperature=memo.temperatureSampler;moisture=memo.moistureSampler;
        features=memo.features;understory=memo.understory;variants=memo.variants;
        hydrology=dev.freshgenerator.hydrology.HydrologyDensity.field(state,generator.generatorSettings().value());
        var resolver=memo.resolver(state,generator,hydrology);
        biomes=new BiomeManager((qx,qy,qz)->memo.biome(qx,qy,qz,resolver), BiomeManager.obfuscateSeed(level.getSeed()));
        seed=region.getSeed()^0x6F7265737445434FL;sea=region.getSeaLevel();
    }
    public static ForestEnvironment create(WorldGenLevel level,ChunkGenerator generator) {
        if(!(level instanceof WorldGenRegion r)||!(generator instanceof NoiseBasedChunkGenerator g))return null;
        if(!FreshWorld.is(g))return null;
        return new ForestEnvironment(r,g);
    }
    public static ForestEcology.Family family(String id) {
        return ForestHabitat.familyForBiome(id);
    }
    /** Grass/understory passes do not need the native forest count catalog.
     * Prepared at most once per world in ForestWorldMemo; telemetry counts per-placer readiness as before. */
    private void ensureMetadata(){
        if(metadataReady)return;
        if(!memo.metadataReady)memo.ensureMetadata(registries);
        nativeCounts=memo.nativeCounts;biomeFeatures=memo.biomeFeatures;biomePools=memo.biomePools;featureOwners=memo.featureOwners;
        metadataReady=true;ForestTelemetry.metadataPrepared();
    }
    /** Only the first native count/rarity modifier is replaced. The original
     * PlacedFeature identity remains the biome filter's top feature; all native
     * height, water, survival and space filters retain their original objects.
     * Homogeneous interiors and unknown placement layouts use the exact list. */
    public List<PlacementModifier> modifiers(PlacedFeature feature,List<PlacementModifier> original,BlockPos origin){
        if(!features.contains(feature))return original;
        ensureMetadata();
        proposalBudgets.remove(feature);var count=nativeCounts.get(feature);var owners=featureOwners.get(feature);
        if(count==null||owners==null)return original;
        int x0=Math.floorDiv(origin.getX(),16)*16,z0=Math.floorDiv(origin.getZ(),16)*16;
        var site=cachedSite(origin.getX(),origin.getZ(),height(origin.getX(),origin.getZ()));
        boolean transition=false;double maximum=count.mean();
        // Covers the complete support of every candidate in the origin square,
        // including an origin offset inside a chunk. No chunk data is requested.
        for(int dz=-32;dz<=64;dz+=16)for(int dx=-32;dx<=64;dx+=16){
            // A treeless or incompatible neighbour also starts a transition: the
            // ecotone blend then thins recruitment toward it (0.9.0).
            var pool=poolAt(x0+dx,z0+dz);if(pool==null){transition=true;continue;}
            // Audit 0.9.2 A092-06: the budget follows the continuous blend - any positive compatibility
            // can recruit from this neighbour (a 0.5 cut-off changed the budget 11 -> 2 at M 0.2/0.200001).
            double compatibility=0;for(String owner:owners)compatibility=Math.max(compatibility,ForestEcotone.compatibility(owner,pool.biome(),site));
            if(compatibility<=0){transition=true;continue;}maximum=Math.max(maximum,pool.capacity());
            if(compatibility<1)transition=true;
            // Different ecosystems mix even at equal native capacity (forest/cherry 10.1).
            if(Math.abs(pool.capacity()-count.mean())>=1e-9||!owners.contains(pool.biome()))transition=true;
        }
        if(!transition)return original;
        int budget=(int)Math.ceil(maximum);proposalBudgets.put(feature,budget);
        if(!projecting)ForestTelemetry.edgeBudget(budget);
        return count.proposals(original,budget);
    }
    private boolean projecting;

    /** Only the first two modifiers of an understood native layout are replayed.
     * Keep all other layouts and non-forest palettes on their original path. */
    public boolean projectsTree(PlacedFeature placed, BlockPos at) {
        if (!features.contains(placed)) return false;
        ensureMetadata();
        int x = at.getX(), z = at.getZ();
        return nativeCounts.containsKey(placed) && featureOwners.containsKey(placed)
                && biomeFeatures.containsKey(biomeId(x, height(x,z), z));
    }

    public static RandomSource anchorRandom(long seed, BlockPos origin, String hint, BlockPos at, int attempt) {
        long key = GradientNoise.mix(seed ^ origin.asLong() ^ ((long)hint.hashCode() << 32));
        return RandomSource.create(GradientNoise.mix(key ^ at.asLong() ^ (attempt * 0x9E3779B97F4A7C15L)));
    }

    public boolean placeTree(PlacedFeature placed, BlockPos at, java.util.function.BooleanSupplier grow) {
        if (!projectsTree(placed, at)) return grow.getAsBoolean();
        int x = at.getX(), z = at.getZ();
        for (var root : competition(x >> 4,z >> 4)) {
            if (root.x() == x && root.z() == z) {
                return new CrownCompetition(region,root,this::competition,this::guide).place(grow);
            }
        }
        // A mixed biome column or an opaque nested selector can produce a real tree
        // absent from the estimate. Still protect planned neighbours and use the same
        // surface and light rules. Never publish this local fallback in the world memo.
        var root = CrownCompetition.Anchor.of(x,z,seed,at.getY(),13,null,null);
        return new CrownCompetition(region,root,this::competition,this::guide).place(grow);
    }

    private List<CrownCompetition.Anchor> competition(int cx,int cz) {
        long key = packed(cx,cz);
        var prior = memo.competition.get(key);
        if (prior != null) return prior;
        var result = project(cx << 4,cz << 4);
        if (memo.competition.size() >= 8192) memo.competition.clear();
        memo.competition.putIfAbsent(key,result);
        return result;
    }

    /** Reproduce feature placement seeds from ChunkGenerator.applyBiomeDecoration.
     * Only the count/rarity and in-square modifiers use this RNG. Each actual tree
     * has an independent per-position stream. Projection may only read immutable
     * environmental fields, even where an outer neighbour happens to be loaded. */
    private List<CrownCompetition.Anchor> project(int x,int z) {
        var order = memo.canopyOrder(generator);
        Set<PlacedFeature> possible = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int dx=1; dx<16; dx+=4) for (int dz=1; dz<16; dz+=4) {
            var f = biomeFeatures.get(biomeId(x+dx,height(x+dx,z+dz),z+dz));
            if (f != null && order.containsKey(f)) possible.add(f);
        }
        if (possible.isEmpty()) return List.of();
        var proposals = new ArrayList<CrownCompetition.Anchor>();
        var random = new WorldgenRandom(new XoroshiroRandomSource(0L));
        long decoration = random.setDecorationSeed(region.getSeed(),x,z);
        var origin = new BlockPos(x,region.getMinY(),z);
        for (var f : possible) {
            Integer saved = proposalBudgets.get(f);
            projecting = true;
            try {
                var rules = modifiers(f,f.placement(),origin);
                random.setFeatureSeed(decoration,order.get(f),GenerationStep.Decoration.VEGETAL_DECORATION.ordinal());
                var context = new PlacementContext(region,generator,Optional.of(f));
                rules.get(0).modify(context,random,origin,base ->
                    rules.get(1).modify(context,random,base,pos -> projectAt(f,origin,pos,proposals)));
            } finally {
                projecting = false;
                if (saved == null) proposalBudgets.remove(f);
                else proposalBudgets.put(f,saved);
            }
        }
        return List.copyOf(proposals);
    }

    private void projectAt(PlacedFeature f, BlockPos origin, BlockPos pos, List<CrownCompetition.Anchor> proposals) {
        int x = pos.getX(), z = pos.getZ();
        float h = height(x,z);
        String id = biomeId(x,h,z);
        if (biomeFeatures.get(id) != f) return;
        var cell = new BlockPos(x,(int)Math.ceil(h),z);
        if (!retain(f,cell)) return;
        var nativeTree = ecotoneFeature(f,cell);
        if (nativeTree == null) nativeTree = replacement(f,cell);
        var tree = (nativeTree == null ? f : nativeTree).feature().value();
        if (tree instanceof RandomSelectorFeature selector) {
            String name = f.feature().unwrapKey().map(k -> k.identifier().toString()).orElse("");
            var rng = anchorRandom(region.getSeed(),origin,name,cell,0);
            tree = selector.defaultFeature().value().feature().value();
            for (var choice : selector.features()) {
                if (rng.nextFloat() < choice.chance()) {
                    tree = choice.feature().value().feature().value();
                    break;
                }
            }
        }
        // Preserve the stem reservation even when the native selector cannot be
        // reduced to one TreeFeature ahead of its actual survival checks.
        var t = tree instanceof TreeFeature known ? known : null;
        // Competition is between viable native proposals, not a population cap.
        // Tight cohorts of understory trees can occupy smaller gaps than emergents.
        int spacing = 13;
        if (ForestHabitat.forBiome(id) == ForestHabitat.TROPICAL_CANOPY) {
            var layer = standAt(x,z,h,id,cachedSite(x,z,h)).stratum();
            spacing = layer == dev.freshgenerator.core.ForestStandModel.CanopyStratum.EMERGENT ? 18 : 17;
        }
        proposals.add(CrownCompetition.Anchor.of(x,z,seed,cell.getY(),spacing,id,t));
    }

    private CrownCompetition.Guide guide(CrownCompetition.Anchor a) {
        if (a.feature() == null) return CrownCompetition.Guide.forecast(null,a.x(),a.y(),a.z());
        long key = packed(a.x(),a.z());
        var previous = memo.guides.get(key);
        if (previous != null) return previous;
        var graph = dev.freshgenerator.tree.DynamicTreeWorldgen.proposal(
                region,new BlockPos(a.x(),a.y(),a.z()),a.biome(),a.feature());
        var guide = CrownCompetition.Guide.forecast(graph,a.x(),a.y(),a.z());
        if (memo.guides.size() >= 32768) memo.guides.clear();
        memo.guides.putIfAbsent(key,guide);
        return guide;
    }


    /** Project through a generated canopy. Read one column in the already checked terrain radius. */
 public static int seedbedY(PlacementContext context,BlockPos at,Heightmap.Types type){
  int x=at.getX(),z=at.getZ(),min=context.getMinY();
  int y=context.getHeight(type,x,z);
  if(y<=min)return y;
  var cursor=new BlockPos.MutableBlockPos(x,y-1,z);
  var opaque=type.isOpaque();
  while(y>min){
   var s=context.level().getBlockState(cursor);
   // Preserve the actual water surface, snow, buildings, logs, persistent
   // decorative leaves, and all other blocks covered by this native predicate.
   // Do not collapse a second attempt onto an existing stem. A natural soil
   // root is a hard stop, also for the other three stems of a planted giant.
   if(s.getBlock() instanceof dev.freshgenerator.tree.DynamicBranchBlock && y>min+1
      && context.level().getBlockState(cursor.below()).getBlock() instanceof dev.freshgenerator.tree.DynamicRootySoilBlock)break;
   if(!s.getFluidState().isEmpty() && opaque.test(s.getFluidState().createLegacyBlock()))break;
   // A dry wildflower mat has zero water depth. This only changes the query.
   // Native survival and the growth solver still decide which plants are replaceable.
   boolean dryMat=CrownCompetition.cover(s);
   if(!dryMat && opaque.test(s) && !(s.getBlock() instanceof dev.freshgenerator.tree.DynamicBranchBlock)
       && !(s.hasProperty(net.minecraft.world.level.block.LeavesBlock.PERSISTENT)
        && s.is(BlockTags.LEAVES) && !s.getValue(net.minecraft.world.level.block.LeavesBlock.PERSISTENT)))break;
   y--;
   cursor.setY(y-1);
  }
  return y;
 }
    /** Restrict independent per-anchor random streams to the registered forest features.
     * Vanilla commands, third-party features and underground palettes keep their own RNG. */
    public boolean owns(PlacedFeature feature) {
        return features.contains(feature) || understory.containsKey(feature);
    }
    public boolean retain(PlacedFeature feature,BlockPos at) {
        if(!features.contains(feature)&&!understory.containsKey(feature))return true;
        // Own audit 21.11: snowy-biome trees ("on snow" placements put soil on snow) grew on glacier ice.
        // Glaciers exist only where the model height is at least 115, so lower candidates skip the block reads.
        if(!projecting && at.getY()>GLACIER_MIN_Y&&features.contains(feature)&&onGlacier(at))return false;
        String id=memo.biomeId(biomes.getBiome(at.getX(),at.getY(),at.getZ()));
        var family=family(id);int x=at.getX(),z=at.getZ();float h=height(x,z);
        boolean budget=proposalBudgets.containsKey(feature);
        // Do not reinterpret underground decoration or elevated structures as forest floor.
        // An enlarged edge budget is never passed through unthinned: shared features
        // such as trees_snowy also serve excluded biomes like ice spikes (0.9.0).
        if(family==null||!natural(at,h))return !budget||compensate(feature,x,z);
        if(understory.containsKey(feature)) {
            // Interpolate cached environmental corners; individual herbs retain
            // their native positions and do not reveal 16-block cell boundaries.
            String name=understory.get(feature);
            boolean fern=name.contains("fern")||name.contains("bush")||name.contains("bamboo");
            var hab=ForestHabitat.forBiome(id);
            double p=understoryProbability(x,z,family,fern,hab);
            var site=cachedSite(x,z,h);
            var stand=standAt(x,z,h,id,site);
            if(fern){
                p=Math.min(1.0,p*dev.freshgenerator.core.ForestStandModel.understoryEnrichment(stand.maturity()));
            }
            if(hab==ForestHabitat.WOODLAND||hab==ForestHabitat.CLOSED_FOREST||hab==ForestHabitat.TROPICAL_CANOPY){
                double gap=dev.freshgenerator.core.ForestStandModel.canopyGap(seed,x,z,stand.interiority());
                double cover=Math.clamp((0.68-gap)/0.38,0.0,1.0);
                double coniferShade=family==ForestEcology.Family.CONIFER?cover:0.0;
                double broadleafShade=family==ForestEcology.Family.CONIFER?0.0:cover;
                p=Math.clamp(p*dev.freshgenerator.core.ForestStandModel.canopyUnderstoryFactor(
                        coniferShade,broadleafShade,gap,stand.maturity(),fern),0.0,1.0);
            }
            boolean kept=ForestComposition.retainUnderstory(seed,x,z,p);
            if(kept) {
                var cfg=dev.freshgenerator.underground.FreshWorldSettings.of(randomState);
                var cat=fern ? dev.freshgenerator.core.tree.FreshWorldConfig.DecorCategory.UNDERSTORY
                        : dev.freshgenerator.core.tree.FreshWorldConfig.DecorCategory.GROUND_FLORA;
                if(!cfg.isDecorEnabled(id,cat))kept=false;
            }
            ForestTelemetry.understory(kept);return kept;
        }
        var site=cachedSite(x,z,h);
        var fields=proposalBudgets.containsKey(feature)&&biomePools.containsKey(id)
            ?ForestEcotone.recruitment(seed,x,z,site,mix(x,z,id,site),proposalBudgets.get(feature))
            :ForestEcology.sample(seed,x,z,family,site,ForestHabitat.forBiome(id));
        var hab=ForestHabitat.forBiome(id);
        if(hab==ForestHabitat.WOODLAND||hab==ForestHabitat.CLOSED_FOREST||hab==ForestHabitat.TROPICAL_CANOPY){
            double maturity=standAt(x,z,h,id,site).maturity();
            double thin=dev.freshgenerator.core.ForestStandModel.oldGrowthThinning(maturity);
            if(thin<0.999)fields=new ForestEcology.Fields(fields.retention()*thin,fields.opening(),fields.stand(),fields.stress());
        }
        var cfg=dev.freshgenerator.underground.FreshWorldSettings.of(randomState);
        if(cfg.hasAnySpeciesPopulationOverride()) {
            double boost=dominantBoostForBiome(cfg,id,family);
            if(boost!=1.0) {
                fields=new ForestEcology.Fields(Math.clamp(fields.retention()*boost,0.0,1.0),fields.opening(),fields.stand(),fields.stress());
            }
        }
        boolean retain=ForestEcology.retain(seed,x,z,fields);
        if(budget&&!biomePools.containsKey(id))retain=retain&&compensate(feature,x,z);
        if(!projecting)ForestTelemetry.record(family,retain,fields.opening());return retain;
    }
    private dev.freshgenerator.core.ForestStandModel.State standAt(int x,int z,float h,String id,ForestEcology.Site site) {
        var key=new MixKey(packed(x,z),id);
        var cached=standStates.get(key);
        if(cached!=null)return cached;
        var st=dev.freshgenerator.tree.TreeSiteSampler.sampleStand(
                region.getLevel(),x,Math.round(h),z,id,site.slope(),site.convexity(),true);
        if(standStates.size()>=512)standStates.clear();
        standStates.put(key,st);
        return st;
    }
    public PlacedFeature replacement(PlacedFeature feature,BlockPos at) {
        if(!features.contains(feature))return null;
        int x=at.getX(),z=at.getZ();float h=height(x,z);
        if(!natural(at,h))return null;
        String id=memo.biomeId(biomes.getBiome(x,at.getY(),z));
        var family=family(id);if(family==null)return null;
        var site=cachedSite(x,z,h);
        String name=ForestComposition.select(seed,x,z,id,neighbours.get(packed(x,z)),family,site);
        return name==null?null:variants.get(name);
    }
    /** Extra edge recruitment uses the contributing native palette, rather than
     * multiplying the open biome's own rare native form into an artificial grove. */
    public PlacedFeature ecotoneFeature(PlacedFeature outer,BlockPos at){
        if(!proposalBudgets.containsKey(outer))return null;
        int x=at.getX(),z=at.getZ();float h=height(x,z);if(!natural(at,h))return null;
        String id=memo.biomeId(biomes.getBiome(x,at.getY(),z));
        if(!biomePools.containsKey(id))return null;var site=cachedSite(x,z,h);
        String chosen=ForestEcotone.palette(seed,x,z,site,mix(x,z,id,site));if(chosen.equals(id))return null;
        if(!ForestEcotone.mayBorrowPalette(id,chosen))return null;
        PlacedFeature donor;
        if((chosen.equals("minecraft:old_growth_pine_taiga")||chosen.equals("minecraft:old_growth_spruce_taiga"))
                &&!id.equals("minecraft:old_growth_pine_taiga")&&!id.equals("minecraft:old_growth_spruce_taiga")){
            String variant=ForestComposition.select(seed,x,z,"minecraft:taiga",new String[0],ForestEcology.Family.CONIFER,site);
            donor=variants.get(variant==null?"spruce_checked":variant);
        }else if(ForestHabitat.forBiome(chosen)==ForestHabitat.TROPICAL_CANOPY
                &&ForestHabitat.forBiome(id)!=ForestHabitat.TROPICAL_CANOPY){
            String variant=ForestComposition.select(seed,x,z,"minecraft:sparse_jungle",new String[0],ForestEcology.Family.TROPICAL,site);
            donor=variants.get(variant==null?"jungle_tree":variant);
        }else donor=biomeFeatures.get(chosen);
        var palette=donor==null?null:NativeForestPalette.atSourcePosition(donor);
        if(!projecting && palette!=null)ForestTelemetry.edgeBorrowed();
        return palette;
    }
    /** Same environmental profile for both selected variants and the retained native
     * selector. Random selectors are copied with their existing weights/filters. */
    public Feature grow(PlacedFeature outer,Feature feature,BlockPos at) {
        if(!features.contains(outer))return feature;
        var shape=growthAt(outer,at);
        return shape==null?feature:memo.adaptFeature(feature,shape.sizeBand(),shape.crownBand());
    }
    public PlacedFeature grow(PlacedFeature replacement,BlockPos at) {
        var shape=growthAt(at);
        return shape==null?replacement:memo.adaptPlaced(replacement,shape.sizeBand(),shape.crownBand());
    }
    public PlacedFeature grow(PlacedFeature outer,PlacedFeature replacement,BlockPos at){
        var shape=growthAt(outer,at);return shape==null?replacement:memo.adaptPlaced(replacement,shape.sizeBand(),shape.crownBand());
    }
    public ForestGrowth.Shape growthAt(BlockPos at) {
        return growthAt(null,at);
    }
    private ForestGrowth.Shape growthAt(PlacedFeature outer,BlockPos at){
        int x=at.getX(),z=at.getZ();float h=height(x,z);
        if(!natural(at,h))return null;
        String id=memo.biomeId(biomes.getBiome(x,at.getY(),z));
        var family=family(id);if(family==null)return null;
        var site=cachedSite(x,z,h);
        var profile=outer!=null&&proposalBudgets.containsKey(outer)&&biomePools.containsKey(id)
            ?ForestEcotone.growth(seed,x,z,site,mix(x,z,id,site))
            :ForestGrowth.sample(seed,x,z,family,site,ForestHabitat.forBiome(id));
        return ForestGrowth.shape(seed,x,z,profile);
    }
    private ForestEcotone.Pool poolAt(int x,int z){
        long key=packed(x,z);if(poolSamples.containsKey(key))return poolSamples.get(key);
        String id=memo.biomeId(biomes.getBiome(x,(int)Math.ceil(height(x,z)),z));
        var pool=biomePools.get(id);if(poolSamples.size()>=1024)poolSamples.clear();poolSamples.put(key,pool);return pool;
    }
    private List<ForestEcotone.Share> mix(int x,int z,String id,ForestEcology.Site site){
        var key=new MixKey(packed(x,z),id);var cached=ecotones.get(key);if(cached!=null)return cached;
        var result=ForestEcotone.blend(x,z,biomePools.get(id),site,this::poolAt);
        if(ecotones.size()>=256)ecotones.clear();ecotones.put(key,result);return result;
    }
    public static boolean hint(String id) {
        return id.contains("tree")||id.contains("birch")||id.contains("taiga")||id.contains("jungle")
            ||id.contains("forest")||id.contains("mangrove")||id.contains("cherry")||id.contains("bamboo")
            ||id.contains("pale_garden_vegetation")||id.contains("swamp_oak")
            ||id.contains("grass")||id.contains("fern")||id.endsWith(":bush");
    }
    private double understoryProbability(int x,int z,ForestEcology.Family family,boolean fern,ForestHabitat habitat) {
        int x0=Math.floorDiv(x,16)*16,z0=Math.floorDiv(z,16)*16;
        double tx=(x-x0)/16.0,tz=(z-z0)/16.0,p=0;
        for(int dx=0;dx<=1;dx++)for(int dz=0;dz<=1;dz++) {
            double weight=(dx==0?1-tx:tx)*(dz==0?1-tz:tz);if(weight==0)continue;
            int sx=x0+16*dx,sz=z0+16*dz;
            p+=weight*ForestComposition.understory(seed,x,z,family,cachedSite(sx,sz,height(sx,sz)),fern,habitat);
        }
        return Math.max(0,Math.min(1,p));
    }
    private ForestEcology.Site cachedSite(int x,int z,float h) {
        long key=packed(x,z);var value=sites.get(key);if(value!=null)return value;
        if(sites.size()>=256){sites.clear();neighbours.clear();}
        value=site(x,z,h);sites.put(key,value);return value;
    }
    private ForestEcology.Site site(int x,int z,float h) {
        double sx=(height(x+4,z)-height(x-4,z))/8.0,sz=(height(x,z+4)-height(x,z-4))/8.0;
        double neighbour=0,shore=0,edge=0;String[] nearby=new String[8];int index=0;
        for(int[] d:CARDINALS){
            int nx=x+16*d[0],nz=z+16*d[1];float nh=height(nx,nz);neighbour+=nh;
            int fx=x+32*d[0],fz=z+32*d[1];float fh=height(fx,fz);
            nearby[index]=biomeId(nx,nh,nz);nearby[index+4]=biomeId(fx,fh,fz);index++;
        }
        neighbours.put(packed(x,z),nearby);
        // 0.9.0: shore/edge proxies are interpolated between 16-block grid corners.
        // Sampled exactly at the candidate they jumped in steps of .15, changing
        // expected tree acceptance by ~25% across a single block.
        int gx=Math.floorDiv(x,16)*16,gz=Math.floorDiv(z,16)*16;double tx=(x-gx)/16.0,tz=(z-gz)/16.0;
        for(int cx=0;cx<=1;cx++)for(int cz=0;cz<=1;cz++){
            double w=(cx==0?1-tx:tx)*(cz==0?1-tz:tz);if(w==0)continue;
            double[] p=proximity(gx+16*cx,gz+16*cz);shore+=w*p[0];edge+=w*p[1];
        }
        double t=temperature.sampleValue(context,x,0,z),m=moisture.sampleValue(context,x,0,z),water=waterReference(x,z);
        // Code audit 01.12 (06 2.15): a non-finite climate field (a later graph change) is reported once and the site
        // takes a neutral climate - ForestEcology.Site rejects it, and an exception in decoration stops the server.
        if(!Double.isFinite(t)||!Double.isFinite(m)||!Double.isFinite(water)){
            dev.freshgenerator.core.Diagnostics.broken("forest-climate","FreshGenerator forest: invalid climate at "+x+","+z);
            if(!Double.isFinite(t))t=0;if(!Double.isFinite(m))m=0;if(!Double.isFinite(water))water=sea;
        }
        return new ForestEcology.Site(h,water,Math.hypot(sx,sz),h-neighbour/4,t,m,shore,edge);
    }
    private String biomeId(int x,float h,int z){return memo.biomeId(biomes.getBiome(x,(int)Math.ceil(h),z));}
    private double[] proximity(int x,int z){
        long key=packed(x,z);var cached=proximity.get(key);if(cached!=null)return cached;
        double shore=0,edge=0;
        for(int[] d:CARDINALS){
            int nx=x+16*d[0],nz=z+16*d[1];float nh=height(nx,nz);String id=biomeId(nx,nh,nz);
            // Stable proxy excludes later feature lakes; cannot depend on decoration order.
            if(nh<sea+1&&(id.contains("ocean")||id.equals("minecraft:river")||id.equals("minecraft:frozen_river")))shore+=.25;
            if(!wooded(id))edge+=.15;
            int fx=x+32*d[0],fz=z+32*d[1];if(!wooded(biomeId(fx,height(fx,fz),fz)))edge+=.10;
        }
        // Rivers, streams and lakes of the drainage network at any height: the field's continuous distance to water
        // (exact for lakes, to the channel edge for rivers), full shore within 4 blocks, none from 24.
        shore=Math.max(shore,inlandShore(x,z));
        if(proximity.size()>=256)proximity.clear();
        double[] value={Math.min(1,shore),Math.min(1,edge)};proximity.put(key,value);return value;
    }
    /** Forest floor at the estimated envelope, or the actual generated surface here
     * (village grading or glacial ice can move it outside the envelope). */
    /** Land glaciers start at model height 115 (GlacialSurface); their ice is above that. */
    private static final int GLACIER_MIN_Y=115;
    /** Glacier ice (packed or blue ice) under the candidate, through at most its snow and moraine cover. */
    private boolean onGlacier(BlockPos at){
        var p=new BlockPos.MutableBlockPos(at.getX(),at.getY()-1,at.getZ());
        for(int i=0;i<6;i++,p.move(0,-1,0)){
            var s=region.getBlockState(p);
            if(s.is(net.minecraft.world.level.block.Blocks.PACKED_ICE)||s.is(net.minecraft.world.level.block.Blocks.BLUE_ICE))return true;
            if(!(s.isAir()||s.is(net.minecraft.world.level.block.Blocks.SNOW)||s.is(net.minecraft.world.level.block.Blocks.SNOW_BLOCK)
                ||s.is(net.minecraft.world.level.block.Blocks.POWDER_SNOW)||s.is(net.minecraft.world.level.block.Blocks.GRAVEL)))return false;
        }
        return false;
    }
    /** Water level the low-bank terms count from (the "sea level" of the site): the sea, or a river or lake of the
     * drainage network nearby - a lake shore at Y130 is as wet as a sea shore (audit 23.11: the waterlogging penalty
     * faded out above Y69 whatever the water). The level of the water the field measured the shore distance to: eight
     * rays at that distance missed water between them and took the sea level beside a stream at Y75 (code audit 24.11
     * F1, seed 42 X576 Z-1856). */
    private double waterReference(int x,int z){
        if(hydrology==null)return sea;
        hydrology.column(x,z,water);
        if(water.wet())return Math.max(sea,water.water+1);
        double d=water.wetDistance;
        if(!(d<=24)||water.nearWater==dev.freshgenerator.core.hydro.HydroModel.NO_WATER)return sea;
        return Math.max(sea,water.nearWater+1);
    }
    /** Shore weight from the drainage network (any height, not only near the sea). */
    private double inlandShore(int x,int z){
        if(hydrology==null)return 0;
        hydrology.column(x,z,water);
        if(water.wet())return 1;
        double d=water.wetDistance;
        return Double.isFinite(d)?Math.max(0,Math.min(1,(24-d)/20)):0;
    }
    private boolean natural(BlockPos at,float h){
        if(at.getY()>=h-6&&at.getY()<=h+8)return true;
        return Math.abs(at.getY()-region.getHeight(Heightmap.Types.OCEAN_FLOOR_WG,at.getX(),at.getZ()))<=1;
    }
    /** Thin an enlarged edge budget back to the native expectation where no ecotone applies. */
    private boolean compensate(PlacedFeature feature,int x,int z){
        var count=nativeCounts.get(feature);Integer budget=proposalBudgets.get(feature);
        if(count==null||budget==null)return true;
        return ForestComposition.retainUnderstory(seed^0x42756467L,x,z,Math.min(1,count.mean()/budget));
    }
    // Unmodified wooded biomes still form a canopy boundary, not an artificial clearing.
    private static boolean wooded(String id) {
        var habitat=ForestHabitat.forBiome(id);
        return habitat!=null&&(!habitat.open()||habitat==ForestHabitat.OPEN_GROVE)&&!id.equals("minecraft:windswept_hills")
            &&!id.equals("minecraft:windswept_gravelly_hills")
            &&!id.equals(dev.freshgenerator.core.LandBiomeRules.ALPINE_HEATH)
            &&!id.equals(dev.freshgenerator.core.LandBiomeRules.FEN);
    }
    private float height(int x,int z){long k=packed(x,z);float h=heights.get(k);if(!Float.isNaN(h))return h;
        float value=memo.height(k);
        if(Float.isNaN(value)){value=height.sampleValue(context,x,0,z);
            // A non-finite ground height leaves the site to the native forest (code audit 24.11 K-4): no crash.
            if(!Float.isFinite(value)){dev.freshgenerator.core.Diagnostics.broken("forest-height","FreshGenerator forest: invalid ground height at "+x+","+z);value=sea;}
            memo.height(k,value);}
        if(heights.size()>=1024)heights.clear();heights.put(k,value);return value;}

    private static double dominantBoostForBiome(dev.freshgenerator.core.tree.FreshWorldConfig cfg, String biomeId, ForestEcology.Family family) {
        int pct = switch (biomeId) {
            case "minecraft:birch_forest", "minecraft:old_growth_birch_forest" ->
                    Math.max(cfg.speciesPopulationPercent(dev.freshgenerator.core.tree.TreeSpecies.BIRCH),
                             cfg.speciesPopulationPercent(dev.freshgenerator.core.tree.TreeSpecies.POPLAR));
            case "minecraft:dark_forest" -> cfg.speciesPopulationPercent(dev.freshgenerator.core.tree.TreeSpecies.DARK_OAK);
            case "minecraft:pale_garden" -> cfg.speciesPopulationPercent(dev.freshgenerator.core.tree.TreeSpecies.PALE_OAK);
            case "minecraft:cherry_grove" -> cfg.speciesPopulationPercent(dev.freshgenerator.core.tree.TreeSpecies.CHERRY);
            case "minecraft:mangrove_swamp" -> cfg.speciesPopulationPercent(dev.freshgenerator.core.tree.TreeSpecies.MANGROVE);
            case "minecraft:old_growth_pine_taiga" -> cfg.speciesPopulationPercent(dev.freshgenerator.core.tree.TreeSpecies.PINE);
            case "minecraft:taiga", "minecraft:snowy_taiga", "minecraft:old_growth_spruce_taiga", "minecraft:grove" ->
                    Math.max(cfg.speciesPopulationPercent(dev.freshgenerator.core.tree.TreeSpecies.SPRUCE),
                             cfg.speciesPopulationPercent(dev.freshgenerator.core.tree.TreeSpecies.PINE));
            case "minecraft:jungle", "minecraft:sparse_jungle", "minecraft:bamboo_jungle", "freshgenerator:cloud_forest", "freshgenerator:monsoon_forest" ->
                    Math.max(cfg.speciesPopulationPercent(dev.freshgenerator.core.tree.TreeSpecies.JUNGLE),
                             cfg.speciesPopulationPercent(dev.freshgenerator.core.tree.TreeSpecies.OAK));
            case "minecraft:savanna", "minecraft:savanna_plateau", "minecraft:windswept_savanna", "freshgenerator:dry_woodland" ->
                    Math.max(cfg.speciesPopulationPercent(dev.freshgenerator.core.tree.TreeSpecies.ACACIA),
                             cfg.speciesPopulationPercent(dev.freshgenerator.core.tree.TreeSpecies.OAK));
            default -> switch (family) {
                case CONIFER -> Math.max(cfg.speciesPopulationPercent(dev.freshgenerator.core.tree.TreeSpecies.SPRUCE),
                                         cfg.speciesPopulationPercent(dev.freshgenerator.core.tree.TreeSpecies.PINE));
                case TROPICAL -> cfg.speciesPopulationPercent(dev.freshgenerator.core.tree.TreeSpecies.JUNGLE);
                case DRY_WOODLAND -> cfg.speciesPopulationPercent(dev.freshgenerator.core.tree.TreeSpecies.ACACIA);
                default -> Math.max(cfg.speciesPopulationPercent(dev.freshgenerator.core.tree.TreeSpecies.OAK),
                                    cfg.speciesPopulationPercent(dev.freshgenerator.core.tree.TreeSpecies.BIRCH));
            };
        };
        // Thinning < 100% is already applied deterministically per exact species in DynamicTreeWorldgen; only boost > 100% here.
        return pct > 100 ? pct / 100.0 : 1.0;
    }

    private static long packed(int x,int z){return ((long)x<<32)|(z&0xffffffffL);}
}
