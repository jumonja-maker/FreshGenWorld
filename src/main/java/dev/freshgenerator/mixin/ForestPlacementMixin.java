package dev.freshgenerator.mixin;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.freshgenerator.forest.ForestEnvironment;
import dev.freshgenerator.forest.ForestTelemetry;
import dev.freshgenerator.tree.DynamicDeadwood;
import dev.freshgenerator.ocean.OceanEnvironment;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.placement.FeaturePlacer;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.placement.PlacementModifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.injection.At;
import java.util.List;

/** Native biome, height, water and survival filters remain in control. Bounded
 * edge proposals use the native position filters, without moved candidates or retries.
 * Variant choice is coordinate-seeded; native tree generators
 * consume their normal randomness. Saplings, commands, nested features and other worlds
 * stay on the original path. The name check is only a cheap hint; identity is checked next.
 */
@Mixin(FeaturePlacer.class)
abstract class ForestPlacementMixin {
 @Shadow @Final private WorldGenLevel level;
 @Shadow @Final private ChunkGenerator generator;
 @Unique private boolean freshgenerator$forestChecked;
 @Unique private ForestEnvironment freshgenerator$forest;
 @Unique private boolean freshgenerator$oceanChecked;
 @Unique private OceanEnvironment freshgenerator$ocean;
 @Unique private OceanEnvironment freshgenerator$oceanEnvironment(){
  if(!freshgenerator$oceanChecked){freshgenerator$ocean=OceanEnvironment.create(level,generator);freshgenerator$oceanChecked=true;}
  return freshgenerator$ocean;
 }
 /** Identifier of a placed feature's configured feature, built once for both hooks of one placement (code audit 24.11
  * K-11: the string was built twice for every placed feature). */
 @Unique private PlacedFeature freshgenerator$hintFor;
 @Unique private String freshgenerator$hintValue;
 @Unique private String freshgenerator$hint(PlacedFeature placed){
  if(placed!=freshgenerator$hintFor){freshgenerator$hintValue=placed.feature().unwrapKey().map(k->k.identifier().toString()).orElse("");freshgenerator$hintFor=placed;}
  return freshgenerator$hintValue;
 }
 @Unique private ForestEnvironment freshgenerator$environment(){
  if(!freshgenerator$forestChecked){freshgenerator$forest=ForestEnvironment.create(level,generator);freshgenerator$forestChecked=true;}
  return freshgenerator$forest;
 }
 @Unique private boolean freshgenerator$landformChecked;
 @Unique private dev.freshgenerator.landform.LandformDensity.World freshgenerator$landforms;
 /** Fresh impact craters (user request 26.11): the forest of the blast zone is felled and burnt - no tree inside the
  * crater and on its rim, few up to three radii; part of the lost trees lie as charred trunks pointing away from the
  * centre. True when the tree must not grow here. */
 @Unique private boolean freshgenerator$blast(BlockPos at,Feature candidate){
  if(!freshgenerator$landformChecked){
   freshgenerator$landformChecked=true;
   if(generator instanceof net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator noise)
    freshgenerator$landforms=dev.freshgenerator.landform.LandformDensity.world(level.getLevel().getChunkSource().randomState(),noise.generatorSettings().value());
  }
  var world=freshgenerator$landforms;if(world==null)return false;
  var sites=world.near(at.getX(),at.getZ());if(sites.isEmpty())return false;
  double survival=dev.freshgenerator.core.LandformMaterials.blastSurvival(sites,at.getX(),at.getZ());
  if(survival>=1)return false;
  double roll=dev.freshgenerator.core.GradientNoise.unit(level.getSeed(),at.getX()*31L+7,at.getZ());
  if(roll<survival)return false;
  // An active volcano burns the trees where they stand (charred trunks); a fresh impact felled them away from the centre.
  if(roll<survival+(1-survival)*dev.freshgenerator.core.LandformMaterials.remains(sites,at.getX(),at.getZ())
          && dev.freshgenerator.underground.FreshWorldSettings.supportsLivingTrees(level,generator)
          && DynamicDeadwood.allTrees(candidate)){
   var timber=DynamicDeadwood.timber(candidate,level,at);
   if(timber!=null){
    if(dev.freshgenerator.core.LandformMaterials.volcanicBurn(sites,at.getX(),at.getZ()))DynamicDeadwood.snag(level,at,timber);
    else DynamicDeadwood.impact(level,at,sites,timber);
   }
  }
  return true;
 }
 @WrapOperation(method="place(Lnet/minecraft/world/level/levelgen/placement/PlacedFeature;Lnet/minecraft/util/RandomSource;Lnet/minecraft/core/BlockPos;Z)Z",
  at=@At(value="INVOKE",target="Lnet/minecraft/world/level/levelgen/placement/PlacedFeature;placement()Ljava/util/List;"),require=1)
 private List<PlacementModifier> freshgenerator$edgeCandidates(PlacedFeature placed,Operation<List<PlacementModifier>> original,
   PlacedFeature outer,RandomSource random,BlockPos origin,boolean biomeCheck){
  var modifiers=original.call(placed);if(!biomeCheck)return modifiers;
  String hint=freshgenerator$hint(placed);if(!ForestEnvironment.hint(hint))return modifiers;
  var forest=freshgenerator$environment();return forest==null?modifiers:forest.modifiers(placed,modifiers,origin);
 }
 @WrapOperation(method="place(Lnet/minecraft/world/level/levelgen/placement/PlacedFeature;Lnet/minecraft/util/RandomSource;Lnet/minecraft/core/BlockPos;Z)Z",
  at=@At(value="INVOKE",target="Lnet/minecraft/world/level/levelgen/feature/Feature;place(Lnet/minecraft/world/level/WorldGenLevel;Lnet/minecraft/world/level/chunk/ChunkGenerator;Lnet/minecraft/util/RandomSource;Lnet/minecraft/core/BlockPos;)Z"),require=2)
 private boolean freshgenerator$ecologicalForest(Feature feature,WorldGenLevel level,ChunkGenerator generator,
   RandomSource random,BlockPos at,Operation<Boolean> original,PlacedFeature placed,RandomSource sourceRandom,BlockPos origin,boolean biomeCheck){
  if(biomeCheck){
   // Guard vanilla mossy boulders (forest_rock) against breaking living tree trunks or leaving floating ferns across chunk borders.
   if(feature instanceof net.minecraft.world.level.levelgen.feature.BlockBlobFeature
           && dev.freshgenerator.underground.FreshWorld.is(generator)){
    return freshgenerator$safeBoulder(feature,level,generator,random,at,original);
   }
   String hint=freshgenerator$hint(placed);
   // 0.9.1: seagrass, kelp and warm reefs follow light (depth), ground and patches.
   if(OceanEnvironment.hint(hint)){
    var ocean=freshgenerator$oceanEnvironment();
    if(ocean!=null&&!ocean.retain(hint,at))return false;
   }
   if(ForestEnvironment.hint(hint)&&freshgenerator$blast(at,feature))return false;
   if(ForestEnvironment.hint(hint)){
    freshgenerator$environment();
    if(freshgenerator$forest!=null){
     if(!freshgenerator$forest.retain(placed,at))return false;
     PlacedFeature ecotone=freshgenerator$forest.ecotoneFeature(placed,at);
     if(ecotone!=null)return freshgenerator$forest.grow(placed,ecotone,at).place(level,generator,random,at);
     PlacedFeature replacement=freshgenerator$forest.replacement(placed,at);
     if(replacement!=null){
      boolean success=freshgenerator$forest.grow(placed,replacement,at).place(level,generator,random,at);
      ForestTelemetry.variant(replacement,success);return success;
     }
     feature=freshgenerator$forest.grow(placed,feature,at);
    }
   }
  }
  return original.call(feature,level,generator,random,at);
 }

