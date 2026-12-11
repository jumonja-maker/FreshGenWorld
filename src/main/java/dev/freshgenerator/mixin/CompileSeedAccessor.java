package dev.freshgenerator.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The density compiler and the biome resolver must use exactly the same geothermal and permafrost fields. */
@Mixin(targets = "net.minecraft.world.level.levelgen.RandomState$1")
public interface CompileSeedAccessor {
    @Accessor("val$seed")
    long freshgenerator$worldSeed();
    @Accessor("this$0")
    net.minecraft.world.level.levelgen.RandomState freshgenerator$state();
}
