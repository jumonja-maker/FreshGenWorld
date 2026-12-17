package dev.freshgenerator.road;

import dev.freshgenerator.core.road.Bridge;
import dev.freshgenerator.core.road.RoadLampPlan;
import dev.freshgenerator.core.road.RoadLampPlan.Design;
import dev.freshgenerator.core.road.RoadLampPlan.Wear;
import dev.freshgenerator.core.road.RoadLine;
import dev.freshgenerator.hydrology.HydrologyDensity;
import dev.freshgenerator.tree.DynamicBranchBlock;
import dev.freshgenerator.tree.DynamicRootySoilBlock;
import dev.freshgenerator.tree.DynamicSurfaceRootBlock;
import dev.freshgenerator.tree.WoodFamily;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;

import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/** Light a forest trail after tree placement. Every read of vegetation and every write belongs to the
 * anchor chunk. Never wait for a neighbour to grow its trees or leave half a bracket across a border. */
public final class RoadLanterns {
    private RoadLanterns() { }

    private static final AtomicLong FAILURES = new AtomicLong();
    public static void clearOnStop() { FAILURES.set(0); }
    public static long failures() { return FAILURES.get(); }

    static void reportFailure(int cx, int cz, RuntimeException error) {
        long count = FAILURES.incrementAndGet();
        // Keep the first trace and sample recurring failures without a key per chunk.
        if (Long.bitCount(count) == 1)
            LoggerFactory.getLogger("FreshGenerator").warn(
                    "Skipped road lamps at chunk [{}, {}] ({} failures this session)", cx, cz, count, error);
    }

    public static void decorate(WorldGenLevel level, ChunkAccess chunk, ChunkGenerator generator) {
        if (!(generator instanceof NoiseBasedChunkGenerator noise)
                || !dev.freshgenerator.underground.FreshWorld.is(noise)
                || !level.getLevel().structureManager().shouldGenerateStructures()) return;
        var state = level.getLevel().getChunkSource().randomState();
        RoadNetwork net = RoadNetwork.existing(state);
        if (net == null) return;
        boolean path = false, trees = false;
        for (var section : chunk.getSections()) {
            if (section.hasOnlyAir()) continue;
            if (!path) path = section.maybeHas(RoadLanterns::path);
            if (!trees) trees = section.maybeHas(s -> s.getBlock() instanceof DynamicRootySoilBlock);
            if (trees && path) break;
        }
        if (!trees || !path) return;
        var field = HydrologyDensity.field(state, noise.generatorSettings().value());
        if (field == null) return;
        int cx = chunk.getPos().x(), cz = chunk.getPos().z();
        List<RoadNetwork.Road> roads;
        try {
            roads = net.roadsAt(state, field, cx, cz);
        } catch (RuntimeException e) {
            reportFailure(cx, cz, e);
            return;
        }
        for (var road : roads) {
            var line = road.line();
            for (int k = 0; ; k++) {
                int i = RoadLampPlan.anchor(line.id, k);
                if (i >= line.length() - 16) break;
                int x = (int) Math.floor(line.x[i]), z = (int) Math.floor(line.z[i]);
                if ((x >> 4) != cx || (z >> 4) != cz) continue;
                var at = new BlockPos.MutableBlockPos();
                int y = RoadPainter.groundTop(level, x, z, at);
                if (y <= level.getMinY() + 8 || y > level.getMaxY() - 10) continue;
                Stand stand = stand(chunk, x, y, z);
                if (!stand.woodland()) continue;
                boolean landmark = i < 64 || line.length() - i < 64 || stand.gateway(
                        line.x[i + 3] - line.x[i - 3], line.z[i + 3] - line.z[i - 3]), ruined = false;
                for (Bridge b : line.bridges) {
                    int[] box = b.box();
                    if (x >= box[0] - 18 && x <= box[2] + 18 && z >= box[1] - 18 && z <= box[3] + 18) {
                        landmark = true;
                        ruined |= b.state == Bridge.State.RUINED;
                    }
                }
                if (!RoadLampPlan.keep(line.id, i, stand.trees, stand.cover, landmark || roads.size() > 1)) continue;
                var design = RoadLampPlan.design(line.id, i, line.length(), ruined);
                // Try the two shoulders and short shifts along the same road, never the neighbouring chunk.
                for (int step = 0; step <= 8; step++) {
                    int j = i + (step % 2 == 0 ? -(step / 2) : (step + 1) / 2);
                    if (line.density[j] < 0.75) continue;
                    int ax = (int) Math.floor(line.x[j]), az = (int) Math.floor(line.z[j]);
                    if ((ax >> 4) != cx || (az >> 4) != cz || road.a().near(ax, az, 5) || road.b().near(ax, az, 5)) continue;
                    int ay = RoadPainter.groundTop(level, ax, az, at);
                    if (Math.abs(ay - y) > 2 || !path(chunk.getBlockState(at.set(ax, ay, az)))) continue;
                    double tx = line.x[j + 2] - line.x[j - 2], tz = line.z[j + 2] - line.z[j - 2];
                    Direction out = Math.abs(tx) > Math.abs(tz)
                            ? (tx > 0 ? Direction.SOUTH : Direction.NORTH) : (tz > 0 ? Direction.WEST : Direction.EAST);
                    if (design.side() < 0) out = out.getOpposite();
                    if (tryPost(level, chunk, roads, ax, ay, az, out, design, stand.wood, at)
                            || tryPost(level, chunk, roads, ax, ay, az, out.getOpposite(), design, stand.wood, at)) break;
                }
            }
        }
    }

