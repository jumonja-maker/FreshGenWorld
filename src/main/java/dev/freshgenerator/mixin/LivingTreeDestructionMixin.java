package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.freshgenerator.tree.DynamicBranchBlock;
import dev.freshgenerator.tree.DynamicRootySoilBlock;
import dev.freshgenerator.tree.DynamicSurfaceRootBlock;
import dev.freshgenerator.tree.TreeDestruction;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Observe explicit destroyBlock calls (e.g. mob damage). Ordinary player mining, growth,
 * burnout and the individual removals inside a cut use removeBlock/setBlock instead. */
@Mixin(Level.class)
abstract class LivingTreeDestructionMixin {
    @WrapOperation(method = "destroyBlock(Lnet/minecraft/core/BlockPos;ZLnet/minecraft/world/entity/Entity;I)Z",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z"))
    private boolean freshgenerator$externalCut(Level level, BlockPos pos, BlockState replacement, int flags, int depth,
                                              Operation<Boolean> original, @Local BlockState previous,
                                              @Local(argsOnly = true) boolean drop) {
        // Ceiling roots can destroy themselves in a nested neighbour-shape cascade. They are
        // already accounted for by the enclosing cut and must not start another harvest.
        if (!(level instanceof ServerLevel server) || !(previous.getBlock() instanceof DynamicBranchBlock
                || previous.getBlock() instanceof DynamicRootySoilBlock)
                || previous.getBlock() instanceof DynamicSurfaceRootBlock && depth < Block.UPDATE_LIMIT) {
            return original.call(level, pos, replacement, flags, depth);
        }
        var cut = TreeDestruction.plan(server, pos, previous);
        boolean changed = original.call(level, pos, replacement, flags, depth);
        if (changed) TreeDestruction.afterDestroy(server, pos, cut, drop);
        return changed;
    }
}
