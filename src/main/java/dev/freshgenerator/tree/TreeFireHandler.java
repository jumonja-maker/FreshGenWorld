package dev.freshgenerator.tree;

import dev.freshgenerator.core.GradientNoise;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Handles fire and lightning burnout on living dynamic trees:
 * thick lower trunks (radius >= 4 within 4 blocks of rooty soil) char into fire-resistant
 * dark standing snags (converting rooty soil to scorched coarse dirt) while upper canopies
 * burn cleanly and detached floating branch shards collapse immediately. */
public final class TreeFireHandler {
    private TreeFireHandler() { }
    private static final Direction[] FACES = Direction.values();
    private static final int MAX_SNAG_HEIGHT = 5;
    private static final int PRUNE_BUDGET = 384;

    /** Pure snag-height selector (3..5 blocks) for a thick trunk that chars in fire. */
    public static int charredSnagHeight(long posSeed, int availableTrunk, int baseRadius) {
        if (baseRadius < 4 || availableTrunk < 2) return 0;
        int desired = 3 + (int) (GradientNoise.unit(posSeed ^ 0x54A6_F12EL, baseRadius, availableTrunk) * 3);
        return Math.clamp(Math.min(desired, availableTrunk), 2, MAX_SNAG_HEIGHT);
    }

    /** True when pos is part of an already-charred standing snag (including its uncharred foot and side stub)
     * that should resist further burn-out. */
    public static boolean isCharredSnag(Level level, BlockPos pos) {
        if (!level.hasChunkAt(pos)) return false;
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof DynamicBranchBlock b) || b.stripped() || b instanceof DynamicSurfaceRootBlock) return false;
        if (DynamicBranchBlock.radius(state) < 2) return false;
        if (isFireSnagRootBelow(level, pos, b.family())) return true;
        if (b.family() != WoodFamily.DARK_OAK) return false;
        if (traceSnagColumn(level, pos)) return true;
        // Side charred stub may overhang air: follow its single horizontal link back to the standing snag spine.
        for (Direction d : Direction.Plane.HORIZONTAL) {
            if (!state.getValue(DynamicBranchBlock.connection(d))) continue;
            BlockPos side = pos.relative(d);
            if (!level.hasChunkAt(side)) continue;
            BlockState ss = level.getBlockState(side);
            if (ss.getBlock() instanceof DynamicBranchBlock sb && !sb.stripped()
                    && !(sb instanceof DynamicSurfaceRootBlock)
                    && ss.getValue(DynamicBranchBlock.connection(d.getOpposite()))) {
                if (isFireSnagRootBelow(level, side, sb.family())) return true;
                if (sb.family() == WoodFamily.DARK_OAK && traceSnagColumn(level, side)) return true;
            }
        }
        return false;
    }

    private static boolean isFireSnagRootBelow(Level level, BlockPos branchPos, WoodFamily branchFamily) {
        BlockPos below = branchPos.below();
        if (!level.hasChunkAt(below)) return false;
        BlockState bs = level.getBlockState(below);
        if (!CharredWood.matchesRoot(level, branchPos, branchFamily, bs)) return false;
        if (level instanceof ServerLevel server) {
            var vit = TreeVitality.get(server, below);
            return vit.stage() == dev.freshgenerator.core.tree.TreeVitalityModel.Stage.SNAG
                    && (vit.causeMask() & dev.freshgenerator.core.tree.TreeVitalityModel.FIRE_LIGHTNING) != 0;
        }
        return false;
    }

    private static boolean traceSnagColumn(Level level, BlockPos start) {
        BlockPos cur = start;
        for (int i = 0; i <= MAX_SNAG_HEIGHT; i++) {
            BlockPos below = cur.below();
            if (!level.hasChunkAt(below)) return false;
            BlockState bs = level.getBlockState(below);
            if (bs.getBlock() instanceof DynamicRootySoilBlock) {
                BlockState curState = level.getBlockState(cur);
                if (curState.getBlock() instanceof DynamicBranchBlock cb && isFireSnagRootBelow(level, cur, cb.family())) {
                    return true;
                }
                return false; // living dark oak, not a charred snag
            }
            if (bs.getBlock() instanceof DynamicBranchBlock nb && !nb.stripped() && !(nb instanceof DynamicSurfaceRootBlock)) {
                if (nb.family() == WoodFamily.DARK_OAK
                        || isFireSnagRootBelow(level, below, nb.family())
                        || (level instanceof ServerLevel srv && CharredWood.hasOverride(srv, cur))) {
                    cur = below;
                    continue;
                }
            }
            if (isScorchedBase(bs)) {
                for (int dy = 1; dy <= 4; dy++) {
                    BlockPos up = start.above(dy);
                    if (level.hasChunkAt(up) && level.getBlockState(up).is(BlockTags.LEAVES)) return false;
                }
                return true;
            }
            return false;
        }
        return false;
    }

    private static boolean isScorchedBase(BlockState s) {
        return s.is(Blocks.COARSE_DIRT) || s.is(Blocks.BASALT) || s.is(Blocks.BLACKSTONE)
                || s.is(Blocks.TUFF) || s.is(Blocks.STONE) || s.is(Blocks.ANDESITE);
    }

    /** Intercepts FireBlock.checkBurnOut strictly after the burn roll succeeded.
     * Cancels vanilla removal for the load-bearing core of a natural heart or a newly charred snag. */
    public static boolean onBurnOut(ServerLevel level, BlockPos pos, RandomSource random) {
        if (!level.hasChunkAt(pos)) return false;
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof DynamicBranchBlock b) || b instanceof DynamicSurfaceRootBlock) return false;
        int r = DynamicBranchBlock.radius(state);
        if (b.family() == WoodFamily.PALE_OAK && TreeFeller.supportsHeart(level, pos)) return true;
        if (r >= 4 && charLowerStem(level, pos, b, random)) return true;
        // FireBlock has passed its burn roll. Resolve ownership BEFORE vanilla removes the
        // branch and clears its reciprocal links. The scheduler applies damage after burnout.
        BlockPos root = TreeFeller.rootOf(level, pos);
        if (root != null) TreeDynamicsScheduler.enqueueFire(level, root, (r + 1) / 2);
        return false;
    }

    private static boolean charLowerStem(ServerLevel level, BlockPos pos, DynamicBranchBlock b, RandomSource random) {
        // Locate living rooty soil at most 4 blocks below along the stem.
        BlockPos soil = findLivingSoil(level, pos, b.family());
        if (soil == null) return false;
        BlockPos foot = soil.above();
        BlockState footState = level.getBlockState(foot);
        if (!(footState.getBlock() instanceof DynamicBranchBlock fb)) return false;
        int baseRadius = DynamicBranchBlock.radius(footState);
        if (baseRadius < 4) return false;

        // Collect all owned wood & leaves of the burning tree before modifying it.
        Set<BlockPos> ownWood = TreeFeller.ownedWood(level, soil);
        // A veto only cancels the mod's secondary conversion. The original fire hit still runs.
        if (!ownWood.contains(pos) || !canCharWood(level, ownWood)
                || PlayerBuildGuard.nearBuild(level, soil, ownWood)) return false;
        Set<BlockPos> ownLeaves = TreeFeller.ownedLeaves(level, ownWood);

        // Measure straight/contiguous lower trunk height above foot.
        List<BlockPos> spine = new ArrayList<>();
        BlockPos cur = foot;
        for (int i = 0; i < MAX_SNAG_HEIGHT; i++) {
            BlockState cs = level.getBlockState(cur);
            if (!ownWood.contains(cur) || !(cs.getBlock() instanceof DynamicBranchBlock cb) || cb instanceof DynamicSurfaceRootBlock
                    || cb.family() != b.family()) break;
            spine.add(cur);
            cur = cur.above();
        }
        int snagHeight = charredSnagHeight(soil.asLong() ^ level.getSeed(), spine.size(), baseRadius);
        if (snagHeight < 2) return false;

        // Optional single short broken charred stub arm on the snag (if the living trunk had one).
        BlockPos stubPos = null;
        Direction stubDir = null;
        int stubAnchorIdx = -1;
        for (int i = 1; i < snagHeight - 1 && stubPos == null; i++) {
            BlockPos anchor = spine.get(i);
            for (Direction d : Direction.Plane.HORIZONTAL) {
                BlockPos side = anchor.relative(d);
                if (ownWood.contains(side) && level.getBlockState(side).getBlock() instanceof DynamicBranchBlock sb
                        && !(sb instanceof DynamicSurfaceRootBlock)) {
                    stubPos = side;
                    stubDir = d;
                    stubAnchorIdx = i;
                    break;
                }
            }
        }

        Set<BlockPos> keptSnag = new HashSet<>();
        for (int i = 0; i < snagHeight; i++) keptSnag.add(spine.get(i));
        if (stubPos != null) keptSnag.add(stubPos);

        // Remove upper wood, surface roots, orphaned crown leaves and hanging attachments cleanly via shared cut path.
        Set<BlockPos> cutWood = new LinkedHashSet<>(ownWood);
        cutWood.removeAll(keptSnag);
        TreeVitalityRuntime.remove(level, cutWood, ownLeaves);

        // Retain rootstock on scorched coarse dirt with Stage.SNAG so fire snags unify with lightning snags
        // (fire-resistant while standing, still owned for storm blowdown into decaying deadwood).
        BlockState stock = level.getBlockState(soil);
        if (stock.getBlock() instanceof DynamicRootySoilBlock) {
            BlockState scorchedRoot = stock.setValue(DynamicRootySoilBlock.SUBSTRATE, DynamicRootySoilBlock.Substrate.COARSE_DIRT)
                    .setValue(DynamicRootySoilBlock.STAGE, 15);
            level.setBlock(soil, scorchedRoot, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            int evalDay = (int) (level.getGameTime() / 1200L) & 255;
            TreeVitality.put(level, soil, new dev.freshgenerator.core.tree.TreeVitalityModel.State(
                    0, 0, 0, 15, dev.freshgenerator.core.tree.TreeVitalityModel.Stage.SNAG,
                    dev.freshgenerator.core.tree.TreeVitalityModel.FIRE_LIGHTNING, evalDay));
            CrownMemory.save(level, soil, CrownMemory.EMPTY);
        }
        PlantedCohorts.remove(level, soil);
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos adj = soil.relative(d);
            if (level.hasChunkAt(adj) && level.getBlockState(adj).is(Blocks.GRASS_BLOCK) && random.nextFloat() < 0.45f) {
                level.setBlock(adj, Blocks.COARSE_DIRT.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        }

        // Write the fire-resistant standing snag atomically with KNOWN_SHAPE: keep foot in its original wood family
        // so rootstock ownership survives neighbor updates without mismatch, and char upper spine + side stub to DARK_OAK.
        int snagFlags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        int footR = Math.clamp(baseRadius, 4, 6);
        int footMask = (1 << Direction.DOWN.ordinal()) | (1 << Direction.UP.ordinal());
        level.setBlock(foot, TreeBlocks.branch(b.family(), false).nodeState(footR, false, footMask), snagFlags);
        for (int i = 1; i < snagHeight; i++) {
            BlockPos p = spine.get(i);
            int rNode = Math.max(2, footR - i);
            int mask = 1 << Direction.DOWN.ordinal();
            if (i < snagHeight - 1) mask |= 1 << Direction.UP.ordinal();
            if (i == stubAnchorIdx && stubDir != null) mask |= 1 << stubDir.ordinal();
            CharredWood.scorch(level, p, TreeBlocks.branch(WoodFamily.DARK_OAK, false).nodeState(rNode, false, mask), snagFlags);
        }
        if (stubPos != null && stubDir != null) {
            int stubMask = 1 << stubDir.getOpposite().ordinal();
            CharredWood.scorch(level, stubPos, TreeBlocks.branch(WoodFamily.DARK_OAK, false).nodeState(2, false, stubMask), snagFlags);
        }
        TreeFeller.clearCache();
        return true;
    }

    /** The graph can cross a natural creaking heart. Never erase its block entity, even high
     * above the build check around the foot. Respect stripped wood as in TreeVitalityRuntime. */
    static boolean canCharWood(LevelReader level, Set<BlockPos> wood) {
        for (BlockPos p : wood) {
            if (!level.hasChunkAt(p)) return false;
            BlockState s = level.getBlockState(p);
            if (!(s.getBlock() instanceof DynamicBranchBlock b) || b.stripped() || s.hasBlockEntity()) return false;
        }
        return true;
    }

    /** Aerial roots are graph nodes, not anchors. Like updateShape, allow an actual floor,
     * or a linked wall/ceiling for cave roots. Never guess through an unloaded boundary. */
    static boolean rootSupported(LevelReader level, BlockPos p, BlockState root) {
        for (Direction d : FACES) {
            if (d != Direction.DOWN && !root.getValue(DynamicBranchBlock.connection(d))) continue;
            BlockPos q = p.relative(d);
            if (!level.hasChunkAt(q)) return true;
            BlockState support = level.getBlockState(q);
            if (support.getBlock() instanceof DynamicBranchBlock) continue;
            if (support.getBlock() instanceof DynamicRootySoilBlock) {
                if (d == Direction.DOWN) return true;
            } else if (support.isFaceSturdy(level, q, d.getOpposite())) return true;
        }
        return false;
    }

    /** Called strictly after FireBlock removes/replaces a burned block: drops any floating detached branch fragments. */
    public static void afterBurnOut(ServerLevel level, BlockPos burned) {
        if (level.getBlockState(burned).getBlock() instanceof DynamicBranchBlock) return;
        var removed = new LinkedHashSet<BlockPos>();
        removed.add(burned.immutable());
        for (Direction d : FACES) {
            BlockPos n = burned.relative(d);
            if (!level.hasChunkAt(n)) continue;
            BlockState ns = level.getBlockState(n);
            if (!(ns.getBlock() instanceof DynamicBranchBlock b) || b instanceof DynamicSurfaceRootBlock) continue;
            pruneIfFloating(level, n, removed);
        }
        // Check once after all supports are gone. The marker and surviving braces
        // protect relocated colonies, placed nests and nests on neighbouring trees.
        TreeCrownDecor.releaseNests(level, removed, Map.of(), null);
    }

    private static void pruneIfFloating(ServerLevel level, BlockPos start, Set<BlockPos> removed) {
        var visited = new LinkedHashSet<BlockPos>();
        var queue = new ArrayDeque<BlockPos>();
        visited.add(start);
        queue.add(start);
        boolean anchored = false;
        while (!queue.isEmpty() && visited.size() < PRUNE_BUDGET) {
            BlockPos p = queue.removeFirst();
            BlockState s = level.getBlockState(p);
            if (!(s.getBlock() instanceof DynamicBranchBlock b)) continue;
            if (b instanceof DynamicSurfaceRootBlock && rootSupported(level, p, s)) {
                anchored = true;
                break;
            }
            BlockPos below = p.below();
            if (level.hasChunkAt(below)) {
                BlockState bs = level.getBlockState(below);
                if (bs.getBlock() instanceof DynamicRootySoilBlock
                        || (s.getValue(DynamicBranchBlock.connection(Direction.DOWN))
                            && isScorchedBase(bs) && b.family() == WoodFamily.DARK_OAK
                            && (CharredWood.hasOverride(level, p) || isCharredSnag(level, p)))) {
                    anchored = true;
                    break;
                }
            }
            for (Direction d : FACES) {
                if (!s.getValue(DynamicBranchBlock.connection(d))) continue;
                BlockPos q = p.relative(d);
                if (!level.hasChunkAt(q)) {
                    anchored = true; // never prune across unloaded chunk boundary
                    break;
                }
                if (visited.contains(q)) continue;
                BlockState qs = level.getBlockState(q);
                // The vanilla heart has no branch mask. Do not sever its supporting logs
                // merely because the branch walk cannot continue through the block entity.
                if (qs.is(Blocks.CREAKING_HEART) && DynamicBranchBlock.canConnect(s, d, qs)) return;
                if (qs.getBlock() instanceof DynamicBranchBlock && DynamicBranchBlock.canConnect(s, d, qs)) {
                    visited.add(q);
                    queue.addLast(q);
                }
            }
            if (anchored) break;
        }
        if (anchored || visited.size() >= PRUNE_BUDGET) return;
        var foliage = TreeFeller.afterPruning(level, visited, Set.of());
        for (BlockPos p : visited) {
            if (level.hasChunkAt(p) && level.getBlockState(p).getBlock() instanceof DynamicBranchBlock) {
                if (level.removeBlock(p, false)) removed.add(p);
            }
        }
        foliage.forEach((lp, dist) -> {
            if ((dist == 0 || dist == 7) && level.hasChunkAt(lp)) {
                var ls = level.getBlockState(lp);
                if (ls.getBlock() instanceof LeavesBlock && !ls.getValue(LeavesBlock.PERSISTENT)) {
                    level.scheduleTick(lp, ls.getBlock(), 1);
                }
            }
        });
        TreeFeller.clearCache();
    }

    private static BlockPos findLivingSoil(ServerLevel level, BlockPos pos, WoodFamily family) {
        BlockPos cur = pos;
        for (int dy = 0; dy <= 4; dy++) {
            BlockPos below = cur.below();
            if (!level.hasChunkAt(below)) return null;
            BlockState bs = level.getBlockState(below);
            if (bs.getBlock() instanceof DynamicRootySoilBlock
                    && WoodFamily.of(DynamicRootySoilBlock.species(bs)) == family) {
                return below;
            }
            if (bs.getBlock() instanceof DynamicBranchBlock nb && !(nb instanceof DynamicSurfaceRootBlock)
                    && nb.family() == family) {
                cur = below;
                continue;
            }
            return null;
        }
        return null;
    }
}