    record Stand(int trees, int cover, int nearestSquared, WoodFamily wood, int east, int south) {
        boolean woodland() { return RoadLampPlan.woodland(trees, cover, nearestSquared); }
        /** A sharp canopy change along the path marks an entrance. A wooded bank parallel to it does not. */
        boolean gateway(double tx, double tz) {
            int forward = Math.abs(tx) > Math.abs(tz) ? east : south;
            return Math.abs(2 * forward - cover) >= 36;
        }
    }

    /** Count stems rooted at road elevation and the plan-view area of foliage. Ignore underground gardens. */
    static Stand stand(ChunkAccess chunk, int ax, int ay, int az) {
        int roots = 0, cover = 0, east = 0, south = 0, nearest = Integer.MAX_VALUE;
        int x0 = ax & ~15, z0 = az & ~15;
        WoodFamily wood = WoodFamily.OAK;
        var at = new BlockPos.MutableBlockPos();
        int hi = Math.min(ay + 32, chunk.getMaxY()), lo = Math.max(ay - 7, chunk.getMinY());
        for (int x = x0; x < x0 + 16; x++) for (int z = z0; z < z0 + 16; z++) {
            boolean leaves = false;
            for (int y = hi; y >= lo; y--) {
                BlockState s = chunk.getBlockState(at.set(x, y, z));
                if (s.isAir()) continue;
                if (s.is(BlockTags.LEAVES)) leaves = true;
                if (s.getBlock() instanceof DynamicRootySoilBlock) {
                    if (y <= ay + 7 && chunk.getBlockState(at.set(x, y + 1, z)).getBlock() instanceof DynamicBranchBlock stem
                            && !(stem instanceof DynamicSurfaceRootBlock) && stem.family() == WoodFamily.of(DynamicRootySoilBlock.species(s))) {
                        roots++;
                        int d = (x - ax) * (x - ax) + (z - az) * (z - az);
                        if (d < nearest) {
                            nearest = d;
                            wood = stem.family();
                        }
                    }
                    break;
                }
                if (RoadPainter.soil(s) || path(s) || !s.getFluidState().isEmpty()) break;
            }
            if (leaves) {
                cover++;
                if (x >= x0 + 8) east++;
                if (z >= z0 + 8) south++;
            }
        }
        return new Stand(roots, cover, nearest, wood, east, south);
    }

    static boolean path(BlockState s) {
        return s.is(Blocks.DIRT_PATH) || s.is(Blocks.GRAVEL);
    }

    /** The footing must be clear of every carriageway, including a second bend or fork. */
    static boolean offPath(RoadLine line, int x, int z) {
        for (Bridge b : line.bridges) if (b.contains(x, z)) return false;
        for (int i = 0; i < line.length(); i++) {
            double dx = x + 0.5 - line.x[i], dz = z + 0.5 - line.z[i];
            double r = Math.max(1.95, line.half[i] + 0.7);
            if (dx * dx + dz * dz < r * r) return false;
        }
        return true;
    }

