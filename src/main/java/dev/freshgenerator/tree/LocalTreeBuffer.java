package dev.freshgenerator.tree;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.tree.TreeGrowthSolver;
import dev.freshgenerator.core.tree.TreeSiteForces;
import dev.freshgenerator.core.tree.TreeSpecies;
import dev.freshgenerator.core.tree.TreeVoxelGraph;
import it.unimi.dsi.fastutil.ints.Int2ByteOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.Heightmap;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Set;

/** A short-lived, bounded view of a single tree. Every mutation is planned against a snapshot.
 * No static block, light, chunk or tree cache can retain a world between games. */
public final class LocalTreeBuffer implements TreeGrowthSolver.Space {
    @FunctionalInterface public interface Protection {
        boolean allows(BlockPos worldPosition);
        Protection ALLOW_ALL = (ReadOnlyProtection) pos -> true;
    }
    /** Internal guards consume positions immediately. Other callers may retain the argument. */
    @FunctionalInterface interface ReadOnlyProtection extends Protection {}
    private static final int R=TreeVoxelGraph.REACH, WIDTH=2*R+1;
    private static final Direction[] FACES=Direction.values();
    private static final BlockState BARRIER=Blocks.BEDROCK.defaultBlockState();
    private final WorldGenLevel level;
    private final BlockPos base;
    private final TreeSpecies species;
    private final WoodFamily family;
    private final TreeSiteForces site;
    private final Protection protection;
    private final Set<BlockPos> ownWood, ownLeaves;
    private final boolean giant, live;
    // A ±14-block window intersects at most 3x3 chunks. Availability is stable during one
    // synchronous pulse/decoration operation; do not query the chunk manager for every leaf.
    private final byte[] chunkAvailability=new byte[9];
    private final int[] ground=new int[WIDTH*WIDTH], surface=new int[WIDTH*WIDTH], water=new int[WIDTH*WIDTH];
    // Only the three lookup tables use local keys. Iteration over woody and leaf
    // candidates determines write order, so those maps retain packed world positions.
    private final Int2ObjectOpenHashMap<BlockState> observed=new Int2ObjectOpenHashMap<>();
    private final Int2ByteOpenHashMap sunlight=new Int2ByteOpenHashMap(), foreign=new Int2ByteOpenHashMap();
    private final LongOpenHashSet previous=new LongOpenHashSet();
    private final LinkedHashMap<BlockPos,BlockState> writes=new LinkedHashMap<>();
    private final Long2ObjectOpenHashMap<BlockState> woody=new Long2ObjectOpenHashMap<>();
    private final BlockPos.MutableBlockPos probe=new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos neighborProbe=new BlockPos.MutableBlockPos();
    // groundY and lighting reuse probe during a growth check.
    private final BlockPos.MutableBlockPos growthProbe=new BlockPos.MutableBlockPos();

