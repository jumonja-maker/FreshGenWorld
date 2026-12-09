package dev.freshgenerator.mixin;

import dev.freshgenerator.landform.MaterialRuleOptimizer;
import net.minecraft.world.level.levelgen.material.MaterialRuleContext;
import net.minecraft.world.level.levelgen.material.rule.MaterialRule;
import net.minecraft.world.level.levelgen.material.rule.RuleEvaluator;
import net.minecraft.world.level.levelgen.material.rule.SequenceRule;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/** Drops dead NEVER_RULE children and flattens nested SequenceRule lists per chunk at compile time. */
@Mixin(SequenceRule.class)
abstract class SequenceRuleMixin {
    @Shadow @Final private List<MaterialRule> sequence;

    @Inject(method = "compile", at = @At("HEAD"), cancellable = true)
    private void freshgenerator$pruneSequence(MaterialRuleContext c, CallbackInfoReturnable<RuleEvaluator> cir) {
        cir.setReturnValue(MaterialRuleOptimizer.compileSequence(this.sequence, c));
    }
}