 /** Prevents vanilla mossy boulders (forest_rock) from severing living tree trunks/roots across chunk borders,
  * and clears any fragile ground plants (ferns, grass, wildflowers) left stranded on placed mossy cobblestone. */
 @Unique private boolean freshgenerator$safeBoulder(Feature feature,WorldGenLevel level,ChunkGenerator generator,
   RandomSource random,BlockPos at,Operation<Boolean> original){
  BlockPos.MutableBlockPos cursor=new BlockPos.MutableBlockPos(at.getX(),at.getY(),at.getZ());
  int minScanY=Math.max(level.getMinY()+3,at.getY()-32);
  while(cursor.getY()>minScanY){
   var below=level.getBlockState(cursor.setY(cursor.getY()-1));
   if(!below.isAir()&&below.getFluidState().isEmpty()&&below.isSolid())break;
  }
  int baseY=cursor.getY();
  int yLo=Math.max(level.getMinY()+1,baseY-2),yHi=Math.min(level.getMaxY()-2,baseY+5);
  for(int dz=-3;dz<=3;dz++)for(int dx=-3;dx<=3;dx++){
   int x=at.getX()+dx,z=at.getZ()+dz;
   for(int y=yLo;y<=yHi;y++){
    var s=level.getBlockState(cursor.set(x,y,z));
    if(s.getBlock() instanceof dev.freshgenerator.tree.DynamicBranchBlock
      ||s.getBlock() instanceof dev.freshgenerator.tree.DynamicRootySoilBlock
      ||s.is(net.minecraft.tags.BlockTags.LOGS))return false;
   }
  }
  boolean placed=original.call(feature,level,generator,random,at);
  if(placed){
   for(int dz=-3;dz<=3;dz++)for(int dx=-3;dx<=3;dx++){
    int x=at.getX()+dx,z=at.getZ()+dz;
    for(int y=yLo;y<=yHi;y++){
     cursor.set(x,y,z);
     if(!level.getBlockState(cursor).is(net.minecraft.world.level.block.Blocks.MOSSY_COBBLESTONE))continue;
     var upPos=cursor.above();
     var up=level.getBlockState(upPos);
     if(up.isAir()||!up.getFluidState().isEmpty()||up.isSolid())continue;
     if(!up.canSurvive(level,upPos)){
      if(up.getBlock() instanceof net.minecraft.world.level.block.DoublePlantBlock
        &&up.getValue(net.minecraft.world.level.block.DoublePlantBlock.HALF)
        ==net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER){
       var topPos=upPos.above();
       if(level.getBlockState(topPos).is(up.getBlock()))level.setBlock(topPos,net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(),2);
      }
      level.setBlock(upPos,net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(),2);
     }
    }
   }
  }
  return placed;
 }
}
