package dev.freshgenerator.ice;

import dev.freshgenerator.core.GlacialIce;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.material.MaterialSystem;
import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import java.util.*;

/** One surface-generation pass, before native features/structures. Writes only
 * the owning chunk; samples adjacent terrain through immutable density fields.
 * No neighbour chunk requests, saved-world edits, fluid ticks or global caches. */
public final class GlacialSurface {
    private GlacialSurface() { }
    private static final ThreadLocal<Boolean> ACTIVE=ThreadLocal.withInitial(()->false);
    /** Ice cap above the valley-fill limit (audit R8 OI-02; iter53 A-1): extra blocks at most, smoothly tapered between
     * CAP_FADE_LOW and CAP_TOP so high summit caps keep a positive slope instead of flattening into a hard Y306 slab. */
    static final int CAP_ROOM=12,CAP_FADE_LOW=284,CAP_TOP=314;
    private static final Set<String> OCEANS=Set.of("minecraft:frozen_ocean","minecraft:deep_frozen_ocean",
        "minecraft:cold_ocean","minecraft:deep_cold_ocean");
    public static boolean begin(){boolean previous=ACTIVE.get();ACTIVE.set(true);return previous;}
    public static void end(boolean previous){if(previous)ACTIVE.set(true);else ACTIVE.remove();}
    public static boolean active(){return ACTIVE.get();}

