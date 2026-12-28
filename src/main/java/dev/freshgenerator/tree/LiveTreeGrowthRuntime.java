package dev.freshgenerator.tree;

import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.core.tree.AzaleaNocturnalCycle;
import dev.freshgenerator.core.tree.TreeGrowthSolver;
import dev.freshgenerator.core.tree.TreeSiteForces;
import dev.freshgenerator.core.tree.TreeSpecies;
import dev.freshgenerator.core.tree.TreeVitalityModel.Stage;
import dev.freshgenerator.core.tree.TreeVoxelGraph;
import dev.freshgenerator.underground.FreshWorld;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import java.util.Set;

/** Root soil is the sole clock. Both cohort decoration and later growth replay the same
 * seeded physiological pulses, buffered without writing intermediate shapes to the world. */
public final class LiveTreeGrowthRuntime {
    private LiveTreeGrowthRuntime() { }

    /** Outcome of real-time shade evaluation on a growing tree's random tick. */
    public enum ShadeResponse { GROW_NORMAL, GROW_SLOW, STALL, WITHER }

    /** Pure light-stress decision for live sapling growth: bonemeal always works; open sky grows normally;
     * filtered canopy shade slows growth; pitch-dark shade stalls established trees and cleanly withers tiny
     * unlit wild saplings without touching player structures or torch-lit indoor gardens. */
    public static ShadeResponse evaluateShade(int apexSkyLight, int blockLight, int age, int minBranchLight,
                                              int ownNodes, boolean bonemeal, boolean nearArtificial) {
        if (bonemeal) return ShadeResponse.GROW_NORMAL;
        if (apexSkyLight >= Math.max(9, minBranchLight)) return ShadeResponse.GROW_NORMAL;
        if (apexSkyLight >= 5) return ShadeResponse.GROW_SLOW;
        if (age <= 4 && ownNodes <= 8 && blockLight < 7 && !nearArtificial) return ShadeResponse.WITHER;
        return ShadeResponse.STALL;
    }

    static int growthLight(TreeSpecies species,int sky,int block) {
        return species==TreeSpecies.AZALEA && block>=9 ? Math.max(sky,block) : sky;
    }

    public static long individualSeed(long worldSeed,BlockPos origin,TreeSpecies species) {
        return GradientNoise.mix(worldSeed ^ GradientNoise.mix(origin.asLong()) ^ (species.ordinal()+1L)*0x9e3779b97f4a7c15L);
    }
    /** Floor, so a nonrepresentable decoration age never skips its next pulse. */
    public static int stageAt(int pulses) {
        if(pulses<=0)return 0;
        int s=1;
        while(s<15 && TreeGrowthSolver.pulsesForStage(s+1)<=pulses)s++;
        return s;
    }
    public static boolean plant(ServerLevel level,BlockPos origin,TreeSpecies species,boolean giant) {
        return plant(level,origin,species,giant,false);
    }
    public static boolean plant(ServerLevel level,BlockPos origin,TreeSpecies species,boolean giant,boolean bonemeal) {
        if(!dev.freshgenerator.underground.FreshWorldSettings.supportsLivingTrees(level,level.getChunkSource().getGenerator())
                || !level.hasChunkAt(origin))return false;
        if(!level.isInsideBuildHeight(origin) || !level.getWorldBorder().isWithinBounds(origin))return false;
        BlockState[] cohort=TreeSaplings.candidates(level,origin,species,giant);
        if(cohort==null)return false;
        BlockPos soil=origin.below();
        if(DynamicRootySoilBlock.Substrate.from(level.getBlockState(soil))==null)return false;
        // A stale bonemeal or sapling callback can arrive immediately after a soil swap.
        // SAND_SOIL is shared with other families. Keep native cherry support rules.
        if(species==TreeSpecies.CHERRY && !net.minecraft.world.level.block.Blocks.CHERRY_SAPLING
                .defaultBlockState().canSurvive(level,origin))return false;
        TreeSiteForces site=TreeSiteSampler.sample(level,origin,species,giant);
        if(site==null)return false;
        LocalTreeBuffer.ReadOnlyProtection border=level.getWorldBorder()::isWithinBounds;
        var buffer=new LocalTreeBuffer(level,origin,species,site,border,giant,Set.of(),Set.of());
        if(species==TreeSpecies.AZALEA) {
            BlockPos tip=origin.above();
            if(!AzaleaNocturnalCycle.canSaplingAdvance(level.getOverworldClockTime(),level.dimensionType().hasFixedTime(),
                    level.getBrightness(LightLayer.SKY,tip),level.getBrightness(LightLayer.BLOCK,tip),bonemeal))return false;
        } else if(!bonemeal && buffer.light(0,0,0)<species.minBranchLight())return false;
        var solver=new TreeGrowthSolver(species,site,individualSeed(level.getSeed(),origin,species),buffer);
        TreeVoxelGraph g=solver.growToStage(1);
        if(!buffer.stage(g,1,false) || !buffer.consumeSaplings(cohort) || !buffer.flush())return false;
        if(giant)PlantedCohorts.add(level,soil);
        return true;
    }

