package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeFallPhysics;
import dev.freshgenerator.core.tree.TreeVitalityModel;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;

/** One server-thread transaction. A failed bearing or a protected corridor never removes the standing tree. */
public final class TreeFallExecutor {
    private static final Direction[] FACES = Direction.values();
    private final ServerLevel level;
    private final BlockPos soil;
    private final Set<BlockPos> wood, leaves;
    private final boolean burned, uprooted;
    private final Map<BlockPos, Part> parts = new LinkedHashMap<>();
    private final Map<Integer, BlockPos> trunk = new LinkedHashMap<>();
    private final LinkedHashMap<BlockPos, BlockState> changes = new LinkedHashMap<>();

    private TreeFallExecutor(ServerLevel level, BlockPos soil, Set<BlockPos> wood, Set<BlockPos> leaves, int causes) {
        this.level = level;
        this.soil = soil.immutable();
        this.wood = wood;
        this.leaves = leaves;
        burned = (causes & TreeVitalityModel.FIRE_LIGHTNING) != 0;
        uprooted = (causes & (TreeVitalityModel.ROOT_LOSS | TreeVitalityModel.WATER)) != 0;
    }

    public static boolean execute(ServerLevel level, BlockPos soil, Set<BlockPos> ownWood, Set<BlockPos> ownLeaves,
                                  int causeMask, double downX, double downZ, double undermineX, double undermineZ) {
        if (ownWood.size() < 5 || !ownWood.contains(soil.above()) || !level.hasChunkAt(soil)) return false;
        var fall = new TreeFallExecutor(level, soil, ownWood, ownLeaves, causeMask);
        return fall.tryFall(downX, downZ, undermineX, undermineZ);
    }

    private boolean tryFall(double downX, double downZ, double undermineX, double undermineZ) {
        var stock = level.getBlockState(soil);
        if (!(stock.getBlock() instanceof DynamicRootySoilBlock)
                || PlayerBuildGuard.nearBuild(level, soil, wood)
                || !level.getEntitiesOfClass(LivingEntity.class, new AABB(soil).inflate(4, 4, 4)).isEmpty()) return false;
        var mass = new TreeFallPhysics.Mass();
        int height = 0;
        for (var p : wood) {
            if (!available(p)) return false;
            var s = level.getBlockState(p);
            if (!(s.getBlock() instanceof DynamicBranchBlock) || s.hasBlockEntity()) return false;
            boolean root = s.getBlock() instanceof DynamicSurfaceRootBlock;
            if (!root) {
                int h = p.getY() - soil.getY();
                height = Math.max(height, h);
                // Attribute each fallen trunk slice to its thickest original stem, not
                // the unrelated block that happens to lie under its destination.
                var prior = trunk.get(h);
                int r = DynamicBranchBlock.radius(s);
                int old = prior == null ? 0 : DynamicBranchBlock.radius(level.getBlockState(prior));
                if (r > old || r == old && (p.distManhattan(soil) < prior.distManhattan(soil)
                        || p.distManhattan(soil) == prior.distManhattan(soil) && p.compareTo(prior) < 0))
                    trunk.put(h, p);
            }
            mass.addWood(p.getX() - soil.getX(), p.getZ() - soil.getZ(), DynamicBranchBlock.radius(s), root);
        }
        if (height < 4) return false;
        for (var p : leaves) {
            if (!available(p)) return false;
            var s = level.getBlockState(p);
            if (!s.hasProperty(LeavesBlock.PERSISTENT) || s.getValue(LeavesBlock.PERSISTENT) || s.hasBlockEntity()) return false;
            mass.addLeaf(p.getX() - soil.getX(), p.getZ() - soil.getZ());
        }
        double angle = TreeFallPhysics.angle(mass, downX, downZ, undermineX, undermineZ,
                level.getSeed(), soil.getX(), soil.getZ());
        int radius = DynamicBranchBlock.radius(level.getBlockState(soil.above()));
        var plan = TreeFallPhysics.planLaydown(angle, height, radius, uprooted, soil.getY(),
                this::ground, p -> preflight(p, stock, radius));
        return plan != null && commit();
    }