    public static void apply(ChunkAccess chunk,RandomState state,MaterialSystem system,
                             BiomeResolver biomes,Set<Holder<Biome>> possibleBiomes,NoiseGeneratorSettings settings) {
        // Settings without the shared terrain field (a data pack renamed its F3 label): no glaciers, no crash in the
        // surface stage (code audit 24.11 F-4).
        var heightField=dev.freshgenerator.cave.DebugFields.find(settings,dev.freshgenerator.core.CaveAccessModel.HEIGHT_LABEL);
        if(heightField==null){
            dev.freshgenerator.core.Diagnostics.broken("glacier-field","FreshGenerator: world settings lack the field '"+dev.freshgenerator.core.CaveAccessModel.HEIGHT_LABEL+"'; glaciers are off");
            return;
        }
        var environment=new Environment(state,system,biomes,settings,heightField,chunk.getPos());
        // No glacier on the hot ground of an active volcano (its summit crater and fresh flows): the ice filled the
        // lava pit of seed 31337 X-2701 Z-7563 above its crust (blue ice, packed ice and snow up to 17 blocks).
        var landforms=dev.freshgenerator.landform.LandformDensity.world(state,settings);
        var at=new BlockPos.MutableBlockPos();boolean changed=false;
        int x0=chunk.getPos().getMinBlockX(),z0=chunk.getPos().getMinBlockZ(),sea=system.getSeaLevel();
        for(int z=z0;z<z0+16;z++)for(int x=x0;x<x0+16;x++){
            double h=environment.height(x,z);
            if(h<sea-5){
                var ice=environment.ocean(x,z);
                if(!ice.present())continue;
                for(int y=Math.max(chunk.getMinY(),ice.baseY());y<=Math.min(chunk.getMaxY(),ice.topY());y++){
                    at.set(x,y,z);BlockState old=chunk.getBlockState(at);
                    if(!oceanReplaceable(old))continue;
                    BlockState next=y>ice.topY()-ice.snowDepth()?Blocks.SNOW_BLOCK.defaultBlockState():
                        ice.blue()&&y<sea-4?Blocks.BLUE_ICE.defaultBlockState():Blocks.PACKED_ICE.defaultBlockState();
                    chunk.setBlockState(at,next);changed=true;
                }
            }else if(h>=115){
                if(landforms!=null&&landforms.hot(x,z))continue;
                var ice=environment.land(x,z);
                if(ice.thickness()==0){
                    if(h>=128) thawFringe(chunk,environment,x,z,at);
                    continue;
                }
                // Own audit 21.11: the bed is the real top of the column, not the model height. On slopes
                // the mountain surface detail lifts the real ground several blocks above the model, and ice
                // written from the model height up replaced rock and soil inside the slope (snow and ice lenses
                // under stone, seen in cliff faces). A glacier cannot bridge an exposed cave mouth or be planted
                // on a floating snow layer: without a solid top near the model height there is no glacier.
                int bed=surfaceTop(chunk,x,z,(int)Math.floor(h),at);
                if(bed==Integer.MIN_VALUE)continue;
                int top=Math.min(chunk.getMaxY()-1,bed+ice.thickness()-ice.crevasseDepth());
                // Preserve the existing bed and every cave roof below it.
                // Glacial ice accumulates above the ground; it never replaces ground blocks.
                int bottom=bed+1;
                for(int y=bottom;y<=top;y++){
                    at.set(x,y,z);BlockState old=chunk.getBlockState(at);
                    if(!old.isAir()&&!old.is(Blocks.SNOW))continue;
                    BlockState next=y==top&&ice.moraine()?Blocks.GRAVEL.defaultBlockState():
                        y>top-ice.snowDepth()?Blocks.SNOW_BLOCK.defaultBlockState():
                        y<bed+ice.thickness()/2||ice.crevasseDepth()>0?Blocks.BLUE_ICE.defaultBlockState():Blocks.PACKED_ICE.defaultBlockState();
                    chunk.setBlockState(at,next);changed=true;
                }
            }
        }
        if(changed)Heightmap.primeHeightmaps(chunk,EnumSet.of(Heightmap.Types.WORLD_SURFACE_WG,Heightmap.Types.OCEAN_FLOOR_WG));
    }
    // The native grove surface can leave a single solid snow block on dirt
    // well into the rain belt. Use the same local snow line as precipitation.
    // Never cut a glacier, deep snow, powder snow, exposed rock or a buried layer.
    private static void thawFringe(ChunkAccess chunk,Environment environment,int x,int z,BlockPos.MutableBlockPos at){
        int y=chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG,x&15,z&15);
        if(y<128||!chunk.getBlockState(at.set(x,y,z)).is(Blocks.SNOW_BLOCK)
                ||!chunk.getBlockState(at.set(x,y-1,z)).is(Blocks.DIRT))return;
        var biome=chunk.getBiome(x,y,z);
        if(!biome.is(BiomeTags.IS_TAIGA)&&!biome.is(Biomes.GROVE)&&!biome.is(Biomes.SNOWY_SLOPES))return;
        var snow=environment.snow();
        if(snow==null)return;
        double t=snow.temperature(x,z);
        if(Double.isFinite(t)&&!snow.isCold(t,x,y+1,z))
            chunk.setBlockState(at.set(x,y,z),Blocks.GRASS_BLOCK.defaultBlockState());
    }

    private static boolean oceanReplaceable(BlockState s){return s.isAir()||s.getFluidState().is(FluidTags.WATER)
        ||s.is(Blocks.ICE)||s.is(Blocks.PACKED_ICE)||s.is(Blocks.BLUE_ICE)||s.is(Blocks.SNOW_BLOCK)||s.is(Blocks.SNOW);}
    /** Highest basal-solid block of the column within [model-3, model+8], or MIN_VALUE (cave mouth, no ground). */
    private static int surfaceTop(ChunkAccess chunk,int x,int z,int model,BlockPos.MutableBlockPos at){
        for(int y=Math.min(chunk.getMaxY()-1,model+8);y>=Math.max(chunk.getMinY(),model-3);y--){
            at.set(x,y,z);BlockState s=chunk.getBlockState(at);
            if(s.isAir()||s.is(Blocks.SNOW))continue;
            return basalSolid(s)?y:Integer.MIN_VALUE;
        }
        return Integer.MIN_VALUE;
    }
    private static boolean basalSolid(BlockState s){return !s.isAir()&&s.getFluidState().isEmpty()&&!s.is(Blocks.SNOW);}
    private static String id(Holder<Biome> b){return b.unwrapKey().map(k->k.identifier().toString()).orElse("");}
    /** Continuous in temperature; independent of the ocean biome ID at the border. */
    public static double oceanColdness(double temperature){return smooth(-.15,-.60,temperature);}
    private static double smooth(double a,double b,double v){double t=Math.clamp((v-a)/(b-a),0,1);return Math.clamp(t*t*t*(t*(t*6-15)+10),0,1);}

    /** Read-only, per-chunk environment, also usable by the separate audit. */
    public static final class Environment {
        private final RandomState state;
        private final NoiseGeneratorSettings settings;
        private final int sea;
        private final DensitySampler terrainHeight;
        private final SamplerContext context=SamplerContext.builder().enableCaches().build();
        private Climate.Sampler climate;
        private final BiomeResolver biomes;
        // The surface pass always queries all 256 columns. Store those directly and
        // allocate a hash table only for the mountain halo or off-grid audit queries.
        private final net.minecraft.world.level.ChunkPos home;
        private final double[] local;
        private Long2DoubleOpenHashMap heights, broadHeights;
        public Environment(RandomState state,MaterialSystem system,BiomeResolver biomes,NoiseGeneratorSettings settings){
            this(state,system,biomes,settings,dev.freshgenerator.cave.DebugFields.require(settings,dev.freshgenerator.core.CaveAccessModel.HEIGHT_LABEL),null);
        }
        Environment(RandomState state,MaterialSystem system,BiomeResolver biomes,NoiseGeneratorSettings settings,
                    net.minecraft.world.level.levelgen.densityfunction.DensityFunction heightField,net.minecraft.world.level.ChunkPos home){
            this.home=home;
            local=home==null?null:new double[256];
            if(local!=null)Arrays.fill(local,Double.NaN);
            this.state=state;this.settings=settings;this.sea=system.getSeaLevel();this.biomes=biomes;
            // Use the actual four-block terrain envelope. chunkSurfaceLevel is
            // a separate coarse sixteen-block oracle and is not the solid bed.
            terrainHeight=state.getSampler(heightField);
        }
        /** The snow line of the world (null: not a FreshGenerator climate - the router climate alone decides). */
        private dev.freshgenerator.climate.SnowCover.ServerField snow;
        private boolean snowLoaded;
        private Climate.Sampler climate(){
            Climate.Sampler c=climate;
            if(c==null)climate=c=state.createClimateSampler(context);
            return c;
        }
        private dev.freshgenerator.climate.SnowCover.ServerField snow(){
            if(!snowLoaded){snow=dev.freshgenerator.climate.SnowCover.of(state,settings);snowLoaded=true;}
            return snow;
        }
        /** How far the ground of a column lies into the snow (the frost margin of the snow line at its height, with the same
         * edge and patch noises as SnowLine.cold; > 0: snow lies there). The glaciers follow the snow line: decided by the
         * router temperature alone they lay as snow and ice under rain on tundra and cold steppe below it (audits of
         * c3dd6c0b: -583920117 X-90 Z-880, white rings of cirques on brown tundra). */
        double snowMargin(int x,int z,double h){
            return snowMargin(snow(),x,z,h);
        }
        static double snowMargin(dev.freshgenerator.climate.SnowCover.Field s,int x,int z,double h){
            if(s==null)return 1;
            double t=s.temperature(x,z);
            if(Double.isNaN(t))return 1;
            double y=Math.floor(h)+1+dev.freshgenerator.core.SnowLine.EDGE*dev.freshgenerator.core.SnowLine.edge(x,z);
            return s.threshold(t,y)-(s.effective(t,y)
                +dev.freshgenerator.core.SnowLine.PATCH*dev.freshgenerator.core.SnowLine.patch(x,z));
        }
        public double height(int x,int z){
            if(home!=null && (x>>4)==home.x() && (z>>4)==home.z()){
                int index=(z&15)*16+(x&15);
                double h=local[index];
                if(Double.isNaN(h))local[index]=h=terrainHeight.sampleValue(context,x,0,z);
                return h;
            }
            if(heights==null){
                heights=new Long2DoubleOpenHashMap();
                heights.defaultReturnValue(Double.NaN);
            }
            long key=((long)x<<32)^(z&0xffffffffL);
            double v=heights.get(key);
            if(v==v)return v;
            if(heights.size()>8192)heights.clear();
            v=(double)terrainHeight.sampleValue(context,x,0,z);
            heights.put(key,v);
            return v;
        }
        private Holder<Biome> biome(int x,int z,double h){return biomes.getBiome(x,(int)Math.floor(Math.max(sea,h)),z);}
        /** Routed climate at the real ground envelope, shared with surface biome selection. */
        public double surfaceTemperature(int x,int z){
            return climate().temperature().sampleValue(x,(int)Math.floor(height(x,z)),z);
        }
        public GlacialIce.OceanColumn ocean(int x,int z){
            double h=height(x,z);String biome=id(biome(x,z,h));
            double cold=0;
            if(OCEANS.contains(biome)){
                // One continuous climate curve. A per-ID factor cut every iceberg
                // straddling the frozen/cold border into a vertical step. The
                // cold-ocean fringe still fades out well before temperate seas.
                double temperature=climate().temperature().sampleValue(x,sea,z);
                // Code audit 01.12 (06 2.15): a non-finite climate (a later graph change) gives no iceberg, reported once.
                if(!Double.isFinite(temperature)){
                    dev.freshgenerator.core.Diagnostics.broken("glacier-climate","FreshGenerator ice: invalid climate at "+x+","+z);
                    temperature=1;
                }
                cold=oceanColdness(temperature);
                cold*=smooth(sea-5,sea-19,h);
            }
            return GlacialIce.ocean(state.seed(),x,z,sea,(int)Math.floor(h),Math.clamp(cold,0,1));
        }
        public GlacialIce.LandColumn land(int x,int z){
            double h=height(x,z);
            // The surface climate of the column (the router climate equals it at any depth since 0.10,
            // ClimateShapeCompiler), read once at the real ground; its compiler already applies the
            // altitude cooling, so a second lapse rate would be wrong.
            double temperature=surfaceTemperature(x,z);
            // Code audit 01.12 (06 2.15): a non-finite climate gives no glacier (GlacialIce.LandSite rejects it), reported once.
            if(!Double.isFinite(temperature)||!Double.isFinite(h)){
                dev.freshgenerator.core.Diagnostics.broken("glacier-climate","FreshGenerator ice: invalid climate at "+x+","+z);
                return new GlacialIce.LandColumn(0,0,0,false,0);
            }
            double cold=smooth(.25,-.50,temperature);
            if(h<115||cold<=.50)return new GlacialIce.LandColumn(0,0,0,false,0);
            // Only where snow lies: the cold fades to nothing over a small margin above the snow line.
            cold=Math.min(cold,.5+.5*smooth(0,.06,snowMargin(x,z,h)));
            if(cold<=.50)return new GlacialIce.LandColumn(0,0,0,false,0);
            double gx=(height(x+16,z)-height(x-16,z))/32,gz=(height(x,z+16)-height(x,z-16))/32;
            double surface=broadHeight(x,z);
            double concavity=(surface-h)/4;
            // Sample upslope relief as the nearby accumulation-area proxy.
            double high=h;
            for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)if(dx!=0||dz!=0)high=Math.max(high,height(x+dx*48,z+dz*48));
            double supply=smooth(0,45,high-h);
            var site=new GlacialIce.LandSite(h,Math.hypot(gx,gz),concavity,cold,supply,gx,gz);
            var profile=GlacialIce.land(state.seed(),x,z,site);
            // The glacier fills the valley toward a broad free surface; its
            // thickness must not become a separate hill on each local low spot.
            // Audit R8 OI-02: a broad ice cap is not valley fill. On a flat plateau the broad surface
            // equals H, so this limit cut every cap to at most 2 blocks (core thickness up to 26);
            // the cap share of the profile keeps its own thickness.
            // The cap gets at most CAP_ROOM extra blocks and its top stays below CAP_TOP: uncapped, a
            // plateau at H296 carried a 28-block slab up to the build limit (Y314..319).
            double capFade=1-smooth(CAP_FADE_LOW,CAP_TOP,h);
            double capRoom=GlacialIce.capShare(site)*Math.min(profile.thickness(),CAP_ROOM)*capFade;
            int valley=(int)Math.floor(surface+3*profile.coverage()-h);
            int limit=Math.max(valley,Math.min((int)Math.floor(valley+capRoom),CAP_TOP-(int)Math.floor(h)));
            int thickness=Math.min(profile.thickness(),Math.max(0,limit));
            if(thickness==0)return new GlacialIce.LandColumn(0,0,0,false,0);
            int crack=Math.min(profile.crevasseDepth(),Math.max(0,thickness-3));
            // Audit R8 OI-03: the profile zeroes snow where a crevasse opens; when the limit above
            // removes the crevasse, the column gets its normal snow back instead of bare ice.
            int snow=crack>0?0:Math.min(profile.crevasseDepth()>0?GlacialIce.baseSnow(site):profile.snowDepth(),thickness);
            return new GlacialIce.LandColumn(thickness,snow,crack,profile.moraine(),profile.coverage());
        }
        private double broadHeight(int x,int z){
            int cx=Math.floorDiv(x,32),cz=Math.floorDiv(z,32);double tx=Math.floorMod(x,32)/32.0,tz=Math.floorMod(z,32)/32.0;
            double a=broadCorner(cx,cz),b=broadCorner(cx+1,cz),c=broadCorner(cx,cz+1),d=broadCorner(cx+1,cz+1);
            return (a+(b-a)*tx)*(1-tz)+(c+(d-c)*tx)*tz;
        }
        private double broadCorner(int cx,int cz){
            long key=((long)cx<<32)^(cz&0xffffffffL);
            var map=broadHeights;
            if(map==null){map=new Long2DoubleOpenHashMap();map.defaultReturnValue(Double.NaN);broadHeights=map;}
            double v=map.get(key);
            if(v==v)return v;
            if(map.size()>256)map.clear();
            int x=cx*32,z=cz*32;double sum=0;
            for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++)sum+=height(x+dx*24,z+dz*24)*(dx==0?2:1)*(dz==0?2:1);
            v=sum/16;
            map.put(key,v);
            return v;
        }
    }
}
