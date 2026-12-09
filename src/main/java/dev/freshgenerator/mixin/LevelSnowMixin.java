package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.freshgenerator.climate.SnowCover;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Every level resolves its snow line once (SnowCover.resolve: the world's climate on the server, the server's data on the
 * client); rain or snow at a place (fire, wet entities, lightning, tridents) follows it. */
@Mixin(Level.class)
abstract class LevelSnowMixin implements SnowCover.Holder {
    @Unique private volatile SnowCover.Field freshgenerator$snow;
    @Unique private volatile boolean freshgenerator$snowKnown;

    @Override public SnowCover.Field freshgenerator$snowField() {
        if (!freshgenerator$snowKnown) {
            freshgenerator$snow = SnowCover.resolve((Level) (Object) this);
            freshgenerator$snowKnown = true;
        }
        return freshgenerator$snow;
    }

    @WrapOperation(method = "precipitationAt", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/biome/Biome;getPrecipitationAt(Lnet/minecraft/core/BlockPos;I)Lnet/minecraft/world/level/biome/Biome$Precipitation;"), require = 1)
    private Biome.Precipitation freshgenerator$snowLine(Biome biome, BlockPos pos, int seaLevel, Operation<Biome.Precipitation> original) {
        return SnowCover.precipitation(freshgenerator$snowField(), (Level) (Object) this, biome, pos, original.call(biome, pos, seaLevel));
    }
}
