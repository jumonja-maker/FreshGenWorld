package dev.freshgenerator.mixin;

import dev.freshgenerator.landform.MaterialRuleOptimizer;
import net.minecraft.world.level.levelgen.material.MaterialRuleContext;
import net.minecraft.world.level.levelgen.material.condition.MaterialCondition;
import net.minecraft.world.level.levelgen.material.rule.ConditionRule;
import net.minecraft.world.level.levelgen.material.rule.MaterialRule;
import net.minecraft.world.level.levelgen.material.rule.RuleEvaluator;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Prunes dead ConditionRule branches at chunk compile time when the condition is ALWAYS_FALSE or the body is NEVER_RULE,
 * and unwraps ALWAYS_TRUE conditions directly. */
@Mixin(ConditionRule.class)
abstract class ConditionRuleMixin {
    @Shadow @Final private MaterialCondition ifTrue;
    @Shadow @Final private MaterialRule thenRun;

    @Inject(method = "compile", at = @At("HEAD"), cancellable = true)
    private void freshgenerator$pruneCondition(MaterialRuleContext c, CallbackInfoReturnable<RuleEvaluator> cir) {
        cir.setReturnValue(MaterialRuleOptimizer.compileCondition(this.ifTrue, this.thenRun, c));
    }
}
