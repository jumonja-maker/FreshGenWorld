package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeSpecies;
import dev.freshgenerator.core.tree.TreeVitalityModel.Stage;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BonemealableBlock;
import net.minecraft.world.level.block.BonemealSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.*;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.loot.LootParams;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;

/** Rootstock and age of one living tree. The substrate is recoverable from the state alone. */
public final class DynamicRootySoilBlock extends Block implements BonemealableBlock {
    public enum Substrate implements StringRepresentable {
        DIRT(Blocks.DIRT), GRASS(Blocks.GRASS_BLOCK), SNOWY_GRASS(Blocks.GRASS_BLOCK), PODZOL(Blocks.PODZOL),
        COARSE_DIRT(Blocks.COARSE_DIRT), ROOTED_DIRT(Blocks.ROOTED_DIRT), MUD(Blocks.MUD),
        MUDDY_MANGROVE(Blocks.MUDDY_MANGROVE_ROOTS), MOSS(Blocks.MOSS_BLOCK),
        PALE_MOSS(Blocks.PALE_MOSS_BLOCK), MYCELIUM(Blocks.MYCELIUM), SAND_SOIL(Blocks.SAND);
        private static final Substrate[] ALL = values();
        private final Block vanilla;
        private final String id = name().toLowerCase(Locale.ROOT);
        Substrate(Block vanilla) { this.vanilla = vanilla; }
        @Override public String getSerializedName() { return id; }
        public BlockState vanillaState() {
            BlockState state=vanilla.defaultBlockState();
            return this==SNOWY_GRASS ? state.setValue(BlockStateProperties.SNOWY,true) : state;
        }
        public static Substrate from(BlockState state) {
            if (state.is(Blocks.GRASS_BLOCK))
                return state.getValue(BlockStateProperties.SNOWY) ? SNOWY_GRASS : GRASS;
            for (Substrate s:ALL) if (state.is(s.vanilla)) return s;
            return null;
        }
    }
    /** Keeps the core free of Minecraft imports. */
    public enum Species implements StringRepresentable {
        OAK, DARK_OAK, BIRCH, POPLAR, SPRUCE, PINE, JUNGLE, ACACIA, CHERRY, MANGROVE, PALE_OAK, AZALEA;
        private final TreeSpecies profile=TreeSpecies.valueOf(name());
        @Override public String getSerializedName() { return profile.id(); }
        public TreeSpecies profile() { return profile; }
    }
    public static final EnumProperty<Substrate> SUBSTRATE=EnumProperty.create("substrate",Substrate.class);
    public static final EnumProperty<Species> SPECIES=EnumProperty.create("species",Species.class);
    public static final IntegerProperty STAGE=IntegerProperty.create("stage",0,15);

