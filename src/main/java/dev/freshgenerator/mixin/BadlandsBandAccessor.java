package dev.freshgenerator.mixin;

import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.material.MaterialSystem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Continue the world's native terracotta beds through an exposed mesa rim. */
@Mixin(MaterialSystem.class)
public interface BadlandsBandAccessor {
    @Invoker("getBand")
    BlockState freshgenerator$band(int x, int y, int z);
}
