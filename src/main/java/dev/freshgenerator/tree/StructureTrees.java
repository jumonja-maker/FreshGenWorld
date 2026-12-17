package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeSpecies;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Converts baked-in vanilla trees inside MC 26.4 {@code minecraft:abandoned_camp/*} jigsaw templates
 * into rooted, reciprocal dynamic trees deterministically from the full template geometry so cross-chunk
 * trees never split, while leaving tent poles and campfire logs untouched. */
public final class StructureTrees {
    private StructureTrees() {}

    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
    private static final Direction[] FACES = Direction.values();
    private static final WoodFamily[] NATURAL_FAMILIES = {
            WoodFamily.OAK, WoodFamily.DARK_OAK, WoodFamily.BIRCH, WoodFamily.POPLAR,
            WoodFamily.SPRUCE, WoodFamily.JUNGLE, WoodFamily.ACACIA, WoodFamily.CHERRY,
            WoodFamily.MANGROVE, WoodFamily.PALE_OAK
    };

    public static boolean matches(Identifier template) {
        return template != null && template.getNamespace().equals("minecraft")
                && template.getPath().startsWith("abandoned_camp/");
    }

    private static List<Block> matchingLeaves(WoodFamily family) {
        return switch (family) {
            case POPLAR -> List.of(Blocks.YELLOW_POPLAR_LEAVES, Blocks.ORANGE_POPLAR_LEAVES, Blocks.RED_POPLAR_LEAVES);
            case JUNGLE -> List.of(Blocks.JUNGLE_LEAVES, Blocks.OAK_LEAVES);
            case OAK -> List.of(Blocks.OAK_LEAVES, Blocks.AZALEA_LEAVES, Blocks.FLOWERING_AZALEA_LEAVES);
            default -> List.of(family.leaves());
        };
    }

    private static boolean leafMatchesFamily(Block leaf, WoodFamily family) {
        for (Block allowed : matchingLeaves(family)) {
            if (leaf == allowed) return true;
        }
        return false;
    }

    private static TreeSpecies speciesFor(WoodFamily family, BlockPos anchor, Set<BlockPos> compLeaves, Map<BlockPos, Block> leafMap) {
        if (family == WoodFamily.OAK) {
            for (BlockPos lp : compLeaves) {
                Block b = leafMap.get(lp);
                if (b == Blocks.AZALEA_LEAVES || b == Blocks.FLOWERING_AZALEA_LEAVES) return TreeSpecies.AZALEA;
            }
        }
        return TreeSpecies.valueOf(family.name());
    }

    public static boolean replace(StructureTemplate template, WorldGenLevel world, BlockPos origin,
                                  Rotation rotation, BoundingBox bounds) {
        if (template == null) return false;
        StructurePlaceSettings settings = new StructurePlaceSettings().setRotation(rotation);
        Map<BlockPos, WoodFamily> templateLogs = new LinkedHashMap<>();
        Set<WoodFamily> presentFamilies = new HashSet<>();
        for (WoodFamily family : NATURAL_FAMILIES) {
            var infos = template.filterBlocks(origin, settings, family.log(false));
            if (infos.isEmpty()) continue;
            presentFamilies.add(family);
            for (var info : infos) templateLogs.put(info.pos().immutable(), family);
        }
        if (templateLogs.isEmpty()) return false;

        Map<BlockPos, Block> templateLeaves = new HashMap<>();
        Set<Block> leafBlocksQueried = new HashSet<>();
        for (WoodFamily family : presentFamilies) {
            for (Block leafBlock : matchingLeaves(family)) {
                if (!leafBlocksQueried.add(leafBlock)) continue;
                var infos = template.filterBlocks(origin, settings, leafBlock);
                for (var info : infos) templateLeaves.put(info.pos().immutable(), leafBlock);
            }
        }
        if (templateLeaves.isEmpty()) return false;
        return replaceBlocks(world, bounds, templateLogs, templateLeaves);
    }

    static boolean replaceBlocks(WorldGenLevel world, BoundingBox bounds,
                                 Map<BlockPos, WoodFamily> templateLogs,
                                 Map<BlockPos, Block> templateLeaves) {
        if (templateLogs.isEmpty() || templateLeaves.isEmpty()) return false;
        // Deterministic traversal order independent of template palette ordering.
        List<BlockPos> sortedLogs = new ArrayList<>(templateLogs.keySet());
        sortedLogs.sort(Comparator.comparingInt((BlockPos p) -> p.getY())
                .thenComparingInt(p -> p.getX()).thenComparingInt(p -> p.getZ()));

        Set<BlockPos> visited = new HashSet<>();
        boolean changedAny = false;
        for (BlockPos seed : sortedLogs) {
            if (!visited.add(seed)) continue;
            WoodFamily family = templateLogs.get(seed);
            Set<BlockPos> comp = new HashSet<>();
            ArrayDeque<BlockPos> q = new ArrayDeque<>();
            q.add(seed);
            comp.add(seed);
            while (!q.isEmpty()) {
                BlockPos cur = q.removeFirst();
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            if (dx == 0 && dy == 0 && dz == 0) continue;
                            BlockPos nb = cur.offset(dx, dy, dz);
                            if (templateLogs.get(nb) == family && visited.add(nb)) {
                                comp.add(nb);
                                q.addLast(nb);
                            }
                        }
                    }
                }
            }
            // Only convert log components actually carrying matching leaves (never tent poles or campfire logs).
            int adjacentMatchingLeaves = 0;
            for (BlockPos lp : comp) {
                for (Direction d : FACES) {
                    Block lb = templateLeaves.get(lp.relative(d));
                    if (lb != null && leafMatchesFamily(lb, family)) adjacentMatchingLeaves++;
                }
            }
            if (adjacentMatchingLeaves == 0) continue;
            if (convertComponent(world, bounds, family, comp, templateLeaves)) changedAny = true;
        }
        return changedAny;
    }

    private static boolean convertComponent(WorldGenLevel world, BoundingBox bounds, WoodFamily family,
                                            Set<BlockPos> rawLogs, Map<BlockPos, Block> templateLeaves) {
        // Pick deterministic root anchor: lowest Y, then lowest (X, Z).
        BlockPos anchor = null;
        for (BlockPos p : rawLogs) {
            if (anchor == null || p.getY() < anchor.getY()
                    || (p.getY() == anchor.getY() && (p.getX() < anchor.getX()
                    || (p.getX() == anchor.getX() && p.getZ() < anchor.getZ())))) {
                anchor = p;
            }
        }
        if (anchor == null) return false;

        // Build a 6-connected spanning tree rooted at anchor, inserting elbow nodes for any diagonal vanilla logs.
        Map<BlockPos, BlockPos> parent = new LinkedHashMap<>();
        Map<BlockPos, Integer> dist = new HashMap<>();
        Set<BlockPos> remaining = new HashSet<>(rawLogs);
        Set<BlockPos> elbows = new HashSet<>();
        parent.put(anchor, anchor);
        dist.put(anchor, 0);
        remaining.remove(anchor);

        ArrayDeque<BlockPos> bfs = new ArrayDeque<>();
        bfs.add(anchor);
        while (true) {
            while (!bfs.isEmpty()) {
                BlockPos cur = bfs.removeFirst();
                int cd = dist.get(cur);
                for (Direction d : FACES) {
                    BlockPos nb = cur.relative(d);
                    if (remaining.remove(nb)) {
                        parent.put(nb, cur);
                        dist.put(nb, cd + 1);
                        bfs.addLast(nb);
                    }
                }
            }
            if (remaining.isEmpty()) break;
            // Find deterministic closest (connected, remaining) pair with Chebyshev distance 1 to bridge diagonally.
            BlockPos bestFrom = null, bestTo = null;
            int bestManhattan = Integer.MAX_VALUE;
            for (BlockPos target : remaining) {
                for (BlockPos src : parent.keySet()) {
                    int dx = Math.abs(target.getX() - src.getX());
                    int dy = Math.abs(target.getY() - src.getY());
                    int dz = Math.abs(target.getZ() - src.getZ());
                    if (dx <= 1 && dy <= 1 && dz <= 1) {
                        int m = dx + dy + dz;
                        if (m < bestManhattan
                                || (m == bestManhattan && (comparePos(src, bestFrom) < 0
                                || (src.equals(bestFrom) && comparePos(target, bestTo) < 0)))) {
                            bestManhattan = m;
                            bestFrom = src;
                            bestTo = target;
                        }
                    }
                }
            }
            if (bestFrom == null || bestTo == null) break;
            BlockPos cur = bestFrom;
            int cd = dist.get(cur);
            // Step Y first (natural branch elbow), then X, then Z.
            if (cur.getY() != bestTo.getY()) {
                BlockPos step = new BlockPos(cur.getX(), bestTo.getY(), cur.getZ());
                if (!step.equals(bestTo) && !parent.containsKey(step)) {
                    parent.put(step, cur);
                    dist.put(step, ++cd);
                    elbows.add(step);
                    cur = step;
                }
            }
            if (cur.getX() != bestTo.getX()) {
                BlockPos step = new BlockPos(bestTo.getX(), cur.getY(), cur.getZ());
                if (!step.equals(bestTo) && !parent.containsKey(step)) {
                    parent.put(step, cur);
                    dist.put(step, ++cd);
                    elbows.add(step);
                    cur = step;
                }
            }
            remaining.remove(bestTo);
            parent.put(bestTo, cur);
            dist.put(bestTo, cd + 1);
            bfs.addLast(bestTo);
        }

        // Compute reciprocal connection masks and subtree heights for smooth natural taper.
        Map<BlockPos, Integer> masks = new HashMap<>(parent.size() * 2);
        for (BlockPos p : parent.keySet()) masks.put(p, 0);
        masks.put(anchor, 1 << Direction.DOWN.ordinal());
        int maxDist = 0;
        for (var e : parent.entrySet()) {
            BlockPos child = e.getKey(), par = e.getValue();
            maxDist = Math.max(maxDist, dist.get(child));
            if (child.equals(par)) continue;
            Direction dir = Direction.getNearest(child.subtract(par), Direction.UP);
            masks.put(par, masks.get(par) | (1 << dir.ordinal()));
            masks.put(child, masks.get(child) | (1 << dir.getOpposite().ordinal()));
        }

        // Compute leaf distances (1..6) for matching leaves belonging to this tree component.
        Map<BlockPos, Integer> leafDist = new HashMap<>();
        ArrayDeque<BlockPos> lq = new ArrayDeque<>();
        for (BlockPos woodPos : parent.keySet()) {
            for (Direction d : FACES) {
                BlockPos lp = woodPos.relative(d);
                if (parent.containsKey(lp) || leafDist.containsKey(lp)) continue;
                Block lb = templateLeaves.get(lp);
                if (lb != null && leafMatchesFamily(lb, family)) {
                    leafDist.put(lp, 1);
                    lq.addLast(lp);
                }
            }
        }
        while (!lq.isEmpty()) {
            BlockPos cur = lq.removeFirst();
            int nextD = leafDist.get(cur) + 1;
            if (nextD > 6) continue;
            for (Direction d : FACES) {
                BlockPos nb = cur.relative(d);
                if (parent.containsKey(nb) || leafDist.containsKey(nb)) continue;
                Block lb = templateLeaves.get(nb);
                if (lb != null && leafMatchesFamily(lb, family)) {
                    leafDist.put(nb, nextD);
                    lq.addLast(nb);
                }
            }
        }

        int baseRadius = rawLogs.size() == 1 ? 3 : rawLogs.size() >= 18 ? 7 : 6;
        int tipRadius = rawLogs.size() == 1 ? 3 : 2;
        TreeSpecies species = speciesFor(family, anchor, leafDist.keySet(), templateLeaves);
        DynamicBranchBlock branch = TreeBlocks.branch(family, false);
        boolean changed = false;

        // 1. Place DynamicRootySoilBlock at anchor.below() when owned by this chunk bounds.
        BlockPos soil = anchor.below();
        if (bounds.isInside(soil) && world.ensureCanWrite(soil)) {
            BlockState ground = world.getBlockState(soil);
            if (ground.is(Blocks.DIRT_PATH)) ground = Blocks.DIRT.defaultBlockState();
            BlockState root = DynamicRootySoilBlock.stateFor(ground, species, 15);
            if (root == null && (ground.isSolidRender() || ground.is(Blocks.SNOW_BLOCK))) {
                root = DynamicRootySoilBlock.stateFor(Blocks.DIRT.defaultBlockState(), species, 15);
            }
            if (root != null && world.setBlock(soil, root, FLAGS)) changed = true;
        }

        // 2. Replace vanilla logs (and inserted diagonal elbows) inside bounds with tapered DynamicBranchBlocks.
        for (var e : masks.entrySet()) {
            BlockPos p = e.getKey();
            if (!bounds.isInside(p) || !world.ensureCanWrite(p)) continue;
            BlockState cur = world.getBlockState(p);
            boolean expected = elbows.contains(p)
                    ? (cur.isAir() || cur.getBlock() instanceof LeavesBlock)
                    : cur.is(family.log(false));
            if (!expected) continue;
            int d = dist.get(p);
            int radius = maxDist == 0 ? baseRadius
                    : Math.clamp((int) Math.round(baseRadius - (baseRadius - tipRadius) * (d / (double) maxDist)),
                    tipRadius, baseRadius);
            if (elbows.contains(p)) radius = Math.min(radius, 3);
            if (world.setBlock(p, branch.nodeState(radius, false, e.getValue()), FLAGS)) changed = true;
        }

        // 3. Unpersist converted tree's leaves inside bounds and apply exact 6-connected distance so felling cleans them.
        for (var e : leafDist.entrySet()) {
            BlockPos p = e.getKey();
            if (!bounds.isInside(p) || !world.ensureCanWrite(p)) continue;
            BlockState cur = world.getBlockState(p);
            if (!(cur.getBlock() instanceof LeavesBlock) || !leafMatchesFamily(cur.getBlock(), family)) continue;
            BlockState updated = cur.setValue(LeavesBlock.PERSISTENT, false)
                    .setValue(LeavesBlock.DISTANCE, e.getValue());
            if (cur != updated && world.setBlock(p, updated, FLAGS)) changed = true;
        }
        return changed;
    }

    private static int comparePos(BlockPos a, BlockPos b) {
        if (b == null) return -1;
        int c = Integer.compare(a.getY(), b.getY());
        if (c != 0) return c;
        c = Integer.compare(a.getX(), b.getX());
        return c != 0 ? c : Integer.compare(a.getZ(), b.getZ());
    }
}
