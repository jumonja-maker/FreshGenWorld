package dev.freshgenerator.mixin;

import dev.freshgenerator.landform.MaterialRuleOptimizer;
import net.minecraft.world.level.levelgen.material.MaterialRuleContext;
import net.minecraft.world.level.levelgen.material.condition.ConditionEvaluator;
import net.minecraft.world.level.levelgen.material.condition.MaterialCondition;
import net.minecraft.world.level.levelgen.material.condition.NotCondition;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Folds NotCondition over constant ALWAYS_TRUE / ALWAYS_FALSE conditions at chunk surface-rule compile time. */
@Mixin(NotCondition.class)
abstract class NotConditionMixin {
    @Shadow @Final private MaterialCondition target;

    @Inject(method = "compile", at = @At("HEAD"), cancellable = true)
    private void freshgenerator$foldNot(MaterialRuleContext c, CallbackInfoReturnable<ConditionEvaluator> cir) {
        cir.setReturnValue(MaterialRuleOptimizer.foldNot(this.target.compile(c)));
    }
}
