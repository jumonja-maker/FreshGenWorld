package dev.freshgenerator.tree;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.hydro.HydroField;
import dev.freshgenerator.core.tree.TreeGrowthSolver;
import dev.freshgenerator.core.tree.TreeVoxelGraph;
import dev.freshgenerator.core.tree.TreeSiteForces;
import dev.freshgenerator.core.tree.TreeSpecies;
import dev.freshgenerator.hydrology.HydrologyDensity;
import dev.freshgenerator.landform.LandformHeat;
import dev.freshgenerator.road.RoadNetwork;
import dev.freshgenerator.underground.FreshWorld;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import net.minecraft.world.level.levelgen.feature.foliageplacers.BushFoliagePlacer;
import net.minecraft.world.level.levelgen.feature.foliageplacers.PineFoliagePlacer;
import net.minecraft.world.level.levelgen.feature.stateproviders.SimpleStateProvider;
import net.minecraft.world.level.levelgen.feature.stateproviders.WeightedStateProvider;
import net.minecraft.world.level.levelgen.feature.trunkplacers.DarkOakTrunkPlacer;
import net.minecraft.world.level.levelgen.feature.trunkplacers.FancyTrunkPlacer;
import net.minecraft.world.level.levelgen.feature.trunkplacers.GiantTrunkPlacer;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Replaces a selected living tree after selectors and placement modifiers have made their
 * decision. Unsupported providers and custom tree architectures continue through vanilla. */
public final class DynamicTreeWorldgen {
    private DynamicTreeWorldgen() { }
    private static final WoodFamily[] FAMILIES=WoodFamily.values();
    private static final int NONE=Integer.MIN_VALUE, GROUND=Integer.MIN_VALUE+1;
    private static final int REACH=14, SIDE=29;

