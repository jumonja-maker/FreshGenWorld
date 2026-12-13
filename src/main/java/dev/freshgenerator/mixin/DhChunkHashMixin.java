package dev.freshgenerator.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;

/** Active only for the exact DH class checked in FreshMixinPlugin. */
@Pseudo
@Mixin(targets="com.seibel.distanthorizons.core.pos.DhChunkPos", remap=false)
abstract class DhChunkHashMixin {
    @Shadow protected int x;
    @Shadow protected int z;

    /**
     * @author FreshGenerator
     * @reason Avoid a transient varargs array and boxed coordinates on every queue lookup.
     * Same 32-bit polynomial as Arrays.hashCode(Object[]), including overflow. Coordinates
     * are mutable, so recompute rather than storing the result in the chunk.
     */
    @Overwrite(remap=false)
    public int hashCode() {
        return 31 * (31 + x) + z;
    }
}
