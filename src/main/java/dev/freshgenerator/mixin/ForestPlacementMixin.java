package dev.freshgenerator.mixin;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import dev.freshgenerator.forest.ForestEnvironment;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import dev.freshgenerator.forest.ForestTelemetry;
import dev.freshgenerator.tree.DynamicDeadwood;
import dev.freshgenerator.ocean.OceanEnvironment;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.BlockColumnFeature;
import net.minecraft.world.level.levelgen.feature.stateproviders.SimpleStateProvider;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.levelgen.placement.FeaturePlacer;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.placement.PlacementModifier;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import net.minecraft.world.level.levelgen.placement.HeightmapPlacement;
import net.minecraft.world.level.levelgen.placement.SurfaceWaterDepthFilter;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.server.level.WorldGenRegion;
import java.util.function.Consumer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.injection.At;
import java.util.List;

/** Native biome, height, water and survival filters remain in control. Bounded
 * edge proposals use the native position filters, without moved candidates or retries.
 * Variant choice and per-position feature rolls use separate deterministic streams.
 * Saplings, commands, nested features and other worlds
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
 // The piece that places a neighbour's crown may run on either side of our own
 // column tests. Its leaves must not become the seedbed, nor count as deep water.
 // Preserve checks on the actual candidate, including survival and space.
 @WrapOperation(method="place(Lnet/minecraft/world/level/levelgen/placement/PlacedFeature;Lnet/minecraft/util/RandomSource;Lnet/minecraft/core/BlockPos;Z)Z",
  at=@At(value="INVOKE",target="Lnet/minecraft/world/level/levelgen/placement/PlacementModifier;modify(Lnet/minecraft/world/level/levelgen/placement/PlacementContext;Lnet/minecraft/util/RandomSource;Lnet/minecraft/core/BlockPos;Ljava/util/function/Consumer;)V"),require=1)
 private void freshgenerator$forestGround(PlacementModifier modifier,PlacementContext context,RandomSource random,BlockPos at,
   Consumer<BlockPos> out,Operation<Void> original,PlacedFeature placed,RandomSource sourceRandom,BlockPos origin,boolean biomeCheck){
  if(biomeCheck && (modifier instanceof HeightmapPlacement || modifier instanceof SurfaceWaterDepthFilter)
     && level instanceof WorldGenRegion region && region.isWithinWriteZone(at) && ForestEnvironment.hint(freshgenerator$hint(placed))){
   var stand=freshgenerator$environment();
   if(stand!=null && (stand.projectsTree(placed,at) || stand.owns(placed))){
    if(modifier instanceof HeightmapPlacement map){
     int y=ForestEnvironment.seedbedY(context,at,map.heightmap());
     if(y>context.getMinY())out.accept(new BlockPos(at.getX(),y,at.getZ()));
     return;
    }
    int floor=ForestEnvironment.seedbedY(context,at,Heightmap.Types.OCEAN_FLOOR);
    int top=ForestEnvironment.seedbedY(context,at,Heightmap.Types.WORLD_SURFACE);
    if(top-floor<=((SurfaceWaterDepthFilter)modifier).maxWaterDepth())out.accept(at);
    return;
   }
  }
  original.call(modifier,context,random,at,out);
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
   RandomSource random,BlockPos at,Operation<Boolean> original,PlacedFeature placed,RandomSource sourceRandom,BlockPos origin,boolean biomeCheck,
   @Share("forestAttempts") LocalRef<Long2IntOpenHashMap> attempts){
  // A waterlogged garden replaces clay with water. The column below the water can be
  // exposed rock or ore even when the original patch had a perfectly valid floor.
  if(feature instanceof BlockColumnFeature column && column.direction()==net.minecraft.core.Direction.UP
      && column.layers().size()==2
      && column.layers().getFirst().state().value() instanceof SimpleStateProvider stem && stem.state().is(Blocks.BIG_DRIPLEAF_STEM)
      && column.layers().getLast().state().value() instanceof SimpleStateProvider head && head.state().is(Blocks.BIG_DRIPLEAF)
      && level instanceof net.minecraft.server.level.WorldGenRegion region && dev.freshgenerator.underground.FreshWorld.is(generator)
      && (!region.isWithinWriteZone(at) || !level.getBlockState(at.below()).is(BlockTags.SUPPORTS_BIG_DRIPLEAF))){
   // Vanilla samples both heights before checking available space. Neither constant
   // state provider consumes randomness. Don't shift the next column in the patch.
   for(var layer:column.layers())layer.height().sample(random);
   return false;
  }
  // A vegetation patch isn't the only way a plant can precede excavation. E.g. a badlands
  // dead bush placed directly on terracotta can lose that block to a neighbouring corridor.
  if(feature instanceof net.minecraft.world.level.levelgen.feature.SimpleBlockFeature
      && level instanceof net.minecraft.server.level.WorldGenRegion && dev.freshgenerator.underground.FreshWorld.is(generator)
      && dev.freshgenerator.tree.DynamicTreeWorldgen.mineShaftReserved(level,at,1))return false;
  if((feature instanceof net.minecraft.world.level.levelgen.feature.HugeRedMushroomFeature
      || feature instanceof net.minecraft.world.level.levelgen.feature.HugeBrownMushroomFeature)
      && level instanceof net.minecraft.server.level.WorldGenRegion region && dev.freshgenerator.underground.FreshWorld.is(generator)){
   var mushroom=(net.minecraft.world.level.levelgen.feature.AbstractHugeMushroomFeature)feature;
   int radius=mushroom.foliageRadius();
   if(!region.isWithinWriteZone(at.offset(-radius,0,-radius)) || !region.isWithinWriteZone(at.offset(radius,0,radius)))return false;
   return dev.freshgenerator.tree.VegetationSupport.placeMushroom(mushroom,level,random,at);
  }
  if(biomeCheck){
   // Guard vanilla mossy boulders (forest_rock) against breaking living tree trunks or leaving floating ferns across chunk borders.
   if(feature instanceof net.minecraft.world.level.levelgen.feature.BlockBlobFeature
           && dev.freshgenerator.underground.FreshWorld.is(generator)){
    if(level instanceof net.minecraft.server.level.WorldGenRegion region
        && (!region.isWithinWriteZone(at.offset(-3,0,-3)) || !region.isWithinWriteZone(at.offset(3,0,3))))return false;
    return freshgenerator$safeBoulder(feature,level,generator,random,at,original);
   }
   String hint=freshgenerator$hint(placed);
   // 0.9.1: seagrass, kelp and warm reefs follow light (depth), ground and patches.
   if(OceanEnvironment.hint(hint)){
    var ocean=freshgenerator$oceanEnvironment();
    if(ocean!=null&&!ocean.retain(hint,at))return false;
   }
   if(ForestEnvironment.hint(hint)){
    freshgenerator$environment();
    if(freshgenerator$forest!=null && freshgenerator$forest.owns(placed)){
     // Count repeated attempts at this position only. Skipping a blocked tree elsewhere
     // must not change the species, geometry or ground cover at the next anchor.
     if(attempts.get()==null)attempts.set(new Long2IntOpenHashMap(16));
     int attempt=attempts.get().addTo(at.asLong(),1);
     random=ForestEnvironment.anchorRandom(level.getSeed(),origin,hint,at,attempt);
    }
    if(freshgenerator$blast(at,feature))return false;
    if(freshgenerator$forest!=null){
     if(!freshgenerator$forest.retain(placed,at))return false;
     RandomSource local=random;
     return freshgenerator$forest.placeTree(placed,at,
         ()->freshgenerator$grow(placed,at,feature,local,original));
    }
   }
  }
  return original.call(feature,level,generator,random,at);
 }

 @Unique private boolean freshgenerator$grow(PlacedFeature placed,BlockPos at,Feature feature,
   RandomSource random,Operation<Boolean> original){
  PlacedFeature ecotone=freshgenerator$forest.ecotoneFeature(placed,at);
  if(ecotone!=null)return freshgenerator$forest.grow(placed,ecotone,at).place(level,generator,random,at);
  PlacedFeature replacement=freshgenerator$forest.replacement(placed,at);
  if(replacement!=null){
   boolean success=freshgenerator$forest.grow(placed,replacement,at).place(level,generator,random,at);
   ForestTelemetry.variant(replacement,success);return success;
  }
  return original.call(freshgenerator$forest.grow(placed,feature,at),level,generator,random,at);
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
