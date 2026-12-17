package dev.freshgenerator.tree;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.util.List;
import java.util.Set;

/** Shared preflight for growing trees and storm damage. No chunk tickets or mutations. */
public final class PlayerBuildGuard {
    private PlayerBuildGuard() {}

    private static final List<TagKey<Block>> BUILDING = List.of(
            BlockTags.PLANKS, BlockTags.FENCES, BlockTags.FENCE_GATES, BlockTags.DOORS, BlockTags.TRAPDOORS,
            BlockTags.STAIRS, BlockTags.SLABS, BlockTags.WALLS, BlockTags.RAILS, BlockTags.STONE_BRICKS,
            BlockTags.WOOL, BlockTags.WOOL_CARPETS, BlockTags.BEDS, BlockTags.BANNERS, BlockTags.ALL_SIGNS,
            BlockTags.SIGNS, BlockTags.BUTTONS, BlockTags.PRESSURE_PLATES,
            BlockTags.GLAZED_TERRACOTTA, BlockTags.IMPERMEABLE, BlockTags.ANVIL, BlockTags.SHULKER_BOXES,
            BlockTags.CAMPFIRES, BlockTags.CANDLES, BlockTags.COPPER, BlockTags.CAULDRONS,
            BlockTags.FLOWER_POTS, BlockTags.CROPS);

    public static boolean isArtificial(BlockState s) {
        if (s.isAir()) return false;
        if (s.is(Blocks.CREAKING_HEART)
                && s.hasProperty(net.minecraft.world.level.block.CreakingHeartBlock.NATURAL)
                && s.getValue(net.minecraft.world.level.block.CreakingHeartBlock.NATURAL)) return false;
        if (s.hasBlockEntity()) return true;
        if (s.hasProperty(LeavesBlock.PERSISTENT) && s.getValue(LeavesBlock.PERSISTENT)) return true;
        Block b = s.getBlock();
        if (b instanceof DynamicBranchBlock || b instanceof DynamicRootySoilBlock || b instanceof LeavesBlock
                || b == Blocks.DIRT || b == Blocks.GRASS_BLOCK || b == Blocks.STONE || b == Blocks.PODZOL
                || b == Blocks.WATER || b == Blocks.COARSE_DIRT || b == Blocks.ROOTED_DIRT || b == Blocks.SNOW
                || b == Blocks.MOSS_CARPET || b == Blocks.PALE_MOSS_CARPET || b == Blocks.MOSSY_COBBLESTONE
                || b == Blocks.SHORT_GRASS || b == Blocks.TALL_GRASS || b == Blocks.FERN) return false;
        if (b == Blocks.DIRT_PATH || b == Blocks.FARMLAND || b == Blocks.TORCH || b == Blocks.WALL_TORCH
                || b == Blocks.REDSTONE_TORCH || b == Blocks.REDSTONE_WALL_TORCH || b == Blocks.LANTERN
                || b == Blocks.SOUL_LANTERN || b == Blocks.CRAFTING_TABLE || b == Blocks.SMITHING_TABLE
                || b == Blocks.FLETCHING_TABLE || b == Blocks.CARTOGRAPHY_TABLE || b == Blocks.LOOM
                || b == Blocks.STONECUTTER || b == Blocks.GRINDSTONE || b == Blocks.NOTE_BLOCK
                || b == Blocks.HAY_BLOCK || b == Blocks.COBBLESTONE || b == Blocks.BRICKS
                || b == Blocks.MUD_BRICKS || b == Blocks.SMOOTH_STONE || b == Blocks.QUARTZ_BLOCK
                || b == Blocks.PRISMARINE || b == Blocks.DARK_PRISMARINE || b == Blocks.PRISMARINE_BRICKS
                || b == Blocks.SEA_LANTERN || b == Blocks.GLOWSTONE || b == Blocks.SHROOMLIGHT
                || b == Blocks.END_ROD
                || b == Blocks.GLASS || b == Blocks.GLASS_PANE || b == Blocks.IRON_BARS
                || b == Blocks.IRON_CHAIN || b == Blocks.NETHER_PORTAL || b == Blocks.BOOKSHELF
                || b == Blocks.CAULDRON || b == Blocks.COMPOSTER || b == Blocks.LADDER || b == Blocks.SCAFFOLDING
                || b == Blocks.REDSTONE_WIRE || b == Blocks.REPEATER || b == Blocks.COMPARATOR || b == Blocks.PISTON
                || b == Blocks.STICKY_PISTON || b == Blocks.OBSERVER || b == Blocks.FLOWER_POT
                || b == Blocks.RESPAWN_ANCHOR || b == Blocks.LODESTONE) return true;
        try {
            for (var tag : BUILDING) if (s.is(tag)) return true;
        } catch (IllegalStateException e) {
            // Bootstrap-only tests can run before Holder.Reference has any tags.
            if (!"Tags not bound".equals(e.getMessage())) throw e;
        }
        // Also cover untagged families such as stained panes, MC 26.4 copper chains, and polished/brick masonry.
        var id = BuiltInRegistries.BLOCK.getKey(b);
        if (id == null) return false;
        String path = id.getPath();
        return path.endsWith("_planks") || path.endsWith("_fence") || path.endsWith("_fence_gate")
                || path.endsWith("_door") || path.endsWith("_trapdoor") || path.endsWith("_stairs")
                || path.endsWith("_slab") || path.endsWith("_wall") || path.endsWith("_rail") || path.equals("rail")
                || path.endsWith("_bricks") || path.endsWith("_tiles") || path.startsWith("polished_")
                || path.endsWith("_wool") || path.endsWith("_carpet")
                || path.endsWith("_sign") || path.endsWith("_button") || path.endsWith("_pressure_plate")
                || path.endsWith("glazed_terracotta") || path.endsWith("_glass") || path.endsWith("_glass_pane")
                || path.endsWith("_chain") || path.endsWith("_froglight") || path.startsWith("quartz_")
                || path.endsWith("lightning_rod")
                || path.endsWith("anvil") || path.endsWith("candle") || path.endsWith("cauldron")
                || path.endsWith("concrete") || path.endsWith("concrete_powder") || path.endsWith("_torch")
                || path.endsWith("_lantern") || path.startsWith("potted_")
                || path.contains("copper") && !path.endsWith("_ore") && !path.startsWith("raw_");
    }

