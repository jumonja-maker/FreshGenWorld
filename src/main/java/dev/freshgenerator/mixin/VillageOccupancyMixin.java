package dev.freshgenerator.mixin;

import dev.freshgenerator.village.VillageResidents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Neighbouring decorators can still change a floor after village placement.
 * The conversion constructor sees the finished columns, before entity loading. */
@Mixin(LevelChunk.class)
abstract class VillageOccupancyMixin {
    @Inject(method = "<init>(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/level/chunk/ProtoChunk;"
            + "Lnet/minecraft/world/level/chunk/LevelChunk$PostLoadProcessor;)V", at = @At("RETURN"), require = 1)
    private void freshgenerator$finalSeating(ServerLevel level, ProtoChunk proto,
            LevelChunk.PostLoadProcessor processor, CallbackInfo ci) {
        VillageResidents.finish(proto);
    }
}