    LocalTreeBuffer(WorldGenLevel level,BlockPos base,TreeSpecies species,TreeSiteForces site,Protection protection,
                    boolean giant,Set<BlockPos> ownWood,Set<BlockPos> ownLeaves) {
        this.level=level; this.base=base.immutable(); this.species=species; this.site=site; this.protection=protection;
        this.giant=giant; this.ownWood=ownWood; this.ownLeaves=ownLeaves; family=WoodFamily.of(species);
        live=level instanceof ServerLevel;
        Arrays.fill(ground,Integer.MIN_VALUE); Arrays.fill(water,Integer.MIN_VALUE);
        sunlight.defaultReturnValue((byte)-1); foreign.defaultReturnValue((byte)-1);
    }
    private boolean inside(int dx,int dz) { return Math.abs(dx)<=R && Math.abs(dz)<=R; }
    private boolean chunkAvailable(int wx,int wz) {
        int dx=(wx>>4)-(base.getX()>>4), dz=(wz>>4)-(base.getZ()>>4);
        if(dx < -1 || dx > 1 || dz < -1 || dz > 1)return false;
        int index=(dz+1)*3+dx+1;
        if(chunkAvailability[index]==0)chunkAvailability[index]=(byte)(DynamicTreeWorldgen.canReadTerrain(level,wx>>4,wz>>4)?1:-1);
        return chunkAvailability[index]>0;
    }
    private boolean chunkAvailable(BlockPos p) { return chunkAvailable(p.getX(),p.getZ()); }
    private boolean readable(BlockPos p) {
        return inside(p.getX()-base.getX(),p.getZ()-base.getZ()) && level.isInsideBuildHeight(p) && chunkAvailable(p.getX(),p.getZ());
    }
    private BlockState state(BlockPos p) {
        int x=p.getX()-base.getX(), z=p.getZ()-base.getZ();
        if(!inside(x,z))return BARRIER;
        int k=localKey(x,p.getY(),z);
        BlockState found=observed.get(k);
        if(found==null) {
            found=level.isInsideBuildHeight(p) && chunkAvailable(p) ? level.getBlockState(p) : BARRIER;
            observed.put(k,found);
        }
        return found;
    }
    private boolean leaf(BlockState s) { return s.getBlock() instanceof LeavesBlock; }
    private boolean wood(BlockState s) { return s.getBlock() instanceof DynamicBranchBlock || s.is(BlockTags.LOGS); }
    private int column(int x,int z) { return (z+R)*WIDTH+x+R; }
    // inside(x,z) bounds the column to [0, WIDTH²). Each world Y gets a disjoint
    // interval, including negative heights and sky/ground probes beyond the graph.
    private int localKey(int x,int worldY,int z) { return worldY*(WIDTH*WIDTH)+column(x,z); }
    @Override public int groundY(int x,int z) {
        if(!inside(x,z))return TreeVoxelGraph.MAX_Y;
        int col=column(x,z);
        if(ground[col]!=Integer.MIN_VALUE)return ground[col];
        int ax=base.getX()+x, az=base.getZ()+z;
        if(!chunkAvailable(ax,az))return ground[col]=TreeVoxelGraph.MAX_Y;
        var ht=live ? Heightmap.Types.WORLD_SURFACE : Heightmap.Types.WORLD_SURFACE_WG;
        int high=level.getHeight(ht,ax,az)-1;
        surface[col]=high-base.getY();
        int bottom=Math.max(level.getMinY(),base.getY()+TreeVoxelGraph.MIN_Y-2);
        // Underground caves and deep overhangs: only treat solid rock as a ceiling when there is
        // an open air/foliage pocket at or just above base.y beneath it (never clip solid uphill slopes).
        int scanTop=high;
        if(high>base.getY()+4) {
            int airY=Integer.MIN_VALUE;
            int searchTop=Math.min(high-1,base.getY()+8);
            for(int y=base.getY();y<=searchTop;y++) {
                BlockState cs=state(probe.set(ax,y,az));
                if(cs.isAir() || leaf(cs) || wood(cs) || cs.is(Blocks.CREAKING_HEART)
                        || cs.canBeReplaced() || plantMaterial(cs)) {
                    airY=y;
                    break;
                }
            }
            if(airY!=Integer.MIN_VALUE) {
                for(int y=airY+1;y<=high;y++) {
                    BlockState cs=state(probe.set(ax,y,az));
                    if(cs.isAir() || leaf(cs) || wood(cs) || cs.is(Blocks.CREAKING_HEART)
                            || cs.canBeReplaced() || plantMaterial(cs)) continue;
                    scanTop=y-1;
                    break;
                }
            }
        }
        // Tree crowns and trunks, including this tree, do not become a new floor when replayed.
        // Heightmaps can also report a building. A solid roof remains a physical obstruction.
        int stop=Math.max(bottom,scanTop-80);
        for(int y=scanTop;y>=stop;y--) {
            BlockState s=state(probe.set(ax,y,az));
            if(s.isAir() || leaf(s) || wood(s) || s.is(Blocks.CREAKING_HEART))continue;
            if(s.is(Blocks.WATER)) { if(water[col]==Integer.MIN_VALUE)water[col]=y-base.getY(); continue; }
            if(s.canBeReplaced() || s.is(BlockTags.SAPLINGS) || s.is(Blocks.AZALEA) || s.is(Blocks.FLOWERING_AZALEA))continue;
            return ground[col]=y-base.getY();
        }
        return ground[col]=TreeVoxelGraph.MIN_Y-3;
    }
    private boolean plantMaterial(BlockState s) {
        return s.is(BlockTags.SAPLINGS) || s.is(Blocks.AZALEA) || s.is(Blocks.FLOWERING_AZALEA) || s.is(Blocks.MANGROVE_PROPAGULE);
    }
    @Override public boolean canGrow(int x,int y,int z) {
        if(!inside(x,z))return false;
        BlockPos p=protection instanceof ReadOnlyProtection
                ? growthProbe.setWithOffset(base,x,y,z) : base.offset(x,y,z);
        if(!readable(p) || !protection.allows(p))return false;
        if(ownWood.contains(p) || ownLeaves.contains(p))return true;
        BlockState s=state(p);
        if(s.hasBlockEntity() || leaf(s) || s.is(Blocks.LAVA) || s.is(Blocks.FARMLAND) || s.is(Blocks.DIRT_PATH))return false;
        if(plantMaterial(s))return y==0 && (x==0 && z==0 || giant && Math.abs(x)<=1 && Math.abs(z)<=1
                && s.getBlock()==state(base).getBlock());
        if(s.is(Blocks.WATER))return species==TreeSpecies.MANGROVE;
        // Keep an open channel under riparian crowns. Mangrove stilts can occupy shallow water.
        if(species!=TreeSpecies.MANGROVE && site.site().wetDistance()<=6) {
            groundY(x,z); int w=water[column(x,z)];
            if(w!=Integer.MIN_VALUE && y<=w+3)return false;
        }
        return s.isAir() || s.canBeReplaced() && s.getFluidState().isEmpty();
    }
    private boolean foreignWood(BlockPos p) {
        BlockState s=state(p);
        return s.getBlock() instanceof DynamicBranchBlock b && b.family()==family && !ownWood.contains(p);
    }
    @Override public int foreignBranchDistance(int x,int y,int z) {
        if(!inside(x,z))return 1; // The vertical neighbour is also outside the window.
        int wx=base.getX()+x, wy=base.getY()+y, wz=base.getZ()+z;
        int k=localKey(x,wy,z); int cached=foreign.get(k);
        if(cached>=0)return cached;
        int d=2;
        if(foreignWood(probe.set(wx,wy,wz)))d=0;
        else for(Direction f:FACES) {
            int nx=wx+f.getStepX(), ny=wy+f.getStepY(), nz=wz+f.getStepZ();
            // Do not start an uncheckable new branch on a lateral boundary.
            if(!inside(nx-base.getX(),nz-base.getZ()) || foreignWood(neighborProbe.set(nx,ny,nz))) { d=1; break; }
        }
        foreign.put(k,(byte)d);
        return d;
    }
    @Override public int light(int x,int y,int z) {
        if(!inside(x,z))return 0;
        int wx=base.getX()+x, wy=base.getY()+y, wz=base.getZ()+z;
        int k=localKey(x,wy,z); int cached=sunlight.get(k);
        if(cached>=0)return cached;
        if(!readable(probe.set(wx,wy,wz)))return 0;
        int value;
        if(live && ownWood.isEmpty())value=level.getBrightness(LightLayer.SKY,probe);
        else {
            groundY(x,z); int sky=surface[column(x,z)]; value=15;
            // Worldgen does not have completed lighting. During live replay the existing tree
            // must not shade its own earlier history. Keep real shadows cast by other trees and
            // buildings. The external sky exposure is identical on a bare platform at every age.
            int top=Math.min(y+64,sky);
            probe.set(wx,wy,wz);
            boolean self=ownWood.contains(probe)||ownLeaves.contains(probe);
            for(int h=y+1; h<=top && value>0;h++) {
                probe.set(wx,base.getY()+h,wz);
                if(ownWood.contains(probe)||ownLeaves.contains(probe)) {self=true;continue;}
                BlockState s=state(probe);
                if(leaf(s))value-=2;
                else if(!s.isAir() && !s.canBeReplaced() && !s.is(Blocks.WATER))value-=7;
            }
            if(live) {
                int measured=level.getBrightness(LightLayer.SKY,probe.set(wx,wy,wz));
                if(!self && value<15 || sky>top)value=measured;
                else value=Math.max(measured,value);
            }
        }
        value=Math.clamp(value,0,15); sunlight.put(k,(byte)value); return value;
    }
    @Override public boolean anchor(int x,int y,int z) {
        BlockPos p=base.offset(x,y,z);
        if(!readable(p) || !protection.allows(p))return false;
        boolean sawSnow=false;
        for(int depth=0;depth<3;depth++) {
            BlockPos q=p.below(depth);
            if(!readable(q))return false;
            BlockState s=state(q);
            if(s.is(Blocks.FARMLAND) || s.is(Blocks.DIRT_PATH) || s.hasBlockEntity()
                    || s.is(Blocks.ICE) || s.is(Blocks.PACKED_ICE) || s.is(Blocks.BLUE_ICE)
                    || s.is(BlockTags.PLANKS) || s.is(BlockTags.STONE_BRICKS)
                    || s.is(BlockTags.SLABS) || s.is(BlockTags.STAIRS)
                    || (depth==0 && s.is(Blocks.GRAVEL)))return false;
            if(s.is(Blocks.SNOW_BLOCK)) {
                sawSnow=true;
                continue;
            }
            if(s.is(Blocks.POWDER_SNOW)) {
                if(depth==0)return false;
                sawSnow=true;
                continue;
            }
            if(s.getBlock() instanceof DynamicRootySoilBlock) {
                if(!q.equals(base.below()))return false;
            } else if(DynamicRootySoilBlock.Substrate.from(s)==null &&
                    (!s.isFaceSturdy(level,q,Direction.UP) || leaf(s) || wood(s)))return false;
        }
        // Thin seasonal/grove snowpack over real earth/stone may support a surface root; glacial ice may not.
        if(sawSnow) {
            for(int depth=3;depth<7;depth++) {
                BlockPos q=p.below(depth);
                if(!readable(q))return false;
                BlockState s=state(q);
                if(s.is(Blocks.ICE) || s.is(Blocks.PACKED_ICE) || s.is(Blocks.BLUE_ICE))return false;
                if(s.is(Blocks.SNOW_BLOCK) || s.is(Blocks.POWDER_SNOW))continue;
                return DynamicRootySoilBlock.Substrate.from(s)!=null || s.isFaceSturdy(level,q,Direction.UP);
            }
            return false;
        }
        return true;
    }
    /** Snapshot only the earlier coordinates; the solver mutates its graph on its next pulse. */
    void remember(TreeVoxelGraph earlier) {
        for(int i=0;i<earlier.size();i++)
            previous.add(base.offset(earlier.x(i),earlier.y(i),earlier.z(i)).asLong());
    }
    private static Direction side(BlockPos from,BlockPos to) {
        if(to.getY()!=from.getY())return to.getY()>from.getY()?Direction.UP:Direction.DOWN;
        if(to.getX()!=from.getX())return to.getX()>from.getX()?Direction.EAST:Direction.WEST;
        return to.getZ()>from.getZ()?Direction.SOUTH:Direction.NORTH;
    }
    private boolean sourceWater(BlockState s) { return s.getFluidState().is(FluidTags.WATER); }
    private int mask(BlockState s) {
        int mask=0;
        for(Direction d:FACES)if(s.getValue(DynamicBranchBlock.connection(d)))mask|=1<<d.ordinal();
        return mask;
    }
    private BlockState withLink(BlockState s,Direction dir,boolean on) {
        return s.getBlock() instanceof DynamicBranchBlock ? s.setValue(DynamicBranchBlock.connection(dir),on) : s;
    }
    private void putWood(BlockPos p,BlockState s) { woody.put(p.asLong(),s); }
    private BlockState planned(BlockPos p) {
        BlockState s=woody.get(p.asLong()); return s==null ? state(p) : s;
    }
    private void write(BlockPos p,BlockState desired) {
        BlockState old=state(p);
        if(old!=desired) {
            writes.put(p.immutable(),desired);
            // Replacing a snow layer with a non-snow tree block using UPDATE_KNOWN_SHAPE would leave
            // snowy=true on a grass block directly below; keep the ground state consistent with updateShape.
            if((old.is(Blocks.SNOW) || old.is(Blocks.SNOW_BLOCK)) && !desired.is(Blocks.SNOW) && !desired.is(Blocks.SNOW_BLOCK)) {
                BlockPos below=p.below();
                if(readable(below) && protection.allows(below) && !writes.containsKey(below)) {
                    BlockState under=state(below);
                    if(under.is(Blocks.GRASS_BLOCK) && under.getValue(BlockStateProperties.SNOWY))
                        writes.put(below.immutable(),under.setValue(BlockStateProperties.SNOWY,false));
                }
            }
            // Replacing the lower or upper half of a two-block plant with UPDATE_KNOWN_SHAPE would leave
            // its partner half orphaned without a neighbor update; clear the paired half atomically.
            if(old.getBlock() instanceof DoublePlantBlock && old.hasProperty(DoublePlantBlock.HALF)) {
                BlockPos partner=old.getValue(DoublePlantBlock.HALF)==DoubleBlockHalf.LOWER ? p.above() : p.below();
                if(readable(partner) && protection.allows(partner) && !writes.containsKey(partner)) {
                    BlockState ps=state(partner);
                    if(ps.is(old.getBlock())) writes.put(partner.immutable(),ps.getFluidState().createLegacyBlock());
                }
            }
            // Replacing a vine with wood/leaves using UPDATE_KNOWN_SHAPE can orphan hanging vines directly
            // below it that depended on that vine for upward support; clear unsupported hanging segments.
            if(old.is(Blocks.VINE) && !desired.is(Blocks.VINE)) {
                for(int k=1;k<=8;k++) {
                    BlockPos q=p.below(k);
                    if(!readable(q) || !protection.allows(q) || writes.containsKey(q)) break;
                    BlockState under=state(q);
                    if(!under.is(Blocks.VINE)) break;
                    if(k==1 && under.getValue(VineBlock.UP)) break;
                    boolean supported=false;
                    for(Direction d:Direction.Plane.HORIZONTAL) {
                        BlockPos sidePos=q.relative(d);
                        if(under.getValue(VineBlock.getPropertyForFace(d)) && readable(sidePos)
                                && VineBlock.isAcceptableNeighbour(level,sidePos,d)) {
                            supported=true;
                            break;
                        }
                    }
                    if(supported) break;
                    writes.put(q.immutable(),under.getFluidState().createLegacyBlock());
                }
            }
        }
    }

