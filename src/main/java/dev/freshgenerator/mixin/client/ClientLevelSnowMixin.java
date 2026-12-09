package dev.freshgenerator.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.freshgenerator.climate.SnowCover;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The client's rain or snow (falling particles, splashes, the sound of rain) by the server's snow line where the server
 * sent it (ClientSnow); the native rule elsewhere. */
@Mixin(ClientLevel.class)
abstract class ClientLevelSnowMixin {
    @WrapOperation(method = "getPrecipitationAt", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/biome/Biome;getPrecipitationAt(Lnet/minecraft/core/BlockPos;I)Lnet/minecraft/world/level/biome/Biome$Precipitation;"), require = 1)
    private Biome.Precipitation freshgenerator$snowLine(Biome biome, BlockPos pos, int seaLevel, Operation<Biome.Precipitation> original) {
        return SnowCover.precipitation(SnowCover.of((ClientLevel) (Object) this), (ClientLevel) (Object) this, biome, pos, original.call(biome, pos, seaLevel));
    }
}
