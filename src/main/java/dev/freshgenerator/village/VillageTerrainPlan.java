package dev.freshgenerator.village;

import dev.freshgenerator.core.CaveAccessModel;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.densityfunction.*;
import net.minecraft.world.level.levelgen.structure.*;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import java.util.*;

/** Immutable per-chunk plan from real, already prepared starts. No forced chunks or RNG. */
public final class VillageTerrainPlan {
    public static final VillageTerrainPlan EMPTY = new VillageTerrainPlan();
    /** Scoped plan active during NoiseChunk.<init> so NoiseChunk.findColumnMaxY sees village grading in MC 26.4. */
    private static final ThreadLocal<VillageTerrainPlan> ACTIVE = new ThreadLocal<>();
    public static VillageTerrainPlan enter(VillageTerrainPlan plan) {
        VillageTerrainPlan prev = ACTIVE.get();
        ACTIVE.set(plan);
        return prev;
    }
    public static void exit(VillageTerrainPlan prev) {
        if (prev == null) ACTIVE.remove(); else ACTIVE.set(prev);
    }
    public static VillageTerrainPlan current() {
        VillageTerrainPlan p = ACTIVE.get();
        return p != null ? p : EMPTY;
    }
    private static final Set<String> VILLAGES = Set.of("minecraft:village_plains", "minecraft:village_desert",
        "minecraft:village_savanna", "minecraft:village_snowy", "minecraft:village_taiga");
    private final int x0, z0;
    private final VillageTerrainModel.Column[] columns;
    private final VillageTerrainModel model;
    /** Village plots of desert villages (sandstone walls). */
    private final Set<VillageTerrainModel.Site> desert;
    private final boolean wallsEnabled;
    private DensitySampler height;
    private SamplerContext context;
    private dev.freshgenerator.core.hydro.HydroField hydrology;
    private int seaLevel;
    /** Retaining walls per column (built on first use): lowest and highest wall block, none when the top is lower. */
    private int[] wallLo, wallHi;
    private boolean[] wallSand;
    private VillageTerrainPlan() { x0=0; z0=0; columns=null; model=null; desert=Set.of(); wallsEnabled=false; }
    private VillageTerrainPlan(ChunkPos pos, VillageTerrainModel model, NoiseGeneratorSettings settings, RandomState state,
                               Set<VillageTerrainModel.Site> desert) {
        x0=pos.getMinBlockX(); z0=pos.getMinBlockZ(); columns=new VillageTerrainModel.Column[256];
        this.model=model; this.desert=desert; seaLevel=settings.seaLevel();
        this.wallsEnabled=dev.freshgenerator.underground.FreshWorldSettings.of(state).villageDetailsEnabled();
        var heightField=dev.freshgenerator.cave.DebugFields.find(settings,CaveAccessModel.HEIGHT_LABEL);
        if(heightField==null){
            // Settings without the shared terrain field: no grading here instead of a crash (code audit 24.11 F-4).
            dev.freshgenerator.core.Diagnostics.broken("village-field","FreshGenerator: world settings lack the field '"+CaveAccessModel.HEIGHT_LABEL+"'; village grading is off");
            return;
        }
        height=state.getSampler(heightField);
        context=SamplerContext.builder().enableCaches().build();
        // Water of the drainage network is open water like the sea: a plot on a lake shore at Y130 must not fill the
        // lake bed as dry land (audit 23.11: bed Y129 graded to Y135.2 beside a house).
        hydrology=dev.freshgenerator.hydrology.HydrologyDensity.field(state,settings);
        for(int x=0;x<16;x++)for(int z=0;z<16;z++) {
            int wx=x0+x,wz=z0+z;
            // Outside a village apron, a null slot is precisely a zero-influence Column.
            if(!model.hasNearbySite(wx,wz))continue;
            var column=graded(wx,wz);
            if(column.influence()!=0)columns[x*16+z]=column;
        }
    }
    private final dev.freshgenerator.core.hydro.HydroField.Column water=new dev.freshgenerator.core.hydro.HydroField.Column();
    private VillageTerrainModel.Column graded(int wx,int wz) {
        int level=seaLevel;
        if(hydrology!=null){hydrology.column(wx,wz,water);if(water.wet())level=Math.max(level,water.water+1);}
        return model.column(wx,wz,height.sampleValue(context,wx,0,wz),level);
    }