    /** Keep the old one-in-three pace at normal moisture. Dry soil slows a juvenile but
     * never permanently locks it at its current stage. A wet bank is most valuable to
     * water-demanding families, whereas acacia and pine tolerate a dry site better. */
    static double growthChance(TreeSpecies species, double supply) {
        double response = switch (species) {
            case ACACIA, PINE -> .20;
            case MANGROVE, POPLAR, JUNGLE -> .36;
            default -> .29;
        };
        return 1.0 / 3.0 + response * (Math.clamp(supply, 0, 1) - .55);
    }

    public static boolean pulse(ServerLevel level,BlockPos soil,boolean bonemeal) {
        if(!dev.freshgenerator.underground.FreshWorldSettings.supportsLivingTrees(level,level.getChunkSource().getGenerator())
                || !level.hasChunkAt(soil))return false;
        if(!bonemeal && !dev.freshgenerator.underground.FreshWorldSettings.of(level).treeLiveGrowthEnabled())return false;
        BlockState stock=level.getBlockState(soil);
        if(!(stock.getBlock() instanceof DynamicRootySoilBlock) || TreeVitality.get(level,soil).stage()==Stage.SNAG)return false;
        int age=stock.getValue(DynamicRootySoilBlock.STAGE);
        // A mature crown now grows locally. Replaying the juvenile solver would undo its pruning.
        if(age==15)return false;
        BlockPos origin=soil.above(); TreeSpecies species=DynamicRootySoilBlock.species(stock);
        long seed=individualSeed(level.getSeed(),origin,species);
        int middle=TreeGrowthSolver.intermediatePulse(species,seed,age);
        if(!bonemeal) {
            if(species==TreeSpecies.AZALEA
                    && !AzaleaNocturnalCycle.isNocturnalGrowthWindow(level.getOverworldClockTime(),level.dimensionType().hasFixedTime())) {
                return false;
            }
            // Two shorter flushes instead of a single leap. Slightly longer overall, never double
            // the waiting time. Even at full moisture the adjusted chance stays below one.
            double roll=level.getRandom().nextDouble()/(middle==0 ? 1.0 : 1.7);
            if(roll>=growthChance(species,1))return false;
            if(roll>=growthChance(species,0)) {
                var water=RootWater.sample(level,soil,species);
                if(roll>=growthChance(species,water.complete()?water.supply():.55))return false;
            }
        }
        Set<BlockPos> own=TreeFeller.ownedWood(level,soil);
        if(own.isEmpty())return false;
        boolean giant=PlantedCohorts.contains(level,soil);
        Set<BlockPos> leaves=TreeFeller.growthLeaves(TreeFeller.read(level),own);
        if(leaves==null)return false;
        if(!bonemeal) {
            var apex=TreeSiteSampler.crownApex(level,origin,own,leaves);
            if(!level.hasChunkAt(apex))return false;
            int apexSky=level.getBrightness(LightLayer.SKY,apex);
            int blockLight=level.getBrightness(LightLayer.BLOCK,origin);
            boolean protectedShade=apexSky<5 && age<=4 && own.size()<=8 && blockLight<7
                    && (nearArtificial(level,soil,4) || PlayerBuildGuard.isShadedByArtificial(level,origin));
            // The nocturnal azalea is the only species allowed to grow by block light.
            // Sample the original bud as well: the stem itself can attenuate the light at its base.
            int budLight=species==TreeSpecies.AZALEA ? Math.max(level.getBrightness(LightLayer.BLOCK,origin.above()),
                    level.getBrightness(LightLayer.BLOCK,apex)) : 0;
            int available=growthLight(species,apexSky,Math.max(blockLight,budLight));
            var shade=evaluateShade(available,blockLight,age,species.minBranchLight(),own.size(),false,protectedShade);
            if(shade==ShadeResponse.STALL)return false;
            if(shade==ShadeResponse.GROW_SLOW && level.getRandom().nextInt(3)!=0)return false;
            if(shade==ShadeResponse.WITHER) {
                if(level.getRandom().nextInt(4)==0)witherCleanly(level,soil,stock,own,leaves);
                return false;
            }
        }
        TreeSiteForces site=TreeSiteSampler.sample(level,origin,species,giant,own,leaves);
        if(site==null)return false;
        LocalTreeBuffer.ReadOnlyProtection guard=p -> own.contains(p) || leaves.contains(p) || allowsDecoration(level,p);
        var buffer=new LocalTreeBuffer(level,origin,species,site,guard,giant,own,leaves);
        var solver=new TreeGrowthSolver(species,site,seed,buffer);
        boolean halfway=middle!=0 && PlantedCohorts.halfStep(level,soil);
        boolean first=middle!=0 && !halfway;
        if(age>0)buffer.remember(halfway ? solver.growTo(middle) : solver.growToStage(age));
        int next=first ? age : age+1;
        TreeVoxelGraph g=first ? solver.growTo(middle) : solver.growToStage(next);
        if(!buffer.stage(g,next,false))return false;
        if(first && buffer.unchangedStep()) {
            PlantedCohorts.setHalfStep(level,soil,true);
            return true;
        }
        boolean ok=buffer.flush();
        if(ok && middle!=0)PlantedCohorts.setHalfStep(level,soil,first);
        if(ok && !first && next==12 && !PlayerBuildGuard.nearBuild(level,soil,own)) {
            UndergroundRootSolver.grow(level,level.getChunkSource().getGenerator(),origin,species,site,g,
                    individualSeed(level.getSeed(),origin,species),p -> allowsDecoration(level,p));
        }
        if(ok && next==15 && !PlayerBuildGuard.nearBuild(level,soil,own)) {
            TreeCrownDecor.decorate(level,origin,species,site,g,
                    individualSeed(level.getSeed(),origin,species),p -> allowsDecoration(level,p));
        }
        if(ok && next>=6)TreeDynamicsScheduler.growth(level,soil);
        return ok;
    }

