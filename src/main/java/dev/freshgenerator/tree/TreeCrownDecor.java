package dev.freshgenerator.tree;

import dev.freshgenerator.core.ForestEcology;
import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.tree.*;
import java.util.Set;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.BlockItemStateProperties;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.CreakingHeartState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Decorations of a natural tree after its buffered write succeeds. Each position is checked
 * against the live tree, build limits, the feature write window and its road/structure guard. */
public final class TreeCrownDecor {
    private static final Direction[] HORIZONTAL={Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST};
    private static final Direction[] ENTRANCES={Direction.SOUTH,Direction.EAST};
    private static final int WRITE=Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE;
    private static final String MARK="freshgenerator_natural_nest";
    private final WorldGenLevel level;
    private final BlockPos base;
    private final TreeSpecies species;
    private final TreeVoxelGraph tree;
    private final long seed;
    private final LocalTreeBuffer.Protection protect;
    private final String biome;
    private final TreeEcotype ecotype;
    private final double maturity;

    private TreeCrownDecor(WorldGenLevel level,BlockPos base,TreeSpecies species,TreeSiteForces site,
                           TreeVoxelGraph tree,long seed,LocalTreeBuffer.Protection protect) {
        this.level=level;this.base=base;this.species=species;this.tree=tree;this.seed=seed;this.protect=protect;
        String key=site.site().biome();biome=key.substring(key.indexOf(':')+1);
        ecotype=site.ecotype(species);
        maturity=site.stand().maturity();
    }
    public static void decorate(WorldGenLevel level,BlockPos base,TreeSpecies species,TreeSiteForces site,
                                TreeVoxelGraph tree,long seed,LocalTreeBuffer.Protection protect){
        if(tree.size()==0)return;
        new TreeCrownDecor(level,base,species,site,tree,seed,protect).apply(site);
    }

    private boolean allowed(BlockPos p){
        return Math.abs(p.getX()-base.getX())<=TreeVoxelGraph.REACH && Math.abs(p.getZ()-base.getZ())<=TreeVoxelGraph.REACH
                && !level.isOutsideBuildHeight(p) && level.ensureCanWrite(p) && protect.allows(p);
    }
    private BlockPos wood(int i){return base.offset(tree.x(i),tree.y(i),tree.z(i));}
    private double unit(long salt){return (GradientNoise.mix(seed^salt)>>>11)*0x1.0p-53;}
    private double chance(BlockPos p,long salt){return unit(p.asLong()^salt);}
    private boolean empty(BlockPos p){return allowed(p)&&level.getBlockState(p).isAir();}
    private boolean add(BlockPos p,BlockState state){
        if(!empty(p) || !state.canSurvive(level,p))return false;
        // Carpet survival only checks for non-air. Even the thickest surface root
        // falls short of the block above. Check the actual support, including neighbouring trees.
        var below=level.getBlockState(p.below());
        return !(below.getBlock() instanceof DynamicSurfaceRootBlock) && !below.is(Blocks.MANGROVE_ROOTS)
                && level.setBlock(p,state,WRITE);
    }
    private boolean standing(BlockPos p){
        var block=level.getBlockState(p).getBlock();
        return block instanceof DynamicBranchBlock wood && !(wood instanceof DynamicSurfaceRootBlock)
                && wood.family()==WoodFamily.of(species);
    }
    private void apply(TreeSiteForces site){
        if(species==TreeSpecies.PALE_OAK && biome.equals("pale_garden") && unit(0x5A2FL)<.16) heart();
        double bees=nestChance(species,biome);
        if(bees>0 && unit(0x834F1L)<bees) nest();
        if(species==TreeSpecies.CHERRY) cherryPetals(site);
        if((species==TreeSpecies.SPRUCE || species==TreeSpecies.PINE) && (ecotype==TreeEcotype.OLD_GROWTH || maturity>=0.52)) podzol();
        if((species==TreeSpecies.OAK || species==TreeSpecies.DARK_OAK || species==TreeSpecies.BIRCH || species==TreeSpecies.PALE_OAK)
                && maturity>=0.55 && tree.size()>=14) broadleafHumus();
        if(species==TreeSpecies.MANGROVE) muddyRootFeet();
        if((ecotype==TreeEcotype.RIPARIAN || ecotype==TreeEcotype.WETLAND) && tree.size()>=12) riparianBankArmor();
        boolean jungle=species==TreeSpecies.JUNGLE, mangrove=species==TreeSpecies.MANGROVE;
        boolean pale=species==TreeSpecies.PALE_OAK;
        boolean swampWet=ecotype==TreeEcotype.WETLAND
                || biome.equals("swamp") || biome.equals("mire") || biome.equals("fen");
        boolean cloud=biome.equals("cloud_forest")
                && species!=TreeSpecies.CHERRY && species!=TreeSpecies.SPRUCE && species!=TreeSpecies.PINE;
        if(jungle || cloud || mangrove) trunkDress(jungle,cloud||mangrove);
        if(!jungle && !mangrove && !pale && !swampWet && !cloud)return;
        for(int i=0;i<tree.leafCount();i++){
            BlockPos p=base.offset(tree.leafX(i),tree.leafY(i),tree.leafZ(i));
            double select=chance(p,0x74B33L);
            if(select>=.16 || !level.getBlockState(p).is(BlockTags.LEAVES))continue;
            if(pale && select<.09 && level.getBlockState(p).is(Blocks.PALE_OAK_LEAVES)) mossBeard(p);
            else if(mangrove && select<.095 && level.getBlockState(p).is(Blocks.MANGROVE_LEAVES)){
                BlockPos q=p.below();
                if(empty(q.below()))add(q,MangrovePropaguleBlock.createNewHangingPropagule((int)(chance(p,0x533DA)*5)));
            } else if(!pale && select<(jungle?.135:mangrove?.16:.075) && solidCrownLeaf(i)) vine(p);
        }
    }

