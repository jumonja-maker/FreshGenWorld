package dev.freshgenerator.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.freshgenerator.landform.MaterialRuleOptimizer;
import net.minecraft.world.level.levelgen.material.MaterialRuleContext;
import net.minecraft.world.level.levelgen.material.rule.MaterialRule;
import net.minecraft.world.level.levelgen.material.rule.RuleEvaluator;
import net.minecraft.world.level.levelgen.material.rule.SequenceRule;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import java.util.List;

/** Drops dead NEVER_RULE children and flattens nested SequenceRule lists per chunk at compile time.
 * Uses {@code @WrapMethod} so surface-rule hooks from TerraBlender/Lithostitched remain composable. */
@Mixin(SequenceRule.class)
abstract class SequenceRuleMixin {
    @Shadow @Final private List<MaterialRule> sequence;

    @WrapMethod(method = "compile")
    private RuleEvaluator freshgenerator$pruneSequence(MaterialRuleContext c, Operation<RuleEvaluator> original) {
        if (c.possibleBiomes() == null) return original.call(c);
        return MaterialRuleOptimizer.compileSequence(this.sequence, c);
    }
}