    private static boolean allowsDecoration(ServerLevel level,BlockPos p) {
        if(!level.hasChunkAt(p) || !level.getWorldBorder().isWithinBounds(p))return false;
        var state=level.getBlockState(p);
        return !PlayerBuildGuard.isArtificial(state)
                && (!(state.getBlock() instanceof DynamicBranchBlock b) || !b.stripped());
    }

    /** Cleanly removes a suppressed wild sapling that withered in pitch-dark canopy shade (zero floating leaves). */
    private static void witherCleanly(ServerLevel level,BlockPos soil,BlockState stock,Set<BlockPos> own,Set<BlockPos> leaves) {
        for(BlockPos lp:leaves) {
            if(level.hasChunkAt(lp) && level.getBlockState(lp).is(BlockTags.LEAVES))level.removeBlock(lp,false);
        }
        for(BlockPos wp:own) {
            if(level.hasChunkAt(wp) && level.getBlockState(wp).getBlock() instanceof DynamicBranchBlock)level.removeBlock(wp,false);
        }
        level.setBlock(soil,DynamicRootySoilBlock.restore(stock),Block.UPDATE_ALL);
        CrownMemory.save(level,soil,CrownMemory.EMPTY);
        PlantedCohorts.remove(level,soil);
        TreeVitality.remove(level,soil);
        TreeDynamicsScheduler.forget(level,soil);
    }

    /** Rare gap recruitment is independent of the player's unrestricted sapling placement. */
    public static boolean trySelfSeed(ServerLevel level,BlockPos soil,TreeSpecies species,RandomSource random) {
        if(!dev.freshgenerator.underground.FreshWorldSettings.supportsLivingTrees(level,level.getChunkSource().getGenerator())
                || !dev.freshgenerator.underground.FreshWorldSettings.of(level).treeSelfSeedingEnabled()
                || !level.hasChunkAt(soil) || TreeVitality.get(level,soil).stage()!=Stage.HEALTHY)return false;
        var stock=level.getBlockState(soil);
        if(!(stock.getBlock() instanceof DynamicRootySoilBlock) || DynamicRootySoilBlock.species(stock)!=species
                || stock.getValue(DynamicRootySoilBlock.STAGE)!=15)return false;
        var base=level.getBlockState(soil.above());
        if(!(base.getBlock() instanceof DynamicBranchBlock trunk) || trunk instanceof DynamicSurfaceRootBlock
                || trunk.family()!=WoodFamily.of(species))return false;
        var crown=CrownMemory.get(level,soil);
        if(crown.visits()>0 && crown.reserve()<30)return false;
        if(species==TreeSpecies.AZALEA) {
            if(!AzaleaNocturnalCycle.isNocturnalGrowthWindow(level.getOverworldClockTime(),level.dimensionType().hasFixedTime())
                    || !level.canSeeSky(soil.above()) || random.nextInt(4)!=0) {
                return false;
            }
        }
        return TreeRecruitment.disperse(level,soil,species,random);
    }

