package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeVitalityModel.Stage;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BonemealSource;
import net.minecraft.world.level.block.BonemealableBlock;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.*;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.level.gameevent.GameEvent;
import java.util.function.BiConsumer;

/** A node of a rooted graph. Contact alone does not establish an edge. The growth writer
 * records both directions when it attaches a new node. Removing a neighbour can clear an edge. */
public class DynamicBranchBlock extends Block implements SimpleWaterloggedBlock, BonemealableBlock {
    public static final IntegerProperty RADIUS = IntegerProperty.create("radius", 1, 8);
    public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;
    private static final Direction[] DIRECTIONS = Direction.values();
    private static final BooleanProperty[] LINKS = {BlockStateProperties.DOWN, BlockStateProperties.UP,
            BlockStateProperties.NORTH, BlockStateProperties.SOUTH, BlockStateProperties.WEST, BlockStateProperties.EAST};
    private static final VoxelShape[] CORES = new VoxelShape[9];
    private static final VoxelShape[][][] SLEEVES = new VoxelShape[9][9][6];
    private static final VoxelShape[][][] COLLAR_SLEEVES = new VoxelShape[9][7][6];
    private static final VoxelShape[][] UNIFORM_SHAPES = new VoxelShape[9][64];
    static {
        for (int r=1;r<=8;r++) {
            CORES[r] = r == 8 ? Shapes.block() : box(8-r,8-r,8-r,8+r,8+r,8+r);
            for (int sr=1;sr<=r;sr++) for (Direction d:DIRECTIONS) {
                int a=8-sr, b=8+sr, n=8-r, p=8+r;
                SLEEVES[r][sr][d.ordinal()] = r==8 ? Shapes.empty() : switch(d) {
                    case DOWN -> box(a,0,a,b,n,b); case UP -> box(a,p,a,b,16,b);
                    case NORTH -> box(a,a,0,b,b,n); case SOUTH -> box(a,a,p,b,b,16);
                    case WEST -> box(0,a,a,n,b,b); case EAST -> box(p,a,a,16,b,b);
                };
                if (sr <= 6 && d.getAxis().isHorizontal()) {
                    int sTop = Math.min(16, 2 * sr + 1);
                    COLLAR_SLEEVES[r][sr][d.ordinal()] = r==8 ? Shapes.empty() : switch(d) {
                        case NORTH -> box(a,0,0,b,sTop,n); case SOUTH -> box(a,0,p,b,sTop,16);
                        case WEST -> box(0,0,a,n,sTop,b); case EAST -> box(p,0,a,16,sTop,b);
                        default -> Shapes.empty();
                    };
                }
            }
            for (int mask=0;mask<64;mask++) {
                if (r == 8 || mask == 0) {
                    UNIFORM_SHAPES[r][mask] = CORES[r];
                } else {
                    VoxelShape s = CORES[r];
                    for (Direction d:DIRECTIONS) {
                        if ((mask & (1 << d.ordinal())) != 0) s = Shapes.joinUnoptimized(s, SLEEVES[r][r][d.ordinal()], BooleanOp.OR);
                    }
                    UNIFORM_SHAPES[r][mask] = s.optimize();
                }
            }
        }
    }
    private final WoodFamily family;
    private final boolean stripped;
    public DynamicBranchBlock(WoodFamily family, boolean stripped, Properties properties) {
        super(properties);
        this.family = family; this.stripped = stripped;
        registerDefaultState(nodeState(1,false,0));
    }
    public WoodFamily family() { return family; }
    @Override protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        DeadwoodDecay.tick(level, pos);
    }
    public boolean stripped() { return stripped; }
    public static BooleanProperty connection(Direction direction) { return LINKS[direction.ordinal()]; }
    public static int radius(BlockState state) {
        return state.getValue(state.getBlock() instanceof DynamicSurfaceRootBlock ? DynamicSurfaceRootBlock.ROOT_RADIUS : RADIUS);
    }
    /** The log tag also includes twigs and roots. Vanilla still checks the tag and axis. */
    public static boolean supportsHeart(BlockState state, Direction towardHeart) {
        return !(state.getBlock() instanceof DynamicBranchBlock branch)
                || branch.family == WoodFamily.PALE_OAK && !branch.surfaceRoot() && radius(state) >= 6
                && state.getValue(connection(towardHeart));
    }

    public static boolean supportsResin(BlockState state) {
        return !(state.getBlock() instanceof DynamicBranchBlock branch)
                || !branch.surfaceRoot() && radius(state) == 8;
    }

    private boolean surfaceRoot() { return this instanceof DynamicSurfaceRootBlock; }
    public static void declareState(StateDefinition.Builder<Block,BlockState> builder, boolean root) {
        builder.add(root ? DynamicSurfaceRootBlock.ROOT_RADIUS : RADIUS, WATERLOGGED);
        builder.add(LINKS);
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        declareState(builder,surfaceRoot());
    }
    /** DOWN, UP, NORTH, SOUTH, WEST, EAST in graph/Direction order. */
    public BlockState nodeState(int r, boolean waterlogged, int mask) {
        if (r<1 || r>(surfaceRoot()?6:8) || (mask & ~63)!=0) throw new IllegalArgumentException("Invalid wood node");
        BlockState state = getStateDefinition().any()
                .setValue(surfaceRoot()?DynamicSurfaceRootBlock.ROOT_RADIUS:RADIUS,r)
                .setValue(WATERLOGGED,waterlogged && r<8);
        for (Direction d:DIRECTIONS) state=state.setValue(connection(d),(mask & (1<<d.ordinal()))!=0);
        return state;
    }
    /** Replace the material only. The original graph edges, thickness and retained water survive. */
    public BlockState strippedState(BlockState current) {
        return surfaceRoot() || stripped ? current : TreeBlocks.branch(family,true).withPropertiesOf(current);
    }
    public static boolean canConnect(BlockState source, Direction direction, BlockState neighbor) {
        return canConnect(null, null, source, direction, neighbor);
    }
    public static boolean canConnect(BlockGetter level, BlockPos pos, BlockState source, Direction direction, BlockState neighbor) {
        if (!(source.getBlock() instanceof DynamicBranchBlock ours)) return false;
        if (neighbor.getBlock() instanceof DynamicBranchBlock theirs) {
            // Keep a reciprocal lightning scar through stripping, without grafting touching trees.
            boolean charred = (ours.family == WoodFamily.DARK_OAK || theirs.family == WoodFamily.DARK_OAK)
                    && source.getValue(connection(direction));
            return (ours.family == theirs.family || charred) && neighbor.getValue(connection(direction.getOpposite()));
        }
        if (neighbor.getBlock() instanceof DynamicRootySoilBlock)
            return direction==Direction.DOWN
                    && (level != null && pos != null
                        ? CharredWood.matchesRoot(level, pos, ours.family, neighbor)
                        : ours.family==WoodFamily.of(DynamicRootySoilBlock.species(neighbor)));
        return neighbor.is(Blocks.CREAKING_HEART)
                && direction.getAxis()==neighbor.getValue(net.minecraft.world.level.block.CreakingHeartBlock.AXIS)
                && supportsHeart(source,direction);
    }
    static boolean rootFooting(BlockGetter level, BlockPos pos, BlockState below) {
        return !(below.getBlock() instanceof DynamicBranchBlock)
                && !(below.getBlock() instanceof DynamicRootySoilBlock)
                && below.isFaceSturdy(level, pos, Direction.UP);
    }

    // A cliff drape starts with a centered thin branch above a vertical root. Only keep
    // its existing link into the buried root conduit, never graft adjacent branches.
    private boolean drapeTop(BlockGetter level, BlockPos pos, BlockState state, BlockState neighbor) {
        if (!state.getValue(connection(Direction.DOWN))
                || !(neighbor.is(Blocks.ROOTED_DIRT) || neighbor.is(Blocks.MUDDY_MANGROVE_ROOTS))) return false;
        BlockState below = level.getBlockState(pos.below());
        return below.getBlock() instanceof DynamicSurfaceRootBlock root && root.family() == family
                && below.getValue(connection(Direction.UP));
    }

    @Override protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks,
            BlockPos pos, Direction side, BlockPos neighborPos, BlockState neighbor, RandomSource random) {
        if (state.getValue(WATERLOGGED) && radius(state)<8)
            ticks.scheduleTick(pos,Fluids.WATER,Fluids.WATER.getTickDelay(level));
        if (level instanceof ServerLevel server) {
            if (surfaceRoot() && (side == Direction.DOWN && !neighbor.isFaceSturdy(level, neighborPos, Direction.UP)
                    || neighbor.getFluidState().is(FluidTags.WATER))
                    && TreeDynamicsScheduler.liveChange(server, pos, neighborPos)) {
                TreeDynamicsScheduler.surfaceRootChanged(server, pos, state);
            } else if (!surfaceRoot() && side.getAxis().isHorizontal() && neighbor.getFluidState().is(FluidTags.WATER)
                    && TreeDynamicsScheduler.liveChange(server, pos, neighborPos)
                    && server.getBlockState(pos.below()).getBlock() instanceof DynamicRootySoilBlock) {
                TreeDynamicsScheduler.enqueue(server, pos.below(), TreeDynamicsScheduler.Trigger.SUBSTRATE_OR_WATER_CHANGE);
            }
        }
        boolean old=state.getValue(connection(side));
        boolean deadwoodTip=old && !surfaceRoot() && radius(state)<=3 && !state.getValue(LINKS[Direction.UP.ordinal()]);
        // A stripped stump uses the branch palette, which has a stripped variant.
        // Preserve an existing bearing even on a thick or two-high stump, never add one.
        boolean grounded=side==Direction.DOWN && (surfaceRoot() || deadwoodTip || stripped && old)
                && rootFooting(level,neighborPos,neighbor);
        boolean ceiling=side==Direction.UP && surfaceRoot() && old && !(neighbor.getBlock() instanceof DynamicBranchBlock)
                && !(neighbor.getBlock() instanceof DynamicRootySoilBlock)
                && neighbor.isFaceSturdy(level,neighborPos,Direction.DOWN);
        boolean wall=side.getAxis().isHorizontal() && old
                && (surfaceRoot() || deadwoodTip && drapeTop(level,pos,state,neighbor))
                && !(neighbor.getBlock() instanceof DynamicBranchBlock)
                && !(neighbor.getBlock() instanceof DynamicRootySoilBlock)
                && neighbor.isFaceSturdy(level,neighborPos,side.getOpposite());
        boolean link=grounded || ceiling || wall || old && canConnect(level,pos,state,side,neighbor);
        // Ceiling-hanging underground cave roots: if upper support disappears and there is no horizontal anchor
        // and the block does not rest directly on solid ground (a grounded snag foot stays standing),
        // drop cleanly (cascading down the hanging shaft) instead of leaving floating chandeliers in cave air.
        if (surfaceRoot() && side == Direction.UP && old && !link
                && !state.getValue(LINKS[Direction.NORTH.ordinal()])
                && !state.getValue(LINKS[Direction.SOUTH.ordinal()])
                && !state.getValue(LINKS[Direction.WEST.ordinal()])
                && !state.getValue(LINKS[Direction.EAST.ordinal()])) {
            BlockPos belowPos = pos.below();
            BlockState below = level.getBlockState(belowPos);
            boolean restingOnGround = state.getValue(LINKS[Direction.DOWN.ordinal()])
                    && !(below.getBlock() instanceof DynamicBranchBlock)
                    && below.isFaceSturdy(level, belowPos, Direction.UP);
            if (!restingOnGround) {
                return state.getValue(WATERLOGGED) ? Blocks.WATER.defaultBlockState() : Blocks.AIR.defaultBlockState();
            }
        }
        return old==link ? state : state.setValue(connection(side),link);
    }
    public static VoxelShape coreShape(int r) { return CORES[r]; }
    public static VoxelShape sleeveShape(int r,int neighborRadius,Direction dir) {
        return SLEEVES[r][Math.min(r,neighborRadius)][dir.ordinal()];
    }
    // Direct-mapped, bounded and shared by wood families. Roots use a separate table because
    // grounded sleeves have different geometry. Never retain a world, state or position.
    private static final ShapeCache TAPERED = new ShapeCache(2048);

    static final class ShapeCache {
        private record Entry(int key, VoxelShape shape) {}
        private final java.util.concurrent.atomic.AtomicReferenceArray<Entry> slots;
        ShapeCache(int size) {
            slots = new java.util.concurrent.atomic.AtomicReferenceArray<>(size);
        }
        VoxelShape shape(BlockGetter level, BlockPos pos, int r, int mask, VoxelShape[] cores,
                         VoxelShape[][][] sleeves, VoxelShape[][][] collars, VoxelShape[][] uniform, Direction[] faces) {
            // Only radii 2..7 arrive here. Zero denotes a missing connection. Re-read
            // every link so growth, pruning and adjacent chunk changes take effect immediately.
            var cursor = new BlockPos.MutableBlockPos();
            boolean selfGrounded = collars != null && (mask & (1 << Direction.DOWN.ordinal())) != 0;
            int key = r << 22;
            int collarMask = 0;
            boolean tapered = false;
            for (int i=0; i<faces.length; i++) {
                if ((mask & (1 << i)) == 0) continue;
                BlockState neighbor=level.getBlockState(cursor.setWithOffset(pos,faces[i]));
                int sr=neighbor.getBlock() instanceof DynamicBranchBlock ? Math.min(r,radius(neighbor)) : r;
                if (selfGrounded && faces[i].getAxis().isHorizontal()
                        && neighbor.getBlock() instanceof DynamicSurfaceRootBlock nbRoot
                        && nbRoot.family() != WoodFamily.MANGROVE
                        && neighbor.getValue(connection(Direction.DOWN))
                        && !neighbor.getValue(connection(Direction.UP))) {
                    collarMask |= 1 << (faces[i].ordinal() - 2);
                    tapered = true;
                }
                tapered |= sr < r;
                key |= sr << (3*i);
            }
            if (!tapered) return uniform[r][mask];
            key |= collarMask << 18;
            int hash=key*0x9e3779b9;
            int slot=(hash ^ (hash >>> 16)) & (slots.length()-1);
            var entry=slots.get(slot);
            if (entry!=null && entry.key==key) return entry.shape;
            VoxelShape shape=cores[r];
            for (int i=0; i<faces.length; i++) {
                int sr=(key >>> (3*i)) & 7;
                if (sr!=0) {
                    int ord = faces[i].ordinal();
                    boolean lowCollar = collars != null && ord >= 2 && ((collarMask & (1 << (ord - 2))) != 0) && sr <= 6;
                    VoxelShape arm = lowCollar ? collars[r][sr][ord] : sleeves[r][sr][ord];
                    shape=Shapes.joinUnoptimized(shape,arm,BooleanOp.OR);
                }
            }
            shape=shape.optimize();
            slots.set(slot,new Entry(key,shape));
            return shape;
        }
    }
    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        int r=radius(state);
        if (r==8) return CORES[8];
        int mask=0;
        for (Direction d:DIRECTIONS) if (state.getValue(connection(d))) mask |= 1 << d.ordinal();
        if (mask==0 || r==1 || !(level instanceof Level)) return UNIFORM_SHAPES[r][mask];
        return TAPERED.shape(level,pos,r,mask,CORES,SLEEVES,COLLAR_SLEEVES,UNIFORM_SHAPES,DIRECTIONS);
    }
    @Override protected VoxelShape getCollisionShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext ctx) {
        return radius(state)==1 ? Shapes.empty() : getShape(state,level,pos,ctx);
    }
    @Override protected boolean propagatesSkylightDown(BlockState state) {
        return radius(state)<8 && !state.getValue(WATERLOGGED);
    }
    @Override protected int getLightDampening(BlockState state) {
        return radius(state)==8 ? 15 : state.getValue(WATERLOGGED) ? 1 : 0;
    }
    @Override protected FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED) && radius(state)<8 ? Fluids.WATER.getSource() : Fluids.EMPTY.defaultFluidState();
    }
    @Override public boolean canPlaceLiquid(LivingEntity entity,BlockGetter level,BlockPos pos,BlockState state,FluidState fluid) {
        return radius(state)<8 && !state.getValue(WATERLOGGED) && SimpleWaterloggedBlock.super.canPlaceLiquid(entity,level,pos,state,fluid);
    }
    @Override public boolean placeLiquid(LevelAccessor level,BlockPos pos,BlockState state,FluidState fluid) {
        return radius(state)<8 && SimpleWaterloggedBlock.super.placeLiquid(level,pos,state,fluid);
    }
    @Override protected ItemStack getCloneItemStack(LevelReader level,BlockPos pos,BlockState state,boolean includeData) {
        var timber=level instanceof ServerLevel server ? CharredWood.timber(server,pos,family) : family;
        return new ItemStack(timber.log(stripped));
    }
    @Override protected float getDestroyProgress(BlockState state,Player player,BlockGetter level,BlockPos pos) {
        return (float)(super.getDestroyProgress(state,player,level,pos)/TreeFeller.workAt(level,pos,state));
    }
    @Override public BlockState playerWillDestroy(Level level,BlockPos pos,BlockState state,Player player) {
        var result=super.playerWillDestroy(level,pos,state,player);
        if(level instanceof ServerLevel server)TreeFeller.fell(server,pos,player);
        return result;
    }
    @Override protected void onExplosionHit(BlockState state, ServerLevel level, BlockPos pos, Explosion explosion,
                                            BiConsumer<ItemStack, BlockPos> drops) {
        if (!TreeDestruction.canDestroy(explosion.getBlockInteraction())
                || !level.hasChunkAt(pos) || level.getBlockState(pos) != state) return;
        var cut = TreeDestruction.plan(level, pos, state);
        super.onExplosionHit(state, level, pos, explosion, drops);
        TreeDestruction.afterExplosion(level, pos, cut, explosion, drops);
    }
    @Override protected InteractionResult useItemOn(ItemStack stack,BlockState state,Level level,BlockPos pos,
            Player player,InteractionHand hand,BlockHitResult hit) {
        if(!stripped && !surfaceRoot() && stack.is(ItemTags.AXES)){
            if(!level.isClientSide()){
                var material=level instanceof ServerLevel server ? CharredWood.timber(server,pos,family) : family;
                var next=TreeBlocks.branch(material,true).withPropertiesOf(state);
                if(level.setBlock(pos,next,Block.UPDATE_ALL)){
                    level.playSound(null,pos,SoundEvents.AXE_STRIP,SoundSource.BLOCKS,1f,1f);
                    level.gameEvent(GameEvent.BLOCK_CHANGE,pos,GameEvent.Context.of(player,next));
                    stack.hurtAndBreak(1,player,hand);
                }
            }
            return InteractionResult.SUCCESS;
        }
        return super.useItemOn(stack,state,level,pos,player,hand,hit);
    }
    @Override public boolean isValidBonemealTarget(LevelReader level,BlockPos pos,BlockState state,BonemealSource source) {
        if(surfaceRoot() || radius(state)>4)return false;
        var soil=level.getBlockState(pos.below());
        return soil.getBlock() instanceof DynamicRootySoilBlock
                && soil.getValue(DynamicRootySoilBlock.STAGE)<15
                && WoodFamily.of(DynamicRootySoilBlock.species(soil))==family
                && (!(level instanceof ServerLevel server) || TreeVitality.get(server,pos.below()).stage()!=Stage.SNAG);
    }
    @Override public boolean isBonemealSuccess(Level level,RandomSource random,BlockPos pos,BlockState state,BonemealSource source) {
        return true;
    }
    @Override public void performBonemeal(ServerLevel level,RandomSource random,BlockPos pos,BlockState state,BonemealSource source) {
        if(isValidBonemealTarget(level,pos,state,source))LiveTreeGrowthRuntime.pulse(level,pos.below(),true);
    }
}
