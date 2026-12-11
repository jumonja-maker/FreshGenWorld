package dev.freshgenerator.village;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.material.Fluids;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.function.IntPredicate;

/** Keeps every village template water source watertight after placement (iter52, seed -489308935095465807
 * X-818 Y94 Z-860: terrain-matching savanna street farms placed irrigation water 1 block above neighbouring
 * farmland on hillsides, spilling 45+ blocks downhill; savanna_large_farm_2 also places water on its outer
 * template edge, and several rigid farms/pens/wells place water at y=0 with no floor beneath).
 * <p>All repairs edit only the water column itself (never burying crops or blocking village paths):
 * first anchoring any open floor, then sinking an exposed source 1-2 blocks straight down into an enclosed
 * ground pocket, or sealing an unsealable cliff/slope step with retaining soil/stone so upper pools stay held. */
public final class VillageWaterContain {
    public static final int MAX_ANCHOR_DEPTH = 16;
    public static final int MAX_SINK = 2;
    private static final int MAX_PASSES = 8;
    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private VillageWaterContain() { }

    /** Village templates whose water sources must stay enclosed (excludes the intentional cascade of plains_fountain_01). */
    public static boolean eligibleTemplate(String id) {
        if (id == null || !id.startsWith("minecraft:village/")) return false;
        return !id.contains("plains_fountain");
    }

    /** Outcome of the pure column containment decision: 0 keep in place, >0 sink by that many blocks, -1 plug with solid. */
    public static int planAction(boolean openSide, boolean waterAbove, int maxSink,
                                 IntPredicate sinkable, IntPredicate enclosedAt, IntPredicate floorReadyAt) {
        if (!openSide) return 0;
        if (!waterAbove) {
            for (int d = 1; d <= maxSink; d++) {
                if (!sinkable.test(d)) break;
                if (enclosedAt.test(d) && floorReadyAt.test(d)) return d;
            }
        }
        return -1;
    }

    /** Solid floor anchor depth under a water column (0 = already solid, >0 = fillable air depth, -1 = unanchorable void/lava). */
    public static int floorAnchorDepth(int availableDepth, IntPredicate solid, IntPredicate fillable) {
        int limit = Math.min(MAX_ANCHOR_DEPTH, availableDepth);
        for (int d = 1; d <= limit; d++) {
            if (solid.test(d)) return d - 1;
            if (!fillable.test(d)) return -1;
        }
        return -1;
    }

    /** Ground blocks a recessed irrigation trough may carve into when sinking 1-2 blocks on a slope. */
    static boolean isSinkableGround(BlockState state) {
        Block b = state.getBlock();
        return b == Blocks.DIRT || b == Blocks.GRASS_BLOCK || b == Blocks.COARSE_DIRT || b == Blocks.ROOTED_DIRT
                || b == Blocks.FARMLAND || b == Blocks.DIRT_PATH || b == Blocks.PODZOL || b == Blocks.MYCELIUM
                || b == Blocks.MUD || b == Blocks.CLAY || b == Blocks.SAND || b == Blocks.RED_SAND
                || b == Blocks.SANDSTONE || b == Blocks.RED_SANDSTONE || b == Blocks.GRAVEL
                || b == Blocks.STONE || b == Blocks.COBBLESTONE || b == Blocks.MOSSY_COBBLESTONE
                || b == Blocks.ANDESITE || b == Blocks.DIORITE || b == Blocks.GRANITE
                || b == Blocks.TERRACOTTA || b == Blocks.SNOW_BLOCK;
    }

    static boolean holdsWater(BlockState state) {
        return state.getFluidState().is(Fluids.WATER)
                || (!state.isAir() && !state.canBeReplaced(Fluids.WATER) && state.getFluidState().isEmpty());
    }

    static boolean blocksBelow(BlockState state) {
        return state.isSolid() && !state.canBeReplaced(Fluids.WATER) && state.getFluidState().isEmpty();
    }

    static boolean fillableBelow(BlockState state) {
        return state.isAir() || (state.canBeReplaced(Fluids.WATER) && state.getFluidState().isEmpty());
    }

    private static BlockState fillBlock(String templateId) {
        if (templateId.contains("/desert/")) return Blocks.SANDSTONE.defaultBlockState();
        if (templateId.contains("well_bottom") || templateId.contains("meeting_point")) return Blocks.COBBLESTONE.defaultBlockState();
        return Blocks.DIRT.defaultBlockState();
    }

