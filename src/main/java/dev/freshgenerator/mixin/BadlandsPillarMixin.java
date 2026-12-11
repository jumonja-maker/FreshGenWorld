package dev.freshgenerator.mixin;

import dev.freshgenerator.landform.LandformSurfaceScope;
import net.minecraft.world.level.levelgen.NoiseColumn;
import net.minecraft.world.level.levelgen.SurfaceExtensions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** No native eroded-badlands pillar inside a rift or a crater bowl of the current world (LandformSurfaceScope). */
@Mixin(SurfaceExtensions.class)
abstract class BadlandsPillarMixin {
    @Inject(method = "extendErodedBadlands", at = @At("HEAD"), cancellable = true, require = 1)
    private void freshgenerator$noPillarInLandform(NoiseColumn column, int x, int z, CallbackInfo ci) {
        if (LandformSurfaceScope.noPillar(x, z)) ci.cancel();
    }
}