    public static TreeSpecies identify(TreeFeature feature,String biome) {
        if(!(feature.trunkProvider().value() instanceof SimpleStateProvider trunk))return null;
        if(!feature.trunkPlacer().getClass().getPackageName().equals("net.minecraft.world.level.levelgen.feature.trunkplacers")
                || !feature.foliagePlacer().getClass().getPackageName().equals("net.minecraft.world.level.levelgen.feature.foliageplacers"))return null;
        Block log=trunk.state().getBlock(); var leaves=feature.foliageProvider().value();
        if(leaves instanceof SimpleStateProvider simple)return identifyPair(log,simple.state().getBlock(),feature,biome);
        if(leaves instanceof WeightedStateProvider palette) {
            TreeSpecies selected=null;
            for(var entry:palette.weightedList().unwrap()) {
                TreeSpecies row=identifyPair(log,entry.value().getBlock(),feature,biome);
                if(row==null || selected!=null && row!=selected)return null;
                selected=row;
            }
            return selected;
        }
        return null;
    }
    private static TreeSpecies identifyPair(Block log,Block leaves,TreeFeature feature,String biome) {
        if(log==Blocks.OAK_LOG && (leaves==Blocks.AZALEA_LEAVES || leaves==Blocks.FLOWERING_AZALEA_LEAVES))return TreeSpecies.AZALEA;
        if(log==Blocks.POPLAR_LOG && (leaves==Blocks.YELLOW_POPLAR_LEAVES || leaves==Blocks.ORANGE_POPLAR_LEAVES
                || leaves==Blocks.RED_POPLAR_LEAVES))return TreeSpecies.POPLAR;
        if(log==Blocks.JUNGLE_LOG && leaves==Blocks.OAK_LEAVES && feature.foliagePlacer() instanceof BushFoliagePlacer)return TreeSpecies.JUNGLE;
        for(var family:FAMILIES)if(log==family.log(false) && leaves==family.leaves()) {
            if(family==WoodFamily.SPRUCE && (feature.foliagePlacer() instanceof PineFoliagePlacer
                    || biome.equals("minecraft:old_growth_pine_taiga")))return TreeSpecies.PINE;
            return TreeSpecies.valueOf(family.name());
        }
        return null;
    }
    /** null delegates to the unmodified native feature, false is an ordinary rejected candidate. */
    public static Boolean selected(WorldGenLevel level,ChunkGenerator generator,BlockPos origin,TreeFeature feature) {
        if(!dev.freshgenerator.underground.FreshWorldSettings.supportsLivingTrees(level,generator))return null;
        String biome=biome(level,origin); TreeSpecies s=identify(feature,biome);
        if(s==null)return null;
        boolean bush=feature.foliagePlacer() instanceof BushFoliagePlacer;
        boolean giant=feature.trunkPlacer() instanceof GiantTrunkPlacer;
        boolean matureCanopy=giant || feature.trunkPlacer() instanceof DarkOakTrunkPlacer
                || feature.trunkPlacer() instanceof FancyTrunkPlacer;
        return place(level,generator,origin,s,false,bush?5:TreeGrowthSolver.MAX_AGE,bush,giant,matureCanopy,biome);
    }
    public static boolean placeSpecies(WorldGenLevel level,BlockPos origin,TreeSpecies species,boolean forced) {
        return placeSpecies(level,origin,species,forced,TreeGrowthSolver.MAX_AGE);
    }
    public static boolean placeSpecies(WorldGenLevel level,BlockPos origin,TreeSpecies species,boolean forced,int pulseBudget) {
        if(pulseBudget<1 || pulseBudget>TreeGrowthSolver.MAX_AGE)throw new IllegalArgumentException("Invalid tree pulse budget");
        var generator=level.getLevel().getChunkSource().getGenerator();
        if(!dev.freshgenerator.underground.FreshWorldSettings.supportsLivingTrees(level,generator))return false;
        return place(level,generator,origin,species,forced,pulseBudget,species==TreeSpecies.JUNGLE && pulseBudget<=5,false,false,biome(level,origin));
    }
    static String biome(WorldGenLevel level,BlockPos p) {
        return level.getBiome(p).unwrapKey().map(key->key.identifier().toString()).orElse("");
    }
    private static TreeSiteForces understory(TreeSiteForces f) {
        var s=f.site();
        return TreeSiteForces.of(new TreeSiteForces.Site(s.seed(),s.x(),s.y(),s.z(),s.biome(),s.gx(),s.gz(),s.convexity(),
                s.temperature(),s.moisture(),s.snowMargin(),s.wetDistance(),s.aboveWater(),s.aquifer(),s.competition(),
                s.exposure(),s.edgeLightX(),s.edgeLightZ(),s.toWaterX(),s.toWaterZ(),Math.min(.09,s.cohort()),s.stand(),
                s.windGx(),s.windGz()),
                false,f.heightScale());
    }
    /** Safe terrain-read gate in MC 26.4: WorldGenRegion.hasChunk returns true out to radius 8 (STRUCTURE_STARTS),
     * whereas TERRAIN is only guaranteed within writeRadius (the write zone of WorldGenRegion / DhLitWorldGenRegion). */
    public static boolean canReadTerrain(WorldGenLevel level, int cx, int cz) {
        if (level instanceof net.minecraft.server.level.WorldGenRegion region) {
            return region.isWithinWriteZone(new BlockPos(cx << 4, 0, cz << 4));
        }
        return level.hasChunk(cx, cz);
    }