    /** Height step between a plot and the ground beside it from which the step is faced with a retaining wall. */
    static final int WALL_STEP=3;
    /** Retaining walls of hillside plots (audit 28.11 places: two plains meeting points side by side on a slope, seed
     * -5441904519500523874 X364-379 at Y97 and X380-395 at Y86 - an 11-block face of earth and loose stone between
     * them, ground 11 below one floor and 11 above the next). The pieces keep their native levels; a step of WALL_STEP
     * blocks or more at the edge of a plot (its footprint and one-block apron) is the face of a built terrace: dry stone
     * - cobblestone with moss, sandstone in desert villages - from the lower ground up to under the top block. The block
     * the noise fill gives for a solid block of such a face, or null. */
    public net.minecraft.world.level.block.state.BlockState wall(int x,int y,int z) {
        if(!wallsEnabled||columns==null||model==null)return null;
        int dx=x-x0,dz=z-z0;
        if((dx|dz)<0||dx>=16||dz>=16||columns[dx*16+dz]==null)return null;
        if(wallLo==null)walls();
        int i=dx*16+dz;
        if(y<wallLo[i]||y>wallHi[i])return null;
        if(wallSand[i])return net.minecraft.world.level.block.Blocks.SANDSTONE.defaultBlockState();
        long h=(x*0x9E3779B97F4A7C15L)^(y*0xC2B2AE3D27D4EB4FL)^(z*0x165667B19E3779F9L);h^=h>>>29;h*=0xBF58476D1CE4E5B9L;h^=h>>>32;
        return ((h&7)<3?net.minecraft.world.level.block.Blocks.MOSSY_COBBLESTONE:net.minecraft.world.level.block.Blocks.COBBLESTONE).defaultBlockState();
    }
    private void walls() {
        int[] top=new int[18*18];boolean[] core=new boolean[18*18],sand=new boolean[18*18];
        for(int a=0;a<18;a++)for(int b=0;b<18;b++) {
            int wx=x0+a-1,wz=z0+b-1,i=a*18+b;
            boolean inside=a>=1&&a<=16&&b>=1&&b<=16;
            VillageTerrainModel.Column column=inside?columns[(a-1)*16+b-1]:null;
            if(column==null)column=graded(wx,wz);
            top[i]=(int)Math.ceil(column.height()-0.5)-1;
            // Plots of buildings and lamps; single-block pieces (a flower bed, a tree, a villager) are not terraced.
            for(var site:model.sites())if(site.rigid()&&site.maxX()-site.minX()>=2&&site.maxZ()-site.minZ()>=2&&site.distance(wx,wz)<=1){core[i]=true;if(desert.contains(site))sand[i]=true;}
        }
        wallLo=new int[256];wallHi=new int[256];wallSand=new boolean[256];
        Arrays.fill(wallLo,Integer.MAX_VALUE);Arrays.fill(wallHi,Integer.MIN_VALUE);
        int[] ox={1,-1,0,0},oz={0,0,1,-1};
        for(int a=1;a<=16;a++)for(int b=1;b<=16;b++) {
            int i=a*18+b,c=(a-1)*16+b-1;
            if(columns[c]==null)continue;
            for(int d=0;d<4;d++) {
                int n=(a+ox[d])*18+b+oz[d];
                if(top[i]-top[n]<WALL_STEP||!(core[i]||core[n]))continue;
                wallLo[c]=Math.min(wallLo[c],top[n]+1);wallHi[c]=Math.max(wallHi[c],top[i]-1);
                wallSand[c]|=sand[i]||sand[n];
            }
        }
    }
    public static boolean villageId(String id) { return VILLAGES.contains(id); }
    public static VillageTerrainPlan create(ChunkAccess target,WorldGenRegion region,StructureManager manager,
                                             NoiseGeneratorSettings settings,RandomState state) {
        if(region==null||!manager.shouldGenerateStructures())return EMPTY;
        // A generation region not centred next to the target (mods that schedule chunk work differently): no grading
        // for this chunk instead of a crash (code audit 24.11 K-4).
        if(!nearOrigin(target,region)){
            dev.freshgenerator.core.Diagnostics.broken("village-region","FreshGenerator: village grading target outside its generation region; grading skipped");
            return EMPTY;
        }
        return createWithPieces(target,region,settings,state,
                villagePieces(region,manager,isDistantHorizonsRegion(region)?target.getPos():region.getCenter()));
    }
    public static boolean isDistantHorizonsRegion(WorldGenRegion region) {
        return region.getClass().getName().startsWith("com.seibel.distanthorizons.");
    }
    private static boolean nearOrigin(ChunkAccess target,WorldGenRegion region) {
        ChunkPos origin=target.getPos();
        // Distant Horizons shares one multi-chunk DhLitWorldGenRegion across a whole batch of chunks, so target can lie
        // several chunks from region.getCenter() while still inside the region.
        if(isDistantHorizonsRegion(region))return region.hasChunk(origin.x(),origin.z());
        ChunkPos metadataOrigin=region.getCenter();
        return Math.abs((long)origin.x()-metadataOrigin.x())<=1&&Math.abs((long)origin.z()-metadataOrigin.z())<=1;
    }
    /** One local, immutable snapshot per native lava-lake invocation; never global. */
    public static List<PoolElementStructurePiece> villagePieces(WorldGenRegion region,StructureManager manager) {
        return region==null?List.of():villagePieces(region,manager,region.getCenter());
    }
    public static List<PoolElementStructurePiece> villagePieces(WorldGenRegion region,StructureManager manager,ChunkPos metadataOrigin) {
        if(region==null||!manager.shouldGenerateStructures())return List.of();
        var registry=manager.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        Set<StructureStart> seen=Collections.newSetFromMap(new IdentityHashMap<>());
        List<PoolElementStructurePiece> pieces=new ArrayList<>();
        // The prepared dependency radius belongs to region.getCenter(), not a lake target.
        // Original +/-8 start horizon and original oversized-layout fallback are preserved.
        for(int cx=metadataOrigin.x()-8;cx<=metadataOrigin.x()+8;cx++)for(int cz=metadataOrigin.z()-8;cz<=metadataOrigin.z()+8;cz++) {
            ChunkAccess chunk=region.getChunk(cx,cz,ChunkStatus.STRUCTURE_STARTS,false);
            if(chunk==null)continue;
            for(StructureStart start:chunk.getAllStarts().values()) {
                if(start.getPieces().isEmpty()||!seen.add(start))continue;
                var key=registry.getResourceKey(start.getStructure());
                if(key.isEmpty()||!villageId(key.get().identifier().toString()))continue;
                int sx=start.getChunkPos().getMinBlockX(),sz=start.getChunkPos().getMinBlockZ();
                if(start.getPieces().stream().anyMatch(p->{var b=p.getBoundingBox();return b.minX()<sx-96
                    ||b.maxX()>sx+96||b.minZ()<sz-96||b.maxZ()>sz+96;}))continue;
                for(StructurePiece piece:start.getPieces())
                    if(piece instanceof PoolElementStructurePiece pool)pieces.add(pool);
            }
        }
        return pieces.isEmpty()?List.of():List.copyOf(pieces);
    }
    /** Target-specific piece selection still runs independently for each overlapped chunk. */
    public static VillageTerrainPlan createWithPieces(ChunkAccess target,WorldGenRegion region,
            NoiseGeneratorSettings settings,RandomState state,List<PoolElementStructurePiece> pieces) {
        if(region==null||pieces.isEmpty())return EMPTY;
        if(!nearOrigin(target,region)){
            dev.freshgenerator.core.Diagnostics.broken("village-region","FreshGenerator: village grading target outside its generation region; grading skipped");
            return EMPTY;
        }
        ChunkPos origin=target.getPos();
        List<VillageTerrainModel.Site> sites=new ArrayList<>();
        Set<VillageTerrainModel.Site> desert=new HashSet<>();
        Set<VillageTerrainModel.Site> streets=new HashSet<>();
        for(PoolElementStructurePiece pool:pieces) {
            if(!pool.isCloseToChunk(origin,24))continue;
            BoundingBox b=pool.getBoundingBox();
            int ground=b.minY()+pool.getGroundLevelDelta();
            if(ground<settings.seaLevel()-4||ground>300)continue;
            // Every rigid piece holds the ground under it at its own level, lamps and flower beds too: their height comes
            // from the ground before grading like a house's, and the grading toward neighbouring houses left 18% of them
            // in the air - a savanna lamp 12 blocks up (code audit 25.11 Fable K-06; the native beard they would get is
            // replaced by this plan).
            boolean rigid=pool.getElement().getProjection()==StructureTemplatePool.Projection.RIGID;
            var site=new VillageTerrainModel.Site(b.minX(),b.minZ(),b.maxX(),b.maxZ(),ground,rigid);
            sites.add(site);
            if (!rigid) {
                // A terminator is the final paved part of a cul-de-sac. Leaving
                // its last rows on the ungraded slope breaks the approach.
                String template = VillageExpansion.path(pool);
                if (template.contains("/streets/") || template.contains("/terminators/")) streets.add(site);
            }
            if(pool.getElement().toString().contains("village/desert/"))desert.add(site);
        }
        return sites.isEmpty()?EMPTY:new VillageTerrainPlan(origin,new VillageTerrainModel(sites,streets),settings,state,desert);
    }
    private VillageTerrainModel.Column column(int x,int z) {
        if(columns==null)return null;
        int dx=x-x0,dz=z-z0;
        return (dx|dz)<0||dx>=16||dz>=16?null:columns[dx*16+dz];
    }
    public double density(double original,int x,int y,int z) {
        if(columns==null)return original;
        int dx=x-x0,dz=z-z0;
        if((dx|dz)<0||dx>=16||dz>=16)return original;
        var column=columns[dx*16+dz];
        return column==null?original:column.density(original,y);
    }
    public boolean permitsCarving(int x,int y,int z) {
        var column=column(x,z);return column==null||column.permitsCarving(y);
    }
}