    private static boolean tryPost(WorldGenLevel level, ChunkAccess chunk, List<RoadNetwork.Road> roads,
                                   int ax, int ay, int az, Direction out, Design design, WoodFamily wood,
                                   BlockPos.MutableBlockPos at) {
        int dx = out.getStepX(), dz = out.getStepZ();
        int x = ax + 3 * dx, z = az + 3 * dz;
        if ((x >> 4) != (ax >> 4) || (z >> 4) != (az >> 4)) return false;
        int y = RoadPainter.groundTop(level, x, z, at);
        if (Math.abs(ay - y) > 1) return false;
        BlockState ground = chunk.getBlockState(at.set(x, y, z));
        if (!RoadPainter.soil(ground) || ground.is(Blocks.MUD) || ground.is(Blocks.SNOW_BLOCK)
                || !ground.isFaceSturdy(level, at, Direction.UP)) return false;
        for (var road : roads) {
            if (road.inVillage(x, z) || !offPath(road.line(), x, z)) return false;
            for (Bridge b : road.line().bridges) {
                for (int n = 0; n <= 3; n++) if (b.contains(x - n * dx, z - n * dz)) return false;
            }
        }
        int base = Math.max(ay, y);
        int beam = base + design.height();
        // Check the entire volume before writing anything, including the space for a rider.
        for (int n = 0; n <= 3; n++) {
            int bx = x - n * dx, bz = z - n * dz;
            int floor = n == 0 ? y : n == 3 ? ay : RoadPainter.groundTop(level, bx, bz, at);
            if (Math.abs(floor - ay) > 1 || !chunk.getBlockState(at.set(bx, floor, bz)).getFluidState().isEmpty()) return false;
            if (floor > base && n == design.reach()) return false;
            for (int h = floor + 1; h <= (n <= design.reach() ? beam : floor + 3); h++) {
                BlockState s = chunk.getBlockState(at.set(bx, h, bz));
                if (!s.isAir() && !(h == floor + 1 && (s.is(Blocks.SNOW) || s.is(Blocks.SHORT_GRASS)
                        || s.is(Blocks.FERN) || s.is(Blocks.LEAF_LITTER)))) return false;
            }
        }
        BlockPos foot = new BlockPos(x, y + 1, z);
        var parts = build(foot, out.getOpposite(), beam, design, wood);
        for (Part p : parts) if (!level.ensureCanWrite(p.pos)) return false;
        for (Part p : parts) level.setBlock(p.pos, p.state, Block.UPDATE_CLIENTS);
        return true;
    }

    record Part(BlockPos pos, BlockState state) { }

    /** Ordered bottom up and then inwards. The chain and lantern always have their support first. */
    static List<Part> build(BlockPos foot, Direction in, int beam, Design design, WoodFamily wood) {
        var parts = new java.util.ArrayList<Part>(11);
        if (wood == WoodFamily.AZALEA) wood = WoodFamily.OAK;
        String family = wood.id();
        BlockState fence = timber(family, "_fence");
        BlockState log = wood.log(true).defaultBlockState();
        int style = design.style();
        boolean aged = design.wear() != Wear.KEPT;
        BlockState base = (aged ? Blocks.MOSSY_COBBLESTONE : Blocks.COBBLESTONE).defaultBlockState();
        parts.add(new Part(foot, style == 0 || style == 2 ? log : base));
        if (design.wear() == Wear.STUMP) {
            parts.add(new Part(foot.above(), wood.log(false).defaultBlockState()));
            return parts;
        }
        for (int h = foot.getY() + 1; h < beam; h++) {
            boolean socket = h == foot.getY() + 1 && (style == 1 || style == 3 || style == 5);
            boolean collar = h == beam - 1 && (style == 2 || style == 5);
            parts.add(new Part(foot.atY(h), socket ? log : collar ? timber(family, "_planks") : fence));
        }
        BlockState arm = (style == 1 || style == 4) ? timber(family, "_slab")
                : wood.log(!aged).defaultBlockState().setValue(BlockStateProperties.AXIS, in.getAxis());
        BlockPos top = foot.atY(beam);
        for (int i = 0; i <= design.reach(); i++) parts.add(new Part(top.relative(in, i), arm));
        BlockPos hook = top.relative(in, design.reach()).below();
        if (design.chain() || !design.lit()) {
            parts.add(new Part(hook, Blocks.IRON_CHAIN.defaultBlockState().setValue(BlockStateProperties.AXIS, Direction.Axis.Y)));
            hook = hook.below();
        }
        if (design.lit()) parts.add(new Part(hook, Blocks.LANTERN.defaultBlockState().setValue(BlockStateProperties.HANGING, true)));
        return parts;
    }

    private static BlockState timber(String family, String suffix) {
        return BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(family + suffix)).defaultBlockState();
    }
}