    /** Preserve a player's stripped sections, heart, and established scaffold. Old graph coordinates
     * missing from the world are wounds: the next age interval cannot recreate them all at once. */
    boolean stage(TreeVoxelGraph g,int stage,boolean mature) {
        if(g.size()==0)return false;
        BlockPos soil=base.below(); BlockState before=state(soil);
        boolean existing=before.getBlock() instanceof DynamicRootySoilBlock;
        if(existing && (ownWood.isEmpty() || DynamicRootySoilBlock.species(before)!=species))return false;
        if(!existing && (!protection.allows(soil) || DynamicRootySoilBlock.Substrate.from(before)==null))return false;
        BlockState soilState=existing ? before.setValue(DynamicRootySoilBlock.STAGE,stage)
                : DynamicRootySoilBlock.stateFor(before,species,stage);
        if(!existing)write(soil,soilState);
        boolean[] present=new boolean[g.size()];
        BlockPos[] positions=new BlockPos[g.size()];
        for(int i=0;i<g.size();i++) {
            BlockPos p=base.offset(g.x(i),g.y(i),g.z(i));
            positions[i]=p;
            int parent=g.parent(i);
            boolean owned=ownWood.contains(p);
            // Never treat a shifted TRUNK node on a growing sapling as a player-pruned limb (prevents decapitation when
            // neighbour canopy shade shifts TreeSiteForces between ticks).
            boolean prunedLimb=g.kind(i)!=TreeVoxelGraph.Kind.TRUNK && previous.contains(p.asLong());
            if(!owned && (mature || prunedLimb || parent>=0 && !present[parent]))continue;
            BlockState old=state(p), next;
            if(owned) {
                if(old.is(Blocks.CREAKING_HEART))next=old;
                else if(old.getBlock() instanceof DynamicBranchBlock b) {
                    int cap=b instanceof DynamicSurfaceRootBlock?6:8;
                    int r=mature ? DynamicBranchBlock.radius(old) : Math.max(DynamicBranchBlock.radius(old),Math.min(cap,g.radius(i)));
                    next=b.nodeState(r,sourceWater(old),mask(old));
                } else return false;
            } else {
                if(!canGrow(g.x(i),g.y(i),g.z(i)))return false;
                boolean root=g.kind(i)==TreeVoxelGraph.Kind.ROOT;
                DynamicBranchBlock b=root?TreeBlocks.root(family):TreeBlocks.branch(family,false);
                int links=i==0?1<<Direction.DOWN.ordinal():0;
                if(root && groundY(g.x(i),g.z(i))==g.y(i)-1 && state(p.below()).isFaceSturdy(level,p.below(),Direction.UP))
                    links|=1<<Direction.DOWN.ordinal();
                next=b.nodeState(g.radius(i),sourceWater(old),links);
            }
            present[i]=true; putWood(p,next);
            if(parent>=0 && present[parent] && !owned) {
                BlockPos q=positions[parent]; Direction d=side(q,p);
                putWood(q,withLink(planned(q),d,true));
                putWood(p,withLink(planned(p),d.getOpposite(),true));
            }
        }
        if(!present[0])return false;
        if(!mature && existing && site.competition()>.68) pruneShadedTips();
        for(var it=woody.long2ObjectEntrySet().fastIterator();it.hasNext();) {
            var e=it.next();
            write(BlockPos.of(e.getLongKey()),e.getValue());
        }
        stageLeaves(g,mature);
        // A rejected limb must never cause a STAGE decrement on a surviving tree.
        if(existing)write(soil,soilState);
        return true;
    }