    /** A single fall at establishment, biased towards the exposed, flowering side.
     * Keep biome flower patches intact and count a deep column of leaves only once. */
    private void cherryPetals(TreeSiteForces site){
        if(tree.leafCount()<64)return;
        // Worldgen gap recruits also run tree decoration, then grow to stage 15 in ticks.
        // Do not deposit petals on their first, juvenile pass.
        var soil=level.getBlockState(base.below());
        if(!(soil.getBlock() instanceof DynamicRootySoilBlock) || soil.getValue(DynamicRootySoilBlock.STAGE)!=15)return;
        final int r=TreeVoxelGraph.REACH, side=2*r+1;
        byte[] roof=new byte[side*side]; // relative y <= TreeVoxelGraph.MAX_Y (63)
        for(int i=0;i<tree.leafCount();i++){
            int at=(tree.leafZ(i)+r)*side+tree.leafX(i)+r;
            roof[at]=(byte)Math.max(roof[at],tree.leafY(i));
        }
        for(int i=0;i<roof.length;i++){
            if(roof[i]<4)continue;
            int dx=i%side-r,dz=i/side-r;
            if(dx*dx+dz*dz<4)continue;
            BlockPos top=base.offset(dx,roof[i],dz);
            double patch=ForestEcology.noise(seed^0x29EC59L,dx/3.,dz/3.);
            double density=(.14+.25*patch)*Math.clamp(site.branchVigor(dx,dz),.35,1.3)
                    *(1-.55*site.competition());
            if(chance(top,0x4CE335L)>=density)continue;
            BlockPos p=petalLanding(level,base,tree,top);
            if(p==null)continue;
            int amount=1+(int)(chance(p,0x159A3L)*(patch>.16?3:2));
            add(p,Blocks.PINK_PETALS.defaultBlockState().setValue(FlowerBedBlock.AMOUNT,amount)
                    .setValue(FlowerBedBlock.FACING,HORIZONTAL[(int)(chance(p,0x22069L)*4)]));
        }
    }

