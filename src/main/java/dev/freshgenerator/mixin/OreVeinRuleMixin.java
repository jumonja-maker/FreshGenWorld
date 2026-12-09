package dev.freshgenerator.mixin;

import dev.freshgenerator.landform.MaterialRuleOptimizer;
import net.minecraft.world.level.levelgen.material.MaterialRuleContext;
import net.minecraft.world.level.levelgen.material.rule.OreVeinRule;
import net.minecraft.world.level.levelgen.material.rule.RuleEvaluator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Evaluates OreVeinRule density only on its active Y band and skips richness/evaluation entirely on empty chunks. */
@Mixin(OreVeinRule.class)
abstract class OreVeinRuleMixin {
    @Inject(method = "compile", at = @At("HEAD"), cancellable = true)
    private void freshgenerator$thinBandOreVein(MaterialRuleContext c, CallbackInfoReturnable<RuleEvaluator> cir) {
        RuleEvaluator opt = MaterialRuleOptimizer.compileOreVein((OreVeinRule) (Object) this, c);
        if (opt != null) cir.setReturnValue(opt);
    }
}
