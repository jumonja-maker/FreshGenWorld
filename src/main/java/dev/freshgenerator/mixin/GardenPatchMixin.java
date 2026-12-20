package dev.freshgenerator.mixin;

import dev.freshgenerator.core.tree.FreshWorldConfig;
import dev.freshgenerator.landform.CaveHallDensity;
import dev.freshgenerator.tree.DynamicTreeWorldgen;
import dev.freshgenerator.underground.CaveGardenDecor;
import dev.freshgenerator.underground.FreshWorld;
import dev.freshgenerator.underground.FreshWorldSettings;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.feature.VegetationPatchFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Predicate;

/** Skip reserved mineshaft floors and deterministic CaveGardenDecor halls before vanilla
 * VegetationPatchFeature (lush_caves_clay / lush_caves_vegetation / ceiling_vegetation) mutates them
 * out of step order across chunk boundaries. Ordinary lush_caves passages outside garden halls stay vanilla. */
@Mixin(VegetationPatchFeature.class)
abstract class GardenPatchMixin {
    @Inject(method = "placeGround", at = @At("HEAD"), cancellable = true, require = 1)
    private void freshgenerator$keepPassage(WorldGenLevel level, Predicate<BlockState> replaceable,
            RandomSource random, BlockPos.MutableBlockPos pos, int depth,
            CallbackInfoReturnable<Boolean> cir) {
        if (!(level instanceof WorldGenRegion region)) return;
        var generator = region.getLevel().getChunkSource().getGenerator();
        if (!FreshWorld.is(generator)) return;
        if (DynamicTreeWorldgen.mineShaftReserved(level, pos, depth)) {
            cir.setReturnValue(false);
            return;
        }
        if (generator instanceof NoiseBasedChunkGenerator noise) {
            var state = region.getLevel().getChunkSource().randomState();
            if (FreshWorldSettings.of(state).isDecorEnabled("minecraft:lush_caves", FreshWorldConfig.DecorCategory.CAVE_DECOR)) {
                var model = CaveHallDensity.model(state, noise.generatorSettings().value());
                if (model != null && CaveGardenDecor.inGardenHall(model, pos.getX(), pos.getY(), pos.getZ())) {
                    cir.setReturnValue(false);
                }
            }
        }
    }
}
