package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.freshgenerator.landform.MaterialRuleOptimizer;
import net.minecraft.world.level.levelgen.material.MaterialRuleContext;
import net.minecraft.world.level.levelgen.material.condition.MaterialCondition;
import net.minecraft.world.level.levelgen.material.rule.ConditionRule;
import net.minecraft.world.level.levelgen.material.rule.MaterialRule;
import net.minecraft.world.level.levelgen.material.rule.RuleEvaluator;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** Prunes dead ConditionRule branches at chunk compile time when the condition is ALWAYS_FALSE or the body is NEVER_RULE,
 * and unwraps ALWAYS_TRUE conditions directly. Uses {@code @WrapMethod} for TerraBlender/Lithostitched composability. */
@Mixin(ConditionRule.class)
abstract class ConditionRuleMixin {
    @Shadow @Final private MaterialCondition ifTrue;
    @Shadow @Final private MaterialRule thenRun;

    @WrapMethod(method = "compile")
    private RuleEvaluator freshgenerator$pruneCondition(MaterialRuleContext c, Operation<RuleEvaluator> original) {
        if (c.possibleBiomes() == null) return original.call(c);
        return MaterialRuleOptimizer.compileCondition(this.ifTrue, this.thenRun, c);
    }
}
