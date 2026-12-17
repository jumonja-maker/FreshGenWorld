package dev.freshgenerator.mixin;

import dev.freshgenerator.core.tree.AzaleaNocturnalCycle;
import dev.freshgenerator.tree.TreeSaplings;
import dev.freshgenerator.underground.FreshWorld;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.AzaleaBlock;
import net.minecraft.world.level.block.BonemealSource;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Player-planted and self-seeded azaleas grow on nocturnal ticks; bonemeal works at any hour. */
@Mixin(AzaleaBlock.class)
abstract class LivingAzaleaMixin extends VegetationBlock {
    protected LivingAzaleaMixin(Properties properties){super(properties);}
    @Inject(method="performBonemeal",at=@At("HEAD"),cancellable=true)
    private void freshgenerator$fertilize(ServerLevel level,RandomSource random,BlockPos p,BlockState state,BonemealSource source,CallbackInfo ci){
        if(TreeSaplings.advance(level,p,state,true))ci.cancel();
    }
    @Override public void setPlacedBy(Level level,BlockPos pos,BlockState state,LivingEntity placer,ItemStack stack){
        super.setPlacedBy(level,pos,state,placer,stack);
        if(placer instanceof Player && level instanceof ServerLevel server
                && dev.freshgenerator.underground.FreshWorldSettings.supportsLivingTrees(server,server.getChunkSource().getGenerator())){
            long clock=server.getOverworldClockTime();
            boolean fixed=server.dimensionType().hasFixedTime();
            int delay=AzaleaNocturnalCycle.isNocturnalGrowthWindow(clock,fixed)
                    ? 400+server.getRandom().nextInt(801)
                    : AzaleaNocturnalCycle.ticksUntilGrowthRetry(clock,fixed,server.getRandom().nextInt(1601));
            level.scheduleTick(pos,state.getBlock(),delay);
        }
    }
    @Override protected void tick(BlockState state,ServerLevel level,BlockPos pos,RandomSource random){
        super.tick(state,level,pos,random);
        if(TreeSaplings.advance(level,pos,state,false)&&level.getBlockState(pos).is(state.getBlock())){
            int delay=AzaleaNocturnalCycle.ticksUntilGrowthRetry(
                    level.getOverworldClockTime(),level.dimensionType().hasFixedTime(),random.nextInt(1601));
            level.scheduleTick(pos,state.getBlock(),delay);
        }
    }
}
