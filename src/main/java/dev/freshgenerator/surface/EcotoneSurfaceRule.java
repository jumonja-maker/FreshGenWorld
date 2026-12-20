package dev.freshgenerator.surface;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.freshgenerator.core.EcotoneModel;
import dev.freshgenerator.core.LandscapeMaterials;
import dev.freshgenerator.mixin.MaterialRuleContextAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunctions;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.material.MaterialRuleContext;
import net.minecraft.world.level.levelgen.material.rule.MaterialRule;
import net.minecraft.world.level.levelgen.material.rule.RuleEvaluator;

/** Native material rule, before structures/vegetation. Never edits a loaded world's blocks. */
public record EcotoneSurfaceRule(DensityFunction height,DensityFunction temperature,DensityFunction erosion,
        boolean subsurface,boolean landscape,DensityFunction moisture,DensityFunction oceanRelief) implements MaterialRule {
 public static final MapCodec<EcotoneSurfaceRule> CODEC=RecordCodecBuilder.mapCodec(i->i.group(
  DensityFunction.CODEC.fieldOf("height").forGetter(EcotoneSurfaceRule::height),
  DensityFunction.CODEC.fieldOf("temperature").forGetter(EcotoneSurfaceRule::temperature),
  DensityFunction.CODEC.fieldOf("erosion").forGetter(EcotoneSurfaceRule::erosion),
  Codec.BOOL.optionalFieldOf("subsurface",false).forGetter(EcotoneSurfaceRule::subsurface),
  Codec.BOOL.optionalFieldOf("landscape",false).forGetter(EcotoneSurfaceRule::landscape),
  DensityFunction.CODEC.optionalFieldOf("moisture",DensityFunctions.zero()).forGetter(EcotoneSurfaceRule::moisture),
  // 0.9.2 (audit "build10" T01): "continentality" was never read. Older saved presets still carry it,
  // so it is accepted and dropped; the current world no longer writes it.
  DensityFunction.CODEC.optionalFieldOf("continentality").forGetter(r->java.util.Optional.empty()),
  // 0.9.1 update 19.11: the deep-floor province relief (blocks); only the seabed copies set it.
  DensityFunction.CODEC.optionalFieldOf("ocean_relief",DensityFunctions.zero()).forGetter(EcotoneSurfaceRule::oceanRelief)
 ).apply(i,(height,temperature,erosion,subsurface,landscape,moisture,ignored,oceanRelief)
  ->new EcotoneSurfaceRule(height,temperature,erosion,subsurface,landscape,moisture,oceanRelief)));
 @Override public MapCodec<EcotoneSurfaceRule> codec(){return CODEC;}
 @Override public RuleEvaluator compile(MaterialRuleContext c){
  var possible=c.possibleBiomes();
  if(possible!=null){
   boolean any=false;
   for(var h0:possible){
    String biome=h0.unwrapKey().map(k->k.identifier().toString()).orElse("");
    if(EcotonePolicy.BIOMES.contains(biome)||(landscape&&(EcotonePolicy.COASTS.contains(biome)
      ||EcotonePolicy.FOREST_FLOORS.contains(biome)||EcotonePolicy.WOODED_MESAS.contains(biome)
      ||EcotonePolicy.CLIFFS.contains(biome)||EcotonePolicy.SEABEDS.contains(biome)))){any=true;break;}
   }
   if(!any)return dev.freshgenerator.landform.MaterialRuleOptimizer.NEVER_RULE;
  }
  // false selects lazy native sampling, not three unnecessary full 3-D buffers for 2-D fields.
  var h=c.getDensitiesInChunk(height,false);var t=c.getDensitiesInChunk(temperature,false);var e=c.getDensitiesInChunk(erosion,false);
  var m=c.getDensitiesInChunk(moisture,false);var r=c.getDensitiesInChunk(oceanRelief,false);
  // Native WORLD_SURFACE_WG gradients are rounded to block heights, include water,
  // and clamp at chunk edges. Sample the continuous ground envelope instead.
  var state=((MaterialRuleContextAccessor)(Object)c).freshgenerator$randomState();
  var ground=landscape?state.getSampler(height).bind(SamplerContext.builder().enableCaches().build()):null;
  long seed=c.getOrCreateRandomFactory(EcotonePolicy.SEED_ID).at(0,0,0).nextLong();
  // Copies of this rule with the same fields in one chunk's material context share the column values and the
  // ground nodes (Column): the fields are 2-D (0/30000 samples differ between Y), so a column read by one copy is
  // the column the next one reads - the surface pass read every column's four heavy fields twice (two copies).
  var column=Column.of(c,java.util.List.<Object>of(height,temperature,erosion,moisture,landscape));
  // Speed audit 29.11: the temperature, erosion and moisture of a column are read where a branch first needs them,
  // not when the column is first met. The forest moisture alone was 11% of the samples of a plains chunk (JFR, seed
  // 42), read for every column and used only on forest floors and wooded mesas. A field without Y in its domain is
  // sliced at Y 0 by the compiler (its sampler is a YSampler): its value is the same whichever block of the column
  // asks, so a late read returns the value an early one did. Any other field is still read when the column is met.
  final boolean lateClimate=flat(state,temperature),lateEroded=flat(state,erosion),lateWetness=flat(state,moisture);
  return new RuleEvaluator(){
   int lastX=Integer.MIN_VALUE,lastZ=Integer.MIN_VALUE;float elevation;
   double relief;boolean reliefReady;EcotoneModel.Fields fields;
   // Policy sets of each biome holder seen in this chunk's material pass (shared via Column across rule copies):
   // avoids repeated unwrapKey().map().orElse() and six SetN.contains lookups when biomes alternate in a chunk.
   net.minecraft.core.Holder<Biome> policyOf;int policyBits;
   int policy(net.minecraft.core.Holder<Biome> holder){
    if(holder!=policyOf){
     Integer known=column.policies.get(holder);
     int p;
     if(known!=null)p=known;
     else {
      String biome=holder.unwrapKey().map(k->k.identifier().toString()).orElse("");
      p=EcotonePolicy.BIOMES.contains(biome)?ALPINE:0;
      if(landscape){
       if(EcotonePolicy.COASTS.contains(biome))p|=SHORE;
       if(biome.equals("minecraft:stony_shore"))p|=STONY;
       if(EcotonePolicy.FOREST_FLOORS.contains(biome))p|=FOREST;
       if(EcotonePolicy.WOODED_MESAS.contains(biome))p|=MESA;
       if(EcotonePolicy.CLIFFS.contains(biome))p|=CLIFF;
       if(EcotonePolicy.SEABEDS.contains(biome))p|=SEABED;
      }
      column.policies.put(holder,p);
     }
     policyBits=p;policyOf=holder;
    }
    return policyBits;
   }
   // Code audit 01.12 (06 2.15): a non-finite field value (a later graph change) is reported once and read as the
   // neutral 0 - the material models reject non-finite inputs, and an exception here stops the server.
   float climate(){if(!column.climateReady){column.climate=finite(t.get(),"temperature");column.climateReady=true;}return column.climate;}
   float eroded(){if(!column.erodedReady){column.eroded=finite(e.get(),"erosion");column.erodedReady=true;}return column.eroded;}
   float wetness(){if(!column.wetnessReady){column.wetness=landscape?finite(m.get(),"moisture"):0;column.wetnessReady=true;}return column.wetness;}
   // The continuous ground slope costs four height samples; it is computed once per
   // column (shared across surface/subsurface copies via Column) and only when a branch actually needs it.
   double slope(int x,int z){
    if(!landscape)return 0.5*Math.hypot(c.surfaceGradientX(),c.surfaceGradientZ());
    if(!column.slopeReady){
     double west=groundAt(x-4,z),east=groundAt(x+4,z),north=groundAt(x,z-4),south=groundAt(x,z+4);
     column.slope=LandscapeMaterials.continuousSlope(west,east,north,south,4);
     column.low=Math.min(Math.min(west,east),Math.min(north,south));
     column.high=Math.max(Math.max(west,east),Math.max(north,south));
     column.slopeReady=true;
    }
    return column.slope;
   }
   // Direct-mapped 8x8 table of 4-block grid nodes (covers 32x32 blocks conflict-free: a chunk + 4-block slope ring
   // spans at most 7x7 nodes). Zero hashing, zero boxing, zero map lookups.
   double node(int x,int z){
    int slot=((x>>2)&7)|(((z>>2)&7)<<3);
    long key=((long)x<<32)|(z&0xffffffffL);
    if(column.nodeKey[slot]==key)return column.nodeVal[slot];
    double v=(double)ground.sampleValue(x,0,z);
    column.nodeKey[slot]=key;column.nodeVal[slot]=v;
    return v;
   }
   double groundAt(int x,int z){
    int x0=x&~3,z0=z&~3;double tx=(x&3)*0.25,tz=(z&3)*0.25;
    double a=node(x0,z0),b=node(x0+4,z0),c0=node(x0,z0+4),d=node(x0+4,z0+4);
    return (a+(b-a)*tx)*(1-tz)+(c0+(d-c0)*tx)*tz;
   }
   // Read once per column (shared across copies with the same oceanRelief via Column), only where seabed is reached.
   double reliefHere(){
    if(column.reliefFor==oceanRelief&&column.reliefReady)return column.relief;
    if(!reliefReady){
     relief=r.get();reliefReady=true;
     if(column.reliefFor==null||column.reliefFor==oceanRelief){column.reliefFor=oceanRelief;column.relief=relief;column.reliefReady=true;}
    }
    return relief;
   }
   final BlockPos.MutableBlockPos weatherPosition=new BlockPos.MutableBlockPos();
   @Override public BlockState tryApply(int x,int y,int z){
    // A block outside the band of a column this evaluator (or its sibling copy) has read already: every path below ends in null.
    if(x==lastX&&z==lastZ&&(y<elevation-6||y>elevation+2))return null;
    if(column.x==x&&column.z==z&&(y<column.elevation-6||y>column.elevation+2))return null;
    int sets=policy(c.getBiome());
    if(sets==0)return null;
    boolean alpineEligible=(sets&ALPINE)!=0,shore=(sets&SHORE)!=0,forest=(sets&FOREST)!=0;
    boolean woodedMesa=(sets&MESA)!=0,cliffEligible=(sets&CLIFF)!=0,seabed=(sets&SEABED)!=0;
    if(!landscape&&y<=c.getSeaLevel()+8)return null;
    if(x!=lastX||z!=lastZ||column.x!=x||column.z!=z){
     if(column.x!=x||column.z!=z){
      float ground0=h.get();
      // A non-finite ground height leaves the column to the native rules (EcotoneModel.sample rejects it).
      if(!Float.isFinite(ground0)){
       dev.freshgenerator.core.Diagnostics.broken("surface-height","FreshGenerator surface: invalid ground height at "+x+","+z);
       return null;
      }
      // The patches and the activity of a column do not depend on its temperature (EcotoneModel.sample: only the
      // historical snow fields, which no rule reads, do): the column is entered without reading it.
      column.enter(x,z,ground0,EcotoneModel.sample(seed,x,z,ground0,0));
      if(!lateClimate)climate();
      if(!lateEroded)eroded();
      if(!lateWetness)wetness();
     }
     elevation=column.elevation;fields=column.fields;
     reliefReady=false;lastX=x;lastZ=z;
    }
    if(y<elevation-6||y>elevation+2)return null;
    // Under water this is still the slope of the ground. Native outer material
    // conditions continue to determine how deep the substrate rule may apply.
    // Continentalness describes broad land-sea structure; it does not make a
    // native forest an actual beach. The old C<-0.12 shortcut repainted low
    // taiga rooting ground as sand even when its biome remained forest.
    if(shore){
     double grade=slope(x,z);
     var cover=(sets&STONY)!=0
         ?LandscapeMaterials.coast(elevation,c.getSeaLevel(),grade,fields.patch())
         :LandscapeMaterials.foreshore(elevation,c.getSeaLevel(),grade,fields.patch(),fields.rockPatch(),column.low,column.high);
     if(cover!=LandscapeMaterials.Cover.NATIVE)return material(cover);
    }
    // 0.9.1: below the shoreline reach, the open seabed gets its own regime: a sediment
    // mosaic on flats, talus on steeper ground, exposed rock on walls and seamount flanks.
    if(seabed&&c.waterHeight()>y&&elevation<=c.getSeaLevel()-LandscapeMaterials.SEABED_MIN_DEPTH){
     var cover=LandscapeMaterials.seabedBeforeClimate(elevation,c.getSeaLevel(),slope(x,z),fields.patch(),fields.rockPatch(),reliefHere());
     if(cover==null)cover=LandscapeMaterials.seabedClimate(elevation,c.getSeaLevel(),climate(),fields.patch());
     if(cover!=LandscapeMaterials.Cover.NATIVE)return material(cover);
    }
    if(c.waterHeight()>y)return null;
    if(!cliffEligible&&y<=c.getSeaLevel()+8)return null;
    // Snow, precipitation and the biome's frozen surface palette must have one
    // authority. A separate H/T mask used to add snow to warm plains and turn
    // parts of snowy native biomes back into green grass. Native precipitation
    // already accounts for the biome and altitude at this exact position.
    weatherPosition.set(x,y,z);
    if(c.getBiome().value().getPrecipitationAt(weatherPosition,c.getSeaLevel())==Biome.Precipitation.SNOW)return null;
    // 0.9.1 audit B2: the cliff rule also covers the low dry band (Y<=sea+8); it was
    // returned before reaching this branch. LandscapeMaterials.cliff keeps sea+4.
    if(cliffEligible&&LandscapeMaterials.cliff(elevation,c.getSeaLevel(),slope(x,z),fields.patch())==LandscapeMaterials.Cover.STONE)
     return Blocks.STONE.defaultBlockState();
    if(y<=c.getSeaLevel()+8)return null;
    if(woodedMesa){
     if(elevation<=c.getSeaLevel()+8)return null;
     var cover=LandscapeMaterials.woodedBadlands(elevation,c.getSeaLevel(),slope(x,z),wetness(),fields.patch());
     if(cover!=LandscapeMaterials.Cover.NATIVE)return material(cover);
     return null;
    }
    if(forest&&!fields.active()&&elevation>c.getSeaLevel()+8&&elevation<144){
     double threshold=(fields.patch()+1)*.5;
     double reach=EcotoneModel.smooth(8,20,elevation-c.getSeaLevel())*(1-EcotoneModel.smooth(120,144,elevation));
     if(reach>=threshold&&(double)climate()>=-.58){
      var cover=LandscapeMaterials.forest(elevation,c.getSeaLevel(),slope(x,z),climate(),wetness(),fields.patch());
      if(cover!=LandscapeMaterials.Cover.NATIVE)return material(cover);
     }
    }
    if(!alpineEligible||!fields.active())return null;
    if(EcotoneModel.rock(fields,elevation,slope(x,z),eroded()))return Blocks.STONE.defaultBlockState();
    // Native biome material rules retain their grass, gravel, calcite and other
    // palettes when the local exposed-rock rule has no reason to replace them.
    return null;
   }
  };
 }
 /** Column values shared by the copies of this rule with the same fields in one material context (one chunk's
  * surface pass, one thread). Only memoizes 2-D field values and ground nodes of that chunk. */
 static final class Column {
  private static final java.util.Map<MaterialRuleContext,java.util.Map<java.util.List<Object>,Column>> CONTEXTS=new java.util.WeakHashMap<>();
  /** Per-thread 1-slot weak cache of the active chunk's MaterialRuleContext map (both context and map are held
   * weakly so clearing CONTEXTS on server stop immediately releases closed-world biome holders on every worker thread). */
  private static final ThreadLocal<java.lang.ref.WeakReference<?>[]> LAST_CTX=new ThreadLocal<>();
  static void clearOnStop(){ synchronized(CONTEXTS){ CONTEXTS.clear(); } }
  int x=Integer.MIN_VALUE,z=Integer.MIN_VALUE;float elevation,climate,eroded,wetness;double slope,low,high,relief;EcotoneModel.Fields fields;
  DensityFunction reliefFor;
  /** Whether the temperature, erosion, moisture, slope and relief of this column have been read (each on first use). */
  boolean climateReady,erodedReady,wetnessReady,slopeReady,reliefReady;
  void enter(int x,int z,float elevation,EcotoneModel.Fields fields){
   this.x=x;this.z=z;this.elevation=elevation;this.fields=fields;
   climateReady=false;erodedReady=false;wetnessReady=false;slopeReady=false;reliefReady=false;
  }
  final java.util.IdentityHashMap<net.minecraft.core.Holder<Biome>,Integer> policies=new java.util.IdentityHashMap<>();
  final long[] nodeKey=new long[64];
  final double[] nodeVal=new double[64];
  {java.util.Arrays.fill(nodeKey,Long.MIN_VALUE);}
  @SuppressWarnings("unchecked")
  static Column of(MaterialRuleContext c,java.util.List<Object> key){
   java.lang.ref.WeakReference<?>[] slot=LAST_CTX.get();
   if(slot!=null&&slot[0].get()==c){
    java.util.Map<java.util.List<Object>,Column> byKey=(java.util.Map<java.util.List<Object>,Column>)slot[1].get();
    if(byKey!=null)return byKey.computeIfAbsent(key,k->new Column());
   }
   java.util.Map<java.util.List<Object>,Column> byKey;
   Column col;
   synchronized(CONTEXTS){
    byKey=CONTEXTS.computeIfAbsent(c,k->new java.util.HashMap<>());
    col=byKey.computeIfAbsent(key,k->new Column());
   }
   LAST_CTX.set(new java.lang.ref.WeakReference<?>[]{new java.lang.ref.WeakReference<>(c),new java.lang.ref.WeakReference<>(byKey)});
   return col;
  }
 }
 public static void clearOnStop(){ Column.clearOnStop(); }
 private static float finite(float value,String field){
  if(Float.isFinite(value))return value;
  dev.freshgenerator.core.Diagnostics.broken("surface-"+field,"FreshGenerator surface: invalid "+field+" field");
  return 0;
 }
 /** Bits of the policy sets a biome belongs to (EcotonePolicy). */
 private static final int ALPINE=1,SHORE=2,FOREST=4,MESA=8,CLIFF=16,SEABED=32,STONY=64;
 /** Whether the compiled field does not depend on Y: the compiler slices such a function at Y 0. */
 private static boolean flat(net.minecraft.world.level.levelgen.RandomState state,DensityFunction field){
  return state.getSampler(field) instanceof net.minecraft.world.level.levelgen.densityfunction.op.SliceFunction.YSampler;
 }
 private BlockState material(LandscapeMaterials.Cover cover){
  return (switch(cover){
   case STONE -> Blocks.STONE;
   case GRAVEL -> Blocks.GRAVEL;
   case CLAY -> Blocks.CLAY;
   case BASALT -> Blocks.SMOOTH_BASALT;
   case SAND -> Blocks.SAND;
   case PODZOL -> subsurface?Blocks.DIRT:Blocks.PODZOL;
   case COARSE_DIRT -> subsurface?Blocks.DIRT:Blocks.COARSE_DIRT;
   case GRASS -> subsurface?Blocks.DIRT:Blocks.GRASS_BLOCK;
   case NATIVE -> throw new IllegalArgumentException("Native fallback must remain a null rule result");
  }).defaultBlockState();
 }
}