    public static void contain(WorldGenRegion region, StructureTemplate template, String templateId,
                               StructureTemplatePool.Projection projection, BlockPos origin,
                               Rotation rotation, BoundingBox writeBounds) {
        var placement = new StructurePlaceSettings().setRotation(rotation);
        var waterCells = template.filterBlocks(origin, placement, Blocks.WATER);
        if (waterCells.isEmpty()) return;

        boolean terrainMatching = projection == StructureTemplatePool.Projection.TERRAIN_MATCHING;
        BoundingBox templateBox = terrainMatching ? null : template.getBoundingBox(placement, origin);
        BlockState fill = fillBlock(templateId);

        List<BlockPos> placed = findPlacedWater(region, waterCells, terrainMatching, writeBounds);
        if (placed.isEmpty()) return;

        // First guarantee every water column has a watertight solid floor beneath its deepest water block.
        List<BlockPos> active = new ArrayList<>(placed.size());
        var checkedFloor = new HashSet<Long>();
        for (BlockPos pos : placed) {
            if (!region.getBlockState(pos).is(Blocks.WATER)) continue;
            long col = ((long) pos.getX() << 32) | (pos.getZ() & 0xffffffffL);
            if (checkedFloor.add(col) && !sealFloor(region, pos, fill)) continue;
            if (region.getBlockState(pos).is(Blocks.WATER)) active.add(pos);
        }
        if (active.isEmpty()) return;

        // Process from lowest Y up and iterate to fixpoint: sinking a cell exposes higher adjacent cells
        // on a slope, which then sink into the lower pool or plug as a terrace check-dam holding upper pools.
        for (int pass = 0; pass < MAX_PASSES; pass++) {
            active.removeIf(java.util.Objects::isNull);
            if (active.isEmpty()) break;
            active.sort(Comparator.comparingInt((BlockPos p) -> p.getY()).thenComparingInt(p -> p.getX()).thenComparingInt(p -> p.getZ()));
            boolean changed = false;
            for (int i = 0; i < active.size(); i++) {
                BlockPos pos = active.get(i);
                if (pos == null) continue;
                BlockState cur = region.getBlockState(pos);
                if (!cur.is(Blocks.WATER)) { active.set(i, null); continue; }
                if (sidesEnclosed(region, pos, terrainMatching, writeBounds, templateBox)) continue;

                boolean waterAbove = region.getBlockState(pos.above()).is(Blocks.WATER);
                int action = planAction(true, waterAbove, MAX_SINK,
                        d -> pos.getY() - d > region.getMinY() && isSinkableGround(region.getBlockState(pos.below(d))),
                        d -> sidesEnclosed(region, pos.below(d), terrainMatching, writeBounds, templateBox),
                        d -> canHoldFloor(region, pos.below(d)));
                if (action > 0) {
                    BlockPos target = pos.below(action);
                    if (!ensureFloorAt(region, target, fill)) {
                        region.setBlock(pos, fill, 2);
                        active.set(i, null);
                    } else {
                        region.setBlock(target, Blocks.WATER.defaultBlockState(), 2);
                        for (int k = 0; k < action; k++) {
                            region.setBlock(pos.below(k), Blocks.AIR.defaultBlockState(), 2);
                        }
                        active.set(i, target);
                    }
                    changed = true;
                } else {
                    region.setBlock(pos, fill, 2);
                    active.set(i, null);
                    changed = true;
                }
            }
            if (!changed) break;
        }
    }