    /** A competing crown or roof intercepts light. Only this cherry's own foliage
     * may intervene between the visible flowers and bare, dry, natural ground. */
    static BlockPos petalLanding(WorldGenLevel level,BlockPos base,TreeVoxelGraph tree,BlockPos top){
        if(!level.isInsideBuildHeight(top) || !DynamicTreeWorldgen.canReadTerrain(level,top))return null;
        var surface=level instanceof ServerLevel ? Heightmap.Types.WORLD_SURFACE : Heightmap.Types.WORLD_SURFACE_WG;
        if(level.getHeight(surface,top.getX(),top.getZ())>top.getY()+1)return null;
        int dx=top.getX()-base.getX(),dz=top.getZ()-base.getZ();
        var p=top.mutable();
        for(int y=top.getY();y>=Math.max(level.getMinY(),base.getY()-7);y--){
            p.setY(y);
            var state=level.getBlockState(p);
            if(state.is(Blocks.CHERRY_LEAVES) && state.getFluidState().isEmpty()
                    && tree.leafIndexAt(dx,y-base.getY(),dz)>=0)continue;
            if(y==top.getY())return null;
            if(state.isAir())continue;
            if((state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT)) && level.getBlockState(p.above()).isAir()
                    && state.isFaceSturdy(level,p,Direction.UP))return p.above();
            return null;
        }
        return null;
    }

    /** A later feature can replace the ground even below an already validated petal patch.
     * Check only this chunk at the end of decoration. findBlocks skips sections without
     * petals by palette. Finish the read before mutating the palette or the height map. */
    public static void finishPetals(WorldGenLevel level, net.minecraft.world.level.chunk.ChunkAccess chunk) {
        var loose = new java.util.ArrayList<BlockPos>();
        chunk.findBlocks(s -> s.is(Blocks.PINK_PETALS), (pos, state) -> {
            if (!state.canSurvive(level, pos)) loose.add(pos.immutable());
        });
        for (var pos : loose) {
            if (level.ensureCanWrite(pos) && level.getBlockState(pos).is(Blocks.PINK_PETALS))
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), WRITE);
        }
    }

    /** Vines only anchor to well-supported canopy leaves (distance <= 3 with >= 2 adjacent leaves), never lonely flecks. */
    private boolean solidCrownLeaf(int idx){
        if(tree.leafDistance(idx)>3)return false;
        int lx=tree.leafX(idx), ly=tree.leafY(idx), lz=tree.leafZ(idx);
        int adj=0;
        if(tree.leafIndexAt(lx+1,ly,lz)>=0)adj++;
        if(tree.leafIndexAt(lx-1,ly,lz)>=0)adj++;
        if(tree.leafIndexAt(lx,ly+1,lz)>=0)adj++;
        if(tree.leafIndexAt(lx,ly-1,lz)>=0)adj++;
        if(tree.leafIndexAt(lx,ly,lz+1)>=0)adj++;
        if(tree.leafIndexAt(lx,ly,lz-1)>=0)adj++;
        return adj>=2;
    }

    /** MC 26.4's pale_garden_vegetation selects pale_oak_creaking_checked with probability .1. */
    private void heart(){
        BlockPos best=null;double rank=100;
        for(int i=1;i<tree.size();i++){
            if(tree.y(i)<1 || tree.radius(i)<5 || tree.kind(i)!=TreeVoxelGraph.Kind.TRUNK || tree.connections(i)!=3)continue;
            BlockPos p=wood(i);
            // Strongly prefer y >= 2 and full-width r == 8..6 trunk segments so the 16x16 CreakingHeart sits naturally flush.
            double score=(tree.y(i)>=2 ? 0.0 : 20.0)
                    +(tree.radius(i)>=8 ? 0.0 : (tree.radius(i)>=6 ? 5.0 : 12.0))
                    +chance(p,0x76DE1L);
            if(score>=rank || !allowed(p) || !standing(p))continue;
            var st=level.getBlockState(p);
            if(st.getValue(DynamicBranchBlock.WATERLOGGED) || !allowed(p.above()) || !allowed(p.below())
                    || !standing(p.above()) || !standing(p.below()))continue;
            var upper=level.getBlockState(p.above());var lower=level.getBlockState(p.below());
            if(upper.getValue(DynamicBranchBlock.WATERLOGGED) || lower.getValue(DynamicBranchBlock.WATERLOGGED)
                    || !upper.getValue(DynamicBranchBlock.connection(Direction.DOWN))
                    || !lower.getValue(DynamicBranchBlock.connection(Direction.UP))
                    || DynamicBranchBlock.radius(upper)<4
                    || DynamicBranchBlock.radius(lower)<5)continue;
            best=p;rank=score;
        }
        if(best==null)return;
        // Widen only the two connected supports of a natural heart so resin always has full faces and hasRequiredLogs passes.
        var up=best.above();var down=best.below();
        var upper=level.getBlockState(up);var lower=level.getBlockState(down);
        boolean widenUp=DynamicBranchBlock.radius(upper)<8,widenDown=DynamicBranchBlock.radius(lower)<8;
        if(widenUp && !level.setBlock(up,upper.setValue(DynamicBranchBlock.RADIUS,8),WRITE))return;
        if(widenDown && !level.setBlock(down,lower.setValue(DynamicBranchBlock.RADIUS,8),WRITE)){
            if(widenUp)level.setBlock(up,upper,WRITE);
            return;
        }
        var heartState=Blocks.CREAKING_HEART.defaultBlockState().setValue(CreakingHeartBlock.AXIS,Direction.Axis.Y)
                .setValue(CreakingHeartBlock.STATE,CreakingHeartState.DORMANT).setValue(CreakingHeartBlock.NATURAL,true);
        if(!CreakingHeartBlock.hasRequiredLogs(heartState,level,best) || !level.setBlock(best,heartState,WRITE)){
            if(widenUp)level.setBlock(up,upper,WRITE);
            if(widenDown)level.setBlock(down,lower,WRITE);
        }
    }
    static double nestChance(TreeSpecies species,String biome){
        if(species==TreeSpecies.CHERRY)return .05;
        if(species==TreeSpecies.MANGROVE)return .01;
        if(species!=TreeSpecies.OAK && species!=TreeSpecies.BIRCH)return 0;
        return switch(biome){
            case "meadow","flower_forest","sunflower_plains"->.02;
            case "plains","forest","birch_forest","old_growth_birch_forest","dappled_forest"->.002;
            default->0;
        };
    }

    private void nest(){
        BlockPos chosen=null,wood=null;Direction flight=null;double rank=100;
        for(int i=1;i<tree.size();i++){
            if(tree.kind(i)==TreeVoxelGraph.Kind.ROOT || tree.y(i)<2 || tree.radius(i)<3)continue;
            BlockPos limb=wood(i);
            if(!standing(limb))continue;
            // A full-sized nest cannot float below a two-pixel twig. A thinner bough may carry
            // a nest in its canopy where the leaf block above meets the top of the nest.
            for(int side=0;side<5;side++){
                Direction face=side==4?Direction.DOWN:HORIZONTAL[side];
                BlockPos q=limb.relative(face);
                if(!empty(q))continue;
                BlockPos roof=q.above();
                boolean roofLeaf=tree.leafIndexAt(roof.getX()-base.getX(),roof.getY()-base.getY(),
                        roof.getZ()-base.getZ())>=0 && level.getBlockState(roof).is(BlockTags.LEAVES);
                if(!roofLeaf && !level.getBlockState(limb).isFaceSturdy(level,limb,face))continue;
                for(Direction entrance:ENTRANCES){
                    if(!empty(q.relative(entrance)) || !empty(q.relative(entrance,2)))continue;
                    double score=(face==Direction.DOWN?0:1)+chance(q,0xBE51+entrance.ordinal());
                    if(score<rank){rank=score;chosen=q;wood=limb;flight=entrance;}
                }
            }
        }
        if(chosen==null || !add(chosen,Blocks.BEE_NEST.defaultBlockState().setValue(BeehiveBlock.FACING,flight)))return;
        if(level.getBlockEntity(chosen) instanceof BeehiveBlockEntity hive){
            mark(hive,chosen,wood);
            int n=2+(int)(chance(chosen,0xA520)*2);
            for(int i=0;i<n;i++)hive.storeBee(BeehiveBlockEntity.Occupant.create((int)(chance(chosen,0xA561+i)*599)));
            hive.setChanged();
        }
    }

    private void mossBeard(BlockPos p){
        int length=1+(int)(chance(p,0x36402)*6);
        for(int k=1;k<=length;k++){
            var q=p.below(k);
            if(!add(q,Blocks.PALE_HANGING_MOSS.defaultBlockState().setValue(HangingMossBlock.TIP,true)))break;
            if(k>1)level.setBlock(q.above(),Blocks.PALE_HANGING_MOSS.defaultBlockState().setValue(HangingMossBlock.TIP,false),WRITE);
        }
    }
    private void vine(BlockPos p){
        int rot=(int)(chance(p,0x8812)*4);
        for(int k=0;k<4;k++){
            Direction outward=HORIZONTAL[(rot+k)&3];BlockPos start=p.relative(outward);
            var st=Blocks.VINE.defaultBlockState().setValue(VineBlock.getPropertyForFace(outward.getOpposite()),true);
            if(!add(start,st))continue;
            int length=1+(int)(chance(start,0x611A)*4);
            for(int j=1;j<length && add(start.below(j),st);j++) { /* supported by the previous live vine */ }
            break;
        }
    }
    // Keep a mature jungle tree's fruit load when the upper bole narrows. Budget by
    // sturdy stem length, but place pods only against full faces. Leave gaps even on
    // short buttresses and never wrap a second pod around the same trunk block.
    private double cocoaChance(){
        int bearing=0,full=0;
        for(int i=1;i<tree.size();i++){
            if(tree.kind(i)!=TreeVoxelGraph.Kind.TRUNK || tree.y(i)<2 || tree.y(i)>13 || tree.radius(i)<5)continue;
            bearing++;
            if(tree.radius(i)==8)full++;
        }
        return full==0 ? 0 : Math.min(.70,.24*bearing/full);
    }
    private void trunkDress(boolean jungle,boolean moss){
        double fruit=jungle?cocoaChance():0;
        for(int i=1;i<tree.size();i++){
            if(tree.kind(i)==TreeVoxelGraph.Kind.ROOT || tree.radius(i)<5 || tree.y(i)<2)continue;
            var p=wood(i); if(!standing(p))continue;
            if(jungle && tree.kind(i)==TreeVoxelGraph.Kind.TRUNK && tree.y(i)<=13
                    && tree.radius(i)==8 && chance(p,0xC0C0A)<fruit){
                int startRot=(int)(chance(p,0x4492)*4);
                int age=(int)(chance(p,0x4561)*3);
                // Cocoa is flush with the face of the host. Thin wood would leave the pod hovering.
                for(int k=0;k<4;k++){
                    Direction d=HORIZONTAL[(startRot+k)&3];
                    if(level.getBlockState(p).isFaceSturdy(level,p,d) && add(p.relative(d),Blocks.COCOA.defaultBlockState()
                            .setValue(CocoaBlock.FACING,d.getOpposite()).setValue(CocoaBlock.AGE,age))){
                        break;
                    }
                }
            }
            if(moss && chance(p,0xA4C3)<.45 && tree.radius(i)>=5 && !level.getBlockState(p).isAir())
                add(p.above(),Blocks.MOSS_CARPET.defaultBlockState());
        }
    }
    private void muddyRootFeet(){
        for(int i=1;i<tree.size();i++){
            if(tree.kind(i)!=TreeVoxelGraph.Kind.ROOT)continue;
            BlockPos foot=wood(i).below();
            if(!allowed(foot))continue;
            if(level.getBlockState(foot).is(Blocks.MUD))
                level.setBlock(foot,Blocks.MUDDY_MANGROVE_ROOTS.defaultBlockState(),WRITE);
        }
    }

    private void podzol(){
        int r=ecotype==TreeEcotype.OLD_GROWTH || maturity>=0.75 ? 3 : 2;
        double keep=ecotype==TreeEcotype.OLD_GROWTH ? 0.76 : 0.35 + 0.35 * Math.clamp((maturity - 0.50) / 0.35, 0.0, 1.0);
        for(int dx=-r;dx<=r;dx++)for(int dz=-r;dz<=r;dz++){
            if(dx*dx+dz*dz>r*r+2 || chance(base.offset(dx,0,dz),0x2032)>=keep)continue;
            for(int dy=3;dy>=-4;dy--){
                BlockPos p=base.offset(dx,dy,dz);if(!allowed(p))break;
                var s=level.getBlockState(p);
                if(s.is(Blocks.GRASS_BLOCK)||s.is(Blocks.DIRT)||s.is(Blocks.COARSE_DIRT)){
                    BlockState above=level.getBlockState(p.above());
                    boolean snowy=(s.hasProperty(BlockStateProperties.SNOWY) && s.getValue(BlockStateProperties.SNOWY))
                            || above.is(Blocks.SNOW) || above.is(Blocks.SNOW_BLOCK);
                    level.setBlock(p,Blocks.PODZOL.defaultBlockState().setValue(BlockStateProperties.SNOWY,snowy),WRITE);break;
                }
                if(!s.isAir() && !s.canBeReplaced() && !s.is(BlockTags.LEAVES))break;
            }
        }
    }

    /** Mature broadleaves enrich a subtle humus/rooted-dirt ring directly around their root collar. */
    private void broadleafHumus(){
        double keep=0.18 + 0.22 * Math.clamp((maturity - 0.55) / 0.40, 0.0, 1.0);
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
            int d2=dx*dx+dz*dz;
            if(d2==0 || d2>5 || chance(base.offset(dx,0,dz),0x40A1_7711L)>=keep)continue;
            for(int dy=2;dy>=-3;dy--){
                BlockPos p=base.offset(dx,dy,dz);if(!allowed(p))break;
                var s=level.getBlockState(p);
                if(s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.DIRT)){
                    BlockState soil=d2<=2 ? Blocks.ROOTED_DIRT.defaultBlockState() : Blocks.COARSE_DIRT.defaultBlockState();
                    level.setBlock(p,soil,WRITE);
                    break;
                }
                if(!s.isAir() && !s.canBeReplaced() && !s.is(BlockTags.LEAVES))break;
            }
        }
    }

    /** Riparian and wetland trees armor adjacent moist bank soil directly underneath their root toes. */
    private void riparianBankArmor(){
        for(int i=1;i<tree.size();i++){
            if(tree.kind(i)!=TreeVoxelGraph.Kind.ROOT)continue;
            BlockPos foot=wood(i).below();
            if(!allowed(foot))continue;
            BlockState s=level.getBlockState(foot);
            if(s.is(Blocks.DIRT) || s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.SAND) || s.is(Blocks.GRAVEL)){
                if(chance(foot,0x819A_4411L)<0.65)
                    level.setBlock(foot,Blocks.ROOTED_DIRT.defaultBlockState(),WRITE);
            } else if(s.is(Blocks.MUD) && chance(foot,0x819A_4412L)<0.50){
                level.setBlock(foot,Blocks.MUDDY_MANGROVE_ROOTS.defaultBlockState(),WRITE);
            }
        }
    }

    private static CompoundTag marker(BlockPos nest,BlockPos support){
        var tag=new CompoundTag();tag.putLong("at",nest.asLong());tag.putLong("on",support.asLong());return tag;
    }
    static void mark(BeehiveBlockEntity hive,BlockPos nest,BlockPos support){
        var components=hive.components();var tag=components.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        tag.put(MARK,marker(nest,support));hive.setComponents(DataComponentMap.builder().addAll(components)
                .set(DataComponents.CUSTOM_DATA,CustomData.of(tag)).build());hive.setChanged();
    }
    static boolean belongsTo(BeehiveBlockEntity hive,BlockPos nest,BlockPos support){
        var data=hive.components().get(DataComponents.CUSTOM_DATA);
        return data!=null && marker(nest,support).equals(data.copyTag().get(MARK));
    }
    /** A cut can dislodge only a natural nest still at its original attachment. A manually
     * placed nest, a relocated colony and a nest braced by another block are left intact. */
    public static void releaseNests(ServerLevel level,Set<BlockPos> removed,Map<BlockPos,Integer> foliage,Player player){
        for(var support:removed)for(Direction face:Direction.values()){
            BlockPos nest=support.relative(face);
            if(!level.hasChunkAt(nest)||!level.getBlockState(nest).is(Blocks.BEE_NEST)
                    || !(level.getBlockEntity(nest) instanceof BeehiveBlockEntity hive) || !belongsTo(hive,nest,support))continue;
            boolean braced=false;
            for(Direction d:Direction.values()){
                BlockPos q=nest.relative(d);
                if(!removed.contains(q) && foliage.getOrDefault(q,1)!=0 && (!level.hasChunkAt(q)
                        || level.getBlockState(q).isFaceSturdy(level,q,d.getOpposite()))){
                    braced=true;break;
                }
            }
            if(braced)continue;
            var state=level.getBlockState(nest);
            hive.emptyAllLivingFromHive(null,state,BeehiveBlockEntity.BeeReleaseStatus.EMERGENCY);
            if(level.getBlockEntity(nest)!=hive)continue;
            if(!hive.isEmpty()){
                // A failed emergency release still owns live occupants. Remove the old nest only
                // when the item or its supported replacement has actually accepted the colony.
                boolean drops=level.getGameRules().get(GameRules.BLOCK_DROPS)
                        && (player==null || !player.preventsBlockDrops());
                if(drops && dropColony(level,nest,state,hive))continue;
                if(!settleColony(level,nest,state,hive,removed,foliage))
                    org.slf4j.LoggerFactory.getLogger("FreshGenerator").warn(
                            "Preserved occupied bee nest at {}: no safe transfer after emergency release",nest);
                continue;
            }
            if(player!=null && !player.preventsBlockDrops()){
                Block.dropResources(state,level,nest,hive,player,player.getMainHandItem());
            }
            level.removeBlock(nest,false);
        }
    }

    static DataComponentMap colonyContents(BlockState state,BeehiveBlockEntity hive){
        var bees=hive.collectComponents().get(DataComponents.BEES);
        if(bees==null || bees.bees().size()!=hive.getOccupantCount() || hive.isEmpty())return DataComponentMap.EMPTY;
        return DataComponentMap.builder().set(DataComponents.BEES,bees)
                .set(DataComponents.BLOCK_STATE,BlockItemStateProperties.EMPTY.with(BeehiveBlock.HONEY_LEVEL,state)).build();
    }

    private static boolean dropColony(ServerLevel level,BlockPos nest,BlockState state,BeehiveBlockEntity hive){
        var contents=colonyContents(state,hive);
        if(contents.isEmpty())return false;
        var stack=new ItemStack(Blocks.BEE_NEST);
        stack.applyComponents(contents);
        var item=new ItemEntity(level,nest.getX()+.5,nest.getY()+.5,nest.getZ()+.5,stack);
        item.setDefaultPickUpDelay();
        if(!level.addFreshEntity(item))return false;
        if(level.getBlockEntity(nest)==hive && level.removeBlock(nest,false))return true;
        item.discard();
        return false;
    }

    /** No drops, missing component or entity spawn denied: use a free bank below the crown.
     * Never replace plants, place in water, brace on the disappearing tree or enter unloaded chunks. */
    static BlockPos landing(WorldGenLevel level,BlockPos nest,BlockState state,Set<BlockPos> removed,
                            Map<BlockPos,Integer> foliage){
        for(var column:BlockPos.spiralAround(nest,2,Direction.EAST,Direction.SOUTH)){
            if(!level.hasChunkAt(column))continue;
            for(int n=1;n<=48;n++){
                var p=column.below(n);
                var floor=p.below();
                if(!level.isInsideBuildHeight(floor) || !level.getBlockState(p).isAir())break;
                var support=level.getBlockState(floor);
                if(support.isAir())continue;
                if(removed.contains(p) || removed.contains(floor) || foliage.containsKey(p)
                        || foliage.containsKey(floor) || DynamicRootySoilBlock.Substrate.from(support)==null
                        || !support.isFaceSturdy(level,floor,Direction.UP))break;
                var exit=p.relative(state.getValue(BeehiveBlock.FACING));
                // BeehiveBlockEntity.setChanged probes fire in the whole 3x3x3 neighbourhood.
                if(level.hasChunkAt(p.offset(-1,0,-1)) && level.hasChunkAt(p.offset(1,0,-1))
                        && level.hasChunkAt(p.offset(-1,0,1)) && level.hasChunkAt(p.offset(1,0,1))
                        && level.getBlockState(exit).isAir()
                        && level.ensureCanWrite(p) && level.isUnobstructed(state,p,CollisionContext.empty()))return p;
                break;
            }
        }
        return null;
    }

    private static boolean settleColony(ServerLevel level,BlockPos nest,BlockState state,BeehiveBlockEntity hive,
                                        Set<BlockPos> removed,Map<BlockPos,Integer> foliage){
        if(level.getBlockEntity(nest)!=hive)return false;
        var target=landing(level,nest,state,removed,foliage);
        if(target==null || !level.getWorldBorder().isWithinBounds(target))return false;
        var data=hive.saveWithoutMetadata(level.registryAccess());
        if(!level.setBlock(target,state,WRITE))return false;
        boolean moved=false;
        try{
            if(!(level.getBlockEntity(target) instanceof BeehiveBlockEntity landed))return false;
            var errors=new ProblemReporter.Collector();
            landed.loadWithComponents(TagValueInput.create(errors,level.registryAccess(),data));
            if(errors.hasErrors() || landed.getOccupantCount()!=hive.getOccupantCount()
                    || level.getBlockEntity(nest)!=hive || !level.removeBlock(nest,false))return false;
            moved=true;
            landed.setChanged();
            return true;
        }finally{
            if(!moved && level.getBlockState(target)==state)level.removeBlock(target,false);
        }
    }
}

