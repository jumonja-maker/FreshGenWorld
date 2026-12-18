package dev.freshgenerator.mixin;

import dev.freshgenerator.core.tree.AzaleaNocturnalCycle;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Emits soft lunar light from entire natural (non-persistent) azalea crowns
 * using {@link AzaleaNocturnalCycle#crownLightEmission(boolean, boolean)} (level 9 on regular azalea leaves
 * and level 10 on flowering azalea leaves).
 * Mutates {@code lightEmission} once during {@code initCache()} after {@code Blocks} registration
 * so vanilla lighting, Sodium, Iris, and Photon all read it natively with zero runtime overhead.
 */
@Mixin(BlockBehaviour.BlockStateBase.class)
abstract class AzaleaCrownLightMixin {
    @Mutable @Shadow private int lightEmission;

    @Shadow public abstract Block getBlock();
    @Shadow protected abstract BlockState asState();

    @Inject(method = "initCache", at = @At("HEAD"))
    private void freshgenerator$azaleaCrownLight(CallbackInfo ci) {
        Block block = this.getBlock();
        if (block == Blocks.AZALEA_LEAVES || block == Blocks.FLOWERING_AZALEA_LEAVES) {
            BlockState state = this.asState();
            this.lightEmission = AzaleaNocturnalCycle.crownLightEmission(
                    block == Blocks.FLOWERING_AZALEA_LEAVES,
                    state.getValue(LeavesBlock.PERSISTENT));
        }
    }
}
