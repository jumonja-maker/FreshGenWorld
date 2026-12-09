package dev.freshgenerator.mixin;

import dev.freshgenerator.landform.MaterialRuleOptimizer;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.material.MaterialRuleContext;
import net.minecraft.world.level.levelgen.material.condition.BiomeCondition;
import net.minecraft.world.level.levelgen.material.condition.ConditionEvaluator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;

/** Returns canonical constant ConditionEvaluator singletons when a BiomeCondition can never or will always match
 * the chunk's biome set, enabling compile-time dead-rule pruning in ConditionRule and SequenceRule. */
@Mixin(BiomeCondition.class)
abstract class BiomeConditionMixin {
    @Shadow abstract boolean canNeverMatch(Set<Holder<Biome>> possibleBiomes);
    @Shadow abstract boolean willAlwaysMatch(Set<Holder<Biome>> possibleBiomes);

    @Inject(method = "compile", at = @At("HEAD"), cancellable = true)
    private void freshgenerator$canonicalBiomeConst(MaterialRuleContext c, CallbackInfoReturnable<ConditionEvaluator> cir) {
        Set<Holder<Biome>> possible = c.possibleBiomes();
        if (possible == null) return;
        if (canNeverMatch(possible)) cir.setReturnValue(MaterialRuleOptimizer.ALWAYS_FALSE);
        else if (willAlwaysMatch(possible)) cir.setReturnValue(MaterialRuleOptimizer.ALWAYS_TRUE);
    }
}