    /** Test one of the upper crown samples, up to the first opaque blocker. */
    public static boolean isShadedByArtificial(ServerLevel level, BlockPos crownTop) {
        var chunk = level.getChunkSource().getChunkNow(crownTop.getX() >> 4, crownTop.getZ() >> 4);
        if (chunk == null) return true;
        var p = new BlockPos.MutableBlockPos();
        int end = Math.min(crownTop.getY() + 16, level.getMaxY());
        for (int y = crownTop.getY() + 1; y <= end; y++) {
            var s = chunk.getBlockState(p.set(crownTop.getX(), y, crownTop.getZ()));
            if (s.is(Blocks.BEE_NEST)) continue;
            if (isArtificial(s)) return true;
            if (s.isSolidRender()) break;
        }
        return false;
    }

    public static boolean nearArtificial(ServerLevel level, BlockPos center, int r) {
        return blocked(level, center, r, 3, Set.of());
    }

    public static boolean nearBuild(ServerLevel level, BlockPos soil) {
        return nearBuild(level, soil, Set.of());
    }

    public static boolean nearBuild(ServerLevel level, BlockPos soil, Set<BlockPos> ownWood) {
        if (blocked(level, soil, 4, 4, ownWood)) return true;
        if (ownWood.isEmpty()) return false;
        // Also protect treehouses, roofs, balconies and bridges touching the upper trunk or limbs (dy > +4).
        int upperMinY = soil.getY() + 5;
        var p = new BlockPos.MutableBlockPos();
        for (BlockPos woodPos : ownWood) {
            if (woodPos.getY() < upperMinY) continue;
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) for (int dy = -1; dy <= 2; dy++) {
                int x = woodPos.getX() + dx, y = woodPos.getY() + dy, z = woodPos.getZ() + dz;
                if (y < level.getMinY() || y > level.getMaxY()) continue;
                var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
                if (chunk == null) return true;
                var s = chunk.getBlockState(p.set(x, y, z));
                if (!isArtificial(s)) continue;
                if (s.is(Blocks.BEE_NEST) && ownNest(level, p, ownWood)) continue;
                return true;
            }
        }
        return false;
    }

    public static boolean corridorBlocked(ServerLevel level, BlockPos segment) {
        return corridorBlocked(level, segment, Set.of());
    }

    public static boolean corridorBlocked(ServerLevel level, BlockPos segment, Set<BlockPos> ownWood) {
        if (blocked(level, segment, 3, 3, ownWood)) return true;
        int x = segment.getX(), y = segment.getY(), z = segment.getZ();
        var envelope = new AABB(x - 3, y - 1, z - 3, x + 4, y + 4, z + 4);
        return !level.getEntitiesOfClass(LivingEntity.class, envelope).isEmpty();
    }

    private static boolean blocked(ServerLevel level, BlockPos center, int r, int above, Set<BlockPos> ownWood) {
        int x0 = center.getX() - r, x1 = center.getX() + r;
        int z0 = center.getZ() - r, z1 = center.getZ() + r;
        int y0 = Math.max(center.getY() - 1, level.getMinY()), y1 = Math.min(center.getY() + above, level.getMaxY());
        var p = new BlockPos.MutableBlockPos();
        for (int cx = x0 >> 4; cx <= x1 >> 4; cx++) for (int cz = z0 >> 4; cz <= z1 >> 4; cz++) {
            var chunk = level.getChunkSource().getChunkNow(cx, cz);
            if (chunk == null) return true; // Never assume an unloaded house or its occupants are absent.
            for (int x = Math.max(x0, cx * 16); x <= Math.min(x1, cx * 16 + 15); x++)
                for (int z = Math.max(z0, cz * 16); z <= Math.min(z1, cz * 16 + 15); z++)
                    for (int y = y0; y <= y1; y++) {
                        var s = chunk.getBlockState(p.set(x, y, z));
                        if (!isArtificial(s)) continue;
                        if (s.is(Blocks.BEE_NEST) && !ownWood.isEmpty() && ownNest(level, p, ownWood)) continue;
                        return true;
                    }
        }
        return false;
    }

    private static boolean ownNest(ServerLevel level, BlockPos p, Set<BlockPos> ownWood) {
        if (!level.hasChunkAt(p) || !(level.getBlockEntity(p) instanceof BeehiveBlockEntity hive)) return false;
        for (Direction d : Direction.values()) {
            var support = p.relative(d);
            if (ownWood.contains(support) && TreeCrownDecor.belongsTo(hive, p, support)) return true;
        }
        return false;
    }
}
