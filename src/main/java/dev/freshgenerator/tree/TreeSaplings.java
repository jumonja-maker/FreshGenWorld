package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.AzaleaNocturnalCycle;
import dev.freshgenerator.core.tree.TreeSpecies;
import dev.freshgenerator.underground.FreshWorld;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.MangrovePropaguleBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Native saplings keep their item, placement, pot and hanging-propagule behavior. */
public final class TreeSaplings {
    private TreeSaplings(){}
    public static Block saplingBlock(TreeSpecies s){
        return switch(s){
            case OAK->Blocks.OAK_SAPLING;
            case DARK_OAK->Blocks.DARK_OAK_SAPLING;
            case BIRCH->Blocks.BIRCH_SAPLING;
            case POPLAR->Blocks.POPLAR_SAPLING;
            case SPRUCE,PINE->Blocks.SPRUCE_SAPLING;
            case JUNGLE->Blocks.JUNGLE_SAPLING;
            case ACACIA->Blocks.ACACIA_SAPLING;
            case CHERRY->Blocks.CHERRY_SAPLING;
            case PALE_OAK->Blocks.PALE_OAK_SAPLING;
            case MANGROVE->Blocks.MANGROVE_PROPAGULE;
            case AZALEA->Blocks.AZALEA;
        };
    }
    public static Block saplingBlock(WoodFamily f){
        return switch(f){
            case OAK->Blocks.OAK_SAPLING;
            case DARK_OAK->Blocks.DARK_OAK_SAPLING;
            case BIRCH->Blocks.BIRCH_SAPLING;
            case POPLAR->Blocks.POPLAR_SAPLING;
            case SPRUCE->Blocks.SPRUCE_SAPLING;
            case JUNGLE->Blocks.JUNGLE_SAPLING;
            case ACACIA->Blocks.ACACIA_SAPLING;
            case CHERRY->Blocks.CHERRY_SAPLING;
            case PALE_OAK->Blocks.PALE_OAK_SAPLING;
            case MANGROVE->Blocks.MANGROVE_PROPAGULE;
            case AZALEA->Blocks.AZALEA;
        };
    }
    static TreeSpecies species(ServerLevel world,BlockPos p,BlockState b){
        if(b.is(Blocks.OAK_SAPLING))return TreeSpecies.OAK;
        if(b.is(Blocks.DARK_OAK_SAPLING))return TreeSpecies.DARK_OAK;
        if(b.is(Blocks.BIRCH_SAPLING))return TreeSpecies.BIRCH;
        if(b.is(Blocks.POPLAR_SAPLING))return TreeSpecies.POPLAR;
        if(b.is(Blocks.SPRUCE_SAPLING))return world.getBiome(p).unwrapKey().map(k->k.identifier().getPath().equals("old_growth_pine_taiga")).orElse(false)?TreeSpecies.PINE:TreeSpecies.SPRUCE;
        if(b.is(Blocks.JUNGLE_SAPLING))return TreeSpecies.JUNGLE;
        if(b.is(Blocks.ACACIA_SAPLING))return TreeSpecies.ACACIA;
        if(b.is(Blocks.CHERRY_SAPLING))return TreeSpecies.CHERRY;
        if(b.is(Blocks.PALE_OAK_SAPLING))return TreeSpecies.PALE_OAK;
        if(b.is(Blocks.MANGROVE_PROPAGULE)&&!b.getValue(MangrovePropaguleBlock.HANGING))return TreeSpecies.MANGROVE;
        if(b.is(Blocks.AZALEA)||b.is(Blocks.FLOWERING_AZALEA))return TreeSpecies.AZALEA;
        return null;
    }
    private static boolean groupSpecies(TreeSpecies s){
        return s==TreeSpecies.DARK_OAK||s==TreeSpecies.PALE_OAK||s==TreeSpecies.SPRUCE||s==TreeSpecies.PINE||s==TreeSpecies.JUNGLE;
    }
    /** Return true when handled in this world, including an obstructed sapling that should wait. */
    public static boolean advance(ServerLevel world,BlockPos p,BlockState state){
        return advance(world,p,state,false);
    }
    public static boolean advance(ServerLevel world,BlockPos p,BlockState state,boolean bonemeal){
        if(!dev.freshgenerator.underground.FreshWorldSettings.supportsLivingTrees(world,world.getChunkSource().getGenerator()))return false;
        if(!bonemeal && !dev.freshgenerator.underground.FreshWorldSettings.of(world).treeLiveGrowthEnabled())return true;
        // Scheduled ticks can outlive a sapling. A stale tick must not plant over a new occupant.
        if(!world.hasChunkAt(p) || !world.getWorldBorder().isWithinBounds(p) || world.getBlockState(p)!=state)return true;
        var species=species(world,p,state);if(species==null)return false;
        if(species==TreeSpecies.AZALEA){
            if(!AzaleaNocturnalCycle.canSaplingAdvance(
                    world.getOverworldClockTime(),
                    world.dimensionType().hasFixedTime(),
                    world.getBrightness(LightLayer.SKY,p.above()),
                    world.getBrightness(LightLayer.BLOCK,p.above()),
                    bonemeal))return true;
        }else if(world.getMaxLocalRawBrightness(p.above())<9){
            return true;
        }
        BlockPos anchor=p;boolean group=false;
        if(groupSpecies(species)){
            // Stable NW corner, regardless of which of four saplings receives a tick.
            search:for(int dx=-1;dx<=0;dx++)for(int dz=-1;dz<=0;dz++){
                var q=p.offset(dx,0,dz);if(!world.hasChunkAt(q)||!world.hasChunkAt(q.east())||!world.hasChunkAt(q.south())||!world.hasChunkAt(q.east().south()))continue;
                if(world.getWorldBorder().isWithinBounds(q) && world.getWorldBorder().isWithinBounds(q.east().south())
                        && world.getBlockState(q).is(state.getBlock())&&world.getBlockState(q.east()).is(state.getBlock())
                        &&world.getBlockState(q.south()).is(state.getBlock())&&world.getBlockState(q.east().south()).is(state.getBlock())){
                    anchor=q;group=true;break search;
                }
            }
            if(group && !anchor.equals(p)) {
                var anchoredSpecies=species(world,anchor,state);
                if(anchoredSpecies!=null)species=anchoredSpecies;
            }
        }
        if(LiveTreeGrowthRuntime.plant(world,anchor,species,group,bonemeal)&&group){
            for(int dx=0;dx<2;dx++)for(int dz=0;dz<2;dz++)if(dx+dz>0){
                var q=anchor.offset(dx,0,dz);
                if(world.getBlockState(q).is(state.getBlock()))world.removeBlock(q,false);
            }
        }
        return true;
    }
}
