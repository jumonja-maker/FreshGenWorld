package dev.freshgenerator.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Active only for the exact DH class checked in FreshMixinPlugin. Uses non-destructive HEAD inject
 * instead of @Overwrite so another DH addon or optimizer cannot cause a startup MixinApplyError. */
@Pseudo
@Mixin(targets="com.seibel.distanthorizons.core.pos.DhChunkPos", remap=false)
abstract class DhChunkHashMixin {
    @Shadow protected int x;
    @Shadow protected int z;

    @Inject(method="hashCode()I", at=@At("HEAD"), cancellable=true, require=0, remap=false)
    private void freshgenerator$fastHashCode(CallbackInfoReturnable<Integer> cir) {
        cir.setReturnValue(31 * (31 + x) + z);
    }
}
