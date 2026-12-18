package dev.freshgenerator.tree;

import dev.freshgenerator.core.tree.TreeVitalityModel;
import dev.freshgenerator.core.tree.TreeVitalityModel.Stage;
import dev.freshgenerator.underground.FreshWorld;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.LongPredicate;

/** Only live server events feed this queue. No chunk tickets, terrain sweeps, or persistent data on healthy trees. */
public final class TreeDynamicsScheduler {
    private TreeDynamicsScheduler() { }

    public enum Trigger { VITALITY_RECHECK, NEIGHBOR_GROWTH, SUBSTRATE_OR_WATER_CHANGE, STORM, FIRE }
    static final int CAPACITY = 512, BUDGET = 3, COOLDOWN = 1200;
    private static final Map<ServerLevel, WorkQueue> QUEUES = new IdentityHashMap<>();
    private static final Direction[] DIRECTIONS = Direction.values();

    static final int RETRY_TICKS = 100, PROBE_BUDGET = 4 * BUDGET;

    public static void register() {
        ServerTickEvents.END_LEVEL_TICK.register(TreeDynamicsScheduler::tick);
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, blockEntity) -> {
            if (world instanceof ServerLevel level && active(level)) supportRemoved(level, pos);
        });
    }

    // The supporting ring is one layer below the soil, outside vanilla's six shape notifications.
    // Only inspect loaded chunks. The rare random poll also covers erosion and non-player changes.
    static void supportRemoved(ServerLevel level, BlockPos pos) {
        var chunks = level.getChunkSource();
        var soil = new BlockPos.MutableBlockPos();
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            soil.setWithOffset(pos, dx, 1, dz);
            var chunk = chunks.getChunkNow(soil.getX() >> 4, soil.getZ() >> 4);
            if (chunk != null && chunk.getBlockState(soil).getBlock() instanceof DynamicRootySoilBlock)
                enqueue(level, soil, Trigger.SUBSTRATE_OR_WATER_CHANGE);
        }
    }

    public static void clearOnStop() { QUEUES.clear(); }

    record Work(long pos, Trigger trigger, int damage, long due, long order, boolean recheck) { }

    /** Separate expiry ordering avoids busy-waiting on a queue full of cooldowns. */
    static final class WorkQueue {
        private final LinkedHashMap<Long, Work> pending = new LinkedHashMap<>();
        private final TreeSet<Work> due = new TreeSet<>(Comparator.comparingLong(Work::due)
                .thenComparing(Work::trigger, Comparator.reverseOrder()).thenComparingLong(Work::order));
        private final LinkedHashMap<Long, Long> recent = new LinkedHashMap<>();
        private long order, budgetTick = Long.MIN_VALUE;
        private int consumed, probes;
        private long deferred, overflow, stale;

        int size() { return pending.size(); }

        void offer(long pos, Trigger trigger, int damage, long now) {
            boolean urgent = trigger == Trigger.FIRE || trigger == Trigger.STORM;
            long when = urgent ? now : Math.max(now, recent.getOrDefault(pos, now));
            offerAt(pos, trigger, damage, when);
        }

        void offerAt(long pos, Trigger trigger, int damage, long when) {
            Work old = pending.get(pos);
            boolean recheck = trigger != Trigger.STORM && trigger != Trigger.FIRE;
            if (old != null) {
                if (old.trigger.ordinal() > trigger.ordinal()) trigger = old.trigger;
                when = Math.min(when, old.due);
                damage = Math.min(15, damage + old.damage);
                recheck |= old.recheck;
                if (trigger == old.trigger && when == old.due && damage == old.damage && recheck == old.recheck) return;
                due.remove(old);
            } else if (pending.size() >= CAPACITY) {
                // Oldest event of the lowest priority, never drop fire to make room for shade.
                Work victim = null;
                for (var w : pending.values()) {
                    if (victim == null || w.trigger.ordinal() < victim.trigger.ordinal()) victim = w;
                    if (victim.trigger == Trigger.VITALITY_RECHECK) break;
                }
                overflow++;
                if (victim.trigger.ordinal() > trigger.ordinal()) return;
                due.remove(victim);
                pending.remove(victim.pos);
            }
            var w = new Work(pos, trigger, damage, when, old == null ? order++ : old.order, recheck);
            pending.put(pos, w);
            due.add(w);
        }

        Work poll(long now) { return poll(now, key -> true); }

        Work poll(long now, LongPredicate loaded) {
            if (budgetTick != now) {
                budgetTick = now;
                consumed = probes = 0;
            }
            while (consumed < BUDGET && probes < PROBE_BUDGET && !due.isEmpty() && due.first().due <= now) {
                probes++;
                Work w = due.removeFirst();
                if (!loaded.test(w.pos)) {
                    // Keep the merged slow check as well as any immediate damage. No chunk tickets.
                    Work later = new Work(w.pos, w.trigger, w.damage, now + RETRY_TICKS, w.order, w.recheck);
                    pending.put(w.pos, later);
                    due.add(later);
                    deferred++;
                    continue;
                }
                consumed++;
                pending.remove(w.pos);
                return w;
            }
            return null;
        }

        void mark(long pos, long now) {
            recent.putLast(pos, now + COOLDOWN);
            // One cooldown can outlive several full batches of pending work.
            if (recent.size() > BUDGET * COOLDOWN) recent.pollFirstEntry();
        }
        long next(long pos, long now) { return recent.getOrDefault(pos, now); }

        boolean idle(long now) {
            while (!recent.isEmpty() && recent.firstEntry().getValue() <= now) recent.pollFirstEntry();
            return recent.isEmpty() && pending.isEmpty();
        }

        void forget(long pos) {
            var old = pending.remove(pos);
            if (old != null) due.remove(old);
            recent.remove(pos);
        }
    }

    private static boolean active(ServerLevel level) {
        return level != null && dev.freshgenerator.underground.FreshWorldSettings.supportsLivingTrees(
                level, level.getChunkSource().getGenerator());
    }

    /** LevelChunk.postProcessGeneration also passes a ServerLevel to shape updates. The ticking
     * future is not complete until that pass finishes, including at a shared chunk edge. */
    static boolean liveChange(ServerLevel level, BlockPos pos, BlockPos neighbor) {
        if (!level.getServer().isSameThread() || !active(level)) return false;
        var source = level.getChunkSource();
        long here = ChunkPos.pack(pos), there = ChunkPos.pack(neighbor);
        return source.isPositionTicking(here) && (here == there || source.isPositionTicking(there));
    }

    public static boolean ready(ServerLevel level, BlockPos soil) {
        if (!active(level)) return false;
        var source = level.getChunkSource();
        int cx = soil.getX() >> 4, cz = soil.getZ() >> 4;
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            if (source.getChunkNow(cx + dx, cz + dz) == null) return false;
        }
        return true;
    }

    public static void enqueue(ServerLevel level, BlockPos soil, Trigger trigger) {
        if (level != null && level.getServer().isSameThread() && active(level))
            QUEUES.computeIfAbsent(level, l -> new WorkQueue())
                    .offer(soil.asLong(), trigger, 0, level.getGameTime());
    }

    public static void enqueueFire(ServerLevel level, BlockPos soil, int damage) {
        if (damage > 0 && level != null && level.getServer().isSameThread() && active(level))
            QUEUES.computeIfAbsent(level, l -> new WorkQueue())
                    .offer(soil.asLong(), Trigger.FIRE, Math.min(damage, 15), level.getGameTime());
    }

    public static int pending(ServerLevel level) {
        var q = QUEUES.get(level);
        return q == null ? 0 : q.size();
    }

    /** Current workload, from first enqueue until both work and cooldowns drain. Server thread only. */
    public record QueueStats(int pending, long deferred, long overflow, long stale) { }

    public static QueueStats stats(ServerLevel level) {
        var q = QUEUES.get(level);
        return q == null ? new QueueStats(0, 0, 0, 0) : new QueueStats(q.size(), q.deferred, q.overflow, q.stale);
    }

    static void forget(ServerLevel level, BlockPos soil) {
        if (level == null || !level.getServer().isSameThread()) return;
        var q = QUEUES.get(level);
        if (q != null) q.forget(soil.asLong());
    }

    public static void tick(ServerLevel level) {
        WorkQueue q = QUEUES.get(level);
        if (q == null || !active(level)) return;
        long now = level.getGameTime();
        LongPredicate loaded = key -> ready(level, BlockPos.of(key));
        for (Work w; (w = q.poll(now, loaded)) != null;) {
            BlockPos pos = BlockPos.of(w.pos);
            if (!(level.getBlockState(pos).getBlock() instanceof DynamicRootySoilBlock)) {
                q.stale++;
                continue;
            }
            var previous = TreeVitality.get(level, pos);
            long next = q.next(w.pos, now);
            // A restored attachment may be newer than the in-memory queue.
            if (!previous.empty() && previous.lastEvalDay() == (int)((now / COOLDOWN) & 255L))
                next = Math.max(next, (now / COOLDOWN + 1) * COOLDOWN);
            if (next > now) {
                // An immediate burn or storm can share a slot with an ordinary, delayed check.
                if (w.recheck) q.offerAt(w.pos, Trigger.VITALITY_RECHECK, 0, next);
                if (w.damage > 0) TreeVitalityRuntime.fire(level, pos, w.damage);
                else if (w.trigger == Trigger.STORM && level.isThundering() && previous.stage().ordinal() >= Stage.DECLINING.ordinal())
                    TreeVitalityRuntime.storm(level, pos);
            } else {
                q.mark(w.pos, now);
                TreeVitalityRuntime.evaluate(level, pos, w.damage);
            }
        }
        if (q.idle(now)) QUEUES.remove(level);
    }

    /** A rare poll never walks the tree. Darkness inside the trunk itself does not count as canopy shade. */
    static boolean possibleStress(ServerLevel level, BlockPos soil) {
        var stock = level.getBlockState(soil);
        if (!(stock.getBlock() instanceof DynamicRootySoilBlock)) return false;
        if (TreeVitalityRuntime.unsupported(level.getBlockState(soil.below()))) return true;
        var species = DynamicRootySoilBlock.species(stock);
        double tolerance = TreeVitalityModel.resilience(species).floodTolerance();
        if (tolerance < .99 && (level.getFluidState(soil.above()).is(FluidTags.WATER)
                || level.getFluidState(soil.above(2)).is(FluidTags.WATER))) return true;
        int missing = 0, wet = 0;
        var cursor = new BlockPos.MutableBlockPos();
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            if (dx == 0 && dz == 0) continue;
            cursor.setWithOffset(soil, dx, -1, dz);
            var chunk = level.getChunkSource().getChunkNow(cursor.getX() >> 4, cursor.getZ() >> 4);
            if (chunk == null) return true; // defer the decision until all neighbours are available
            if (TreeVitalityRuntime.unsupported(chunk.getBlockState(cursor))) missing++;
            if (dx == 0 || dz == 0) {
                cursor.setY(soil.getY());
                if (chunk.getFluidState(cursor).is(FluidTags.WATER)
                        || chunk.getFluidState(cursor.above()).is(FluidTags.WATER)) wet++;
            }
        }
        // Conservative prefilter. Lean, slope and hillside compensation require a full measurement.
        if (missing >= 4 || missing >= 3 && wet > 0
                || tolerance < .99 && wet >= (tolerance < .30 ? 2 : 3)) return true;
        var crown = soil.above(8);
        if (level.getBrightness(LightLayer.SKY, crown) >= 5) return false;
        // A tall stem can occupy the probe itself. Check its side instead of making tall trees immune.
        if (!(level.getBlockState(crown).getBlock() instanceof DynamicBranchBlock)) return true;
        var side = (crown.getX() & 15) < 8 ? crown.east(2) : crown.west(2);
        return level.getBrightness(LightLayer.SKY, side) < 5;
    }

    /** Event triggered at a successful growth stage only. Probe loaded columns up to four blocks above/below. */
    static void growth(ServerLevel level, BlockPos soil) {
        var p = new BlockPos.MutableBlockPos();
        var chunks = level.getChunkSource();
        for (int x = soil.getX() - 7; x <= soil.getX() + 7; x++) for (int z = soil.getZ() - 7; z <= soil.getZ() + 7; z++) {
            if (x == soil.getX() && z == soil.getZ()) continue;
            var chunk = chunks.getChunkNow(x >> 4, z >> 4);
            if (chunk == null) continue;
            for (int dy = -4; dy <= 4; dy++) {
                p.set(x, soil.getY() + dy, z);
                if (chunk.getBlockState(p).getBlock() instanceof DynamicRootySoilBlock) {
                    enqueue(level, p, Trigger.NEIGHBOR_GROWTH);
                    break;
                }
            }
        }
    }

    /** Follow at most four reciprocal root links. Equal material and adjacency alone are not ownership. */
    static void surfaceRootChanged(ServerLevel level, BlockPos root, BlockState original) {
        if (!active(level)) return;
        var seen = new HashSet<BlockPos>();
        var todo = new ArrayDeque<BlockPos>();
        seen.add(root.immutable());
        todo.add(root.immutable());
        for (int depth = 0; depth <= 4 && !todo.isEmpty(); depth++) {
            for (int n = todo.size(); n > 0; n--) {
                var p = todo.removeFirst();
                var state = depth == 0 ? original : level.getBlockState(p);
                var below = p.below();
                if (!(state.getBlock() instanceof DynamicSurfaceRootBlock)
                        && level.getBlockState(below).getBlock() instanceof DynamicRootySoilBlock
                        && DynamicBranchBlock.canConnect(state, Direction.DOWN, level.getBlockState(below))) {
                    enqueue(level, below, Trigger.SUBSTRATE_OR_WATER_CHANGE);
                    return;
                }
                if (depth == 4) continue;
                for (Direction dir : DIRECTIONS) {
                    if (!state.getValue(DynamicBranchBlock.connection(dir))) continue;
                    var to = p.relative(dir);
                    if (seen.contains(to) || !level.hasChunkAt(to)) continue;
                    var candidate = level.getBlockState(to);
                    if (candidate.getBlock() instanceof DynamicBranchBlock
                            && DynamicBranchBlock.canConnect(state, dir, candidate)) {
                        seen.add(to);
                        todo.addLast(to);
                    }
                }
            }
        }
    }
}
