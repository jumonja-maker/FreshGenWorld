package dev.freshgenerator.mixin;

import dev.freshgenerator.ice.TallIceSpikes;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.blockpredicates.BlockPredicate;
import net.minecraft.world.level.levelgen.feature.SpikeFeature;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Taller ice spikes in the current world (TallIceSpikes): spikes of packed ice only (minecraft:ice_spike); other
 * spikes, other worlds and commands keep the native feature. */
@Mixin(SpikeFeature.class)
abstract class TallIceSpikeMixin {
    @Shadow @Final private BlockState state;
    @Shadow @Final private BlockPredicate canPlaceOn;
    @Shadow @Final private BlockPredicate canReplace;
    @Inject(method="place(Lnet/minecraft/world/level/WorldGenLevel;Lnet/minecraft/world/level/chunk/ChunkGenerator;Lnet/minecraft/util/RandomSource;Lnet/minecraft/core/BlockPos;)Z",
            at=@At("HEAD"), cancellable=true, require=1)
    private void freshgenerator$tallSpike(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos pos,
            CallbackInfoReturnable<Boolean> cir) {
        if(state.is(Blocks.PACKED_ICE) && level instanceof WorldGenRegion && generator instanceof NoiseBasedChunkGenerator noise
                && noise.generatorSettings().unwrapKey().map(k->k.identifier().toString()).orElse("")
                    .equals("freshgenerator:highlands_v2"))
            cir.setReturnValue(TallIceSpikes.place(level, random, pos, state, canPlaceOn, canReplace));
    }
}