    static boolean nearArtificial(ServerLevel level,BlockPos center,int r) {
        return PlayerBuildGuard.nearArtificial(level,center,r);
    }

    static boolean isArtificialOrPath(BlockState s) {
        return PlayerBuildGuard.isArtificial(s);
    }

    /** Returns the graph actually submitted after all chunks, substrate and blockers pass
     * preflight. A rejected candidate leaves the entire area unchanged. */
    public static TreeVoxelGraph place(WorldGenLevel level,BlockPos origin,TreeSpecies species,TreeSiteForces site,
                                       int targetPulses,LocalTreeBuffer.Protection protection) {
        return place(level,origin,species,site,targetPulses,protection,false);
    }

    /** Worldgen placement with optional mature stage lock for special worldgen-only forms (giant cohorts
     * and understory bushes) so later random ticks preserve their full crown without replaying as normal saplings. */
    public static TreeVoxelGraph place(WorldGenLevel level,BlockPos origin,TreeSpecies species,TreeSiteForces site,
                                       int targetPulses,LocalTreeBuffer.Protection protection,boolean lockMature) {
        return place(level,origin,species,site,targetPulses,protection,lockMature,false);
    }

    /** Worldgen placement with optional mature stage lock and natural stem-exclusion filter that rejects
     * choked unbranched poles wedged underneath dominant rivals when even sub-canopy lateral release had no room. */
    public static TreeVoxelGraph place(WorldGenLevel level,BlockPos origin,TreeSpecies species,TreeSiteForces site,
                                       int targetPulses,LocalTreeBuffer.Protection protection,boolean lockMature,
                                       boolean rejectChokedPole) {
        if(targetPulses<1 || targetPulses>TreeGrowthSolver.MAX_AGE
                || !dev.freshgenerator.underground.FreshWorldSettings.supportsLivingTrees(level,level.getLevel().getChunkSource().getGenerator())
                || !level.hasChunkAt(origin) || !level.ensureCanWrite(origin)
                || DynamicRootySoilBlock.Substrate.from(level.getBlockState(origin.below()))==null)return null;
        try(var scratch=LocalTreeBuffer.Lookups.acquire()) {
            var buffer=new LocalTreeBuffer(level,origin,species,site,protection,false,Set.of(),Set.of(),scratch);
            var solver=new TreeGrowthSolver(species,site,individualSeed(level.getSeed(),origin,species),buffer);
            TreeVoxelGraph graph=solver.growTo(targetPulses);
            if(graph.size()==0 || graph.leafCount()==0)return null;
            int maxWoodY=0, branchNodes=0, maxHorizSpan=0;
            for(int i=0;i<graph.size();i++) {
                var k=graph.kind(i);
                if(k==TreeVoxelGraph.Kind.ROOT)continue;
                maxWoodY=Math.max(maxWoodY,graph.y(i));
                if(k==TreeVoxelGraph.Kind.BRANCH)branchNodes++;
                maxHorizSpan=Math.max(maxHorizSpan,Math.max(Math.abs(graph.x(i)),Math.abs(graph.z(i))));
            }
            if(targetPulses>=10 && site.heightLimit(species)>=7 && maxWoodY<3)return null;
            if(rejectChokedPole) {
                if(maxWoodY>=5 && (branchNodes<3 || (maxWoodY>=6 && maxHorizSpan<2)))return null;
                // Natural stem-exclusion: a canopy-stratum tree crushed well below half its intended stature underneath a
                // dominant neighbour cannot cram a full multi-bough crown under the canopy (keeps ~1.0.5 stand spacing & shader FPS).
                if(targetPulses>=18 && site.heightLimit(species)>=14 && species!=TreeSpecies.AZALEA
                        && (maxWoodY<6 || (solver.stalledBelowLeader()
                                && maxWoodY<Math.min(13,(int)Math.round(solver.intendedHeight()*0.55)))))return null;
            }
            int stage=lockMature ? 15 : stageAt(targetPulses);
            return buffer.stage(graph,stage,false) && buffer.flush() ? graph : null;
        }
    }
}
