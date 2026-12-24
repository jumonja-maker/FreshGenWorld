package dev.freshgenerator.tree;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.PushReaction;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

/** Shared in-memory fixture for tree unit tests: initializes unregistered DynamicBranchBlock / DynamicSurfaceRootBlock
 * instances into TreeBlocks' lookup arrays (without mutating frozen vanilla registries) and provides a lightweight
 * mutable WorldGenLevel backed by a BlockPos -> BlockState map. */
public final class TreeTestFixture {
    private static boolean initialized;

    private TreeTestFixture() { }

    public static synchronized void initBlocks() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        if (initialized) return;
        Field intrusiveField = null, frozenField = null;
        Object prevIntrusive = null;
        boolean prevFrozen = true;
        try {
            var blockReg = net.minecraft.core.registries.BuiltInRegistries.BLOCK;
            if (blockReg instanceof net.minecraft.core.MappedRegistry<?>) {
                frozenField = net.minecraft.core.MappedRegistry.class.getDeclaredField("frozen");
                frozenField.setAccessible(true);
                prevFrozen = frozenField.getBoolean(blockReg);
                frozenField.setBoolean(blockReg, false);
                intrusiveField = net.minecraft.core.MappedRegistry.class.getDeclaredField("unregisteredIntrusiveHolders");
                intrusiveField.setAccessible(true);
                prevIntrusive = intrusiveField.get(blockReg);
                if (prevIntrusive == null) {
                    intrusiveField.set(blockReg, new java.util.IdentityHashMap<>());
                }
            }
            Field branchesField = TreeBlocks.class.getDeclaredField("BRANCHES");
            Field rootsField = TreeBlocks.class.getDeclaredField("ROOTS");
            branchesField.setAccessible(true);
            rootsField.setAccessible(true);
            DynamicBranchBlock[][] branches = (DynamicBranchBlock[][]) branchesField.get(null);
            DynamicSurfaceRootBlock[] roots = (DynamicSurfaceRootBlock[]) rootsField.get(null);
            for (WoodFamily f : WoodFamily.values()) {
                if (branches[f.ordinal()][0] == null) {
                    for (int v = 0; v < 2; v++) {
                        boolean stripped = v == 1;
                        ResourceKey<Block> id = ResourceKey.create(Registries.BLOCK,
                                Identifier.fromNamespaceAndPath("freshgenerator", (stripped ? "stripped_" : "") + f.id() + "_branch"));
                        Block template = f.log(stripped);
                        BlockBehaviour.Properties props = BlockBehaviour.Properties.ofFullCopy(template)
                                .mapColor(template.defaultMapColor()).setId(id).dynamicShape().noOcclusion()
                                .noLootTable().pushReaction(PushReaction.IMMOVEABLE);
                        branches[f.ordinal()][v] = new DynamicBranchBlock(f, stripped, props);
                    }
                }
                if (roots[f.ordinal()] == null) {
                    ResourceKey<Block> id = ResourceKey.create(Registries.BLOCK,
                            Identifier.fromNamespaceAndPath("freshgenerator", f.id() + "_root"));
                    Block template = f.log(false);
                    BlockBehaviour.Properties props = BlockBehaviour.Properties.ofFullCopy(template)
                            .mapColor(template.defaultMapColor()).setId(id).dynamicShape().noOcclusion()
                            .noLootTable().pushReaction(PushReaction.IMMOVEABLE);
                    roots[f.ordinal()] = new DynamicSurfaceRootBlock(f, props);
                }
            }
            // Bind minimal tags in tagless unit tests so BlockState.is(BlockTags.*) never throws "Tags not bound".
            java.lang.reflect.Method bindTags = net.minecraft.core.Holder.Reference.class.getDeclaredMethod("bindTags", java.util.Collection.class);
            bindTags.setAccessible(true);
            Field tagsField = net.minecraft.core.Holder.Reference.class.getDeclaredField("tags");
            tagsField.setAccessible(true);
            for (var ref : net.minecraft.core.registries.BuiltInRegistries.BLOCK.listElements().toList()) {
                if (tagsField.get(ref) == null) {
                    Block b = ref.value();
                    java.util.List<net.minecraft.tags.TagKey<Block>> tags = new java.util.ArrayList<>();
                    if (b instanceof net.minecraft.world.level.block.LeavesBlock) tags.add(net.minecraft.tags.BlockTags.LEAVES);
                    if (b == Blocks.GRASS_BLOCK || b == Blocks.DIRT || b == Blocks.PODZOL || b == Blocks.COARSE_DIRT || b == Blocks.ROOTED_DIRT) {
                        tags.add(net.minecraft.tags.BlockTags.DIRT);
                    }
                    bindTags.invoke(ref, tags);
                }
            }
            for (WoodFamily f : WoodFamily.values()) {
                java.util.List<net.minecraft.tags.TagKey<Block>> branchTags = new java.util.ArrayList<>();
                branchTags.add(net.minecraft.tags.BlockTags.LOGS);
                if (f == WoodFamily.PALE_OAK) branchTags.add(net.minecraft.tags.BlockTags.PALE_OAK_LOGS);
                if (f == WoodFamily.JUNGLE) {
                    branchTags.add(net.minecraft.tags.BlockTags.JUNGLE_LOGS);
                    branchTags.add(net.minecraft.tags.BlockTags.SUPPORTS_COCOA);
                }
                for (int v = 0; v < 2; v++) bindTags.invoke(branches[f.ordinal()][v].builtInRegistryHolder(), branchTags);
                bindTags.invoke(roots[f.ordinal()].builtInRegistryHolder(), java.util.List.of(net.minecraft.tags.BlockTags.LOGS));
            }
            bindTags.invoke(TreeBlocks.ROOTY_SOIL.builtInRegistryHolder(), java.util.List.of(net.minecraft.tags.BlockTags.DIRT));
            initialized = true;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Failed to initialize test TreeBlocks", e);
        } finally {
            var blockReg = net.minecraft.core.registries.BuiltInRegistries.BLOCK;
            if (intrusiveField != null) {
                try { intrusiveField.set(blockReg, prevIntrusive); } catch (IllegalAccessException ignored) { }
            }
            if (frozenField != null) {
                try { frozenField.setBoolean(blockReg, prevFrozen); } catch (IllegalAccessException ignored) { }
            }
        }
    }

    static final class MiniWorld {
        final Map<BlockPos, BlockState> blocks = new HashMap<>();
        final int groundY;
        final WorldGenLevel level;
        java.util.function.BiPredicate<BlockPos,BlockState> allowWrite = (p,s) -> true;
        java.util.function.Predicate<BlockPos> loaded = p -> true;

        MiniWorld(int groundY) {
            this.groundY = groundY;
            this.level = (WorldGenLevel) Proxy.newProxyInstance(
                    TreeTestFixture.class.getClassLoader(),
                    new Class<?>[]{WorldGenLevel.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "getMinY" -> -64;
                        case "getMaxY" -> 319;
                        case "getHeight" -> {
                            if (args != null && args.length == 3 && args[0] instanceof Heightmap.Types) {
                                int x = (Integer) args[1], z = (Integer) args[2];
                                int top = groundY;
                                for (var e : blocks.entrySet()) {
                                    if (e.getKey().getX() == x && e.getKey().getZ() == z && !e.getValue().isAir()) {
                                        top = Math.max(top, e.getKey().getY());
                                    }
                                }
                                yield top + 1;
                            }
                            yield 384;
                        }
                        case "isInsideBuildHeight", "isOutsideBuildHeight" -> {
                            int y = args[0] instanceof BlockPos bp ? bp.getY() : (Integer) args[0];
                            yield method.getName().equals("isInsideBuildHeight") == (y >= -64 && y <= 319);
                        }
                        case "hasChunk" -> true;
                        case "hasChunkAt" -> loaded.test((BlockPos) args[0]);
                        case "ensureCanWrite", "isUnobstructed" -> true;
                        case "getBlockState" -> get((BlockPos) args[0]);
                        case "getFluidState" -> get((BlockPos) args[0]).getFluidState();
                        case "isEmptyBlock" -> get((BlockPos) args[0]).isAir();
                        case "setBlock" -> {
                            BlockPos bp = ((BlockPos) args[0]).immutable();
                            BlockState st = (BlockState) args[1];
                            if (!allowWrite.test(bp,st)) yield false;
                            if (st.isAir()) blocks.remove(bp);
                            else blocks.put(bp, st);
                            yield true;
                        }
                        case "removeBlock" -> {
                            blocks.remove(((BlockPos) args[0]).immutable());
                            yield true;
                        }
                        case "getBrightness" -> args[0] == LightLayer.SKY ? 15 : 0;
                        case "getSeed" -> 42L;
                        case "scheduleTick" -> null;
                        default -> throw new AssertionError("Unexpected WorldGenLevel call: " + method.getName());
                    });
        }

        BlockState get(BlockPos p) {
            BlockState explicit = blocks.get(p);
            if (explicit != null) return explicit;
            if (p.getY() == groundY) return Blocks.GRASS_BLOCK.defaultBlockState();
            if (p.getY() < groundY) return Blocks.DIRT.defaultBlockState();
            return Blocks.AIR.defaultBlockState();
        }
    }
}
