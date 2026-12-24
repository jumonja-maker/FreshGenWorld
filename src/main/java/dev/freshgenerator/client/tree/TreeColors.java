package dev.freshgenerator.client.tree;

import dev.freshgenerator.tree.TreeBlocks;
import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.BlockColorRegistry;
import net.minecraft.client.color.block.BlockTintSources;

/** Uses the same world tint as the surrounding native grass. Only the grass model has tinted faces. */
public final class TreeColors {
    private TreeColors() {}
    public static void register() {
        DynamicWoodModel.register();
        BlockColorRegistry.register(List.of(BlockTintSources.grassBlock()), TreeBlocks.ROOTY_SOIL);
    }
}
