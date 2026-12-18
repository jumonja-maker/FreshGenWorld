package dev.freshgenerator.tree;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.Landforms;
import dev.freshgenerator.underground.FreshWorld;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.*;

/** Only a confirmed fallen form receives a decay clock. Standing burned snags have no clock or rootstock.
 * Every proposed node is checked before placement, so an obstacle does not leave half a log behind. */
public final class DynamicDeadwood {
    private DynamicDeadwood() { }
    private static final int FLAGS=Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE|Block.UPDATE_SUPPRESS_DROPS;
    private static final Direction[] FACES=Direction.values();
    private static final int NO_GROUND=Integer.MIN_VALUE;
    private static final class Part {
        int r; final boolean contact;
        int mask, age;
        Part(int r,boolean contact){this.r=r;this.contact=contact;this.mask=contact?1:0;}
    }
    private static final class Form {
        final WorldGenLevel level;final BlockPos origin; final WoodFamily family;
        final Map<BlockPos,Part> nodes=new LinkedHashMap<>();
        Form(WorldGenLevel level,BlockPos origin,WoodFamily family){this.level=level;this.origin=origin;this.family=family;}
        void add(BlockPos p,int radius,boolean contact){ nodes.put(p,new Part(radius,contact)); }
        void link(BlockPos p,BlockPos q) {
            for(Direction d:FACES)if(p.relative(d).equals(q)){
                nodes.get(p).mask|=1<<d.ordinal();nodes.get(q).mask|=1<<d.getOpposite().ordinal();return;
            }
            throw new IllegalArgumentException("Noncontiguous deadwood");
        }
        boolean available(BlockPos p) {
            return Math.abs(p.getX()-origin.getX())<=14 && Math.abs(p.getZ()-origin.getZ())<=14
                    && !level.isOutsideBuildHeight(p) && DynamicTreeWorldgen.canReadTerrain(level,p) && level.ensureCanWrite(p);
        }
        int ground(int x,int z,int reference,boolean fire) {
            var p=new BlockPos.MutableBlockPos();
            for(int y=Math.min(level.getMaxY()-1,reference+4);y>=Math.max(level.getMinY(),reference-7);y--) {
                p.set(x,y,z);
                if(!available(p))return NO_GROUND;
                var s=level.getBlockState(p);
                if(s.isAir()||s.is(BlockTags.LEAVES)||s.canBeReplaced() && s.getFluidState().isEmpty())continue;
                boolean natural=DynamicRootySoilBlock.Substrate.from(s)!=null || fire &&
                        (s.is(Blocks.BASALT)||s.is(Blocks.BLACKSTONE)||s.is(Blocks.TUFF)||s.is(Blocks.ANDESITE)||s.is(Blocks.STONE));
                return natural && s.isFaceSturdy(level,p,Direction.UP) ? y : NO_GROUND;
            }
            return NO_GROUND;
        }
        boolean flush(boolean burnt) {
            if(nodes.isEmpty())return false;
            // Resolve all attachment owners before the first write, including cross-chunk tips.
            var owners=new LinkedHashMap<BlockPos,net.minecraft.world.level.chunk.ChunkAccess>();
            var bark=burnt?WoodFamily.DARK_OAK:family;
            for(var e:nodes.entrySet()){
                var p=e.getKey(); if(!available(p) || DynamicTreeWorldgen.roadBlocked(level,p)
                        || DynamicTreeWorldgen.structureBlocked(level,p))return false;
                if(bark!=family){
                    var owner=DeadwoodDecay.chunk(level,p);
                    if(owner==null)return false;
                    owners.put(p,owner);
                }
                var s=level.getBlockState(p);
                if((!s.isAir()&&!s.canBeReplaced()) || !s.getFluidState().isEmpty() || s.is(BlockTags.LEAVES)
                        || s.hasBlockEntity()||s.is(BlockTags.SAPLINGS))return false;
                if(e.getValue().contact && !level.getBlockState(p.below()).isFaceSturdy(level,p.below(),Direction.UP))return false;
                for(var d:FACES){
                    var q=p.relative(d);
                    if(!DynamicTreeWorldgen.canReadTerrain(level,q))return false;
                    var n=level.getBlockState(q);
                    if(n.getBlock() instanceof DynamicBranchBlock || n.getBlock() instanceof DynamicRootySoilBlock
                            || n.is(BlockTags.LOGS) || n.is(Blocks.DIRT_PATH) || n.is(Blocks.FARMLAND))return false;
                }
            }
            var undo=new LinkedHashMap<BlockPos,BlockState>();
            for(var e:nodes.entrySet()){
                var p=e.getKey();var n=e.getValue();
                // Thin fallen-log tips (r <= 3) stay on centered branch geometry with DOWN sleeve instead of flat root_core
                // (Y = 0..2r+1), preventing a 1 px vertical gap against the adjacent horizontal branch segment (Y = 6..10).
                var block=(n.contact && n.r>=4)?TreeBlocks.root(bark):TreeBlocks.branch(bark,false);
                var old=level.getBlockState(p);
                if(!level.setBlock(p,block.nodeState(n.r,false,n.mask),FLAGS)){
                    for(var prev:undo.entrySet())level.setBlock(prev.getKey(),prev.getValue(),FLAGS);
                    return false;
                }
                undo.putIfAbsent(p,old);
                if(old.getBlock() instanceof DoublePlantBlock && old.hasProperty(DoublePlantBlock.HALF)) {
                    BlockPos partner=old.getValue(DoublePlantBlock.HALF)==DoubleBlockHalf.LOWER ? p.above() : p.below();
                    if(!nodes.containsKey(partner) && available(partner)) {
                        BlockState ps=level.getBlockState(partner);
                        if(ps.is(old.getBlock())) {
                            undo.putIfAbsent(partner,ps);
                            level.setBlock(partner,ps.getFluidState().createLegacyBlock(),FLAGS);
                        }
                    }
                }
                if(old.is(Blocks.SNOW) || old.is(Blocks.SNOW_BLOCK)) {
                    BlockPos below=p.below();
                    if(!nodes.containsKey(below) && available(below)) {
                        BlockState under=level.getBlockState(below);
                        if(under.is(Blocks.GRASS_BLOCK) && under.getValue(BlockStateProperties.SNOWY)) {
                            undo.putIfAbsent(below,under);
                            level.setBlock(below,under.setValue(BlockStateProperties.SNOWY,false),FLAGS);
                        }
                    }
                }
            }
            // Commit provenance only after every node succeeded. A genuine dark oak needs no record.
            owners.forEach((p,chunk)->CharredWood.update(chunk,p,family));
            return true;
        }
    }
    private static long seed(WorldGenLevel l,BlockPos p,long salt){return GradientNoise.mix(l.getSeed()^p.asLong()^salt);}
    /** In particular a patch of grass, bamboo or a selector containing a giant mushroom does not become a burned trunk. */
    public static boolean allTrees(Feature feature) {
        if(feature instanceof TreeFeature || feature instanceof FallenTreeFeature)return true;
        if(!(feature instanceof RandomSelectorFeature || feature instanceof SimpleRandomSelectorFeature))return false;
        var children=feature.getSubFeatures().iterator();
        if(!children.hasNext())return false;
        while(children.hasNext())if(!allTrees(children.next().value()))return false;
        return true;
    }
    /** Use the actual tree candidate and its weighted alternatives. The independent stream
     * must not advance the placement RNG for subsequent features in this chunk. */
    public static WoodFamily timber(Feature candidate,WorldGenLevel level,BlockPos at) {
        var random=RandomSource.create(seed(level,at,0x4275726e74576f6fL));
        while(true){
            if(candidate instanceof RandomSelectorFeature selector){
                var choice=selector.defaultFeature();
                for(var option:selector.features())if(random.nextFloat()<option.chance()){
                    choice=option.feature();
                    break;
                }
                candidate=choice.value().feature().value();
            }else if(candidate instanceof SimpleRandomSelectorFeature selector){
                var choices=selector.features();
                if(choices.size()==0)return null;
                candidate=choices.get(random.nextInt(choices.size())).value().feature().value();
            }else break;
        }
        if(candidate instanceof TreeFeature tree){
            var species=DynamicTreeWorldgen.identify(tree,DynamicTreeWorldgen.biome(level,at));
            return species==null?null:WoodFamily.of(species);
        }
        if(candidate instanceof FallenTreeFeature fallen)
            return familyOf(fallen.trunkProvider().value().getState(level,random,at));
        return null;
    }
    private static WoodFamily familyOf(BlockState state){
        for(var f:WoodFamily.values())if(f!=WoodFamily.AZALEA && state.is(f.log(false)))return f;
        return null;
    }
    public static boolean snag(WorldGenLevel l,BlockPos at,WoodFamily family) {
        var f=new Form(l,at,family);long seed=seed(l,at,0x536e6167L);
        int g=f.ground(at.getX(),at.getZ(),at.getY(),true);if(g==NO_GROUND)return false;
        var foot=new BlockPos(at.getX(),g+1,at.getZ());
        int height=3+(int)(GradientNoise.unit(seed,1,3)*4);f.add(foot,6,true);
        for(int i=1;i<height;i++){
            var p=foot.above(i);f.add(p,Math.max(2,6-i),false);f.link(p.below(),p);
        }
        int armLevel=1+(int)(GradientNoise.unit(seed,1,7)*(height-2));
        Direction arm=FACES[2+(int)(GradientNoise.unit(seed,1,6)*4)];
        var p=foot.above(armLevel);f.add(p.relative(arm),2,false);f.link(p,p.relative(arm));
        if(height>=5){var q=foot.above(height-2);var side=arm.getClockWise();f.add(q.relative(side),1,false);f.link(q,q.relative(side));}
        return f.flush(true);
    }
    public static boolean impact(WorldGenLevel l,BlockPos at,List<Object> sites,WoodFamily family) {
        Landforms.Crater best=null;double distance=Double.POSITIVE_INFINITY;
        for(Object s:sites) if(s instanceof Landforms.Crater c && c.age==Landforms.Age.FRESH){
            double r=Math.hypot(at.getX()-c.x,at.getZ()-c.z)/c.radius;
            if(r>=1.1 && r<3 && r<distance){distance=r;best=c;}
        }
        if(best==null)return false;
        long seed=seed(l,at,0x496d70616374L);
        return fallen(l,at,family,4+(int)(GradientNoise.unit(seed,0,1)*4),
                Math.atan2(at.getZ()-best.z,at.getX()-best.x),seed,false);
    }
    /** null preserves native behavior for other worlds and modded wood providers. */
    public static Boolean nativeFallen(FallenTreeFeature feature,WorldGenLevel l,ChunkGenerator gen,BlockPos at) {
        if(!dev.freshgenerator.underground.FreshWorldSettings.supportsLivingTrees(l,gen))return null;
        long seed=seed(l,at,0x46616c6c656eL);
        var random=RandomSource.create(seed);
        var state=feature.trunkProvider().value().getState(l,random,at);
        WoodFamily family=familyOf(state);
        if(family==null)return null;
        var sp=dev.freshgenerator.core.tree.TreeSpecies.valueOf(family.name());
        if(!dev.freshgenerator.underground.FreshWorldSettings.of(l).retainsSpeciesAt(sp,l.getSeed(),at.getX(),at.getZ()))return false;
        // Bias fallen trunks near cardinal axes (±18 deg) so deadwood lies straight instead of zigzagging 90-degree stairs on flat grass.
        double axis = random.nextInt(4) * (Math.PI * 0.5);
        double angle = axis + (random.nextDouble() - 0.5) * 0.55;
        return fallen(l,at,family,Math.clamp(feature.logLength().sample(random),3,15),angle,seed,true);
    }
    private static boolean fallen(WorldGenLevel l,BlockPos at,WoodFamily family,int length,double angle,long seed,boolean stump) {
        var f=new Form(l,at,family); double vx=Math.cos(angle),vz=Math.sin(angle),share=Math.abs(vx)/(Math.abs(vx)+Math.abs(vz));
        int sx=vx<0?-1:1,sz=vz<0?-1:1, first=stump?2:0;
        int[] xx=new int[length],zz=new int[length],g=new int[length];
        int gh=f.ground(at.getX(),at.getZ(),at.getY(),!stump);
        if(gh==NO_GROUND)return false;
        for(int i=0;i<length;i++){
            int t=first+i,nx=(int)Math.round(t*share);
            xx[i]=at.getX()+nx*sx;zz[i]=at.getZ()+(t-nx)*sz;
            if(Math.abs(nx)>14||Math.abs(t-nx)>14){length=i;break;}
            g[i]=f.ground(xx[i],zz[i],i==0?gh:g[i-1],!stump);
            if(g[i]==NO_GROUND)return false;
        }
        if(length<3 || Math.abs(g[length-1]-g[0])>.56*(length-1))return false;
        BlockPos prev=null;int gaps=0;
        for(int i=0;i<length;i++){
            double t=i/(double)(length-1);
            int y=1+(int)Math.round(g[0]+(g[length-1]-g[0])*t);
            int gap=y-1-g[i]; if(gap<0||gap>1 || (gap==1 && ++gaps>2))return false;
            if(gap==0)gaps=0;
            var p=new BlockPos(xx[i],y,zz[i]);int radius=(int)Math.round(6-4*t);
            boolean contact=gap==0&&(i==0 || i==length-1 || length>=8 && i==length/2);
            f.add(p,radius,contact);
            if(prev!=null){
                if(prev.getY()!=y){
                    var elbow=y>prev.getY()?prev.above():p.above();
                    f.add(elbow,radius,false);f.link(prev,elbow);f.link(elbow,p);
                }else f.link(prev,p);
            }
            prev=p;
        }
        if(stump){
            var foot=new BlockPos(at.getX(),gh+1,at.getZ());f.add(foot,6,true);
            if(GradientNoise.unit(seed,0,3)<.5){f.add(foot.above(),4,false);f.link(foot,foot.above());}
        }
        // Fresh impact debris begins at zero. Natural forest debris may already have
        // weathered in the local climate, with a single date of fall for the entire tree.
        var climate=stump?TreeSiteSampler.climate(l,at):null;
        if(stump) for(var part:f.nodes.values()){
            part.age=DeadwoodDecay.history(seed,climate,part.contact,part.r,family);
            part.r=DeadwoodDecay.weathered(part.r,part.contact && part.r>=4,0,part.age);
        }
        if(!f.flush(!stump))return false;
        f.nodes.forEach((p,part)->DeadwoodDecay.register(l,at,p,part.age));
        if(stump){
            // Nurse-log micro-ecology: shade mushrooms/moss/ferns tucked beside decaying segments,
            // plus a rare living sapling sprouting beside the trunk when the fall opened a sunlit sky gap.
            boolean sprouted=false;
            int[] spots=length>=6?new int[]{length/3,Math.min(length-2,(length*2)/3)}:new int[]{length/2};
            for(int k=0;k<spots.length;k++){
                int idx=spots[k];
                var log=f.nodes.get(new BlockPos(xx[idx],g[idx]+1,zz[idx]));
                if(log==null || log.age<DeadwoodDecay.COLONIZE
                        || climate.moisture()<-.20 || climate.temperature()<-.48)continue;
                if(GradientNoise.unit(seed,k,4)>=0.58)continue;
                int sideSign=((k&1)==0)?1:-1;
                var q=new BlockPos(xx[idx],g[idx]+1,zz[idx]).offset(sz*sideSign,0,-sx*sideSign);
                if(!f.available(q) || DynamicTreeWorldgen.roadBlocked(l,q) || DynamicTreeWorldgen.structureBlocked(l,q))continue;
                if(!l.getBlockState(q).isAir() || DynamicRootySoilBlock.Substrate.from(l.getBlockState(q.below()))==null)continue;
                double roll=GradientNoise.unit(seed,9+k*3,idx);
                if(!sprouted && roll<0.24 && family!=WoodFamily.MANGROVE && isSunlitGap(l,q)){
                    var sapling=TreeSaplings.saplingBlock(family).defaultBlockState();
                    if(sapling.canSurvive(l,q)){
                        l.setBlock(q,sapling,FLAGS);
                        sprouted=true;
                        continue;
                    }
                }
                var decor=(roll<.42?Blocks.MOSS_CARPET:roll<.68?Blocks.FERN
                        :roll<.86?Blocks.BROWN_MUSHROOM:Blocks.RED_MUSHROOM).defaultBlockState();
                if(decor.canSurvive(l,q))l.setBlock(q,decor,FLAGS);
            }
        }
        return true;
    }
    private static boolean isSunlitGap(WorldGenLevel l,BlockPos q){
        int top=Math.min(l.getMaxY()-1,q.getY()+24);
        var m=new BlockPos.MutableBlockPos(q.getX(),q.getY()+1,q.getZ());
        for(int y=q.getY()+1;y<=top;y++){
            m.setY(y);
            var s=l.getBlockState(m);
            if(!s.isAir()&&(s.is(BlockTags.LEAVES)||s.is(BlockTags.LOGS)||s.isSolid()))return false;
        }
        return true;
    }
}
