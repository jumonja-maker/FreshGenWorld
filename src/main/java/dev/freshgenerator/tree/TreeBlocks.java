package dev.freshgenerator.tree;

import net.fabricmc.fabric.api.registry.FlammableBlockRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.PushReaction;

/** All 34 blocks are world material. Pick-block returns vanilla items; none adds a survival inventory item. */
public final class TreeBlocks {
    private TreeBlocks() { }
    private static final int FAMILIES=WoodFamily.values().length;
    private static final DynamicBranchBlock[][] BRANCHES=new DynamicBranchBlock[FAMILIES][2];
    private static final DynamicSurfaceRootBlock[] ROOTS=new DynamicSurfaceRootBlock[FAMILIES];
    private static final ResourceKey<Block> SOIL_KEY=key("rooty_soil");
    public static final DynamicRootySoilBlock ROOTY_SOIL=new DynamicRootySoilBlock(
            BlockBehaviour.Properties.ofFullCopy(Blocks.DIRT).setId(SOIL_KEY).randomTicks().noLootTable()
                    .pushReaction(PushReaction.IMMOVEABLE));
    private static boolean registered;
    private static ResourceKey<Block> key(String id) {
        return ResourceKey.create(Registries.BLOCK,Identifier.fromNamespaceAndPath("freshgenerator",id));
    }
    private static BlockBehaviour.Properties wood(Block template,ResourceKey<Block> key) {
        // A vanilla log's state-dependent map color reads AXIS. Our graph has no pillar axis.
        return BlockBehaviour.Properties.ofFullCopy(template).mapColor(template.defaultMapColor())
                .setId(key).dynamicShape().noOcclusion()
                .noLootTable().pushReaction(PushReaction.IMMOVEABLE)
                .isSuffocating((state,level,pos)->DynamicBranchBlock.radius(state)==8)
                .isRedstoneConductor((state,level,pos)->DynamicBranchBlock.radius(state)==8)
                .isViewBlocking((state,level,pos,box)->DynamicBranchBlock.radius(state)==8);
    }
    public static void register() {
        if(registered)return;
        for (WoodFamily f:WoodFamily.values()) {
            for (int variant=0;variant<2;variant++) {
                boolean stripped=variant==1;
                var id=key((stripped?"stripped_":"")+f.id()+"_branch");
                var branch=new DynamicBranchBlock(f,stripped,wood(f.log(stripped),id));
                BRANCHES[f.ordinal()][variant]=Registry.register(BuiltInRegistries.BLOCK,id,branch);
                FlammableBlockRegistry.getDefaultInstance().add(branch,5,5);
            }
            var id=key(f.id()+"_root");
            var root=new DynamicSurfaceRootBlock(f,wood(f.log(false),id));
            ROOTS[f.ordinal()]=Registry.register(BuiltInRegistries.BLOCK,id,root);
            FlammableBlockRegistry.getDefaultInstance().add(root,5,5);
        }
        Registry.register(BuiltInRegistries.BLOCK,SOIL_KEY,ROOTY_SOIL);
        registered=true;
    }
    public static DynamicBranchBlock branch(WoodFamily family,boolean stripped) {
        return BRANCHES[family.ordinal()][stripped?1:0];
    }
    public static DynamicSurfaceRootBlock root(WoodFamily family) { return ROOTS[family.ordinal()]; }
}
