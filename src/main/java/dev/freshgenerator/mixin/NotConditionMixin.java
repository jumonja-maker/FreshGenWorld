package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.freshgenerator.landform.MaterialRuleOptimizer;
import net.minecraft.world.level.levelgen.material.MaterialRuleContext;
import net.minecraft.world.level.levelgen.material.condition.ConditionEvaluator;
import net.minecraft.world.level.levelgen.material.condition.MaterialCondition;
import net.minecraft.world.level.levelgen.material.condition.NotCondition;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** Folds NotCondition over constant ALWAYS_TRUE / ALWAYS_FALSE conditions at chunk surface-rule compile time.
 * Uses {@code @WrapMethod} for TerraBlender/Lithostitched composability. */
@Mixin(NotCondition.class)
abstract class NotConditionMixin {
    @Shadow @Final private MaterialCondition target;

    @WrapMethod(method = "compile")
    private ConditionEvaluator freshgenerator$foldNot(MaterialRuleContext c, Operation<ConditionEvaluator> original) {
        if (c.possibleBiomes() == null) return original.call(c);
        return MaterialRuleOptimizer.foldNot(this.target.compile(c));
    }
}