    public DynamicRootySoilBlock(Properties properties) {
        super(properties);
        registerDefaultState(getStateDefinition().any().setValue(SUBSTRATE,Substrate.DIRT)
                .setValue(SPECIES,Species.OAK).setValue(STAGE,0));
    }
    public static void declareState(StateDefinition.Builder<Block,BlockState> builder) {
        builder.add(SUBSTRATE,SPECIES,STAGE);
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        declareState(builder);
    }
    public static BlockState stateFor(BlockState soil, TreeSpecies species, int stage) {
        Substrate type=Substrate.from(soil);
        if(type==null)return null;
        return TreeBlocks.ROOTY_SOIL.defaultBlockState().setValue(SUBSTRATE,type)
                .setValue(SPECIES,Species.valueOf(species.name())).setValue(STAGE,stage);
    }
    public static TreeSpecies species(BlockState soil) { return soil.getValue(SPECIES).profile; }
    public static BlockState restore(BlockState soil) { return soil.getValue(SUBSTRATE).vanillaState(); }
    @Override protected BlockState updateShape(BlockState state,LevelReader level,ScheduledTickAccess ticks,
            BlockPos pos,Direction side,BlockPos neighborPos,BlockState neighbor,RandomSource random) {
        if(side==Direction.UP && (!(neighbor.getBlock() instanceof DynamicBranchBlock b)
                || !CharredWood.matchesRoot(level,neighborPos,b.family(),state)))return restore(state);
        if (level instanceof ServerLevel server && TreeDynamicsScheduler.liveChange(server, pos, neighborPos)
                && (neighbor.getFluidState().is(FluidTags.WATER)
                || side != Direction.UP && (neighbor.isAir() || (TreeVitality.hasRecord(server, pos)
                && neighbor.isFaceSturdy(level, neighborPos, side.getOpposite()))))) {
            TreeDynamicsScheduler.enqueue(server, pos, TreeDynamicsScheduler.Trigger.SUBSTRATE_OR_WATER_CHANGE);
        }
        return state;
    }
    @Override protected ItemStack getCloneItemStack(LevelReader level,BlockPos pos,BlockState state,boolean includeData) {
        return new ItemStack(restore(state).getBlock());
    }
    private static boolean hasStem(BlockGetter level,BlockPos soil,BlockState state) {
        BlockPos stem=soil.above();
        var top=level.getBlockState(stem);
        return top.getBlock() instanceof DynamicBranchBlock b && !(b instanceof DynamicSurfaceRootBlock)
                && CharredWood.matchesRoot(level,stem,b.family(),state);
    }
    @Override protected float getDestroyProgress(BlockState state,Player player,BlockGetter level,BlockPos pos) {
        float soil=super.getDestroyProgress(state,player,level,pos);
        if(!hasStem(level,pos,state))return soil;
        var stem=pos.above();
        return Math.min(soil,level.getBlockState(stem).getDestroyProgress(player,level,stem));
    }
    @Override protected boolean isRandomlyTicking(BlockState state) {
        return true;
    }
    @Override protected void randomTick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random) {
        int stage=state.getValue(STAGE);
        var stemState=level.getBlockState(pos.above());
        boolean strippedStem=stemState.getBlock() instanceof DynamicBranchBlock sb && sb.stripped();
        if (strippedStem) {
            if (TreeVitality.hasRecord(level, pos)) {
                TreeVitality.remove(level, pos);
                CrownMemory.save(level, pos, CrownMemory.EMPTY);
                TreeDynamicsScheduler.forget(level, pos);
            }
            return;
        }
        if (stage==15 && random.nextInt(12)==0 && level.getGameTime()-CrownMemory.get(level,pos).lastTick()>=24000
                && TreeVitality.get(level,pos).stage()!=Stage.SNAG)
            TreeDynamicsScheduler.enqueue(level,pos,TreeDynamicsScheduler.Trigger.VITALITY_RECHECK);
        if (TreeVitality.hasRecord(level, pos)) {
            boolean storm = level.isThundering();
            if (random.nextInt(storm ? 4 : 16) == 0) {
                TreeDynamicsScheduler.enqueue(level, pos, storm ? TreeDynamicsScheduler.Trigger.STORM
                        : TreeDynamicsScheduler.Trigger.VITALITY_RECHECK);
            }
            if (TreeVitality.get(level, pos).stage() != Stage.HEALTHY) {
                if (!hasStem(level, pos, state)) level.setBlock(pos,restore(state),Block.UPDATE_ALL);
                return;
            }
        } else if (stage == 15 && random.nextInt(48) == 0 && TreeDynamicsScheduler.possibleStress(level, pos)) {
            TreeDynamicsScheduler.enqueue(level, pos, TreeDynamicsScheduler.Trigger.VITALITY_RECHECK);
        }
        if(stage==15) {
            if(random.nextInt(24)!=0)return;
            if(hasStem(level,pos,state)) LiveTreeGrowthRuntime.trySelfSeed(level,pos,species(state),random);
            else level.setBlock(pos,restore(state),Block.UPDATE_ALL);
            return;
        }
        if(hasStem(level,pos,state)) {
            LiveTreeGrowthRuntime.pulse(level,pos,false);
        } else {
            level.setBlock(pos,restore(state),Block.UPDATE_ALL);
        }
    }
    @Override public boolean isValidBonemealTarget(LevelReader level,BlockPos pos,BlockState state,BonemealSource source) {
        return state.getBlock() instanceof DynamicRootySoilBlock && state.getValue(STAGE)<15 && hasStem(level,pos,state)
                && (!(level instanceof ServerLevel server) || TreeVitality.get(server, pos).stage() != Stage.SNAG);
    }
    @Override public boolean isBonemealSuccess(Level level,RandomSource random,BlockPos pos,BlockState state,BonemealSource source) {
        return true;
    }
    @Override public void performBonemeal(ServerLevel level,RandomSource random,BlockPos pos,BlockState state,BonemealSource source) {
        if(hasStem(level,pos,state))LiveTreeGrowthRuntime.pulse(level,pos,true);
    }
    @Override protected void affectNeighborsAfterRemoval(BlockState old,ServerLevel level,BlockPos pos,boolean piston) {
        super.affectNeighborsAfterRemoval(old,level,pos,piston);
        if (!level.getBlockState(pos).is(this)) {
            TreeWrites.afterRemoval(level,pos,p -> {
                CrownMemory.save(level,p,CrownMemory.EMPTY);
                PlantedCohorts.remove(level, p);
                TreeVitality.remove(level, p);
                TreeDynamicsScheduler.forget(level, p);
            });
        }
    }
    @Override public BlockState playerWillDestroy(Level level,BlockPos pos,BlockState state,Player player) {
        var result=super.playerWillDestroy(level,pos,state,player);
        if(level instanceof ServerLevel server && hasStem(server,pos,state)){
            var stem=pos.above();
            TreeFeller.fell(server,stem,player);
            server.removeBlock(stem,false);
        }
        return result;
    }
    // Delegate once for mining, destroyBlock and explosions, retaining the native tool and decay parameters.
    @Override protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        return restore(state).getDrops(params);
    }
    @Override protected void onExplosionHit(BlockState state, ServerLevel level, BlockPos pos, Explosion explosion,
                                            BiConsumer<ItemStack, BlockPos> drops) {
        if (!TreeDestruction.canDestroy(explosion.getBlockInteraction())
                || !level.hasChunkAt(pos) || level.getBlockState(pos) != state) return;
        var cut = TreeDestruction.plan(level, pos, state);
        super.onExplosionHit(state, level, pos, explosion,
                level.getGameRules().get(GameRules.BLOCK_DROPS) ? drops : (item, at) -> {});
        TreeDestruction.afterExplosion(level, pos, cut, explosion, drops);
    }
}