    private boolean available(BlockPos p) {
        return level.isInWorldBounds(p)
                && level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4) != null
                && level.ensureCanWrite(p);
    }

    /** Scan relative to the preceding contact. Water is a void for the profile, never a bearing. */
    private int ground(int dx, int dz, int ref) {
        var at = new BlockPos.MutableBlockPos();
        for (int y = Math.min(ref + 4, level.getMaxY()); y >= Math.max(ref - 5, level.getMinY()); y--) {
            at.set(soil.getX() + dx, y, soil.getZ() + dz);
            if (!available(at)) return TreeFallPhysics.NO_GROUND;
            BlockState s = level.getBlockState(at);
            if (s.isAir() || wood.contains(at) || s.is(BlockTags.LEAVES) || s.is(Blocks.WATER)
                    || s.canBeReplaced() && s.getFluidState().isEmpty()) continue;
            boolean natural = DynamicRootySoilBlock.Substrate.from(s) != null || s.is(BlockTags.BASE_STONE_OVERWORLD)
                    || s.is(Blocks.GRAVEL) || s.is(Blocks.SNOW_BLOCK) || s.is(Blocks.CLAY);
            return natural && s.isFaceSturdy(level, at, Direction.UP) ? y : TreeFallPhysics.NO_GROUND;
        }
        return TreeFallPhysics.NO_GROUND;
    }

    private boolean stripped(BlockPos source) {
        return source != null && wood.contains(source)
                && level.getBlockState(source).getBlock() instanceof DynamicBranchBlock b && b.stripped();
    }

    static final class Part {
        final int radius;
        final WoodFamily family;
        final boolean contact;
        int mask;
        boolean stripped;
        Part(int r, WoodFamily family, boolean contact) {
            this.radius = r;
            this.family = family;
            this.contact = contact;
            this.mask = contact ? 1 << Direction.DOWN.ordinal() : 0;
        }
        BlockState state(boolean wet) {
            // The root palette has no stripped material. A stripped limb keeps its
            // existing family, radius and contact sleeve, without adding legacy states.
            var block = contact && radius >= 4 && !stripped ? TreeBlocks.root(family) : TreeBlocks.branch(family, stripped);
            return block.nodeState(radius, wet, mask);
        }
    }

    /** Every edge has a reciprocal bit. The wall of a bank cannot grow an arm onto the log. */
    private boolean add(BlockPos p, BlockPos parent, int radius, WoodFamily family, boolean contact) {
        if (parts.containsKey(p) || !available(p) || PlayerBuildGuard.corridorBlocked(level, p, wood)) return false;
        var old = level.getBlockState(p);
        boolean stump = p.equals(soil.above());
        if (!stump && !old.getFluidState().isEmpty()) return false;
        if (!wood.contains(p) && !leaves.contains(p) && !old.isAir()
                && (!old.canBeReplaced() || old.is(BlockTags.LEAVES) || old.is(BlockTags.SAPLINGS))) return false;
        for (var face : FACES) {
            var q = p.relative(face);
            if (!level.hasChunkAt(q)) return false;
            if (wood.contains(q) || q.equals(soil)) continue;
            var s = level.getBlockState(q);
            if (s.getBlock() instanceof DynamicBranchBlock || s.getBlock() instanceof DynamicRootySoilBlock
                    || s.is(BlockTags.LOGS) || s.is(BlockTags.ORES) || !s.getFluidState().isEmpty()) return false;
            if (face == Direction.DOWN && contact && !s.isFaceSturdy(level, q, Direction.UP)) return false;
        }
        Part part = new Part(radius, family, contact);
        if (parent != null) {
            if (p.distManhattan(parent) != 1) return false;
            Direction d = Direction.getNearest(p.subtract(parent), Direction.UP);
            parts.get(parent).mask |= 1 << d.ordinal();
            part.mask |= 1 << d.getOpposite().ordinal();
        }
        parts.put(p, part);
        return true;
    }

    private boolean preflight(TreeFallPhysics.Plan plan, BlockState stock, int baseRadius) {
        parts.clear();
        changes.clear();
        WoodFamily family = WoodFamily.of(DynamicRootySoilBlock.species(stock));
        WoodFamily butt = burned ? WoodFamily.DARK_OAK : family;
        var stump = soil.above();
        if (!add(stump, null, Math.min(6, baseRadius), butt, true)) return false;
        if (!uprooted && wood.contains(stump.above()) && plan.trunk().size() >= 7
                && !add(stump.above(), stump, Math.clamp(baseRadius - 1, 2, 5), butt, false)) return false;

        parts.get(stump).stripped = stripped(stump);
        Part upper = parts.get(stump.above());
        if (upper != null) upper.stripped = stripped(stump.above());
        int firstSlice = upper == null ? 2 : 3;
        BlockPos previous = null;
        var line = plan.trunk();
        for (int i = 0; i < line.size(); i++) {
            var segment = line.get(i);
            BlockPos p = position(segment);
            WoodFamily bark = i < 2 ? butt : family;
            boolean stripped = stripped(trunk.get(firstSlice + i));
            if (previous != null && p.getY() != previous.getY()) {
                var elbow = p.getY() > previous.getY() ? previous.above() : p.above();
                if (!add(elbow, previous, segment.radius(), bark, false)) return false;
                parts.get(elbow).stripped = stripped;
                previous = elbow;
            }
            if (!add(p, previous, segment.radius(), bark, segment.contact())) return false;
            parts.get(p).stripped = stripped;
            previous = p;
        }

        // A short broken spur or two above the thin end, only on free sides of the stem.
        Direction side = Math.abs(Math.cos(plan.angle())) > Math.abs(Math.sin(plan.angle()))
                ? Direction.NORTH : Direction.EAST;
        for (int i = line.size() - 2, tries = 0; i >= 2 && tries < 2; i -= 3, tries++) {
            var p = position(line.get(i));
            // A grounded sleeve spans [0,2r+1], a centered spur [8-r,8+r]. Their
            // faces only overlap for r >= 3, including after the trunk weathers.
            var parent = parts.get(p);
            int spur = parent.contact && parent.radius >= 4 ? 3 : 2 - tries;
            if (!add(p.relative(side), p, spur, family, false))
                add(p.relative(side.getOpposite()), p, spur, family, false);
            side = side.getOpposite();
        }

        // Keep a rooted earth plate under the stump after a shallow washout. Never leave a floating stump
        // over water/deep air or on unsupported falling sand.
        var below = soil.below();
        if (!available(below)) return false;
        boolean belowSturdy = level.getBlockState(below).isFaceSturdy(level, below, Direction.UP);
        if (!belowSturdy) {
            if (level.getBlockState(below).isAir() && available(below.below())
                    && level.getBlockState(below.below()).isFaceSturdy(level, below.below(), Direction.UP)) {
                changes.put(below, Blocks.ROOTED_DIRT.defaultBlockState());
                belowSturdy = true;
            } else if (!uprooted || !bracedSoil()) {
                return false;
            }
        }
        BlockState restored = burned ? Blocks.COARSE_DIRT.defaultBlockState()
                : uprooted ? Blocks.ROOTED_DIRT.defaultBlockState() : DynamicRootySoilBlock.restore(stock);
        if (!belowSturdy && (restored.is(Blocks.SAND) || restored.is(Blocks.RED_SAND) || restored.is(Blocks.GRAVEL))) {
            restored = Blocks.ROOTED_DIRT.defaultBlockState();
        }
        // When uprooted out of open water/deep undercut, drop the floating stump so nothing hovers over the void.
        if (!belowSturdy) {
            parts.remove(stump);
            parts.remove(stump.above());
        }
        changes.put(soil, unsnow(restored));
        for (var e : parts.entrySet()) {
            var p = e.getKey();
            var old = level.getBlockState(p);
            if (old.getBlock() instanceof DoublePlantBlock && old.hasProperty(DoublePlantBlock.HALF)) {
                var partner = old.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.LOWER ? p.above() : p.below();
                if (!available(partner)) return false;
                var other = level.getBlockState(partner);
                if (other.is(old.getBlock()) && !parts.containsKey(partner)) {
                    if (other.hasBlockEntity()) return false;
                    changes.put(partner, other.getFluidState().createLegacyBlock());
                }
            }
            if (old.is(Blocks.SNOW) && !parts.containsKey(p.below())) {
                var floor = level.getBlockState(p.below());
                if (floor.hasProperty(BlockStateProperties.SNOWY)) changes.put(p.below(), unsnow(floor));
            }
            changes.put(p, e.getValue().state(old.getFluidState().is(FluidTags.WATER)));
        }
        return true;
    }

    private BlockPos position(TreeFallPhysics.Segment s) {
        return new BlockPos(soil.getX() + s.x(), s.y(), soil.getZ() + s.z());
    }

    private static BlockState unsnow(BlockState s) {
        return s.hasProperty(BlockStateProperties.SNOWY) ? s.setValue(BlockStateProperties.SNOWY, false) : s;
    }

    private boolean bracedSoil() {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            var p = soil.relative(d);
            if (available(p) && !wood.contains(p) && level.getBlockState(p).isFaceSturdy(level, p, d.getOpposite()))
                return true;
        }
        return false;
    }

    private boolean commit() {
        // Include neighbouring leaf-distance repairs in the same rollback set as the log.
        // Do not release bees, drop decor or schedule decay until every write has succeeded.
        var foliage = TreeFeller.afterPruning(level, wood, leaves);
        for (var p : wood) changes.putIfAbsent(p, level.getBlockState(p).getFluidState().createLegacyBlock());
        for (var e : foliage.entrySet()) {
            var p = e.getKey();
            var s = level.getBlockState(p);
            if (e.getValue() == 0) changes.putIfAbsent(p, s.getFluidState().createLegacyBlock());
            else if (s.getValue(LeavesBlock.DISTANCE).intValue() != e.getValue())
                changes.putIfAbsent(p, s.setValue(LeavesBlock.DISTANCE, e.getValue()));
        }
        // Only the successful final soil replacement may retire the living tree's attachments.
        changes.putLast(soil, changes.get(soil));
        var before = new LinkedHashMap<BlockPos, BlockState>();
        for (var p : changes.keySet()) before.put(p, level.getBlockState(p));
        var family = WoodFamily.of(DynamicRootySoilBlock.species(before.get(soil)));
        try {
            if (!TreeWrites.commit(level, changes, before::get, new CharredWood.Origins(level), family)) return false;
        } finally {
            TreeFeller.clearCache();
        }
        TreeVitalityRuntime.finishCut(level, wood, foliage);
        for (BlockPos p : parts.keySet()) DeadwoodDecay.register(level, soil, p, 0);
        foliage.forEach((p,d) -> {
            if (d == 7 && level.getBlockState(p).getBlock() instanceof LeavesBlock leaf) level.scheduleTick(p, leaf, 1);
        });
        // MC 26.4 resolves wood sounds from the block sound set of the active registry.
        Blocks.OAK_LOG.defaultBlockState().getSounds(level).breakSound().ifPresent(sound ->
                level.playSound(null, soil, sound.value(), SoundSource.BLOCKS, 1.2f, 0.55f));
        return true;
    }
}
