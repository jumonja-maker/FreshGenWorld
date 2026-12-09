package dev.freshgenerator.mixin;

import net.minecraft.world.level.levelgen.densityfunction.DensitySamplerSet;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.material.MaterialRuleContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Reads chunk volume and sampler set from MaterialRuleContext for dead-rule pruning and thin-band OreVeinRule sampling. */
@Mixin(MaterialRuleContext.class)
public interface MaterialRuleContextExtAccessor {
    @Accessor("expectedVolume")
    DensityVolume freshgenerator$expectedVolume();

    @Accessor("densitySamplers")
    DensitySamplerSet freshgenerator$densitySamplers();
}