    private void pruneShadedTips() {
        for(BlockPos p:ownWood) {
            BlockState current=planned(p);
            if(!(current.getBlock() instanceof DynamicBranchBlock b) || b instanceof DynamicSurfaceRootBlock || b.stripped()
                    || DynamicBranchBlock.radius(current)>2 || p.getY()<=base.getY()+1
                    || p.getY()-base.getY()>=.40*site.heightLimit(species) || Integer.bitCount(mask(current))!=1)continue;
            int dx=p.getX()-base.getX(), dz=p.getZ()-base.getZ();
            if(Math.abs(dx)+Math.abs(dz)<2 || light(dx,p.getY()-base.getY(),dz)>2)continue;
            int m=mask(current); Direction d=FACES[Integer.numberOfTrailingZeros(m)];
            BlockPos parent=p.relative(d);
            if(!ownWood.contains(parent))continue;
            putWood(p,current.getFluidState().createLegacyBlock());
            putWood(parent,withLink(planned(parent),d.getOpposite(),false));
        }
    }

    private Block pickLeaf(BlockPos p,int crownHeight) {
        if(species==TreeSpecies.AZALEA) {
            return (GradientNoise.mix(p.asLong()^site.site().seed())>>>11)*0x1.0p-53<.28
                    ? Blocks.FLOWERING_AZALEA_LEAVES : Blocks.AZALEA_LEAVES;
        }
        if(species==TreeSpecies.POPLAR) {
            int x=p.getX()-base.getX(),y=p.getY()-base.getY(),z=p.getZ()-base.getZ();
            return switch(site.poplarPalette(y/(double)Math.max(1,crownHeight),light(x,y,z)/15.0)) {
                case YELLOW -> Blocks.YELLOW_POPLAR_LEAVES;
                case ORANGE -> Blocks.ORANGE_POPLAR_LEAVES;
                case RED -> Blocks.RED_POPLAR_LEAVES;
            };
        }
        return family.leaves();
    }
    private boolean supportsLeaf(BlockState s) { return wood(s); }
    private void stageLeaves(TreeVoxelGraph g,boolean mature) {
        Long2ByteOpenHashMap candidates=new Long2ByteOpenHashMap(g.leafCount()+ownLeaves.size());
        candidates.defaultReturnValue((byte)-1);
        int high=1;
        var candidate=new BlockPos.MutableBlockPos();
        for(int i=0;i<g.leafCount();i++) {
            int x=g.leafX(i),y=g.leafY(i),z=g.leafZ(i);
            BlockPos p=candidate.setWithOffset(base,x,y,z); BlockState s=planned(p);
            if(wood(s) || s.is(Blocks.CREAKING_HEART) || !canGrow(x,y,z))continue;
            if(leaf(s) && !ownLeaves.contains(p))continue;
            candidates.put(p.asLong(),(byte)0); high=Math.max(high,y);
        }
        // On mature trees, preserve surviving living foliage; on growing saplings (STAGE 1..14), let the crown lift
        // cleanly past H_cb so juvenile lower leaves shed instead of clinging to the bare trunk.
        if(mature) {
            for(BlockPos p:ownLeaves)if(leaf(planned(p)))candidates.put(p.asLong(),(byte)0);
        }
        LongArrayFIFOQueue q=new LongArrayFIFOQueue(Math.max(4,candidates.size()/2));
        for(var it=candidates.long2ByteEntrySet().fastIterator();it.hasNext();) {
            var entry=it.next();
            long key=entry.getLongKey();
            int px=BlockPos.getX(key), py=BlockPos.getY(key), pz=BlockPos.getZ(key);
            for(Direction d:FACES) if(supportsLeaf(planned(probe.set(px+d.getStepX(),py+d.getStepY(),pz+d.getStepZ())))) {
                entry.setValue((byte)1); q.enqueue(key); break;
            }
        }
        while(!q.isEmpty()) {
            long k=q.dequeueLong(); int next=candidates.get(k)+1;
            if(next>4)continue;
            int px=BlockPos.getX(k), py=BlockPos.getY(k), pz=BlockPos.getZ(k);
            for(Direction face:FACES) {
                long neighbor=BlockPos.asLong(px+face.getStepX(),py+face.getStepY(),pz+face.getStepZ());
                if(candidates.get(neighbor)==0) { candidates.put(neighbor,(byte)next); q.enqueue(neighbor); }
            }
        }
        for(var it=candidates.long2ByteEntrySet().fastIterator();it.hasNext();) {
            var e=it.next();
            int d=e.getByteValue(); if(d<=0)continue;
            BlockPos p=BlockPos.of(e.getLongKey()); BlockState old=state(p);
            BlockState foliage=mature && ownLeaves.contains(p) && leaf(old) ? old : pickLeaf(p,high).defaultBlockState();
            foliage=foliage.setValue(LeavesBlock.PERSISTENT,false).setValue(LeavesBlock.DISTANCE,d);
            if(foliage.hasProperty(BlockStateProperties.WATERLOGGED))
                foliage=foliage.setValue(BlockStateProperties.WATERLOGGED,sourceWater(old));
            write(p,foliage);
        }
        for(BlockPos p:ownLeaves) {
            BlockState s=state(p);
            if(candidates.get(p.asLong())<=0 && leaf(s) && !s.getValue(LeavesBlock.PERSISTENT)
                    && !wood(planned(p)))write(p,s.getFluidState().createLegacyBlock());
        }
    }

    /** Validate the entire write set before touching a chunk. Only restore this buffer's writes
     * on failure; a block modified by somebody else in the meantime is never rolled back. */
    boolean flush() {
        if(writes.isEmpty())return false;
        for(var e:writes.entrySet()) {
            BlockPos p=e.getKey();
            if(!readable(p) || !protection.allows(p) || !level.ensureCanWrite(p)
                    || level.getBlockState(p)!=state(p))return false;
        }
        if(!TreeWrites.commit(level, writes, this::state,
                level instanceof ServerLevel server ? new CharredWood.Origins(server) : null, null))return false;
        if (level instanceof net.minecraft.server.level.WorldGenRegion region)
            dev.freshgenerator.climate.SnowCover.lateCrown(region, writes);
        return true;
    }
}
