package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeSpecies;
import dev.freshgenerator.underground.FreshWorld;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

/** A snapshot of usable moisture. Only physically connected roots can tap water.
 * No state survives a measurement: cutting the conduit or draining the pool changes
 * the result on the next pulse, even across a save/load. Flood damage is independent. */
public record RootWater(double supply, int contacts, boolean complete) {
    private static final int MAX_NODES = 192;
    private static final int MAX_PROBES = 240;
    private static final int REACH = 8;
    private static final Direction[] FACES = Direction.values();
    private static final RootWater UNKNOWN = new RootWater(.55, 0, false);

    private static boolean eligible(ServerLevel level) {
        return level != null && dev.freshgenerator.underground.FreshWorldSettings.supportsLivingTrees(
                level, level.getChunkSource().getGenerator());
    }

    public static RootWater sample(ServerLevel level, BlockPos soil, TreeSpecies species) {
        if (!eligible(level)) return UNKNOWN;
        var cells = new Loaded(level, soil);
        var stock = cells.get(soil);
        if (!valid(stock, species)) return UNKNOWN;
        return inspect(cells, soil, species, TreeSiteSampler.climate(level, soil), null);
    }

    private static boolean valid(BlockState stock, TreeSpecies species) {
        return stock != null && stock.getBlock() instanceof DynamicRootySoilBlock
                && DynamicRootySoilBlock.species(stock) == species;
    }

    /** Null denotes unavailable data; the caller must defer any change in this case. */
    interface Cells { BlockState get(BlockPos p); }

    /** All reads, including contact confirmation and tip planning, stay within the loaded 3x3. */
    private static final class Loaded implements Cells {
        private final ServerLevel level;
        private final int cx, cz;
        private final LevelChunk[] chunks = new LevelChunk[9];

        Loaded(ServerLevel level, BlockPos soil) {
            this.level = level;
            cx = soil.getX() >> 4;
            cz = soil.getZ() >> 4;
        }

        public BlockState get(BlockPos p) {
            if (!level.isInsideBuildHeight(p)) return Blocks.BEDROCK.defaultBlockState();
            int x = p.getX() >> 4, z = p.getZ() >> 4;
            if (Math.abs(x - cx) > 1 || Math.abs(z - cz) > 1) return null;
            int i = (x - cx + 1) * 3 + z - cz + 1;
            var c = chunks[i];
            if (c == null) c = chunks[i] = level.getChunkSource().getChunkNow(x, z);
            return c == null ? null : c.getBlockState(p);
        }
    }

    private static boolean conduit(BlockState s) {
        return s.is(Blocks.ROOTED_DIRT) || s.is(Blocks.MUDDY_MANGROVE_ROOTS);
    }

    static boolean pool(BlockState s) {
        return s.is(Blocks.WATER) || s.is(Blocks.BUBBLE_COLUMN) || s.is(Blocks.KELP)
                || s.is(Blocks.KELP_PLANT) || s.is(Blocks.SEAGRASS) || s.is(Blocks.TALL_SEAGRASS);
    }

    private static boolean linked(BlockState from, BlockState to, Direction d, WoodFamily family,
                                  int height, boolean collar) {
        boolean root = from.getBlock() instanceof DynamicSurfaceRootBlock;
        boolean wood = from.getBlock() instanceof DynamicBranchBlock;
        if (conduit(to)) {
            if (collar) return d == Direction.DOWN;
            return root ? from.getValue(DynamicBranchBlock.connection(d)) : conduit(from);
        }
        if (to.is(Blocks.HANGING_ROOTS))
            return d == Direction.DOWN && (root || conduit(from));
        if (!(to.getBlock() instanceof DynamicBranchBlock b) || b.family() != family || b.stripped()) return false;
        if (collar) return d == Direction.UP && !(b instanceof DynamicSurfaceRootBlock);
        if (!to.getValue(DynamicBranchBlock.connection(d.getOpposite()))) return false;
        // Include the bases of stilt roots and buttresses. A branch itself cannot take up water.
        if (!(b instanceof DynamicSurfaceRootBlock) && (height < 1 || height > 5 || !wood || root)) return false;
        return wood ? from.getValue(DynamicBranchBlock.connection(d)) : conduit(from);
    }