    public static boolean canReadTerrain(WorldGenLevel level, BlockPos pos) {
        if (level instanceof net.minecraft.server.level.WorldGenRegion region) {
            return region.isWithinWriteZone(pos);
        }
        return level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4);
    }

    static boolean roadBlocked(WorldGenLevel level, BlockPos p) {
        var gen = level.getLevel().getChunkSource().getGenerator();
        if (!(gen instanceof NoiseBasedChunkGenerator noise)) return false;
        int x = p.getX(), z = p.getZ(), cx = x >> 4, cz = z >> 4;
        int[] mask = roads(level.getLevel(), noise, cx, cz);
        if (mask == NO_ROAD) return false;
        int v = mask[(z & 15) * 16 + (x & 15)];
        return v != NONE;
    }

    private static boolean place(WorldGenLevel level,ChunkGenerator generator,BlockPos initial,TreeSpecies species,
                                 boolean forced,int budget,boolean bush,boolean giant,boolean matureCanopy,String biome) {
        if(!canReadTerrain(level,initial) || !level.ensureCanWrite(initial) || biome.equals("freshgenerator:salt_flat")
                || biome.equals("freshgenerator:volcanic_field"))return false;
        BlockPos origin=initial;
        // WG heightmaps may start a mangrove at the water's surface. Follow shallow water to its bed.
        if(species==TreeSpecies.MANGROVE) {
            for(int i=0;i<4 && level.getBlockState(origin.below()).is(Blocks.WATER);i++)origin=origin.below();
            if(level.getBlockState(origin.below()).is(Blocks.WATER))return false;
        }
        // In snowy groves/taigas (especially minecraft:grove), vanilla places trees onto snowpack over dirt/stone.
        // Root cleanly through thin snowpack onto non-glacial soil beneath, while strictly keeping trees off glacier ice.
        BlockState originalSoil=level.getBlockState(origin.below());
        BlockState soil=originalSoil;
        boolean convertedSnow=false;
        if((soil.is(Blocks.SNOW_BLOCK) || soil.is(Blocks.POWDER_SNOW))
                && (species==TreeSpecies.SPRUCE || species==TreeSpecies.PINE || species==TreeSpecies.BIRCH)) {
            BlockPos probe=origin.below();
            int snowDepth=0;
            while(snowDepth<4 && (level.getBlockState(probe).is(Blocks.SNOW_BLOCK) || level.getBlockState(probe).is(Blocks.POWDER_SNOW))) {
                probe=probe.below(); snowDepth++;
            }
            BlockState bed=level.getBlockState(probe);
            if(snowDepth<4 && !bed.is(Blocks.ICE) && !bed.is(Blocks.PACKED_ICE) && !bed.is(Blocks.BLUE_ICE)
                    && (DynamicRootySoilBlock.Substrate.from(bed)!=null || bed.is(Blocks.STONE) || bed.is(Blocks.ANDESITE) || bed.is(Blocks.TUFF))) {
                BlockPos rootBase=origin.below();
                if(level.ensureCanWrite(rootBase)) {
                    boolean glacier=false;
                    for(int g=1;g<=4;g++) {
                        BlockState gs=level.getBlockState(probe.below(g));
                        if(gs.is(Blocks.PACKED_ICE) || gs.is(Blocks.BLUE_ICE)) { glacier=true; break; }
                    }
                    if(!glacier) {
                        soil=Blocks.DIRT.defaultBlockState();
                        convertedSnow=true;
                    }
                }
            }
        }
        if(DynamicRootySoilBlock.Substrate.from(soil)==null || LandformHeat.hot(level.getLevel(),generator,origin))return false;
        if(!level.ensureCanWrite(origin.below()))return false;
        // Worldgen trees always obey ForestStandModel interiority and never force player 2x2 plantedGroup height walls.
        var site=TreeSiteSampler.sample(level,origin,species,false);
        if(site==null)return false;
        if(!forced && species!=TreeSpecies.AZALEA) {
            TreeSpecies recruited=site.recruit(species);
            if(recruited==null)return false;
            if(!species.family().equals(recruited.family()))giant=false;
            species=recruited;
        }
        var worldCfg=dev.freshgenerator.underground.FreshWorldSettings.of(level);
        if(worldCfg.speciesPopulationPercent(species)<=0) {
            return false;
        }
        if(!forced && !worldCfg.retainsSpeciesAt(species,level.getSeed(),origin.getX(),origin.getZ())) {
            return false;
        }
        bush=bush && species==TreeSpecies.JUNGLE;
        if(bush)site=understory(site);
        TreeCorridor guard=new TreeCorridor(level,generator instanceof NoiseBasedChunkGenerator nb ? nb : null,origin);
        if(!guard.allows(origin) || !guard.allows(origin.below()))return false;
        long seed=LiveTreeGrowthRuntime.individualSeed(level.getSeed(),origin,species);
        var growth=initialGrowth(level,origin,species,site,biome,seed,forced,bush,giant,matureCanopy);
        int pulses=growth.pulses();
        boolean gapSapling=growth.sapling();
        if(convertedSnow)level.setBlock(origin.below(),Blocks.DIRT.defaultBlockState(),Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE);
        // Established worldgen trees lock at stage 15 so neighbour shade after chunk decoration
        // never replays and strips their crowns; young gapSapling recruits and player saplings grow live.
        boolean lockMature=!gapSapling;
        int targetPulses=Math.min(budget,pulses);
        var graph=LiveTreeGrowthRuntime.place(level,origin,species,site,targetPulses,guard,lockMature,!forced && lockMature && targetPulses>=12);
        if(graph==null) {
            if(convertedSnow)level.setBlock(origin.below(),originalSoil,Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE);
            return false;
        }
        TreeCrownDecor.decorate(level,origin,species,site,graph,seed,guard);
        UndergroundRootSolver.grow(level,generator,origin,species,site,graph,seed,guard);
        return true;
    }
    private record InitialGrowth(int pulses,boolean sapling) {}
    private static InitialGrowth initialGrowth(WorldGenLevel level,BlockPos origin,TreeSpecies species,
            TreeSiteForces site,String biome,long seed,boolean forced,boolean bush,boolean giant,boolean matureCanopy){
        double variety=(GradientNoise.mix(seed^0x636f686f7274L)>>>11)*0x1.0p-53;
        double youthRoll=(GradientNoise.mix(seed^0x5A91_17D3L)>>>11)*0x1.0p-53;
        double cohort=site.site().cohort();
        var stand=site.stand();
        double interior=stand.interiority();
        var habitat=dev.freshgenerator.core.ForestHabitat.forBiome(biome);
        boolean closedForest=biome.equals("freshgenerator:monsoon_forest")
                || (habitat!=null && !habitat.open() && habitat!=dev.freshgenerator.core.ForestHabitat.MANGROVE);
        double gap=dev.freshgenerator.core.ForestStandModel.canopyGap(level.getSeed(),origin.getX(),origin.getZ(),interior);
        // Natural recruitment of young saplings & twiggy sprouts ("подрост / деревья-сучки"):
        // rich inside closed-forest canopy gaps, understory, and closed-forest outer edges; rare in open groves/plains.
        boolean gapSapling=!forced && !bush && !giant && species!=TreeSpecies.AZALEA
                && (closedForest
                ? ((gap>0.62 && youthRoll<0.48)
                    || (stand.stratum()==dev.freshgenerator.core.ForestStandModel.CanopyStratum.UNDERSTORY && youthRoll<0.52)
                    || (interior<0.36 && youthRoll<0.14))
                : (habitat==dev.freshgenerator.core.ForestHabitat.OPEN_GROVE && youthRoll<0.08));
        int pulses;
        if(gapSapling) {
            pulses=Math.clamp(2+(int)Math.round(4*variety),2,6);
        } else if(!closedForest) {
            // Open biomes (cherry_grove, plains oaks, sparse_jungle, savanna, mangrove) realize full open-grown crowns.
            pulses=Math.clamp((int)Math.round(24+8*cohort+4*variety),22,36);
        } else if(giant || stand.stratum()==dev.freshgenerator.core.ForestStandModel.CanopyStratum.EMERGENT) {
            double edgeRamp=Math.clamp((interior-0.25)/0.55,0.0,1.0);
            pulses=Math.clamp((int)Math.round(22+10*edgeRamp+3*cohort+2*variety),22,36);
        } else if(matureCanopy && stand.stratum()!=dev.freshgenerator.core.ForestStandModel.CanopyStratum.UNDERSTORY
                && stand.stratum()!=dev.freshgenerator.core.ForestStandModel.CanopyStratum.SUBCANOPY) {
            pulses=Math.clamp((int)Math.round(23+8*cohort+5*variety),21,36);
        } else {
            pulses=switch(stand.stage()) {
                case OLD_GROWTH -> switch(stand.stratum()) {
                    case UNDERSTORY -> Math.clamp((int)Math.round(18+6*cohort+4*variety),18,28);
                    case SUBCANOPY -> Math.clamp((int)Math.round(22+7*cohort+4*variety),22,33);
                    default -> Math.clamp((int)Math.round(26+6*cohort+4*variety),24,36);
                };
                case UNDERSTORY_REINITIATION -> switch(stand.stratum()) {
                    case UNDERSTORY -> Math.clamp((int)Math.round(18+6*cohort+4*variety),18,28);
                    case SUBCANOPY -> Math.clamp((int)Math.round(21+8*cohort+4*variety),21,32);
                    default -> Math.clamp((int)Math.round(23+9*cohort+4*variety),22,36);
                };
                case STEM_EXCLUSION -> Math.clamp((int)Math.round(21+10*cohort+5*variety),20,36);
                case INITIATION -> Math.clamp((int)Math.round(19+9*cohort+4*variety),18,32);
            };
        }
        if(giant && interior>=0.65)pulses=Math.max(pulses,32+(int)Math.round(4*variety));
        if(bush)pulses=3+(int)(3*variety);
        return new InitialGrowth(pulses,gapSapling);
    }

    /** Predict a whole support skeleton before decorating either side of a chunk edge.
     * This never reads unfinished chunks. Final growth still checks actual terrain, fluid,
     * roads and building footprints and may bend around them or reject the whole tree. */
    public static TreeVoxelGraph proposal(WorldGenLevel level,BlockPos origin,String biome,TreeFeature feature){
        return proposal(level,origin,biome,feature,null);
    }

    public static TreeVoxelGraph proposalCave(WorldGenLevel level,BlockPos origin,String biome,TreeFeature feature,
                                              java.util.function.IntBinaryOperator floorAt){
        return proposal(level,origin,biome,feature,floorAt);
    }

    private static TreeVoxelGraph proposal(WorldGenLevel level,BlockPos origin,String biome,TreeFeature feature,
                                           java.util.function.IntBinaryOperator caveFloor){
        TreeSpecies nativeSpecies=identify(feature,biome);
        if(nativeSpecies==null)return null;
        var site=caveFloor!=null
                ? TreeSiteSampler.forecastCave(level,origin,nativeSpecies,biome,caveFloor)
                : TreeSiteSampler.forecast(level,origin,nativeSpecies,biome);
        var species=nativeSpecies==TreeSpecies.AZALEA?nativeSpecies:site.recruit(nativeSpecies);
        if(species==null)return null;
        var settings=dev.freshgenerator.underground.FreshWorldSettings.of(level);
        if(!settings.retainsSpeciesAt(species,level.getSeed(),origin.getX(),origin.getZ()))return null;
        boolean bush=feature.foliagePlacer() instanceof BushFoliagePlacer && species==TreeSpecies.JUNGLE;
        boolean giant=feature.trunkPlacer() instanceof GiantTrunkPlacer && species.family().equals(nativeSpecies.family());
        boolean mature=feature.trunkPlacer() instanceof GiantTrunkPlacer || feature.trunkPlacer() instanceof DarkOakTrunkPlacer
                || feature.trunkPlacer() instanceof FancyTrunkPlacer;
        if(bush)site=understory(site);
        long seed=LiveTreeGrowthRuntime.individualSeed(level.getSeed(),origin,species);
        int budget=bush?5:TreeGrowthSolver.MAX_AGE;
        var growth=initialGrowth(level,origin,species,site,biome,seed,false,bush,giant,mature);
        return new TreeGrowthSolver(species,site,seed).growSkeletonTo(Math.min(budget,growth.pulses()));
    }

    /** Only integer masks are cached. RandomState is a weak identity so worker caches never retain a world.
     * The real painted road and footprint of its plan are protected even across a chunk boundary. */
    private static final int[] NO_ROAD=new int[256];
    static { Arrays.fill(NO_ROAD,NONE); }
    private static final class RoadCache {
        WeakReference<RandomState> state=new WeakReference<>(null);
        final HashMap<Long,int[]> chunks=new HashMap<>();
        WeakReference<WorldGenRegion> pieceRegion=new WeakReference<>(null);
        int pieceCenterX=Integer.MIN_VALUE, pieceCenterZ=Integer.MIN_VALUE;
        List<PieceGuard> regionPieces=List.of();
        void reset() {
            state=new WeakReference<>(null);
            chunks.clear();
            pieceRegion=new WeakReference<>(null);
            pieceCenterX=Integer.MIN_VALUE;
            pieceCenterZ=Integer.MIN_VALUE;
            regionPieces=List.of();
        }
    }
    private record PieceGuard(BoundingBox box, boolean building, boolean mineshaft) {}
    private static final java.util.WeakHashMap<Thread,RoadCache> ROAD_CACHES=new java.util.WeakHashMap<>();
    private static final ThreadLocal<RoadCache> roadsByWorker=ThreadLocal.withInitial(()->{
        RoadCache c=new RoadCache();
        synchronized(ROAD_CACHES) { ROAD_CACHES.put(Thread.currentThread(),c); }
        return c;
    });
    public static void clearOnStop() {
        synchronized(ROAD_CACHES) {
            for(RoadCache c:ROAD_CACHES.values()) if(c!=null) c.reset();
            ROAD_CACHES.clear();
        }
        roadsByWorker.remove();
    }

    /** Lock-free read of surface structure pieces overlapping a WorldGenRegion's write zone (cached per region+chunk).
     * STRUCTURE_STARTS and STRUCTURE_REFERENCES are complete across the full 17x17 region before any feature runs,
     * so village decor trees placed during SURFACE_STRUCTURES also see houses/streets that have not placed blocks yet. */
    private static List<PieceGuard> regionPieces(WorldGenLevel level, BlockPos origin) {
        if(!(level instanceof WorldGenRegion region) || !region.getLevel().structureManager().shouldGenerateStructures())
            return List.of();
        ChunkPos center=dev.freshgenerator.village.VillageTerrainPlan.isDistantHorizonsRegion(region)
                ? new ChunkPos(origin.getX() >> 4, origin.getZ() >> 4) : region.getCenter();
        RoadCache cache=roadsByWorker.get();
        if(cache.pieceRegion.get()==region && cache.pieceCenterX==center.x() && cache.pieceCenterZ==center.z())
            return cache.regionPieces;
        int minX=(center.x()-1)<<4, maxX=((center.x()+1)<<4)+15;
        int minZ=(center.z()-1)<<4, maxZ=((center.z()+1)<<4)+15;
        Set<StructureStart> starts=null;
        for(int cx=center.x()-1;cx<=center.x()+1;cx++) {
            for(int cz=center.z()-1;cz<=center.z()+1;cz++) {
                ChunkAccess chunk=region.getChunk(cx,cz,ChunkStatus.STRUCTURE_REFERENCES,false);
                if(chunk==null)continue;
                Map<Structure,it.unimi.dsi.fastutil.longs.LongSet> refs=chunk.getAllReferences();
                if(refs.isEmpty())continue;
                for(var entry:refs.entrySet()) {
                    Structure structure=entry.getKey();
                    for(long packed:entry.getValue()) {
                        int sx=ChunkPos.getX(packed), sz=ChunkPos.getZ(packed);
                        if(Math.abs(sx-center.x())>8 || Math.abs(sz-center.z())>8)continue;
                        ChunkAccess startChunk=region.getChunk(sx,sz,ChunkStatus.STRUCTURE_STARTS,false);
                        if(startChunk==null)continue;
                        StructureStart start=startChunk.getStartForStructure(structure);
                        if(start==null || start.getPieces().isEmpty())continue;
                        if(starts==null)starts=new HashSet<>();
                        starts.add(start);
                    }
                }
            }
        }
        List<PieceGuard> out=List.of();
        if(starts!=null) {
            List<PieceGuard> list=new ArrayList<>();
            for(StructureStart start:starts) {
                BoundingBox sbb=start.getBoundingBox();
                if(sbb.maxX()<minX-2 || sbb.minX()>maxX+2 || sbb.maxZ()<minZ-2 || sbb.minZ()>maxZ+2)continue;
                for(StructurePiece piece:start.getPieces()) {
                    BoundingBox bb=piece.getBoundingBox();
                    // Skip 1x1 FeaturePoolElement markers (such as decorative village trees themselves).
                    if(bb.getXSpan()<=1 && bb.getZSpan()<=1)continue;
                    if(bb.maxX()<minX-2 || bb.minX()>maxX+2 || bb.maxZ()<minZ-2 || bb.minZ()>maxZ+2)continue;
                    boolean terrainMatching=piece instanceof PoolElementStructurePiece pool
                            && pool.getElement().getProjection()==StructureTemplatePool.Projection.TERRAIN_MATCHING;
                    boolean building=!terrainMatching && bb.getYSpan()>=2;
                    list.add(new PieceGuard(bb,building,
                            start.getStructure() instanceof net.minecraft.world.level.levelgen.structure.structures.MineshaftStructure));
                }
            }
            if(!list.isEmpty())out=list;
        }
        cache.pieceRegion=new WeakReference<>(region);
        cache.pieceCenterX=center.x();
        cache.pieceCenterZ=center.z();
        cache.regionPieces=out;
        return out;
    }

    /** A vanilla vegetation patch can run from a neighbouring chunk before or after a shaft.
     * Reserve only the column of the actual passage and its floor and ceiling. Other
     * columns of the same patch remain eligible, including beside the piece's side walls. */
    public static boolean mineShaftReserved(WorldGenLevel level, BlockPos p, int depth) {
        for (PieceGuard g : regionPieces(level, p)) {
            if (g.mineshaft() && overlapsShaft(g.box(), p, depth)) return true;
        }
        return false;
    }

    static boolean overlapsShaft(BoundingBox box, BlockPos p, int depth) {
        int reach = Math.max(1, depth - 1);
        return p.getX() >= box.minX() && p.getX() <= box.maxX()
                && p.getZ() >= box.minZ() && p.getZ() <= box.maxZ()
                && p.getY() + reach >= box.minY() && p.getY() - reach <= box.maxY();
    }

    static boolean structureBlocked(WorldGenLevel level, BlockPos p) {
        List<PieceGuard> pieces=regionPieces(level, p);
        if(pieces.isEmpty())return false;
        int x=p.getX(), y=p.getY(), z=p.getZ();
        for(PieceGuard g:pieces) {
            BoundingBox bb=g.box();
            if(g.building()) {
                if(x>=bb.minX()-1 && x<=bb.maxX()+1 && z>=bb.minZ()-1 && z<=bb.maxZ()+1
                        && y>=bb.minY()-2 && y<=bb.maxY()+1)return true;
            } else {
                if(x>=bb.minX() && x<=bb.maxX() && z>=bb.minZ() && z<=bb.maxZ()
                        && y>=bb.minY()-4 && y<=bb.maxY()+4)return true;
            }
        }
        return false;
    }
    private static int[] roads(ServerLevel server,NoiseBasedChunkGenerator gen,int cx,int cz) {
        if(gen==null || !server.structureManager().shouldGenerateStructures() || RoadNetwork.isPlanning()
                || !dev.freshgenerator.underground.FreshWorldSettings.of(server).villageRoadsEnabled())return NO_ROAD;
        RandomState state=server.getChunkSource().randomState(); RoadCache cache=roadsByWorker.get();
        if(cache.state.get()!=state) { cache.chunks.clear();cache.state=new WeakReference<>(state); }
        long key=((long)cx<<32)^(cz&0xffffffffL);
        int[] found=cache.chunks.get(key); if(found!=null)return found;
        if(cache.chunks.size()>=128)cache.chunks.clear();
        HydroField field=HydrologyDensity.field(state,gen.generatorSettings().value());
        RoadNetwork network=field==null ? null : RoadNetwork.of(server,gen,state);
        int[] result=NO_ROAD;
        if(network!=null)for(var road:network.roadsAt(state,field,cx,cz)) {
            if(result==NO_ROAD)result=NO_ROAD.clone();
            int[] cells=result; int x0=cx<<4,z0=cz<<4;
            road.line().corridor(x0,z0,(x,z,ch,i,dist)->{int k=(z-z0)*16+x-x0;cells[k]=Math.max(cells[k],GROUND);});
            for(var bridge:road.line().bridges)for(int dz=0;dz<16;dz++)for(int dx=0;dx<16;dx++)
                if(bridge.contains(x0+dx,z0+dz))cells[dz*16+dx]=Math.max(cells[dz*16+dx],bridge.deck);
        }
        cache.chunks.put(key,result);
        return result;
    }
    private static final class TreeCorridor implements LocalTreeBuffer.ReadOnlyProtection {
        final WorldGenLevel level; final NoiseBasedChunkGenerator gen; final BlockPos origin;
        final int[] ceiling=new int[SIDE*SIDE]; final int[][] tiles=new int[9][];
        final List<BoundingBox> buildings; final List<BoundingBox> streets;
        TreeCorridor(WorldGenLevel level,NoiseBasedChunkGenerator gen,BlockPos origin) {
            this.level=level;this.gen=gen;this.origin=origin;Arrays.fill(ceiling,Integer.MAX_VALUE);
            List<PieceGuard> all=regionPieces(level, origin);
            List<BoundingBox> bList=null, sList=null;
            if(!all.isEmpty()) {
                int ox=origin.getX(), oy=origin.getY(), oz=origin.getZ();
                for(PieceGuard g:all) {
                    BoundingBox bb=g.box();
                    if(bb.maxX()<ox-REACH-1 || bb.minX()>ox+REACH+1 || bb.maxZ()<oz-REACH-1 || bb.minZ()>oz+REACH+1)continue;
                    if(bb.maxY()<oy-8 || bb.minY()>oy+40)continue;
                    if(g.building()) {
                        if(bList==null)bList=new ArrayList<>();
                        bList.add(bb);
                    } else {
                        // Protect village street corridors from encroaching roots/low limbs even across chunk borders.
                        if(sList==null)sList=new ArrayList<>();
                        sList.add(bb);
                    }
                }
            }
            this.buildings=bList==null ? List.of() : bList;
            this.streets=sList==null ? List.of() : sList;
        }
        @Override public boolean allows(BlockPos p) {
            int dx=p.getX()-origin.getX(),dz=p.getZ()-origin.getZ();
            if(Math.abs(dx)>REACH || Math.abs(dz)>REACH || !level.isInsideBuildHeight(p))return false;
            if(!buildings.isEmpty()) {
                int x=p.getX(), y=p.getY(), z=p.getZ();
                for(int j=0,n=buildings.size();j<n;j++) {
                    BoundingBox bb=buildings.get(j);
                    if(x>=bb.minX()-1 && x<=bb.maxX()+1 && z>=bb.minZ()-1 && z<=bb.maxZ()+1
                            && y>=bb.minY()-2 && y<=bb.maxY()+1)return false;
                }
            }
            int i=(dz+REACH)*SIDE+dx+REACH;
            if(ceiling[i]==Integer.MAX_VALUE)ceiling[i]=ceiling(p);
            return p.getY()>ceiling[i];
        }
        private int ceiling(BlockPos p) {
            if(!canReadTerrain(level,p))return Integer.MAX_VALUE;
            int x=p.getX(),z=p.getZ(),cx=x>>4,cz=z>>4;
            int k=(cz-(origin.getZ()>>4)+1)*3+cx-(origin.getX()>>4)+1;
            if(tiles[k]==null)tiles[k]=roads(level.getLevel(),gen,cx,cz);
            int mask=tiles[k][(z&15)*16+(x&15)];
            boolean onStreet=false;
            if(!streets.isEmpty() && !(x==origin.getX() && z==origin.getZ())) {
                for(int j=0,n=streets.size();j<n;j++) {
                    BoundingBox bb=streets.get(j);
                    if(x>=bb.minX() && x<=bb.maxX() && z>=bb.minZ() && z<=bb.maxZ()) { onStreet=true; break; }
                }
            }
            int surface=Math.min(level.getMaxY()-1,Math.max(
                    level.getHeight(level instanceof ServerLevel ? Heightmap.Types.WORLD_SURFACE
                            : Heightmap.Types.WORLD_SURFACE_WG,x,z)-1,
                    p.getY()+2));
            if(mask!=NONE && mask!=GROUND)return mask+4;
            int limit=Math.max(level.getMinY(),Math.max(origin.getY()-16,surface-58));
            BlockPos.MutableBlockPos cursor=new BlockPos.MutableBlockPos();
            for(int y=surface;y>=limit;y--) {
                BlockState s=level.getBlockState(cursor.set(x,y,z));
                if(s.isAir() || s.getBlock() instanceof LeavesBlock || s.is(BlockTags.LOGS)
                        || s.canBeReplaced() || s.is(Blocks.WATER))continue;
                if(mask==GROUND || onStreet || s.is(Blocks.DIRT_PATH) || s.is(Blocks.FARMLAND) || s.is(BlockTags.PLANKS)
                        || s.is(BlockTags.SLABS) || s.is(BlockTags.STAIRS) || s.is(BlockTags.CROPS)
                        || s.is(BlockTags.WALLS) || s.is(BlockTags.FENCES) || s.is(BlockTags.DOORS)
                        || s.is(BlockTags.WOOL) || s.is(Blocks.COBBLESTONE) || s.is(Blocks.MOSSY_COBBLESTONE)
                        || s.is(Blocks.BRICKS))return y+4;
                return NONE;
            }
            return NONE;
        }
    }
}
