package dev.freshgenerator.tree;

import com.mojang.serialization.Codec;
import dev.freshgenerator.core.GradientNoise;
import dev.freshgenerator.underground.FreshWorld;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ShelfMushroomBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/** A decay clock belongs only to an explicitly placed piece of a fallen tree. A log's
 * material, horizontal axis or absence of a living root is never evidence of a fall.
 * Vanilla block ticks and a sparse, immutable chunk attachment travel with the wood.
 * Loaded time drives progression, with at most one step after an absence. */
public final class DeadwoodDecay {
    private DeadwoodDecay() {}

    private static final int DAY = 24000;
    static final int COLONIZE = 240;
    private static final int WEATHER = 480, CRUMBLE = 780, GONE = 1000;
    private static final Direction[] FACES = Direction.values();
    private static final Direction[] SIDES = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};

    record Piece(long owner, int signature, int age, long due) {}
    private static final class Data {
        static final AttachmentType<Map<Long, Piece>> PIECES = AttachmentRegistry.createPersistent(
                Identifier.parse("freshgenerator:fallen_wood"), Codec.LONG.listOf().xmap(DeadwoodDecay::decode, DeadwoodDecay::encode));
    }

    public static void initialize() { Data.PIECES.identifier(); }

    static List<Long> encode(Map<Long, Piece> records) {
        var data = new ArrayList<Long>(records.size() * 4);
        records.keySet().stream().sorted().forEach(p -> {
            Piece piece = records.get(p);
            data.add(p);
            data.add(piece.owner);
            data.add(((long)piece.signature << 10) | piece.age);
            data.add(piece.due);
        });
        return data;
    }

    static Map<Long, Piece> decode(List<Long> data) {
        var records = new HashMap<Long, Piece>();
        for (int i = 0; i + 3 < data.size(); i += 4) {
            long packed = data.get(i + 2);
            int age = (int)(packed & 1023);
            if (age <= GONE && packed > 0 && packed <= Integer.MAX_VALUE && data.get(i + 3) >= 0)
                records.put(data.get(i), new Piece(data.get(i+1), (int)(packed >>> 10), age, data.get(i+3)));
        }
        return Map.copyOf(records);
    }

    static ChunkAccess chunk(WorldGenLevel level, BlockPos p) {
        int cx = p.getX() >> 4, cz = p.getZ() >> 4;
        if (level instanceof ServerLevel server) return server.getChunkSource().getChunkNow(cx, cz);
        if (!DynamicTreeWorldgen.canReadTerrain(level, p)) return null;
        return level.getChunk(cx, cz, ChunkStatus.EMPTY, false);
    }

    private static Piece read(ServerLevel level, BlockPos p) {
        var target = (AttachmentTarget)chunk(level, p);
        if (target == null) return null;
        var old = target.getAttached(Data.PIECES);
        return old == null ? null : old.get(p.asLong());
    }

    private static void write(ChunkAccess chunk, BlockPos p, Piece piece) {
        var target = (AttachmentTarget)chunk;
        // Two feature origins can write different nodes into the same ProtoChunk.
        synchronized (target) {
            var old = target.getAttached(Data.PIECES);
            if (piece == null && (old == null || !old.containsKey(p.asLong()))) return;
            var copy = old == null ? new HashMap<Long, Piece>() : new HashMap<>(old);
            if (piece == null) copy.remove(p.asLong());
            else copy.put(p.asLong(), piece);
            if (copy.isEmpty()) target.removeAttached(Data.PIECES);
            else target.setAttached(Data.PIECES, Map.copyOf(copy));
        }
    }

    static int signature(BlockState state) {
        if (!(state.getBlock() instanceof DynamicBranchBlock branch) || branch.stripped()) return -1;
        return (branch.family().ordinal() << 5) | (branch instanceof DynamicSurfaceRootBlock ? 16 : 0)
                | DynamicBranchBlock.radius(state);
    }

    /** Called even for bulk writes that suppress neighbour notifications. Stripping or
     * replacing a segment cancels its provenance before a later identical placement. */
    public static void replaced(ChunkAccess chunk, BlockPos p, BlockState old, BlockState next) {
        if (old.getBlock() == next.getBlock() && DynamicBranchBlock.radius(old) == DynamicBranchBlock.radius(next)) return;
        // Check and clear under target's monitor so concurrent ProtoChunk attachment writes under C2ME never race.
        write(chunk, p, null);
    }

    public static int age(ServerLevel level, BlockPos p) {
        Piece piece = read(level, p);
        return piece == null ? -1 : piece.age;
    }

    public static long due(ServerLevel level, BlockPos p) {
        Piece piece = read(level, p);
        return piece == null ? -1 : piece.due;
    }

    /** In thousandths per loaded day. Warm, moist and aerated ground speeds decay.
     * Constant immersion, exposure to dry air and cold all preserve wood. */
    static int rate(double temperature, double moisture, int radius, boolean shade, boolean contact,
                    boolean wet, boolean immersed) {
        double warmth = Math.clamp(.72 + .83 * temperature, .13, 1.22);
        double humidity = Math.clamp(.60 + .84 * moisture + (shade ? .18 : 0) + (wet ? .45 : 0), .16, 1.16);
        double oxygen = immersed ? .30 : 1;
        double surface = (contact ? 1.26 : .82) * (1.46 - .105 * radius);
        return Math.clamp(Math.round(20 * warmth * humidity * oxygen * surface), 1, 45);
    }

    /** Modest differences between bark families, subordinate to site and exposure. */
    static int byMaterial(int step, WoodFamily family) {
        double factor = switch (family) {
            case OAK, DARK_OAK, ACACIA -> .84;
            case BIRCH, POPLAR -> 1.22;
            case SPRUCE, MANGROVE -> .92;
            default -> 1;
        };
        return Math.clamp(Math.round(step * factor), 1, 45);
    }

    static int history(long seed, TreeSiteSampler.Climate climate, boolean contact, int radius, WoodFamily family) {
        int days = (int)(GradientNoise.unit(seed, 1, 0x4A6EL) * 64);
        int step = rate(climate.temperature(), climate.moisture(), radius, false, contact, false, false);
        return Math.min(900, days * byMaterial(step, family));
    }

    /** Root geometry has a grounded sleeve. Never erode that interface to a disconnected tip. */
    static int weathered(int radius, boolean root, int before, int after) {
        int floor = root ? 4 : 3;
        if (radius <= floor) return radius;
        int loss = (before < WEATHER && after >= WEATHER ? 1 : 0) + (before < CRUMBLE && after >= CRUMBLE ? 1 : 0);
        return Math.max(floor, radius - loss);
    }

    /** Enrol only after a successful complete placement. No sweep of existing saves. */
    static void register(WorldGenLevel level, BlockPos owner, BlockPos p, int initialAge) {
        var chunk = chunk(level, p);
        if (chunk == null) return;
        var state = chunk.getBlockState(p);
        int signature = signature(state);
        if (signature < 0) return;
        int delay = 18000 + (int)(12000 * GradientNoise.unit(level.getSeed(), owner.asLong(), p.asLong()));
        write(chunk, p, new Piece(owner.asLong(), signature, initialAge, level.getGameTime() + delay));
        level.scheduleTick(p.immutable(), state.getBlock(), delay);
    }

    public static void tick(ServerLevel level, BlockPos p) {
        advance(level, p, level.getGameTime());
    }

    private static void advance(ServerLevel level, BlockPos p, long now) {
        if (!level.getServer().isSameThread()
                || !dev.freshgenerator.underground.FreshWorldSettings.supportsLivingTrees(
                        level, level.getChunkSource().getGenerator())) return;
        var piece = read(level, p);
        if (piece == null) return;
        var s = level.getBlockState(p);
        if (signature(s) != piece.signature) {
            write(chunk(level, p), p, null);
            return;
        }
        // ProtoChunk ticks may arrive with zero delay. Duplicate ticks never accelerate aging.
        if (piece.due > now) {
            level.scheduleTick(p, s.getBlock(), Math.clamp(piece.due - now, 1, DAY * 2));
            return;
        }
        if (PlayerBuildGuard.nearArtificial(level, p, 3)) {
            level.scheduleTick(p, s.getBlock(), DAY);
            return;
        }
        var climate = TreeSiteSampler.climate(level, p);
        var below = p.below();
        var floor = level.getBlockState(below);
        boolean contact = !(floor.getBlock() instanceof DynamicBranchBlock) && floor.isFaceSturdy(level, below, Direction.UP);
        boolean shade = level.getBrightness(LightLayer.SKY, p.above()) < 12;
        boolean wet = floor.is(Blocks.MUD) || floor.is(Blocks.MOSS_BLOCK) || level.isRainingAt(p.above());
        for (var side : SIDES) wet |= level.getFluidState(p.relative(side)).is(FluidTags.WATER);
        int radius = DynamicBranchBlock.radius(s);
        int step = rate(climate.temperature(), climate.moisture(), radius, shade, contact,
                wet, s.getFluidState().is(FluidTags.WATER));
        var material = CharredWood.timber(level, p, ((DynamicBranchBlock)s.getBlock()).family());
        int age = Math.min(GONE, piece.age + byMaterial(step, material));

        if (age == GONE && supportedAfterCut(p, q -> links(level, q, piece.owner))) {
            clearAttachedDecor(level, p);
            if (level.setBlock(p, s.getFluidState().createLegacyBlock(), Block.UPDATE_ALL | Block.UPDATE_SUPPRESS_DROPS)) {
                TreeFeller.clearCache();
                return;
            }
        }
        if (contact && (wet || climate.moisture() > -.12) && climate.temperature() > -.48
                && (piece.age < COLONIZE && age >= COLONIZE || piece.age < CRUMBLE && age >= CRUMBLE))
            colonize(level, p, shade, age);
        int r = weathered(radius, s.getBlock() instanceof DynamicSurfaceRootBlock, piece.age, age);
        if (r != radius) {
            var thinner = s.setValue(s.getBlock() instanceof DynamicSurfaceRootBlock
                    ? DynamicSurfaceRootBlock.ROOT_RADIUS : DynamicBranchBlock.RADIUS, r);
            if (CharredWood.resize(level, p, thinner, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE)) {
                s = thinner;
                TreeFeller.clearCache();
            }
        }
        if (level.getBlockState(p) != s) return;
        write(chunk(level, p), p, new Piece(piece.owner, signature(s), age, now + DAY));
        level.scheduleTick(p, s.getBlock(), DAY);
    }

    private static void clearAttachedDecor(ServerLevel level, BlockPos p) {
        BlockPos above = p.above();
        BlockState top = level.getBlockState(above);
        if (top.is(Blocks.MOSS_CARPET) || top.is(Blocks.PALE_MOSS_CARPET) || top.is(Blocks.SNOW)
                || top.is(Blocks.BROWN_MUSHROOM) || top.is(Blocks.RED_MUSHROOM) || top.is(Blocks.LEAF_LITTER)) {
            level.setBlock(above, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL | Block.UPDATE_SUPPRESS_DROPS);
        }
        for (Direction side : SIDES) {
            BlockPos q = p.relative(side);
            BlockState adj = level.getBlockState(q);
            if (adj.is(Blocks.SHELF_MUSHROOM) && adj.getValue(ShelfMushroomBlock.FACING) == side) {
                level.setBlock(q, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL | Block.UPDATE_SUPPRESS_DROPS);
            }
        }
    }

    private static void colonize(ServerLevel level, BlockPos p, boolean shade, int age) {
        long seed = GradientNoise.mix(level.getSeed() ^ p.asLong());
        if (GradientNoise.unit(seed, age, 0) >= .28) return;
        var q = p.relative(SIDES[(int)(4 * GradientNoise.unit(seed, age, 1))]);
        if (!level.getBlockState(q).isAir() || DynamicRootySoilBlock.Substrate.from(level.getBlockState(q.below())) == null)
            return;
        var plant = (shade && GradientNoise.unit(seed, age, 2) < .5
                ? (GradientNoise.unit(seed, age, 3) < .7 ? Blocks.BROWN_MUSHROOM : Blocks.RED_MUSHROOM)
                : Blocks.MOSS_CARPET).defaultBlockState();
        if (!plant.canSurvive(level, q)) plant = Blocks.MOSS_CARPET.defaultBlockState();
        if (plant.canSurvive(level, q)) level.setBlock(q, plant, Block.UPDATE_ALL);
    }

    record Links(int mask, boolean grounded) {}

    private static Links links(ServerLevel level, BlockPos p, long owner) {
        var piece = read(level, p);
        if (piece == null || piece.owner != owner) return null;
        var state = level.getBlockState(p);
        if (signature(state) != piece.signature) return null;
        int mask = 0;
        boolean grounded = false;
        for (var side : FACES) {
            if (!state.getValue(DynamicBranchBlock.connection(side))) continue;
            var q = p.relative(side);
            var chunk = chunk(level, q);
            if (chunk == null) return null;
            var neighbor = chunk.getBlockState(q);
            if (neighbor.getBlock() instanceof DynamicBranchBlock) mask |= 1 << side.ordinal();
            else if (side == Direction.DOWN && !(neighbor.getBlock() instanceof DynamicRootySoilBlock)
                    && neighbor.isFaceSturdy(level, q, Direction.UP)) grounded = true;
            else return null;
        }
        return new Links(mask, grounded);
    }

    /** Removing a segment may split a log. Every remaining island must have an independently
     * grounded contact. Unknown provenance, asymmetric edges and unloaded boundaries defer the cut. */
    static boolean supportedAfterCut(BlockPos cut, Function<BlockPos, Links> view) {
        Links center = view.apply(cut);
        if (center == null) return false;
        Set<BlockPos> seen = new HashSet<>();
        seen.add(cut);
        var todo = new ArrayDeque<BlockPos>();
        for (Direction side : FACES) {
            if ((center.mask & 1 << side.ordinal()) == 0) continue;
            var start = cut.relative(side);
            if (!seen.add(start)) continue;
            todo.add(start);
            boolean grounded = false;
            while (!todo.isEmpty()) {
                if (seen.size() > 48) return false;
                var p = todo.removeFirst();
                var node = view.apply(p);
                if (node == null) return false;
                if (p.equals(start) && (node.mask & 1 << side.getOpposite().ordinal()) == 0) return false;
                grounded |= node.grounded;
                for (Direction d : FACES) {
                    if ((node.mask & 1 << d.ordinal()) == 0) continue;
                    var q = p.relative(d);
                    var next = view.apply(q);
                    if (next == null || (next.mask & 1 << d.getOpposite().ordinal()) == 0) return false;
                    if (seen.add(q)) todo.addLast(q);
                }
            }
            if (!grounded) return false;
        }
        return true;
    }
}
