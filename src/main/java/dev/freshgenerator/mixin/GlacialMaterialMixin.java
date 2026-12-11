package dev.freshgenerator.mixin;

import dev.freshgenerator.ice.GlacialSurface;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.BlockColumn;
import net.minecraft.world.level.levelgen.SurfaceExtensions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The scoped glacial pass replaces the original frozen-ocean column extension. */
@Mixin(SurfaceExtensions.class)
abstract class GlacialMaterialMixin {
    @Inject(method="extendFrozenOcean", at=@At("HEAD"), cancellable=true, require=1)
    private void freshgenerator$replaceFrozenOceanExtension(int minSurfaceLevel, Biome biome,
            BlockColumn column, int x, int z, int topY, CallbackInfo ci) {
        if(GlacialSurface.active())ci.cancel();
    }
}