    private static List<BlockPos> findPlacedWater(WorldGenRegion region,
                                                  List<StructureTemplate.StructureBlockInfo> cells,
                                                  boolean terrainMatching, BoundingBox writeBounds) {
        List<BlockPos> out = new ArrayList<>(cells.size());
        var seenPos = new HashSet<BlockPos>();
        var seenCols = terrainMatching ? new HashSet<Long>() : null;
        for (var cell : cells) {
            int x = cell.pos().getX(), z = cell.pos().getZ();
            if (x < writeBounds.minX() || x > writeBounds.maxX() || z < writeBounds.minZ() || z > writeBounds.maxZ()) continue;
            if (terrainMatching) {
                long col = ((long) x << 32) | (z & 0xffffffffL);
                if (!seenCols.add(col)) continue;
                int top = Math.min(region.getMaxY(), Math.max(
                        region.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z),
                        region.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z)) + 1);
                int lo = Math.max(region.getMinY() + 1, top - 16);
                for (int y = top; y >= lo; y--) {
                    BlockPos p = new BlockPos(x, y, z);
                    if (region.getBlockState(p).is(Blocks.WATER) && seenPos.add(p)) out.add(p);
                }
            } else {
                int baseY = cell.pos().getY();
                for (int dy = 0; dy <= 1; dy++) {
                    int y = baseY - dy;
                    if (y <= region.getMinY() || y > region.getMaxY()) continue;
                    BlockPos p = new BlockPos(x, y, z);
                    if (region.getBlockState(p).is(Blocks.WATER) && seenPos.add(p)) { out.add(p); break; }
                }
            }
        }
        return out;
    }

    private static boolean sidesEnclosed(WorldGenRegion region, BlockPos pos, boolean terrainMatching,
                                         BoundingBox writeBounds, BoundingBox templateBox) {
        int y = pos.getY();
        for (int[] d : DIRS) {
            int nx = pos.getX() + d[0], nz = pos.getZ() + d[1];
            boolean inBounds = nx >= writeBounds.minX() && nx <= writeBounds.maxX()
                    && nz >= writeBounds.minZ() && nz <= writeBounds.maxZ();
            BlockState nb = region.getBlockState(new BlockPos(nx, y, nz));
            if (holdsWater(nb)) continue;
            // For a rigid piece split across a chunk border, an interior neighbour outside writeBounds belongs
            // to the same piece's other chunk and will place its own wall/water when that chunk runs.
            if (!inBounds && !terrainMatching && templateBox != null && templateBox.isInside(nx, y, nz)) continue;
            return false;
        }
        return true;
    }

    private static boolean sealFloor(WorldGenRegion region, BlockPos anyWater, BlockState fill) {
        int x = anyWater.getX(), z = anyWater.getZ();
        int bot = anyWater.getY();
        while (bot > region.getMinY() + 1 && region.getBlockState(new BlockPos(x, bot - 1, z)).is(Blocks.WATER)) bot--;
        BlockPos bottom = new BlockPos(x, bot, z);
        if (blocksBelow(region.getBlockState(bottom.below()))) return true;
        int depth = floorAnchorDepth(bot - region.getMinY(),
                d -> blocksBelow(region.getBlockState(bottom.below(d))),
                d -> fillableBelow(region.getBlockState(bottom.below(d))));
        if (depth >= 0) {
            for (int d = 1; d <= depth; d++) {
                region.setBlock(bottom.below(d), d <= 3 ? fill : Blocks.STONE.defaultBlockState(), 2);
            }
            return true;
        }
        // Unanchorable void/lava beneath: replace the whole water column with solid block so it cannot pour down.
        int top = anyWater.getY();
        while (top < region.getMaxY() && region.getBlockState(new BlockPos(x, top + 1, z)).is(Blocks.WATER)) top++;
        for (int y = bot; y <= top; y++) {
            region.setBlock(new BlockPos(x, y, z), fill, 2);
        }
        return false;
    }

    private static boolean canHoldFloor(WorldGenRegion region, BlockPos target) {
        if (blocksBelow(region.getBlockState(target.below()))) return true;
        return floorAnchorDepth(target.getY() - region.getMinY(),
                d -> blocksBelow(region.getBlockState(target.below(d))),
                d -> fillableBelow(region.getBlockState(target.below(d)))) >= 0;
    }

    private static boolean ensureFloorAt(WorldGenRegion region, BlockPos target, BlockState fill) {
        if (blocksBelow(region.getBlockState(target.below()))) return true;
        int depth = floorAnchorDepth(target.getY() - region.getMinY(),
                d -> blocksBelow(region.getBlockState(target.below(d))),
                d -> fillableBelow(region.getBlockState(target.below(d))));
        if (depth < 0) return false;
        for (int d = 1; d <= depth; d++) {
            region.setBlock(target.below(d), d <= 3 ? fill : Blocks.STONE.defaultBlockState(), 2);
        }
        return true;
    }
}