    static RootWater inspect(Cells cells, BlockPos soil, TreeSpecies species, TreeSiteSampler.Climate climate,
                             Set<BlockPos> underground) {
        var family = WoodFamily.of(species);
        var seen = new HashSet<BlockPos>();
        var wet = new HashSet<BlockPos>();
        var queue = new ArrayDeque<BlockPos>();
        var start = soil.immutable();
        queue.add(start);
        seen.add(start);
        int mud = 0;
        boolean drySand = false;
        while (!queue.isEmpty()) {
            var p = queue.removeFirst();
            var s = cells.get(p);
            if (s == null) return UNKNOWN;
            boolean collar = p.equals(start);
            boolean absorbing = !(s.getBlock() instanceof DynamicBranchBlock)
                    || s.getBlock() instanceof DynamicSurfaceRootBlock;
            if (collar && s.getBlock() instanceof DynamicRootySoilBlock) {
                var base = DynamicRootySoilBlock.restore(s);
                if (base.is(Blocks.MUD) || base.is(Blocks.MUDDY_MANGROVE_ROOTS)) mud++;
                drySand = base.is(Blocks.SAND);
            }
            if (s.is(Blocks.MUDDY_MANGROVE_ROOTS)) mud++;
            if (underground != null && (collar || conduit(s))) underground.add(p);
            if (s.getBlock() instanceof DynamicSurfaceRootBlock && s.getValue(DynamicBranchBlock.WATERLOGGED))
                wet.add(p);
            for (var d : FACES) {
                var q = p.relative(d);
                int h = q.getY() - soil.getY();
                if (h > 5 || h < -31 || seen.contains(q)) continue;
                var next = cells.get(q);
                if (next == null) return UNKNOWN;
                if (absorbing && pool(next)) wet.add(q);
                if (Math.abs(q.getX() - soil.getX()) > REACH || Math.abs(q.getZ() - soil.getZ()) > REACH
                        || !linked(s, next, d, family, h, collar)) continue;
                if (seen.size() >= MAX_NODES) return UNKNOWN;
                seen.add(q);
                queue.addLast(q);
            }
        }
        double dryTolerance = switch (species) {
            case PINE, ACACIA -> .10;
            case POPLAR, MANGROVE -> -.05;
            default -> 0;
        };
        double baseline = Math.clamp(.55 + .49 * climate.moisture()
                - .14 * Math.max(0, climate.temperature()) - (drySand ? .09 : 0)
                + dryTolerance * Math.clamp(-climate.moisture() * 3, 0, 1), .14, .79);
        if (mud > 0) baseline = Math.max(baseline, .66);
        if (wet.isEmpty()) return new RootWater(baseline, 0, true);

        // A single bucket or a trickle is useful but cannot supply a whole riverside canopy.
        boolean reservoir = wet.size() > 1;
        if (!reservoir) {
            var contact = wet.iterator().next();
            int neighbors = 0;
            for (var d : FACES) {
                var s = cells.get(contact.relative(d));
                if (s == null) return UNKNOWN;
                if (pool(s)) neighbors++;
            }
            reservoir = neighbors >= 2;
        }
        double intake = reservoir ? .85 + .035 * Math.min(3, wet.size() - 1) : .71;
        // Nearby contacts saturate; no linear stacking of hundreds of water cells.
        return new RootWater(Math.max(baseline, intake + .08 * (baseline - .45)), wet.size(), true);
    }

    /** Bounded live exploration. The caller controls cadence. Extend one solid cell along
     * a moist path, never displace water, open ceilings, excavate rock or enter buildings. */
    public static boolean seek(ServerLevel level, BlockPos soil, TreeSpecies species, long day) {
        if (!eligible(level)) return false;
        var cells = new Loaded(level, soil);
        var stock = cells.get(soil);
        if (!valid(stock, species) || stock.getValue(DynamicRootySoilBlock.STAGE) < 12) return false;
        var starts = new LinkedHashSet<BlockPos>();
        var water = inspect(cells, soil, species, TreeSiteSampler.climate(level, soil), starts);
        if (!water.complete || water.contacts != 0) return false;
        var p = nextTip(cells, soil, species, starts, day);
        if (p == null || PlayerBuildGuard.nearArtificial(level, p, 3)
                || PlayerBuildGuard.nearArtificial(level, p.below(2), 2)) return false;
        var s = cells.get(p);
        if (s == null || !porous(s)) return false;
        var target = s.is(Blocks.MUD) ? Blocks.MUDDY_MANGROVE_ROOTS : Blocks.ROOTED_DIRT;
        return level.setBlock(p, target.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
    }

    private static boolean porous(BlockState s) {
        return s.is(Blocks.DIRT) || s.is(Blocks.MUD) || s.is(Blocks.COARSE_DIRT) || s.is(Blocks.CLAY);
    }

    private record Path(BlockPos pos, BlockPos first, int distance) {}

    /** First step of a shortest path from attached roots to the bank. A cut (air),
     * stone layer or artificial plug cannot be traversed, even diagonally. */
    static BlockPos nextTip(Cells cells, BlockPos soil, TreeSpecies species, Set<BlockPos> starts, long day) {
        int depth = switch (species) {
            case AZALEA, BIRCH, SPRUCE -> 5;
            case MANGROVE, POPLAR, JUNGLE -> 18;
            default -> 12;
        };
        var seen = new HashSet<>(starts);
        var queue = new ArrayDeque<Path>();
        for (var start : starts) queue.add(new Path(start, null, 0));
        int shift = Math.floorMod(day + soil.asLong(), FACES.length);
        int visits = 0;
        while (!queue.isEmpty() && visits++ < MAX_PROBES) {
            var path = queue.removeFirst();
            for (int i = 0; i < FACES.length; i++) {
                var q = path.pos.relative(FACES[(i + shift) % FACES.length]);
                if (seen.contains(q)) continue;
                var s = cells.get(q);
                if (s == null) return null;
                if (path.first != null && pool(s)) return path.first;
                if (path.distance >= 3 || q.getY() >= soil.getY() || q.getY() < soil.getY() - depth
                        || Math.abs(q.getX() - soil.getX()) > REACH || Math.abs(q.getZ() - soil.getZ()) > REACH
                        || !porous(s)) continue;
                var roof = cells.get(q.above());
                if (roof == null) return null;
                if (roof.isAir() || !roof.getFluidState().isEmpty()) continue;
                seen.add(q);
                queue.addLast(new Path(q, path.first == null ? q : path.first, path.distance + 1));
            }
        }
        return null;
    }
}
